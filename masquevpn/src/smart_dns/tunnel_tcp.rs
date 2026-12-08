//! Minimal in-tunnel UDP & single-stream TCP client multiplexer over MASQUE L3.
//!
//! Allows the Smart DNS engine to resolve upstream hostnames via 1.1.1.1:53 and
//! establish TLS 1.3 DoH (`h2`) / DoT (`:853`) streams **inside** the encrypted
//! Cloudflare MASQUE tunnel without pulling in a full userspace TCP/IP stack.

use std::collections::{BTreeMap, HashMap, VecDeque};
use std::io;
use std::net::{IpAddr, Ipv4Addr, SocketAddrV4};
use std::pin::Pin;
use std::sync::atomic::{AtomicU16, AtomicU32, Ordering};
use std::sync::{Arc, Mutex};
use std::task::{Context, Poll};
use std::time::Duration;

use bytes::Bytes;
use tokio::io::{AsyncRead, AsyncWrite, ReadBuf};
use tokio::sync::{mpsc, oneshot};
use tokio::time::{Instant, MissedTickBehavior, interval, timeout};

use super::wire::{build_udp_ip_packet, ipv4_header_checksum, transport_checksum_v4};

const UDP_PORT_MIN: u16 = 61500;
const UDP_PORT_COUNT: u16 = 450;

const TCP_PORT_MIN: u16 = 62000;
const TCP_PORT_COUNT: u16 = 2500;

const TCP_MSS: usize = 1180;
const TCP_RCV_WND: u16 = 65535;
const MAX_OOO_SEGMENTS: usize = 12;

const FLAG_FIN: u8 = 0x01;
const FLAG_SYN: u8 = 0x02;
const FLAG_RST: u8 = 0x04;
const FLAG_PSH: u8 = 0x08;
const FLAG_ACK: u8 = 0x10;

/// Abstraction over `ManagedTunnelSender` so `InTunnelTcpMux` works identically
/// in unit tests and live Android MASQUE sessions.
#[async_trait::async_trait]
pub trait L3PacketSink: Send + Sync + 'static {
    async fn send_l3(&self, packet: Bytes) -> Result<(), String>;
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
struct TcpFlowKey {
    local_port: u16,
    remote_ip: Ipv4Addr,
    remote_port: u16,
}

#[derive(Debug)]
struct InboundTcpSeg {
    seq: u32,
    ack: u32,
    flags: u8,
    wnd: u16,
    payload: Bytes,
}

enum AppTcpCommand {
    Write(Bytes),
    Shutdown,
    Abort,
}

struct UnackedSeg {
    seq: u32,
    flags: u8,
    payload: Bytes,
    sent_at: Instant,
    retries: u8,
}

pub struct InTunnelNetMux {
    local_ip: Ipv4Addr,
    sink: Arc<dyn L3PacketSink>,
    next_udp_port: AtomicU16,
    next_tcp_port: AtomicU16,
    iss_counter: AtomicU32,
    udp_waiters: Mutex<HashMap<(u16, SocketAddrV4), oneshot::Sender<Vec<u8>>>>,
    tcp_flows: Mutex<HashMap<TcpFlowKey, mpsc::Sender<InboundTcpSeg>>>,
}

impl InTunnelNetMux {
    pub fn new(local_ip: Ipv4Addr, sink: Arc<dyn L3PacketSink>) -> Arc<Self> {
        let seed = (std::time::SystemTime::now()
            .duration_since(std::time::UNIX_EPOCH)
            .map(|d| d.subsec_nanos())
            .unwrap_or(0x5a3c_91e7))
            | 0x1000_0000;
        Arc::new(Self {
            local_ip,
            sink,
            next_udp_port: AtomicU16::new(0),
            next_tcp_port: AtomicU16::new(0),
            iss_counter: AtomicU32::new(seed),
            udp_waiters: Mutex::new(HashMap::new()),
            tcp_flows: Mutex::new(HashMap::new()),
        })
    }

    /// Fast O(1) inbound hook for `run_masque_session`. Returns `true` if the
    /// packet belonged to an internal Smart DNS UDP/TCP socket and was consumed.
    #[inline]
    pub fn try_consume_inbound(&self, packet: &[u8]) -> bool {
        if packet.len() < 28 || (packet[0] >> 4) != 4 {
            return false;
        }
        let ihl = usize::from(packet[0] & 0x0f) * 4;
        if ihl < 20 || packet.len() < ihl + 8 {
            return false;
        }
        let dst_port = u16::from_be_bytes([packet[ihl + 2], packet[ihl + 3]]);
        if dst_port < UDP_PORT_MIN {
            return false;
        }

        let dst_ip = Ipv4Addr::new(packet[16], packet[17], packet[18], packet[19]);
        if dst_ip != self.local_ip {
            return false;
        }
        let src_ip = Ipv4Addr::new(packet[12], packet[13], packet[14], packet[15]);
        let src_port = u16::from_be_bytes([packet[ihl], packet[ihl + 1]]);
        let proto = packet[9];

        match proto {
            17 if (UDP_PORT_MIN..UDP_PORT_MIN + UDP_PORT_COUNT).contains(&dst_port) => {
                let udp_len = usize::from(u16::from_be_bytes([packet[ihl + 4], packet[ihl + 5]]));
                if udp_len < 8 || packet.len() < ihl + udp_len {
                    return false;
                }
                let remote = SocketAddrV4::new(src_ip, src_port);
                let tx = self
                    .udp_waiters
                    .lock()
                    .ok()
                    .and_then(|mut map| map.remove(&(dst_port, remote)));
                if let Some(tx) = tx {
                    let _ = tx.send(packet[ihl + 8..ihl + udp_len].to_vec());
                    return true;
                }
                false
            }
            6 if (TCP_PORT_MIN..TCP_PORT_MIN + TCP_PORT_COUNT).contains(&dst_port) => {
                if packet.len() < ihl + 20 {
                    return false;
                }
                let data_off = usize::from(packet[ihl + 12] >> 4) * 4;
                if data_off < 20 || packet.len() < ihl + data_off {
                    return false;
                }
                let key = TcpFlowKey {
                    local_port: dst_port,
                    remote_ip: src_ip,
                    remote_port: src_port,
                };
                let flow_tx = self
                    .tcp_flows
                    .lock()
                    .ok()
                    .and_then(|map| map.get(&key).cloned());
                let Some(flow_tx) = flow_tx else {
                    return false;
                };
                let seq = u32::from_be_bytes([
                    packet[ihl + 4],
                    packet[ihl + 5],
                    packet[ihl + 6],
                    packet[ihl + 7],
                ]);
                let ack = u32::from_be_bytes([
                    packet[ihl + 8],
                    packet[ihl + 9],
                    packet[ihl + 10],
                    packet[ihl + 11],
                ]);
                let flags = packet[ihl + 13];
                let wnd = u16::from_be_bytes([packet[ihl + 14], packet[ihl + 15]]);
                let payload = Bytes::copy_from_slice(&packet[ihl + data_off..]);
                let _ = flow_tx.try_send(InboundTcpSeg {
                    seq,
                    ack,
                    flags,
                    wnd,
                    payload,
                });
                true
            }
            _ => false,
        }
    }

    /// Sends a single UDP datagram inside the MASQUE tunnel and awaits the reply.
    pub async fn query_udp(
        &self,
        remote: SocketAddrV4,
        payload: &[u8],
        wait: Duration,
    ) -> Result<Vec<u8>, String> {
        let idx = self.next_udp_port.fetch_add(1, Ordering::Relaxed) % UDP_PORT_COUNT;
        let local_port = UDP_PORT_MIN + idx;
        let (tx, rx) = oneshot::channel();
        {
            let mut map = self
                .udp_waiters
                .lock()
                .map_err(|_| "UDP waiter mutex poisoned".to_owned())?;
            map.insert((local_port, remote), tx);
        }

        let raw = build_udp_ip_packet(
            IpAddr::V4(self.local_ip),
            local_port,
            IpAddr::V4(*remote.ip()),
            remote.port(),
            payload,
        );
        if let Err(err) = self.sink.send_l3(Bytes::from(raw)).await {
            if let Ok(mut map) = self.udp_waiters.lock() {
                map.remove(&(local_port, remote));
            }
            return Err(err);
        }

        match timeout(wait, rx).await {
            Ok(Ok(reply)) => Ok(reply),
            _ => {
                if let Ok(mut map) = self.udp_waiters.lock() {
                    map.remove(&(local_port, remote));
                }
                Err("in-tunnel UDP query timed out".to_owned())
            }
        }
    }

    /// Opens an in-tunnel TCP client connection implementing `AsyncRead + AsyncWrite`.
    pub async fn connect_tcp(
        self: &Arc<Self>,
        remote: SocketAddrV4,
        connect_timeout: Duration,
    ) -> io::Result<InTunnelTcpStream> {
        let local_port = self.allocate_tcp_port(remote)?;
        let key = TcpFlowKey {
            local_port,
            remote_ip: *remote.ip(),
            remote_port: remote.port(),
        };
        let (seg_tx, seg_rx) = mpsc::channel::<InboundTcpSeg>(64);
        {
            let mut map = self
                .tcp_flows
                .lock()
                .map_err(|_| io::Error::other("TCP flow table poisoned"))?;
            map.insert(key, seg_tx);
        }

        let iss = self.iss_counter.fetch_add(64_001, Ordering::Relaxed);
        let (connected_tx, connected_rx) = oneshot::channel::<io::Result<()>>();
        let (cmd_tx, cmd_rx) = mpsc::channel::<AppTcpCommand>(64);
        let (read_tx, read_rx) = mpsc::channel::<io::Result<Bytes>>(64);

        let mux = Arc::clone(self);
        tokio::spawn(async move {
            run_tcp_driver(mux, key, iss, seg_rx, cmd_rx, read_tx, connected_tx).await;
        });

        match timeout(connect_timeout, connected_rx).await {
            Ok(Ok(Ok(()))) => Ok(InTunnelTcpStream {
                cmd_tx,
                read_rx,
                read_stash: Bytes::new(),
                closed: false,
            }),
            Ok(Ok(Err(err))) => Err(err),
            Ok(Err(_)) => Err(io::Error::new(
                io::ErrorKind::ConnectionAborted,
                "in-tunnel TCP driver exited",
            )),
            Err(_) => {
                let _ = cmd_tx.try_send(AppTcpCommand::Abort);
                Err(io::Error::new(
                    io::ErrorKind::TimedOut,
                    "in-tunnel TCP connect timed out",
                ))
            }
        }
    }

    fn allocate_tcp_port(&self, remote: SocketAddrV4) -> io::Result<u16> {
        let map = self
            .tcp_flows
            .lock()
            .map_err(|_| io::Error::other("TCP flow table poisoned"))?;
        for _ in 0..TCP_PORT_COUNT {
            let offset = self.next_tcp_port.fetch_add(1, Ordering::Relaxed) % TCP_PORT_COUNT;
            let candidate = TCP_PORT_MIN + offset;
            let key = TcpFlowKey {
                local_port: candidate,
                remote_ip: *remote.ip(),
                remote_port: remote.port(),
            };
            if !map.contains_key(&key) {
                return Ok(candidate);
            }
        }
        Err(io::Error::new(
            io::ErrorKind::AddrInUse,
            "exhausted in-tunnel ephemeral TCP ports",
        ))
    }

    fn remove_tcp_flow(&self, key: TcpFlowKey) {
        if let Ok(mut map) = self.tcp_flows.lock() {
            map.remove(&key);
        }
    }
}

pub struct InTunnelTcpStream {
    cmd_tx: mpsc::Sender<AppTcpCommand>,
    read_rx: mpsc::Receiver<io::Result<Bytes>>,
    read_stash: Bytes,
    closed: bool,
}

impl Drop for InTunnelTcpStream {
    fn drop(&mut self) {
        if !self.closed {
            let _ = self.cmd_tx.try_send(AppTcpCommand::Abort);
        }
    }
}

impl AsyncRead for InTunnelTcpStream {
    fn poll_read(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &mut ReadBuf<'_>,
    ) -> Poll<io::Result<()>> {
        if buf.remaining() == 0 {
            return Poll::Ready(Ok(()));
        }
        if !self.read_stash.is_empty() {
            let n = buf.remaining().min(self.read_stash.len());
            buf.put_slice(&self.read_stash.split_to(n));
            return Poll::Ready(Ok(()));
        }
        match self.read_rx.poll_recv(cx) {
            Poll::Pending => Poll::Pending,
            Poll::Ready(None) => Poll::Ready(Ok(())), // EOF
            Poll::Ready(Some(Err(err))) => Poll::Ready(Err(err)),
            Poll::Ready(Some(Ok(mut chunk))) => {
                let n = buf.remaining().min(chunk.len());
                buf.put_slice(&chunk.split_to(n));
                if !chunk.is_empty() {
                    self.read_stash = chunk;
                }
                Poll::Ready(Ok(()))
            }
        }
    }
}

impl AsyncWrite for InTunnelTcpStream {
    fn poll_write(
        self: Pin<&mut Self>,
        _cx: &mut Context<'_>,
        data: &[u8],
    ) -> Poll<io::Result<usize>> {
        if data.is_empty() {
            return Poll::Ready(Ok(0));
        }
        let chunk_len = data.len().min(TCP_MSS * 4);
        match self
            .cmd_tx
            .try_send(AppTcpCommand::Write(Bytes::copy_from_slice(&data[..chunk_len])))
        {
            Ok(()) => Poll::Ready(Ok(chunk_len)),
            Err(mpsc::error::TrySendError::Full(_)) => {
                // Wake on yield so caller retries without blocking runtime
                let waker = _cx.waker().clone();
                tokio::spawn(async move {
                    tokio::task::yield_now().await;
                    waker.wake();
                });
                Poll::Pending
            }
            Err(mpsc::error::TrySendError::Closed(_)) => Poll::Ready(Err(io::Error::new(
                io::ErrorKind::BrokenPipe,
                "in-tunnel TCP stream closed",
            ))),
        }
    }

    fn poll_flush(self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Poll::Ready(Ok(()))
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, _cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        self.closed = true;
        let _ = self.cmd_tx.try_send(AppTcpCommand::Shutdown);
        Poll::Ready(Ok(()))
    }
}

async fn run_tcp_driver(
    mux: Arc<InTunnelNetMux>,
    key: TcpFlowKey,
    iss: u32,
    mut seg_rx: mpsc::Receiver<InboundTcpSeg>,
    mut cmd_rx: mpsc::Receiver<AppTcpCommand>,
    read_tx: mpsc::Sender<io::Result<Bytes>>,
    connected_tx: oneshot::Sender<io::Result<()>>,
) {
    let syn_pkt = build_tcp_ipv4_packet(
        mux.local_ip,
        key.local_port,
        key.remote_ip,
        key.remote_port,
        iss,
        0,
        FLAG_SYN,
        TCP_RCV_WND,
        Some(TCP_MSS as u16),
        &[],
    );
    if mux.sink.send_l3(Bytes::from(syn_pkt.clone())).await.is_err() {
        let _ = connected_tx.send(Err(io::Error::new(
            io::ErrorKind::NetworkUnreachable,
            "failed to transmit SYN over MASQUE",
        )));
        mux.remove_tcp_flow(key);
        return;
    }

    // 1. Handshake phase (SYN_SENT -> ESTABLISHED)
    let mut rcv_nxt = 0u32;
    let mut snd_una = iss;
    let mut snd_nxt = iss.wrapping_add(1);
    let mut peer_wnd = 65535u32;
    let mut handshake_ok = false;

    for backoff_ms in [380u64, 750, 1400] {
        let deadline = Instant::now() + Duration::from_millis(backoff_ms);
        loop {
            tokio::select! {
                biased;
                cmd = cmd_rx.recv() => {
                    if matches!(cmd, Some(AppTcpCommand::Abort) | None) {
                        mux.remove_tcp_flow(key);
                        return;
                    }
                }
                seg = seg_rx.recv() => {
                    let Some(seg) = seg else {
                        mux.remove_tcp_flow(key);
                        return;
                    };
                    if (seg.flags & FLAG_RST) != 0 {
                        let _ = connected_tx.send(Err(io::Error::new(
                            io::ErrorKind::ConnectionRefused,
                            "peer sent TCP RST during handshake",
                        )));
                        mux.remove_tcp_flow(key);
                        return;
                    }
                    if (seg.flags & (FLAG_SYN | FLAG_ACK)) == (FLAG_SYN | FLAG_ACK)
                        && seg.ack == snd_nxt
                    {
                        snd_una = snd_nxt;
                        rcv_nxt = seg.seq.wrapping_add(1);
                        peer_wnd = u32::from(seg.wnd).max(TCP_MSS as u32);
                        let ack_pkt = build_tcp_ipv4_packet(
                            mux.local_ip,
                            key.local_port,
                            key.remote_ip,
                            key.remote_port,
                            snd_nxt,
                            rcv_nxt,
                            FLAG_ACK,
                            TCP_RCV_WND,
                            None,
                            &[],
                        );
                        let _ = mux.sink.send_l3(Bytes::from(ack_pkt)).await;
                        handshake_ok = true;
                        break;
                    }
                }
                _ = tokio::time::sleep_until(deadline) => {
                    break;
                }
            }
        }
        if handshake_ok {
            break;
        }
        let _ = mux.sink.send_l3(Bytes::from(syn_pkt.clone())).await;
    }

    if !handshake_ok {
        let _ = connected_tx.send(Err(io::Error::new(
            io::ErrorKind::TimedOut,
            "TCP SYN-ACK timeout inside MASQUE",
        )));
        mux.remove_tcp_flow(key);
        return;
    }
    let _ = connected_tx.send(Ok(()));

    // 2. Established data transfer phase
    let mut unacked: VecDeque<UnackedSeg> = VecDeque::new();
    let mut send_staging: VecDeque<Bytes> = VecDeque::new();
    let mut ooo_map: BTreeMap<u32, Bytes> = BTreeMap::new();
    let mut fin_queued = false;
    let mut fin_sent = false;
    let mut peer_fin = false;

    let mut rto_tick = interval(Duration::from_millis(200));
    rto_tick.set_missed_tick_behavior(MissedTickBehavior::Skip);
    let mut last_activity = Instant::now();

    loop {
        // Flush staged writes within peer receive window
        while let Some(front) = send_staging.front() {
            let in_flight = snd_nxt.wrapping_sub(snd_una);
            if in_flight.saturating_add(front.len() as u32) > peer_wnd.max(TCP_MSS as u32)
                || unacked.len() >= 32
            {
                break;
            }
            let chunk = send_staging.pop_front().unwrap();
            let seq = snd_nxt;
            snd_nxt = snd_nxt.wrapping_add(chunk.len() as u32);
            let pkt = build_tcp_ipv4_packet(
                mux.local_ip,
                key.local_port,
                key.remote_ip,
                key.remote_port,
                seq,
                rcv_nxt,
                FLAG_PSH | FLAG_ACK,
                TCP_RCV_WND,
                None,
                &chunk,
            );
            let _ = mux.sink.send_l3(Bytes::from(pkt)).await;
            unacked.push_back(UnackedSeg {
                seq,
                flags: FLAG_PSH | FLAG_ACK,
                payload: chunk,
                sent_at: Instant::now(),
                retries: 0,
            });
            last_activity = Instant::now();
        }

        if fin_queued && !fin_sent && send_staging.is_empty() {
            let seq = snd_nxt;
            snd_nxt = snd_nxt.wrapping_add(1);
            let pkt = build_tcp_ipv4_packet(
                mux.local_ip,
                key.local_port,
                key.remote_ip,
                key.remote_port,
                seq,
                rcv_nxt,
                FLAG_FIN | FLAG_ACK,
                TCP_RCV_WND,
                None,
                &[],
            );
            let _ = mux.sink.send_l3(Bytes::from(pkt)).await;
            unacked.push_back(UnackedSeg {
                seq,
                flags: FLAG_FIN | FLAG_ACK,
                payload: Bytes::new(),
                sent_at: Instant::now(),
                retries: 0,
            });
            fin_sent = true;
        }

        if fin_sent && peer_fin && unacked.is_empty() {
            break;
        }

        tokio::select! {
            biased;
            seg_opt = seg_rx.recv() => {
                let Some(seg) = seg_opt else { break; };
                last_activity = Instant::now();

                if (seg.flags & FLAG_RST) != 0 {
                    let _ = read_tx.send(Err(io::Error::new(
                        io::ErrorKind::ConnectionReset,
                        "peer sent TCP RST",
                    ))).await;
                    break;
                }

                if (seg.flags & FLAG_ACK) != 0 {
                    peer_wnd = u32::from(seg.wnd).max(TCP_MSS as u32);
                    if seq_gt(seg.ack, snd_una) && !seq_gt(seg.ack, snd_nxt) {
                        snd_una = seg.ack;
                        while let Some(front) = unacked.front() {
                            let seg_len = front.payload.len() as u32
                                + u32::from((front.flags & FLAG_FIN) != 0);
                            let end_seq = front.seq.wrapping_add(seg_len);
                            if !seq_gt(end_seq, snd_una) {
                                unacked.pop_front();
                            } else {
                                break;
                            }
                        }
                    }
                }

                let mut need_ack = false;
                let seg_payload_len = seg.payload.len() as u32;
                if seg_payload_len > 0 && !peer_fin {
                    let seg_end = seg.seq.wrapping_add(seg_payload_len);
                    if !seq_gt(seg.seq, rcv_nxt) && seq_gt(seg_end, rcv_nxt) {
                        let skip = rcv_nxt.wrapping_sub(seg.seq) as usize;
                        let fresh = seg.payload.slice(skip..);
                        rcv_nxt = rcv_nxt.wrapping_add(fresh.len() as u32);
                        if read_tx.send(Ok(fresh)).await.is_err() {
                            break;
                        }
                        while let Some((&ooo_seq, _)) = ooo_map.iter().next() {
                            if seq_gt(ooo_seq, rcv_nxt) {
                                break;
                            }
                            let ooo_data = ooo_map.remove(&ooo_seq).unwrap();
                            let ooo_end = ooo_seq.wrapping_add(ooo_data.len() as u32);
                            if seq_gt(ooo_end, rcv_nxt) {
                                let off = rcv_nxt.wrapping_sub(ooo_seq) as usize;
                                let tail = ooo_data.slice(off..);
                                rcv_nxt = rcv_nxt.wrapping_add(tail.len() as u32);
                                let _ = read_tx.send(Ok(tail)).await;
                            }
                        }
                        need_ack = true;
                    } else if seq_gt(seg.seq, rcv_nxt) {
                        if ooo_map.len() < MAX_OOO_SEGMENTS {
                            ooo_map.entry(seg.seq).or_insert(seg.payload);
                        }
                        need_ack = true;
                    } else {
                        // Duplicate old segment -> re-ACK current rcv_nxt
                        need_ack = true;
                    }
                }

                if (seg.flags & FLAG_FIN) != 0 {
                    let fin_seq = seg.seq.wrapping_add(seg_payload_len);
                    if fin_seq == rcv_nxt {
                        rcv_nxt = rcv_nxt.wrapping_add(1);
                        peer_fin = true;
                        need_ack = true;
                        // Signal EOF to reader by dropping sender copy or letting channel drain
                    }
                }

                if need_ack {
                    let ack_pkt = build_tcp_ipv4_packet(
                        mux.local_ip,
                        key.local_port,
                        key.remote_ip,
                        key.remote_port,
                        snd_nxt,
                        rcv_nxt,
                        FLAG_ACK,
                        TCP_RCV_WND,
                        None,
                        &[],
                    );
                    let _ = mux.sink.send_l3(Bytes::from(ack_pkt)).await;
                    if peer_fin && !fin_queued {
                        // Close read side cleanly so AsyncRead returns EOF
                        break;
                    }
                }
            }
            cmd_opt = cmd_rx.recv(), if !fin_queued => {
                match cmd_opt {
                    Some(AppTcpCommand::Write(mut bytes)) => {
                        while !bytes.is_empty() {
                            let n = bytes.len().min(TCP_MSS);
                            send_staging.push_back(bytes.split_to(n));
                        }
                    }
                    Some(AppTcpCommand::Shutdown) => {
                        fin_queued = true;
                    }
                    Some(AppTcpCommand::Abort) | None => {
                        let rst = build_tcp_ipv4_packet(
                            mux.local_ip,
                            key.local_port,
                            key.remote_ip,
                            key.remote_port,
                            snd_nxt,
                            rcv_nxt,
                            FLAG_RST | FLAG_ACK,
                            0,
                            None,
                            &[],
                        );
                        let _ = mux.sink.send_l3(Bytes::from(rst)).await;
                        break;
                    }
                }
            }
            _ = rto_tick.tick() => {
                let now = Instant::now();
                if now.duration_since(last_activity) > Duration::from_secs(45) {
                    break;
                }
                if let Some(front) = unacked.front_mut() {
                    let rto = Duration::from_millis(420u64.saturating_mul(1u64 << front.retries.min(3)));
                    if now.duration_since(front.sent_at) >= rto {
                        if front.retries >= 5 {
                            let _ = read_tx.send(Err(io::Error::new(
                                io::ErrorKind::TimedOut,
                                "in-tunnel TCP retransmission limit exceeded",
                            ))).await;
                            break;
                        }
                        front.retries += 1;
                        front.sent_at = now;
                        let pkt = build_tcp_ipv4_packet(
                            mux.local_ip,
                            key.local_port,
                            key.remote_ip,
                            key.remote_port,
                            front.seq,
                            rcv_nxt,
                            front.flags,
                            TCP_RCV_WND,
                            None,
                            &front.payload,
                        );
                        let _ = mux.sink.send_l3(Bytes::from(pkt)).await;
                    }
                }
            }
        }
    }

    drop(read_tx);
    mux.remove_tcp_flow(key);
}

#[inline]
fn seq_gt(a: u32, b: u32) -> bool {
    (a.wrapping_sub(b) as i32) > 0
}

#[allow(clippy::too_many_arguments)]
pub fn build_tcp_ipv4_packet(
    src_ip: Ipv4Addr,
    src_port: u16,
    dst_ip: Ipv4Addr,
    dst_port: u16,
    seq: u32,
    ack: u32,
    flags: u8,
    window: u16,
    mss_opt: Option<u16>,
    payload: &[u8],
) -> Vec<u8> {
    let tcp_hdr_len = if mss_opt.is_some() { 24usize } else { 20usize };
    let total_len = (20 + tcp_hdr_len + payload.len()) as u16;
    let mut pkt = Vec::with_capacity(usize::from(total_len));

    // IPv4 Header
    pkt.push(0x45);
    pkt.push(0x00);
    pkt.extend_from_slice(&total_len.to_be_bytes());
    pkt.extend_from_slice(&0u16.to_be_bytes());
    pkt.extend_from_slice(&0x4000u16.to_be_bytes()); // DF
    pkt.push(64);
    pkt.push(6); // TCP
    pkt.extend_from_slice(&[0, 0]);
    pkt.extend_from_slice(&src_ip.octets());
    pkt.extend_from_slice(&dst_ip.octets());
    let ip_csum = ipv4_header_checksum(&pkt[0..20]);
    pkt[10..12].copy_from_slice(&ip_csum.to_be_bytes());

    // TCP Header
    pkt.extend_from_slice(&src_port.to_be_bytes());
    pkt.extend_from_slice(&dst_port.to_be_bytes());
    pkt.extend_from_slice(&seq.to_be_bytes());
    pkt.extend_from_slice(&ack.to_be_bytes());
    pkt.push(((tcp_hdr_len / 4) as u8) << 4);
    pkt.push(flags);
    pkt.extend_from_slice(&window.to_be_bytes());
    pkt.extend_from_slice(&[0, 0]); // TCP checksum placeholder
    pkt.extend_from_slice(&[0, 0]); // urgent ptr
    if let Some(mss) = mss_opt {
        pkt.extend_from_slice(&[2, 4]);
        pkt.extend_from_slice(&mss.to_be_bytes());
    }
    pkt.extend_from_slice(payload);

    let tcp_csum = transport_checksum_v4(src_ip, dst_ip, 6, &pkt[20..]);
    pkt[36..38].copy_from_slice(&tcp_csum.to_be_bytes());
    pkt
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    struct ChannelSink(mpsc::UnboundedSender<Bytes>);

    #[async_trait::async_trait]
    impl L3PacketSink for ChannelSink {
        async fn send_l3(&self, packet: Bytes) -> Result<(), String> {
            self.0.send(packet).map_err(|e| e.to_string())
        }
    }

    #[tokio::test]
    async fn in_tunnel_tcp_completes_handshake_and_roundtrips_payload() {
        let client_ip = Ipv4Addr::new(172, 16, 0, 2);
        let server_ip = Ipv4Addr::new(198, 51, 100, 10);
        let server_port = 853u16;

        let (tx, mut rx) = mpsc::unbounded_channel::<Bytes>();
        let mux = InTunnelNetMux::new(client_ip, Arc::new(ChannelSink(tx)));
        let mux_peer = Arc::clone(&mux);

        // Simulated remote TCP server on the tunnel wire
        tokio::spawn(async move {
            // 1. Expect SYN
            let syn = rx.recv().await.unwrap();
            let cli_port = u16::from_be_bytes([syn[20], syn[21]]);
            let cli_seq = u32::from_be_bytes([syn[24], syn[25], syn[26], syn[27]]);
            assert_eq!(syn[33] & FLAG_SYN, FLAG_SYN);

            let srv_iss = 900_000u32;
            let syn_ack = build_tcp_ipv4_packet(
                server_ip,
                server_port,
                client_ip,
                cli_port,
                srv_iss,
                cli_seq.wrapping_add(1),
                FLAG_SYN | FLAG_ACK,
                32768,
                None,
                &[],
            );
            assert!(mux_peer.try_consume_inbound(&syn_ack));

            // 2. Skip handshake ACK and read data PSH|ACK
            loop {
                let pkt = rx.recv().await.unwrap();
                let data_off = 20 + usize::from(pkt[32] >> 4) * 4;
                if pkt.len() > data_off {
                    let payload = &pkt[data_off..];
                    assert_eq!(payload, b"ping-dns");
                    let next_cli_seq = cli_seq.wrapping_add(1 + payload.len() as u32);
                    let reply = build_tcp_ipv4_packet(
                        server_ip,
                        server_port,
                        client_ip,
                        cli_port,
                        srv_iss.wrapping_add(1),
                        next_cli_seq,
                        FLAG_PSH | FLAG_ACK | FLAG_FIN,
                        32768,
                        None,
                        b"pong-dns",
                    );
                    assert!(mux_peer.try_consume_inbound(&reply));
                    break;
                }
            }
        });

        let mut stream = mux
            .connect_tcp(SocketAddrV4::new(server_ip, server_port), Duration::from_secs(2))
            .await
            .unwrap();
        stream.write_all(b"ping-dns").await.unwrap();
        let mut out = Vec::new();
        stream.read_to_end(&mut out).await.unwrap();
        assert_eq!(out, b"pong-dns");
    }
}

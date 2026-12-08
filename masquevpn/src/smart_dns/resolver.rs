//! Asynchronous DoH / DoT Smart DNS resolver pool with warm HTTP/2 multiplexing,
//! bounded concurrency, LRU TTL caching, startup health warmup, and dual-path
//! egress (`InTunnel` over MASQUE L3 -> `ProtectedDirect` with TLS split).

use std::collections::{HashMap, VecDeque};
use std::io;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, SocketAddrV4};
use std::pin::Pin;
use std::sync::atomic::{AtomicU16, Ordering};
use std::sync::{Arc, Mutex};
use std::task::{Context, Poll};
use std::time::{Duration, Instant};

use bytes::{Bytes, BytesMut};
use http::{Method, Request, Version};
use rustls::pki_types::ServerName;
use rustls::{ClientConfig, RootCertStore};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, ReadBuf};
use tokio::sync::{Semaphore, mpsc};
use tokio::time::timeout;
use tokio_util::sync::CancellationToken;
use usque_transport::{DirectEgressLease, PhysicalSocketPurpose, SocketProtector};

use super::tunnel_tcp::InTunnelNetMux;
use super::wire::{
    DnsQueryPacket, ValidatedDnsResponse, build_a_query, build_udp_ip_packet, extract_ipv4_answers,
    validate_and_rewrite_response,
};
use super::{
    CF_TUNNEL_DNS_V4, SmartDnsConfig, SmartDnsMode, SmartDnsPreset, SmartDnsTelemetry,
    SmartDnsUpstreamSpec, UpstreamProtocolPreference,
};

const MAX_IN_FLIGHT_QUERIES: usize = 32;
const MAX_CACHE_ENTRIES: usize = 1024;
const UPSTREAM_HOST_TTL: Duration = Duration::from_secs(600);
const PER_ATTEMPT_TIMEOUT: Duration = Duration::from_secs(4);
const COOLDOWN_BASE: Duration = Duration::from_secs(15);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum EgressRoute {
    InTunnel,
    ProtectedDirect,
}

#[derive(Debug, Clone)]
struct CachedDnsEntry {
    wire_template: Vec<u8>,
    expires_at: Instant,
}

#[derive(Debug, Clone)]
struct CachedHostIps {
    ips: Vec<Ipv4Addr>,
    expires_at: Instant,
}

struct UpstreamHealth {
    ewma_rtt_ms: u64,
    consecutive_failures: u32,
    cooldown_until: Option<Instant>,
    preferred_route: EgressRoute,
}

impl Default for UpstreamHealth {
    fn default() -> Self {
        Self {
            ewma_rtt_ms: 0,
            consecutive_failures: 0,
            cooldown_until: None,
            preferred_route: EgressRoute::InTunnel,
        }
    }
}

struct UpstreamRuntime {
    spec: SmartDnsUpstreamSpec,
    health: Mutex<UpstreamHealth>,
    warm_h2: tokio::sync::Mutex<Option<h2::client::SendRequest<Bytes>>>,
}

pub struct SmartDnsEngine {
    config: SmartDnsConfig,
    mux: Arc<InTunnelNetMux>,
    protector: Arc<dyn SocketProtector>,
    telemetry: Arc<SmartDnsTelemetry>,
    semaphore: Arc<Semaphore>,
    txid_seq: AtomicU16,
    cache: Mutex<DnsLruCache>,
    host_cache: Mutex<HashMap<String, CachedHostIps>>,
    upstreams: Vec<Arc<UpstreamRuntime>>,
    tls_h2_http1: Arc<ClientConfig>,
    tls_dot: Arc<ClientConfig>,
}

#[derive(Default)]
struct DnsLruCache {
    map: HashMap<(String, u16, u16), CachedDnsEntry>,
    order: VecDeque<(String, u16, u16)>,
}

impl DnsLruCache {
    fn get(&mut self, key: &(String, u16, u16), txid: u16) -> Option<Vec<u8>> {
        let now = Instant::now();
        let entry = self.map.get(key)?;
        if now >= entry.expires_at {
            self.map.remove(key);
            return None;
        }
        let mut wire = entry.wire_template.clone();
        if wire.len() >= 2 {
            wire[0..2].copy_from_slice(&txid.to_be_bytes());
        }
        Some(wire)
    }

    fn insert(&mut self, key: (String, u16, u16), wire_template: Vec<u8>, ttl: Duration) {
        let now = Instant::now();
        if !self.map.contains_key(&key) {
            while self.order.len() >= MAX_CACHE_ENTRIES {
                if let Some(oldest) = self.order.pop_front() {
                    self.map.remove(&oldest);
                }
            }
            self.order.push_back(key.clone());
        }
        self.map.insert(
            key,
            CachedDnsEntry {
                wire_template,
                expires_at: now + ttl,
            },
        );
    }
}

impl SmartDnsEngine {
    pub fn new(
        config: SmartDnsConfig,
        mux: Arc<InTunnelNetMux>,
        protector: Arc<dyn SocketProtector>,
        telemetry: Arc<SmartDnsTelemetry>,
    ) -> Result<Arc<Self>, String> {
        let tls_h2_http1 = Arc::new(build_tls_config(vec![
            b"h2".to_vec(),
            b"http/1.1".to_vec(),
        ])?);
        let tls_dot = Arc::new(build_tls_config(vec![b"dot".to_vec()])?);

        let upstreams = config
            .upstreams
            .iter()
            .cloned()
            .map(|spec| {
                Arc::new(UpstreamRuntime {
                    spec,
                    health: Mutex::new(UpstreamHealth::default()),
                    warm_h2: tokio::sync::Mutex::new(None),
                })
            })
            .collect();

        Ok(Arc::new(Self {
            config,
            mux,
            protector,
            telemetry,
            semaphore: Arc::new(Semaphore::new(MAX_IN_FLIGHT_QUERIES)),
            txid_seq: AtomicU16::new(0x2100),
            cache: Mutex::new(DnsLruCache::default()),
            host_cache: Mutex::new(HashMap::new()),
            upstreams,
            tls_h2_http1,
            tls_dot,
        }))
    }

    pub fn config(&self) -> &SmartDnsConfig {
        &self.config
    }

    /// Spawns a non-blocking startup probe so the fastest live AI-DNS server
    /// is warmed up and telemetry (`activeDnsProvider`, `dnsLatencyMs`) is populated.
    pub fn spawn_warmup(self: &Arc<Self>, cancel: CancellationToken) {
        if self.config.mode == SmartDnsMode::Standard || self.upstreams.is_empty() {
            return;
        }
        let engine = Arc::clone(self);
        tokio::spawn(async move {
            tokio::select! {
                biased;
                _ = cancel.cancelled() => {}
                _ = engine.warmup_upstreams() => {}
            }
        });
    }

    async fn warmup_upstreams(&self) {
        let Some(probe_query) = build_a_query("chatgpt.com", 0x51a7) else {
            return;
        };
        let probe_count = if self.config.preset == SmartDnsPreset::Auto {
            self.upstreams.len().min(3)
        } else {
            1
        };
        for upstream in self.upstreams.iter().take(probe_count) {
            if self.query_single_upstream(upstream, &probe_query, 0x51a7).await.is_ok()
                && self.config.preset != SmartDnsPreset::Auto
            {
                break;
            }
        }
    }

    /// Dispatches an intercepted TUN DNS packet asynchronously without stalling
    /// the L3 packet pump. Completed replies are pushed to `tun_reply_tx`.
    pub fn spawn_query(
        self: &Arc<Self>,
        query: DnsQueryPacket,
        tun_reply_tx: mpsc::Sender<Bytes>,
        cancel: CancellationToken,
    ) {
        let cache_key = (query.qname.clone(), query.qtype, query.qclass);
        if let Ok(mut cache) = self.cache.lock()
            && let Some(hit) = cache.get(&cache_key, query.txid)
        {
            let pkt = build_udp_ip_packet(
                query.server_ip,
                query.server_port,
                query.client_ip,
                query.client_port,
                &hit,
            );
            if !pkt.is_empty() {
                let _ = tun_reply_tx.try_send(Bytes::from(pkt));
                return;
            }
        }

        let Ok(permit) = Arc::clone(&self.semaphore).try_acquire_owned() else {
            return;
        };
        let engine = Arc::clone(self);
        tokio::spawn(async move {
            let _permit = permit;
            let resolved = tokio::select! {
                biased;
                _ = cancel.cancelled() => return,
                res = engine.resolve_wire(&query, &cache_key) => res,
            };
            if let Some(dns_wire) = resolved {
                let pkt = build_udp_ip_packet(
                    query.server_ip,
                    query.server_port,
                    query.client_ip,
                    query.client_port,
                    &dns_wire,
                );
                if !pkt.is_empty() {
                    let _ = tun_reply_tx.send(Bytes::from(pkt)).await;
                }
            }
        });
    }

    async fn resolve_wire(
        &self,
        query: &DnsQueryPacket,
        cache_key: &(String, u16, u16),
    ) -> Option<Vec<u8>> {
        let ordered = self.ordered_candidates();
        for upstream in &ordered {
            if let Ok(validated) = self
                .query_single_upstream(upstream, &query.wire_query, query.txid)
                .await
            {
                if let Ok(mut cache) = self.cache.lock() {
                    cache.insert(cache_key.clone(), validated.wire.clone(), validated.ttl);
                }
                return Some(validated.wire);
            }
        }

        self.telemetry.record_failure();

        // Safety net: if every Smart DNS upstream is unreachable, fall back to
        // 1.1.1.1 inside the MASQUE tunnel so Android never loses connectivity.
        if let Ok(fallback) = self
            .mux
            .query_udp(
                SocketAddrV4::new(CF_TUNNEL_DNS_V4, 53),
                &query.wire_query,
                Duration::from_millis(1800),
            )
            .await
            && fallback.len() >= 12
        {
            let mut out = fallback;
            out[0..2].copy_from_slice(&query.txid.to_be_bytes());
            return Some(out);
        }
        None
    }

    fn ordered_candidates(&self) -> Vec<Arc<UpstreamRuntime>> {
        let now = Instant::now();
        let mut active = Vec::with_capacity(self.upstreams.len());
        let mut cooling = Vec::new();

        for (idx, up) in self.upstreams.iter().enumerate() {
            let (in_cooldown, score) = match up.health.lock() {
                Ok(h) => {
                    let cd = h.cooldown_until.is_some_and(|until| until > now);
                    let s = if self.config.preset == SmartDnsPreset::Auto && h.ewma_rtt_ms > 0 {
                        h.ewma_rtt_ms
                    } else {
                        // Preserve deterministic preset priority when unprobed or manually selected
                        10_000 + (idx as u64) * 100
                    };
                    (cd, s)
                }
                Err(_) => (false, 10_000 + idx as u64),
            };
            if in_cooldown {
                cooling.push((score, Arc::clone(up)));
            } else {
                active.push((score, Arc::clone(up)));
            }
        }

        if self.config.preset == SmartDnsPreset::Auto {
            active.sort_by_key(|(score, _)| *score);
        }
        let mut out: Vec<Arc<UpstreamRuntime>> = active.into_iter().map(|(_, u)| u).collect();
        out.extend(cooling.into_iter().map(|(_, u)| u));
        out
    }

    async fn query_single_upstream(
        &self,
        upstream: &UpstreamRuntime,
        wire_query: &[u8],
        request_txid: u16,
    ) -> Result<ValidatedDnsResponse, String> {
        let started = Instant::now();
        let ips = self.resolve_upstream_ips(&upstream.spec.host).await?;
        let preferred_route = upstream
            .health
            .lock()
            .ok()
            .map(|h| h.preferred_route)
            .unwrap_or(EgressRoute::InTunnel);

        let routes = match preferred_route {
            EgressRoute::InTunnel => [EgressRoute::InTunnel, EgressRoute::ProtectedDirect],
            EgressRoute::ProtectedDirect => [EgressRoute::ProtectedDirect, EgressRoute::InTunnel],
        };

        let mut last_err = String::from("no Smart DNS transport succeeded");
        for route in routes {
            match timeout(
                PER_ATTEMPT_TIMEOUT,
                self.exchange_on_route(upstream, &ips, route, wire_query, request_txid),
            )
            .await
            {
                Ok(Ok(validated)) => {
                    let rtt_ms = started.elapsed().as_millis() as u64;
                    if let Ok(mut h) = upstream.health.lock() {
                        h.consecutive_failures = 0;
                        h.cooldown_until = None;
                        h.preferred_route = route;
                        h.ewma_rtt_ms = if h.ewma_rtt_ms == 0 {
                            rtt_ms.max(1)
                        } else {
                            (h.ewma_rtt_ms * 3 + rtt_ms.max(1)) / 4
                        };
                    }
                    self.telemetry.record_success(&upstream.spec.label, rtt_ms);
                    return Ok(validated);
                }
                Ok(Err(err)) => {
                    last_err = err;
                }
                Err(_) => {
                    last_err = format!("{} timed out on {route:?}", upstream.spec.label);
                }
            }
        }

        if let Ok(mut h) = upstream.health.lock() {
            h.consecutive_failures = h.consecutive_failures.saturating_add(1);
            let mult = 1u32 << h.consecutive_failures.min(3);
            h.cooldown_until = Some(Instant::now() + COOLDOWN_BASE * mult);
        }
        Err(last_err)
    }

    async fn exchange_on_route(
        &self,
        upstream: &UpstreamRuntime,
        ips: &[Ipv4Addr],
        route: EgressRoute,
        wire_query: &[u8],
        request_txid: u16,
    ) -> Result<ValidatedDnsResponse, String> {
        let first_ip = *ips.first().ok_or_else(|| "no upstream IP".to_owned())?;
        match upstream.spec.preference {
            UpstreamProtocolPreference::DohOnly => {
                let raw = self.query_doh(upstream, first_ip, route, wire_query).await?;
                validate_and_rewrite_response(&raw, request_txid).map_err(|e| e.to_owned())
            }
            UpstreamProtocolPreference::DotOnly => {
                let raw = self.query_dot(upstream, first_ip, route, wire_query).await?;
                validate_and_rewrite_response(&raw, request_txid).map_err(|e| e.to_owned())
            }
            UpstreamProtocolPreference::DohWithDotFallback => {
                match self.query_doh(upstream, first_ip, route, wire_query).await {
                    Ok(raw) => validate_and_rewrite_response(&raw, request_txid)
                        .map_err(|e| e.to_owned()),
                    Err(_) => {
                        let raw = self.query_dot(upstream, first_ip, route, wire_query).await?;
                        validate_and_rewrite_response(&raw, request_txid).map_err(|e| e.to_owned())
                    }
                }
            }
        }
    }

    async fn query_doh(
        &self,
        upstream: &UpstreamRuntime,
        ip: Ipv4Addr,
        route: EgressRoute,
        wire_query: &[u8],
    ) -> Result<Vec<u8>, String> {
        // 1. Try warm multiplexed HTTP/2 session first when on InTunnel
        if route == EgressRoute::InTunnel {
            let cached_sender = {
                let guard = upstream.warm_h2.lock().await;
                guard.clone()
            };
            if let Some(sender) = cached_sender {
                match send_doh_h2_request(sender, &upstream.spec, wire_query).await {
                    Ok(resp) => return Ok(resp),
                    Err(_) => {
                        let mut guard = upstream.warm_h2.lock().await;
                        *guard = None;
                    }
                }
            }
        }

        // 2. Establish fresh TLS connection on the requested route
        let stream = self
            .connect_transport_stream(ip, upstream.spec.doh_port, route)
            .await?;
        let connector = tokio_rustls::TlsConnector::from(Arc::clone(&self.tls_h2_http1));
        let server_name = ServerName::try_from(upstream.spec.host.clone())
            .map_err(|_| format!("invalid TLS SNI: {}", upstream.spec.host))?;
        let mut tls = connector
            .connect(server_name, stream)
            .await
            .map_err(|e| format!("DoH TLS handshake failed: {e}"))?;

        let negotiated_h2 = tls.get_ref().1.alpn_protocol() == Some(b"h2");
        if negotiated_h2 {
            let (sender, conn) = h2::client::Builder::new()
                .handshake(tls)
                .await
                .map_err(|e| format!("DoH H2 handshake failed: {e}"))?;
            tokio::spawn(async move {
                let _ = conn.await;
            });
            if route == EgressRoute::InTunnel {
                let mut guard = upstream.warm_h2.lock().await;
                *guard = Some(sender.clone());
            }
            send_doh_h2_request(sender, &upstream.spec, wire_query).await
        } else {
            send_doh_http1_request(&mut tls, &upstream.spec, wire_query).await
        }
    }

    async fn query_dot(
        &self,
        upstream: &UpstreamRuntime,
        ip: Ipv4Addr,
        route: EgressRoute,
        wire_query: &[u8],
    ) -> Result<Vec<u8>, String> {
        let stream = self
            .connect_transport_stream(ip, upstream.spec.dot_port, route)
            .await?;
        let connector = tokio_rustls::TlsConnector::from(Arc::clone(&self.tls_dot));
        let server_name = ServerName::try_from(upstream.spec.host.clone())
            .map_err(|_| format!("invalid TLS SNI: {}", upstream.spec.host))?;
        let mut tls = connector
            .connect(server_name, stream)
            .await
            .map_err(|e| format!("DoT TLS handshake failed: {e}"))?;

        let len = u16::try_from(wire_query.len()).map_err(|_| "DNS query too large".to_owned())?;
        let mut framed = Vec::with_capacity(2 + wire_query.len());
        framed.extend_from_slice(&len.to_be_bytes());
        framed.extend_from_slice(wire_query);
        tls.write_all(&framed)
            .await
            .map_err(|e| format!("DoT write failed: {e}"))?;
        tls.flush()
            .await
            .map_err(|e| format!("DoT flush failed: {e}"))?;

        let mut len_buf = [0u8; 2];
        tls.read_exact(&mut len_buf)
            .await
            .map_err(|e| format!("DoT read length failed: {e}"))?;
        let resp_len = usize::from(u16::from_be_bytes(len_buf));
        if !(12..=4096).contains(&resp_len) {
            return Err("DoT response length out of bounds".to_owned());
        }
        let mut resp = vec![0u8; resp_len];
        tls.read_exact(&mut resp)
            .await
            .map_err(|e| format!("DoT read body failed: {e}"))?;
        let _ = tls.shutdown().await;
        Ok(resp)
    }

    async fn connect_transport_stream(
        &self,
        ip: Ipv4Addr,
        port: u16,
        route: EgressRoute,
    ) -> Result<BoxedAsyncStream, String> {
        match route {
            EgressRoute::InTunnel => {
                let s = self
                    .mux
                    .connect_tcp(SocketAddrV4::new(ip, port), Duration::from_millis(2400))
                    .await
                    .map_err(|e| format!("in-tunnel TCP failed: {e}"))?;
                Ok(Box::pin(s))
            }
            EgressRoute::ProtectedDirect => {
                let addr = SocketAddr::V4(SocketAddrV4::new(ip, port));
                let generation = self.protector.network_generation().unwrap_or_default();
                let (prepared, lease) = self
                    .protector
                    .prepare_tcp(addr, PhysicalSocketPurpose::DirectDns, generation)
                    .await?;
                let tcp = timeout(Duration::from_millis(2400), prepared.connect(addr))
                    .await
                    .map_err(|_| "protected TCP connect timed out".to_owned())?
                    .map_err(|e| format!("protected TCP connect failed: {e}"))?;
                let _ = tcp.set_nodelay(true);
                Ok(Box::pin(SplitClientHelloStream {
                    inner: tcp,
                    _lease: lease,
                    split_first_record: true,
                }))
            }
        }
    }

    async fn resolve_upstream_ips(&self, host: &str) -> Result<Vec<Ipv4Addr>, String> {
        if let Ok(ip) = host.parse::<Ipv4Addr>() {
            return Ok(vec![ip]);
        }
        {
            if let Ok(guard) = self.host_cache.lock()
                && let Some(cached) = guard.get(host)
                && Instant::now() < cached.expires_at
            {
                return Ok(cached.ips.clone());
            }
        }

        // Primary: unpoisoned resolution via 1.1.1.1:53 inside MASQUE L3 tunnel
        let txid = self.txid_seq.fetch_add(1, Ordering::Relaxed);
        if let Some(q) = build_a_query(host, txid)
            && let Ok(resp) = self
                .mux
                .query_udp(
                    SocketAddrV4::new(CF_TUNNEL_DNS_V4, 53),
                    &q,
                    Duration::from_millis(1600),
                )
                .await
        {
            let ips = extract_ipv4_answers(&resp);
            if !ips.is_empty() {
                if let Ok(mut guard) = self.host_cache.lock() {
                    guard.insert(
                        host.to_owned(),
                        CachedHostIps {
                            ips: ips.clone(),
                            expires_at: Instant::now() + UPSTREAM_HOST_TTL,
                        },
                    );
                }
                return Ok(ips);
            }
        }

        // Fallback: underlying network resolver filtered for public routable IPv4
        let protector = Arc::clone(&self.protector);
        let host_owned = host.to_owned();
        let resolved = tokio::task::spawn_blocking(move || protector.resolve(&host_owned, 443))
            .await
            .map_err(|e| e.to_string())??;
        let ips: Vec<Ipv4Addr> = resolved
            .into_iter()
            .filter_map(|sa| match sa.ip() {
                IpAddr::V4(v4) if super::wire::is_publicly_routable_ipv4(v4) => Some(v4),
                _ => None,
            })
            .collect();
        if ips.is_empty() {
            return Err(format!("could not resolve public IPv4 for {host}"));
        }
        if let Ok(mut guard) = self.host_cache.lock() {
            guard.insert(
                host.to_owned(),
                CachedHostIps {
                    ips: ips.clone(),
                    expires_at: Instant::now() + UPSTREAM_HOST_TTL,
                },
            );
        }
        Ok(ips)
    }
}

trait AsyncReadWrite: AsyncRead + AsyncWrite + Send + Unpin {}
impl<T: AsyncRead + AsyncWrite + Send + Unpin> AsyncReadWrite for T {}
type BoxedAsyncStream = Pin<Box<dyn AsyncReadWrite>>;

/// Splits the first TLS ClientHello write at byte 2 (`0x16 0x03`) over two TCP
/// segments (`TCP_NODELAY`) so carrier TSPU stateless SNI filters on physical
/// fallback sockets cannot match the Smart DNS hostname.
struct SplitClientHelloStream {
    inner: tokio::net::TcpStream,
    _lease: DirectEgressLease,
    split_first_record: bool,
}

impl AsyncRead for SplitClientHelloStream {
    fn poll_read(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &mut ReadBuf<'_>,
    ) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_read(cx, buf)
    }
}

impl AsyncWrite for SplitClientHelloStream {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &[u8],
    ) -> Poll<io::Result<usize>> {
        if self.split_first_record && buf.len() > 3 && buf[0] == 0x16 {
            match Pin::new(&mut self.inner).poll_write(cx, &buf[..2]) {
                Poll::Ready(Ok(n)) if n > 0 => {
                    self.split_first_record = false;
                    return Poll::Ready(Ok(n));
                }
                other => return other,
            }
        }
        Pin::new(&mut self.inner).poll_write(cx, buf)
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_flush(cx)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

async fn send_doh_h2_request(
    mut sender: h2::client::SendRequest<Bytes>,
    spec: &SmartDnsUpstreamSpec,
    wire_query: &[u8],
) -> Result<Vec<u8>, String> {
    sender = sender
        .ready()
        .await
        .map_err(|e| format!("DoH H2 not ready: {e}"))?;
    let uri = format!("https://{}{}", spec.host, spec.doh_path);
    let req = Request::builder()
        .method(Method::POST)
        .version(Version::HTTP_2)
        .uri(uri)
        .header("accept", "application/dns-message")
        .header("content-type", "application/dns-message")
        .header("content-length", wire_query.len())
        .body(())
        .map_err(|e| e.to_string())?;

    let (resp_fut, mut send_stream) = sender
        .send_request(req, false)
        .map_err(|e| format!("DoH H2 send_request failed: {e}"))?;
    send_stream
        .send_data(Bytes::copy_from_slice(wire_query), true)
        .map_err(|e| format!("DoH H2 send_data failed: {e}"))?;

    let resp = resp_fut
        .await
        .map_err(|e| format!("DoH H2 response failed: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("DoH HTTP status {}", resp.status().as_u16()));
    }

    let mut body = resp.into_body();
    let mut out = BytesMut::new();
    while let Some(chunk) = body.data().await {
        let chunk = chunk.map_err(|e| format!("DoH H2 body error: {e}"))?;
        if out.len().saturating_add(chunk.len()) > 4096 {
            return Err("DoH response exceeded 4096 bytes".to_owned());
        }
        out.extend_from_slice(&chunk);
        let _ = body.flow_control().release_capacity(chunk.len());
    }
    Ok(out.to_vec())
}

async fn send_doh_http1_request<S: AsyncRead + AsyncWrite + Unpin>(
    tls: &mut S,
    spec: &SmartDnsUpstreamSpec,
    wire_query: &[u8],
) -> Result<Vec<u8>, String> {
    let header = format!(
        "POST {} HTTP/1.1\r\nHost: {}\r\nContent-Type: application/dns-message\r\nAccept: application/dns-message\r\nContent-Length: {}\r\nConnection: close\r\n\r\n",
        spec.doh_path,
        spec.host,
        wire_query.len()
    );
    tls.write_all(header.as_bytes())
        .await
        .map_err(|e| e.to_string())?;
    tls.write_all(wire_query).await.map_err(|e| e.to_string())?;
    tls.flush().await.map_err(|e| e.to_string())?;

    let mut raw = Vec::with_capacity(1024);
    tls.take(8192)
        .read_to_end(&mut raw)
        .await
        .map_err(|e| e.to_string())?;
    let Some(hdr_end) = raw.windows(4).position(|w| w == b"\r\n\r\n") else {
        return Err("malformed HTTP/1.1 DoH response".to_owned());
    };
    let status_line = std::str::from_utf8(&raw[..hdr_end]).unwrap_or("");
    if !status_line.starts_with("HTTP/1.1 200") && !status_line.starts_with("HTTP/1.0 200") {
        return Err("non-200 HTTP/1.1 DoH status".to_owned());
    }
    Ok(raw[hdr_end + 4..].to_vec())
}

fn build_tls_config(alpn: Vec<Vec<u8>>) -> Result<ClientConfig, String> {
    let provider = Arc::new(rustls::crypto::ring::default_provider());
    let mut roots = RootCertStore::empty();
    roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    let mut cfg = ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .map_err(|e| e.to_string())?
        .with_root_certificates(roots)
        .with_no_client_auth();
    cfg.alpn_protocols = alpn;
    Ok(cfg)
}

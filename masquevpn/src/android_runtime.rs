// Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
// Copyright (c) 2025 Diniboy1123
// Copyright (c) 2026 GeorgeXie2333
// Isolated pure-L3 MASQUE Android TUN runtime for Mirrly TG Proxy.

use std::sync::{Arc, Mutex, OnceLock};
#[cfg(target_os = "android")]
use std::time::Duration;

use serde::Serialize;
use tokio_util::sync::CancellationToken;

#[cfg(target_os = "android")]
use std::io;
#[cfg(target_os = "android")]
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
#[cfg(target_os = "android")]
use tokio::io::unix::AsyncFd;
#[cfg(target_os = "android")]
use tokio::time::{MissedTickBehavior, interval};
#[cfg(target_os = "android")]
use usque_core::{AddressFamily, Profile, Transport, WarpIdentity};
#[cfg(target_os = "android")]
use usque_transport::{
    ConnectionTelemetry, EndpointPinRefresher, ManagedTunnelRuntime, MasqueTlsIdentity,
    RuntimeHealth, SocketProtector, TransportError,
};

#[cfg(target_os = "android")]
use crate::session_pump::{
    ReadyBatch, ReadyDrainError, ReadyDrainStop, SessionDataEvent, drain_ready_packets,
    next_session_data, wait_pending,
};
#[cfg(target_os = "android")]
use crate::smart_dns::{
    SmartDnsMode, SmartDnsTelemetry,
    resolver::SmartDnsEngine,
    tunnel_tcp::{InTunnelNetMux, L3PacketSink},
    wire::{FastDnsNatTable, OutboundDnsAction, inspect_outbound_packet, maybe_rewrite_inbound_fast_nat},
};
use crate::smart_dns::SmartDnsConfig;
#[cfg(target_os = "android")]
use crate::tun_read_slab::TunReadSlab;
use crate::{AndroidEndpointPinRefresher, AndroidSocketProtector};

#[cfg(target_os = "android")]
struct TunnelL3Sink(usque_transport::ManagedTunnelSender);

#[cfg(target_os = "android")]
#[async_trait::async_trait]
impl L3PacketSink for TunnelL3Sink {
    async fn send_l3(&self, packet: bytes::Bytes) -> Result<(), String> {
        self.0
            .send_owned_packet(packet)
            .await
            .map_err(|e| e.to_string())
    }
}

pub const START_OK: i32 = 0;
pub const START_ALREADY_RUNNING: i32 = 1;
pub const START_INVALID_IDENTITY: i32 = 2;
pub const START_INVALID_CONFIG: i32 = 3;
pub const START_TUN_FAILURE: i32 = 4;
pub const START_TRANSPORT_FAILURE: i32 = 5;
pub const START_PLATFORM_FAILURE: i32 = 6;

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct EngineStatusSnapshot {
    pub phase: String,
    pub transport: Option<String>,
    pub endpoint_family: Option<String>,
    pub ipv4_available: bool,
    pub ipv6_available: bool,
    pub tx_bytes: u64,
    pub rx_bytes: u64,
    pub reconnect_count: u32,
    pub active_dns_provider: Option<String>,
    pub dns_latency_ms: Option<u32>,
    pub active_game_dns_provider: Option<String>,
    pub game_dns_latency_ms: Option<u32>,
    pub smart_dns_queries: u64,
    pub error_code: Option<String>,
    pub error_message: Option<String>,
}

impl EngineStatusSnapshot {
    pub fn disconnected() -> Self {
        Self {
            phase: "disconnected".to_owned(),
            transport: None,
            endpoint_family: None,
            ipv4_available: false,
            ipv6_available: false,
            tx_bytes: 0,
            rx_bytes: 0,
            reconnect_count: 0,
            active_dns_provider: None,
            dns_latency_ms: None,
            active_game_dns_provider: None,
            game_dns_latency_ms: None,
            smart_dns_queries: 0,
            error_code: None,
            error_message: None,
        }
    }

    pub fn preparing() -> Self {
        let mut s = Self::disconnected();
        s.phase = "connecting_h3".to_owned();
        s
    }

    pub fn set_error(&mut self, code: &str, message: impl Into<String>) {
        self.phase = "error".to_owned();
        self.error_code = Some(code.to_owned());
        self.error_message = Some(message.into());
    }
}

#[derive(Debug)]
enum RuntimeCommand {
    AttachTun(i32),
    RequestRecovery,
}

struct EngineHandle {
    cancellation: CancellationToken,
    commands: tokio::sync::mpsc::UnboundedSender<RuntimeCommand>,
    protector: Arc<AndroidSocketProtector>,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    thread: Arc<std::thread::JoinHandle<()>>,
}

static ENGINE: OnceLock<Mutex<Option<EngineHandle>>> = OnceLock::new();
static LAST_ERROR: OnceLock<Mutex<Option<EngineStatusSnapshot>>> = OnceLock::new();

fn engine_slot() -> &'static Mutex<Option<EngineHandle>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

fn last_error_slot() -> &'static Mutex<Option<EngineStatusSnapshot>> {
    LAST_ERROR.get_or_init(|| Mutex::new(None))
}

fn remember_terminal_snapshot(snapshot: EngineStatusSnapshot) {
    if let Ok(mut guard) = last_error_slot().lock() {
        *guard = Some(snapshot);
    }
}

fn clear_last_error() {
    if let Ok(mut guard) = last_error_slot().lock() {
        *guard = None;
    }
}

pub fn current_status_json() -> String {
    let snapshot = engine_slot()
        .lock()
        .ok()
        .and_then(|slot| {
            slot.as_ref()
                .and_then(|h| h.status.lock().ok())
                .map(|s| s.clone())
        })
        .or_else(|| last_error_slot().lock().ok().and_then(|g| g.clone()))
        .unwrap_or_else(EngineStatusSnapshot::disconnected);
    serde_json::to_string(&snapshot).unwrap_or_else(|_| r#"{"phase":"disconnected"}"#.to_owned())
}

pub fn notify_network_changed(generation: u64) {
    if let Ok(slot) = engine_slot().lock()
        && let Some(handle) = slot.as_ref()
    {
        handle.protector.update_generation(generation);
    }
}

pub fn request_recovery() {
    if let Ok(slot) = engine_slot().lock()
        && let Some(handle) = slot.as_ref()
    {
        let _ = handle.commands.send(RuntimeCommand::RequestRecovery);
    }
}

pub fn attach_tun(tun_fd: i32) -> i32 {
    if tun_fd < 0 {
        return START_TUN_FAILURE;
    }
    if let Ok(slot) = engine_slot().lock()
        && let Some(handle) = slot.as_ref()
    {
        if handle.commands.send(RuntimeCommand::AttachTun(tun_fd)).is_ok() {
            return START_OK;
        }
    }
    START_PLATFORM_FAILURE
}

pub fn stop_session() {
    let handle = engine_slot().lock().ok().and_then(|mut slot| slot.take());
    if let Some(handle) = handle {
        handle.cancellation.cancel();
        if let Ok(owned) = Arc::try_unwrap(handle.thread) {
            let _ = owned.join();
        }
    }
}

#[cfg(not(target_os = "android"))]
pub fn start_session(
    _identity: usque_core::WarpIdentity,
    _profile: usque_core::Profile,
    _smart_dns: SmartDnsConfig,
    _tun_fd: i32,
    _protector: Arc<AndroidSocketProtector>,
    _pin_refresher: Arc<AndroidEndpointPinRefresher>,
) -> i32 {
    START_PLATFORM_FAILURE
}

#[cfg(target_os = "android")]
pub fn start_session(
    identity: WarpIdentity,
    profile: Profile,
    smart_dns: SmartDnsConfig,
    tun_fd: i32,
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<AndroidEndpointPinRefresher>,
) -> i32 {
    if tun_fd < 0 {
        return START_TUN_FAILURE;
    }
    let assigned_ipv4 = identity.assigned_ipv4;
    let tls_identity = match MasqueTlsIdentity::from_warp_identity(&identity) {
        Ok(id) => id,
        Err(_) => return START_INVALID_IDENTITY,
    };
    let initial_tun = match duplicate_tun_fd(tun_fd) {
        Ok(fd) => fd,
        Err(_) => return START_TUN_FAILURE,
    };

    let mut engine_guard = match engine_slot().lock() {
        Ok(guard) => guard,
        Err(_) => return START_PLATFORM_FAILURE,
    };
    if engine_guard.is_some() {
        return START_ALREADY_RUNNING;
    }
    clear_last_error();

    let cancellation = CancellationToken::new();
    let status = Arc::new(Mutex::new(EngineStatusSnapshot::preparing()));
    let (started_tx, started_rx) = std::sync::mpsc::sync_channel(1);
    let (command_tx, command_rx) = tokio::sync::mpsc::unbounded_channel();

    let thread_cancel = cancellation.clone();
    let thread_status = Arc::clone(&status);
    let thread_protector = Arc::clone(&protector);

    let spawn_res = std::thread::Builder::new()
        .name("mirrly-masque-rt".to_owned())
        .spawn(move || {
            let runtime = match tokio::runtime::Builder::new_multi_thread()
                .worker_threads(2)
                .enable_all()
                .build()
            {
                Ok(rt) => rt,
                Err(error) => {
                    if let Ok(mut s) = thread_status.lock() {
                        s.set_error("RUNTIME_INIT_FAILED", format!("Tokio runtime failed: {error}"));
                        remember_terminal_snapshot(s.clone());
                    }
                    let _ = started_tx.send(START_PLATFORM_FAILURE);
                    return;
                }
            };

            let status_for_cleanup = Arc::clone(&thread_status);
            runtime.block_on(run_masque_session(
                initial_tun,
                assigned_ipv4,
                profile,
                smart_dns,
                tls_identity,
                thread_protector,
                pin_refresher,
                thread_cancel,
                thread_status,
                started_tx,
                command_rx,
            ));

            if let Ok(s) = status_for_cleanup.lock() {
                if s.phase == "error" {
                    remember_terminal_snapshot(s.clone());
                }
            }
            // Clear stale self handle if thread exits on error/EOF
            if let Ok(mut slot) = engine_slot().lock() {
                if let Some(existing) = slot.as_ref() {
                    if existing.cancellation.is_cancelled()
                        || existing.status.lock().is_ok_and(|s| s.phase == "error")
                    {
                        slot.take();
                    }
                }
            }
        });

    let thread = match spawn_res {
        Ok(handle) => Arc::new(handle),
        Err(_) => return START_PLATFORM_FAILURE,
    };

    let code = match started_rx.recv_timeout(Duration::from_secs(45)) {
        Ok(c) => c,
        Err(_) => {
            cancellation.cancel();
            START_TRANSPORT_FAILURE
        }
    };

    if code == START_OK {
        *engine_guard = Some(EngineHandle {
            cancellation,
            commands: command_tx,
            protector,
            status,
            thread,
        });
    } else {
        cancellation.cancel();
    }
    code
}

#[cfg(target_os = "android")]
#[allow(clippy::too_many_arguments)]
async fn run_masque_session(
    initial_tun: OwnedFd,
    assigned_ipv4: std::net::Ipv4Addr,
    profile: Profile,
    smart_dns_cfg: SmartDnsConfig,
    tls_identity: MasqueTlsIdentity,
    protector: Arc<AndroidSocketProtector>,
    pin_refresher: Arc<AndroidEndpointPinRefresher>,
    cancellation: CancellationToken,
    status: Arc<Mutex<EngineStatusSnapshot>>,
    started_tx: std::sync::mpsc::SyncSender<i32>,
    mut commands: tokio::sync::mpsc::UnboundedReceiver<RuntimeCommand>,
) {
    let mut tun = match register_tun(initial_tun) {
        Ok(fd) => Some(fd),
        Err(error) => {
            if let Ok(mut s) = status.lock() {
                s.set_error("TUN_REGISTER_FAILED", format!("TUN registration failed: {error}"));
            }
            let _ = started_tx.send(START_TUN_FAILURE);
            return;
        }
    };

    let telemetry = ConnectionTelemetry::default();
    let protector_dyn: Arc<dyn SocketProtector> = protector.clone();
    let refresher_dyn: Arc<dyn EndpointPinRefresher> = pin_refresher;

    let startup = Box::pin(ManagedTunnelRuntime::start_with_telemetry(
        &profile,
        tls_identity,
        Arc::clone(&protector_dyn),
        Some(refresher_dyn),
        telemetry,
    ));

    #[cfg(target_os = "android")]
    crate::android_log(
        4,
        "MasqueNativeEngine",
        &format!(
            "Starting ManagedTunnelRuntime: transport={:?}, data_plane={:?}, endpoint_sel={:?}, smart_dns={:?}",
            profile.transport, profile.data_plane, profile.endpoint.selection, smart_dns_cfg.mode
        ),
    );

    let tunnel_res = tokio::select! {
        biased;
        _ = cancellation.cancelled() => {
            let _ = started_tx.send(START_TRANSPORT_FAILURE);
            return;
        }
        res = startup => res,
    };

    let mut tunnel = match tunnel_res {
        Ok(t) => t,
        Err(error) => {
            let failure = error.failure(None, None);
            #[cfg(target_os = "android")]
            crate::android_log(
                6,
                "MasqueNativeEngine",
                &format!(
                    "ManagedTunnelRuntime startup failed: [{}] {error}",
                    failure.code.as_str()
                ),
            );
            if let Ok(mut s) = status.lock() {
                s.set_error(failure.code.as_str(), error.to_string());
                remember_terminal_snapshot(s.clone());
            }
            let _ = started_tx.send(START_TRANSPORT_FAILURE);
            return;
        }
    };

    let sender = match tunnel.packet_sender() {
        Ok(s) => s,
        Err(error) => {
            if let Ok(mut s) = status.lock() {
                s.set_error("TUNNEL_CLOSED", error.to_string());
            }
            let _ = started_tx.send(START_TRANSPORT_FAILURE);
            tunnel.shutdown().await;
            return;
        }
    };

    let dns_mode = smart_dns_cfg.mode;
    let smart_telemetry = SmartDnsTelemetry::new();
    let in_tunnel_mux = InTunnelNetMux::new(assigned_ipv4, Arc::new(TunnelL3Sink(sender.clone())));
    let fast_nat = FastDnsNatTable::new();
    let smart_engine = match SmartDnsEngine::new(
        smart_dns_cfg,
        Arc::clone(&in_tunnel_mux),
        protector_dyn,
        Arc::clone(&smart_telemetry),
    ) {
        Ok(eng) => eng,
        Err(err) => {
            if let Ok(mut s) = status.lock() {
                s.set_error("INVALID_DNS_CONFIG", err);
            }
            let _ = started_tx.send(START_INVALID_CONFIG);
            tunnel.shutdown().await;
            return;
        }
    };
    let (dns_reply_tx, mut dns_reply_rx) = tokio::sync::mpsc::channel::<bytes::Bytes>(64);
    smart_engine.spawn_warmup(cancellation.clone());

    sync_status(&status, &tunnel, dns_mode, &smart_telemetry);
    let _ = started_tx.send(START_OK);

    let mut packet_slab = TunReadSlab::new();
    let mut ticker = interval(Duration::from_millis(500));
    ticker.set_missed_tick_behavior(MissedTickBehavior::Skip);

    let slot_size = usize::from(profile.mtu).max(1500);
    let mut pending_send = std::pin::pin!(None);
    let mut pending_write: Option<bytes::Bytes> = None;

    loop {
        tokio::select! {
            biased;
            _ = cancellation.cancelled() => break,
            cmd = commands.recv() => {
                let Some(cmd) = cmd else { break; };
                match cmd {
                    RuntimeCommand::AttachTun(new_fd) => {
                        pending_send.set(None);
                        pending_write = None;
                        drop(tun.take());
                        match duplicate_tun_fd(new_fd).and_then(register_tun) {
                            Ok(registered) => tun = Some(registered),
                            Err(error) => {
                                if let Ok(mut s) = status.lock() {
                                    s.set_error("TUN_ATTACH_FAILED", format!("Re-attach TUN failed: {error}"));
                                }
                                break;
                            }
                        }
                    }
                    RuntimeCommand::RequestRecovery => {
                        tunnel.request_recovery();
                    }
                }
            }
            event = next_tun_pump_event(
                &mut packet_slab,
                slot_size,
                tun.as_ref(),
                &mut tunnel,
                &in_tunnel_mux,
                &fast_nat,
                &mut dns_reply_rx,
                ticker.tick(),
                &mut pending_send,
                pending_write.as_deref(),
            ) => {
                match event {
                    SessionDataEvent::PreparationError(error) => {
                        if let Ok(mut s) = status.lock() {
                            s.set_error("TUN_SLAB_ERROR", format!("TUN slab error: {error}"));
                        }
                        break;
                    }
                    SessionDataEvent::Sent(result) => {
                        pending_send.set(None);
                        if let Err(error) = result {
                            if let Ok(mut s) = status.lock() {
                                s.set_error("SEND_FAILED", error.to_string());
                            }
                            break;
                        }
                    }
                    SessionDataEvent::Written(result) => {
                        pending_write = None;
                        if let Err(error) = result {
                            if let Ok(mut s) = status.lock() {
                                s.set_error("TUN_WRITE_FAILED", format!("Write TUN failed: {error}"));
                            }
                            break;
                        }
                    }
                    SessionDataEvent::TunRead(read_opt) => {
                        let Some(read_res) = read_opt else { continue; };
                        let len = match read_res {
                            Ok(0) => break,
                            Ok(n) => n,
                            Err(error) => {
                                if let Ok(mut s) = status.lock() {
                                    s.set_error("TUN_READ_FAILED", format!("Read TUN failed: {error}"));
                                }
                                break;
                            }
                        };
                        match packet_slab.take_packet(len) {
                            Ok(packet) => {
                                match inspect_outbound_packet(packet, smart_engine.config(), &fast_nat) {
                                    OutboundDnsAction::PassThrough(pkt)
                                    | OutboundDnsAction::FastNatForward(pkt) => {
                                        let sender = sender.clone();
                                        pending_send.set(Some(async move {
                                            sender.send_mut_packet(pkt).await
                                        }));
                                    }
                                    OutboundDnsAction::DropSilently => {}
                                    OutboundDnsAction::ImmediateTunReply(reply) => {
                                        if pending_write.is_none() {
                                            pending_write = Some(reply);
                                        } else {
                                            let _ = dns_reply_tx.try_send(reply);
                                        }
                                    }
                                    OutboundDnsAction::ResolveViaSmartDns(query) => {
                                        smart_engine.spawn_query(
                                            query,
                                            dns_reply_tx.clone(),
                                            cancellation.clone(),
                                        );
                                    }
                                }
                            }
                            Err(error) => {
                                if let Ok(mut s) = status.lock() {
                                    s.set_error("TUN_PACKET_ERROR", error.to_string());
                                }
                                break;
                            }
                        }
                    }
                    SessionDataEvent::TunnelReceive(recv_opt) => {
                        if let Some(res) = recv_opt {
                            match res {
                                Ok(packet) => {
                                    pending_write = Some(packet);
                                }
                                Err(error) => {
                                    if let Ok(mut s) = status.lock() {
                                        s.set_error("TUNNEL_CLOSED", error.to_string());
                                    }
                                    break;
                                }
                            }
                        }
                    }
                    SessionDataEvent::Tick => {
                        sync_status(&status, &tunnel, dns_mode, &smart_telemetry);
                        if let Some(failure) = tunnel.failure() {
                            if let Ok(mut s) = status.lock() {
                                s.set_error("TUNNEL_FAILURE", failure);
                            }
                            break;
                        }
                    }
                }
            }
        }

        // Batch-drain ready inbound packets into non-blocking TUN for high throughput
        if let Some(tun_ref) = tun.as_ref() {
            let mut batch = ReadyBatch::new();
            let drain = drain_ready_packets(
                &mut pending_write,
                &mut batch,
                || cancellation.is_cancelled(),
                || {
                    if let Ok(dns_pkt) = dns_reply_rx.try_recv() {
                        return Ok(Some(dns_pkt));
                    }
                    loop {
                        match tunnel.try_receive_packet() {
                            Ok(Some(pkt)) => {
                                if in_tunnel_mux.try_consume_inbound(&pkt) {
                                    continue;
                                }
                                break Ok(Some(maybe_rewrite_inbound_fast_nat(pkt, &fast_nat)));
                            }
                            other => break other,
                        }
                    }
                },
                |packet| {
                    tun_ref.try_io(tokio::io::Interest::WRITABLE, |inner| {
                        write_packet_once(inner, packet)
                    })
                },
                Option::<fn(crate::session_pump::ReadyWriteEvent)>::None,
            );
            match drain {
                Ok(ReadyDrainStop::Budget) => tokio::task::yield_now().await,
                Ok(_) => {}
                Err(ReadyDrainError::Receive(error)) => {
                    if let Ok(mut s) = status.lock() {
                        s.set_error("TUNNEL_RECV_FAILED", error.to_string());
                    }
                    cancellation.cancel();
                }
                Err(ReadyDrainError::Write(error)) => {
                    if let Ok(mut s) = status.lock() {
                        s.set_error("TUN_WRITE_FAILED", format!("Write TUN failed: {error}"));
                    }
                    cancellation.cancel();
                }
            }
        }
    }

    cancellation.cancel();
    pending_send.set(None);
    drop(pending_write.take());
    drop(tun.take());
    tunnel.shutdown().await;
}

#[cfg(target_os = "android")]
#[allow(clippy::too_many_arguments)]
async fn next_tun_pump_event<F: std::future::Future<Output = Result<(), TransportError>>>(
    packet_slab: &mut TunReadSlab,
    slot_size: usize,
    tun: Option<&AsyncFd<TunFd>>,
    tunnel: &mut ManagedTunnelRuntime,
    in_tunnel_mux: &InTunnelNetMux,
    fast_nat: &FastDnsNatTable,
    dns_reply_rx: &mut tokio::sync::mpsc::Receiver<bytes::Bytes>,
    tick: impl std::future::Future,
    pending_send: &mut std::pin::Pin<&mut Option<F>>,
    pending_write: Option<&[u8]>,
) -> SessionDataEvent<
    Option<io::Result<usize>>,
    Option<Result<bytes::Bytes, TransportError>>,
    Result<(), TransportError>,
    io::Result<()>,
> {
    let can_read = pending_send.as_ref().get_ref().is_none();
    if let Err(error) = packet_slab.prepare(slot_size) {
        return SessionDataEvent::PreparationError(error);
    }
    let read_buf = packet_slab.read_buffer();
    next_session_data(
        async {
            match tun {
                Some(fd) if can_read => Some(read_packet(fd, read_buf).await),
                _ => {
                    std::future::pending::<()>().await;
                    None
                }
            }
        },
        async {
            if pending_write.is_none() {
                tokio::select! {
                    biased;
                    Some(dns_pkt) = dns_reply_rx.recv() => Some(Ok(dns_pkt)),
                    tun_pkt = async {
                        loop {
                            match tunnel.receive_packet().await {
                                Ok(pkt) => {
                                    if in_tunnel_mux.try_consume_inbound(&pkt) {
                                        continue;
                                    }
                                    return Ok(maybe_rewrite_inbound_fast_nat(pkt, fast_nat));
                                }
                                Err(err) => return Err(err),
                            }
                        }
                    } => Some(tun_pkt),
                }
            } else {
                std::future::pending::<()>().await;
                None
            }
        },
        wait_pending(pending_send.as_mut()),
        async {
            match (tun, pending_write) {
                (Some(fd), Some(pkt)) => write_packet(fd, pkt).await,
                _ => std::future::pending().await,
            }
        },
        tick,
    )
    .await
}

#[cfg(target_os = "android")]
fn sync_status(
    status: &Arc<Mutex<EngineStatusSnapshot>>,
    tunnel: &ManagedTunnelRuntime,
    dns_mode: SmartDnsMode,
    smart_telemetry: &SmartDnsTelemetry,
) {
    let health = tunnel.health();
    let stats = tunnel.statistics();
    let failure = tunnel.failure();
    let path = health.path();
    let transport_str = Some(
        match path.transport {
            Transport::Http3 => "http3",
            Transport::Http2 => "http2",
        }
        .to_owned(),
    );
    let family_str = Some(
        match path.endpoint_family {
            AddressFamily::Ipv4 => "ipv4",
            AddressFamily::Ipv6 => "ipv6",
        }
        .to_owned(),
    );
    let phase_str = match &health {
        RuntimeHealth::Connecting { .. } => match path.transport {
            Transport::Http3 => "connecting_h3",
            Transport::Http2 => "connecting_h2",
        },
        RuntimeHealth::Connected { .. } => "connected",
        RuntimeHealth::Reconnecting { .. } => "reconnecting",
        RuntimeHealth::Failed { .. } => "error",
    };

    if let Ok(mut snap) = status.lock() {
        snap.phase = phase_str.to_owned();
        snap.transport = transport_str;
        snap.endpoint_family = family_str;
        snap.ipv4_available = path.ipv4_available;
        snap.ipv6_available = path.ipv6_available;
        snap.tx_bytes = stats.bytes_sent;
        snap.rx_bytes = stats.bytes_received;
        snap.reconnect_count = health.reconnect_count();
        snap.active_dns_provider = match dns_mode {
            SmartDnsMode::Standard => Some("1.1.1.1".to_owned()),
            SmartDnsMode::SmartAi | SmartDnsMode::FullCustom => smart_telemetry.active_provider(),
        };
        snap.dns_latency_ms = smart_telemetry.last_rtt_ms();
        snap.active_game_dns_provider = match dns_mode {
            SmartDnsMode::Standard => None,
            SmartDnsMode::SmartAi | SmartDnsMode::FullCustom => {
                smart_telemetry.active_game_provider()
            }
        };
        snap.game_dns_latency_ms = match dns_mode {
            SmartDnsMode::Standard => None,
            SmartDnsMode::SmartAi | SmartDnsMode::FullCustom => {
                smart_telemetry.last_game_rtt_ms()
            }
        };
        snap.smart_dns_queries = smart_telemetry.resolved_queries();
        if let RuntimeHealth::Failed { message, failure: f, .. } = &health {
            snap.error_code = Some(f.code.as_str().to_owned());
            snap.error_message = Some(message.clone());
        } else if let Some(msg) = failure {
            snap.error_code = Some("TUNNEL_FAILURE".to_owned());
            snap.error_message = Some(msg);
        }
    }
}

#[cfg(target_os = "android")]
struct TunFd(OwnedFd);

#[cfg(target_os = "android")]
impl AsRawFd for TunFd {
    fn as_raw_fd(&self) -> i32 {
        self.0.as_raw_fd()
    }
}

#[cfg(target_os = "android")]
fn duplicate_tun_fd(raw_fd: i32) -> io::Result<OwnedFd> {
    if raw_fd < 0 {
        return Err(io::Error::from_raw_os_error(libc::EBADF));
    }
    let duped = unsafe { libc::dup(raw_fd) };
    if duped < 0 {
        return Err(io::Error::last_os_error());
    }
    let owned = unsafe { OwnedFd::from_raw_fd(duped) };
    set_nonblocking(&owned)?;
    Ok(owned)
}

#[cfg(target_os = "android")]
fn register_tun(descriptor: OwnedFd) -> io::Result<AsyncFd<TunFd>> {
    unsafe { AsyncFd::register(TunFd(descriptor)) }.map_err(io::Error::from)
}

#[cfg(target_os = "android")]
fn set_nonblocking(fd: &OwnedFd) -> io::Result<()> {
    let flags = unsafe { libc::fcntl(fd.as_raw_fd(), libc::F_GETFL) };
    if flags < 0 {
        return Err(io::Error::last_os_error());
    }
    if unsafe { libc::fcntl(fd.as_raw_fd(), libc::F_SETFL, flags | libc::O_NONBLOCK) } < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(())
}

#[cfg(target_os = "android")]
async fn read_packet(tun: &AsyncFd<TunFd>, packet: &mut [u8]) -> io::Result<usize> {
    loop {
        let mut ready = tun.readable().await?;
        match ready.try_io(|inner| {
            let read = unsafe {
                libc::read(
                    inner.get_ref().as_raw_fd(),
                    packet.as_mut_ptr().cast(),
                    packet.len(),
                )
            };
            if read < 0 {
                Err(io::Error::last_os_error())
            } else {
                Ok(read as usize)
            }
        }) {
            Ok(res) => return res,
            Err(_) => continue,
        }
    }
}

#[cfg(target_os = "android")]
fn write_packet_once(tun: &TunFd, packet: &[u8]) -> io::Result<()> {
    let written = unsafe { libc::write(tun.as_raw_fd(), packet.as_ptr().cast(), packet.len()) };
    if written < 0 {
        Err(io::Error::last_os_error())
    } else if written as usize != packet.len() {
        Err(io::Error::new(
            io::ErrorKind::WriteZero,
            "Android TUN accepted a partial packet",
        ))
    } else {
        Ok(())
    }
}

#[cfg(target_os = "android")]
async fn write_packet(tun: &AsyncFd<TunFd>, packet: &[u8]) -> io::Result<()> {
    loop {
        let mut ready = tun.writable().await?;
        match ready.try_io(|inner| write_packet_once(inner.get_ref(), packet)) {
            Ok(res) => return res,
            Err(_) => continue,
        }
    }
}

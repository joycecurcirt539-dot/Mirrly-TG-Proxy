use std::future::Future;
use std::net::IpAddr;
use std::pin::Pin;
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Duration, SystemTime, UNIX_EPOCH};

use crate::outbound_packet::OutboundPacket;
use bytes::{Bytes, BytesMut};
use tokio::sync::{mpsc, watch};
use tokio::task::JoinHandle;
use tokio::time::{Instant, MissedTickBehavior, interval_at, sleep, timeout};
use tokio_util::sync::CancellationToken;
use usque_core::{
    AddressFamily, IpPolicy, Profile, Transport, TransportFailure, TransportFailureCode,
    TransportPolicy, TransportStage,
};
use usque_protocol::{IpAddressRange, IpPrefix, PeerNetworkState};

use crate::h2::{MasqueTlsIdentity, TransportError};
use crate::h3::H3MigrationResult;
use crate::network_quality::{NetworkQualitySnapshot, spawn_network_quality_sampler_with_counters};
use crate::packet_batch::{
    MAX_PACKET_BATCH_BYTES, PACKET_BATCH_CHANNEL_CAPACITY, PacketBatch, PacketBatchResult,
};
use crate::pin_refresh::EndpointPinRefresher;
use crate::queue_metrics::{
    QueueKind, TrackedReceiver, TrackedSendErrorKind, TrackedSender, tracked_channel,
};
use crate::recovery_policy::RecoveryDecision;
use crate::socket::SocketProtector;
use crate::telemetry::{
    ConnectionAttemptTelemetry, ConnectionEventPath, ConnectionEventType, ConnectionTelemetry,
    ConnectionTimelineSnapshot,
};
use crate::tunnel::{BatchSendFuture, MasqueTunnel};

mod feedback;
mod network_path;
pub(crate) use network_path::ActiveNetworkPath;
mod reconnect;

const HAPPY_EYEBALLS_DELAY: Duration = Duration::from_millis(250);
const PACKET_SEND_TIMEOUT: Duration = Duration::from_secs(10);
const H3_PROBE_INTERVAL: Duration = Duration::from_secs(10 * 60);
const H3_PROBE_JITTER_PERCENT: u64 = 20;
const RAW_PACKET_CHANNEL_CAPACITY: usize = 1_024;
const RAW_PACKET_CHANNEL_BYTE_CAPACITY: usize = RAW_PACKET_CHANNEL_CAPACITY * u16::MAX as usize;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct RuntimePath {
    pub transport: Transport,
    /// Physical address family of the one active MASQUE connection.
    pub endpoint_family: AddressFamily,
    /// CONNECT-IP payload families, independent from `endpoint_family`.
    pub ipv4_available: bool,
    pub ipv6_available: bool,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RuntimeHealth {
    Connecting {
        /// Configuration hint for internal setup, not a selected network path.
        requested: RuntimePath,
        attempt: u32,
    },
    Connected {
        path: RuntimePath,
        reconnect_count: u32,
    },
    Reconnecting {
        last_path: RuntimePath,
        attempt: u32,
        reconnect_count: u32,
        reason: String,
        failure: TransportFailure,
    },
    Failed {
        last_path: RuntimePath,
        reconnect_count: u32,
        message: String,
        failure: TransportFailure,
    },
}

impl RuntimeHealth {
    pub fn path(&self) -> RuntimePath {
        match self {
            Self::Connecting { requested, .. } => *requested,
            Self::Connected { path, .. } => *path,
            Self::Reconnecting { last_path, .. } | Self::Failed { last_path, .. } => *last_path,
        }
    }

    pub fn active_path(&self) -> Option<RuntimePath> {
        match self {
            Self::Connecting { .. } => None,
            _ => Some(self.path()),
        }
    }

    pub fn reconnect_count(&self) -> u32 {
        match self {
            Self::Connecting { .. } => 0,
            Self::Connected {
                reconnect_count, ..
            }
            | Self::Reconnecting {
                reconnect_count, ..
            }
            | Self::Failed {
                reconnect_count, ..
            } => *reconnect_count,
        }
    }
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct TrafficSnapshot {
    pub bytes_sent: u64,
    pub bytes_received: u64,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct ProxyPerformanceSnapshot {
    pub preferred_tcp_buffer_bytes: usize,
    pub total_tcp_buffer_bytes: usize,
    pub preferred_tcp_sockets: usize,
    pub fallback_tcp_sockets: usize,
    pub rejected_tcp_sockets: usize,
    pub http_pool_hits: u64,
    pub http_pool_misses: u64,
    pub http_stale_retries: u64,
    pub http_busy_rejections: u64,
    pub send_queue_high_watermark: u64,
    pub send_queue_drop_count: u64,
    pub fallback_count: u32,
    pub network_change_count: u32,
}

#[derive(Debug, Default)]
pub(crate) struct TrafficCounters {
    sent: AtomicU64,
    received: AtomicU64,
}

impl TrafficCounters {
    pub(crate) fn snapshot(&self) -> TrafficSnapshot {
        TrafficSnapshot {
            bytes_sent: self.sent.load(Ordering::Relaxed),
            bytes_received: self.received.load(Ordering::Relaxed),
        }
    }

    pub(crate) fn record_sent(&self, bytes: usize) {
        self.sent.fetch_add(bytes as u64, Ordering::Relaxed);
    }

    pub(crate) fn record_received(&self, bytes: usize) {
        self.received.fetch_add(bytes as u64, Ordering::Relaxed);
    }
}


/// A reconnecting, single-channel MASQUE runtime for platform TUN adapters.
///
/// Unlike [`PacketStack`], this boundary does not run smoltcp. Packets supplied
/// here originate from the platform TUN; the transport supervisor validates
/// them and decrements TTL/hop-limit immediately before encapsulation.
pub struct ManagedTunnelRuntime {
    network_path: ActiveNetworkPath,
    tcp_packet_budget: Option<watch::Receiver<crate::tcp_packet_budget::TcpPacketBudget>>,
    outgoing: Option<TrackedSender<OutboundPacket>>,
    incoming: TrackedReceiver<PacketBatch>,
    pending_incoming: PacketBatch,
    cancellation: CancellationToken,
    failure: watch::Receiver<Option<String>>,
    health: watch::Receiver<RuntimeHealth>,
    control: watch::Receiver<PeerNetworkState>,
    counters: Arc<TrafficCounters>,
    telemetry: ConnectionTelemetry,
    quality: watch::Receiver<NetworkQualitySnapshot>,
    tasks: Vec<JoinHandle<()>>,
}

/// Protocol-neutral packet boundary for an embedded, in-memory VPN. The
/// producer owns cleanup; the existing mux owns these bounded packet queues.
pub(crate) struct ExternalPacketChannels {
    pub(crate) outgoing: Option<TrackedReceiver<OutboundPacket>>,
    pub(crate) incoming: TrackedSender<PacketBatch>,
    pub(crate) health: watch::Sender<RuntimeHealth>,
    pub(crate) failure: watch::Sender<Option<String>>,
    pub(crate) counters: Arc<TrafficCounters>,
    pub(crate) cancellation: CancellationToken,
}

/// Read-only, cloneable view of a managed tunnel's live state.
///
/// Platform packet pumps own the mutable [`ManagedTunnelRuntime`] so they can
/// receive packets continuously. The Engine control plane retains this
/// monitor to publish health and traffic without sharing mutable tunnel I/O.
#[derive(Clone)]
pub struct ManagedTunnelMonitor {
    network_path: ActiveNetworkPath,
    tcp_packet_budget: Option<watch::Receiver<crate::tcp_packet_budget::TcpPacketBudget>>,
    failure: watch::Receiver<Option<String>>,
    health: watch::Receiver<RuntimeHealth>,
    control: watch::Receiver<PeerNetworkState>,
    counters: Arc<TrafficCounters>,
    telemetry: ConnectionTelemetry,
    quality: watch::Receiver<NetworkQualitySnapshot>,
}

#[derive(Clone)]
pub struct ManagedTunnelSender {
    outgoing: TrackedSender<OutboundPacket>,
    telemetry: ConnectionTelemetry,
}

impl ManagedTunnelSender {
    /// Borrowed convenience path for low-frequency callers. Packet pumps use
    /// [`Self::send_owned_packet`] to retain the source allocation.
    pub async fn send_packet(&self, packet: &[u8]) -> Result<(), TransportError> {
        crate::h2::validate_ip_packet(packet)?;
        self.telemetry
            .network_quality()
            .record_borrowed_to_owned_copy(packet.len());
        self.send_owned_packet(Bytes::copy_from_slice(packet)).await
    }

    pub async fn send_owned_packet(&self, packet: Bytes) -> Result<(), TransportError> {
        self.send_outbound_packet(OutboundPacket::Shared(packet))
            .await
    }

    pub async fn send_mut_packet(&self, packet: BytesMut) -> Result<(), TransportError> {
        self.send_outbound_packet(OutboundPacket::Mutable(packet))
            .await
    }

    async fn send_outbound_packet(&self, packet: OutboundPacket) -> Result<(), TransportError> {
        crate::h2::validate_ip_packet(&packet)?;
        let packet_bytes = packet.len();
        let queued = self
            .outgoing
            .max_capacity()
            .saturating_sub(self.outgoing.capacity());
        self.telemetry.observe_queue_depth(queued);
        self.outgoing
            .send_observed(packet, packet_bytes)
            .await
            .map(|wait| {
                if let Some(wait) = wait {
                    self.telemetry
                        .record_queue_backpressured(QueueKind::TransportOutgoingPackets, wait);
                }
            })
            .map_err(|error| match error.kind {
                TrackedSendErrorKind::Closed
                | TrackedSendErrorKind::Cancelled
                | TrackedSendErrorKind::Full
                | TrackedSendErrorKind::ByteLimit => TransportError::TunnelClosed,
            })
    }
}

impl ManagedTunnelMonitor {
    pub fn continuous_connection(&self) -> bool {
        self.telemetry.continuous_connection()
    }
    pub fn set_continuous_connection(&self, enabled: bool) {
        self.telemetry.set_continuous_connection(enabled);
    }
    pub fn request_recovery(&self) {
        self.telemetry.request_recovery();
    }
    pub async fn wait_until_ready(
        &self,
        cancellation: &CancellationToken,
    ) -> Result<RuntimePath, TransportError> {
        let mut health = self.health.clone();
        loop {
            if cancellation.is_cancelled() {
                return Err(TransportError::TunnelClosed);
            }
            match health.borrow_and_update().clone() {
                RuntimeHealth::Connected { path, .. } => return Ok(path),
                RuntimeHealth::Failed { failure, .. } => {
                    return Err(TransportError::RuntimeFailure(Box::new(failure)));
                }
                RuntimeHealth::Connecting { .. } | RuntimeHealth::Reconnecting { .. } => {}
            }
            tokio::select! {
                biased;
                _ = cancellation.cancelled() => return Err(TransportError::TunnelClosed),
                changed = health.changed() => if changed.is_err() { return Err(TransportError::TunnelClosed); },
            }
        }
    }

    /// A platform guard can outlive a failed initial handshake. This monitor
    /// carries the failure without constructing an IP stack or data channel.
    pub fn failed(path: RuntimePath, error: &TransportError) -> Self {
        let telemetry = ConnectionTelemetry::default();
        Self {
            network_path: ActiveNetworkPath::default(),
            tcp_packet_budget: None,
            failure: watch::channel(Some(error.to_string())).1,
            health: watch::channel(RuntimeHealth::Failed {
                last_path: path,
                reconnect_count: 0,
                message: error.to_string(),
                failure: error.failure(None, None),
            })
            .1,
            control: watch::channel(PeerNetworkState::default()).1,
            counters: Arc::new(TrafficCounters::default()),
            quality: initial_quality_receiver(&telemetry),
            telemetry,
        }
    }
    pub(crate) fn for_streams(
        health: watch::Receiver<RuntimeHealth>,
        counters: Arc<TrafficCounters>,
        telemetry: ConnectionTelemetry,
        quality: watch::Receiver<NetworkQualitySnapshot>,
    ) -> Self {
        Self {
            network_path: ActiveNetworkPath::default(),
            tcp_packet_budget: None,
            failure: watch::channel(None).1,
            health,
            control: watch::channel(PeerNetworkState::default()).1,
            counters,
            telemetry,
            quality,
        }
    }

    #[cfg(test)]
    pub(crate) fn stub() -> Self {
        let path = RuntimePath {
            transport: Transport::Http2,
            endpoint_family: AddressFamily::Ipv4,
            ipv4_available: true,
            ipv6_available: true,
        };
        let (_failure_tx, failure) = watch::channel(None);
        let (_health_tx, health) = watch::channel(RuntimeHealth::Connected {
            path,
            reconnect_count: 0,
        });
        let (_control_tx, control) = watch::channel(PeerNetworkState::default());
        let telemetry = ConnectionTelemetry::default();
        let quality = initial_quality_receiver(&telemetry);
        let network_path = ActiveNetworkPath::default();
        network_path.activate(None);
        Self {
            network_path,
            tcp_packet_budget: None,
            failure,
            health,
            control,
            counters: Arc::new(TrafficCounters::default()),
            telemetry,
            quality,
        }
    }

    pub fn path(&self) -> RuntimePath {
        self.health.borrow().path()
    }

    pub fn health(&self) -> RuntimeHealth {
        self.health.borrow().clone()
    }

    pub fn statistics(&self) -> TrafficSnapshot {
        self.counters.snapshot()
    }

    pub fn failure(&self) -> Option<String> {
        self.failure.borrow().clone()
    }

    pub fn control_state(&self) -> PeerNetworkState {
        self.control.borrow().clone()
    }

    pub fn connection_timeline(&self) -> ConnectionTimelineSnapshot {
        self.telemetry.snapshot()
    }

    pub fn network_quality(&self) -> NetworkQualitySnapshot {
        self.quality.borrow().clone()
    }

    pub fn subscribe_network_quality(&self) -> watch::Receiver<NetworkQualitySnapshot> {
        self.quality.clone()
    }

    pub(crate) fn network_quality_telemetry(&self) -> crate::NetworkQualityTelemetry {
        self.telemetry.network_quality()
    }
}

fn initial_quality_receiver(
    telemetry: &ConnectionTelemetry,
) -> watch::Receiver<NetworkQualitySnapshot> {
    let mut sampler = crate::NetworkQualitySampler::new(telemetry.network_quality());
    watch::channel(sampler.sample()).1
}

impl ManagedTunnelRuntime {
    pub(crate) fn for_external_packets(
        path: RuntimePath,
        transport: crate::NetworkQualityTelemetry,
    ) -> (Self, ExternalPacketChannels) {
        let telemetry = ConnectionTelemetry::with_features(
            crate::telemetry::CONNECTION_TIMELINE_CAPACITY,
            transport.features(),
        );
        let quality = telemetry.network_quality();
        quality.begin_connection(path.transport, path.endpoint_family);
        let cancellation = CancellationToken::new();
        // Two MiB in each direction, independently of the native core queues.
        let (outgoing, outgoing_rx) = tracked_channel(quality.register_queue(
            QueueKind::TransportOutgoingPackets,
            256,
            2 * 1024 * 1024,
        ));
        let (incoming_tx, incoming) = tracked_channel(quality.register_queue(
            QueueKind::TransportToTun,
            256,
            2 * 1024 * 1024,
        ));
        let (failure_tx, failure) = watch::channel(None);
        let (health_tx, health) = watch::channel(RuntimeHealth::Connected {
            path,
            reconnect_count: 0,
        });
        let counters = Arc::new(TrafficCounters::default());
        let (quality, sampler) = crate::network_quality::spawn_external_packet_quality_sampler(
            quality,
            transport,
            counters.clone(),
            cancellation.child_token(),
        );
        (
            Self {
                tcp_packet_budget: None,
                network_path: ActiveNetworkPath::default(),
                outgoing: Some(outgoing),
                incoming,
                pending_incoming: PacketBatch::new(),
                cancellation: cancellation.clone(),
                failure,
                health,
                control: watch::channel(PeerNetworkState::default()).1,
                counters: counters.clone(),
                telemetry,
                quality,
                tasks: vec![sampler],
            },
            ExternalPacketChannels {
                outgoing: Some(outgoing_rx),
                incoming: incoming_tx,
                health: health_tx,
                failure: failure_tx,
                counters,
                cancellation,
            },
        )
    }
    #[cfg(test)]
    pub(crate) fn packet_mux_test_channels(
        outgoing_capacity: usize,
    ) -> (
        Self,
        TrackedReceiver<OutboundPacket>,
        TrackedSender<PacketBatch>,
    ) {
        let telemetry = ConnectionTelemetry::default();
        let quality_snapshot = initial_quality_receiver(&telemetry);
        let quality = telemetry.network_quality();
        let outgoing_metrics = quality.register_queue(
            QueueKind::TransportOutgoingPackets,
            outgoing_capacity,
            outgoing_capacity * u16::MAX as usize,
        );
        let incoming_metrics = quality.register_queue(
            QueueKind::TransportToTun,
            PACKET_BATCH_CHANNEL_CAPACITY,
            PACKET_BATCH_CHANNEL_CAPACITY * MAX_PACKET_BATCH_BYTES,
        );
        let (outgoing, outgoing_rx) = tracked_channel(outgoing_metrics);
        let (incoming_tx, incoming) = tracked_channel(incoming_metrics);
        let (_failure_tx, failure) = watch::channel(None);
        let path = runtime_path(Transport::Http3, AddressFamily::Ipv4);
        let (_health_tx, health) = watch::channel(RuntimeHealth::Connected {
            path,
            reconnect_count: 0,
        });
        let (_control_tx, control) = watch::channel(PeerNetworkState::default());
        (
            Self {
                tcp_packet_budget: None,
                network_path: ActiveNetworkPath::default(),
                outgoing: Some(outgoing),
                incoming,
                pending_incoming: PacketBatch::new(),
                cancellation: CancellationToken::new(),
                failure,
                health,
                control,
                counters: Arc::new(TrafficCounters::default()),
                telemetry,
                quality: quality_snapshot,
                tasks: Vec::new(),
            },
            outgoing_rx,
            incoming_tx,
        )
    }

    pub async fn start(
        profile: &Profile,
        identity: MasqueTlsIdentity,
    ) -> Result<Self, TransportError> {
        Self::start_with_protector(profile, identity, crate::socket::noop_socket_protector()).await
    }

    pub async fn start_with_protector(
        profile: &Profile,
        identity: MasqueTlsIdentity,
        protector: Arc<dyn SocketProtector>,
    ) -> Result<Self, TransportError> {
        Self::start_with_refresh(profile, identity, protector, None).await
    }

    pub async fn start_with_refresh(
        profile: &Profile,
        identity: MasqueTlsIdentity,
        protector: Arc<dyn SocketProtector>,
        pin_refresher: Option<Arc<dyn EndpointPinRefresher>>,
    ) -> Result<Self, TransportError> {
        Self::start_with_network_features(
            profile,
            identity,
            protector,
            pin_refresher,
            crate::PRODUCTION_NETWORK_FEATURES,
        )
        .await
    }

    pub(crate) async fn start_with_network_features(
        profile: &Profile,
        identity: MasqueTlsIdentity,
        protector: Arc<dyn SocketProtector>,
        pin_refresher: Option<Arc<dyn EndpointPinRefresher>>,
        features: crate::NetworkFeatureFlags,
    ) -> Result<Self, TransportError> {
        let telemetry =
            ConnectionTelemetry::with_features(crate::CONNECTION_TIMELINE_CAPACITY, features);
        Self::start_with_telemetry(profile, identity, protector, pin_refresher, telemetry).await
    }

    pub async fn start_with_telemetry(
        profile: &Profile,
        identity: MasqueTlsIdentity,
        protector: Arc<dyn SocketProtector>,
        pin_refresher: Option<Arc<dyn EndpointPinRefresher>>,
        telemetry: ConnectionTelemetry,
    ) -> Result<Self, TransportError> {
        let identity = Arc::new(identity);
        telemetry.reset_attempt();
        let initial = if telemetry.continuous_connection() {
            None
        } else {
            Some(
                connect_initial_with_refresh(
                    profile,
                    identity.clone(),
                    protector.clone(),
                    pin_refresher.as_ref(),
                    &telemetry,
                )
                .await?,
            )
        };
        let (budget_publisher, budget_updates) = crate::tcp_packet_budget::BudgetPublisher::new();
        let initial_health = if let Some((tunnel, family, _, _)) = &initial {
            RuntimeHealth::Connected {
                path: runtime_path(tunnel.transport(), *family),
                reconnect_count: 0,
            }
        } else {
            RuntimeHealth::Connecting {
                requested: RuntimePath {
                    transport: configured_carrier(profile).unwrap_or(Transport::Http3),
                    endpoint_family: if matches!(
                        profile.ip_policy,
                        IpPolicy::Ipv4Only | IpPolicy::PreferIpv4
                    ) {
                        AddressFamily::Ipv4
                    } else {
                        AddressFamily::Ipv6
                    },
                    ipv4_available: false,
                    ipv6_available: false,
                },
                attempt: 0,
            }
        };
        let quality = telemetry.network_quality();
        let outgoing_metrics = quality.register_queue(
            QueueKind::TransportOutgoingPackets,
            RAW_PACKET_CHANNEL_CAPACITY,
            RAW_PACKET_CHANNEL_BYTE_CAPACITY,
        );
        let incoming_metrics = quality.register_queue(
            QueueKind::TransportToTun,
            PACKET_BATCH_CHANNEL_CAPACITY,
            PACKET_BATCH_CHANNEL_CAPACITY * MAX_PACKET_BATCH_BYTES,
        );
        let (outgoing, outgoing_rx) = tracked_channel(outgoing_metrics);
        let (incoming_tx, incoming) = tracked_channel(incoming_metrics);
        let cancellation = CancellationToken::new();
        let (failure_tx, failure) = watch::channel(None);
        let (health_tx, health) = watch::channel(initial_health);
        let (control_tx, control) = watch::channel(PeerNetworkState::default());
        let counters = Arc::new(TrafficCounters::default());
        let (quality_updates, quality_task) = spawn_network_quality_sampler_with_counters(
            quality,
            Arc::clone(&counters),
            cancellation.child_token(),
        );
        let network_path = ActiveNetworkPath::default();
        if let Some((tunnel, _, _, _)) = &initial {
            network_path.activate(
                tunnel
                    .migration_handle()
                    .map(|handle| handle.initial_generation())
                    .or_else(|| protector.network_generation()),
            );
        }
        let mut tasks = vec![
            quality_task,
            tokio::spawn(run_initial_transport_supervisor(
                initial,
                PacketIo::Channel {
                    outgoing: outgoing_rx,
                    incoming: incoming_tx,
                    buffered_outgoing: None,
                },
                SupervisorContext {
                    network_path: network_path.clone(),
                    budget_publisher,
                    profile: profile.clone(),
                    identity,
                    protector,
                    pin_refresher,
                    pin_refresh_attempted: false,
                    cancellation: cancellation.clone(),
                    failure_tx: failure_tx.clone(),
                    health_tx,
                    control_tx,
                    counters: Arc::clone(&counters),
                    telemetry: telemetry.clone(),
                },
            )),
        ];
        let watcher_cancel = cancellation.clone();
        let mut terminal_failure = failure_tx.subscribe();
        tasks.push(tokio::spawn(async move {
            loop {
                if terminal_failure.borrow().is_some() {
                    watcher_cancel.cancel();
                    break;
                }
                if terminal_failure.changed().await.is_err() {
                    break;
                }
            }
        }));

        Ok(Self {
            network_path,
            outgoing: Some(outgoing),
            incoming,
            pending_incoming: PacketBatch::new(),
            cancellation,
            failure,
            health,
            control,
            counters,
            telemetry,
            quality: quality_updates,
            tcp_packet_budget: Some(budget_updates),
            tasks,
        })
    }

    pub async fn send_packet(&self, packet: &[u8]) -> Result<(), TransportError> {
        self.packet_sender()?.send_packet(packet).await
    }

    pub async fn send_owned_packet(&self, packet: Bytes) -> Result<(), TransportError> {
        self.packet_sender()?.send_owned_packet(packet).await
    }

    pub fn packet_sender(&self) -> Result<ManagedTunnelSender, TransportError> {
        Ok(ManagedTunnelSender {
            outgoing: self
                .outgoing
                .as_ref()
                .ok_or(TransportError::TunnelClosed)?
                .clone(),
            telemetry: self.telemetry.clone(),
        })
    }

    pub async fn receive_packet(&mut self) -> Result<Bytes, TransportError> {
        loop {
            if let Some(packet) = self.pending_incoming.pop_front() {
                return Ok(packet);
            }
            self.pending_incoming = self
                .incoming
                .recv()
                .await
                .ok_or(TransportError::TunnelClosed)?;
        }
    }

    pub(crate) async fn receive_batch(&mut self) -> Result<PacketBatch, TransportError> {
        if !self.pending_incoming.is_empty() {
            return Ok(std::mem::take(&mut self.pending_incoming));
        }
        self.incoming
            .recv()
            .await
            .ok_or(TransportError::TunnelClosed)
    }

    pub fn try_receive_packet(&mut self) -> Result<Option<Bytes>, TransportError> {
        loop {
            if let Some(packet) = self.pending_incoming.pop_front() {
                return Ok(Some(packet));
            }
            match self.incoming.try_recv() {
                Ok(batch) => self.pending_incoming = batch,
                Err(mpsc::error::TryRecvError::Empty) => return Ok(None),
                Err(mpsc::error::TryRecvError::Disconnected) => {
                    return Err(TransportError::TunnelClosed);
                }
            }
        }
    }

    pub fn request_recovery(&self) {
        self.telemetry.request_recovery();
    }

    pub fn path(&self) -> RuntimePath {
        self.health.borrow().path()
    }

    pub fn health(&self) -> RuntimeHealth {
        self.health.borrow().clone()
    }

    pub fn statistics(&self) -> TrafficSnapshot {
        self.counters.snapshot()
    }

    pub fn failure(&self) -> Option<String> {
        self.failure.borrow().clone()
    }

    pub fn control_state(&self) -> PeerNetworkState {
        self.control.borrow().clone()
    }

    pub fn connection_timeline(&self) -> ConnectionTimelineSnapshot {
        self.telemetry.snapshot()
    }

    pub fn monitor(&self) -> ManagedTunnelMonitor {
        ManagedTunnelMonitor {
            network_path: self.network_path.clone(),
            tcp_packet_budget: self.tcp_packet_budget.clone(),
            failure: self.failure.clone(),
            health: self.health.clone(),
            control: self.control.clone(),
            counters: Arc::clone(&self.counters),
            telemetry: self.telemetry.clone(),
            quality: self.quality.clone(),
        }
    }

    pub async fn shutdown(&mut self) {
        self.cancel_immediately();
        for task in self.tasks.drain(..) {
            let _ = task.await;
        }
    }

    pub fn cancel_immediately(&mut self) {
        self.outgoing.take();
        self.cancellation.cancel();
        for task in &self.tasks {
            task.abort();
        }
    }
}

impl Drop for ManagedTunnelRuntime {
    fn drop(&mut self) {
        self.cancel_immediately();
    }
}

fn configured_carrier(profile: &Profile) -> Option<Transport> {
    match profile.transport {
        TransportPolicy::Http3 => Some(Transport::Http3),
        TransportPolicy::Http2 => Some(Transport::Http2),
        TransportPolicy::Auto => None,
    }
}

async fn connect_initial_with_refresh(
    profile: &Profile,
    identity: Arc<MasqueTlsIdentity>,
    protector: Arc<dyn SocketProtector>,
    pin_refresher: Option<&Arc<dyn EndpointPinRefresher>>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily, Arc<MasqueTlsIdentity>, bool), TransportError> {
    if telemetry.startup_is_cancelled() {
        return Err(TransportError::TunnelClosed);
    }
    let identity = Arc::new(
        identity
            .as_ref()
            .clone()
            .with_fingerprint(profile.tls_fingerprint),
    );
    match connect_with_policy(
        profile,
        identity.as_ref(),
        Arc::clone(&protector),
        telemetry,
    )
    .await
    {
        Ok((tunnel, family)) => Ok((tunnel, family, identity, false)),
        Err(TransportError::EndpointPinMismatch) => {
            let Some(pin_refresher) = pin_refresher else {
                return Err(TransportError::EndpointPinMismatch);
            };
            let refreshed =
                refresh_pin(profile, pin_refresher, Arc::clone(&protector), telemetry).await?;
            ensure_assignments_unchanged(identity.as_ref(), &refreshed)?;
            ensure_endpoint_pool_unchanged(profile, identity.as_ref(), &refreshed)?;
            let refreshed = Arc::new(refreshed);
            telemetry.begin_pin_retry();
            match connect_with_policy(profile, refreshed.as_ref(), protector, telemetry).await {
                Ok((tunnel, family)) => Ok((tunnel, family, refreshed, true)),
                Err(error) => Err(error.pin_retry_failed(telemetry, configured_carrier(profile))),
            }
        }
        Err(error) => Err(error),
    }
}

pub(crate) async fn refresh_pin(
    profile: &Profile,
    refresher: &Arc<dyn EndpointPinRefresher>,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<MasqueTlsIdentity, TransportError> {
    telemetry.phase(
        ConnectionEventType::PinRefreshStarted,
        Some(TransportError::EndpointPinMismatch.failure(None, None)),
    );
    let refresh = refresher.refresh(protector);
    let operation = async {
        if profile.endpoint.selection == usque_core::EndpointSelection::Automatic {
            timeout(
                usque_core::endpoints::AUTOMATIC_PIN_REFRESH_TIMEOUT,
                refresh,
            )
            .await
            .map_err(|_| {
                TransportError::EndpointPinRefresh(
                    "authenticated endpoint refresh timed out".to_owned(),
                )
            })?
        } else {
            refresh.await
        }
    };
    let refreshed = tokio::select! {
        biased;
        _ = telemetry.startup_cancelled() => Err(TransportError::TunnelClosed),
        result = operation => result,
    };
    match refreshed {
        Ok(refreshed) => {
            telemetry.phase(ConnectionEventType::PinRefreshSucceeded, None);
            Ok(refreshed.with_fingerprint(profile.tls_fingerprint))
        }
        Err(error) => {
            if matches!(error, TransportError::TunnelClosed) {
                return Err(error);
            }
            if matches!(error, TransportError::UnderlyingNetworkChanged) {
                telemetry.phase(
                    ConnectionEventType::NetworkChanged,
                    Some(error.failure(None, None)),
                );
                return Err(error);
            }
            let failure = error.failure(None, None);
            let error = if matches!(
                error,
                TransportError::EndpointPinRefresh(_)
                    | TransportError::EndpointPinRefreshCause(_)
                    | TransportError::UnderlyingNetworkChanged
                    | TransportError::TunnelClosed
            ) || RecoveryDecision::for_failure(&failure) == RecoveryDecision::Stop
            {
                error
            } else {
                TransportError::EndpointPinRefreshCause(Box::new(failure))
            };
            telemetry.phase(
                ConnectionEventType::PinRefreshFailed,
                Some(error.failure(None, None)),
            );
            Err(error)
        }
    }
}

fn ensure_endpoint_pool_unchanged(
    profile: &Profile,
    current: &MasqueTlsIdentity,
    refreshed: &MasqueTlsIdentity,
) -> Result<(), TransportError> {
    if profile.endpoint.selection == usque_core::EndpointSelection::Automatic
        && current.endpoint_pool() != refreshed.endpoint_pool()
    {
        return Err(TransportError::EndpointAssignmentChanged);
    }
    if profile.endpoint.preset_region.is_some()
        && (current.provider != refreshed.provider
            || current.endpoint_preset_tier()? != refreshed.endpoint_preset_tier()?)
    {
        return Err(TransportError::EndpointAssignmentChanged);
    }
    Ok(())
}

fn ensure_assignments_unchanged(
    current: &MasqueTlsIdentity,
    refreshed: &MasqueTlsIdentity,
) -> Result<(), TransportError> {
    if current.assigned_ipv4 == refreshed.assigned_ipv4
        && current.assigned_ipv6 == refreshed.assigned_ipv6
    {
        Ok(())
    } else {
        Err(TransportError::EndpointAssignmentChanged)
    }
}

async fn connect_with_policy(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    let count = profile.masque_connections;
    if !(1..=usque_core::MAX_MASQUE_CONNECTIONS).contains(&count) {
        return Err(TransportError::Netstack(
            "MASQUE connection count must be 1–8".into(),
        ));
    }
    let (first, family) = Box::pin(connect_single_with_policy(
        profile,
        identity,
        protector.clone(),
        telemetry,
    ))
    .await?;
    if count == 1 || count > 1 {
        return Ok((first, family));
    }
    unreachable!()
}

async fn connect_single_with_policy(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    if telemetry.startup_is_cancelled() {
        return Err(TransportError::TunnelClosed);
    }
    if profile.data_plane != usque_core::DataPlaneMode::ConnectIp {
        return Err(TransportError::UnsupportedOperatingMode);
    }
    if profile.endpoint.preset_region.is_some() && profile.transport != TransportPolicy::Auto {
        return connect_endpoint_preset(profile, identity, protector, telemetry).await;
    }
    if profile.endpoint.selection == usque_core::EndpointSelection::Automatic
        && profile.endpoint.preset_region.is_none()
    {
        return connect_automatic_policy(profile, identity, protector, telemetry).await;
    }
    match profile.transport {
        TransportPolicy::Http3 => {
            connect_happy_eyeballs(profile, identity, Transport::Http3, protector, telemetry).await
        }
        TransportPolicy::Http2 => {
            connect_happy_eyeballs(profile, identity, Transport::Http2, protector, telemetry).await
        }
        TransportPolicy::Auto => {
            let h3 = connect_happy_eyeballs(
                profile,
                identity,
                Transport::Http3,
                protector.clone(),
                telemetry,
            );
            let h2 =
                connect_happy_eyeballs(profile, identity, Transport::Http2, protector, telemetry);
            match race_candidates(
                h3,
                h2,
                usque_core::recovery::TRANSPORT_RACE_DELAY,
                |error| {
                    RecoveryDecision::for_failure(&error.failure(None, None))
                        != RecoveryDecision::Retry
                },
            )
            .await
            {
                Ok((connected, h2)) => {
                    if h2 {
                        telemetry.increment_fallback();
                    }
                    Ok(connected)
                }
                Err(CandidateErrors::Terminal(error)) => Err(error),
                Err(CandidateErrors::Both(h3, h2)) => Err(TransportError::AllTransportsFailed {
                    h3: Box::new(h3.failure(Some(Transport::Http3), None)),
                    h2: Box::new(h2.failure(Some(Transport::Http2), None)),
                }),
            }
        }
    }
}

async fn connect_happy_eyeballs(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    transport: Transport,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    if profile.endpoint.preset_region.is_some() {
        let mut probe_profile = profile.clone();
        probe_profile.transport = match transport {
            Transport::Http3 => TransportPolicy::Http3,
            Transport::Http2 => TransportPolicy::Http2,
        };
        return connect_endpoint_preset(&probe_profile, identity, protector, telemetry).await;
    }
    if profile.endpoint.selection == usque_core::EndpointSelection::Automatic {
        return connect_automatic_endpoints(profile, identity, transport, protector, telemetry)
            .await;
    }
    let (preferred, preferred_family, alternate, alternate_family) = match profile.ip_policy {
        IpPolicy::Auto | IpPolicy::PreferIpv6 | IpPolicy::Ipv6Only => (
            profile.endpoint.ipv6_socket(),
            AddressFamily::Ipv6,
            profile.endpoint.ipv4_socket(),
            AddressFamily::Ipv4,
        ),
        IpPolicy::PreferIpv4 | IpPolicy::Ipv4Only => (
            profile.endpoint.ipv4_socket(),
            AddressFamily::Ipv4,
            profile.endpoint.ipv6_socket(),
            AddressFamily::Ipv6,
        ),
    };

    let single_family = matches!(profile.ip_policy, IpPolicy::Ipv4Only | IpPolicy::Ipv6Only);
    let preferred_available = protector.endpoint_family_available(preferred);
    let alternate_available = protector.endpoint_family_available(alternate);
    if single_family && preferred_available == Some(false) {
        return Err(TransportError::EndpointFamilyUnavailable(preferred_family));
    }
    if !single_family && preferred_available == Some(false) {
        if alternate_available == Some(false) {
            return Err(TransportError::AllEndpointsFailed(format!(
                "{} and {} are unavailable on the selected physical network",
                preferred_family_label(preferred_family),
                preferred_family_label(alternate_family),
            )));
        }
        return connect_endpoint(
            transport,
            EndpointCandidate::new(alternate, alternate_family),
            &profile.endpoint.sni,
            identity,
            usize::from(profile.mtu),
            profile.congestion_control,
            protector,
            telemetry,
        )
        .await
        .map(|tunnel| (tunnel, alternate_family));
    }

    let preferred_connect = connect_endpoint(
        transport,
        EndpointCandidate::new(preferred, preferred_family),
        &profile.endpoint.sni,
        identity,
        usize::from(profile.mtu),
        profile.congestion_control,
        Arc::clone(&protector),
        telemetry,
    );
    tokio::pin!(preferred_connect);

    if single_family {
        return preferred_connect
            .await
            .map(|tunnel| (tunnel, preferred_family));
    }

    if alternate_available == Some(false) {
        return preferred_connect
            .await
            .map(|tunnel| (tunnel, preferred_family));
    }

    let alternate_connect = connect_endpoint(
        transport,
        EndpointCandidate::new(alternate, alternate_family),
        &profile.endpoint.sni,
        identity,
        usize::from(profile.mtu),
        profile.congestion_control,
        protector,
        telemetry,
    );
    match race_candidates(
        preferred_connect,
        alternate_connect,
        HAPPY_EYEBALLS_DELAY,
        |error| {
            RecoveryDecision::for_failure(&error.failure(Some(transport), None))
                != RecoveryDecision::Retry
        },
    )
    .await
    {
        Ok((tunnel, false)) => Ok((tunnel, preferred_family)),
        Ok((tunnel, true)) => Ok((tunnel, alternate_family)),
        Err(CandidateErrors::Terminal(error)) => Err(error),
        Err(CandidateErrors::Both(preferred_error, alternate_error)) => Err(
            combine_endpoint_errors(preferred, preferred_error, alternate, alternate_error),
        ),
    }
}

async fn connect_endpoint_preset(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    crate::endpoint_preset::connect(
        profile,
        identity,
        &protector,
        telemetry,
        |candidates, generation| {
            let protector = protector.clone();
            async move {
                connect_preset_candidate_set(
                    profile,
                    identity,
                    &candidates,
                    generation,
                    protector,
                    telemetry,
                )
                .await
            }
        },
    )
    .await
}

async fn connect_preset_candidate_set(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    candidates: &[std::net::SocketAddr],
    generation: u64,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    let mut last_error =
        TransportError::AllEndpointsFailed("endpoint preset cycle exhausted".into());
    for &transport in crate::endpoint_preset::protocols(profile.transport) {
        let connect = {
            let profile = profile.clone();
            let identity = identity.clone();
            let protector = crate::endpoint_preset::for_generation(protector.clone(), generation);
            let telemetry = telemetry.clone();
            move |endpoint: std::net::SocketAddr, cancellation: CancellationToken| {
                let profile = profile.clone();
                let identity = identity.clone();
                let protector = protector.clone();
                let telemetry = telemetry.clone();
                async move {
                    let family = if endpoint.is_ipv6() {
                        AddressFamily::Ipv6
                    } else {
                        AddressFamily::Ipv4
                    };
                    connect_endpoint_cancellable(
                        transport,
                        EndpointCandidate::new(endpoint, family),
                        &profile.endpoint.sni,
                        &identity,
                        usize::from(profile.mtu),
                        profile.congestion_control,
                        protector,
                        &telemetry,
                        cancellation,
                        Some(generation),
                    )
                    .await
                    .map(|tunnel| (tunnel, family))
                }
            }
        };
        for batch in candidates.chunks(crate::endpoint_preset::BATCH_SIZE) {
            if protector.network_generation().unwrap_or_default() != generation {
                return Err(TransportError::UnderlyingNetworkChanged);
            }
            let targets = batch
                .iter()
                .copied()
                .filter(|endpoint| protector.endpoint_family_available(*endpoint) != Some(false))
                .map(|endpoint| crate::endpoint_race::RaceTarget {
                    endpoint,
                    delay: Duration::ZERO,
                })
                .collect();
            let deadline = (transport == Transport::Http2)
                .then_some(usque_core::endpoints::AUTOMATIC_H2_BATCH_TIMEOUT);
            let result = crate::endpoint_race::race_batch(targets, deadline, connect.clone()).await;
            if protector.network_generation().unwrap_or_default() != generation {
                if let Ok((tunnel, _)) = result {
                    crate::endpoint_race::RaceConnection::shutdown(tunnel).await;
                }
                return Err(TransportError::UnderlyingNetworkChanged);
            }
            match result {
                Ok(connected) => return Ok(connected),
                Err(error)
                    if RecoveryDecision::for_failure(&error.failure(Some(transport), None))
                        != RecoveryDecision::Retry =>
                {
                    return Err(error);
                }
                Err(error) => last_error = error,
            }
        }
        if !last_error.failure(Some(transport), None).fallback_allowed {
            break;
        }
    }
    Err(last_error)
}

async fn connect_automatic_endpoints(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    transport: Transport,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    let mut attempt = profile.clone();
    attempt.transport = match transport {
        Transport::Http3 => TransportPolicy::Http3,
        Transport::Http2 => TransportPolicy::Http2,
    };
    connect_automatic_policy(&attempt, identity, protector, telemetry).await
}

async fn connect_automatic_policy(
    profile: &Profile,
    identity: &MasqueTlsIdentity,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    let generation = protector.network_generation();
    let pool = identity.endpoint_pool();
    let candidate_profile = profile.clone();
    let candidate_identity = identity.clone();
    let candidate_protector = protector.clone();
    let telemetry = telemetry.clone();
    crate::endpoint_race::race_automatic(
        profile.clone(),
        pool,
        protector,
        telemetry.candidate_slots.clone(),
        move |transport, endpoint: std::net::SocketAddr, cancellation| {
            let profile = candidate_profile.clone();
            let identity = candidate_identity.clone();
            let protector = candidate_protector.clone();
            let telemetry = telemetry.clone();
            async move {
                let family = if endpoint.is_ipv4() {
                    AddressFamily::Ipv4
                } else {
                    AddressFamily::Ipv6
                };
                connect_endpoint_cancellable(
                    transport,
                    EndpointCandidate::automatic(endpoint, family),
                    &profile.endpoint.sni,
                    &identity,
                    usize::from(profile.mtu),
                    profile.congestion_control,
                    protector,
                    &telemetry,
                    cancellation,
                    generation,
                )
                .await
                .map(|tunnel| (tunnel, family))
            }
        },
    )
    .await
}

#[derive(Debug)]
enum CandidateErrors<E> {
    Terminal(E),
    Both(E, E),
}

impl<E> CandidateErrors<E> {
    fn classified(preferred: E, alternate: E, terminal: &impl Fn(&E) -> bool) -> Self {
        if terminal(&preferred) {
            Self::Terminal(preferred)
        } else if terminal(&alternate) {
            Self::Terminal(alternate)
        } else {
            Self::Both(preferred, alternate)
        }
    }
}

async fn race_candidates<P, A, T, E>(
    preferred: P,
    alternate: A,
    delay: Duration,
    terminal: impl Fn(&E) -> bool,
) -> Result<(T, bool), CandidateErrors<E>>
where
    P: Future<Output = Result<T, E>>,
    A: Future<Output = Result<T, E>>,
{
    tokio::pin!(preferred);
    tokio::pin!(alternate);
    match timeout(delay, &mut preferred).await {
        Ok(Ok(value)) => return Ok((value, false)),
        Ok(Err(error)) if terminal(&error) => return Err(CandidateErrors::Terminal(error)),
        Ok(Err(preferred_error)) => {
            return alternate
                .await
                .map(|value| (value, true))
                .map_err(|alternate_error| {
                    CandidateErrors::classified(preferred_error, alternate_error, &terminal)
                });
        }
        Err(_) => {}
    }

    tokio::select! {
        result = &mut preferred => match result {
            Ok(value) => Ok((value, false)),
            Err(error) if terminal(&error) => Err(CandidateErrors::Terminal(error)),
            Err(preferred_error) => alternate
                .await
                .map(|value| (value, true))
                .map_err(|alternate_error| CandidateErrors::classified(preferred_error, alternate_error, &terminal)),
        },
        result = &mut alternate => match result {
            Ok(value) => Ok((value, true)),
            Err(error) if terminal(&error) => Err(CandidateErrors::Terminal(error)),
            Err(alternate_error) => preferred
                .await
                .map(|value| (value, false))
                .map_err(|preferred_error| CandidateErrors::classified(preferred_error, alternate_error, &terminal)),
        },
    }
}

const fn preferred_family_label(family: AddressFamily) -> &'static str {
    match family {
        AddressFamily::Ipv4 => "IPv4",
        AddressFamily::Ipv6 => "IPv6",
    }
}

#[derive(Clone, Copy)]
struct EndpointCandidate {
    socket: std::net::SocketAddr,
    family: AddressFamily,
    automatic: bool,
}

impl EndpointCandidate {
    const fn new(socket: std::net::SocketAddr, family: AddressFamily) -> Self {
        Self {
            socket,
            family,
            automatic: false,
        }
    }
    fn automatic(socket: std::net::SocketAddr, family: AddressFamily) -> Self {
        Self {
            socket,
            family,
            automatic: true,
        }
    }
}

#[expect(
    clippy::too_many_arguments,
    reason = "endpoint connection carries the profile MTU and protected path telemetry explicitly"
)]
async fn connect_endpoint(
    transport: Transport,
    target: EndpointCandidate,
    sni: &str,
    identity: &MasqueTlsIdentity,
    profile_inner_mtu: usize,
    congestion_control: usque_core::CongestionControlAlgorithm,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
) -> Result<MasqueTunnel, TransportError> {
    connect_endpoint_cancellable(
        transport,
        target,
        sni,
        identity,
        profile_inner_mtu,
        congestion_control,
        protector,
        telemetry,
        CancellationToken::new(),
        None,
    )
    .await
}

#[expect(
    clippy::too_many_arguments,
    reason = "protected endpoint racing carries exact path settings and cancellation"
)]
async fn connect_endpoint_cancellable(
    transport: Transport,
    target: EndpointCandidate,
    sni: &str,
    identity: &MasqueTlsIdentity,
    profile_inner_mtu: usize,
    congestion_control: usque_core::CongestionControlAlgorithm,
    protector: Arc<dyn SocketProtector>,
    telemetry: &ConnectionTelemetry,
    cancellation: CancellationToken,
    preset_generation: Option<u64>,
) -> Result<MasqueTunnel, TransportError> {
    let EndpointCandidate {
        socket: endpoint,
        family,
        automatic,
    } = target;
    telemetry.record_attempt(transport, family);
    let started = Instant::now();
    for _ in 0..8 {
        if preset_generation
            .is_some_and(|expected| protector.network_generation().unwrap_or_default() != expected)
        {
            return Err(TransportError::UnderlyingNetworkChanged);
        }
        let attempt = if automatic {
            ConnectionAttemptTelemetry::candidate(telemetry.clone(), transport, family)
        } else {
            ConnectionAttemptTelemetry::new(telemetry.clone(), transport, family)
        };
        attempt.record(
            ConnectionEventType::EndpointResolved,
            TransportStage::EndpointResolution,
        );
        let network_generation = protector.network_generation();
        let attempt_cancellation = cancellation.child_token();
        let connecting = async {
            match transport {
                Transport::Http3 => crate::h3::connect_h3_with_cancellation(
                    endpoint,
                    sni,
                    identity,
                    crate::h3::H3ConnectSettings {
                        inner_mtu: profile_inner_mtu,
                        congestion_control,
                    },
                    Arc::clone(&protector),
                    Some(&attempt),
                    attempt_cancellation.clone(),
                )
                .await
                .map(|tunnel| MasqueTunnel::Http3(Box::new(tunnel))),
                Transport::Http2 => crate::h2::connect_h2_with_cancellation(
                    endpoint,
                    sni,
                    identity,
                    protector.as_ref(),
                    Some(&attempt),
                    &attempt_cancellation,
                )
                .await
                .map(|tunnel| MasqueTunnel::Http2(Box::new(tunnel))),
            }
        };
        tokio::pin!(connecting);
        tokio::select! {
            biased;
            _ = telemetry.startup_cancelled() => {
                attempt_cancellation.cancel();
                if let Ok(tunnel) = connecting.await { crate::endpoint_race::RaceConnection::shutdown(tunnel).await; }
                return Err(TransportError::TunnelClosed);
            }
            result = &mut connecting => {
                match &result {
                    Ok(_) => {
                        telemetry.record(
                            ConnectionEventType::AddressAssigned,
                            Some(TransportStage::AddressAssignment),
                            ConnectionEventPath::known(transport, family),
                            None,
                            None,
                        );
                    }
                    // Automatic endpoint races cooperatively close losing
                    // candidates. Keep cleanup, but do not report that local
                    // cancellation as a remote H3/H2 connection failure.
                    Err(TransportError::TunnelClosed) if cancellation.is_cancelled() => {}
                    Err(error) => {
                        attempt.rejected(error, started.elapsed());
                    }
                }
                return result;
            },
            _ = wait_for_network_change(&protector, network_generation), if network_generation.is_some() => {
                attempt_cancellation.cancel();
                let _ = connecting.await;
                if cancellation.is_cancelled() { return Err(TransportError::TunnelClosed); }
                if preset_generation.is_some() { return Err(TransportError::UnderlyingNetworkChanged); }
                telemetry.increment_network_change();
                telemetry.record(
                    ConnectionEventType::NetworkChanged,
                    Some(TransportStage::SocketConnect),
                    ConnectionEventPath::known(transport, family),
                    None,
                    Some(TransportFailure::new(
                        TransportFailureCode::PhysicalNetworkChanged,
                        TransportStage::SocketConnect,
                    ).on_path(transport, family)),
                );
                continue;
            }
        }
    }
    let error = TransportError::UnderlyingNetworkChanged;
    let failure = error.failure(Some(transport), Some(family));
    telemetry.record(
        ConnectionEventType::Failed,
        Some(failure.stage),
        ConnectionEventPath::known(transport, family),
        Some(started.elapsed()),
        Some(failure),
    );
    Err(error)
}

fn combine_endpoint_errors(
    preferred: std::net::SocketAddr,
    preferred_error: TransportError,
    alternate: std::net::SocketAddr,
    alternate_error: TransportError,
) -> TransportError {
    if RecoveryDecision::for_failure(&preferred_error.failure(None, None)) == RecoveryDecision::Stop
    {
        return preferred_error;
    }
    if RecoveryDecision::for_failure(&alternate_error.failure(None, None)) == RecoveryDecision::Stop
    {
        return alternate_error;
    }
    if matches!(&preferred_error, TransportError::EndpointPinMismatch)
        || matches!(&alternate_error, TransportError::EndpointPinMismatch)
    {
        return TransportError::EndpointPinMismatch;
    }
    TransportError::AllEndpointsFailed(format!(
        "{preferred}: {preferred_error}; {alternate}: {alternate_error}"
    ))
}

type ProbeFuture = Pin<
    Box<
        dyn Future<Output = Result<(MasqueTunnel, AddressFamily), TransportError>> + Send + 'static,
    >,
>;

struct PendingNetworkMigration {
    target_generation: u64,
    completion: Pin<Box<dyn Future<Output = H3MigrationResult> + Send + 'static>>,
}

enum ActiveOutcome {
    Switch(Box<MasqueTunnel>, AddressFamily),
    Reconnect(TransportFailure),
    PinMismatch,
    Terminal(TransportFailure),
    Shutdown,
}

enum PacketIo {
    Channel {
        outgoing: TrackedReceiver<OutboundPacket>,
        incoming: TrackedSender<PacketBatch>,
        buffered_outgoing: Option<Bytes>,
    },
}

enum TryOutgoingPacket {
    Packet(Bytes),
    Empty,
    Closed,
}

type IncomingDeliveryFuture = Pin<Box<dyn Future<Output = bool> + Send + 'static>>;
type TimedBatchSendResult =
    Result<Result<PacketBatchResult, TransportError>, tokio::time::error::Elapsed>;
type TimedBatchSendFuture = Pin<Box<dyn Future<Output = TimedBatchSendResult> + Send + 'static>>;

fn start_timed_batch_send(future: BatchSendFuture) -> TimedBatchSendFuture {
    Box::pin(timeout(PACKET_SEND_TIMEOUT, future))
}

async fn wait_for_batch_send(pending: &mut Option<TimedBatchSendFuture>) -> TimedBatchSendResult {
    pending
        .as_mut()
        .expect("pending batch send is present while selected")
        .await
}

async fn wait_for_incoming_delivery(pending: &mut Option<IncomingDeliveryFuture>) -> bool {
    pending
        .as_mut()
        .expect("pending incoming delivery is present while selected")
        .await
}

impl PacketIo {
    async fn receive_outgoing(&mut self) -> Option<Bytes> {
        loop {
            if let Some(packet) = self.take_buffered_outgoing() {
                return Some(packet);
            }
            let packet = match self {
                Self::Channel { outgoing, .. } => outgoing.recv().await.map(|packet| {
                    let mut packet = packet.into_mut();
                    if let Err(error) = prepare_forwarded_packet(&mut packet) {
                        tracing::warn!(%error, "discarded malformed packet from the TUN source");
                        return None;
                    }
                    Some(packet.freeze())
                }),
            };
            match packet {
                Some(Some(packet)) => return Some(packet),
                Some(None) => continue,
                None => return None,
            }
        }
    }

    async fn receive_outgoing_batch(&mut self) -> Option<PacketBatch> {
        let first = self.receive_outgoing().await?;
        let mut batch = PacketBatch::single(first);
        while let TryOutgoingPacket::Packet(packet) = self.try_receive_outgoing() {
            if let Err(packet) = batch.push_back(packet) {
                self.store_buffered_outgoing(packet);
                break;
            }
        }
        Some(batch)
    }

    fn try_receive_outgoing(&mut self) -> TryOutgoingPacket {
        loop {
            if let Some(packet) = self.take_buffered_outgoing() {
                return TryOutgoingPacket::Packet(packet);
            }
            let packet = match self {
                Self::Channel { outgoing, .. } => match outgoing.try_recv() {
                    Ok(packet) => packet,
                    Err(mpsc::error::TryRecvError::Empty) => return TryOutgoingPacket::Empty,
                    Err(mpsc::error::TryRecvError::Disconnected) => {
                        return TryOutgoingPacket::Closed;
                    }
                },
            };
            let mut packet = packet.into_mut();
            if let Err(error) = prepare_forwarded_packet(&mut packet) {
                tracing::warn!(%error, "discarded malformed packet while building a MASQUE batch");
                continue;
            }
            return TryOutgoingPacket::Packet(packet.freeze());
        }
    }

    fn take_buffered_outgoing(&mut self) -> Option<Bytes> {
        match self {
            Self::Channel {
                buffered_outgoing, ..
            } => buffered_outgoing.take(),
        }
    }

    fn store_buffered_outgoing(&mut self, packet: Bytes) {
        let slot = match self {
            Self::Channel {
                buffered_outgoing, ..
            } => buffered_outgoing,
        };
        debug_assert!(slot.is_none());
        *slot = Some(packet);
    }

    fn start_incoming_batch(&self, batch: PacketBatch) -> IncomingDeliveryFuture {
        match self {
            Self::Channel { incoming, .. } => {
                let incoming = incoming.clone();
                let bytes = batch.bytes();
                Box::pin(async move { incoming.send(batch, bytes).await.is_ok() })
            }
        }
    }
}

struct SupervisorContext {
    network_path: ActiveNetworkPath,
    budget_publisher: crate::tcp_packet_budget::BudgetPublisher,
    profile: Profile,
    identity: Arc<MasqueTlsIdentity>,
    protector: Arc<dyn SocketProtector>,
    pin_refresher: Option<Arc<dyn EndpointPinRefresher>>,
    pin_refresh_attempted: bool,
    cancellation: CancellationToken,
    failure_tx: watch::Sender<Option<String>>,
    health_tx: watch::Sender<RuntimeHealth>,
    control_tx: watch::Sender<PeerNetworkState>,
    counters: Arc<TrafficCounters>,
    telemetry: ConnectionTelemetry,
}

type InitialConnection = (MasqueTunnel, AddressFamily, Arc<MasqueTlsIdentity>, bool);

async fn run_initial_transport_supervisor(
    initial: Option<InitialConnection>,
    mut packet_io: PacketIo,
    mut context: SupervisorContext,
) {
    let mut connected = initial;
    let mut attempt = 0u32;
    let mut schedule =
        reconnect::ReconnectSchedule::new(context.protector.as_ref(), context.profile.ip_policy);
    while connected.is_none() {
        let delay = if attempt == 0 {
            Duration::ZERO
        } else {
            usque_core::recovery::RETRY_INTERVAL
        };
        let resumed = tokio::select! {
            biased;
            _ = context.cancellation.cancelled() => None,
            _ = context.telemetry.recovery_requested() => Some(true),
            result = schedule.wait(delay, &mut packet_io, &context.cancellation) => result,
        };
        if resumed.is_none() {
            return;
        }
        attempt = attempt.saturating_add(1);
        let requested = context.health_tx.borrow().path();
        context
            .health_tx
            .send_replace(RuntimeHealth::Connecting { requested, attempt });
        context.telemetry.reset_attempt();
        let dial = connect_initial_with_refresh(
            &context.profile,
            context.identity.clone(),
            context.protector.clone(),
            context.pin_refresher.as_ref(),
            &context.telemetry,
        );
        tokio::pin!(dial);
        let result = schedule
            .connect(
                async {
                    loop {
                        tokio::select! {
                            biased;
                            _ = context.cancellation.cancelled() => return None,
                            result = &mut dial => return Some(result),
                            packets = packet_io.receive_outgoing_batch() => { packets?; },
                        }
                    }
                },
                &context.cancellation,
            )
            .await;
        match result {
            Some(Ok(value)) => connected = Some(value),
            Some(Err(error)) => {
                let failure = error.failure(None, None);
                tracing::debug!(
                    attempt,
                    transport_failure = failure.code.as_str(),
                    "MASQUE initial dial failed"
                );
                if RecoveryDecision::for_failure(&failure) != RecoveryDecision::Retry {
                    let message = failure.code.to_string();
                    context.health_tx.send_replace(RuntimeHealth::Failed {
                        last_path: requested,
                        reconnect_count: 0,
                        message: message.clone(),
                        failure: failure.clone(),
                    });
                    context
                        .telemetry
                        .phase(ConnectionEventType::Failed, Some(failure));
                    report_failure(&context.cancellation, &context.failure_tx, message);
                    return;
                }
                context.telemetry.record(
                    ConnectionEventType::ReconnectScheduled,
                    Some(failure.stage),
                    ConnectionEventPath::new(failure.transport, failure.address_family),
                    Some(usque_core::recovery::RETRY_INTERVAL),
                    Some(failure),
                );
            }
            None => return,
        }
    }
    let (tunnel, family, identity, refreshed) = connected.expect("initial connection ready");
    context.identity = identity;
    context.pin_refresh_attempted = refreshed;
    context
        .budget_publisher
        .publish(tunnel.packet_budget().as_ref().and_then(|rx| *rx.borrow()));
    run_transport_supervisor(tunnel, family, packet_io, context).await;
}

async fn run_transport_supervisor(
    tunnel: MasqueTunnel,
    endpoint_family: AddressFamily,
    mut packet_io: PacketIo,
    context: SupervisorContext,
) {
    let SupervisorContext {
        network_path,
        budget_publisher,
        profile,
        mut identity,
        protector,
        pin_refresher,
        mut pin_refresh_attempted,
        cancellation,
        failure_tx,
        health_tx,
        control_tx,
        counters,
        telemetry,
    } = context;
    let mut active_tunnel = tunnel;
    let mut active_family = endpoint_family;
    let mut reconnect_count = 0u32;
    let mut probe_generation = 0u32;
    let mut reconnect_schedule =
        reconnect::ReconnectSchedule::new(protector.as_ref(), profile.ip_policy);

    loop {
        active_tunnel.activate_network_quality();
        let active_transport = active_tunnel.transport();
        let active_path = runtime_path(active_transport, active_family);
        let _ = health_tx.send(RuntimeHealth::Connected {
            path: active_path,
            reconnect_count,
        });
        let outcome = pump_active_tunnel(
            active_tunnel,
            active_path,
            reconnect_count,
            &mut packet_io,
            &profile,
            Arc::clone(&identity),
            Arc::clone(&protector),
            &cancellation,
            Arc::clone(&counters),
            &control_tx,
            &health_tx,
            &telemetry,
            probe_generation,
            protector.network_generation(),
            Some(&budget_publisher),
            &network_path,
        )
        .await;
        probe_generation = probe_generation.wrapping_add(1);

        let outcome = if cancellation.is_cancelled() {
            ActiveOutcome::Shutdown
        } else {
            match outcome {
                ActiveOutcome::Reconnect(failure) => {
                    tracing::debug!(transport = ?active_transport, stage = ?failure.stage,
                        failure_code = failure.code.as_str(), "MASQUE active carrier lost");
                    match RecoveryDecision::for_failure(&failure) {
                        RecoveryDecision::Stop => ActiveOutcome::Terminal(failure),
                        RecoveryDecision::RefreshPin => ActiveOutcome::PinMismatch,
                        RecoveryDecision::Retry => ActiveOutcome::Reconnect(failure),
                    }
                }
                outcome => outcome,
            }
        };

        // Candidate failures only add timeline events. The supervisor alone
        // ends the selected connection when its bearing tunnel stops.
        if !matches!(&outcome, ActiveOutcome::Switch(..)) {
            telemetry.network_quality().end_connection();
        }

        match outcome {
            ActiveOutcome::Shutdown => {
                telemetry.record(
                    ConnectionEventType::Disconnected,
                    None,
                    ConnectionEventPath::known(active_path.transport, active_path.endpoint_family),
                    None,
                    None,
                );
                return;
            }
            ActiveOutcome::Terminal(failure) => {
                let message = failure.code.to_string();
                let _ = health_tx.send(RuntimeHealth::Failed {
                    last_path: active_path,
                    reconnect_count,
                    message: message.clone(),
                    failure: failure.clone(),
                });
                telemetry.record(
                    ConnectionEventType::Failed,
                    Some(failure.stage),
                    ConnectionEventPath::new(failure.transport, failure.address_family),
                    None,
                    Some(failure),
                );
                report_failure(&cancellation, &failure_tx, message);
                return;
            }
            ActiveOutcome::Switch(tunnel, family) => {
                let transport = tunnel.transport();
                telemetry.record(
                    ConnectionEventType::PathPromoted,
                    Some(TransportStage::TunnelStartup),
                    ConnectionEventPath::known(transport, family),
                    None,
                    None,
                );
                active_tunnel = *tunnel;
                active_family = family;
                continue;
            }
            ActiveOutcome::PinMismatch => {
                control_tx.send_replace(PeerNetworkState::default());
                reconnect_count = reconnect_count.saturating_add(1);
                let failure = TransportError::EndpointPinMismatch.failure(
                    Some(active_path.transport),
                    Some(active_path.endpoint_family),
                );
                let reason = failure.code.to_string();
                telemetry.set_reconnect(reconnect_count, &failure);
                let _ = health_tx.send(RuntimeHealth::Reconnecting {
                    last_path: active_path,
                    attempt: 1,
                    reconnect_count,
                    reason,
                    failure: failure.clone(),
                });
                if pin_refresh_attempted {
                    let message = failure.code.to_string();
                    let _ = health_tx.send(RuntimeHealth::Failed {
                        last_path: active_path,
                        reconnect_count,
                        message: message.clone(),
                        failure: failure.clone(),
                    });
                    telemetry.record(
                        ConnectionEventType::Failed,
                        Some(failure.stage),
                        ConnectionEventPath::new(failure.transport, failure.address_family),
                        None,
                        Some(failure),
                    );
                    report_failure(&cancellation, &failure_tx, message);
                    return;
                }
                pin_refresh_attempted = true;
                match refresh_and_retry_connection(
                    &profile,
                    identity.as_ref(),
                    pin_refresher.as_ref(),
                    Arc::clone(&protector),
                    RefreshRetryContext {
                        packet_io: &mut packet_io,
                        cancellation: &cancellation,
                        telemetry: &telemetry,
                    },
                )
                .await
                {
                    Some(Ok((tunnel, family, refreshed))) => {
                        identity = refreshed;
                        active_tunnel = tunnel;
                        active_family = family;
                        continue;
                    }
                    Some(Err(error)) => {
                        tracing::warn!(%error, "endpoint-pin refresh reconnect failed");
                        let failure = error.failure(
                            Some(active_path.transport),
                            Some(active_path.endpoint_family),
                        );
                        let message = failure.code.to_string();
                        let _ = health_tx.send(RuntimeHealth::Failed {
                            last_path: active_path,
                            reconnect_count,
                            message: message.clone(),
                            failure: failure.clone(),
                        });
                        telemetry.record(
                            ConnectionEventType::Failed,
                            Some(failure.stage),
                            ConnectionEventPath::new(failure.transport, failure.address_family),
                            None,
                            Some(failure),
                        );
                        report_failure(&cancellation, &failure_tx, message);
                        return;
                    }
                    None => return,
                }
            }
            ActiveOutcome::Reconnect(mut failure) => {
                control_tx.send_replace(PeerNetworkState::default());
                let mut attempt = 0u32;
                loop {
                    if cancellation.is_cancelled() {
                        return;
                    }
                    if RecoveryDecision::for_failure(&failure) == RecoveryDecision::Stop {
                        let message = failure.code.to_string();
                        health_tx.send_replace(RuntimeHealth::Failed {
                            last_path: active_path,
                            reconnect_count,
                            message: message.clone(),
                            failure: failure.clone(),
                        });
                        telemetry.record(
                            ConnectionEventType::Failed,
                            Some(failure.stage),
                            ConnectionEventPath::new(failure.transport, failure.address_family),
                            None,
                            Some(failure),
                        );
                        report_failure(&cancellation, &failure_tx, message);
                        return;
                    }
                    let delay = if attempt == 0 {
                        Duration::ZERO
                    } else {
                        usque_core::recovery::RETRY_INTERVAL
                    };
                    let reason = failure.code.to_string();
                    telemetry.set_reconnect(reconnect_count, &failure);
                    telemetry.record(
                        ConnectionEventType::ReconnectScheduled,
                        Some(failure.stage),
                        ConnectionEventPath::new(failure.transport, failure.address_family),
                        Some(delay),
                        Some(failure.clone()),
                    );
                    let _ = health_tx.send(RuntimeHealth::Reconnecting {
                        last_path: active_path,
                        attempt,
                        reconnect_count,
                        reason,
                        failure: failure.clone(),
                    });
                    let Some(_) = (tokio::select! {
                        biased;
                        _ = cancellation.cancelled() => None,
                        _ = telemetry.recovery_requested() => Some(true),
                        result = reconnect_schedule.wait(delay, &mut packet_io, &cancellation) => result,
                    }) else {
                        return;
                    };
                    reconnect_count = reconnect_count.saturating_add(1);
                    attempt = attempt.saturating_add(1);
                    telemetry.set_reconnect(reconnect_count, &failure);
                    health_tx.send_replace(RuntimeHealth::Reconnecting {
                        last_path: active_path,
                        attempt,
                        reconnect_count,
                        reason: failure.code.to_string(),
                        failure: failure.clone(),
                    });

                    let reconnect_profile = profile.clone();
                    match reconnect_schedule
                        .connect(
                            connect_while_dropping_packets(
                                &reconnect_profile,
                                Arc::clone(&identity),
                                Arc::clone(&protector),
                                &mut packet_io,
                                &cancellation,
                                &telemetry,
                            ),
                            &cancellation,
                        )
                        .await
                    {
                        Some(Ok((tunnel, family))) => {
                            active_tunnel = tunnel;
                            active_family = family;
                            break;
                        }
                        Some(Err(TransportError::EndpointPinMismatch)) => {
                            failure = TransportError::EndpointPinMismatch.failure(
                                Some(active_path.transport),
                                Some(active_path.endpoint_family),
                            );
                            if pin_refresh_attempted {
                                let message = failure.code.to_string();
                                let _ = health_tx.send(RuntimeHealth::Failed {
                                    last_path: active_path,
                                    reconnect_count,
                                    message: message.clone(),
                                    failure: failure.clone(),
                                });
                                report_failure(&cancellation, &failure_tx, message);
                                return;
                            }
                            pin_refresh_attempted = true;
                            match refresh_and_retry_connection(
                                &profile,
                                identity.as_ref(),
                                pin_refresher.as_ref(),
                                Arc::clone(&protector),
                                RefreshRetryContext {
                                    packet_io: &mut packet_io,
                                    cancellation: &cancellation,
                                    telemetry: &telemetry,
                                },
                            )
                            .await
                            {
                                Some(Ok((tunnel, family, refreshed))) => {
                                    identity = refreshed;
                                    active_tunnel = tunnel;
                                    active_family = family;
                                    break;
                                }
                                Some(Err(error)) => {
                                    tracing::warn!(%error, "endpoint-pin refresh retry failed");
                                    let failure = error.failure(
                                        Some(active_path.transport),
                                        Some(active_path.endpoint_family),
                                    );
                                    let message = failure.code.to_string();
                                    let _ = health_tx.send(RuntimeHealth::Failed {
                                        last_path: active_path,
                                        reconnect_count,
                                        message: message.clone(),
                                        failure,
                                    });
                                    report_failure(&cancellation, &failure_tx, message);
                                    return;
                                }
                                None => return,
                            }
                        }
                        Some(Err(error)) => {
                            tracing::debug!(%error, "bounded reconnect attempt failed");
                            failure = error.failure(None, None);
                        }
                        None => return,
                    }
                }
            }
        }
    }
}

struct RefreshRetryContext<'a> {
    packet_io: &'a mut PacketIo,
    cancellation: &'a CancellationToken,
    telemetry: &'a ConnectionTelemetry,
}

async fn refresh_and_retry_connection(
    profile: &Profile,
    current: &MasqueTlsIdentity,
    pin_refresher: Option<&Arc<dyn EndpointPinRefresher>>,
    protector: Arc<dyn SocketProtector>,
    context: RefreshRetryContext<'_>,
) -> Option<Result<(MasqueTunnel, AddressFamily, Arc<MasqueTlsIdentity>), TransportError>> {
    let pin_refresher = match pin_refresher {
        Some(pin_refresher) => pin_refresher,
        None => return Some(Err(TransportError::EndpointPinMismatch)),
    };
    let refresh = refresh_pin(
        profile,
        pin_refresher,
        Arc::clone(&protector),
        context.telemetry,
    );
    tokio::pin!(refresh);
    let refreshed = loop {
        tokio::select! {
            biased;
            _ = context.cancellation.cancelled() => return None,
            result = &mut refresh => match result {
                Ok(refreshed) => break refreshed,
                Err(error) => return Some(Err(error)),
            },
            batch = context.packet_io.receive_outgoing_batch() => { batch?; },
        }
    };
    if let Err(error) = ensure_assignments_unchanged(current, &refreshed) {
        return Some(Err(error));
    }
    if let Err(error) = ensure_endpoint_pool_unchanged(profile, current, &refreshed) {
        return Some(Err(error));
    }
    let refreshed = Arc::new(refreshed);
    context.telemetry.begin_pin_retry();
    match connect_while_dropping_packets(
        profile,
        Arc::clone(&refreshed),
        protector,
        context.packet_io,
        context.cancellation,
        context.telemetry,
    )
    .await
    {
        Some(Ok((tunnel, family))) => Some(Ok((tunnel, family, refreshed))),
        Some(Err(error)) => Some(Err(
            error.pin_retry_failed(context.telemetry, configured_carrier(profile))
        )),
        None => None,
    }
}

#[expect(
    clippy::too_many_arguments,
    reason = "tunnel pump must thread path, identity, I/O, cancellation, counters, and control channels as one runtime unit"
)]
async fn pump_active_tunnel(
    tunnel: MasqueTunnel,
    active_path: RuntimePath,
    reconnect_count: u32,
    packet_io: &mut PacketIo,
    profile: &Profile,
    identity: Arc<MasqueTlsIdentity>,
    protector: Arc<dyn SocketProtector>,
    cancellation: &CancellationToken,
    counters: Arc<TrafficCounters>,
    control_tx: &watch::Sender<PeerNetworkState>,
    health_tx: &watch::Sender<RuntimeHealth>,
    telemetry: &ConnectionTelemetry,
    probe_generation: u32,
    network_generation: Option<u64>,
    budget_publisher: Option<&crate::tcp_packet_budget::BudgetPublisher>,
    network_path: &ActiveNetworkPath,
) -> ActiveOutcome {
    let active_transport = tunnel.transport();
    let mut budget_updates = tunnel.packet_budget();
    if let Some(publisher) = budget_publisher {
        publisher.publish(budget_updates.as_ref().and_then(|rx| *rx.borrow()));
    }
    let migration_handle = tunnel.migration_handle();
    let mut active_generation = migration_handle
        .as_ref()
        .map(|handle| handle.initial_generation())
        .or(network_generation);
    let mut observed_generation = active_generation;
    let (mut send, mut receive, driver, mut control) = tunnel.into_parts();
    let mut peer_state = match control.as_ref() {
        Some(control) => {
            let state = control.borrow().clone();
            control_tx.send_replace(state.clone());
            state
        }
        None => {
            let state = PeerNetworkState::default();
            control_tx.send_replace(state.clone());
            state
        }
    };
    let base_path = active_path;
    let mut current_path = apply_peer_network_state(
        base_path,
        &peer_state,
        identity.assigned_ipv4,
        identity.assigned_ipv6,
    );
    if !current_path.ipv4_available && !current_path.ipv6_available {
        return ActiveOutcome::Terminal(
            TransportFailure::new(
                TransportFailureCode::AddressAssignmentInvalid,
                TransportStage::PeerSettings,
            )
            .on_path(active_transport, active_path.endpoint_family),
        );
    }
    network_path.activate(active_generation);
    let _ = health_tx.send(RuntimeHealth::Connected {
        path: current_path,
        reconnect_count,
    });
    let driver_wait = driver.wait();
    tokio::pin!(driver_wait);
    let mut probe =
        if profile.transport == TransportPolicy::Auto && active_transport == Transport::Http2 {
            Some(schedule_h3_probe(
                profile.clone(),
                Arc::clone(&identity),
                Arc::clone(&protector),
                probe_generation,
                telemetry.clone(),
            ))
        } else {
            None
        };
    let mut pending_send: Option<TimedBatchSendFuture> = None;
    let mut pending_incoming: Option<IncomingDeliveryFuture> = None;
    let mut feedback = feedback::IcmpFeedback::default();
    let mut pending_migration: Option<PendingNetworkMigration> = None;
    // Keep one persistent interval: rebuilding a sleep future in this busy
    // select loop would postpone network detection whenever packets arrive.
    let mut network_tick = interval_at(
        Instant::now() + Duration::from_millis(100),
        Duration::from_millis(100),
    );
    network_tick.set_missed_tick_behavior(MissedTickBehavior::Skip);

    let outcome = loop {
        if cancellation.is_cancelled() {
            break ActiveOutcome::Shutdown;
        }
        feedback.start_delivery(packet_io);
        tokio::select! {
            changed = crate::tcp_packet_budget::wait_for_h3(&mut budget_updates), if budget_updates.is_some() => {
                match changed {
                    Ok(Some(value)) => if let Some(publisher) = budget_publisher { publisher.publish(Some(value)); },
                    Ok(None) => {},
                    Err(()) => budget_updates = None,
                }
            }
            _ = cancellation.cancelled() => break ActiveOutcome::Shutdown,
            _ = network_tick.tick(), if observed_generation.is_some() => {
                let current = protector.network_generation();
                if current == observed_generation {
                    continue;
                }
                observed_generation = current;
                record_migration_network_change(telemetry, active_path);
                if profile.endpoint.preset_region.is_some() {
                    break ActiveOutcome::Reconnect(network_change_failure(active_path));
                }
                let Some(target_generation) = current else {
                    break ActiveOutcome::Reconnect(network_change_failure(active_path));
                };
                let Some(handle) = migration_handle.as_ref() else {
                    break ActiveOutcome::Reconnect(network_change_failure(active_path));
                };
                if !migration_is_eligible(
                    active_transport,
                    protector.endpoint_family_available(handle.endpoint()),
                    active_generation,
                    target_generation,
                ) {
                    break ActiveOutcome::Reconnect(network_change_failure(active_path));
                }
                // Replacing this one future closes the older reply receiver.
                // The actor cancels/releases the superseded candidate before
                // it prepares the newer generation.
                pending_migration = Some(PendingNetworkMigration {
                    target_generation,
                    completion: handle.start_migration(target_generation),
                });
            }
            result = wait_for_network_migration(&mut pending_migration), if pending_migration.is_some() => {
                let completed = pending_migration.take().expect("migration completion has a request");
                let promoted = matches!(result, H3MigrationResult::Promoted { network_generation }
                    if network_generation == completed.target_generation);
                if promoted {
                    active_generation = Some(completed.target_generation);
                    // Publication follows the actor's completed promotion.
                    // Until then probes reject the old/target generation gap.
                    network_path.activate(active_generation);
                }
                let current = protector.network_generation();
                if let Some(target_generation) = current
                    && target_generation > completed.target_generation
                    && let Some(handle) = migration_handle.as_ref()
                    && migration_is_eligible(
                        active_transport,
                        protector.endpoint_family_available(handle.endpoint()),
                        active_generation,
                        target_generation,
                    )
                {
                    if observed_generation != current {
                        record_migration_network_change(telemetry, active_path);
                    }
                    observed_generation = current;
                    pending_migration = Some(PendingNetworkMigration {
                        target_generation,
                        completion: handle.start_migration(target_generation),
                    });
                    continue;
                }
                if promoted && current == Some(completed.target_generation) {
                    observed_generation = current;
                    continue;
                }
                break ActiveOutcome::Reconnect(network_change_failure(active_path));
            }
            result = wait_for_batch_send(&mut pending_send), if pending_send.is_some() => {
                pending_send.take();
                match result {
                    Ok(Ok(PacketBatchResult { accepted_bytes, oversized })) => {
                        if accepted_bytes != 0 {
                            counters.sent.fetch_add(accepted_bytes as u64, Ordering::Relaxed);
                            telemetry.record_first_packet_sent(
                                active_transport,
                                active_path.endpoint_family,
                            );
                        }
                        let mut oversized_outcome = None;
                        for (packet, maximum_packet_size) in oversized {
                            match crate::icmp::packet_too_big(&packet, maximum_packet_size) {
                                Ok(icmp) => {
                                    feedback.push(icmp);
                                }
                                Err(TransportError::Ipv6MinimumMtuUnavailable(maximum)) => {
                                    let error =
                                        TransportError::Ipv6MinimumMtuUnavailable(maximum);
                                    oversized_outcome = Some(ActiveOutcome::Terminal(
                                        error.failure(
                                            Some(active_transport),
                                            Some(active_path.endpoint_family),
                                        ),
                                    ));
                                    break;
                                }
                                Err(error) => {
                                    tracing::warn!(
                                        %error,
                                        "failed to generate ICMP Packet Too Big"
                                    );
                                }
                            }
                        }
                        if let Some(outcome) = oversized_outcome {
                            break outcome;
                        }
                    }
                    Ok(Err(error)) => {
                        tracing::debug!(%error, "active MASQUE packet send failed");
                        if active_transport == Transport::Http3
                            && matches!(error, TransportError::TunnelClosed)
                        {
                            break wait_for_h3_driver_shutdown(
                                driver_wait.as_mut(), cancellation, active_path,
                            ).await;
                        }
                        break ActiveOutcome::Reconnect(error.failure(
                            Some(active_transport),
                            Some(active_path.endpoint_family),
                        ));
                    }
                    Err(_) => {
                        crate::transport_performance::add(&telemetry.network_quality().performance().send_timeouts, 1);
                        break ActiveOutcome::Reconnect(
                            TransportFailure::new(
                                TransportFailureCode::PacketSendTimeout,
                                TransportStage::PacketSend,
                            )
                            .on_path(active_transport, active_path.endpoint_family),
                        );
                    }
                }
            }
            delivered = wait_for_incoming_delivery(&mut pending_incoming), if pending_incoming.is_some() => {
                pending_incoming.take();
                if !delivered {
                    break ActiveOutcome::Shutdown;
                }
            }
            delivered = wait_for_incoming_delivery(&mut feedback.pending), if feedback.pending.is_some() => {
                feedback.pending.take();
                if !delivered {
                    break ActiveOutcome::Shutdown;
                }
            }
            batch = packet_io.receive_outgoing_batch(), if pending_send.is_none() => {
                let Some(mut batch) = batch else {
                    break ActiveOutcome::Shutdown;
                };
                let mut allowed = PacketBatch::new();
                while let Some(packet) = batch.pop_front() {
                    if !packet_allowed_by_peer_state(&packet, current_path) {
                        tracing::warn!(
                            family = packet.first().map(|byte| byte >> 4),
                            "discarded a packet for an address family withdrawn by the CONNECT-IP peer"
                        );
                        continue;
                    }
                    allowed
                        .push_back(packet)
                        .expect("filtering cannot grow a bounded packet batch");
                }
                if allowed.is_empty() {
                    continue;
                }
                pending_send = Some(start_timed_batch_send(send.start_owned_batch(allowed)));
            }
            result = receive.receive_batch(), if pending_incoming.is_none() => {
                match result {
                    Ok(mut batch) => {
                        let mut allowed = PacketBatch::new();
                        while let Some(packet) = batch.pop_front() {
                            if !packet_allowed_by_peer_state(&packet, current_path) {
                                tracing::warn!(
                                    family = packet.first().map(|byte| byte >> 4),
                                    "discarded a peer packet for an unavailable address family"
                                );
                                continue;
                            }
                            allowed
                                .push_back(packet)
                                .expect("filtering cannot grow a bounded packet batch");
                        }
                        if allowed.is_empty() {
                            continue;
                        }
                        counters.received.fetch_add(allowed.bytes() as u64, Ordering::Relaxed);
                        telemetry.record_first_packet_received(
                            active_transport,
                            active_path.endpoint_family,
                        );
                        pending_incoming = Some(packet_io.start_incoming_batch(allowed));
                    }
                    Err(error) => {
                        tracing::debug!(%error, "active MASQUE packet receive failed");
                        if active_transport == Transport::Http3
                            && matches!(error, TransportError::TunnelClosed)
                        {
                            break wait_for_h3_driver_shutdown(
                                driver_wait.as_mut(), cancellation, active_path,
                            ).await;
                        }
                        break ActiveOutcome::Reconnect(error.failure(
                            Some(active_transport),
                            Some(active_path.endpoint_family),
                        ));
                    }
                }
            }
            result = &mut driver_wait => {
                break driver_shutdown_outcome(result, active_path);
            }
            changed = wait_for_control(&mut control), if control.is_some() => {
                match changed {
                    Ok(state) => {
                        peer_state = state;
                        control_tx.send_replace(peer_state.clone());
                        telemetry.record(
                            ConnectionEventType::PeerSettingsReceived,
                            Some(TransportStage::PeerSettings),
                            ConnectionEventPath::known(
                                active_transport,
                                active_path.endpoint_family,
                            ),
                            None,
                            None,
                        );
                        current_path = apply_peer_network_state(
                            base_path,
                            &peer_state,
                            identity.assigned_ipv4,
                            identity.assigned_ipv6,
                        );
                        if !current_path.ipv4_available && !current_path.ipv6_available {
                            break ActiveOutcome::Terminal(
                                TransportFailure::new(
                                    TransportFailureCode::AddressAssignmentInvalid,
                                    TransportStage::PeerSettings,
                                )
                                .on_path(active_transport, active_path.endpoint_family),
                            );
                        }
                        let _ = health_tx.send(RuntimeHealth::Connected {
                            path: current_path,
                            reconnect_count,
                        });
                    }
                    Err(()) => {
                        if active_transport == Transport::Http3 {
                            break wait_for_h3_driver_shutdown(
                                driver_wait.as_mut(), cancellation, active_path,
                            ).await;
                        }
                        break ActiveOutcome::Reconnect(
                            TransportFailure::new(
                                TransportFailureCode::ConnectIpRejected,
                                TransportStage::PeerSettings,
                            )
                            .on_path(active_transport, active_path.endpoint_family),
                        );
                    }
                }
            }
            result = wait_for_probe(&mut probe), if probe.is_some() => {
                match result {
                    Ok((tunnel, family)) => {
                        tracing::info!(
                            from = ?active_transport,
                            to = ?Transport::Http3,
                            endpoint_family = ?family,
                            "switching the single active MASQUE channel after a successful H3 probe"
                        );
                        telemetry.record(
                            ConnectionEventType::RecoveryProbeSucceeded,
                            Some(TransportStage::TunnelStartup),
                            ConnectionEventPath::known(Transport::Http3, family),
                            None,
                            None,
                        );
                        break ActiveOutcome::Switch(Box::new(tunnel), family);
                    }
                    Err(TransportError::EndpointPinMismatch) => {
                        let failure = TransportError::EndpointPinMismatch.failure(
                            Some(Transport::Http3),
                            Some(active_path.endpoint_family),
                        );
                        telemetry.record(
                            ConnectionEventType::RecoveryProbeFailed,
                            Some(failure.stage),
                            ConnectionEventPath::new(
                                failure.transport,
                                failure.address_family,
                            ),
                            None,
                            Some(failure),
                        );
                        break ActiveOutcome::PinMismatch;
                    }
                    Err(error) => {
                        tracing::debug!(%error, "non-bearing H3 recovery probe failed");
                        let failure = error.failure(Some(Transport::Http3), None);
                        telemetry.record(
                            ConnectionEventType::RecoveryProbeFailed,
                            Some(failure.stage),
                            ConnectionEventPath::new(
                                failure.transport,
                                failure.address_family,
                            ),
                            None,
                            Some(failure),
                        );
                        probe = Some(schedule_h3_probe(
                            profile.clone(),
                            Arc::clone(&identity),
                            Arc::clone(&protector),
                            probe_generation.wrapping_add(1),
                            telemetry.clone(),
                        ));
                    }
                }
            }
        }
    };
    network_path.deactivate();
    send.close();
    outcome
}

/// H3 drops its packet/control channels before asynchronous path cleanup has
/// finished. Those closures are not the cause of failure: join the same driver
/// future used by the pump to retain PMTU, authentication and protection errors.
/// No further packets are injected while closing, and cancellation still wins.
async fn wait_for_h3_driver_shutdown(
    driver_wait: impl Future<Output = Result<(), TransportError>>,
    cancellation: &CancellationToken,
    active_path: RuntimePath,
) -> ActiveOutcome {
    tokio::select! {
        biased;
        _ = cancellation.cancelled() => ActiveOutcome::Shutdown,
        result = timeout(PACKET_SEND_TIMEOUT, driver_wait) => {
            match result {
                Ok(result) => driver_shutdown_outcome(result, active_path),
                // Reuse the existing 10-second packet-operation budget. A
                // stuck cleanup is not evidence of a fallback-eligible H3
                // network failure; dropping the pump aborts its owned driver.
                Err(_) => ActiveOutcome::Reconnect(
                    TransportFailure::new(
                        TransportFailureCode::PacketReceiveStalled,
                        TransportStage::PacketReceive,
                    ).on_path(active_path.transport, active_path.endpoint_family),
                ),
            }
        }
    }
}

fn driver_shutdown_outcome(
    result: Result<(), TransportError>,
    active_path: RuntimePath,
) -> ActiveOutcome {
    let failure = match result {
        Ok(()) => TransportError::TunnelClosed.failure(
            Some(active_path.transport),
            Some(active_path.endpoint_family),
        ),
        Err(error) => {
            tracing::debug!(%error, "MASQUE transport driver stopped");
            error.failure(
                Some(active_path.transport),
                Some(active_path.endpoint_family),
            )
        }
    };
    ActiveOutcome::Reconnect(failure)
}

fn migration_is_eligible(
    transport: Transport,
    endpoint_family_available: Option<bool>,
    active_generation: Option<u64>,
    target_generation: u64,
) -> bool {
    transport == Transport::Http3
        && endpoint_family_available != Some(false)
        && active_generation.is_some_and(|generation| target_generation > generation)
}

fn network_change_failure(path: RuntimePath) -> TransportFailure {
    TransportFailure::new(
        TransportFailureCode::PhysicalNetworkChanged,
        TransportStage::SocketConnect,
    )
    .on_path(path.transport, path.endpoint_family)
}

fn record_migration_network_change(telemetry: &ConnectionTelemetry, path: RuntimePath) {
    telemetry.increment_network_change();
    telemetry.record(
        ConnectionEventType::NetworkChanged,
        Some(TransportStage::SocketConnect),
        ConnectionEventPath::known(path.transport, path.endpoint_family),
        None,
        None,
    );
}

async fn wait_for_network_migration(
    pending_migration: &mut Option<PendingNetworkMigration>,
) -> H3MigrationResult {
    match pending_migration {
        Some(migration) => migration.completion.as_mut().await,
        None => std::future::pending().await,
    }
}

async fn wait_for_control(
    control: &mut Option<watch::Receiver<PeerNetworkState>>,
) -> Result<PeerNetworkState, ()> {
    match control {
        Some(control) => {
            control.changed().await.map_err(|_| ())?;
            let state = control.borrow_and_update().clone();
            Ok(state)
        }
        None => std::future::pending().await,
    }
}

fn schedule_h3_probe(
    profile: Profile,
    identity: Arc<MasqueTlsIdentity>,
    protector: Arc<dyn SocketProtector>,
    generation: u32,
    telemetry: ConnectionTelemetry,
) -> ProbeFuture {
    Box::pin(async move {
        sleep(jitter_duration(
            H3_PROBE_INTERVAL,
            H3_PROBE_JITTER_PERCENT,
            generation,
        ))
        .await;
        telemetry.record(
            ConnectionEventType::RecoveryProbeStarted,
            Some(TransportStage::QuicHandshake),
            ConnectionEventPath::new(Some(Transport::Http3), None),
            None,
            None,
        );
        let mut probe_profile = profile;
        probe_profile.transport = TransportPolicy::Http3;
        connect_with_policy(&probe_profile, identity.as_ref(), protector, &telemetry).await
    })
}

async fn wait_for_probe(
    probe: &mut Option<ProbeFuture>,
) -> Result<(MasqueTunnel, AddressFamily), TransportError> {
    match probe {
        Some(probe) => probe.as_mut().await,
        None => std::future::pending().await,
    }
}

async fn connect_while_dropping_packets(
    profile: &Profile,
    identity: Arc<MasqueTlsIdentity>,
    protector: Arc<dyn SocketProtector>,
    packet_io: &mut PacketIo,
    cancellation: &CancellationToken,
    telemetry: &ConnectionTelemetry,
) -> Option<Result<(MasqueTunnel, AddressFamily), TransportError>> {
    let network_generation = protector.network_generation();
    telemetry.reset_attempt();
    let connect = connect_with_policy(
        profile,
        identity.as_ref(),
        Arc::clone(&protector),
        telemetry,
    );
    tokio::pin!(connect);
    loop {
        tokio::select! {
            _ = cancellation.cancelled() => return None,
            _ = wait_for_network_change(&protector, network_generation), if network_generation.is_some() => {
                return Some(Err(TransportError::UnderlyingNetworkChanged));
            }
            result = &mut connect => return Some(result),
            batch = packet_io.receive_outgoing_batch() => {
                batch?;
            }
        }
    }
}

async fn wait_for_network_change(protector: &Arc<dyn SocketProtector>, baseline: Option<u64>) {
    let Some(baseline) = baseline else {
        std::future::pending::<()>().await;
        return;
    };
    loop {
        sleep(Duration::from_millis(100)).await;
        if protector.network_generation() != Some(baseline) {
            return;
        }
    }
}

/// Applies peer control capsules as an additional fail-closed policy over the
/// locally configured full tunnel. We deliberately do not mutate a live TUN
/// address or replace its default route with a peer-provided split route:
/// Windows and Android cannot do that atomically without creating a leak
/// window. A withdrawn family is instead blocked in the shared data plane and
/// reflected as degraded health; withdrawing both families terminates the
/// tunnel so the platform can rebuild it safely.
pub(crate) fn apply_peer_network_state(
    mut path: RuntimePath,
    state: &PeerNetworkState,
    assigned_ipv4: std::net::Ipv4Addr,
    assigned_ipv6: std::net::Ipv6Addr,
) -> RuntimePath {
    if path.ipv4_available {
        path.ipv4_available =
            assignment_allows(state, IpAddr::V4(assigned_ipv4)) && routes_cover_family(state, true);
    }
    if path.ipv6_available {
        path.ipv6_available = assignment_allows(state, IpAddr::V6(assigned_ipv6))
            && routes_cover_family(state, false);
    }
    path
}

fn assignment_allows(state: &PeerNetworkState, address: IpAddr) -> bool {
    !state.assignments_advertised
        || state
            .assigned_addresses
            .iter()
            .any(|prefix| prefix_contains(prefix, address))
}

fn prefix_contains(prefix: &IpPrefix, address: IpAddr) -> bool {
    match (prefix.address, address) {
        (IpAddr::V4(network), IpAddr::V4(address)) => {
            let length = u32::from(prefix.prefix_len);
            if length > 32 {
                return false;
            }
            let mask = if length == 0 {
                0
            } else {
                u32::MAX << (32 - length)
            };
            u32::from(network) & mask == u32::from(address) & mask
        }
        (IpAddr::V6(network), IpAddr::V6(address)) => {
            let length = u32::from(prefix.prefix_len);
            if length > 128 {
                return false;
            }
            let mask = if length == 0 {
                0
            } else {
                u128::MAX << (128 - length)
            };
            u128::from(network) & mask == u128::from(address) & mask
        }
        _ => false,
    }
}

fn routes_cover_family(state: &PeerNetworkState, ipv4: bool) -> bool {
    if !state.routes_advertised {
        return true;
    }

    let maximum = if ipv4 {
        u128::from(u32::MAX)
    } else {
        u128::MAX
    };
    let mut next = 0u128;
    for range in state.available_routes.iter().filter(|range| {
        range.protocol == 0
            && matches!(
                (ipv4, range.start, range.end),
                (true, IpAddr::V4(_), IpAddr::V4(_)) | (false, IpAddr::V6(_), IpAddr::V6(_))
            )
    }) {
        let Some((start, end)) = numeric_range(range) else {
            continue;
        };
        if start > next {
            return false;
        }
        if end == maximum {
            return true;
        }
        next = end.saturating_add(1);
    }
    false
}

fn numeric_range(range: &IpAddressRange) -> Option<(u128, u128)> {
    match (range.start, range.end) {
        (IpAddr::V4(start), IpAddr::V4(end)) => {
            Some((u128::from(u32::from(start)), u128::from(u32::from(end))))
        }
        (IpAddr::V6(start), IpAddr::V6(end)) => Some((u128::from(start), u128::from(end))),
        _ => None,
    }
}

fn packet_allowed_by_peer_state(packet: &[u8], path: RuntimePath) -> bool {
    match packet.first().map(|byte| byte >> 4) {
        Some(4) => path.ipv4_available,
        Some(6) => path.ipv6_available,
        _ => false,
    }
}

fn runtime_path(transport: Transport, endpoint_family: AddressFamily) -> RuntimePath {
    RuntimePath {
        transport,
        endpoint_family,
        // The outer endpoint family is only the CONNECT-IP carrier. WARP's
        // out-of-band identity assigns both payload families over that single
        // active channel. Peer capsules may narrow these flags later.
        ipv4_available: true,
        ipv6_available: true,
    }
}

/// Adds bounded, non-cryptographic scheduling jitter for reconnects and probes.
fn jitter_duration(base: Duration, percent: u64, sequence: u32) -> Duration {
    let base_millis = base.as_millis().min(u128::from(u64::MAX)) as u64;
    let span = base_millis.saturating_mul(percent).saturating_div(100);
    if span == 0 {
        return base;
    }
    let entropy = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|duration| u64::from(duration.subsec_nanos()))
        .unwrap_or_default()
        ^ u64::from(sequence).wrapping_mul(0x9e37_79b9);
    let offset = entropy % span.saturating_mul(2).saturating_add(1);
    Duration::from_millis(base_millis.saturating_sub(span).saturating_add(offset))
}

fn report_failure(
    cancellation: &CancellationToken,
    sender: &watch::Sender<Option<String>>,
    message: String,
) {
    if !cancellation.is_cancelled() && sender.borrow().is_none() {
        let _ = sender.send(Some(message));
    }
}

fn prepare_forwarded_packet(packet: &mut [u8]) -> Result<(), TransportError> {
    crate::h2::validate_ip_packet(packet)?;
    match packet.first().map(|byte| byte >> 4) {
        Some(4) => prepare_ipv4(packet),
        Some(6) => {
            if packet[7] <= 1 {
                return Err(TransportError::MalformedIpPacket);
            }
            packet[7] -= 1;
            Ok(())
        }
        _ => Err(TransportError::MalformedIpPacket),
    }
}

fn prepare_ipv4(packet: &mut [u8]) -> Result<(), TransportError> {
    let header_length = usize::from(packet[0] & 0x0f) * 4;
    if packet[8] <= 1 {
        return Err(TransportError::MalformedIpPacket);
    }
    packet[8] -= 1;
    packet[10] = 0;
    packet[11] = 0;
    let checksum = ipv4_header_checksum(&packet[..header_length]);
    packet[10..12].copy_from_slice(&checksum.to_be_bytes());
    Ok(())
}

fn ipv4_header_checksum(header: &[u8]) -> u16 {
    let mut sum = 0u32;
    for word in header.chunks_exact(2) {
        sum += u32::from(u16::from_be_bytes([word[0], word[1]]));
    }
    if let Some(last) = header.chunks_exact(2).remainder().first() {
        sum += u32::from(*last) << 8;
    }
    while sum > 0xffff {
        sum = (sum & 0xffff) + (sum >> 16);
    }
    !(sum as u16)
}


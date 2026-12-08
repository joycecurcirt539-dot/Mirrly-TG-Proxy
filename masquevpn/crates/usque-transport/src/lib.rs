// Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
// Copyright (c) 2025 Diniboy1123
// Copyright (c) 2026 GeorgeXie2333
// Isolated pure CONNECT-IP (HTTP/3 + HTTP/2 MASQUE) transport engine for Mirrly TG Proxy.

mod connect_ip_control;
mod endpoint_preset;
mod endpoint_race;
mod feature_flags;
mod h2;
mod h3;
mod h3_buffer;
mod icmp;
mod migration_barrier;
mod netstack;
mod network_quality;
mod outbound_packet;
mod packet_batch;
mod path_socket;
mod pin_refresh;
mod pmtu;
mod queue_metrics;
mod recovery_policy;
mod socket;
mod tcp_packet_budget;
mod telemetry;
mod tls_fingerprint;
mod transport_performance;
mod tunnel;
mod udp_io;
mod udp_options;

pub use endpoint_race::excludes_dns_server as excludes_automatic_endpoint_dns_server;
pub use feature_flags::{NetworkFeatureFlags, PRODUCTION_NETWORK_FEATURES};
pub use h2::{
    H2Driver, H2ReceiveHalf, H2SendHalf, H2Tunnel, MasqueTlsIdentity, TransportError, connect_h2,
};
pub use h3::{
    H3Driver, H3MigrationHandle, H3MigrationResult, H3ReceiveHalf, H3SendHalf, H3Tunnel, connect_h3,
};
pub use netstack::{
    ManagedTunnelMonitor, ManagedTunnelRuntime, ManagedTunnelSender, RuntimeHealth, RuntimePath,
    TrafficSnapshot,
};
pub use network_quality::{
    AllocationQuality, CongestionQuality, ConnectionInstanceId, DirectDnsMode, DirectDnsPhase,
    DirectDnsQuality, DirectDnsReasonCode, H2FlowControlQuality, LossQuality, MetricAvailability,
    MetricValue, MigrationPhase, MigrationQuality, MigrationReasonCode, NetworkQualityLevel,
    NetworkQualitySample, NetworkQualitySampler, NetworkQualitySnapshot, NetworkQualityTelemetry,
    PmtuPhase, PmtuQuality, QueueQuality, RttQuality, SocketReceiveQuality, UdpIoQuality,
    spawn_network_quality_sampler,
};
pub use pin_refresh::{EndpointPinRefresher, refresh_endpoint_pin_over_protected_socket};
pub use queue_metrics::QueueKind;
pub use socket::{
    DirectEgressLease, DirectProtocol, ENDPOINT_UNREACHABLE_REASON, NoopSocketProtector,
    PhysicalNetworkAvailability, PhysicalNetworkSnapshot, PhysicalSocketPurpose, PreparedTcpSocket,
    STALE_GENERATION_REASON, SocketHandle, SocketProtector,
};
pub use telemetry::{
    CONNECTION_TIMELINE_CAPACITY, ConnectionEvent, ConnectionEventPath, ConnectionEventType,
    ConnectionMetrics, ConnectionTelemetry, ConnectionTimelineSnapshot,
};
pub use transport_performance::{
    H2ReceivePerformance, H3SendPerformance, QueueBackpressureSnapshot,
    TransportPerformanceSnapshot,
};
pub use udp_io::{
    PooledUdpBuffer, ReceivedDatagram, RecvBatch, SendDatagram, UDP_RECEIVE_SLOT_SIZE,
    UdpBatchFallbackReason, UdpBatchIo, UdpBatchMode,
};
pub use usque_protocol::PeerNetworkState;

pub mod direct_diagnostics {
    #[derive(Debug, Clone, Default, PartialEq, Eq)]
    pub struct DirectGatewaySnapshot;

    #[derive(Debug, Clone, Default)]
    pub(crate) struct DirectGatewayDiagnostics;

    impl DirectGatewayDiagnostics {
        pub(crate) fn snapshot(&self) -> DirectGatewaySnapshot {
            DirectGatewaySnapshot
        }
    }
}
pub use direct_diagnostics::DirectGatewaySnapshot;

pub(crate) mod l4 {
    pub mod performance {
        #[derive(Clone, Debug, Default)]
        pub struct TunWriteObserver;
        #[derive(Clone, Copy, Debug, Default)]
        pub struct TunWriteSample;
    }
}

pub(crate) mod dns {
    use std::net::SocketAddr;
    pub(crate) fn sort_endpoint_candidates(addresses: Vec<SocketAddr>, policy: usque_core::IpPolicy) -> Vec<SocketAddr> {
        let prefer_ipv6 = matches!(policy, usque_core::IpPolicy::PreferIpv6 | usque_core::IpPolicy::Auto);
        let mut v6: Vec<SocketAddr> = addresses.iter().copied().filter(|a| a.is_ipv6()).collect();
        let mut v4: Vec<SocketAddr> = addresses.iter().copied().filter(|a| a.is_ipv4()).collect();
        match policy {
            usque_core::IpPolicy::Ipv4Only => v4,
            usque_core::IpPolicy::Ipv6Only => v6,
            usque_core::IpPolicy::PreferIpv4 => {
                v4.extend(v6);
                v4
            }
            _ if prefer_ipv6 => {
                v6.extend(v4);
                v6
            }
            _ => {
                v4.extend(v6);
                v4
            }
        }
    }
}

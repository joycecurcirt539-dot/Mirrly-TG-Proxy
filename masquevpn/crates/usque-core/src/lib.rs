// Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
// Copyright (c) 2025 Diniboy1123
// Copyright (c) 2026 GeorgeXie2333
// Pure MASQUE subset adapted for Mirrly TG Proxy.

pub mod config;
pub mod endpoints;
pub mod failure;
pub mod identity;
pub mod l4;
pub mod recovery;
pub mod redaction;
pub mod registration;
pub mod state;

pub use config::{
    Account, AppConfig, AppPreferences, CONSUMER_L4_SNI, ConfigError, CongestionControlAlgorithm,
    DEFAULT_PROFILE_ID, DataPlaneMode, DirectDnsMode, DirectDnsSettings, DnsMode,
    EndpointPresetRegion, EndpointPresetTier, EndpointSelection, EndpointSettings,
    FrontendSettings, InitialIdentityOperation, InitialIdentityPhase, IpPolicy, LogLevel,
    MAX_GEO_DIRECT_COUNTRIES, MAX_MASQUE_CONNECTIONS, ManagedEndpointIps, OperatingMode,
    PendingIdentityReplacement, Profile, ProxyAuthCredentials, ProxyDnsMode, ProxySettings,
    RoutingAction, RoutingMatch, RoutingRule, RoutingSettings, SHARED_NETWORK_SECRET_ID,
    SharedNetworkSettings, TlsFingerprint, TransportPolicy, WarpDnsMode, WarpDnsSettings,
    ZERO_TRUST_L4_SNI, l4_server_name, validate_proxy_password, validate_proxy_username,
};
pub use endpoints::{
    AutomaticEndpointPolicy, EndpointPool, endpoint_connection_budget, endpoint_report_budget,
    endpoint_underlay_budget,
};
pub use failure::{
    FailureAction, FailureMetadata, FailureSeverity, TransportFailure, TransportFailureCode,
    TransportStage,
};
pub use identity::{
    ConsumerEntitlement, EndpointPin, IdentityError, IdentityMetadata, IdentityProvider,
    MasqueKeyPair, WarpIdentity, parse_manual_warp_secret,
};
pub use registration::{
    BOOTSTRAP_REGISTRATION_ENDPOINTS, ConsumerRegistrationClient, EndpointPinRefresh,
    PreparedEndpointPinRefresh, REGISTRATION_API_HOST, REGISTRATION_API_PORT, RegistrationError,
    RegistrationOptions, WarpAccountStatus, ZERO_TRUST_PORT, ZERO_TRUST_SNI, ZeroTrustCallback,
    ZeroTrustRegistrationResult, ZeroTrustRegistrationStage, is_zero_trust_endpoint,
    normalize_zero_trust_team, parse_endpoint_pin_refresh_response, parse_zero_trust_callback,
    prepare_endpoint_pin_refresh, zero_trust_login_url,
};
pub use state::{
    AddressFamily, ConnectionError, ConnectionPhase, ConnectionSnapshot, ConnectionWarning,
    EndpointSource, ErrorCode, FrontendKind, FrontendPhase, FrontendStatus, KillSwitchState,
    LockdownState, StateMachine, Statistics, Transport,
};

pub use l4::{
    L4PerformanceSnapshot, L4QueueSnapshot, L4ReceiveInterval, L4ReceiveSnapshot, L4Snapshot,
    L4WaitSnapshot, NativeBuildInfo,
};

use std::net::SocketAddr;
use std::sync::Arc;
use std::time::Duration;

use async_trait::async_trait;
use bytes::{Bytes, BytesMut};
use http::{Method, Request, Version};
use rustls::pki_types::ServerName;
use rustls::{ClientConfig, RootCertStore, crypto::CryptoProvider};
use tokio::time::timeout;
use tokio_util::task::AbortOnDropHandle;
use usque_core::{
    BOOTSTRAP_REGISTRATION_ENDPOINTS, EndpointPinRefresh, PreparedEndpointPinRefresh,
    REGISTRATION_API_HOST, REGISTRATION_API_PORT, TransportFailure, TransportFailureCode as Code,
    TransportStage as Stage, WarpIdentity, parse_endpoint_pin_refresh_response,
    prepare_endpoint_pin_refresh,
};

use crate::h2::{MasqueTlsIdentity, TransportError};
use crate::socket::{LeasedIo, SocketProtector};

const CONTROL_CONNECT_TIMEOUT: Duration = Duration::from_secs(8);
const CONTROL_REQUEST_TIMEOUT: Duration = Duration::from_secs(20);
const MAX_CONTROL_RESPONSE_BYTES: usize = 1024 * 1024;

/// Persists an authenticated enrollment refresh before returning the new
/// transport identity. Returning an identity that was not durably stored
/// violates this contract.
#[async_trait]
pub trait EndpointPinRefresher: Send + Sync {
    async fn refresh(
        &self,
        protector: Arc<dyn SocketProtector>,
    ) -> Result<MasqueTlsIdentity, TransportError>;
}

impl MasqueTlsIdentity {
    pub fn from_warp_identity(identity: &WarpIdentity) -> Result<Self, TransportError> {
        let mut transport = Self::new(
            identity
                .key_pair
                .private_sec1_der()
                .map_err(|_| TransportError::InvalidPrivateKey)?,
            identity.endpoint_pin.spki_der(),
            identity.assigned_ipv4,
            identity.assigned_ipv6,
        )?;
        transport.provider = Some(identity.provider().clone());
        transport.entitlement = identity.entitlement();
        Ok(transport)
    }
}

/// Refreshes a Consumer WARP enrollment over a socket protected by the
/// platform. TLS uses the operating system trust roots and strict hostname
/// verification; the untrusted response is parsed only after HTTP 200.
pub async fn refresh_endpoint_pin_over_protected_socket(
    identity: &WarpIdentity,
    device_name: Option<&str>,
    protector: Arc<dyn SocketProtector>,
) -> Result<EndpointPinRefresh, TransportError> {
    let request = prepare_endpoint_pin_refresh(identity, device_name)
        .map_err(|error| TransportError::EndpointPinRefresh(error.to_string()))?;
    let resolver = Arc::clone(&protector);
    let resolved = tokio::task::spawn_blocking(move || {
        resolver.resolve(REGISTRATION_API_HOST, REGISTRATION_API_PORT)
    })
    .await
    .map_err(|error| TransportError::EndpointPinRefresh(error.to_string()))?;

    let mut candidates = match resolved {
        Ok(addrs) => prefer_ipv6_then_ipv4(
            addrs
                .into_iter()
                .filter(|addr| usable_registration_endpoint(*addr))
                .collect(),
        ),
        Err(_) => Vec::new(),
    };
    for bootstrap in prefer_ipv6_then_ipv4(BOOTSTRAP_REGISTRATION_ENDPOINTS.to_vec()) {
        if !candidates.contains(&bootstrap) {
            candidates.push(bootstrap);
        }
    }

    let mut failure = None;
    for endpoint in candidates {
        if protector.endpoint_family_available(endpoint) == Some(false) {
            continue;
        }
        match refresh_at_endpoint(endpoint, &request, protector.as_ref()).await {
            Ok(refresh) => return Ok(refresh),
            Err(
                error @ (TransportError::SocketProtection(_)
                | TransportError::UnderlyingNetworkChanged),
            ) => return Err(error),
            Err(TransportError::EndpointPinRefreshCause(ref cause))
                if matches!(
                    cause.code,
                    Code::AuthenticationFailed | Code::IdentityInvalid
                ) =>
            {
                return Err(TransportError::EndpointPinRefreshCause(cause.clone()));
            }
            Err(error) => failure = Some(error),
        }
    }
    Err(failure
        .unwrap_or_else(|| refresh_cause(Code::PhysicalDnsUnavailable, Stage::EndpointResolution)))
}

fn usable_registration_endpoint(addr: SocketAddr) -> bool {
    match addr.ip() {
        std::net::IpAddr::V4(v4) => {
            !v4.is_unspecified()
                && !v4.is_loopback()
                && !v4.is_private()
                && !v4.is_link_local()
                && !v4.is_multicast()
                && !v4.is_broadcast()
                && !(v4.octets()[0] == 100 && (v4.octets()[1] & 0xc0) == 64)
        }
        std::net::IpAddr::V6(v6) => {
            !v6.is_unspecified()
                && !v6.is_loopback()
                && !v6.is_multicast()
                && (v6.segments()[0] & 0xffc0) != 0xfe80
                && (v6.segments()[0] & 0xfe00) != 0xfc00
                && v6.to_ipv4_mapped().is_none()
        }
    }
}

async fn refresh_at_endpoint(
    endpoint: SocketAddr,
    request: &PreparedEndpointPinRefresh,
    protector: &dyn SocketProtector,
) -> Result<EndpointPinRefresh, TransportError> {
    let generation = protector.network_generation().unwrap_or_default();
    let (socket, egress_lease) = protector
        .prepare_tcp(
            endpoint,
            crate::socket::PhysicalSocketPurpose::Control,
            generation,
        )
        .await
        .map_err(|reason| crate::socket::SocketPrepareError::from(reason).into_transport_error())?;
    if protector.network_generation().unwrap_or_default() != generation {
        drop(socket);
        drop(egress_lease);
        return Err(TransportError::UnderlyingNetworkChanged);
    }
    let tcp = timeout(CONTROL_CONNECT_TIMEOUT, socket.connect(endpoint))
        .await
        .map_err(|_| refresh_cause(Code::H2TcpConnectFailed, Stage::SocketConnect))?
        .map_err(|_| refresh_cause(Code::H2TcpConnectFailed, Stage::SocketConnect))?;
    tcp.set_nodelay(true)
        .map_err(|_| refresh_cause(Code::H2TcpConnectFailed, Stage::SocketConnect))?;

    let mut configuration = endpoint_pin_tls_config()?;
    configuration.alpn_protocols = vec![b"h2".to_vec()];
    let connector = tokio_rustls::TlsConnector::from(Arc::new(configuration));
    let server_name = ServerName::try_from(REGISTRATION_API_HOST.to_owned())
        .map_err(|error| TransportError::EndpointPinRefresh(error.to_string()))?;
    let tls = timeout(CONTROL_CONNECT_TIMEOUT, connector.connect(server_name, tcp))
        .await
        .map_err(|_| refresh_cause(Code::H2TlsFailed, Stage::TlsHandshake))?
        .map_err(|_| refresh_cause(Code::H2TlsFailed, Stage::TlsHandshake))?;
    if protector.network_generation().unwrap_or_default() != generation {
        return Err(TransportError::UnderlyingNetworkChanged);
    }
    if tls.get_ref().1.alpn_protocol() != Some(b"h2") {
        return Err(TransportError::EndpointPinRefresh(
            "registration API did not negotiate HTTP/2".to_owned(),
        ));
    }

    // Control-plane H2 deliberately keeps the crate's small default receive
    // windows. The 4/8 MiB CONNECT-IP builder in h2.rs is data-plane only.
    let builder = h2::client::Builder::new();
    let (mut sender, connection) = builder
        .handshake(LeasedIo::new(tls, egress_lease))
        .await
        .map_err(refresh_error)?;
    let driver = spawn_control_driver(connection);
    let result = timeout(CONTROL_REQUEST_TIMEOUT, async {
        sender = sender.ready().await.map_err(refresh_error)?;
        let uri = format!(
            "https://{REGISTRATION_API_HOST}{}",
            request.path_and_query()
        );
        let http_request = Request::builder()
            .method(Method::PATCH)
            .version(Version::HTTP_2)
            .uri(uri)
            .header("user-agent", request.user_agent())
            .header("cf-client-version", request.client_version())
            .header("content-type", "application/json; charset=UTF-8")
            .header(
                "authorization",
                format!("Bearer {}", request.bearer_token()),
            )
            .header("content-length", request.body().len())
            .body(())
            .map_err(refresh_error)?;
        let (response, mut body) = sender
            .send_request(http_request, false)
            .map_err(refresh_error)?;
        body.send_data(Bytes::copy_from_slice(request.body()), true)
            .map_err(refresh_error)?;
        let response = response.await.map_err(refresh_error)?;
        let status = response.status();
        if matches!(status.as_u16(), 401 | 403) {
            return Err(refresh_cause(
                Code::AuthenticationFailed,
                Stage::MasqueConnect,
            ));
        }
        let mut body = response.into_body();
        let mut response_bytes = BytesMut::new();
        while let Some(chunk) = body.data().await {
            let chunk = chunk.map_err(refresh_error)?;
            if response_bytes.len().saturating_add(chunk.len()) > MAX_CONTROL_RESPONSE_BYTES {
                return Err(TransportError::EndpointPinRefresh(
                    "registration API returned more than 1 MiB".to_owned(),
                ));
            }
            response_bytes.extend_from_slice(&chunk);
            body.flow_control()
                .release_capacity(chunk.len())
                .map_err(refresh_error)?;
        }
        parse_endpoint_pin_refresh_response(status.as_u16(), &response_bytes)
            .map_err(|_| refresh_cause(Code::IdentityInvalid, Stage::AddressAssignment))
    })
    .await
    .map_err(|_| refresh_cause(Code::H2ConnectRejected, Stage::MasqueConnect));
    driver.abort();
    let _ = driver.await;
    result?
}

fn spawn_control_driver(
    connection: impl std::future::Future<Output = Result<(), h2::Error>> + Send + 'static,
) -> AbortOnDropHandle<Result<(), h2::Error>> {
    AbortOnDropHandle::new(tokio::spawn(connection))
}

fn endpoint_pin_tls_config() -> Result<ClientConfig, TransportError> {
    // Keep this path independent of Rustls' process-global provider inference:
    // dependency feature unification must never turn pin refresh into a panic.
    endpoint_pin_tls_config_with_provider(Arc::new(rustls::crypto::ring::default_provider()))
}

fn endpoint_pin_tls_config_with_provider(
    provider: Arc<CryptoProvider>,
) -> Result<ClientConfig, TransportError> {
    let mut roots = RootCertStore::empty();
    roots.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
    Ok(ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()
        .map_err(refresh_error)?
        .with_root_certificates(roots)
        .with_no_client_auth())
}

fn prefer_ipv6_then_ipv4(mut addresses: Vec<SocketAddr>) -> Vec<SocketAddr> {
    addresses.sort_by_key(|address| if address.is_ipv6() { 0 } else { 1 });
    addresses.dedup();
    addresses
}

fn refresh_cause(code: Code, stage: Stage) -> TransportError {
    TransportError::EndpointPinRefreshCause(Box::new(TransportFailure::new(code, stage)))
}

fn refresh_error(error: impl std::fmt::Display) -> TransportError {
    TransportError::EndpointPinRefresh(error.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn endpoint_pin_tls_config_uses_the_explicit_crypto_provider() {
        let provider = Arc::new(rustls::crypto::ring::default_provider());
        let configuration = endpoint_pin_tls_config_with_provider(Arc::clone(&provider))
            .expect("ring supports the safe default TLS versions");

        assert!(Arc::ptr_eq(configuration.crypto_provider(), &provider));
    }

    #[test]
    fn registration_candidates_are_deduplicated_and_prefer_ipv6() {
        let addresses = vec![
            "192.0.2.1:443".parse().unwrap(),
            "[2001:db8::1]:443".parse().unwrap(),
            "192.0.2.1:443".parse().unwrap(),
        ];
        assert_eq!(
            prefer_ipv6_then_ipv4(addresses),
            vec![
                "[2001:db8::1]:443".parse().unwrap(),
                "192.0.2.1:443".parse().unwrap(),
            ]
        );
    }

    #[tokio::test]
    async fn dropping_refresh_driver_closes_a_pending_control_connection() {
        let (closed, observed) = tokio::sync::oneshot::channel::<()>();
        let (started, ready) = tokio::sync::oneshot::channel();
        let driver = spawn_control_driver(async move {
            let _closed = closed;
            let _ = started.send(());
            std::future::pending::<Result<(), h2::Error>>().await
        });
        ready.await.unwrap();
        drop(driver);
        assert!(
            tokio::time::timeout(Duration::from_secs(1), observed)
                .await
                .unwrap()
                .is_err()
        );
    }
}

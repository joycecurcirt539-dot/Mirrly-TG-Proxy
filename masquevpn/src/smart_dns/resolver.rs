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
    CF_TUNNEL_DNS_V4, DnsRouteDecision, ProbeContour, SmartDnsConfig, SmartDnsMode, SmartDnsPreset,
    SmartDnsTelemetry, SmartDnsUpstreamSpec, UpstreamProtocolPreference,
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

#[derive(Debug, Clone, Copy, Default)]
struct ContourHealth {
    ewma_rtt_ms: u64,
    consecutive_failures: u32,
    cooldown_until: Option<Instant>,
    proxy_verified: Option<bool>,
}

struct UpstreamRuntime {
    spec: SmartDnsUpstreamSpec,
    contours: [Mutex<ContourHealth>; 3],
    preferred_route: Mutex<EgressRoute>,
    warm_h2: tokio::sync::Mutex<Option<h2::client::SendRequest<Bytes>>>,
}

impl UpstreamRuntime {
    fn new(spec: SmartDnsUpstreamSpec) -> Self {
        Self {
            spec,
            contours: [
                Mutex::new(ContourHealth::default()),
                Mutex::new(ContourHealth::default()),
                Mutex::new(ContourHealth::default()),
            ],
            preferred_route: Mutex::new(EgressRoute::InTunnel),
            warm_h2: tokio::sync::Mutex::new(None),
        }
    }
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
    custom_runtimes: Mutex<HashMap<String, Arc<UpstreamRuntime>>>,
    tls_h2_http1: Arc<ClientConfig>,
    tls_dot: Arc<ClientConfig>,
}

type CacheKey = (String, u16, u16, String);

#[derive(Default)]
struct DnsLruCache {
    map: HashMap<CacheKey, CachedDnsEntry>,
    order: VecDeque<CacheKey>,
}

impl DnsLruCache {
    fn get(&mut self, key: &CacheKey, txid: u16) -> Option<Vec<u8>> {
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

    fn insert(&mut self, key: CacheKey, wire_template: Vec<u8>, ttl: Duration) {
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
            .pool_upstreams()
            .into_iter()
            .map(|spec| Arc::new(UpstreamRuntime::new(spec)))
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
            custom_runtimes: Mutex::new(HashMap::new()),
            tls_h2_http1,
            tls_dot,
        }))
    }

    pub fn config(&self) -> &SmartDnsConfig {
        &self.config
    }

    /// Spawns a non-blocking multi-contour startup calibration so General AI/Web,
    /// Supercell, and Console/Other Games pick their fastest verified Smart DNS
    /// servers independently.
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

    async fn warmup_upstreams(self: Arc<Self>) {
        let general_targets = self.warmup_targets_for(ProbeContour::General);
        let supercell_targets = self.warmup_targets_for(ProbeContour::Supercell);
        let other_games_targets = self.warmup_targets_for(ProbeContour::OtherGames);

        let (general_res, supercell_res, other_games_res) = tokio::join!(
            Arc::clone(&self).probe_contour(ProbeContour::General, general_targets),
            Arc::clone(&self).probe_contour(ProbeContour::Supercell, supercell_targets),
            Arc::clone(&self).probe_contour(ProbeContour::OtherGames, other_games_targets),
        );

        if let Some((label, rtt_ms, _)) = general_res {
            self.telemetry.set_warmup_winner(&label, rtt_ms, false);
        }

        // Prefer proxy-verified Supercell or OtherGames winner with lowest RTT for game status
        let best_game = [supercell_res, other_games_res]
            .into_iter()
            .flatten()
            .min_by_key(|(_, rtt_ms, verified)| (u8::from(!*verified), *rtt_ms));
        if let Some((label, rtt_ms, _)) = best_game {
            self.telemetry.set_warmup_winner(&label, rtt_ms, true);
        }
    }

    fn warmup_targets_for(&self, contour: ProbeContour) -> Vec<Arc<UpstreamRuntime>> {
        match contour {
            ProbeContour::General => match self.config.preset {
                SmartDnsPreset::Auto => self
                    .upstreams
                    .iter()
                    .filter(|u| u.spec.supports_contour(ProbeContour::General))
                    .cloned()
                    .collect(),
                SmartDnsPreset::Custom => self
                    .config
                    .upstreams
                    .first()
                    .map(|spec| vec![self.runtime_for_custom(spec)])
                    .unwrap_or_default(),
                _ => {
                    let route = self.config.resolve_route(ProbeContour::General.probe_domain());
                    self.ordered_candidates(&route).into_iter().take(2).collect()
                }
            },
            ProbeContour::Supercell | ProbeContour::OtherGames => {
                if !self.config.has_any_games_routing() {
                    return Vec::new();
                }
                if let Some(custom) = &self.config.games_custom_upstream {
                    return vec![self.runtime_for_custom(custom)];
                }
                match self.config.games_preset {
                    SmartDnsPreset::Auto | SmartDnsPreset::Custom => self
                        .upstreams
                        .iter()
                        .filter(|u| u.spec.supports_contour(contour))
                        .cloned()
                        .collect(),
                    SmartDnsPreset::NullsProxy if contour == ProbeContour::OtherGames => {
                        Vec::new()
                    }
                    _ => {
                        let route = self.config.resolve_route(contour.probe_domain());
                        self.ordered_candidates(&route).into_iter().take(2).collect()
                    }
                }
            }
        }
    }

    async fn probe_contour(
        self: Arc<Self>,
        contour: ProbeContour,
        targets: Vec<Arc<UpstreamRuntime>>,
    ) -> Option<(String, u64, bool)> {
        if targets.is_empty() {
            return None;
        }

        let domain = contour.probe_domain();
        let Some(cf_query) = build_a_query(domain, 0x51a0) else {
            return None;
        };

        let baseline_fut = self.mux.query_udp(
            SocketAddrV4::new(CF_TUNNEL_DNS_V4, 53),
            &cf_query,
            Duration::from_millis(1200),
        );

        let mut join_set = tokio::task::JoinSet::new();
        for upstream in targets {
            let engine = Arc::clone(&self);
            let txid = engine.txid_seq.fetch_add(1, Ordering::Relaxed);
            if let Some(probe_wire) = build_a_query(domain, txid) {
                join_set.spawn(async move {
                    let started = Instant::now();
                    let res = engine
                        .query_single_upstream_for_contour(
                            &upstream,
                            &probe_wire,
                            txid,
                            contour,
                            contour.is_game(),
                            false,
                        )
                        .await;
                    let rtt = (started.elapsed().as_millis() as u64).max(1);
                    (upstream, rtt, res)
                });
            }
        }

        let (baseline_res, mut results) = tokio::join!(baseline_fut, async {
            let mut collected = Vec::new();
            while let Some(res) = join_set.join_next().await {
                if let Ok(item) = res {
                    collected.push(item);
                }
            }
            collected
        });

        let baseline_ips: Option<Vec<Ipv4Addr>> = baseline_res.ok().and_then(|wire| {
            let mut ips = extract_ipv4_answers(&wire);
            ips.sort_unstable();
            ips.dedup();
            if ips.is_empty() { None } else { Some(ips) }
        });

        let mut best: Option<(String, u64, bool)> = None;
        for (upstream, rtt_ms, outcome) in results.drain(..) {
            if let Ok(validated) = outcome {
                let verified = evaluate_proxy_verification(&validated, baseline_ips.as_deref());
                if let Ok(mut h) = upstream.contours[contour as usize].lock() {
                    h.proxy_verified = Some(verified);
                }
                let candidate = (upstream.spec.label.clone(), rtt_ms, verified);
                let replaces = match &best {
                    None => true,
                    Some((_, best_rtt, best_ver)) => {
                        (u8::from(!verified), rtt_ms) < (u8::from(!*best_ver), *best_rtt)
                    }
                };
                if replaces {
                    best = Some(candidate);
                }
            }
        }
        best
    }

    fn runtime_for_custom(&self, spec: &SmartDnsUpstreamSpec) -> Arc<UpstreamRuntime> {
        if let Some(existing) = self.upstreams.iter().find(|u| u.spec.id == spec.id) {
            return Arc::clone(existing);
        }
        if let Ok(mut map) = self.custom_runtimes.lock() {
            return map
                .entry(spec.id.clone())
                .or_insert_with(|| Arc::new(UpstreamRuntime::new(spec.clone())))
                .clone();
        }
        Arc::new(UpstreamRuntime::new(spec.clone()))
    }

    /// Dispatches an intercepted TUN DNS packet asynchronously without stalling
    /// the L3 packet pump. Completed replies are pushed to `tun_reply_tx`.
    pub fn spawn_query(
        self: &Arc<Self>,
        query: DnsQueryPacket,
        tun_reply_tx: mpsc::Sender<Bytes>,
        cancel: CancellationToken,
    ) {
        let cache_key: CacheKey = (
            query.qname.clone(),
            query.qtype,
            query.qclass,
            query.route.cache_scope().to_owned(),
        );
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

    async fn resolve_wire(&self, query: &DnsQueryPacket, cache_key: &CacheKey) -> Option<Vec<u8>> {
        let (contour, is_game_telemetry) = match &query.route {
            DnsRouteDecision::DirectFastNat => (ProbeContour::General, false),
            DnsRouteDecision::SmartPool {
                contour,
                is_game_telemetry,
                ..
            } => (*contour, *is_game_telemetry),
        };
        let ordered = self.ordered_candidates(&query.route);
        for upstream in &ordered {
            if let Ok(validated) = self
                .query_single_upstream_for_contour(
                    upstream,
                    &query.wire_query,
                    query.txid,
                    contour,
                    is_game_telemetry,
                    true,
                )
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

    fn ordered_candidates(&self, route: &DnsRouteDecision) -> Vec<Arc<UpstreamRuntime>> {
        let DnsRouteDecision::SmartPool {
            contour,
            pinned_preset,
            custom_upstream,
            allow_fallback_to_pool,
            ..
        } = route
        else {
            return Vec::new();
        };

        let now = Instant::now();
        let mut out = Vec::new();
        if let Some(spec) = custom_upstream {
            out.push(self.runtime_for_custom(spec));
            if !*allow_fallback_to_pool {
                return out;
            }
            let pool = select_ordered_candidates(
                &self.upstreams,
                *contour,
                None,
                true,
                now,
            );
            for up in pool {
                if up.spec.id != spec.id {
                    out.push(up);
                }
            }
            return out;
        }

        select_ordered_candidates(
            &self.upstreams,
            *contour,
            *pinned_preset,
            *allow_fallback_to_pool,
            now,
        )
    }

    async fn query_single_upstream_for_contour(
        &self,
        upstream: &UpstreamRuntime,
        wire_query: &[u8],
        request_txid: u16,
        contour: ProbeContour,
        is_game_telemetry: bool,
        record_telemetry: bool,
    ) -> Result<ValidatedDnsResponse, String> {
        let started = Instant::now();
        let ips = self.resolve_upstream_ips(&upstream.spec.host).await?;
        let preferred_route = upstream
            .preferred_route
            .lock()
            .ok()
            .map(|r| *r)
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
                    let rtt_ms = (started.elapsed().as_millis() as u64).max(1);
                    if let Ok(mut pref) = upstream.preferred_route.lock() {
                        *pref = route;
                    }
                    if let Ok(mut h) = upstream.contours[contour as usize].lock() {
                        h.consecutive_failures = 0;
                        h.cooldown_until = None;
                        h.ewma_rtt_ms = if h.ewma_rtt_ms == 0 {
                            rtt_ms
                        } else {
                            (h.ewma_rtt_ms * 3 + rtt_ms) / 4
                        };
                    }
                    if record_telemetry {
                        self.telemetry.record_success_for_contour(
                            &upstream.spec.label,
                            rtt_ms,
                            is_game_telemetry,
                        );
                    }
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

        if let Ok(mut h) = upstream.contours[contour as usize].lock() {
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

fn evaluate_proxy_verification(
    validated: &ValidatedDnsResponse,
    baseline_ips: Option<&[Ipv4Addr]>,
) -> bool {
    if validated.rcode != 0 {
        return false;
    }
    let mut ips = extract_ipv4_answers(&validated.wire);
    ips.sort_unstable();
    ips.dedup();
    if ips.is_empty() {
        return false;
    }
    match baseline_ips {
        Some(base) if !base.is_empty() => ips.as_slice() != base,
        _ => true,
    }
}

fn select_ordered_candidates(
    upstreams: &[Arc<UpstreamRuntime>],
    contour: ProbeContour,
    pinned_preset: Option<SmartDnsPreset>,
    allow_fallback_to_pool: bool,
    now: Instant,
) -> Vec<Arc<UpstreamRuntime>> {
    if let Some(pinned) = pinned_preset {
        let pinned_id = pinned.wire_id();
        let mut pinned_active: Option<Arc<UpstreamRuntime>> = None;
        let mut pinned_cooling: Option<Arc<UpstreamRuntime>> = None;
        let mut rest_active = Vec::new();
        let mut rest_cooling = Vec::new();

        for (idx, up) in upstreams.iter().enumerate() {
            let is_pinned = up.spec.id == pinned_id;
            if !is_pinned && (!allow_fallback_to_pool || !up.spec.supports_contour(contour)) {
                continue;
            }
            let (in_cooldown, key) = contour_sort_state(up, contour, idx, now);
            if is_pinned {
                if in_cooldown {
                    pinned_cooling = Some(Arc::clone(up));
                } else {
                    pinned_active = Some(Arc::clone(up));
                }
            } else if in_cooldown {
                rest_cooling.push((key, Arc::clone(up)));
            } else {
                rest_active.push((key, Arc::clone(up)));
            }
        }

        rest_active.sort_by_key(|(k, _)| *k);
        rest_cooling.sort_by_key(|(k, _)| *k);

        let mut out = Vec::new();
        if let Some(p) = pinned_active {
            out.push(p);
        }
        out.extend(rest_active.into_iter().map(|(_, u)| u));
        if let Some(p) = pinned_cooling {
            out.push(p);
        }
        out.extend(rest_cooling.into_iter().map(|(_, u)| u));
        return out;
    }

    let mut active = Vec::new();
    let mut cooling = Vec::new();
    for (idx, up) in upstreams.iter().enumerate() {
        if !up.spec.supports_contour(contour) {
            continue;
        }
        let (in_cooldown, key) = contour_sort_state(up, contour, idx, now);
        if in_cooldown {
            cooling.push((key, Arc::clone(up)));
        } else {
            active.push((key, Arc::clone(up)));
        }
    }
    active.sort_by_key(|(k, _)| *k);
    cooling.sort_by_key(|(k, _)| *k);

    let mut out: Vec<Arc<UpstreamRuntime>> = active.into_iter().map(|(_, u)| u).collect();
    out.extend(cooling.into_iter().map(|(_, u)| u));
    out
}

fn contour_sort_state(
    up: &UpstreamRuntime,
    contour: ProbeContour,
    idx: usize,
    now: Instant,
) -> (bool, (u8, u64, usize)) {
    match up.contours[contour as usize].lock() {
        Ok(h) => {
            let in_cooldown = h.cooldown_until.is_some_and(|until| until > now);
            let tier = match h.proxy_verified {
                Some(true) => 0u8,
                None => 1u8,
                Some(false) => 2u8,
            };
            let rtt = if h.ewma_rtt_ms > 0 {
                h.ewma_rtt_ms
            } else {
                10_000 + (idx as u64) * 100
            };
            (in_cooldown, (tier, rtt, idx))
        }
        Err(_) => (false, (1u8, 10_000 + (idx as u64) * 100, idx)),
    }
}

#[cfg(test)]
mod tests {
    use super::super::builtin_presets;
    use super::*;

    fn runtime_pool() -> Vec<Arc<UpstreamRuntime>> {
        builtin_presets()
            .into_iter()
            .map(|spec| Arc::new(UpstreamRuntime::new(spec)))
            .collect()
    }

    fn set_health(
        pool: &[Arc<UpstreamRuntime>],
        id: &str,
        contour: ProbeContour,
        ewma_rtt_ms: u64,
        proxy_verified: Option<bool>,
        cooldown_until: Option<Instant>,
    ) {
        let up = pool.iter().find(|u| u.spec.id == id).unwrap();
        let mut h = up.contours[contour as usize].lock().unwrap();
        h.ewma_rtt_ms = ewma_rtt_ms;
        h.proxy_verified = proxy_verified;
        h.cooldown_until = cooldown_until;
    }

    fn fake_a_response(domain: &str, rcode: u8, ips: &[Ipv4Addr]) -> ValidatedDnsResponse {
        let mut wire = build_a_query(domain, 0x1234).unwrap();
        wire[2] = 0x81;
        wire[3] = 0x80 | (rcode & 0x0f);
        wire[6..8].copy_from_slice(&(ips.len() as u16).to_be_bytes());
        for ip in ips {
            wire.extend_from_slice(&[0xc0, 0x0c, 0x00, 0x01, 0x00, 0x01, 0, 0, 0, 60, 0, 4]);
            wire.extend_from_slice(&ip.octets());
        }
        ValidatedDnsResponse {
            wire,
            ttl: Duration::from_secs(60),
            rcode,
            has_ip_answer: !ips.is_empty(),
        }
    }

    #[test]
    fn supercell_contour_prefers_proxy_verified_and_excludes_non_game_upstreams() {
        let pool = runtime_pool();
        let now = Instant::now();

        // Only nullsproxy and webshift are enabled for Supercell; verify ordering between them.
        set_health(&pool, "malw", ProbeContour::Supercell, 10, Some(true), None);
        set_health(&pool, "astracat", ProbeContour::Supercell, 12, Some(true), None);
        set_health(&pool, "webshift", ProbeContour::Supercell, 45, Some(true), None);
        set_health(&pool, "nullsproxy", ProbeContour::Supercell, 25, Some(true), None);

        let ordered = select_ordered_candidates(&pool, ProbeContour::Supercell, None, true, now);
        let ids: Vec<&str> = ordered.iter().map(|u| u.spec.id.as_str()).collect();

        assert_eq!(ids, vec!["nullsproxy", "webshift"]);

        // If nullsproxy returned identical 1.1.1.1 IP (not proxying), verified webshift moves ahead
        set_health(&pool, "nullsproxy", ProbeContour::Supercell, 15, Some(false), None);
        let reordered = select_ordered_candidates(&pool, ProbeContour::Supercell, None, true, now);
        let reordered_ids: Vec<&str> = reordered.iter().map(|u| u.spec.id.as_str()).collect();
        assert_eq!(reordered_ids, vec!["webshift", "nullsproxy"]);
    }

    #[test]
    fn other_games_contour_uses_only_webshift() {
        let pool = runtime_pool();
        let now = Instant::now();
        let ordered = select_ordered_candidates(&pool, ProbeContour::OtherGames, None, true, now);
        let ids: Vec<&str> = ordered.iter().map(|u| u.spec.id.as_str()).collect();
        assert_eq!(ids, vec!["webshift"]);
    }

    #[test]
    fn pinned_preset_stays_first_regardless_of_faster_peer_rtt() {
        let pool = runtime_pool();
        let now = Instant::now();
        set_health(&pool, "nullsproxy", ProbeContour::Supercell, 18, Some(true), None);
        set_health(&pool, "webshift", ProbeContour::Supercell, 65, Some(true), None);

        let ordered = select_ordered_candidates(
            &pool,
            ProbeContour::Supercell,
            Some(SmartDnsPreset::Webshift),
            true,
            now,
        );
        let ids: Vec<&str> = ordered.iter().map(|u| u.spec.id.as_str()).collect();
        assert_eq!(ids, vec!["webshift", "nullsproxy"]);
    }

    #[test]
    fn evaluate_proxy_verification_detects_real_proxy_override_vs_1111_baseline() {
        let base = [Ipv4Addr::new(52, 85, 10, 1)];
        let same_as_cf = fake_a_response("game.brawlstarsgame.com", 0, &base);
        let proxied = fake_a_response(
            "game.brawlstarsgame.com",
            0,
            &[Ipv4Addr::new(91, 108, 12, 34)],
        );
        let nxdomain = fake_a_response("game.brawlstarsgame.com", 3, &[]);

        assert!(!evaluate_proxy_verification(&same_as_cf, Some(&base)));
        assert!(evaluate_proxy_verification(&proxied, Some(&base)));
        assert!(!evaluate_proxy_verification(&nxdomain, Some(&base)));
        assert!(evaluate_proxy_verification(&proxied, None));
    }

    #[test]
    fn dns_lru_cache_isolates_identical_domain_across_routing_scopes() {
        let mut cache = DnsLruCache::default();
        let nulls_key: CacheKey = (
            "brawlstars.com".to_owned(),
            1,
            1,
            "preset:nullsproxy".to_owned(),
        );
        let webshift_key: CacheKey = (
            "brawlstars.com".to_owned(),
            1,
            1,
            "preset:webshift".to_owned(),
        );

        let resp_nulls = fake_a_response("brawlstars.com", 0, &[Ipv4Addr::new(185, 10, 20, 30)]);
        let resp_webshift = fake_a_response("brawlstars.com", 0, &[Ipv4Addr::new(195, 40, 50, 60)]);

        cache.insert(nulls_key.clone(), resp_nulls.wire, Duration::from_secs(60));
        cache.insert(webshift_key.clone(), resp_webshift.wire, Duration::from_secs(60));

        let hit_nulls = cache.get(&nulls_key, 0xAAAA).unwrap();
        let hit_webshift = cache.get(&webshift_key, 0xBBBB).unwrap();

        assert_eq!(extract_ipv4_answers(&hit_nulls), vec![Ipv4Addr::new(185, 10, 20, 30)]);
        assert_eq!(extract_ipv4_answers(&hit_webshift), vec![Ipv4Addr::new(195, 40, 50, 60)]);
        assert_eq!(&hit_nulls[0..2], &0xAAAAu16.to_be_bytes());
        assert_eq!(&hit_webshift[0..2], &0xBBBBu16.to_be_bytes());
    }
}

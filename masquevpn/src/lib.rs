// Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
// Copyright (c) 2025 Diniboy1123
// Copyright (c) 2026 GeorgeXie2333
// Isolated pure-L3 MASQUE WARP JNI boundary for Mirrly TG Proxy.

#![allow(non_snake_case)]

mod android_runtime;
mod session_pump;
pub mod smart_dns;
mod tun_read_slab;

use std::net::{IpAddr, SocketAddr};
use std::sync::Arc;
use std::sync::atomic::{AtomicU64, Ordering};

use async_trait::async_trait;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::{Global, JObject, JObjectArray, JString, JValue};
use jni::sys::{jint, jlong, jstring};
use jni::{EnvUnowned, JavaVM, jni_sig, jni_str};
use serde::{Deserialize, Serialize};
use usque_core::{
    CongestionControlAlgorithm, ConsumerEntitlement, ConsumerRegistrationClient, IpPolicy, Profile,
    RegistrationOptions, TlsFingerprint, TransportPolicy, WarpIdentity, parse_manual_warp_secret,
};
use usque_transport::{
    DirectEgressLease, DirectProtocol, EndpointPinRefresher, MasqueTlsIdentity,
    STALE_GENERATION_REASON, SocketHandle, SocketProtector, TransportError,
    refresh_endpoint_pin_over_protected_socket,
};

const FAMILY_MASK_IPV4: i32 = 1;
const FAMILY_MASK_IPV6: i32 = 2;
const FAMILY_MASK_AUTHORITATIVE: i32 = 4;

const BIND_BOUND: i32 = 0;
const BIND_STALE: i32 = 1;

#[cfg(target_os = "android")]
pub fn android_log(level: i32, tag: &str, msg: &str) {
    use std::ffi::CString;
    unsafe extern "C" {
        fn __android_log_print(prio: libc::c_int, tag: *const libc::c_char, fmt: *const libc::c_char, ...) -> libc::c_int;
    }
    if let (Ok(c_tag), Ok(c_msg)) = (CString::new(tag), CString::new(msg)) {
        unsafe {
            __android_log_print(level, c_tag.as_ptr(), b"%s\0".as_ptr() as *const libc::c_char, c_msg.as_ptr());
        }
    }
}

#[derive(Debug, Clone, Deserialize, Default)]
#[serde(rename_all = "camelCase")]
struct StartConfigPayload {
    #[serde(default = "default_transport")]
    transport: String,
    #[serde(default = "default_fingerprint")]
    tls_fingerprint: String,
    #[serde(default = "default_cc")]
    congestion_control: String,
    #[serde(default = "default_ip_policy")]
    ip_policy: String,
    #[serde(default = "default_mtu")]
    mtu: u16,
    #[serde(default)]
    allow_lan: bool,
    #[serde(default)]
    custom_endpoint_v4: Option<String>,
    #[serde(default)]
    custom_endpoint_v6: Option<String>,
    #[serde(default)]
    sni: Option<String>,
    #[serde(default = "default_dns_mode")]
    dns_mode: String,
    #[serde(default = "default_dns_preset")]
    dns_preset: String,
    #[serde(default)]
    custom_dns_endpoint: Option<String>,
    #[serde(default = "default_games_dns_preset")]
    games_dns_preset: String,
    #[serde(default)]
    games_custom_dns_endpoint: Option<String>,
    #[serde(default)]
    enabled_dns_categories: Option<Vec<String>>,
    #[serde(default)]
    custom_smart_domains: Vec<String>,
    #[serde(default)]
    domain_rules: Vec<smart_dns::DomainRuleInput>,
}

fn default_transport() -> String {
    "auto".to_owned()
}
fn default_fingerprint() -> String {
    "chrome155".to_owned()
}
fn default_cc() -> String {
    "cubic".to_owned()
}
fn default_ip_policy() -> String {
    "auto".to_owned()
}
fn default_mtu() -> u16 {
    1280
}
fn default_dns_mode() -> String {
    "full_custom".to_owned()
}
fn default_dns_preset() -> String {
    "auto".to_owned()
}
fn default_games_dns_preset() -> String {
    "nullsproxy".to_owned()
}

impl StartConfigPayload {
    fn to_core_profile(&self) -> Result<Profile, String> {
        let mut profile = Profile::default();
        profile.transport = match self.transport.as_str() {
            "http3" => TransportPolicy::Http3,
            "http2" => TransportPolicy::Http2,
            "auto" | "" => TransportPolicy::Auto,
            other => return Err(format!("invalid transport policy: {other}")),
        };
        profile.tls_fingerprint = match self.tls_fingerprint.as_str() {
            "chrome155" | "chrome" | "" => TlsFingerprint::Chrome155,
            "native" | "default" | "standard" => TlsFingerprint::Default,
            other => return Err(format!("invalid tls fingerprint: {other}")),
        };
        profile.congestion_control = match self.congestion_control.as_str() {
            "cubic" | "" => CongestionControlAlgorithm::Cubic,
            "bbr" | "bbr2" => CongestionControlAlgorithm::Bbr,
            "bbr3" => CongestionControlAlgorithm::Bbr3,
            "reno" => CongestionControlAlgorithm::Reno,
            other => return Err(format!("invalid congestion control: {other}")),
        };
        profile.ip_policy = match self.ip_policy.as_str() {
            "auto" | "" => IpPolicy::Auto,
            "prefer_ipv4" | "preferIpv4" => IpPolicy::PreferIpv4,
            "prefer_ipv6" | "preferIpv6" => IpPolicy::PreferIpv6,
            "ipv4_only" | "ipv4Only" => IpPolicy::Ipv4Only,
            "ipv6_only" | "ipv6Only" => IpPolicy::Ipv6Only,
            other => return Err(format!("invalid ip policy: {other}")),
        };
        profile.mtu = self.mtu.clamp(1280, 9000);
        profile.allow_lan = self.allow_lan;
        if let Some(sni) = self.sni.as_ref().map(|s| s.trim()).filter(|s| !s.is_empty()) {
            profile.endpoint.sni = sni.to_owned();
        }
        if let Some(v4) = self
            .custom_endpoint_v4
            .as_ref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
        {
            profile.endpoint.ipv4 = v4
                .parse()
                .map_err(|_| format!("invalid IPv4 endpoint: {v4}"))?;
            profile.endpoint.selection = usque_core::EndpointSelection::Custom;
        }
        if let Some(v6) = self
            .custom_endpoint_v6
            .as_ref()
            .map(|s| s.trim())
            .filter(|s| !s.is_empty())
        {
            profile.endpoint.ipv6 = v6
                .parse()
                .map_err(|_| format!("invalid IPv6 endpoint: {v6}"))?;
            profile.endpoint.selection = usque_core::EndpointSelection::Custom;
        }
        profile.validate().map_err(|e| e.to_string())?;
        Ok(profile)
    }

    fn to_smart_dns_config(&self) -> Result<smart_dns::SmartDnsConfig, String> {
        smart_dns::SmartDnsConfig::build_extended(
            &self.dns_mode,
            &self.dns_preset,
            self.custom_dns_endpoint.as_deref(),
            &self.games_dns_preset,
            self.games_custom_dns_endpoint.as_deref(),
            self.enabled_dns_categories.as_deref(),
            &self.custom_smart_domains,
            &self.domain_rules,
        )
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct IdentityOperationResponse {
    ok: bool,
    identity_json: Option<String>,
    device_id: Option<String>,
    ipv4: Option<String>,
    ipv6: Option<String>,
    entitlement: Option<String>,
    account_type: Option<String>,
    has_license: bool,
    error: Option<String>,
}

impl IdentityOperationResponse {
    fn from_identity(identity: &WarpIdentity, account_type: Option<String>) -> Self {
        let entitlement_str = match identity.entitlement() {
            Some(ConsumerEntitlement::WarpPlus) => "warp_plus",
            _ => "free",
        };
        let portable = identity.to_portable_secret_json().ok().map(|z| (*z).clone());
        Self {
            ok: portable.is_some(),
            identity_json: portable,
            device_id: Some(identity.device_id().to_owned()),
            ipv4: Some(identity.assigned_ipv4.to_string()),
            ipv6: Some(identity.assigned_ipv6.to_string()),
            entitlement: Some(entitlement_str.to_owned()),
            account_type,
            has_license: identity.license().is_some_and(|l| !l.trim().is_empty()),
            error: None,
        }
    }

    fn err(msg: impl Into<String>) -> Self {
        Self {
            ok: false,
            identity_json: None,
            device_id: None,
            ipv4: None,
            ipv6: None,
            entitlement: None,
            account_type: None,
            has_license: false,
            error: Some(msg.into()),
        }
    }

    fn to_json_string(&self) -> String {
        serde_json::to_string(self)
            .unwrap_or_else(|_| r#"{"ok":false,"error":"json serialization failed"}"#.to_owned())
    }
}

pub struct AndroidSocketProtector {
    java_vm: JavaVM,
    service: Global<JObject<'static>>,
    generation: AtomicU64,
}

impl AndroidSocketProtector {
    pub fn update_generation(&self, next: u64) {
        self.generation.fetch_max(next, Ordering::AcqRel);
    }

    pub fn refresh_network_generation(&self) -> u64 {
        let queried = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i64> {
                env.call_method(
                    &self.service,
                    jni_str!("getUnderlyingNetworkGeneration"),
                    jni_sig!("()J"),
                    &[],
                )
                .and_then(|v| v.j())
            })
            .unwrap_or(0);
        let valid_gen = u64::try_from(queried.max(0)).unwrap_or(0);
        let updated = self.generation.fetch_max(valid_gen, Ordering::AcqRel).max(valid_gen);
        #[cfg(target_os = "android")]
        android_log(3, "MasqueSocketBinder", &format!("refreshed generation from Java: queried={queried}, now={updated}"));
        updated
    }

    fn bind_fd(&self, fd: i32, expected_gen: i64, require_protection: bool) -> i32 {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i32> {
                env.call_method(
                    &self.service,
                    jni_str!("protectAndBindSocket"),
                    jni_sig!("(IJZ)I"),
                    &[
                        JValue::Int(fd),
                        JValue::Long(expected_gen),
                        JValue::Bool(require_protection),
                    ],
                )
                .and_then(|v| v.i())
            })
            .unwrap_or(2)
    }

    fn family_mask(&self) -> Option<i32> {
        self.java_vm
            .attach_current_thread(|env| -> jni::errors::Result<i32> {
                env.call_method(
                    &self.service,
                    jni_str!("getUnderlyingFamilyMask"),
                    jni_sig!("()I"),
                    &[],
                )
                .and_then(|v| v.i())
            })
            .ok()
    }

    fn bind_socket_for_generation(&self, fd: i32, mut expected_gen: u64) -> Result<(), String> {
        let mut status = self.bind_fd(fd, i64::try_from(expected_gen).unwrap_or(0), true);
        if status == BIND_STALE {
            expected_gen = self.refresh_network_generation();
            #[cfg(target_os = "android")]
            android_log(4, "MasqueSocketBinder", &format!("bind_fd fd={fd} was BIND_STALE; retrying with refreshed gen={expected_gen}"));
            status = self.bind_fd(fd, i64::try_from(expected_gen).unwrap_or(0), true);
        }
        match status {
            BIND_BOUND => Ok(()),
            BIND_STALE => Err(STALE_GENERATION_REASON.to_owned()),
            _ => Err("Android VpnService rejected socket protection".to_owned()),
        }
    }
}

#[async_trait]
impl SocketProtector for AndroidSocketProtector {
    fn protect(&self, socket: SocketHandle) -> Result<(), String> {
        let fd = i32::try_from(socket.value())
            .map_err(|_| "socket file descriptor out of range".to_owned())?;
        let expected_generation = self.generation.load(Ordering::Acquire);
        self.bind_socket_for_generation(fd, expected_generation)
    }

    async fn protect_for_target_generation(
        &self,
        socket: SocketHandle,
        _remote: SocketAddr,
        _protocol: DirectProtocol,
        expected_generation: u64,
    ) -> Result<DirectEgressLease, String> {
        let fd = i32::try_from(socket.value())
            .map_err(|_| "socket file descriptor out of range".to_owned())?;
        if self.generation.load(Ordering::Acquire) != expected_generation {
            return Err(STALE_GENERATION_REASON.to_owned());
        }
        self.bind_socket_for_generation(fd, expected_generation)?;
        if self.generation.load(Ordering::Acquire) != expected_generation {
            return Err(STALE_GENERATION_REASON.to_owned());
        }
        Ok(DirectEgressLease::for_generation(expected_generation))
    }

    fn endpoint_family_available(&self, endpoint: SocketAddr) -> Option<bool> {
        let mask = self.family_mask()?;
        if (mask & FAMILY_MASK_AUTHORITATIVE) == 0 {
            return None;
        }
        if endpoint.is_ipv4() {
            Some((mask & FAMILY_MASK_IPV4) != 0)
        } else {
            Some((mask & FAMILY_MASK_IPV6) != 0)
        }
    }

    fn network_generation(&self) -> Option<u64> {
        Some(self.generation.load(Ordering::Acquire))
    }

    fn resolve(&self, host: &str, port: u16) -> Result<Vec<SocketAddr>, String> {
        let ips = self
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<Vec<String>> {
                let host_obj = env.new_string(host)?;
                let res = env
                    .call_method(
                        &self.service,
                        jni_str!("resolveUnderlyingHost"),
                        jni_sig!("(Ljava/lang/String;)[Ljava/lang/String;"),
                        &[JValue::Object(&host_obj)],
                    )?
                    .l()?;
                if res.is_null() {
                    return Ok(Vec::new());
                }
                let arr = env.cast_local::<JObjectArray<JString<'static>>>(res)?;
                let len = arr.len(env)?;
                let mut out = Vec::with_capacity(len);
                for idx in 0..len {
                    let elem = arr.get_element(env, idx)?;
                    if !elem.is_null() {
                        out.push(elem.try_to_string(env)?);
                    }
                }
                Ok(out)
            })
            .map_err(|e| format!("resolveUnderlyingHost JNI error: {e}"))?;

        let addrs: Vec<SocketAddr> = ips
            .into_iter()
            .filter_map(|ip_str| ip_str.parse::<IpAddr>().ok())
            .map(|ip| SocketAddr::new(ip, port))
            .collect();
        if addrs.is_empty() {
            Err(format!("DNS resolution returned no addresses for {host}"))
        } else {
            Ok(addrs)
        }
    }
}

pub struct AndroidEndpointPinRefresher {
    identity: tokio::sync::Mutex<WarpIdentity>,
    protector: Arc<AndroidSocketProtector>,
}

impl AndroidEndpointPinRefresher {
    fn persist(&self, identity: &WarpIdentity) -> Result<(), TransportError> {
        let portable = identity
            .to_portable_secret_json()
            .map_err(|e| TransportError::EndpointPinRefresh(e.to_string()))?;
        let ok = self
            .protector
            .java_vm
            .attach_current_thread(|env| -> jni::errors::Result<bool> {
                let bytes = env.byte_array_from_slice(portable.as_bytes())?;
                let bytes_obj = JObject::from(bytes);
                env.call_method(
                    &self.protector.service,
                    jni_str!("onIdentityRefreshed"),
                    jni_sig!("([B)Z"),
                    &[JValue::Object(&bytes_obj)],
                )
                .and_then(|v| v.z())
            })
            .map_err(|e| TransportError::EndpointPinRefresh(e.to_string()))?;
        if ok {
            Ok(())
        } else {
            Err(TransportError::EndpointPinRefresh(
                "Android Keystore declined refreshed MASQUE identity".to_owned(),
            ))
        }
    }
}

#[async_trait]
impl EndpointPinRefresher for AndroidEndpointPinRefresher {
    async fn refresh(
        &self,
        protector: Arc<dyn SocketProtector>,
    ) -> Result<MasqueTlsIdentity, TransportError> {
        let mut guard = self.identity.lock().await;
        let refresh = refresh_endpoint_pin_over_protected_socket(&guard, None, protector).await?;
        let prev_pin = guard.endpoint_pin.clone();
        let prev_v4 = guard.assigned_ipv4;
        let prev_v6 = guard.assigned_ipv6;
        guard.endpoint_pin = refresh.endpoint_pin;
        guard.assigned_ipv4 = refresh.assigned_ipv4;
        guard.assigned_ipv6 = refresh.assigned_ipv6;
        let tls = match MasqueTlsIdentity::from_warp_identity(&guard) {
            Ok(t) => t,
            Err(err) => {
                guard.endpoint_pin = prev_pin;
                guard.assigned_ipv4 = prev_v4;
                guard.assigned_ipv6 = prev_v6;
                return Err(err);
            }
        };
        if let Err(err) = self.persist(&guard) {
            guard.endpoint_pin = prev_pin;
            guard.assigned_ipv4 = prev_v4;
            guard.assigned_ipv6 = prev_v6;
            return Err(err);
        }
        Ok(tls)
    }
}

fn block_on_oneshot<F, T>(future: F) -> Result<T, String>
where
    F: std::future::Future<Output = T>,
{
    let rt = tokio::runtime::Builder::new_current_thread()
        .enable_all()
        .build()
        .map_err(|e| format!("failed to build Tokio registration runtime: {e}"))?;
    Ok(rt.block_on(future))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeRegisterFree<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
    device_name: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let name = if device_name.is_null() {
            "Mirrly-Android".to_owned()
        } else {
            device_name.try_to_string(env)?
        };
        let result = block_on_oneshot(async move {
            let client = ConsumerRegistrationClient::new().map_err(|e| e.to_string())?;
            let opts = RegistrationOptions {
                terms_accepted: true,
                model: "Android".to_owned(),
                device_name: Some(name),
                locale: "en_US".to_owned(),
            };
            client.register(&opts).await.map_err(|e| e.to_string())
        });
        let resp = match result {
            Ok(Ok(id)) => IdentityOperationResponse::from_identity(&id, Some("free".to_owned())),
            Ok(Err(err)) | Err(err) => IdentityOperationResponse::err(err),
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeBindLicense<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
    identity_json: JString<'local>,
    license_key: JString<'local>,
    device_name: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let id_str = identity_json.try_to_string(env)?;
        let license = license_key.try_to_string(env)?;
        let name = if device_name.is_null() {
            "Mirrly-Android".to_owned()
        } else {
            device_name.try_to_string(env)?
        };
        let resp = match parse_manual_warp_secret(&id_str) {
            Err(e) => IdentityOperationResponse::err(e.to_string()),
            Ok(mut identity) => {
                let res = block_on_oneshot(async move {
                    let client = ConsumerRegistrationClient::new().map_err(|e| e.to_string())?;
                    client
                        .bind_license(&identity, license.trim())
                        .await
                        .map_err(|e| e.to_string())?;
                    let status = client.account_status(&identity).await.map_err(|e| e.to_string())?;
                    let refresh = client
                        .refresh_endpoint_pin(&identity, Some(&name))
                        .await
                        .map_err(|e| e.to_string())?;
                    identity.endpoint_pin = refresh.endpoint_pin;
                    identity.assigned_ipv4 = refresh.assigned_ipv4;
                    identity.assigned_ipv6 = refresh.assigned_ipv6;
                    identity.set_license(Some(license.trim().to_owned()));
                    identity.set_entitlement(Some(status.entitlement));
                    Ok::<_, String>((identity, status.account_type))
                });
                match res {
                    Ok(Ok((updated, account_type))) => {
                        IdentityOperationResponse::from_identity(&updated, Some(account_type))
                    }
                    Ok(Err(e)) | Err(e) => IdentityOperationResponse::err(e),
                }
            }
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeUnbindLicense<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
    identity_json: JString<'local>,
    device_name: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let id_str = identity_json.try_to_string(env)?;
        let name = if device_name.is_null() {
            "Mirrly-Android".to_owned()
        } else {
            device_name.try_to_string(env)?
        };
        let resp = match parse_manual_warp_secret(&id_str) {
            Err(e) => IdentityOperationResponse::err(e.to_string()),
            Ok(mut identity) => {
                let res = block_on_oneshot(async move {
                    let client = ConsumerRegistrationClient::new().map_err(|e| e.to_string())?;
                    client
                        .unbind_license(&identity)
                        .await
                        .map_err(|e| e.to_string())?;
                    let status = client.account_status(&identity).await.map_err(|e| e.to_string())?;
                    let refresh = client
                        .refresh_endpoint_pin(&identity, Some(&name))
                        .await
                        .map_err(|e| e.to_string())?;
                    identity.endpoint_pin = refresh.endpoint_pin;
                    identity.assigned_ipv4 = refresh.assigned_ipv4;
                    identity.assigned_ipv6 = refresh.assigned_ipv6;
                    identity.set_license(None);
                    identity.set_entitlement(Some(status.entitlement));
                    Ok::<_, String>((identity, status.account_type))
                });
                match res {
                    Ok(Ok((updated, account_type))) => {
                        IdentityOperationResponse::from_identity(&updated, Some(account_type))
                    }
                    Ok(Err(e)) | Err(e) => IdentityOperationResponse::err(e),
                }
            }
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeInspectIdentity<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
    identity_json: JString<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let id_str = identity_json.try_to_string(env)?;
        let resp = match parse_manual_warp_secret(&id_str) {
            Ok(id) => IdentityOperationResponse::from_identity(&id, None),
            Err(e) => IdentityOperationResponse::err(e.to_string()),
        };
        Ok(env.new_string(resp.to_json_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeStartSession<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
    identity_json: JString<'local>,
    config_json: JString<'local>,
    tun_fd: jint,
    service_callback: JObject<'local>,
) -> jint {
    env.with_env(|env| -> jni::errors::Result<jint> {
        let id_str = identity_json.try_to_string(env)?;
        let cfg_str = config_json.try_to_string(env)?;
        let identity = match parse_manual_warp_secret(&id_str) {
            Ok(id) => id,
            Err(_) => return Ok(android_runtime::START_INVALID_IDENTITY),
        };
        let identity_for_refresher = match identity.clone_identity() {
            Ok(id) => id,
            Err(_) => return Ok(android_runtime::START_INVALID_IDENTITY),
        };
        let payload: StartConfigPayload = if cfg_str.trim().is_empty() {
            StartConfigPayload::default()
        } else {
            match serde_json::from_str(&cfg_str) {
                Ok(p) => p,
                Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
            }
        };
        let profile = match payload.to_core_profile() {
            Ok(p) => p,
            Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
        };
        let smart_dns_cfg = match payload.to_smart_dns_config() {
            Ok(c) => c,
            Err(_) => return Ok(android_runtime::START_INVALID_CONFIG),
        };
        let vm = env.get_java_vm()?;
        let global_service = env.new_global_ref(service_callback)?;
        let initial_gen = env
            .call_method(
                &global_service,
                jni_str!("getUnderlyingNetworkGeneration"),
                jni_sig!("()J"),
                &[],
            )
            .and_then(|v| v.j())
            .unwrap_or(-1);
        let valid_initial_gen = u64::try_from(initial_gen.max(0)).unwrap_or(0);
        let protector = Arc::new(AndroidSocketProtector {
            java_vm: vm,
            service: global_service,
            generation: AtomicU64::new(valid_initial_gen),
        });
        let pin_refresher = Arc::new(AndroidEndpointPinRefresher {
            identity: tokio::sync::Mutex::new(identity_for_refresher),
            protector: Arc::clone(&protector),
        });
        Ok(android_runtime::start_session(
            identity,
            profile,
            smart_dns_cfg,
            tun_fd,
            protector,
            pin_refresher,
        ))
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeAttachTun<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JObject<'local>,
    tun_fd: jint,
) -> jint {
    android_runtime::attach_tun(tun_fd)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeStopSession<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JObject<'local>,
) {
    android_runtime::stop_session();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeNotifyNetworkChanged<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JObject<'local>,
    generation: jlong,
) {
    if let Ok(gen_u64) = u64::try_from(generation.max(0)) {
        android_runtime::notify_network_changed(gen_u64);
    }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeRequestRecovery<
    'local,
>(
    mut _env: EnvUnowned<'local>,
    _class: JObject<'local>,
) {
    android_runtime::request_recovery();
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_mirrly_tgproxy_service_masque_MasqueNativeEngine_nativeGetStatusJson<
    'local,
>(
    mut env: EnvUnowned<'local>,
    _class: JObject<'local>,
) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let json = android_runtime::current_status_json();
        Ok(env.new_string(json)?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

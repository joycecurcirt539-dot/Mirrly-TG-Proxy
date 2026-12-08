//! Smart AI-DNS & Modular Geo-Unblock subsystem for Mirrly MASQUE VPN.
//!
//! Supports Full Smart DNS mode (default) and Selective category-filtered mode
//! (AI, Games, Music, Social, Work/Dev, Cinema, Video/Streams + custom domains),
//! backed by encrypted DoH/DoT Smart DNS relays inside the MASQUE tunnel and
//! zero-overhead L3 DNS-NAT to 1.1.1.1 for unselected traffic.

pub mod catalog;
pub mod resolver;
pub mod tunnel_tcp;
pub mod wire;

use std::collections::HashSet;
use std::net::{Ipv4Addr, Ipv6Addr};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex};

use serde::{Deserialize, Serialize};

pub use catalog::{
    DnsCategory, classify_domain, default_enabled_categories, is_doh_canary_or_bootstrap,
    parse_enabled_categories,
};

/// RFC 5737 TEST-NET-1 virtual IPv4 DNS assigned to Android TUN in Smart/Custom modes
/// so Android 9-16 Opportunistic Private DNS does not upgrade 1.1.1.1 to port 853.
pub const VIRTUAL_DNS_V4: Ipv4Addr = Ipv4Addr::new(192, 0, 2, 3);
/// RFC 3849 virtual IPv6 DNS assigned to Android TUN in Smart/Custom modes
/// (not excluded by `fc00::/7` LAN bypass rules).
pub const VIRTUAL_DNS_V6: Ipv6Addr = Ipv6Addr::new(0x2001, 0x0db8, 0x1111, 0, 0, 0, 0, 3);

/// Fast-path Cloudflare DNS inside the MASQUE L3 tunnel.
pub const CF_TUNNEL_DNS_V4: Ipv4Addr = Ipv4Addr::new(1, 1, 1, 1);
pub const CF_TUNNEL_DNS_V6: Ipv6Addr = Ipv6Addr::new(0x2606, 0x4700, 0x4700, 0, 0, 0, 0, 0x1111);

pub const MAX_CUSTOM_SMART_DOMAINS: usize = 512;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum SmartDnsMode {
    Standard,
    SmartAi,
    #[default]
    FullCustom,
}

impl SmartDnsMode {
    pub fn from_wire(value: &str) -> Self {
        match value.trim().to_ascii_lowercase().as_str() {
            "standard" | "1.1.1.1" | "cloudflare" => Self::Standard,
            "smart_ai" | "smart" | "selective" | "ai" => Self::SmartAi,
            "full_custom" | "full" | "custom" | "" => Self::FullCustom,
            _ => Self::FullCustom,
        }
    }

    pub const fn uses_virtual_tun_dns(self) -> bool {
        !matches!(self, Self::Standard)
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, Default)]
#[serde(rename_all = "snake_case")]
pub enum SmartDnsPreset {
    #[default]
    Auto,
    Webshift,
    Malw,
    DnsAi,
    MagicDns,
    Custom,
}

impl SmartDnsPreset {
    pub fn from_wire(value: &str) -> Self {
        match value.trim().to_ascii_lowercase().as_str() {
            "webshift" | "d.webshiftvpn.ru" => Self::Webshift,
            "malw" | "malw.link" | "dns.malw.link" => Self::Malw,
            "dns_ai" | "dnsai" | "dns.dns-ai.ru" => Self::DnsAi,
            "magicdns" | "magic" | "magicdns.ru" => Self::MagicDns,
            "custom" => Self::Custom,
            _ => Self::Auto,
        }
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum UpstreamProtocolPreference {
    DohWithDotFallback,
    DohOnly,
    DotOnly,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SmartDnsUpstreamSpec {
    pub id: String,
    pub label: String,
    pub host: String,
    pub doh_port: u16,
    pub doh_path: String,
    pub dot_port: u16,
    pub preference: UpstreamProtocolPreference,
}

impl SmartDnsUpstreamSpec {
    fn preset(id: &str, label: &str, host: &str) -> Self {
        Self {
            id: id.to_owned(),
            label: label.to_owned(),
            host: host.to_owned(),
            doh_port: 443,
            doh_path: "/dns-query".to_owned(),
            dot_port: 853,
            preference: UpstreamProtocolPreference::DohWithDotFallback,
        }
    }
}

pub fn builtin_presets() -> Vec<SmartDnsUpstreamSpec> {
    vec![
        SmartDnsUpstreamSpec::preset("webshift", "d.webshiftvpn.ru", "d.webshiftvpn.ru"),
        SmartDnsUpstreamSpec::preset("malw", "dns.malw.link", "dns.malw.link"),
        SmartDnsUpstreamSpec::preset("dns_ai", "dns.dns-ai.ru", "dns.dns-ai.ru"),
        SmartDnsUpstreamSpec::preset("magicdns", "magicdns.ru", "magicdns.ru"),
    ]
}

/// Parses a user-supplied Smart DNS endpoint (`https://host/dns-query`,
/// `tls://host:853`, or bare `host`).
pub fn parse_custom_upstream(raw: &str) -> Result<SmartDnsUpstreamSpec, String> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err("custom DNS endpoint is empty".to_owned());
    }
    if trimmed.len() > 320 || trimmed.chars().any(|c| c.is_whitespace() || c.is_control()) {
        return Err("invalid custom DNS endpoint".to_owned());
    }

    if let Some(rest) = trimmed.strip_prefix("tls://") {
        let host_port = rest.trim_end_matches('/');
        let (host_raw, port) = split_host_port(host_port, 853)?;
        let host = normalize_upstream_host(host_raw)?;
        return Ok(SmartDnsUpstreamSpec {
            id: format!("custom:{host}"),
            label: host.clone(),
            host,
            doh_port: 443,
            doh_path: "/dns-query".to_owned(),
            dot_port: port,
            preference: UpstreamProtocolPreference::DotOnly,
        });
    }

    if trimmed.starts_with("https://") {
        let url = reqwest::Url::parse(trimmed).map_err(|_| "invalid HTTPS DoH URL".to_owned())?;
        if !url.username().is_empty() || url.password().is_some() || url.fragment().is_some() {
            return Err("DoH URL must not contain credentials or fragments".to_owned());
        }
        let host_raw = url
            .host_str()
            .ok_or_else(|| "DoH URL missing hostname".to_owned())?;
        let host = normalize_upstream_host(host_raw)?;
        let port = url.port().unwrap_or(443);
        let path = match url.path() {
            "" | "/" => "/dns-query".to_owned(),
            other => other.to_owned(),
        };
        if !path.starts_with('/') || path.len() > 256 {
            return Err("invalid DoH path".to_owned());
        }
        return Ok(SmartDnsUpstreamSpec {
            id: format!("custom:{host}"),
            label: host.clone(),
            host,
            doh_port: port,
            doh_path: path,
            dot_port: 853,
            preference: if port == 443 {
                UpstreamProtocolPreference::DohWithDotFallback
            } else {
                UpstreamProtocolPreference::DohOnly
            },
        });
    }

    if trimmed.contains("://") {
        return Err("unsupported DNS scheme; use https://, tls://, or hostname".to_owned());
    }

    let clean = trimmed.split('/').next().unwrap_or(trimmed);
    let (host_raw, explicit_port) = if clean.contains(':') {
        let (h, p) = split_host_port(clean, 853)?;
        (h, Some(p))
    } else {
        (clean, None)
    };
    let host = normalize_upstream_host(host_raw)?;
    let (doh_port, dot_port, preference) = match explicit_port {
        Some(853) => (443, 853, UpstreamProtocolPreference::DotOnly),
        Some(p) => (p, p, UpstreamProtocolPreference::DohOnly),
        None => (443, 853, UpstreamProtocolPreference::DohWithDotFallback),
    };
    Ok(SmartDnsUpstreamSpec {
        id: format!("custom:{host}"),
        label: host.clone(),
        host,
        doh_port,
        doh_path: "/dns-query".to_owned(),
        dot_port,
        preference,
    })
}

fn split_host_port(input: &str, default_port: u16) -> Result<(&str, u16), String> {
    if let Some((host, port_str)) = input.rsplit_once(':') {
        let port: u16 = port_str
            .parse()
            .map_err(|_| format!("invalid port in DNS endpoint: {port_str}"))?;
        if port == 0 {
            return Err("DNS port cannot be 0".to_owned());
        }
        Ok((host, port))
    } else {
        Ok((input, default_port))
    }
}

fn normalize_upstream_host(raw: &str) -> Result<String, String> {
    let lowered = raw.trim().trim_end_matches('.').to_ascii_lowercase();
    normalize_domain_name(&lowered).ok_or_else(|| format!("invalid DNS hostname: {raw}"))
}

pub fn normalize_domain_name(raw: &str) -> Option<String> {
    let trimmed = raw
        .trim()
        .trim_start_matches("*.")
        .trim_start_matches('.')
        .trim_end_matches('.');
    if trimmed.is_empty()
        || trimmed.len() > 253
        || trimmed.chars().any(|c| {
            c.is_whitespace() || c.is_control() || ":/\\?#@%*[]".contains(c)
        })
    {
        return None;
    }
    let url = reqwest::Url::parse(&format!("https://{trimmed}/")).ok()?;
    let host = url.host_str()?.to_ascii_lowercase();
    if host.is_empty()
        || host.parse::<std::net::IpAddr>().is_ok()
        || !host.contains('.')
        || !matches!(
            rustls::pki_types::ServerName::try_from(host.clone()),
            Ok(rustls::pki_types::ServerName::DnsName(_))
        )
    {
        return None;
    }
    Some(host)
}

#[derive(Debug, Clone)]
pub struct SmartDnsConfig {
    pub mode: SmartDnsMode,
    pub preset: SmartDnsPreset,
    pub upstreams: Vec<SmartDnsUpstreamSpec>,
    pub enabled_categories: HashSet<DnsCategory>,
    pub custom_domains: Vec<String>,
    pub applies_sni_proxy_guards_globally: bool,
}

impl Default for SmartDnsConfig {
    fn default() -> Self {
        Self {
            mode: SmartDnsMode::FullCustom,
            preset: SmartDnsPreset::Auto,
            upstreams: builtin_presets(),
            enabled_categories: default_enabled_categories(),
            custom_domains: Vec::new(),
            applies_sni_proxy_guards_globally: true,
        }
    }
}

impl SmartDnsConfig {
    pub fn build(
        mode_raw: &str,
        preset_raw: &str,
        custom_endpoint: Option<&str>,
        enabled_categories_raw: Option<&[String]>,
        raw_custom_domains: &[String],
    ) -> Result<Self, String> {
        let mode = SmartDnsMode::from_wire(mode_raw);
        let preset = SmartDnsPreset::from_wire(preset_raw);

        let enabled_categories = match enabled_categories_raw {
            Some(list) => parse_enabled_categories(list),
            None => default_enabled_categories(),
        };

        let mut seen = HashSet::new();
        let mut custom_domains = Vec::new();
        for entry in raw_custom_domains.iter().take(MAX_CUSTOM_SMART_DOMAINS) {
            if let Some(norm) = normalize_domain_name(entry)
                && seen.insert(norm.clone())
            {
                custom_domains.push(norm);
            }
        }

        if mode == SmartDnsMode::Standard {
            return Ok(Self {
                mode,
                preset,
                upstreams: Vec::new(),
                enabled_categories,
                custom_domains,
                applies_sni_proxy_guards_globally: false,
            });
        }

        let all = builtin_presets();
        let upstreams = match preset {
            SmartDnsPreset::Auto => all,
            SmartDnsPreset::Webshift => reorder_primary("webshift", all),
            SmartDnsPreset::Malw => reorder_primary("malw", all),
            SmartDnsPreset::DnsAi => reorder_primary("dns_ai", all),
            SmartDnsPreset::MagicDns => reorder_primary("magicdns", all),
            SmartDnsPreset::Custom => {
                let raw = custom_endpoint.unwrap_or("").trim();
                if raw.is_empty() {
                    all
                } else {
                    vec![parse_custom_upstream(raw)?]
                }
            }
        };

        Ok(Self {
            mode,
            preset,
            upstreams,
            enabled_categories,
            custom_domains,
            applies_sni_proxy_guards_globally: preset != SmartDnsPreset::Custom,
        })
    }

    /// Whether a DNS query for `qname` should be routed through the Smart DNS
    /// DoH/DoT pool instead of the 1.1.1.1 L3 fast-NAT path.
    pub fn routes_to_smart_dns(&self, qname: &str) -> bool {
        match self.mode {
            SmartDnsMode::Standard => false,
            SmartDnsMode::FullCustom => true,
            SmartDnsMode::SmartAi => self.matches_selected_domain(qname),
        }
    }

    /// Whether `HTTPS`/`SVCB` (`QTYPE 65/64`) and `AAAA` (`QTYPE 28`) should be
    /// suppressed (`NOERROR` empty answer) so apps use the IPv4 TCP SNI relay
    /// without ECH encryption or IPv6 WARP GeoIP leaks.
    pub fn suppresses_svcb_and_aaaa(&self, qname: &str) -> bool {
        match self.mode {
            SmartDnsMode::Standard => false,
            SmartDnsMode::SmartAi => self.matches_selected_domain(qname),
            SmartDnsMode::FullCustom => {
                self.applies_sni_proxy_guards_globally || self.matches_selected_domain(qname)
            }
        }
    }

    pub fn matches_selected_domain(&self, qname: &str) -> bool {
        let host = qname.trim_end_matches('.').to_ascii_lowercase();
        if host.is_empty() {
            return false;
        }
        // User custom domains always take priority
        if self
            .custom_domains
            .iter()
            .any(|suffix| domain_matches_suffix(&host, suffix))
        {
            return true;
        }
        // Longest-suffix category lookup (`O(labels)`)
        if let Some(cat) = classify_domain(&host) {
            return self.enabled_categories.contains(&cat);
        }
        false
    }
}

fn reorder_primary(
    primary_id: &str,
    mut all: Vec<SmartDnsUpstreamSpec>,
) -> Vec<SmartDnsUpstreamSpec> {
    if let Some(pos) = all.iter().position(|u| u.id == primary_id) {
        let chosen = all.remove(pos);
        let mut out = Vec::with_capacity(all.len() + 1);
        out.push(chosen);
        out.extend(all);
        out
    } else {
        all
    }
}

#[inline]
pub fn domain_matches_suffix(host: &str, suffix: &str) -> bool {
    host == suffix
        || host
            .strip_suffix(suffix)
            .is_some_and(|prefix| prefix.ends_with('.'))
}

#[derive(Debug, Default)]
pub struct SmartDnsTelemetry {
    active_provider: Mutex<Option<String>>,
    last_rtt_ms: AtomicU64,
    resolved_queries: AtomicU64,
    failed_queries: AtomicU64,
}

impl SmartDnsTelemetry {
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn record_success(&self, label: &str, rtt_ms: u64) {
        if let Ok(mut guard) = self.active_provider.lock() {
            *guard = Some(label.to_owned());
        }
        self.last_rtt_ms.store(rtt_ms.max(1), Ordering::Release);
        self.resolved_queries.fetch_add(1, Ordering::Relaxed);
    }

    pub fn record_failure(&self) {
        self.failed_queries.fetch_add(1, Ordering::Relaxed);
    }

    pub fn active_provider(&self) -> Option<String> {
        self.active_provider.lock().ok().and_then(|g| g.clone())
    }

    pub fn last_rtt_ms(&self) -> Option<u32> {
        let val = self.last_rtt_ms.load(Ordering::Acquire);
        if val == 0 {
            None
        } else {
            Some(u32::try_from(val).unwrap_or(u32::MAX))
        }
    }

    pub fn resolved_queries(&self) -> u64 {
        self.resolved_queries.load(Ordering::Relaxed)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn default_mode_is_full_custom_and_comss_is_absent() {
        let presets = builtin_presets();
        assert_eq!(presets.len(), 4);
        assert!(presets.iter().all(|p| !p.host.contains("comss")));

        let default_cfg = SmartDnsConfig::default();
        assert_eq!(default_cfg.mode, SmartDnsMode::FullCustom);
        assert!(catalog::total_catalog_domain_count() >= 330);
    }

    #[test]
    fn selective_mode_keeps_youtube_twitch_off_by_default_while_routing_ai_and_sdks() {
        let cfg = SmartDnsConfig::build("smart_ai", "auto", None, None, &[]).unwrap();
        // AI + hidden mobile SDK/RPC endpoints must route via Smart DNS
        assert!(cfg.routes_to_smart_dns("chatgpt.com"));
        assert!(cfg.routes_to_smart_dns("ab.featuregates.org"));
        assert!(cfg.routes_to_smart_dns("events.statsigapi.net"));
        assert!(cfg.routes_to_smart_dns("robinfrontend-pa.googleapis.com"));
        assert!(cfg.routes_to_smart_dns("gemini.google.com"));
        assert!(cfg.routes_to_smart_dns("claude.ai"));
        assert!(cfg.routes_to_smart_dns("grok.x.com"));
        // Games, Music, Social, Work/Dev enabled by default
        assert!(cfg.routes_to_smart_dns("game.brawlstarsgame.com"));
        assert!(cfg.routes_to_smart_dns("open.spotify.com"));
        assert!(cfg.routes_to_smart_dns("www.tiktok.com"));
        assert!(cfg.routes_to_smart_dns("downloadmirror.intel.com"));

        // Sora explicitly excluded
        assert!(!cfg.routes_to_smart_dns("sora.com"));

        // YouTube & Twitch OFF by default (preserves ad-free Russia stream!)
        assert!(!cfg.routes_to_smart_dns("www.youtube.com"));
        assert!(!cfg.routes_to_smart_dns("youtubei.googleapis.com"));
        assert!(!cfg.routes_to_smart_dns("rr2---sn-5hne6nsz.googlevideo.com"));
        assert!(!cfg.routes_to_smart_dns("www.twitch.tv"));

        // Cinema OFF by default
        assert!(!cfg.routes_to_smart_dns("www.netflix.com"));
    }

    #[test]
    fn enabling_video_streams_only_unlocks_youtube_and_twitch_without_ai() {
        let cats = vec!["video_streams".to_owned()];
        let cfg =
            SmartDnsConfig::build("smart_ai", "webshift", None, Some(&cats), &["custom.example".into()])
                .unwrap();
        assert_eq!(cfg.upstreams[0].host, "d.webshiftvpn.ru");
        assert!(cfg.routes_to_smart_dns("www.youtube.com"));
        assert!(cfg.routes_to_smart_dns("youtubei.googleapis.com"));
        assert!(cfg.routes_to_smart_dns("www.twitch.tv"));
        assert!(cfg.routes_to_smart_dns("api.custom.example"));
        assert!(!cfg.routes_to_smart_dns("chatgpt.com"));
        assert!(!cfg.routes_to_smart_dns("grok.x.com"));
    }
}

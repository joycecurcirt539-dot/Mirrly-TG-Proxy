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
    is_supercell_domain, parse_enabled_categories,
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
pub const MAX_DOMAIN_RULES: usize = 256;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
#[repr(usize)]
pub enum ProbeContour {
    General = 0,
    Supercell = 1,
    OtherGames = 2,
}

impl ProbeContour {
    pub const ALL: [Self; 3] = [Self::General, Self::Supercell, Self::OtherGames];

    pub const fn probe_domain(self) -> &'static str {
        match self {
            Self::General => "chatgpt.com",
            Self::Supercell => "game.brawlstarsgame.com",
            Self::OtherGames => "xboxlive.com",
        }
    }

    pub const fn is_game(self) -> bool {
        matches!(self, Self::Supercell | Self::OtherGames)
    }

    pub const fn wire_tag(self) -> &'static str {
        match self {
            Self::General => "general",
            Self::Supercell => "supercell",
            Self::OtherGames => "games",
        }
    }
}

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
    AstraCat,
    NullsProxy,
    Custom,
}

impl SmartDnsPreset {
    pub fn from_wire(value: &str) -> Self {
        match value.trim().to_ascii_lowercase().as_str() {
            "webshift" | "d.webshiftvpn.ru" => Self::Webshift,
            "malw" | "malw.link" | "dns.malw.link" => Self::Malw,
            "dns_ai" | "dnsai" | "dns.dns-ai.ru" => Self::DnsAi,
            "magicdns" | "magic" | "magicdns.ru" => Self::MagicDns,
            "astracat" | "dns.astracat.ru" => Self::AstraCat,
            "nullsproxy" | "nulls" | "dns.nullsproxy.com" => Self::NullsProxy,
            "custom" => Self::Custom,
            _ => Self::Auto,
        }
    }

    pub const fn wire_id(self) -> &'static str {
        match self {
            Self::Auto => "auto",
            Self::Webshift => "webshift",
            Self::Malw => "malw",
            Self::DnsAi => "dns_ai",
            Self::MagicDns => "magicdns",
            Self::AstraCat => "astracat",
            Self::NullsProxy => "nullsproxy",
            Self::Custom => "custom",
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
    pub supports_general_ai: bool,
    pub supports_supercell: bool,
    pub supports_other_games: bool,
}

impl SmartDnsUpstreamSpec {
    const fn with_capabilities(mut self, general_ai: bool, supercell: bool, other_games: bool) -> Self {
        self.supports_general_ai = general_ai;
        self.supports_supercell = supercell;
        self.supports_other_games = other_games;
        self
    }

    fn preset(id: &str, label: &str, host: &str) -> Self {
        Self {
            id: id.to_owned(),
            label: label.to_owned(),
            host: host.to_owned(),
            doh_port: 443,
            doh_path: "/dns-query".to_owned(),
            dot_port: 853,
            preference: UpstreamProtocolPreference::DohWithDotFallback,
            supports_general_ai: true,
            supports_supercell: true,
            supports_other_games: true,
        }
    }

    pub const fn supports_contour(&self, contour: ProbeContour) -> bool {
        match contour {
            ProbeContour::General => self.supports_general_ai,
            ProbeContour::Supercell => self.supports_supercell,
            ProbeContour::OtherGames => self.supports_other_games,
        }
    }
}

pub fn builtin_presets() -> Vec<SmartDnsUpstreamSpec> {
    vec![
        SmartDnsUpstreamSpec::preset("webshift", "d.webshiftvpn.ru", "d.webshiftvpn.ru")
            .with_capabilities(true, true, true),
        SmartDnsUpstreamSpec::preset("malw", "dns.malw.link", "dns.malw.link")
            .with_capabilities(true, false, false),
        SmartDnsUpstreamSpec::preset("dns_ai", "dns.dns-ai.ru", "dns.dns-ai.ru")
            .with_capabilities(true, false, false),
        SmartDnsUpstreamSpec::preset("magicdns", "magicdns.ru", "magicdns.ru")
            .with_capabilities(true, false, false),
        SmartDnsUpstreamSpec::preset("astracat", "dns.astracat.ru", "dns.astracat.ru")
            .with_capabilities(true, false, false),
        SmartDnsUpstreamSpec::preset("nullsproxy", "dns.nullsproxy.com", "dns.nullsproxy.com")
            .with_capabilities(false, true, false),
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
            supports_general_ai: true,
            supports_supercell: true,
            supports_other_games: true,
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
            supports_general_ai: true,
            supports_supercell: true,
            supports_other_games: true,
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
        supports_general_ai: true,
        supports_supercell: true,
        supports_other_games: true,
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

#[derive(Debug, Clone, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct DomainRuleInput {
    pub domain: String,
    pub target: String,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RuleTarget {
    Direct,
    GameAuto,
    MainAuto,
    Preset(SmartDnsPreset),
    Custom(SmartDnsUpstreamSpec),
}

impl RuleTarget {
    pub fn parse(raw: &str) -> Result<Self, String> {
        let trimmed = raw.trim();
        let lowered = trimmed.to_ascii_lowercase();
        match lowered.as_str() {
            "direct" | "standard" | "1.1.1.1" | "cloudflare" | "bypass" => Ok(Self::Direct),
            "game_auto" | "games_auto" => Ok(Self::GameAuto),
            "auto" | "main_auto" | "" => Ok(Self::MainAuto),
            "webshift" | "d.webshiftvpn.ru" => Ok(Self::Preset(SmartDnsPreset::Webshift)),
            "malw" | "malw.link" | "dns.malw.link" => Ok(Self::Preset(SmartDnsPreset::Malw)),
            "dns_ai" | "dnsai" | "dns.dns-ai.ru" => Ok(Self::Preset(SmartDnsPreset::DnsAi)),
            "magicdns" | "magic" | "magicdns.ru" => Ok(Self::Preset(SmartDnsPreset::MagicDns)),
            "astracat" | "dns.astracat.ru" => Ok(Self::Preset(SmartDnsPreset::AstraCat)),
            "nullsproxy" | "nulls" | "dns.nullsproxy.com" => {
                Ok(Self::Preset(SmartDnsPreset::NullsProxy))
            }
            "xbox_dns" | "xboxdns" | "xbox-dns.ru" => Ok(Self::Preset(SmartDnsPreset::Webshift)),
            "custom" => Err("custom DNS rule requires a concrete DoH/DoT endpoint".to_owned()),
            _ => parse_custom_upstream(trimmed).map(Self::Custom),
        }
    }

    pub fn cache_scope(&self, contour: ProbeContour) -> String {
        match self {
            Self::Direct => "direct".to_owned(),
            Self::GameAuto => format!("game_auto:{}", contour.wire_tag()),
            Self::MainAuto => format!("auto:{}", contour.wire_tag()),
            Self::Preset(p) => format!("preset:{}", p.wire_id()),
            Self::Custom(spec) => format!("custom:{}", spec.id),
        }
    }
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct DomainDnsRule {
    pub domain: String,
    pub target: RuleTarget,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum DnsRouteDecision {
    DirectFastNat,
    SmartPool {
        contour: ProbeContour,
        pinned_preset: Option<SmartDnsPreset>,
        custom_upstream: Option<SmartDnsUpstreamSpec>,
        allow_fallback_to_pool: bool,
        is_game_telemetry: bool,
        cache_scope: String,
    },
}

impl DnsRouteDecision {
    pub fn cache_scope(&self) -> &str {
        match self {
            Self::DirectFastNat => "direct",
            Self::SmartPool { cache_scope, .. } => cache_scope.as_str(),
        }
    }

    pub fn is_smart(&self) -> bool {
        matches!(self, Self::SmartPool { .. })
    }
}

#[derive(Debug, Clone)]
pub struct SmartDnsConfig {
    pub mode: SmartDnsMode,
    pub preset: SmartDnsPreset,
    pub upstreams: Vec<SmartDnsUpstreamSpec>,
    pub games_preset: SmartDnsPreset,
    pub games_direct: bool,
    pub games_custom_upstream: Option<SmartDnsUpstreamSpec>,
    pub enabled_categories: HashSet<DnsCategory>,
    pub custom_domains: Vec<String>,
    pub domain_rules: Vec<DomainDnsRule>,
    pub applies_sni_proxy_guards_globally: bool,
}

impl Default for SmartDnsConfig {
    fn default() -> Self {
        Self {
            mode: SmartDnsMode::FullCustom,
            preset: SmartDnsPreset::Auto,
            upstreams: builtin_presets(),
            games_preset: SmartDnsPreset::NullsProxy,
            games_direct: false,
            games_custom_upstream: None,
            enabled_categories: default_enabled_categories(),
            custom_domains: Vec::new(),
            domain_rules: Vec::new(),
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
        Self::build_extended(
            mode_raw,
            preset_raw,
            custom_endpoint,
            "nullsproxy",
            None,
            enabled_categories_raw,
            raw_custom_domains,
            &[],
        )
    }

    #[allow(clippy::too_many_arguments)]
    pub fn build_extended(
        mode_raw: &str,
        preset_raw: &str,
        custom_endpoint: Option<&str>,
        games_preset_raw: &str,
        games_custom_endpoint: Option<&str>,
        enabled_categories_raw: Option<&[String]>,
        raw_custom_domains: &[String],
        raw_domain_rules: &[DomainRuleInput],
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
                games_preset: SmartDnsPreset::NullsProxy,
                games_direct: true,
                games_custom_upstream: None,
                enabled_categories,
                custom_domains,
                domain_rules: Vec::new(),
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
            SmartDnsPreset::AstraCat => reorder_primary("astracat", all),
            SmartDnsPreset::NullsProxy => reorder_primary("nullsproxy", all),
            SmartDnsPreset::Custom => {
                let raw = custom_endpoint.unwrap_or("").trim();
                if raw.is_empty() {
                    all
                } else {
                    vec![parse_custom_upstream(raw)?]
                }
            }
        };

        let games_trimmed = games_preset_raw.trim().to_ascii_lowercase();
        let games_direct = false;
        let games_preset = match games_trimmed.as_str() {
            "" | "nullsproxy" | "nulls" | "dns.nullsproxy.com" => SmartDnsPreset::NullsProxy,
            "webshift" | "d.webshiftvpn.ru" => SmartDnsPreset::Webshift,
            "game_auto" | "games_auto" | "auto" => SmartDnsPreset::Auto,
            "custom" => SmartDnsPreset::Custom,
            // Removed gaming options (xbox_dns, astracat, malw, magicdns, direct) migrate to default Null's Proxy
            _ => SmartDnsPreset::NullsProxy,
        };
        let games_custom_upstream = if games_preset == SmartDnsPreset::Custom {
            let raw = games_custom_endpoint.unwrap_or("").trim();
            if raw.is_empty() {
                None
            } else {
                Some(parse_custom_upstream(raw)?)
            }
        } else {
            None
        };

        // Deduplicate normalized rules so later entries override earlier entries for the same domain.
        let mut domain_rules: Vec<DomainDnsRule> = Vec::new();
        let mut rule_indices: std::collections::HashMap<String, usize> =
            std::collections::HashMap::new();
        for entry in raw_domain_rules {
            let Some(domain) = normalize_domain_name(&entry.domain) else {
                continue;
            };
            let target = match RuleTarget::parse(&entry.target) {
                Ok(t) => t,
                Err(_) => continue,
            };
            if let Some(&idx) = rule_indices.get(&domain) {
                domain_rules[idx].target = target;
            } else if domain_rules.len() < MAX_DOMAIN_RULES {
                let idx = domain_rules.len();
                rule_indices.insert(domain.clone(), idx);
                domain_rules.push(DomainDnsRule { domain, target });
            }
        }

        Ok(Self {
            mode,
            preset,
            upstreams,
            games_preset,
            games_direct,
            games_custom_upstream,
            enabled_categories,
            custom_domains,
            domain_rules,
            applies_sni_proxy_guards_globally: preset != SmartDnsPreset::Custom,
        })
    }

    /// Returns all unique upstreams needed across main preset, game presets, and explicit rules.
    pub fn pool_upstreams(&self) -> Vec<SmartDnsUpstreamSpec> {
        let mut seen = HashSet::new();
        let mut out = Vec::new();
        let mut push_unique = |spec: SmartDnsUpstreamSpec| {
            if seen.insert(spec.id.clone()) {
                out.push(spec);
            }
        };

        for u in &self.upstreams {
            push_unique(u.clone());
        }
        for u in builtin_presets() {
            push_unique(u);
        }
        if let Some(custom) = &self.games_custom_upstream {
            push_unique(custom.clone());
        }
        for rule in &self.domain_rules {
            if let RuleTarget::Custom(spec) = &rule.target {
                push_unique(spec.clone());
            }
        }
        out
    }

    pub fn has_any_games_routing(&self) -> bool {
        if self.mode == SmartDnsMode::Standard {
            return false;
        }
        let category_or_full = match self.mode {
            SmartDnsMode::Standard => false,
            SmartDnsMode::FullCustom => !self.games_direct,
            SmartDnsMode::SmartAi => {
                !self.games_direct && self.enabled_categories.contains(&DnsCategory::Games)
            }
        };
        if category_or_full {
            return true;
        }
        self.domain_rules
            .iter()
            .any(|rule| !matches!(rule.target, RuleTarget::Direct) && game_contour_if_game(&rule.domain).is_some())
    }

    pub fn resolve_route(&self, qname: &str) -> DnsRouteDecision {
        if self.mode == SmartDnsMode::Standard {
            return DnsRouteDecision::DirectFastNat;
        }
        let host = qname.trim_end_matches('.').to_ascii_lowercase();
        if host.is_empty() {
            return DnsRouteDecision::DirectFastNat;
        }

        // 1. Explicit per-domain / app-expanded rules win using longest-suffix specificity.
        if let Some(rule) = self.longest_matching_rule(&host) {
            return self.decision_for_rule(&host, &rule.target);
        }

        // 2. Category / FullCustom routing
        let category = classify_domain(&host);
        if category == Some(DnsCategory::Games) {
            let enabled = self.mode == SmartDnsMode::FullCustom
                || self.enabled_categories.contains(&DnsCategory::Games)
                || self.matches_custom_domains(&host);
            if !enabled || self.games_direct {
                return DnsRouteDecision::DirectFastNat;
            }
            return self.decision_for_games_category(&host);
        }

        let matches_main = match self.mode {
            SmartDnsMode::Standard => false,
            SmartDnsMode::FullCustom => true,
            SmartDnsMode::SmartAi => {
                self.matches_custom_domains(&host)
                    || category.is_some_and(|c| self.enabled_categories.contains(&c))
            }
        };
        if !matches_main {
            return DnsRouteDecision::DirectFastNat;
        }

        self.decision_for_main()
    }

    fn longest_matching_rule(&self, host: &str) -> Option<&DomainDnsRule> {
        self.domain_rules
            .iter()
            .filter(|rule| domain_matches_suffix(host, &rule.domain))
            .max_by_key(|rule| rule.domain.len())
    }

    fn decision_for_rule(&self, host: &str, target: &RuleTarget) -> DnsRouteDecision {
        match target {
            RuleTarget::Direct => DnsRouteDecision::DirectFastNat,
            RuleTarget::GameAuto => {
                let contour = game_contour_if_game(host).unwrap_or(ProbeContour::OtherGames);
                DnsRouteDecision::SmartPool {
                    contour,
                    pinned_preset: None,
                    custom_upstream: None,
                    allow_fallback_to_pool: true,
                    is_game_telemetry: true,
                    cache_scope: target.cache_scope(contour),
                }
            }
            RuleTarget::MainAuto => DnsRouteDecision::SmartPool {
                contour: ProbeContour::General,
                pinned_preset: None,
                custom_upstream: None,
                allow_fallback_to_pool: true,
                is_game_telemetry: false,
                cache_scope: target.cache_scope(ProbeContour::General),
            },
            RuleTarget::Preset(preset) => {
                let contour = match preset {
                    SmartDnsPreset::NullsProxy => ProbeContour::Supercell,
                    SmartDnsPreset::DnsAi | SmartDnsPreset::Malw | SmartDnsPreset::AstraCat | SmartDnsPreset::MagicDns => ProbeContour::General,
                    _ => game_contour_if_game(host).unwrap_or(ProbeContour::General),
                };
                DnsRouteDecision::SmartPool {
                    contour,
                    pinned_preset: Some(*preset),
                    custom_upstream: None,
                    allow_fallback_to_pool: true,
                    is_game_telemetry: contour.is_game()
                        || game_contour_if_game(host).is_some(),
                    cache_scope: target.cache_scope(contour),
                }
            }
            RuleTarget::Custom(spec) => {
                let is_game = game_contour_if_game(host).is_some();
                let contour = game_contour_if_game(host).unwrap_or(ProbeContour::General);
                DnsRouteDecision::SmartPool {
                    contour,
                    pinned_preset: None,
                    custom_upstream: Some(spec.clone()),
                    allow_fallback_to_pool: false,
                    is_game_telemetry: is_game,
                    cache_scope: target.cache_scope(contour),
                }
            }
        }
    }

    fn decision_for_games_category(&self, host: &str) -> DnsRouteDecision {
        let contour = if is_supercell_domain(host) {
            ProbeContour::Supercell
        } else {
            ProbeContour::OtherGames
        };
        if let Some(custom) = &self.games_custom_upstream {
            return DnsRouteDecision::SmartPool {
                contour,
                pinned_preset: None,
                custom_upstream: Some(custom.clone()),
                allow_fallback_to_pool: false,
                is_game_telemetry: true,
                cache_scope: format!("games:custom:{}", custom.id),
            };
        }
        match self.games_preset {
            SmartDnsPreset::Auto | SmartDnsPreset::Custom => DnsRouteDecision::SmartPool {
                contour,
                pinned_preset: None,
                custom_upstream: None,
                allow_fallback_to_pool: true,
                is_game_telemetry: true,
                cache_scope: format!("games:auto:{}", contour.wire_tag()),
            },
            pinned => DnsRouteDecision::SmartPool {
                contour,
                pinned_preset: Some(pinned),
                custom_upstream: None,
                allow_fallback_to_pool: true,
                is_game_telemetry: true,
                cache_scope: format!("games:preset:{}", pinned.wire_id()),
            },
        }
    }

    fn decision_for_main(&self) -> DnsRouteDecision {
        if self.preset == SmartDnsPreset::Custom {
            let custom = self.upstreams.first().cloned();
            let cache_scope = custom
                .as_ref()
                .map(|c| format!("main:custom:{}", c.id))
                .unwrap_or_else(|| "main:auto".to_owned());
            return DnsRouteDecision::SmartPool {
                contour: ProbeContour::General,
                pinned_preset: None,
                custom_upstream: custom,
                allow_fallback_to_pool: false,
                is_game_telemetry: false,
                cache_scope,
            };
        }
        let pinned_preset = if self.preset == SmartDnsPreset::Auto {
            None
        } else {
            Some(self.preset)
        };
        let cache_scope = match pinned_preset {
            Some(p) => format!("main:preset:{}", p.wire_id()),
            None => "main:auto".to_owned(),
        };
        DnsRouteDecision::SmartPool {
            contour: ProbeContour::General,
            pinned_preset,
            custom_upstream: None,
            allow_fallback_to_pool: true,
            is_game_telemetry: false,
            cache_scope,
        }
    }

    fn matches_custom_domains(&self, host: &str) -> bool {
        self.custom_domains
            .iter()
            .any(|suffix| domain_matches_suffix(host, suffix))
    }

    /// Whether a DNS query for `qname` should be routed through the Smart DNS
    /// DoH/DoT pool instead of the 1.1.1.1 L3 fast-NAT path.
    pub fn routes_to_smart_dns(&self, qname: &str) -> bool {
        self.resolve_route(qname).is_smart()
    }

    /// Whether `HTTPS`/`SVCB` (`QTYPE 65/64`) and `AAAA` (`QTYPE 28`) should be
    /// suppressed (`NOERROR` empty answer) so apps use the IPv4 TCP SNI relay
    /// without ECH encryption or IPv6 WARP GeoIP leaks.
    pub fn suppresses_svcb_and_aaaa(&self, qname: &str) -> bool {
        match self.resolve_route(qname) {
            DnsRouteDecision::DirectFastNat => false,
            DnsRouteDecision::SmartPool { custom_upstream, .. } => {
                if custom_upstream.is_none() {
                    true
                } else {
                    let host = qname.trim_end_matches('.').to_ascii_lowercase();
                    self.applies_sni_proxy_guards_globally
                        || self.longest_matching_rule(&host).is_some()
                        || self.matches_selected_domain(&host)
                }
            }
        }
    }

    pub fn matches_selected_domain(&self, qname: &str) -> bool {
        let host = qname.trim_end_matches('.').to_ascii_lowercase();
        if host.is_empty() {
            return false;
        }
        if self.matches_custom_domains(&host) {
            return true;
        }
        if let Some(cat) = classify_domain(&host) {
            return self.enabled_categories.contains(&cat);
        }
        false
    }
}

fn game_contour_if_game(host: &str) -> Option<ProbeContour> {
    if is_supercell_domain(host) {
        return Some(ProbeContour::Supercell);
    }
    if classify_domain(host) == Some(DnsCategory::Games) {
        return Some(ProbeContour::OtherGames);
    }
    None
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
    active_game_provider: Mutex<Option<String>>,
    last_game_rtt_ms: AtomicU64,
    resolved_queries: AtomicU64,
    failed_queries: AtomicU64,
}

impl SmartDnsTelemetry {
    pub fn new() -> Arc<Self> {
        Arc::new(Self::default())
    }

    pub fn record_success(&self, label: &str, rtt_ms: u64) {
        self.record_success_for_contour(label, rtt_ms, false);
    }

    pub fn record_success_for_contour(&self, label: &str, rtt_ms: u64, is_game: bool) {
        let clamped = rtt_ms.max(1);
        if is_game {
            if let Ok(mut guard) = self.active_game_provider.lock() {
                *guard = Some(label.to_owned());
            }
            self.last_game_rtt_ms.store(clamped, Ordering::Release);
        } else {
            if let Ok(mut guard) = self.active_provider.lock() {
                *guard = Some(label.to_owned());
            }
            self.last_rtt_ms.store(clamped, Ordering::Release);
        }
        self.resolved_queries.fetch_add(1, Ordering::Relaxed);
    }

    pub fn set_warmup_winner(&self, label: &str, rtt_ms: u64, is_game: bool) {
        let clamped = rtt_ms.max(1);
        if is_game {
            if let Ok(mut guard) = self.active_game_provider.lock() {
                *guard = Some(label.to_owned());
            }
            self.last_game_rtt_ms.store(clamped, Ordering::Release);
        } else {
            if let Ok(mut guard) = self.active_provider.lock() {
                *guard = Some(label.to_owned());
            }
            self.last_rtt_ms.store(clamped, Ordering::Release);
        }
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

    pub fn active_game_provider(&self) -> Option<String> {
        self.active_game_provider
            .lock()
            .ok()
            .and_then(|g| g.clone())
    }

    pub fn last_game_rtt_ms(&self) -> Option<u32> {
        let val = self.last_game_rtt_ms.load(Ordering::Acquire);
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
        assert_eq!(presets.len(), 6);
        assert!(presets.iter().all(|p| !p.host.contains("comss")));

        let default_cfg = SmartDnsConfig::default();
        assert_eq!(default_cfg.mode, SmartDnsMode::FullCustom);
        assert_eq!(default_cfg.games_preset, SmartDnsPreset::NullsProxy);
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

    #[test]
    fn game_dns_presets_keep_only_verified_game_providers_while_preserving_general_presets() {
        let presets = builtin_presets();
        let by_id = |id: &str| presets.iter().find(|p| p.id == id).unwrap().clone();

        let nulls = by_id("nullsproxy");
        assert!(!nulls.supports_contour(ProbeContour::General));
        assert!(nulls.supports_contour(ProbeContour::Supercell));
        assert!(!nulls.supports_contour(ProbeContour::OtherGames));

        let webshift = by_id("webshift");
        assert!(webshift.supports_contour(ProbeContour::General));
        assert!(webshift.supports_contour(ProbeContour::Supercell));
        assert!(webshift.supports_contour(ProbeContour::OtherGames));

        // Main-only presets stay active for General/AI/Web but are excluded from game contours
        for main_only in ["astracat", "malw", "magicdns", "dns_ai"] {
            let p = by_id(main_only);
            assert!(p.supports_contour(ProbeContour::General), "{main_only} must support General");
            assert!(!p.supports_contour(ProbeContour::Supercell), "{main_only} must not be in Supercell");
            assert!(!p.supports_contour(ProbeContour::OtherGames), "{main_only} must not be in OtherGames");
        }
        assert!(presets.iter().all(|p| p.id != "xbox_dns"));
    }

    #[test]
    fn build_extended_defaults_games_to_nullsproxy_and_migrates_removed_game_presets() {
        let migrated = SmartDnsConfig::build_extended(
            "full_custom",
            "auto",
            None,
            "xbox_dns",
            None,
            None,
            &[],
            &[],
        )
        .unwrap();
        assert_eq!(migrated.games_preset, SmartDnsPreset::NullsProxy);
        assert!(!migrated.games_direct);

        match migrated.resolve_route("game.brawlstarsgame.com") {
            DnsRouteDecision::SmartPool {
                contour: ProbeContour::Supercell,
                pinned_preset: Some(SmartDnsPreset::NullsProxy),
                is_game_telemetry: true,
                ..
            } => {}
            other => panic!("unexpected default game route: {other:?}"),
        }

        // Legacy main-only presets inside games_preset also fall back cleanly to Null's Proxy
        for removed in ["astracat", "malw", "magicdns", "direct"] {
            let c = SmartDnsConfig::build_extended(
                "full_custom",
                "auto",
                None,
                removed,
                None,
                None,
                &[],
                &[],
            )
            .unwrap();
            assert_eq!(c.games_preset, SmartDnsPreset::NullsProxy, "failed for {removed}");
            assert!(!c.games_direct, "games_direct must stay disabled for {removed}");
        }
    }

    #[test]
    fn build_extended_routes_games_contours_and_honors_per_domain_precedence() {
        let rules = vec![
            DomainRuleInput {
                domain: "youtube.com".to_owned(),
                target: "https://dns.google/dns-query".to_owned(),
            },
            DomainRuleInput {
                domain: "music.youtube.com".to_owned(),
                target: "direct".to_owned(),
            },
            DomainRuleInput {
                domain: "brawlstarsgame.com".to_owned(),
                target: "nullsproxy".to_owned(),
            },
        ];

        let cfg = SmartDnsConfig::build_extended(
            "full_custom",
            "auto",
            None,
            "game_auto",
            None,
            None,
            &[],
            &rules,
        )
        .unwrap();

        assert!(cfg.has_any_games_routing());

        // Specific subdomain direct rule beats parent youtube.com custom rule even in FullCustom.
        assert_eq!(cfg.resolve_route("music.youtube.com"), DnsRouteDecision::DirectFastNat);
        assert!(!cfg.routes_to_smart_dns("music.youtube.com"));
        assert!(!cfg.suppresses_svcb_and_aaaa("music.youtube.com"));

        // Parent youtube.com hits custom dns.google target without fallback.
        match cfg.resolve_route("www.youtube.com") {
            DnsRouteDecision::SmartPool {
                custom_upstream: Some(spec),
                allow_fallback_to_pool: false,
                ..
            } => assert_eq!(spec.host, "dns.google"),
            other => panic!("unexpected route for www.youtube.com: {other:?}"),
        }

        // Explicit brawl stars rule pins Null's Proxy under Supercell contour.
        match cfg.resolve_route("game.brawlstarsgame.com") {
            DnsRouteDecision::SmartPool {
                contour: ProbeContour::Supercell,
                pinned_preset: Some(SmartDnsPreset::NullsProxy),
                is_game_telemetry: true,
                ..
            } => {}
            other => panic!("unexpected route for game.brawlstarsgame.com: {other:?}"),
        }

        // Non-Supercell games default to OtherGames contour via game_auto (WebShift).
        match cfg.resolve_route("licensing.xboxlive.com") {
            DnsRouteDecision::SmartPool {
                contour: ProbeContour::OtherGames,
                pinned_preset: None,
                is_game_telemetry: true,
                ..
            } => {}
            other => panic!("unexpected route for licensing.xboxlive.com: {other:?}"),
        }

        // ChatGPT stays on General contour without overwriting game telemetry.
        match cfg.resolve_route("chatgpt.com") {
            DnsRouteDecision::SmartPool {
                contour: ProbeContour::General,
                is_game_telemetry: false,
                ..
            } => {}
            other => panic!("unexpected route for chatgpt.com: {other:?}"),
        }

        // Standard mode disables everything including explicit rules and games routing.
        let std_cfg = SmartDnsConfig::build_extended(
            "standard",
            "auto",
            None,
            "nullsproxy",
            None,
            None,
            &[],
            &rules,
        )
        .unwrap();
        assert!(!std_cfg.has_any_games_routing());
        assert_eq!(std_cfg.resolve_route("game.brawlstarsgame.com"), DnsRouteDecision::DirectFastNat);
    }
}

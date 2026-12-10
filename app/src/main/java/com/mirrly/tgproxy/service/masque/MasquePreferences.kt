/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.service.masque

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

data class DomainDnsRule(
    val domain: String,
    val dnsTarget: String
)

data class AppDnsRule(
    val packageName: String,
    val appLabel: String,
    val dnsTarget: String,
    val customDomains: List<String> = emptyList()
)

/**
 * Completely isolated settings store for Cloudflare WARP MASQUE VPN.
 * Stored in its own SharedPreferences XML ("mirrly_masque_prefs") so neither
 * legacy AWG VPN settings nor MASQUE settings interfere with each other.
 */
class MasquePreferences private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _transportPolicyFlow = MutableStateFlow(getTransportPolicy())
    val transportPolicyFlow: StateFlow<String> = _transportPolicyFlow.asStateFlow()

    private val _chromeFingerprintFlow = MutableStateFlow(isChromeFingerprintEnabled())
    val chromeFingerprintFlow: StateFlow<Boolean> = _chromeFingerprintFlow.asStateFlow()

    private val _congestionControlFlow = MutableStateFlow(getCongestionControl())
    val congestionControlFlow: StateFlow<String> = _congestionControlFlow.asStateFlow()

    private val _ipPolicyFlow = MutableStateFlow(getIpPolicy())
    val ipPolicyFlow: StateFlow<String> = _ipPolicyFlow.asStateFlow()

    private val _allowLanFlow = MutableStateFlow(isAllowLanEnabled())
    val allowLanFlow: StateFlow<Boolean> = _allowLanFlow.asStateFlow()

    private val _splitTunnelEnabledFlow = MutableStateFlow(isSplitTunnelEnabled())
    val splitTunnelEnabledFlow: StateFlow<Boolean> = _splitTunnelEnabledFlow.asStateFlow()

    private val _splitTunnelAllowlistFlow = MutableStateFlow(isSplitTunnelAllowlist())
    val splitTunnelAllowlistFlow: StateFlow<Boolean> = _splitTunnelAllowlistFlow.asStateFlow()

    private val _splitTunnelPackagesFlow = MutableStateFlow(getSplitTunnelPackages())
    val splitTunnelPackagesFlow: StateFlow<Set<String>> = _splitTunnelPackagesFlow.asStateFlow()

    private val _mtuFlow = MutableStateFlow(getMtu())
    val mtuFlow: StateFlow<Int> = _mtuFlow.asStateFlow()

    private val _dnsModeFlow = MutableStateFlow(getDnsMode())
    val dnsModeFlow: StateFlow<String> = _dnsModeFlow.asStateFlow()

    private val _dnsPresetFlow = MutableStateFlow(getDnsPreset())
    val dnsPresetFlow: StateFlow<String> = _dnsPresetFlow.asStateFlow()

    private val _customDnsEndpointFlow = MutableStateFlow(getCustomDnsEndpoint())
    val customDnsEndpointFlow: StateFlow<String> = _customDnsEndpointFlow.asStateFlow()

    private val _enabledDnsCategoriesFlow = MutableStateFlow(getEnabledDnsCategories())
    val enabledDnsCategoriesFlow: StateFlow<Set<String>> = _enabledDnsCategoriesFlow.asStateFlow()

    private val _customSmartDomainsFlow = MutableStateFlow(getCustomSmartDomains())
    val customSmartDomainsFlow: StateFlow<Set<String>> = _customSmartDomainsFlow.asStateFlow()

    private val _gamesDnsPresetFlow = MutableStateFlow(getGamesDnsPreset())
    val gamesDnsPresetFlow: StateFlow<String> = _gamesDnsPresetFlow.asStateFlow()

    private val _gamesCustomDnsEndpointFlow = MutableStateFlow(getGamesCustomDnsEndpoint())
    val gamesCustomDnsEndpointFlow: StateFlow<String> = _gamesCustomDnsEndpointFlow.asStateFlow()

    private val _domainDnsRulesFlow = MutableStateFlow(getDomainDnsRules())
    val domainDnsRulesFlow: StateFlow<List<DomainDnsRule>> = _domainDnsRulesFlow.asStateFlow()

    private val _appDnsRulesFlow = MutableStateFlow(getAppDnsRules())
    val appDnsRulesFlow: StateFlow<List<AppDnsRule>> = _appDnsRulesFlow.asStateFlow()

    fun getTransportPolicy(): String =
        prefs.getString(KEY_TRANSPORT_POLICY, TRANSPORT_AUTO) ?: TRANSPORT_AUTO

    fun setTransportPolicy(policy: String) {
        val normalized = when (policy) {
            TRANSPORT_HTTP3, TRANSPORT_HTTP2 -> policy
            else -> TRANSPORT_AUTO
        }
        prefs.edit().putString(KEY_TRANSPORT_POLICY, normalized).apply()
        _transportPolicyFlow.value = normalized
    }

    fun isChromeFingerprintEnabled(): Boolean =
        prefs.getBoolean(KEY_CHROME_FINGERPRINT, true)

    fun setChromeFingerprintEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CHROME_FINGERPRINT, enabled).apply()
        _chromeFingerprintFlow.value = enabled
    }

    fun getCongestionControl(): String =
        prefs.getString(KEY_CONGESTION_CONTROL, CC_BBR3) ?: CC_BBR3

    fun setCongestionControl(algorithm: String) {
        val normalized = when (algorithm) {
            CC_CUBIC, CC_BBR, CC_BBR3, CC_RENO -> algorithm
            else -> CC_BBR3
        }
        prefs.edit().putString(KEY_CONGESTION_CONTROL, normalized).apply()
        _congestionControlFlow.value = normalized
    }

    fun getIpPolicy(): String =
        prefs.getString(KEY_IP_POLICY, IP_AUTO) ?: IP_AUTO

    fun setIpPolicy(policy: String) {
        val normalized = when (policy) {
            IP_PREFER_V4, IP_PREFER_V6, IP_V4_ONLY, IP_V6_ONLY -> policy
            else -> IP_AUTO
        }
        prefs.edit().putString(KEY_IP_POLICY, normalized).apply()
        _ipPolicyFlow.value = normalized
    }

    fun isAllowLanEnabled(): Boolean =
        prefs.getBoolean(KEY_ALLOW_LAN, true)

    fun setAllowLanEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ALLOW_LAN, enabled).apply()
        _allowLanFlow.value = enabled
    }

    fun getMtu(): Int =
        prefs.getInt(KEY_MTU, DEFAULT_MTU).coerceIn(1280, 9000)

    fun setMtu(mtu: Int) {
        val clamped = mtu.coerceIn(1280, 9000)
        prefs.edit().putInt(KEY_MTU, clamped).apply()
        _mtuFlow.value = clamped
    }

    fun isSplitTunnelEnabled(): Boolean =
        prefs.getBoolean(KEY_SPLIT_ENABLED, false)

    fun setSplitTunnelEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SPLIT_ENABLED, enabled).apply()
        _splitTunnelEnabledFlow.value = enabled
    }

    fun isSplitTunnelAllowlist(): Boolean =
        prefs.getBoolean(KEY_SPLIT_ALLOWLIST, false)

    fun setSplitTunnelAllowlist(allowlist: Boolean) {
        prefs.edit().putBoolean(KEY_SPLIT_ALLOWLIST, allowlist).apply()
        _splitTunnelAllowlistFlow.value = allowlist
    }

    fun getSplitTunnelPackages(): Set<String> =
        HashSet(prefs.getStringSet(KEY_SPLIT_PACKAGES, emptySet()) ?: emptySet())

    fun setSplitTunnelPackages(packages: Set<String>) {
        val sanitized = packages.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        prefs.edit().putStringSet(KEY_SPLIT_PACKAGES, sanitized).apply()
        _splitTunnelPackagesFlow.value = sanitized
    }

    fun getDnsMode(): String {
        val stored = prefs.getString(KEY_DNS_MODE, DNS_MODE_FULL) ?: DNS_MODE_FULL
        return when (stored) {
            DNS_MODE_STANDARD, DNS_MODE_SMART, DNS_MODE_FULL -> stored
            else -> DNS_MODE_FULL
        }
    }

    fun setDnsMode(mode: String) {
        val normalized = when (mode) {
            DNS_MODE_STANDARD, DNS_MODE_SMART, DNS_MODE_FULL -> mode
            else -> DNS_MODE_FULL
        }
        prefs.edit().putString(KEY_DNS_MODE, normalized).apply()
        _dnsModeFlow.value = normalized
    }

    fun getDnsPreset(): String =
        normalizeMainDnsPreset(prefs.getString(KEY_DNS_PRESET, DNS_PRESET_AUTO) ?: DNS_PRESET_AUTO)

    fun setDnsPreset(preset: String) {
        val normalized = normalizeMainDnsPreset(preset)
        prefs.edit().putString(KEY_DNS_PRESET, normalized).apply()
        _dnsPresetFlow.value = normalized
    }

    fun getGamesDnsPreset(): String =
        normalizeGamesDnsPreset(prefs.getString(KEY_GAMES_DNS_PRESET, DNS_PRESET_NULLSPROXY) ?: DNS_PRESET_NULLSPROXY)

    fun setGamesDnsPreset(preset: String) {
        val normalized = normalizeGamesDnsPreset(preset)
        prefs.edit().putString(KEY_GAMES_DNS_PRESET, normalized).apply()
        _gamesDnsPresetFlow.value = normalized
    }

    fun getGamesCustomDnsEndpoint(): String =
        prefs.getString(KEY_GAMES_CUSTOM_DNS_ENDPOINT, "") ?: ""

    fun setGamesCustomDnsEndpoint(endpoint: String) {
        val sanitized = endpoint.trim()
        prefs.edit().putString(KEY_GAMES_CUSTOM_DNS_ENDPOINT, sanitized).apply()
        _gamesCustomDnsEndpointFlow.value = sanitized
    }

    fun getCustomDnsEndpoint(): String =
        prefs.getString(KEY_CUSTOM_DNS_ENDPOINT, "") ?: ""

    fun setCustomDnsEndpoint(endpoint: String) {
        val sanitized = endpoint.trim()
        prefs.edit().putString(KEY_CUSTOM_DNS_ENDPOINT, sanitized).apply()
        _customDnsEndpointFlow.value = sanitized
    }

    fun getEnabledDnsCategories(): Set<String> {
        if (!prefs.contains(KEY_ENABLED_DNS_CATEGORIES)) {
            return LinkedHashSet(DEFAULT_ENABLED_CATEGORIES)
        }
        val raw = prefs.getStringSet(KEY_ENABLED_DNS_CATEGORIES, DEFAULT_ENABLED_CATEGORIES)
            ?: DEFAULT_ENABLED_CATEGORIES
        return LinkedHashSet(raw.filter { it in ALL_DNS_CATEGORIES })
    }

    fun setDnsCategoryEnabled(category: String, enabled: Boolean) {
        if (category !in ALL_DNS_CATEGORIES) return
        val updated = LinkedHashSet(getEnabledDnsCategories()).apply {
            if (enabled) add(category) else remove(category)
        }
        prefs.edit().putStringSet(KEY_ENABLED_DNS_CATEGORIES, updated).apply()
        _enabledDnsCategoriesFlow.value = updated
    }

    fun getCustomSmartDomains(): Set<String> =
        LinkedHashSet(prefs.getStringSet(KEY_CUSTOM_SMART_DOMAINS, emptySet()) ?: emptySet())

    fun addCustomSmartDomain(rawDomain: String): Boolean {
        val clean = rawDomain
            .trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore(':')
            .removePrefix("*.")
            .trim('.')
            .lowercase()
        if (clean.isEmpty() || !clean.contains('.') || clean.any { it.isWhitespace() }) {
            return false
        }
        val updated = LinkedHashSet(getCustomSmartDomains()).apply { add(clean) }
        prefs.edit().putStringSet(KEY_CUSTOM_SMART_DOMAINS, updated).apply()
        _customSmartDomainsFlow.value = updated
        return true
    }

    fun removeCustomSmartDomain(domain: String) {
        val updated = LinkedHashSet(getCustomSmartDomains()).apply { remove(domain) }
        prefs.edit().putStringSet(KEY_CUSTOM_SMART_DOMAINS, updated).apply()
        _customSmartDomainsFlow.value = updated
    }

    fun getDomainDnsRules(): List<DomainDnsRule> =
        decodeDomainDnsRulesJson(prefs.getString(KEY_DOMAIN_DNS_RULES, "").orEmpty())

    fun setDomainDnsRules(rules: List<DomainDnsRule>) {
        val sanitized = sanitizeDomainDnsRules(rules)
        prefs.edit().putString(KEY_DOMAIN_DNS_RULES, encodeDomainDnsRulesJson(sanitized)).apply()
        _domainDnsRulesFlow.value = sanitized
    }

    fun upsertDomainDnsRule(rawDomain: String, dnsTarget: String): Boolean {
        val normDomain = GameAppDnsCatalog.normalizeDomainHost(rawDomain) ?: return false
        if (!GameAppDnsCatalog.isValidRuleTarget(dnsTarget)) return false
        val updated = getDomainDnsRules()
            .filterNot { it.domain == normDomain }
            .toMutableList()
        updated.add(0, DomainDnsRule(domain = normDomain, dnsTarget = dnsTarget.trim()))
        setDomainDnsRules(updated)
        return true
    }

    fun removeDomainDnsRule(domain: String) {
        val norm = GameAppDnsCatalog.normalizeDomainHost(domain) ?: domain.trim().lowercase()
        setDomainDnsRules(getDomainDnsRules().filterNot { it.domain == norm })
    }

    fun getAppDnsRules(): List<AppDnsRule> =
        decodeAppDnsRulesJson(prefs.getString(KEY_APP_DNS_RULES, "").orEmpty())

    fun setAppDnsRules(rules: List<AppDnsRule>) {
        val sanitized = sanitizeAppDnsRules(rules)
        prefs.edit().putString(KEY_APP_DNS_RULES, encodeAppDnsRulesJson(sanitized)).apply()
        _appDnsRulesFlow.value = sanitized
    }

    fun buildEngineConfigJson(): String {
        val categoriesArray = JSONArray().apply {
            getEnabledDnsCategories().forEach { put(it) }
        }
        val customDomainsArray = JSONArray().apply {
            getCustomSmartDomains().forEach { put(it) }
        }
        val effectiveDomainRules = buildEffectiveDomainRules(
            appRules = getAppDnsRules(),
            domainRules = getDomainDnsRules()
        )
        val domainRulesArray = JSONArray().apply {
            effectiveDomainRules.forEach { rule ->
                put(
                    JSONObject().apply {
                        put("domain", rule.domain)
                        put("target", rule.dnsTarget)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("transport", getTransportPolicy())
            put("tlsFingerprint", if (isChromeFingerprintEnabled()) "chrome155" else "native")
            put("congestionControl", getCongestionControl())
            put("ipPolicy", getIpPolicy())
            put("mtu", getMtu())
            put("allowLan", isAllowLanEnabled())
            put("dnsMode", getDnsMode())
            put("dnsPreset", getDnsPreset())
            put("customDnsEndpoint", getCustomDnsEndpoint())
            put("gamesDnsPreset", getGamesDnsPreset())
            put("gamesCustomDnsEndpoint", getGamesCustomDnsEndpoint())
            put("enabledDnsCategories", categoriesArray)
            put("customSmartDomains", customDomainsArray)
            put("domainRules", domainRulesArray)
        }.toString()
    }

    companion object {
        private const val PREFS_NAME = "mirrly_masque_prefs"

        private const val KEY_TRANSPORT_POLICY = "masque_transport_policy"
        private const val KEY_CHROME_FINGERPRINT = "masque_chrome_fingerprint"
        private const val KEY_CONGESTION_CONTROL = "masque_congestion_control"
        private const val KEY_IP_POLICY = "masque_ip_policy"
        private const val KEY_ALLOW_LAN = "masque_allow_lan"
        private const val KEY_MTU = "masque_mtu"
        private const val KEY_SPLIT_ENABLED = "masque_split_tunnel_enabled"
        private const val KEY_SPLIT_ALLOWLIST = "masque_split_tunnel_allowlist"
        private const val KEY_SPLIT_PACKAGES = "masque_split_tunnel_packages"
        private const val KEY_DNS_MODE = "masque_dns_mode_v2"
        private const val KEY_DNS_PRESET = "masque_dns_preset"
        private const val KEY_CUSTOM_DNS_ENDPOINT = "masque_custom_dns_endpoint"
        private const val KEY_ENABLED_DNS_CATEGORIES = "masque_enabled_dns_categories"
        private const val KEY_CUSTOM_SMART_DOMAINS = "masque_custom_smart_domains"
        private const val KEY_GAMES_DNS_PRESET = "masque_games_dns_preset"
        private const val KEY_GAMES_CUSTOM_DNS_ENDPOINT = "masque_games_custom_dns_endpoint"
        private const val KEY_DOMAIN_DNS_RULES = "masque_domain_dns_rules"
        private const val KEY_APP_DNS_RULES = "masque_app_dns_rules"

        const val TRANSPORT_AUTO = "auto"
        const val TRANSPORT_HTTP3 = "http3"
        const val TRANSPORT_HTTP2 = "http2"

        const val CC_CUBIC = "cubic"
        const val CC_BBR = "bbr"
        const val CC_BBR3 = "bbr3"
        const val CC_RENO = "reno"

        const val IP_AUTO = "auto"
        const val IP_PREFER_V4 = "prefer_ipv4"
        const val IP_PREFER_V6 = "prefer_ipv6"
        const val IP_V4_ONLY = "ipv4_only"
        const val IP_V6_ONLY = "ipv6_only"

        const val DNS_MODE_STANDARD = "standard"
        const val DNS_MODE_SMART = "smart_ai"
        const val DNS_MODE_FULL = "full_custom"

        const val DNS_PRESET_AUTO = "auto"
        const val DNS_PRESET_WEBSHIFT = "webshift"
        const val DNS_PRESET_MALW = "malw"
        const val DNS_PRESET_DNS_AI = "dns_ai"
        const val DNS_PRESET_MAGICDNS = "magicdns"
        const val DNS_PRESET_ASTRACAT = "astracat"
        const val DNS_PRESET_NULLSPROXY = "nullsproxy"
        const val DNS_PRESET_GAME_AUTO = "game_auto"
        const val DNS_PRESET_CUSTOM = "custom"
        const val DNS_TARGET_DIRECT = "direct"

        const val MAX_DOMAIN_RULES = 256

        fun normalizeMainDnsPreset(raw: String): String = when (raw.trim().lowercase()) {
            DNS_PRESET_AUTO,
            DNS_PRESET_WEBSHIFT,
            DNS_PRESET_MALW,
            DNS_PRESET_DNS_AI,
            DNS_PRESET_MAGICDNS,
            DNS_PRESET_ASTRACAT,
            DNS_PRESET_CUSTOM -> raw.trim().lowercase()
            else -> DNS_PRESET_AUTO
        }

        fun normalizeGamesDnsPreset(raw: String): String = when (raw.trim().lowercase()) {
            DNS_PRESET_NULLSPROXY -> DNS_PRESET_NULLSPROXY
            DNS_PRESET_WEBSHIFT -> DNS_PRESET_WEBSHIFT
            DNS_PRESET_GAME_AUTO,
            DNS_PRESET_AUTO -> DNS_PRESET_GAME_AUTO
            DNS_PRESET_CUSTOM -> DNS_PRESET_CUSTOM
            else -> DNS_PRESET_NULLSPROXY
        }

        fun sanitizeDomainDnsRules(rules: List<DomainDnsRule>): List<DomainDnsRule> {
            val map = LinkedHashMap<String, DomainDnsRule>()
            for (rule in rules) {
                val normDomain = GameAppDnsCatalog.normalizeDomainHost(rule.domain) ?: continue
                val target = rule.dnsTarget.trim()
                if (!GameAppDnsCatalog.isValidRuleTarget(target)) continue
                val normalizedTarget = if (GameAppDnsCatalog.isBuiltInTargetId(target)) {
                    target.lowercase()
                } else {
                    target
                }
                if (!map.containsKey(normDomain)) {
                    map[normDomain] = DomainDnsRule(normDomain, normalizedTarget)
                }
                if (map.size >= MAX_DOMAIN_RULES) break
            }
            return map.values.toList()
        }

        fun sanitizeAppDnsRules(rules: List<AppDnsRule>): List<AppDnsRule> {
            val map = LinkedHashMap<String, AppDnsRule>()
            for (rule in rules) {
                val pkg = rule.packageName.trim()
                if (pkg.isEmpty()) continue
                val target = rule.dnsTarget.trim()
                if (!GameAppDnsCatalog.isValidRuleTarget(target)) continue
                val normalizedTarget = if (GameAppDnsCatalog.isBuiltInTargetId(target)) {
                    target.lowercase()
                } else {
                    target
                }
                val cleanCustomDomains = rule.customDomains
                    .mapNotNull { GameAppDnsCatalog.normalizeDomainHost(it) }
                    .distinct()
                val label = rule.appLabel.trim().ifEmpty {
                    GameAppDnsCatalog.findProfile(pkg)?.defaultLabel ?: pkg
                }
                if (!map.containsKey(pkg.lowercase())) {
                    map[pkg.lowercase()] = AppDnsRule(
                        packageName = pkg,
                        appLabel = label,
                        dnsTarget = normalizedTarget,
                        customDomains = cleanCustomDomains
                    )
                }
            }
            return map.values.toList()
        }

        fun buildEffectiveDomainRules(
            appRules: List<AppDnsRule>,
            domainRules: List<DomainDnsRule>
        ): List<DomainDnsRule> {
            val explicit = sanitizeDomainDnsRules(domainRules)
            val explicitByDomain = LinkedHashMap<String, DomainDnsRule>(explicit.size)
            for (rule in explicit) {
                explicitByDomain[rule.domain] = rule
            }

            val derivedByDomain = LinkedHashMap<String, DomainDnsRule>()
            for (appRule in sanitizeAppDnsRules(appRules)) {
                val domains = (GameAppDnsCatalog.domainsForPackage(appRule.packageName) + appRule.customDomains)
                    .mapNotNull { GameAppDnsCatalog.normalizeDomainHost(it) }
                    .distinct()
                for (domain in domains) {
                    if (!explicitByDomain.containsKey(domain)) {
                        derivedByDomain[domain] = DomainDnsRule(domain, appRule.dnsTarget)
                    }
                }
            }

            val out = ArrayList<DomainDnsRule>(MAX_DOMAIN_RULES)
            for (rule in explicitByDomain.values) {
                if (out.size >= MAX_DOMAIN_RULES) break
                out.add(rule)
            }
            for (rule in derivedByDomain.values) {
                if (out.size >= MAX_DOMAIN_RULES) break
                out.add(rule)
            }
            return out
        }

        fun encodeDomainDnsRulesJson(rules: List<DomainDnsRule>): String {
            val arr = JSONArray()
            for (r in rules) {
                arr.put(
                    JSONObject().apply {
                        put("domain", r.domain)
                        put("target", r.dnsTarget)
                    }
                )
            }
            return arr.toString()
        }

        fun decodeDomainDnsRulesJson(raw: String): List<DomainDnsRule> {
            if (raw.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<DomainDnsRule>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val domain = obj.optString("domain", "")
                    val target = obj.optString("target", "")
                    out.add(DomainDnsRule(domain, target))
                }
                sanitizeDomainDnsRules(out)
            } catch (_: Throwable) {
                emptyList()
            }
        }

        fun encodeAppDnsRulesJson(rules: List<AppDnsRule>): String {
            val arr = JSONArray()
            for (r in rules) {
                arr.put(
                    JSONObject().apply {
                        put("packageName", r.packageName)
                        put("appLabel", r.appLabel)
                        put("target", r.dnsTarget)
                        put("customDomains", JSONArray(r.customDomains))
                    }
                )
            }
            return arr.toString()
        }

        fun decodeAppDnsRulesJson(raw: String): List<AppDnsRule> {
            if (raw.isBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                val out = ArrayList<AppDnsRule>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pkg = obj.optString("packageName", "")
                    val label = obj.optString("appLabel", "")
                    val target = obj.optString("target", "")
                    val domainsJson = obj.optJSONArray("customDomains")
                    val customDomains = if (domainsJson != null) {
                        List(domainsJson.length()) { idx -> domainsJson.optString(idx, "") }
                    } else {
                        emptyList()
                    }
                    out.add(AppDnsRule(pkg, label, target, customDomains))
                }
                sanitizeAppDnsRules(out)
            } catch (_: Throwable) {
                emptyList()
            }
        }

        const val CAT_AI = "ai"
        const val CAT_GAMES = "games"
        const val CAT_MUSIC = "music"
        const val CAT_SOCIAL = "social"
        const val CAT_WORK_DEV = "work_dev"
        const val CAT_CINEMA = "cinema"
        const val CAT_VIDEO_STREAMS = "video_streams"

        val ALL_DNS_CATEGORIES = listOf(
            CAT_AI,
            CAT_GAMES,
            CAT_MUSIC,
            CAT_SOCIAL,
            CAT_WORK_DEV,
            CAT_CINEMA,
            CAT_VIDEO_STREAMS
        )

        val DEFAULT_ENABLED_CATEGORIES = setOf(
            CAT_AI,
            CAT_GAMES,
            CAT_MUSIC,
            CAT_SOCIAL,
            CAT_WORK_DEV
        )

        const val DEFAULT_MTU = 1280

        @Volatile
        private var instance: MasquePreferences? = null

        fun getInstance(context: Context): MasquePreferences =
            instance ?: synchronized(this) {
                instance ?: MasquePreferences(context).also { instance = it }
            }
    }
}

package com.mirrly.tgproxy.service.masque

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class GameAppDnsCatalogAndRulesTest {

    @Test
    fun knownGamesAndServicesHaveCuratedDomains() {
        val brawl = GameAppDnsCatalog.findProfile("COM.SUPERCELL.BRAWLSTARS")
        assertNotNull(brawl)
        assertTrue(brawl!!.isGame)
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, brawl.recommendedDnsTarget)
        assertTrue(brawl.domains.contains("brawlstars.com"))
        assertTrue(brawl.domains.contains("supercell.com"))

        val xbox = GameAppDnsCatalog.findProfile("com.microsoft.xboxone.smartglass")
        assertNotNull(xbox)
        assertEquals(MasquePreferences.DNS_PRESET_WEBSHIFT, xbox!!.recommendedDnsTarget)

        assertTrue(GameAppDnsCatalog.KNOWN_PACKAGES.size >= 25)
        for (profile in GameAppDnsCatalog.PROFILES) {
            assertTrue(
                "Invalid target ${profile.recommendedDnsTarget} on ${profile.packageName}",
                GameAppDnsCatalog.isValidRuleTarget(profile.recommendedDnsTarget)
            )
        }
    }

    @Test
    fun normalizeDomainHostSanitizesAndRejectsUnsafeInputs() {
        assertEquals("brawlstars.com", GameAppDnsCatalog.normalizeDomainHost(" https://*.Brawlstars.COM./login "))
        assertEquals("xboxlive.com", GameAppDnsCatalog.normalizeDomainHost("xboxlive.com:443"))

        assertNull(GameAppDnsCatalog.normalizeDomainHost("1.1.1.1"))
        assertNull(GameAppDnsCatalog.normalizeDomainHost("localhost"))
        assertNull(GameAppDnsCatalog.normalizeDomainHost("bad domain.com"))
        assertNull(GameAppDnsCatalog.normalizeDomainHost("user@host.com"))
        assertNull(GameAppDnsCatalog.normalizeDomainHost("-bad.com"))
    }

    @Test
    fun customEndpointAndRuleTargetValidationRejectsUnsafeValues() {
        assertTrue(GameAppDnsCatalog.isValidCustomEndpoint("https://dns.nullsproxy.com/dns-query"))
        assertTrue(GameAppDnsCatalog.isValidCustomEndpoint("tls://dns.astracat.ru:853"))
        assertTrue(GameAppDnsCatalog.isValidCustomEndpoint("xbox-dns.ru"))

        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint(""))
        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint("http://dns.google/dns-query"))
        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint("https://user:pass@dns.google/dns-query"))
        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint("https://dns.google/dns-query#frag"))
        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint("tls://dns.google:0"))
        assertFalse(GameAppDnsCatalog.isValidCustomEndpoint("tls://1.1.1.1:853"))

        assertTrue(GameAppDnsCatalog.isValidRuleTarget(MasquePreferences.DNS_TARGET_DIRECT))
        assertTrue(GameAppDnsCatalog.isValidRuleTarget(MasquePreferences.DNS_PRESET_GAME_AUTO))
        assertTrue(GameAppDnsCatalog.isValidRuleTarget(MasquePreferences.DNS_PRESET_NULLSPROXY))
        assertFalse(GameAppDnsCatalog.isValidRuleTarget("ftp://example.com"))
    }

    @Test
    fun presetNormalizationHandlesNewMainAndGamesPresets() {
        // Main DNS preserves all general presets including AstraCat and Malw.link
        assertEquals(MasquePreferences.DNS_PRESET_ASTRACAT, MasquePreferences.normalizeMainDnsPreset("AstraCat"))
        assertEquals(MasquePreferences.DNS_PRESET_MALW, MasquePreferences.normalizeMainDnsPreset("malw"))
        assertEquals(MasquePreferences.DNS_PRESET_AUTO, MasquePreferences.normalizeMainDnsPreset("unknown"))

        // Games DNS defaults to Null's Proxy and keeps only Null's Proxy, WebShift, Game Auto, Custom
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset(""))
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("nullsproxy"))
        assertEquals(MasquePreferences.DNS_PRESET_WEBSHIFT, MasquePreferences.normalizeGamesDnsPreset("webshift"))
        assertEquals(MasquePreferences.DNS_PRESET_GAME_AUTO, MasquePreferences.normalizeGamesDnsPreset("game_auto"))
        assertEquals(MasquePreferences.DNS_PRESET_CUSTOM, MasquePreferences.normalizeGamesDnsPreset("custom"))

        // Removed game presets migrate back to Null's Proxy default
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("xbox_dns"))
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("astracat"))
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("malw"))
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("direct"))
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, MasquePreferences.normalizeGamesDnsPreset("bogus"))
    }

    @Test
    fun effectiveDomainRulesExpandAppsAndLetExplicitDomainsOverride() {
        val appRules = MasquePreferences.sanitizeAppDnsRules(
            listOf(
                AppDnsRule(
                    packageName = "com.supercell.brawlstars",
                    appLabel = "Brawl Stars",
                    dnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY,
                    customDomains = listOf("custom-bs.example.com")
                )
            )
        )
        assertEquals(1, appRules.size)

        val explicitRules = MasquePreferences.sanitizeDomainDnsRules(
            listOf(
                DomainDnsRule("https://brawlstars.com/", MasquePreferences.DNS_TARGET_DIRECT),
                DomainDnsRule("youtube.com", "https://dns.google/dns-query")
            )
        )
        assertEquals(2, explicitRules.size)

        val effective = MasquePreferences.buildEffectiveDomainRules(appRules, explicitRules)
        val byDomain = effective.associateBy { it.domain }

        // App-expanded domains get Null's Proxy
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, byDomain["brawlstarsgame.com"]?.dnsTarget)
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, byDomain["supercell.com"]?.dnsTarget)
        assertEquals(MasquePreferences.DNS_PRESET_NULLSPROXY, byDomain["custom-bs.example.com"]?.dnsTarget)

        // Explicit domain rule overrides the overlapping app-expanded domain
        assertEquals(MasquePreferences.DNS_TARGET_DIRECT, byDomain["brawlstars.com"]?.dnsTarget)
        assertEquals("https://dns.google/dns-query", byDomain["youtube.com"]?.dnsTarget)
    }

    @Test
    fun newDnsStringsHaveZeroParenthesesAcrossAllLocales() {
        val resRoot = findResDir()
        val locales = listOf("values", "values-ru", "values-en", "values-fa")
        val targetPrefixes = listOf(
            "masque_dns_games_",
            "masque_dns_rules_",
            "masque_dns_preset_astracat"
        )

        val maps = locales.associateWith { loadStringsXml(File(resRoot, "$it/strings.xml")) }
        val baseKeys = maps.getValue("values").keys.filter { key ->
            targetPrefixes.any { prefix -> key.startsWith(prefix) }
        }
        assertTrue("Expected new masque_dns keys to exist", baseKeys.size >= 15)

        for (locale in locales) {
            val map = maps.getValue(locale)
            for (key in baseKeys) {
                val value = map[key]
                assertNotNull("Missing key $key in $locale", value)
                assertFalse(
                    "Parentheses are forbidden in MirrlyUI string $key ($locale): $value",
                    value!!.contains('(') || value.contains(')')
                )
            }
        }
    }

    private fun findResDir(): File {
        val candidates = listOf(
            File("src/main/res"),
            File("app/src/main/res"),
            File("C:/projects/Mirrly dev/Mirrly TG Proxy/app/src/main/res")
        )
        return candidates.first { it.isDirectory }
    }

    private fun loadStringsXml(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val out = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as? Element ?: continue
            val name = el.getAttribute("name")
            if (name.isNotEmpty()) {
                out[name] = el.textContent ?: ""
            }
        }
        return out
    }
}

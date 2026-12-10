/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.mirrly.tgproxy.service.masque

/**
 * Curated mapping of popular games and services to their domain suffixes for
 * per-app Smart DNS routing on Android without root.
 *
 * Android `netd` anonymizes UIDs on most system DNS queries entering the TUN,
 * so per-app DNS selection translates selected apps into explicit domain rules.
 */
object GameAppDnsCatalog {

    data class AppDnsProfile(
        val packageName: String,
        val defaultLabel: String,
        val domains: List<String>,
        val recommendedDnsTarget: String,
        val isGame: Boolean = true
    )

    val SUPERCELL_DOMAINS = listOf(
        "supercell.com",
        "supercell.net",
        "supercellid.com",
        "supercellstore.com"
    )

    val PROFILES: List<AppDnsProfile> = listOf(
        AppDnsProfile(
            packageName = "com.supercell.brawlstars",
            defaultLabel = "Brawl Stars",
            domains = listOf("brawlstars.com", "brawlstarsgame.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.supercell.clashroyale",
            defaultLabel = "Clash Royale",
            domains = listOf("clashroyale.com", "clashroyaleapp.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.supercell.clashofclans",
            defaultLabel = "Clash of Clans",
            domains = listOf("clashofclans.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.supercell.squad",
            defaultLabel = "Squad Busters",
            domains = listOf("squadbustersgame.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.supercell.hayday",
            defaultLabel = "Hay Day",
            domains = listOf("haydaygame.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.supercell.boombeach",
            defaultLabel = "Boom Beach",
            domains = listOf("boombeach.com") + SUPERCELL_DOMAINS,
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_NULLSPROXY
        ),
        AppDnsProfile(
            packageName = "com.roblox.client",
            defaultLabel = "Roblox",
            domains = listOf("roblox.com", "rbxcdn.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.mojang.minecraftpe",
            defaultLabel = "Minecraft",
            domains = listOf("minecraft.net", "mojang.com", "minecraftservices.com", "xboxlive.com", "xbox.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.axlebolt.standoff2",
            defaultLabel = "Standoff 2",
            domains = listOf("standoff2.com", "axlebolt.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.tencent.ig",
            defaultLabel = "PUBG Mobile",
            domains = listOf("pubgmobile.com", "krafton.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.pubg.imobile",
            defaultLabel = "PUBG Mobile",
            domains = listOf("pubgmobile.com", "krafton.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.pubg.krmobile",
            defaultLabel = "PUBG Mobile KR",
            domains = listOf("pubgmobile.com", "krafton.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.miHoYo.GenshinImpact",
            defaultLabel = "Genshin Impact",
            domains = listOf("hoyoverse.com", "hoyolab.com", "mihoyo.com", "yuanshen.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.HoYoverse.hkrpgoversea",
            defaultLabel = "Honkai: Star Rail",
            domains = listOf("hoyoverse.com", "hoyolab.com", "starrails.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.HoYoverse.Nap",
            defaultLabel = "Zenless Zone Zero",
            domains = listOf("hoyoverse.com", "hoyolab.com", "zenlesszonezero.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.riotgames.league.wildrift",
            defaultLabel = "Wild Rift",
            domains = listOf("riotgames.com", "riotcdn.net", "pvp.net", "rgpub.io", "leagueoflegends.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.riotgames.league.teamfighttactics",
            defaultLabel = "TFT",
            domains = listOf("riotgames.com", "riotcdn.net", "pvp.net", "rgpub.io"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.epicgames.fortnite",
            defaultLabel = "Fortnite",
            domains = listOf("epicgames.com", "epicgames.dev", "fortnite.com", "easyanticheat.net"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.epicgames.portal",
            defaultLabel = "Epic Games",
            domains = listOf("epicgames.com", "epicgames.dev", "fortnite.com", "easyanticheat.net"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_GAME_AUTO
        ),
        AppDnsProfile(
            packageName = "com.ea.gp.fifamobile",
            defaultLabel = "EA Sports FC",
            domains = listOf("ea.com", "tnt-ea.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.activision.callofduty.shooter",
            defaultLabel = "Call of Duty Mobile",
            domains = listOf("activision.com", "callofduty.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.valvesoftware.android.steam.community",
            defaultLabel = "Steam",
            domains = listOf("steampowered.com", "steamcommunity.com", "steamstatic.com", "steamserver.net"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.microsoft.xboxone.smartglass",
            defaultLabel = "Xbox",
            domains = listOf("xbox.com", "xboxlive.com", "xboxservices.com", "gamepass.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.microsoft.xcloud",
            defaultLabel = "Xbox Cloud",
            domains = listOf("xbox.com", "xboxlive.com", "xboxservices.com", "gamepass.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.scee.psxandroid",
            defaultLabel = "PlayStation App",
            domains = listOf("playstation.com", "playstation.net", "sonyentertainmentnetwork.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_WEBSHIFT
        ),
        AppDnsProfile(
            packageName = "com.discord",
            defaultLabel = "Discord",
            domains = listOf(
                "discord.com",
                "discordapp.com",
                "discordapp.net",
                "discord.gg",
                "discord.media",
                "discordcdn.com",
                "dis.gd"
            ),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.spotify.music",
            defaultLabel = "Spotify",
            domains = listOf("spotify.com", "scdn.co", "spotifycdn.com", "pscdn.co", "spoti.fi"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.openai.chatgpt",
            defaultLabel = "ChatGPT",
            domains = listOf(
                "chatgpt.com",
                "openai.com",
                "oaistatic.com",
                "oaiusercontent.com",
                "featuregates.org",
                "statsigapi.net",
                "livekit.cloud"
            ),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.google.android.apps.bard",
            defaultLabel = "Gemini",
            domains = listOf(
                "gemini.google.com",
                "generativelanguage.googleapis.com",
                "robinfrontend-pa.googleapis.com",
                "robin-pa.googleapis.com",
                "proactivebackend-pa.googleapis.com",
                "aisandbox-pa.googleapis.com"
            ),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.anthropic.claude",
            defaultLabel = "Claude",
            domains = listOf("claude.ai", "claude.com", "anthropic.com", "claudeusercontent.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.zhiliaoapp.musically",
            defaultLabel = "TikTok",
            domains = listOf("tiktok.com", "tiktokv.com", "tiktokcdn.com", "byteoversea.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.ss.android.ugc.trill",
            defaultLabel = "TikTok",
            domains = listOf("tiktok.com", "tiktokv.com", "tiktokcdn.com", "byteoversea.com"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        ),
        AppDnsProfile(
            packageName = "com.instagram.android",
            defaultLabel = "Instagram",
            domains = listOf("instagram.com", "cdninstagram.com", "ig.me"),
            recommendedDnsTarget = MasquePreferences.DNS_PRESET_AUTO,
            isGame = false
        )
    )

    private val profileByPackage: Map<String, AppDnsProfile> =
        PROFILES.associateBy { it.packageName.lowercase() }

    val KNOWN_PACKAGES: Set<String> = PROFILES.mapTo(LinkedHashSet()) { it.packageName }

    fun findProfile(packageName: String): AppDnsProfile? =
        profileByPackage[packageName.trim().lowercase()]

    fun domainsForPackage(packageName: String): List<String> =
        findProfile(packageName)?.domains.orEmpty()

    fun normalizeDomainHost(raw: String): String? {
        val clean = raw
            .trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringBefore(':')
            .removePrefix("*.")
            .trim('.')
            .lowercase()
        if (clean.isEmpty() || clean.length > 253 || !clean.contains('.')) {
            return null
        }
        if (clean.any { it.isWhitespace() || it.isISOControl() || it in ":/\\?#@%*[]" }) {
            return null
        }
        val labels = clean.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || it.startsWith('-') || it.endsWith('-') }) {
            return null
        }
        if (labels.last().all { it.isDigit() }) {
            return null
        }
        return clean
    }

    fun isValidCustomEndpoint(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 320) return false
        if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return false
        return when {
            trimmed.startsWith("https://") -> {
                val after = trimmed.removePrefix("https://")
                if (after.contains('@') || after.contains('#')) return false
                val authority = after.substringBefore('/')
                val hostPart = authority.substringBefore(':')
                val portPart = authority.substringAfter(':', "")
                val portOk = portPart.isEmpty() || portPart.toIntOrNull()?.let { it in 1..65535 } == true
                portOk && normalizeDomainHost(hostPart) != null
            }
            trimmed.startsWith("tls://") -> {
                val after = trimmed.removePrefix("tls://").trimEnd('/')
                val hostPart = after.substringBefore(':')
                val portPart = after.substringAfter(':', "")
                val portOk = portPart.isEmpty() || portPart.toIntOrNull()?.let { it in 1..65535 } == true
                portOk && normalizeDomainHost(hostPart) != null
            }
            trimmed.contains("://") -> false
            else -> {
                val clean = trimmed.substringBefore('/')
                val hostPart = clean.substringBefore(':')
                val portPart = clean.substringAfter(':', "")
                val portOk = portPart.isEmpty() || portPart.toIntOrNull()?.let { it in 1..65535 } == true
                portOk && normalizeDomainHost(hostPart) != null
            }
        }
    }

    val ALL_ROUTING_PRESET_TARGETS = listOf(
        MasquePreferences.DNS_PRESET_GAME_AUTO,
        MasquePreferences.DNS_PRESET_AUTO,
        MasquePreferences.DNS_PRESET_NULLSPROXY,
        MasquePreferences.DNS_PRESET_WEBSHIFT,
        MasquePreferences.DNS_PRESET_ASTRACAT,
        MasquePreferences.DNS_PRESET_MALW,
        MasquePreferences.DNS_PRESET_DNS_AI,
        MasquePreferences.DNS_PRESET_MAGICDNS,
        MasquePreferences.DNS_TARGET_DIRECT
    )

    fun isBuiltInTargetId(target: String): Boolean {
        val norm = target.trim().lowercase()
        return norm in ALL_ROUTING_PRESET_TARGETS
    }

    fun isValidRuleTarget(target: String): Boolean {
        val trimmed = target.trim()
        if (trimmed.isEmpty()) return false
        return isBuiltInTargetId(trimmed) || isValidCustomEndpoint(trimmed)
    }

    fun shortTargetDisplayName(target: String): String? = when (target.trim().lowercase()) {
        MasquePreferences.DNS_PRESET_NULLSPROXY -> "Null's Proxy"
        MasquePreferences.DNS_PRESET_WEBSHIFT -> "WebShift"
        MasquePreferences.DNS_PRESET_ASTRACAT -> "AstraCat"
        MasquePreferences.DNS_PRESET_MALW -> "Malw.link"
        MasquePreferences.DNS_PRESET_DNS_AI -> "DNS-AI"
        MasquePreferences.DNS_PRESET_MAGICDNS -> "MagicDNS"
        MasquePreferences.DNS_TARGET_DIRECT -> "1.1.1.1"
        else -> null
    }
}

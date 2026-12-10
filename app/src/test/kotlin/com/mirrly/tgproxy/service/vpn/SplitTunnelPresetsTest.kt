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

package com.mirrly.tgproxy.service.vpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class SplitTunnelPresetsTest {

    private fun locateAppFile(relativePath: String): File {
        val candidates = listOf(
            File(relativePath),
            File("app", relativePath),
            File("..", relativePath),
            File("../app", relativePath)
        )
        return candidates.firstOrNull { it.exists() }
            ?: throw IllegalStateException("File not found: $relativePath in candidates: $candidates")
    }

    private fun parseStringsXml(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val result = mutableMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i) as Element
            result[node.getAttribute("name")] = node.textContent
        }
        return result
    }

    @Test
    fun russianPreset_matchesRuSegmentsAndCuratedComPackages() {
        val expectedMatches = listOf(
            "ru.sberbankmobile",
            "ru.rostel",
            "ru.ozon.app.android",
            "ru.oneme.app",
            "com.wildberries.ru",
            "tv.okko.ru",
            "com.idamob.tinkoff.android",
            "com.tinkoff.investing",
            "com.tbank.app",
            "com.yandex.browser",
            "com.yandex.taxi",
            "com.vkontakte.android",
            "com.vk.vkvideo",
            "com.avito.android",
            "com.my.mail",
            "com.octopod.russianpost.client.android",
            "com.icemobile.lenta.prod",
            "tv.okko.android",
            "com.ivi.client",
            "com.oneme.app"
        )

        for (pkg in expectedMatches) {
            assertTrue("Expected RU preset to match $pkg", SplitTunnelPresets.isRussianServicePackage(pkg))
        }
    }

    @Test
    fun russianPreset_doesNotFalseMatchForeignAppsContainingRuSubstring() {
        val foreignPackages = listOf(
            "com.wallet.crypto.trustapp",
            "com.truecaller",
            "com.crunchyroll.crunchyroid",
            "com.rumble.battles",
            "com.runtastic.android",
            "org.telegram.messenger",
            "com.whatsapp",
            "com.microsoft.office.outlook",
            "com.my.grab",
            "com.android.vending"
        )

        for (pkg in foreignPackages) {
            assertFalse("RU preset must NOT match foreign package $pkg", SplitTunnelPresets.isRussianServicePackage(pkg))
        }
    }

    @Test
    fun findPresets_filtersOnlyInstalledPackages() {
        val installed = listOf(
            "com.idamob.tinkoff.android",
            "com.wallet.crypto.trustapp",
            "ru.gosuslugi.app",
            "com.miui.analytics",
            "com.facebook.services"
        )

        assertEquals(
            setOf("com.idamob.tinkoff.android", "ru.gosuslugi.app"),
            SplitTunnelPresets.findRussianServicePackages(installed)
        )
        assertEquals(
            setOf("com.miui.analytics", "com.facebook.services"),
            SplitTunnelPresets.findTelemetryPackages(installed)
        )
    }

    @Test
    fun telemetryPackages_areDeclaredInAndroidManifestQueriesWithoutQueryAllPackages() {
        val manifestText = locateAppFile("src/main/AndroidManifest.xml").readText()
        assertFalse(
            "Manifest must not declare QUERY_ALL_PACKAGES for split tunnel telemetry preset",
            manifestText.contains("android.permission.QUERY_ALL_PACKAGES")
        )
        for (pkg in SplitTunnelPresets.TELEMETRY_PACKAGES) {
            assertTrue(
                "AndroidManifest.xml <queries> must declare telemetry package $pkg",
                manifestText.contains("<package android:name=\"$pkg\" />")
            )
        }
    }

    @Test
    fun splitTunnelStrings_existAcrossAllLocalesWithoutParentheses() {
        val requiredKeys = listOf(
            "vpn_split_tunnel_mode_disallow",
            "vpn_split_tunnel_mode_allow",
            "vpn_split_tunnel_apps_btn",
            "vpn_split_tunnel_dialog_title",
            "vpn_split_tunnel_search_hint",
            "vpn_split_tunnel_select_all",
            "vpn_split_tunnel_deselect_all",
            "vpn_split_tunnel_select_filtered",
            "vpn_split_tunnel_deselect_filtered",
            "vpn_split_tunnel_filtered_count",
            "vpn_split_tunnel_preset_ru",
            "vpn_split_tunnel_preset_telemetry",
            "vpn_split_tunnel_presets_help",
            "vpn_split_tunnel_preset_ru_added",
            "vpn_split_tunnel_preset_ru_already",
            "vpn_split_tunnel_preset_ru_none",
            "vpn_split_tunnel_preset_telemetry_added",
            "vpn_split_tunnel_preset_telemetry_already",
            "vpn_split_tunnel_preset_telemetry_none",
            "vpn_split_tunnel_empty_search",
            "vpn_split_tunnel_reset_search",
            "vpn_split_tunnel_apply"
        )

        val localeMaps = listOf(
            "ru" to parseStringsXml(locateAppFile("src/main/res/values/strings.xml")),
            "en" to parseStringsXml(locateAppFile("src/main/res/values-en/strings.xml")),
            "fa" to parseStringsXml(locateAppFile("src/main/res/values-fa/strings.xml"))
        )

        for ((locale, map) in localeMaps) {
            for (key in requiredKeys) {
                val value = map[key]
                assertTrue("Locale '$locale' missing key '$key'", !value.isNullOrBlank())
                assertFalse(
                    "Locale '$locale' key '$key' must not contain parentheses: $value",
                    value!!.contains('(') || value.contains(')')
                )
            }
        }
    }
}

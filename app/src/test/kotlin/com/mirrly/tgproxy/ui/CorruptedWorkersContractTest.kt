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

package com.mirrly.tgproxy.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class CorruptedWorkersContractTest {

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
    fun corruptedWorkerRecoveryStrings_existAcrossAllLocalesWithoutParentheses() {
        val requiredKeys = listOf(
            "wm_delete_confirm_prompt",
            "corrupted_worker_badge",
            "corrupted_worker_title",
            "corrupted_worker_message_wg",
            "corrupted_worker_message_proxy_uri",
            "corrupted_worker_message_script",
            "corrupted_worker_message_config",
            "corrupted_worker_message_generic",
            "corrupted_worker_key_warning",
            "corrupted_worker_preview_badge",
            "corrupted_worker_more_count",
            "corrupted_worker_action_delete",
            "corrupted_worker_action_keep",
            "corrupted_worker_deleted_toast"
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

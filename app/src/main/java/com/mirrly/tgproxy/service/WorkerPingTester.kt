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

package com.mirrly.tgproxy.service

import com.mirrly.tgproxy.BuildConfig
import com.mirrly.tgproxy.core.TlsFragmentingSocketFactory
import com.mirrly.tgproxy.core.WorkerRelayHealthProbe
import com.mirrly.tgproxy.core.WorkerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.Inet4Address
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

object WorkerPingTester {
    private val cfAnycastFallbackAddresses: List<InetAddress> by lazy {
        listOf("162.159.192.1", "104.16.249.249", "188.114.97.1", "172.67.153.159")
            .mapNotNull { ip -> runCatching { InetAddress.getByName(ip) }.getOrNull() }
    }

    internal fun isUsablePublicAddress(addr: InetAddress): Boolean =
        !addr.isAnyLocalAddress &&
            !addr.isLoopbackAddress &&
            !addr.isLinkLocalAddress &&
            !addr.isMulticastAddress &&
            !addr.isSiteLocalAddress

    internal fun isCloudflareLikeHost(hostname: String): Boolean {
        val lower = hostname.trim().lowercase()
        return lower.endsWith(".workers.dev") ||
            lower.endsWith(".pages.dev") ||
            lower.endsWith(".cloudflare.com") ||
            lower.endsWith(".trycloudflare.com") ||
            lower.endsWith(".co.uk")
    }

    internal fun resolveWithAnycastFallback(
        hostname: String,
        systemLookup: (String) -> List<InetAddress>
    ): List<InetAddress> {
        val systemResolved = try {
            systemLookup(hostname).filter(::isUsablePublicAddress)
        } catch (_: Exception) {
            emptyList()
        }
        val isCfLike = isCloudflareLikeHost(hostname)
        if (!isCfLike && systemResolved.isNotEmpty()) {
            return systemResolved
        }

        val combined = LinkedHashSet<InetAddress>()
        // Prioritize IPv4 before IPv6 on dual-stack mobile links where TSPU drops Anycast IPv6.
        systemResolved.filterIsInstance<Inet4Address>().forEach { combined.add(it) }
        if (isCfLike) {
            cfAnycastFallbackAddresses.take(2).forEach { combined.add(it) }
        }
        systemResolved.filter { it !is Inet4Address }.forEach { combined.add(it) }
        if (combined.isEmpty() && isCfLike) {
            combined.addAll(cfAnycastFallbackAddresses)
        }
        if (combined.isEmpty()) {
            throw UnknownHostException("Unable to resolve $hostname")
        }
        return combined.toList()
    }

    private val resilientCfDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            resolveWithAnycastFallback(hostname) { Dns.SYSTEM.lookup(it) }
    }

    private val probe by lazy {
        WorkerRelayHealthProbe(
            OkHttpClient.Builder()
                .dns(resilientCfDns)
                .socketFactory(TlsFragmentingSocketFactory())
                .connectTimeout(8, TimeUnit.SECONDS)
                .readTimeout(25, TimeUnit.SECONDS)
                .callTimeout(30, TimeUnit.SECONDS)
                .followRedirects(false)
                .followSslRedirects(false)
                .retryOnConnectionFailure(true)
                .build()
        )
    }

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .dns(resilientCfDns)
            .socketFactory(TlsFragmentingSocketFactory())
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun sanitizeDomain(domain: String): String =
        domain.trim().removePrefix("https://").removePrefix("http://")
            .removePrefix("wss://").removeSuffix("/")

    /** UI, import and circuit recovery share the same robust health contract with fallback. */
    suspend fun pingWorker(domain: String): Pair<WorkerStatus, Long?> = withContext(Dispatchers.IO) {
        val cleanDomain = sanitizeDomain(domain)
        if (cleanDomain.isBlank() || cleanDomain.any { it in "/?#@" }) {
            return@withContext WorkerStatus.ERROR_UNREACHABLE to null
        }

        // 1. Попытка высокоточного SOCKS5 v2 релей-пробинга через нативное ядро
        try {
            val (statusStr, rttMs) = com.mirrly.tgproxy.core.NativeProxy.pingWorker(cleanDomain, 5000)
            if (statusStr == "ONLINE") {
                return@withContext WorkerStatus.ONLINE to rttMs
            } else if (statusStr == "RATE_LIMITED_429") {
                return@withContext WorkerStatus.RATE_LIMITED_429 to rttMs
            }
        } catch (_: Throwable) {}

        // При выключенном транспортном TLS (:80) ТСПУ часто режет открытый HTTP GET /,
        // поэтому дополнительно проверяем воркер по HTTPS с фрагментацией TLS ClientHello и Anycast DNS.
        val relayResult = probeRelayInternal(cleanDomain, timeoutMs = 15_000L)
        if (relayResult.first == WorkerStatus.ONLINE || relayResult.first == WorkerStatus.RATE_LIMITED_429) {
            return@withContext relayResult
        }

        // 2. Интеллектуальный HTTP & Signature Fallback:
        // Проверяем доступность воркера, статус Cloudflare и сигнатуру скрипта Mirrly
        val httpResult = verifyWorkerHttpEndpoint(cleanDomain)
        if (httpResult.first == WorkerStatus.ONLINE || httpResult.first == WorkerStatus.RATE_LIMITED_429) {
            return@withContext httpResult
        }

        WorkerStatus.ERROR_UNREACHABLE to null
    }

    /** Root HTTP is reachability only; ONLINE requires the versioned upstream-ready ACK. */
    suspend fun probeWorkerRelayContract(
        domain: String,
        timeoutMs: Long = 25_000L
    ): Pair<WorkerStatus, Long?> = withContext(Dispatchers.IO) {
        val cleanDomain = sanitizeDomain(domain)
        if (cleanDomain.isBlank() || cleanDomain.any { it in "/?#@" }) {
            return@withContext WorkerStatus.ERROR_UNREACHABLE to null
        }

        val isTlsEnabled = try {
            com.mirrly.tgproxy.MirrlyApplication.instance.config.isTlsEnabled
        } catch (_: Throwable) {
            false
        }
        if (!isTlsEnabled) {
            try {
                val (statusStr, rttMs) = com.mirrly.tgproxy.core.NativeProxy.pingWorker(
                    cleanDomain,
                    timeoutMs.coerceIn(1000L, 15_000L).toInt()
                )
                if (statusStr == "ONLINE") {
                    return@withContext WorkerStatus.ONLINE to rttMs
                } else if (statusStr == "RATE_LIMITED_429") {
                    return@withContext WorkerStatus.RATE_LIMITED_429 to rttMs
                }
            } catch (_: Throwable) {}
            return@withContext WorkerStatus.ERROR_UNREACHABLE to null
        }

        probeRelayInternal(cleanDomain, timeoutMs)
    }

    private suspend fun probeRelayInternal(cleanDomain: String, timeoutMs: Long): Pair<WorkerStatus, Long?> {
        val request = try {
            Request.Builder()
                .url("https://$cleanDomain/tcp-v2?target=149.154.167.50:443")
                .header("User-Agent", "MirrlyTGProxy/${BuildConfig.VERSION_NAME}")
                .build()
        } catch (_: IllegalArgumentException) {
            return WorkerStatus.ERROR_UNREACHABLE to null
        }
        WorkerRequestTracker.recordProbeRequest(1)
        return probe.probe(request, timeoutMs)
    }

    private fun verifyWorkerHttpEndpoint(cleanDomain: String): Pair<WorkerStatus, Long?> {
        val start = System.currentTimeMillis()
        try {
            WorkerRequestTracker.recordProbeRequest(1)
            val request = Request.Builder()
                .url("https://$cleanDomain/")
                .header("User-Agent", "MirrlyTGProxy/${BuildConfig.VERSION_NAME}")
                .header("Accept", "application/json, text/plain, */*")
                .build()

            httpClient.newCall(request).execute().use { response ->
                val elapsed = System.currentTimeMillis() - start
                if (response.code == 429) {
                    return WorkerStatus.RATE_LIMITED_429 to elapsed
                }

                val body = response.body?.string().orEmpty()
                val serverHeader = response.header("Server").orEmpty()
                val hasCfRay = response.header("cf-ray") != null
                val isCloudflare = serverHeader.contains("cloudflare", ignoreCase = true) || hasCfRay

                val hasMirrlySignature = body.contains("Mirrly TG Proxy", ignoreCase = true) ||
                    body.contains("Protected Telegram Relay", ignoreCase = true) ||
                    body.contains("Cloudflare WebSocket", ignoreCase = true) ||
                    (body.contains("\"status\"") && body.contains("\"online\"")) ||
                    body.contains("Telegram MTProto", ignoreCase = true) ||
                    body.contains("Telegram SOCKS5", ignoreCase = true)

                if (response.isSuccessful) {
                    if (hasMirrlySignature || (isCloudflare && (response.header("Content-Type")?.contains("json") == true || body.contains("online", ignoreCase = true)))) {
                        return WorkerStatus.ONLINE to elapsed
                    }
                } else if (response.code == 502 && body.contains("Upstream TCP connect failed", ignoreCase = true)) {
                    return WorkerStatus.ONLINE to elapsed
                }
            }
        } catch (_: Exception) {}
        return WorkerStatus.ERROR_UNREACHABLE to null
    }
}

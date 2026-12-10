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

package com.mirrly.tgproxy.service.cloudflare

import com.mirrly.tgproxy.core.AppLogger
import com.mirrly.tgproxy.core.TlsFragmentingSocketFactory
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

/**
 * High-resilience HTTP client for Cloudflare OAuth, Token exchange, and API operations.
 *
 * Features:
 * 1. System DNS + TLS ClientHello fragmentation (TlsFragmentingSocketFactory)
 *    to bypass ISP / TSPU SNI filtering without requiring external proxying.
 * 2. Direct connection fallback for non-censored networks.
 * 3. Dedicated zero-proxy client for loopback health checks and self-tests.
 * 4. Robust dual-stack loopback address validation (IPv4, IPv6, and IPv4-mapped IPv6).
 */
object CloudflareNetworkClient {

    private const val TAG = "CloudflareNetworkClient"
    const val SOCKS5_DEFAULT_PORT = 10888

    /**
     * Dedicated loopback client strictly isolated from external proxies and VPN hijack.
     */
    val loopbackHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .connectTimeout(1500, TimeUnit.MILLISECONDS)
            .readTimeout(2500, TimeUnit.MILLISECONDS)
            .writeTimeout(2500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val ipv4FirstSystemDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            prioritizeIpv4First(Dns.SYSTEM.lookup(hostname))
    }

    internal fun prioritizeIpv4First(addresses: List<InetAddress>): List<InetAddress> {
        if (addresses.size <= 1) return addresses
        val v4 = addresses.filterIsInstance<Inet4Address>()
        if (v4.isEmpty() || v4.size == addresses.size) return addresses
        val other = addresses.filter { it !is Inet4Address }
        return v4 + other
    }

    /**
     * Client utilizing IPv4-prioritized system DNS and TCP-level TLS ClientHello fragmentation to bypass TSPU.
     */
    private val tlsFragmentHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4FirstSystemDns)
            .socketFactory(TlsFragmentingSocketFactory())
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Direct standard client used as fallback.
     */
    private val directHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dns(ipv4FirstSystemDns)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Checks whether an incoming connection IP address is an authentic loopback origin.
     * Supports:
     * - Standard IPv4 loopback (127.0.0.1, 127.0.0.0/8)
     * - Standard IPv6 loopback (::1, 0:0:0:0:0:0:0:1)
     * - Dual-stack IPv4-mapped IPv6 loopback (::ffff:127.0.0.1)
     */
    fun isLoopbackAddress(address: InetAddress?): Boolean {
        if (address == null) return false
        if (address.isLoopbackAddress) return true
        val host = address.hostAddress ?: return false
        return host == "127.0.0.1" ||
                host == "::1" ||
                host == "0:0:0:0:0:0:0:1" ||
                host.endsWith("127.0.0.1") ||
                host.startsWith("127.")
    }

    /**
     * Executes an HTTP request using an anti-censorship fallback pipeline:
     * Tier 1: System DNS + TLS ClientHello fragmentation (bypasses ISP/TSPU DPI blocks directly).
     * Tier 2: Direct connection fallback.
     */
    @Throws(IOException::class)
    fun executeWithFallback(request: Request): Response {
        var lastException: IOException? = null

        // 1. TLS fragmentation (Bypasses Russian ISP / TSPU blocks)
        try {
            AppLogger.d(TAG, "Executing Cloudflare request via TLS fragmentation: ${request.url}")
            return tlsFragmentHttpClient.newCall(request).execute()
        } catch (e: IOException) {
            AppLogger.w(TAG, "TLS-fragmented request to Cloudflare failed (${e.message}), falling back to direct connection")
            lastException = e
        }

        // 2. Direct connection fallback
        try {
            AppLogger.d(TAG, "Executing Cloudflare request via direct connection: ${request.url}")
            return directHttpClient.newCall(request).execute()
        } catch (e: IOException) {
            AppLogger.e(TAG, "All Cloudflare connection tiers failed: ${e.message}")
            throw lastException ?: e
        }
    }
}

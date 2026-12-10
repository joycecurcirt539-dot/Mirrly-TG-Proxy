/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.service

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.Inet6Address
import java.security.MessageDigest

data class NetworkIdentityInfo(
    val key: String,
    val transportLabel: String,
    val isWifi: Boolean,
    val hasLocationPermission: Boolean,
    val exactWifiFingerprint: Boolean
)

/**
 * Resolves an anonymized per-network fingerprint key for Auto-Pilot profile caching.
 * When ACCESS_FINE_LOCATION is granted on Wi-Fi, hashes SSID+BSSID so each Wi-Fi AP gets
 * its own calibrated profile; otherwise hashes fallback metadata (transport, gateway, DNS,
 * IP prefix, cellular MCC+MNC) so zero PII leaks into logs or disk cache.
 */
object NetworkIdentityResolver {

    fun hasLocationPermission(context: Context): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        if (fine) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission", "HardwareIds")
    fun resolve(context: Context): NetworkIdentityInfo {
        val appCtx = context.applicationContext
        val hasLoc = hasLocationPermission(appCtx)
        val cm = appCtx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val active = cm?.activeNetwork
        val caps = if (active != null) cm.getNetworkCapabilities(active) else null
        val linkProps = if (active != null) cm.getLinkProperties(active) else null

        val isWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val isCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val isEthernet = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true

        var wifiSsid = ""
        var wifiBssid = ""
        if (isWifi && hasLoc) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val ti = caps?.transportInfo as? android.net.wifi.WifiInfo
                if (ti != null) {
                    wifiSsid = sanitizeWifiToken(ti.ssid)
                    wifiBssid = sanitizeWifiToken(ti.bssid)
                }
            }
            if (wifiSsid.isEmpty() && wifiBssid.isEmpty()) {
                @Suppress("DEPRECATION")
                val wm = appCtx.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                @Suppress("DEPRECATION")
                val info = try { wm?.connectionInfo } catch (_: Throwable) { null }
                if (info != null) {
                    @Suppress("DEPRECATION")
                    wifiSsid = sanitizeWifiToken(info.ssid)
                    @Suppress("DEPRECATION")
                    wifiBssid = sanitizeWifiToken(info.bssid)
                }
            }
        }

        val dnsServers = linkProps?.dnsServers.orEmpty().mapNotNull { it.hostAddress }.sorted()
        val gateways = linkProps?.routes.orEmpty()
            .filter { it.isDefaultRoute }
            .mapNotNull { it.gateway?.hostAddress }
            .sorted()
        val prefixes = linkProps?.linkAddresses.orEmpty().mapNotNull { la ->
            val addr = la.address
            val host = addr.hostAddress ?: return@mapNotNull null
            when (addr) {
                is Inet4Address -> host.substringBeforeLast('.') + ".0/24"
                is Inet6Address -> host.split(':').take(4).joinToString(":") + "::/64"
                else -> null
            }
        }.sorted()

        val tm = if (isCellular) {
            appCtx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        } else {
            null
        }
        val operatorCode = try { tm?.networkOperator.orEmpty() } catch (_: Throwable) { "" }

        val transport = when {
            isWifi -> "wifi"
            isCellular -> "cell"
            isEthernet -> "eth"
            else -> "net"
        }

        val fingerprint = buildNetworkFingerprintKey(
            transport = transport,
            wifiSsid = wifiSsid,
            wifiBssid = wifiBssid,
            gateways = gateways,
            dnsServers = dnsServers,
            ipPrefixes = prefixes,
            cellularOperator = operatorCode
        )

        return NetworkIdentityInfo(
            key = fingerprint.first,
            transportLabel = transport,
            isWifi = isWifi,
            hasLocationPermission = hasLoc,
            exactWifiFingerprint = fingerprint.second
        )
    }

    internal fun sanitizeWifiToken(raw: String?): String {
        val cleaned = raw?.trim()?.trim('"').orEmpty()
        if (cleaned.isEmpty() ||
            cleaned.equals("<unknown ssid>", ignoreCase = true) ||
            cleaned == "02:00:00:00:00:00"
        ) {
            return ""
        }
        return cleaned
    }

    internal fun buildNetworkFingerprintKey(
        transport: String,
        wifiSsid: String,
        wifiBssid: String,
        gateways: List<String>,
        dnsServers: List<String>,
        ipPrefixes: List<String>,
        cellularOperator: String
    ): Pair<String, Boolean> {
        val normTransport = transport.trim().lowercase().ifEmpty { "net" }
        if (normTransport == "wifi" && (wifiSsid.isNotBlank() || wifiBssid.isNotBlank())) {
            val raw = "wifi|ssid=${wifiSsid.trim()}|bssid=${wifiBssid.trim().lowercase()}"
            return "wifi:${sha256Short(raw)}" to true
        }
        val fallbackRaw = buildString {
            append(normTransport)
            append("|op=").append(cellularOperator.trim())
            append("|gw=").append(gateways.joinToString(","))
            append("|dns=").append(dnsServers.joinToString(","))
            append("|pfx=").append(ipPrefixes.joinToString(","))
        }
        val prefix = if (normTransport == "wifi") "wifi-fb" else normTransport
        return "$prefix:${sha256Short(fallbackRaw)}" to false
    }

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            sb.append("%02x".format(digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }
}

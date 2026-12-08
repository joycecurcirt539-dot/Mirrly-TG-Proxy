/*
 * Mirrly TG Proxy - Diagnostic Report Generator (Task 05)
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import com.mirrly.tgproxy.BuildConfig
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.core.FailureType
import com.mirrly.tgproxy.core.NativeProxy
import com.mirrly.tgproxy.core.ProxyMode
import com.mirrly.tgproxy.core.VpnSocketProtector
import com.mirrly.tgproxy.service.MirrlyVpnService
import com.mirrly.tgproxy.service.WorkerFailoverManager
import com.mirrly.tgproxy.service.masque.MasqueIdentityStore
import com.mirrly.tgproxy.service.masque.MasquePreferences
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.service.masque.VpnEngineBridge
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object DiagnosticReportGenerator {

    /**
     * The configured uplink is not always the path used by a proxy mode. In
     * particular, MTProto deliberately bypasses the selected SOCKS5 Worker and
     * uses the Flowseal Anycast CDN pool instead.
     */
    internal data class EffectiveRoute(
        val uplink: String,
        val description: String,
        val usesWorker: Boolean
    )

    internal fun effectiveRouteFor(isSocks5Mode: Boolean): EffectiveRoute =
        if (isSocks5Mode) {
            EffectiveRoute(
                uplink = "WORKER",
                description = "Cloudflare Worker WSS",
                usesWorker = true
            )
        } else {
            EffectiveRoute(
                uplink = "ANYCAST_CDN",
                description = "MTProto → Flowseal Anycast CDN → Telegram",
                usesWorker = false
            )
        }

    /**
     * Формирует анонимизированный диагностический Markdown-отчёт,
     * полностью безопасный для публикации в публичных GitHub Issues.
     */
    fun generateReport(context: Context): String {
        val app = MirrlyApplication.instance
        val config = app.config
        val server = app.proxyServer
        val stats = server.stats
        val dateFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }
        val timestamp = dateFormat.format(Date())

        val isRussian = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.resources.configuration.locales[0].language.lowercase().startsWith("ru")
            } else {
                @Suppress("DEPRECATION")
                context.resources.configuration.locale.language.lowercase().startsWith("ru")
            }
        } catch (_: Exception) {
            false
        }

        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val caps = if (activeNetwork != null) cm.getNetworkCapabilities(activeNetwork) else null

        val netType = when {
            caps == null -> if (isRussian) "Нет подключения" else "No Connection"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> if (isRussian) "Мобильная сеть (LTE/5G)" else "Cellular Network (LTE/5G)"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> if (isRussian) "Другое" else "Other"
        }

        val hasIpv4 = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        val hasIpv6 = checkIpv6Available()
        val yesStr = if (isRussian) "Да" else "Yes"
        val noStr = if (isRussian) "Нет" else "No"
        val effectiveRoute = effectiveRouteFor(config.isSocks5Mode)

        val sb = StringBuilder()
        if (isRussian) {
            sb.append("### Mirrly TG Proxy — Диагностический отчёт\n")
            sb.append("Дата генерации: `").append(timestamp).append("`\n\n")

            sb.append("#### 1. Окружение и устройство\n")
            sb.append("- **Версия приложения**: `v").append(BuildConfig.VERSION_NAME)
                .append(" (").append(BuildConfig.VERSION_CODE).append(")`\n")
            sb.append("- **Тип сборки**: `").append(BuildConfig.BUILD_TYPE).append("`\n")
            sb.append("- **Поддерживаемые ABI**: `").append(Build.SUPPORTED_ABIS.joinToString(", ")).append("`\n")
            sb.append("- **Модель**: `").append(sanitizeText("${Build.MANUFACTURER} ${Build.MODEL}")).append("`\n")
            sb.append("- **Android OS**: `Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")`\n\n")

            sb.append("#### 2. Сетевой стек\n")
            sb.append("- **Тип соединения**: `").append(netType).append("`\n")
            sb.append("- **Стек протоколов**: `IPv4=").append(if (hasIpv4) yesStr else noStr)
                .append(", IPv6=").append(if (hasIpv6) yesStr else noStr).append("`\n")
            sb.append("- **DNS-резолвер**: `Direct Cloudflare Anycast / System`\n\n")

            sb.append("#### 3. Конфигурация прокси и туннеля\n")
            sb.append("- **Режим**: `").append(if (config.isSocks5Mode) "SOCKS5 (:${config.socks5Port})" else "MTProto (:${config.bindPort})").append("`\n")
            sb.append("- **Фактический uplink**: `").append(effectiveRoute.uplink).append("`\n")
            sb.append("- **Маршрут**: `").append(effectiveRoute.description).append("`\n")
            sb.append("- **Статус сервиса**: `").append(if (server.isRunning) "АКТИВЕН" else "ОСТАНОВЛЕН").append("`\n")
            sb.append("- **Uptime**: `").append(server.uptimeSeconds).append(" сек`\n")
            if (effectiveRoute.usesWorker) {
                sb.append("- **Активный Worker**: `").append(sanitizeWorkerDomain(app.prefsManager.getActiveWorker().name)).append("`\n")
            } else {
                sb.append("- **Выбранный Worker**: `не используется в MTProto`\n")
            }
            val transportWire = if (config.isTlsEnabled) "WSS TLS 1.2/1.3 (:443)" else "WS Plain (:80)"
            sb.append("- **Протокол транспорта**: `").append(transportWire).append("`\n")
            sb.append("- **Активный транспорт**: `").append(stats.activeCascadeStage).append("`\n")
            sb.append("- **Алгоритм Нагла**: `").append(if (!config.tcpNoDelay) "Включен (Nagle ON)" else "Выключен (TCP_NODELAY ON)").append("`\n")
            sb.append("- **Пресет скорости**: `").append(config.speedPresetName).append("`\n\n")

            sb.append("#### 4. Метрики качества канала связи (SQI)\n")
            sb.append("- **Оценка канала (Health Score)**: `").append(stats.healthScore).append(" / 100").append(if (stats.isCalibrating) " (калибровка)" else "").append("`\n")
            sb.append("- **Вердикт**: `").append(stats.healthVerdict).append("`\n")
            sb.append("- **Живой трафик**: `").append(if (stats.isLiveTrafficActive) "АКТИВЕН" else "ожидание").append("`\n")
            sb.append("- **Warm Pool**: `").append(stats.warmReady).append(" / ").append(stats.warmTarget).append(" (hits=").append(stats.poolHits).append(", misses=").append(stats.poolMisses).append(")`\n")
            if (stats.activeEdgeDomain.isNotBlank() || stats.totalDomainsCount > 0) {
                sb.append("- **Активный Edge / Домены**: `").append(stats.activeEdgeDomain.ifBlank { "auto" }).append(" (здоровых: ").append(stats.healthyDomainsCount).append("/").append(stats.totalDomainsCount).append(")`\n")
            }
            sb.append("- **Ошибки WS / 429**: `").append(stats.wsErrors).append(" / ").append(stats.quota429Hits).append("`\n")
            sb.append("- **RTT (пинг)**: `").append(server.currentPingMs).append(" мс`\n")
            sb.append("- **Джиттер**: `").append(stats.jitterMs).append(" мс`\n")
            sb.append("- **Успешность доставки проб**: `").append(stats.healthSuccessRate).append("%`\n")
            sb.append("- **Последний сбой**: `").append(stats.lastFailureType.description).append("`\n\n")

            sb.append("#### 5. Статус отказоустойчивости (Failover)\n")
            if (effectiveRoute.usesWorker) {
                val failover = WorkerFailoverManager.failoverState.value
                val activeWorker = app.prefsManager.getActiveWorker()
                sb.append("- **Текущий Worker**: `").append(sanitizeWorkerDomain(activeWorker.domain)).append("`\n")
                sb.append("- **Активен резерв**: `").append(if (failover.isFailoverActive) yesStr else noStr).append("`\n")
                if (failover.lastEvent != null) {
                    sb.append("- **Последнее переключение**: `").append(failover.lastEvent.fromWorkerName)
                        .append(" -> ").append(failover.lastEvent.toWorkerName).append("`\n")
                    sb.append("- **Причина**: `").append(failover.lastEvent.reason.description).append("`\n")
                }
            } else {
                sb.append("- **Worker failover**: `не применяется: MTProto не использует Worker`\n")
            }
            sb.append("\n")

        appendVpnDiagnostics(sb, isRussian = true, context = context, config = config)
        } else {
            sb.append("### Mirrly TG Proxy — Diagnostic Report\n")
            sb.append("Generated at: `").append(timestamp).append("`\n\n")

            sb.append("#### 1. Environment and Device\n")
            sb.append("- **App Version**: `v").append(BuildConfig.VERSION_NAME)
                .append(" (").append(BuildConfig.VERSION_CODE).append(")`\n")
            sb.append("- **Build Type**: `").append(BuildConfig.BUILD_TYPE).append("`\n")
            sb.append("- **Supported ABIs**: `").append(Build.SUPPORTED_ABIS.joinToString(", ")).append("`\n")
            sb.append("- **Model**: `").append(sanitizeText("${Build.MANUFACTURER} ${Build.MODEL}")).append("`\n")
            sb.append("- **Android OS**: `Android ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")`\n\n")

            sb.append("#### 2. Network Stack\n")
            sb.append("- **Connection Type**: `").append(netType).append("`\n")
            sb.append("- **Protocol Stack**: `IPv4=").append(if (hasIpv4) yesStr else noStr)
                .append(", IPv6=").append(if (hasIpv6) yesStr else noStr).append("`\n")
            sb.append("- **DNS Resolver**: `Direct Cloudflare Anycast / System`\n\n")

            sb.append("#### 3. Proxy and Tunnel Configuration\n")
            sb.append("- **Mode**: `").append(if (config.isSocks5Mode) "SOCKS5 (:${config.socks5Port})" else "MTProto (:${config.bindPort})").append("`\n")
            sb.append("- **Effective Uplink**: `").append(effectiveRoute.uplink).append("`\n")
            sb.append("- **Route**: `").append(effectiveRoute.description).append("`\n")
            sb.append("- **Service Status**: `").append(if (server.isRunning) "ACTIVE" else "STOPPED").append("`\n")
            sb.append("- **Uptime**: `").append(server.uptimeSeconds).append(" sec`\n")
            if (effectiveRoute.usesWorker) {
                sb.append("- **Active Worker**: `").append(sanitizeWorkerDomain(app.prefsManager.getActiveWorker().name)).append("`\n")
            } else {
                sb.append("- **Selected Worker**: `not used by MTProto`\n")
            }
            val transportWireEn = if (config.isTlsEnabled) "WSS TLS 1.2/1.3 (:443)" else "WS Plain (:80)"
            sb.append("- **Wire Transport**: `").append(transportWireEn).append("`\n")
            sb.append("- **Active Transport**: `").append(stats.activeCascadeStage).append("`\n")
            sb.append("- **Nagle\'s Algorithm**: `").append(if (!config.tcpNoDelay) "Enabled (Nagle ON)" else "Disabled (TCP_NODELAY ON)").append("`\n")
            sb.append("- **Speed Preset**: `").append(config.speedPresetName).append("`\n\n")

            sb.append("#### 4. Signal Quality Indicators (SQI)\n")
            sb.append("- **Channel Health Score**: `").append(stats.healthScore).append(" / 100").append(if (stats.isCalibrating) " (calibrating)" else "").append("`\n")
            sb.append("- **Verdict**: `").append(stats.healthVerdict).append("`\n")
            sb.append("- **Live Traffic**: `").append(if (stats.isLiveTrafficActive) "ACTIVE" else "idle").append("`\n")
            sb.append("- **Warm Pool**: `").append(stats.warmReady).append(" / ").append(stats.warmTarget).append(" (hits=").append(stats.poolHits).append(", misses=").append(stats.poolMisses).append(")`\n")
            if (stats.activeEdgeDomain.isNotBlank() || stats.totalDomainsCount > 0) {
                sb.append("- **Active Edge / Domains**: `").append(stats.activeEdgeDomain.ifBlank { "auto" }).append(" (healthy: ").append(stats.healthyDomainsCount).append("/").append(stats.totalDomainsCount).append(")`\n")
            }
            sb.append("- **WS Errors / 429**: `").append(stats.wsErrors).append(" / ").append(stats.quota429Hits).append("`\n")
            sb.append("- **RTT (Ping)**: `").append(server.currentPingMs).append(" ms`\n")
            sb.append("- **Jitter**: `").append(stats.jitterMs).append(" ms`\n")
            sb.append("- **Probe Success Rate**: `").append(stats.healthSuccessRate).append("%`\n")
            sb.append("- **Last Failure**: `").append(stats.lastFailureType.description).append("`\n\n")

            sb.append("#### 5. Failover Status\n")
            if (effectiveRoute.usesWorker) {
                val failover = WorkerFailoverManager.failoverState.value
                val activeWorker = app.prefsManager.getActiveWorker()
                sb.append("- **Current Worker**: `").append(sanitizeWorkerDomain(activeWorker.domain)).append("`\n")
                sb.append("- **Standby Active**: `").append(if (failover.isFailoverActive) yesStr else noStr).append("`\n")
                if (failover.lastEvent != null) {
                    sb.append("- **Last Switch**: `").append(failover.lastEvent.fromWorkerName)
                        .append(" -> ").append(failover.lastEvent.toWorkerName).append("`\n")
                    sb.append("- **Reason**: `").append(failover.lastEvent.reason.description).append("`\n")
                }
            } else {
                sb.append("- **Worker Failover**: `not applicable: MTProto does not use Workers`\n")
            }
            sb.append("\n")

            appendVpnDiagnostics(sb, isRussian = false, context = context, config = config)
        }

        return sb.toString()
    }

    private fun appendVpnDiagnostics(
        sb: StringBuilder,
        isRussian: Boolean,
        context: Context,
        config: com.mirrly.tgproxy.core.ProxyConfig
    ) {
        if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
            val masqueState = MasqueVpnService.vpnState.value
            val masqueStatus = MasqueVpnService.vpnStatus.value
            val masquePrefs = MasquePreferences.getInstance(context)
            sb.append(if (isRussian) "#### 7. Диагностика VPN и TUN-слоя (WARP MASQUE)\n" else "#### 7. VPN and TUN Layer Diagnostics (WARP MASQUE)\n")
            sb.append("- **VPN Engine**: `WARP MASQUE (Cloudflare CONNECT-IP)`\n")
            sb.append("- **MASQUE State**: `").append(masqueState.name)
                .append("` (transport: `").append(masqueStatus.transport.ifBlank { masquePrefs.getTransportPolicy() })
                .append("`, family: `").append(masqueStatus.endpointFamily.ifBlank { "auto" })
                .append("`)\n")
            sb.append("- **TLS Fingerprint / CC**: `")
                .append(if (masquePrefs.isChromeFingerprintEnabled()) "chrome155" else "default")
                .append("` / `").append(masquePrefs.getCongestionControl()).append("`\n")
            sb.append("- **Tunnel Identity**: `")
                .append(if (MasqueIdentityStore.hasIdentity(context)) "ENROLLED (" + masqueStatus.entitlement + ")" else "NONE")
                .append("`\n")
            sb.append("- **Tunnel Traffic**: `↓ ").append(formatBytes(masqueStatus.rxBytes))
                .append(" • ↑ ").append(formatBytes(masqueStatus.txBytes))
                .append("` (reconnects: ").append(masqueStatus.reconnectCount)
                .append(masqueStatus.errorCode?.let { ", lastError=$it" }.orEmpty())
                .append(")\n\n")
        } else {
            val vpnStatus = MirrlyVpnService.vpnStatus.value
            val isVpnActive = MirrlyVpnService.isRunning
            val vpnJsonStr = if (isVpnActive || NativeProxy.isVpnStarted) NativeProxy.getVpnStatusJson() else null
            val vpnJson = try { if (vpnJsonStr != null) JSONObject(vpnJsonStr) else null } catch (_: Exception) { null }
            val isNativeRunning = vpnJson?.optBoolean("is_running", false) ?: false

            if (isRussian) {
                sb.append("#### 7. Диагностика VPN и TUN-слоя (L3 Engine)\n")
                sb.append("- **VPN Service**: `").append(if (isVpnActive) "АКТИВЕН (Uptime: ${vpnStatus.uptimeMs / 1000} сек)" else "ОСТАНОВЛЕН").append("`\n")
                sb.append("- **Аплинк VPN**: `").append(config.vpnUplinkMode.displayName).append("`\n")
                sb.append("- **VPN TLS (DoT :853 / :443)**: `").append(if (config.isVpnTlsEnabled) "ВКЛЮЧЕН" else "ОТКЛЮЧЕН").append("`\n")
                sb.append("- **TUN-интерфейс**: `").append(if (isVpnActive) "ESTABLISHED (MTU 1280, блокирующий I/O)" else "НЕ СОЗДАН").append("`\n")
                sb.append("- **IPv4 маршрутизация**: `0.0.0.0/0 (без loopback 127.0.0.0/8) -> TUN (${config.warpClientIpv4})`\n")
                val ipv6Desc = when {
                    config.warpClientIpv6.isNotBlank() -> "::/0 -> TUN (${config.warpClientIpv6}/128, утечки блокируются)"
                    config.vpnBlockIpv6Leaks -> "::/0 -> TUN (Защита от утечек активна)"
                    else -> "ОТКЛЮЧЕНО"
                }
                sb.append("- **IPv6 маршрутизация**: `").append(ipv6Desc).append("`\n")
                sb.append("- **DNS-режим VPN**: `").append(config.vpnDnsMode.displayName)
                    .append(" (Серверы: ").append(config.getEffectiveVpnDnsIpv4().joinToString(", ")).append(")`\n")
                sb.append("- **Защита сокетов (protect)**: `")
                    .append(if (VpnSocketProtector.isRegistered()) "АКТИВНА (петли маршрутизации исключены)" else "НЕАКТИВНА").append("`\n")
                sb.append("- **Нативное ядро (Rust L3)**: `")
                    .append(if (isNativeRunning) "RUNNING" else if (isVpnActive) "ОШИБКА / ЗАВЕРШЕНО" else "ОСТАНОВЛЕНО").append("`\n")
                sb.append("- **Трафик туннеля**: `↓ ").append(formatBytes(vpnStatus.bytesIn))
                    .append(" • ↑ ").append(formatBytes(vpnStatus.bytesOut))
                    .append(" (пакетов: ").append(vpnStatus.activeTcpFlows + vpnStatus.activeUdpSessions).append(")`\n\n")
            } else {
                sb.append("#### 7. VPN and TUN Layer Diagnostics (L3 Engine)\n")
                sb.append("- **VPN Service**: `").append(if (isVpnActive) "ACTIVE (Uptime: ${vpnStatus.uptimeMs / 1000} sec)" else "STOPPED").append("`\n")
                sb.append("- **VPN Uplink**: `").append(config.vpnUplinkMode.displayName).append("`\n")
                sb.append("- **VPN TLS (DoT :853 / :443)**: `").append(if (config.isVpnTlsEnabled) "ENABLED" else "DISABLED").append("`\n")
                sb.append("- **TUN Interface**: `").append(if (isVpnActive) "ESTABLISHED (MTU 1280, blocking I/O)" else "NOT CREATED").append("`\n")
                sb.append("- **IPv4 Routing**: `0.0.0.0/0 (excluding 127.0.0.0/8 loopback) -> TUN (${config.warpClientIpv4})`\n")
                val ipv6DescEn = when {
                    config.warpClientIpv6.isNotBlank() -> "::/0 -> TUN (${config.warpClientIpv6}/128, leak protection active)"
                    config.vpnBlockIpv6Leaks -> "::/0 -> TUN (Leak protection active)"
                    else -> "DISABLED"
                }
                sb.append("- **IPv6 Routing**: `").append(ipv6DescEn).append("`\n")
                sb.append("- **VPN DNS**: `").append(config.vpnDnsMode.displayName)
                    .append(" (Resolvers: ").append(config.getEffectiveVpnDnsIpv4().joinToString(", ")).append(")`\n")
                sb.append("- **Socket Protection (protect)**: `")
                    .append(if (VpnSocketProtector.isRegistered()) "ACTIVE (routing loops prevented)" else "INACTIVE").append("`\n")
                sb.append("- **Native Engine (Rust L3)**: `")
                    .append(if (isNativeRunning) "RUNNING" else if (isVpnActive) "FAILED / EXITED" else "STOPPED").append("`\n")
                sb.append("- **Tunnel Traffic**: `↓ ").append(formatBytes(vpnStatus.bytesIn))
                    .append(" • ↑ ").append(formatBytes(vpnStatus.bytesOut))
                    .append(" (packets: ").append(vpnStatus.activeTcpFlows + vpnStatus.activeUdpSessions).append(")`\n\n")
            }
        }
        sb.append("---\n")
        sb.append(
            if (isRussian) {
                "*Отчёт сформирован модулем DiagnosticReportGenerator. Все личные идентификаторы и пароли очищены.*"
            } else {
                "*Report generated by DiagnosticReportGenerator. All personal identifiers and credentials have been sanitized.*"
            }
        )
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.US, "%.2f GB", gb)
    }

    /**
     * Проверка наличия адресов IPv6 на локальных сетевых интерфейсах.
     */
    private fun checkIpv6Available(): Boolean {
        return try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces() ?: return false
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (nif.isLoopback || !nif.isUp) continue
                val addrs = nif.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is java.net.Inet6Address && !addr.isLinkLocalAddress && !addr.isLoopbackAddress) {
                        return true
                    }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Санитарная очистка персональных доменов воркеров.
     * Заменяет поддомен на '***.workers.dev' для сохранения приватности.
     */
    fun sanitizeWorkerDomain(domain: String): String {
        if (domain.isBlank()) return "Default Node"
        if (domain.contains(".workers.dev", ignoreCase = true)) {
            val parts = domain.split(".workers.dev")
            return "***.workers.dev${parts.getOrNull(1).orEmpty()}"
        }
        return domain
    }

    /**
     * Очистка произвольного текста от приватных ключей, токенов и паролей.
     */
    fun sanitizeText(input: String): String {
        var text = input
        // Маскирование OAuth query-параметров (code, state, code_verifier, токены)
        text = com.mirrly.tgproxy.core.AppLogger.sanitizeLogMessage(text)
        // Маскирование WireGuard Base64 32-byte keys (44 chars ending with =)
        text = text.replace(Regex("[A-Za-z0-9+/]{43}="), "[REDACTED_KEY]")
        // Маскирование токенов вида tok_... или token=...
        text = text.replace(Regex("(?i)(token|password|auth|secret)[=:\\s]+[^\\s,;]+"), "$1=[REDACTED]")
        // Маскирование IPv4
        text = text.replace(Regex("\\b(?!127\\.0\\.0\\.1)(?!0\\.0\\.0\\.0)(?!162\\.159\\.)\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\b"), "xxx.xxx.xxx.xxx")
        return text
    }
}

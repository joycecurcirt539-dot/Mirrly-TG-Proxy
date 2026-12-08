package com.mirrly.tgproxy.core

/**
 * Результат расчёта независимого автозапуска прокси и VPN при старте приложения или загрузке устройства.
 */
data class AutostartPlan(
    val startProxy: Boolean,
    val socks5WorkerMissing: Boolean,
    val startVpn: Boolean,
    val vpnPermissionMissing: Boolean
)

/**
 * Результат расчёта независимого восстановления активных служб прокси и VPN.
 */
data class ResurrectionPlan(
    val resurrectProxy: Boolean,
    val resurrectVpn: Boolean
)

/**
 * Единая чистая политика автозапуска и восстановления, полностью разделяющая
 * прокси-службу (MTProto / SOCKS5) и системный VPN (MASQUE / AWG).
 */
object AutostartPolicy {

    fun evaluateStartup(
        proxyAutostartEnabled: Boolean,
        vpnAutostartEnabled: Boolean,
        isProxyRunning: Boolean,
        isVpnRunning: Boolean,
        isSocks5WorkerMissing: Boolean,
        hasVpnPermission: Boolean
    ): AutostartPlan {
        val socks5Blocked = proxyAutostartEnabled && !isProxyRunning && isSocks5WorkerMissing
        val startProxy = proxyAutostartEnabled && !isProxyRunning && !isSocks5WorkerMissing
        val vpnBlocked = vpnAutostartEnabled && !isVpnRunning && !hasVpnPermission
        val startVpn = vpnAutostartEnabled && !isVpnRunning && hasVpnPermission
        return AutostartPlan(
            startProxy = startProxy,
            socks5WorkerMissing = socks5Blocked,
            startVpn = startVpn,
            vpnPermissionMissing = vpnBlocked
        )
    }

    fun evaluateResurrection(
        isProxyActiveInPrefs: Boolean,
        isVpnActiveInPrefs: Boolean,
        isProxyRunning: Boolean,
        isVpnRunning: Boolean,
        hasVpnPermission: Boolean
    ): ResurrectionPlan {
        return ResurrectionPlan(
            resurrectProxy = isProxyActiveInPrefs && !isProxyRunning,
            resurrectVpn = isVpnActiveInPrefs && !isVpnRunning && hasVpnPermission
        )
    }
}

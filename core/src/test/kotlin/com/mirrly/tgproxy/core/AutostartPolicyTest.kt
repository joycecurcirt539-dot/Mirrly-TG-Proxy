package com.mirrly.tgproxy.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutostartPolicyTest {

    @Test
    fun proxyConfigDefaultsKeepBothAutostartFlagsDisabledAndIndependent() {
        val config = ProxyConfig()
        assertFalse(config.autostartOnBoot)
        assertFalse(config.vpnAutostartOnBoot)

        val proxyOnly = ProxyConfig(autostartOnBoot = true)
        assertTrue(proxyOnly.autostartOnBoot)
        assertFalse(proxyOnly.vpnAutostartOnBoot)

        val vpnOnly = ProxyConfig(vpnAutostartOnBoot = true)
        assertFalse(vpnOnly.autostartOnBoot)
        assertTrue(vpnOnly.vpnAutostartOnBoot)
    }

    @Test
    fun proxyAutostartDoesNotLaunchVpn() {
        val plan = AutostartPolicy.evaluateStartup(
            proxyAutostartEnabled = true,
            vpnAutostartEnabled = false,
            isProxyRunning = false,
            isVpnRunning = false,
            isSocks5WorkerMissing = false,
            hasVpnPermission = true
        )
        assertEquals(
            AutostartPlan(
                startProxy = true,
                socks5WorkerMissing = false,
                startVpn = false,
                vpnPermissionMissing = false
            ),
            plan
        )
    }

    @Test
    fun vpnAutostartDoesNotLaunchProxyWhenPermissionGranted() {
        val plan = AutostartPolicy.evaluateStartup(
            proxyAutostartEnabled = false,
            vpnAutostartEnabled = true,
            isProxyRunning = false,
            isVpnRunning = false,
            isSocks5WorkerMissing = false,
            hasVpnPermission = true
        )
        assertEquals(
            AutostartPlan(
                startProxy = false,
                socks5WorkerMissing = false,
                startVpn = true,
                vpnPermissionMissing = false
            ),
            plan
        )
    }

    @Test
    fun vpnAutostartDefersCleanlyWhenPermissionMissingWithoutBlockingProxy() {
        val plan = AutostartPolicy.evaluateStartup(
            proxyAutostartEnabled = true,
            vpnAutostartEnabled = true,
            isProxyRunning = false,
            isVpnRunning = false,
            isSocks5WorkerMissing = false,
            hasVpnPermission = false
        )
        assertEquals(
            AutostartPlan(
                startProxy = true,
                socks5WorkerMissing = false,
                startVpn = false,
                vpnPermissionMissing = true
            ),
            plan
        )
    }

    @Test
    fun missingSocks5WorkerBlocksOnlyProxyAndNotIndependentVpnAutostart() {
        val plan = AutostartPolicy.evaluateStartup(
            proxyAutostartEnabled = true,
            vpnAutostartEnabled = true,
            isProxyRunning = false,
            isVpnRunning = false,
            isSocks5WorkerMissing = true,
            hasVpnPermission = true
        )
        assertEquals(
            AutostartPlan(
                startProxy = false,
                socks5WorkerMissing = true,
                startVpn = true,
                vpnPermissionMissing = false
            ),
            plan
        )
    }

    @Test
    fun alreadyRunningServicesAreNotRestarted() {
        val plan = AutostartPolicy.evaluateStartup(
            proxyAutostartEnabled = true,
            vpnAutostartEnabled = true,
            isProxyRunning = true,
            isVpnRunning = true,
            isSocks5WorkerMissing = false,
            hasVpnPermission = true
        )
        assertEquals(
            AutostartPlan(
                startProxy = false,
                socks5WorkerMissing = false,
                startVpn = false,
                vpnPermissionMissing = false
            ),
            plan
        )
    }

    @Test
    fun resurrectionKeepsProxyAndVpnStrictlyDecoupled() {
        val proxyOnlyResurrection = AutostartPolicy.evaluateResurrection(
            isProxyActiveInPrefs = true,
            isVpnActiveInPrefs = false,
            isProxyRunning = false,
            isVpnRunning = false,
            hasVpnPermission = true
        )
        assertEquals(ResurrectionPlan(resurrectProxy = true, resurrectVpn = false), proxyOnlyResurrection)

        val vpnOnlyResurrection = AutostartPolicy.evaluateResurrection(
            isProxyActiveInPrefs = false,
            isVpnActiveInPrefs = true,
            isProxyRunning = false,
            isVpnRunning = false,
            hasVpnPermission = true
        )
        assertEquals(ResurrectionPlan(resurrectProxy = false, resurrectVpn = true), vpnOnlyResurrection)

        val bothActiveProxyDead = AutostartPolicy.evaluateResurrection(
            isProxyActiveInPrefs = true,
            isVpnActiveInPrefs = true,
            isProxyRunning = false,
            isVpnRunning = true,
            hasVpnPermission = true
        )
        assertEquals(ResurrectionPlan(resurrectProxy = true, resurrectVpn = false), bothActiveProxyDead)

        val bothActiveVpnDead = AutostartPolicy.evaluateResurrection(
            isProxyActiveInPrefs = true,
            isVpnActiveInPrefs = true,
            isProxyRunning = true,
            isVpnRunning = false,
            hasVpnPermission = true
        )
        assertEquals(ResurrectionPlan(resurrectProxy = false, resurrectVpn = true), bothActiveVpnDead)

        val neitherActive = AutostartPolicy.evaluateResurrection(
            isProxyActiveInPrefs = false,
            isVpnActiveInPrefs = false,
            isProxyRunning = false,
            isVpnRunning = false,
            hasVpnPermission = true
        )
        assertEquals(ResurrectionPlan(resurrectProxy = false, resurrectVpn = false), neitherActive)
    }
}

package com.mirrly.tgproxy.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NetworkCapabilityPolicyTest {

    @Test
    fun `external VPN lacking NOT_SUSPENDED and VALIDATED remains online and non-suspended`() {
        val signal = NetworkCapabilitySignal(
            hasInternet = true,
            isVpn = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = false,
            isValidated = false,
            isNotSuspended = false,
            isNotMetered = false,
            isNotRoaming = false,
            isNotCongested = true,
            linkDownstreamBandwidthKbps = 50_000,
            linkUpstreamBandwidthKbps = 25_000
        )

        assertTrue(NetworkCapabilityPolicy.hasUsableInternet(signal))
        assertTrue(NetworkCapabilityPolicy.isValidated(signal))
        assertTrue(NetworkCapabilityPolicy.isNotSuspended(signal))

        val env = NetworkCapabilityPolicy.buildEnvironment(
            signal = signal,
            link = null,
            forcedMobile = false,
            isStateSuspended = false
        )
        assertTrue(env.validated)
        assertFalse(env.suspended)
        assertFalse(env.metered)
        assertEquals(NetworkTransport.VPN, env.transport)
        assertEquals("VPN", NetworkCapabilityPolicy.extractNetworkTypeName(signal, null, false))

        val profile = NetworkProfile().withEnvironment(env)
        assertTrue(profile.validated)
        assertFalse(profile.suspended)
        assertEquals(NetworkTransport.VPN, profile.transport)
    }

    @Test
    fun `external VPN over Wi-Fi without NOT_METERED is not misclassified as mobile hotspot`() {
        val signal = NetworkCapabilitySignal(
            hasInternet = true,
            isVpn = true,
            hasWifi = true,
            hasEthernet = false,
            hasCellular = false,
            isValidated = false,
            isNotSuspended = false,
            isNotMetered = false,
            isNotRoaming = true,
            isNotCongested = true
        )
        val tunLink = NetworkLinkSignal(
            hostAddresses = listOf("10.0.0.2"),
            dnsAddresses = listOf("1.1.1.1"),
            interfaceName = "tun0"
        )

        assertFalse(NetworkCapabilityPolicy.isMobileHotspot(signal, tunLink, forcedMobile = false))
        assertEquals("Wi-Fi", NetworkCapabilityPolicy.extractNetworkTypeName(signal, tunLink, false))
        assertEquals(NetworkTransport.WIFI, NetworkCapabilityPolicy.extractTransport(signal, tunLink, false))

        val env = NetworkCapabilityPolicy.buildEnvironment(
            signal = signal,
            link = tunLink,
            forcedMobile = false,
            isStateSuspended = false
        )
        assertFalse(env.metered)
        assertFalse(env.suspended)
        assertTrue(env.validated)
        assertEquals(NetworkTransport.WIFI, env.transport)
    }

    @Test
    fun `external VPN over cellular preserves cellular and metered classification`() {
        val signal = NetworkCapabilitySignal(
            hasInternet = true,
            isVpn = true,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = true,
            isValidated = true,
            isNotSuspended = false,
            isNotMetered = false,
            isNotRoaming = true,
            isNotCongested = true
        )

        val env = NetworkCapabilityPolicy.buildEnvironment(
            signal = signal,
            link = null,
            forcedMobile = false,
            isStateSuspended = false
        )
        assertEquals("Mobile LTE/5G", NetworkCapabilityPolicy.extractNetworkTypeName(signal, null, false))
        assertEquals(NetworkTransport.CELLULAR, env.transport)
        assertTrue(env.metered)
        assertFalse(env.suspended)
    }

    @Test
    fun `non-VPN cellular network missing NOT_SUSPENDED is still flagged as suspended`() {
        val signal = NetworkCapabilitySignal(
            hasInternet = true,
            isVpn = false,
            hasWifi = false,
            hasEthernet = false,
            hasCellular = true,
            isValidated = true,
            isNotSuspended = false,
            isNotMetered = false,
            isNotRoaming = true,
            isNotCongested = true
        )

        assertFalse(NetworkCapabilityPolicy.hasUsableInternet(signal))
        assertFalse(NetworkCapabilityPolicy.isNotSuspended(signal))

        val env = NetworkCapabilityPolicy.buildEnvironment(
            signal = signal,
            link = null,
            forcedMobile = false,
            isStateSuspended = true
        )
        assertTrue(env.suspended)
        assertTrue(env.validated)
        assertEquals(NetworkTransport.CELLULAR, env.transport)
    }

    @Test
    fun `non-VPN metered Wi-Fi hotspot still detects mobile hotspot`() {
        val signal = NetworkCapabilitySignal(
            hasInternet = true,
            isVpn = false,
            hasWifi = true,
            hasEthernet = false,
            hasCellular = false,
            isValidated = true,
            isNotSuspended = true,
            isNotMetered = false,
            isNotRoaming = true,
            isNotCongested = true
        )
        val hotspotLink = NetworkLinkSignal(
            hostAddresses = listOf("192.168.43.100"),
            gatewayAddresses = listOf("192.168.43.1"),
            interfaceName = "wlan0"
        )

        assertTrue(NetworkCapabilityPolicy.isMobileHotspot(signal, hotspotLink, forcedMobile = false))
        assertEquals(
            "Mobile Hotspot (LTE/5G)",
            NetworkCapabilityPolicy.extractNetworkTypeName(signal, hotspotLink, false)
        )
        assertEquals(
            NetworkTransport.CELLULAR,
            NetworkCapabilityPolicy.extractTransport(signal, hotspotLink, false)
        )
    }

    @Test
    fun `LocalProxyServer preserves VPN online profile across concurrent advanced settings update`() {
        val server = LocalProxyServer(ProxyConfig())
        server.updateNetworkEnvironment(
            environment = NetworkEnvironment(
                validated = true,
                suspended = false,
                metered = false,
                transport = NetworkTransport.VPN
            ),
            screenOn = true,
            powerSaveMode = false
        )
        server.applyAdvancedNetworkSettings(
            happyEyeballsDelayMs = 200L,
            ipFamilyPreference = IpFamilyPreference.IPV4_ONLY,
            webSocketKeepAliveSeconds = 60
        )

        val profile = server.effectiveNetworkProfile
        assertTrue(profile.validated)
        assertFalse(profile.suspended)
        assertFalse(profile.metered)
        assertEquals(NetworkTransport.VPN, profile.transport)
    }
}

package com.mirrly.tgproxy.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoPilotPolicyTest {

    @Test
    fun wifiSsidAndBssidProduceExactFingerprint() {
        val (k1, exact1) = NetworkIdentityResolver.buildNetworkFingerprintKey(
            transport = "wifi",
            wifiSsid = "HomeRouter-5G",
            wifiBssid = "AA:BB:CC:DD:EE:FF",
            gateways = listOf("192.168.1.1"),
            dnsServers = listOf("192.168.1.1"),
            ipPrefixes = listOf("192.168.1.0/24"),
            cellularOperator = ""
        )
        val (k2, exact2) = NetworkIdentityResolver.buildNetworkFingerprintKey(
            transport = "wifi",
            wifiSsid = "WorkOffice-WiFi",
            wifiBssid = "11:22:33:44:55:66",
            gateways = listOf("192.168.1.1"),
            dnsServers = listOf("192.168.1.1"),
            ipPrefixes = listOf("192.168.1.0/24"),
            cellularOperator = ""
        )
        assertTrue(exact1)
        assertTrue(exact2)
        assertTrue(k1.startsWith("wifi:"))
        assertNotEquals(k1, k2)
    }

    @Test
    fun withoutLocationPermissionFallsBackToGatewayDnsAndOperator() {
        val (kWifiNoLoc, exactWifi) = NetworkIdentityResolver.buildNetworkFingerprintKey(
            transport = "wifi",
            wifiSsid = "",
            wifiBssid = "",
            gateways = listOf("192.168.31.1"),
            dnsServers = listOf("1.1.1.1"),
            ipPrefixes = listOf("192.168.31.0/24"),
            cellularOperator = ""
        )
        assertFalse(exactWifi)
        assertTrue(kWifiNoLoc.startsWith("wifi-fb:"))

        val (kCell, exactCell) = NetworkIdentityResolver.buildNetworkFingerprintKey(
            transport = "cell",
            wifiSsid = "",
            wifiBssid = "",
            gateways = listOf("10.0.0.1"),
            dnsServers = listOf("10.0.0.2"),
            ipPrefixes = listOf("10.0.0.0/24"),
            cellularOperator = "25001"
        )
        assertFalse(exactCell)
        assertTrue(kCell.startsWith("cell:"))
        assertNotEquals(kWifiNoLoc, kCell)
    }

    @Test
    fun sanitizeWifiTokenRejectsUnknownPlaceholders() {
        assertEquals("", NetworkIdentityResolver.sanitizeWifiToken("<unknown ssid>"))
        assertEquals("", NetworkIdentityResolver.sanitizeWifiToken("02:00:00:00:00:00"))
        assertEquals("CafeNet", NetworkIdentityResolver.sanitizeWifiToken("\"CafeNet\""))
    }
}

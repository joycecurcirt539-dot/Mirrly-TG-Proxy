package com.mirrly.tgproxy.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExternalVpnCompatibilityContractTest {

    private fun locateRepoFile(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../$relativePath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("$relativePath not found in $candidates")
        return file.readText()
    }

    @Test
    fun networkChangeObserverUsesSharedVpnSafePolicyAndClearsStaleSnapshotsOnAvailable() {
        val observerSrc = locateRepoFile("app/src/main/java/com/mirrly/tgproxy/service/NetworkChangeObserver.kt")

        assertTrue(observerSrc.contains("NetworkCapabilityPolicy.hasUsableInternet"))
        assertTrue(observerSrc.contains("NetworkCapabilityPolicy.isNotSuspended"))
        assertTrue(observerSrc.contains("NetworkCapabilityPolicy.buildEnvironment"))
        assertFalse(observerSrc.contains(".activeNetwork"))
        assertFalse(observerSrc.contains("getNetworkCapabilities("))

        val onAvailableIdx = observerSrc.indexOf("override fun onAvailable(")
        val onCapsIdx = observerSrc.indexOf("override fun onCapabilitiesChanged(", onAvailableIdx)
        assertTrue(onAvailableIdx >= 0 && onCapsIdx > onAvailableIdx)
        val onAvailableBody = observerSrc.substring(onAvailableIdx, onCapsIdx)
        assertTrue(onAvailableBody.contains("currentCapabilities = null"))
        assertTrue(onAvailableBody.contains("currentLinkProperties = null"))
    }

    @Test
    fun mirrlyVpnServiceClearsProtectCallbacksSynchronouslyOnRevokeAndStop() {
        val vpnSrc = locateRepoFile("app/src/main/java/com/mirrly/tgproxy/service/MirrlyVpnService.kt")

        val onRevokeIdx = vpnSrc.indexOf("override fun onRevoke()")
        val onDestroyIdx = vpnSrc.indexOf("override fun onDestroy()", onRevokeIdx)
        assertTrue(onRevokeIdx >= 0 && onDestroyIdx > onRevokeIdx)
        val onRevokeBody = vpnSrc.substring(onRevokeIdx, onDestroyIdx)

        assertTrue(onRevokeBody.contains("VpnSocketProtector.unregister()"))
        assertTrue(onRevokeBody.contains("NativeProxy.clearProtectCallback()"))

        val stopVpnIdx = vpnSrc.indexOf("private fun stopVpn()")
        val stopJobIdx = vpnSrc.indexOf("stopJob = serviceScope.launch", stopVpnIdx)
        assertTrue(stopVpnIdx >= 0 && stopJobIdx > stopVpnIdx)
        val syncStopPrefix = vpnSrc.substring(stopVpnIdx, stopJobIdx)
        assertTrue(syncStopPrefix.contains("VpnSocketProtector.unregister()"))
        assertTrue(syncStopPrefix.contains("NativeProxy.clearProtectCallback()"))
    }

    @Test
    fun localProxyServerResyncsNetworkProfileAfterNativeStart() {
        val serverSrc = locateRepoFile("core/src/main/kotlin/com/mirrly/tgproxy/core/LocalProxyServer.kt")

        val startIdx = serverSrc.indexOf("private suspend fun performStart(")
        val speedJobIdx = serverSrc.indexOf("speedJob = scope.launch", startIdx)
        assertTrue(startIdx >= 0 && speedJobIdx > startIdx)
        val startBody = serverSrc.substring(startIdx, speedJobIdx)

        assertTrue(startBody.contains("NativeProxy.setNetworkProfileJson(latestProfile.toJsonString())"))
        assertTrue(startBody.contains("NativeProxy.warmupWsPool()"))
    }
}

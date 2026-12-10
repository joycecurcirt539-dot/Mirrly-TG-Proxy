package com.mirrly.tgproxy.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MirrlyVpnServiceForegroundContractTest {

    private fun locateServiceSource(): String {
        val candidates = listOf(
            File("src/main/java/com/mirrly/tgproxy/service/MirrlyVpnService.kt"),
            File("app/src/main/java/com/mirrly/tgproxy/service/MirrlyVpnService.kt"),
            File("../app/src/main/java/com/mirrly/tgproxy/service/MirrlyVpnService.kt")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("MirrlyVpnService.kt not found in $candidates")
        return file.readText()
    }

    @Test
    fun onStartCommandPromotesForegroundBeforeDispatchAndEarlyStopSelf() {
        val src = locateServiceSource()
        val onStartIdx = src.indexOf("override fun onStartCommand(")
        assertTrue("onStartCommand must exist", onStartIdx >= 0)

        val endIdx = src.indexOf("private fun restartVpn()", onStartIdx)
        assertTrue("restartVpn boundary must exist", endIdx > onStartIdx)

        val onStartBody = src.substring(onStartIdx, endIdx)
        val promoteIdx = onStartBody.indexOf("promoteToForeground(")
        val whenIdx = onStartBody.indexOf("when (action)")

        assertTrue("onStartCommand must promote to foreground unconditionally", promoteIdx >= 0)
        assertTrue("promoteToForeground must execute before when (action) dispatch", promoteIdx < whenIdx)
        assertTrue("startForegroundService callers must tag EXTRA_STARTED_AS_FOREGROUND", src.contains("EXTRA_STARTED_AS_FOREGROUND"))
        assertTrue("Unknown foreground start must stopForegroundSafely before stopSelf", onStartBody.contains("stopForegroundSafely()"))
    }

    @Test
    fun promoteToForegroundHasApi34SpecialUseSecurityExceptionFallback() {
        val src = locateServiceSource()
        val fnIdx = src.indexOf("private fun promoteToForeground(")
        assertTrue("promoteToForeground must exist", fnIdx >= 0)
        val fnEnd = src.indexOf("private fun stopForegroundSafely()", fnIdx)
        val fnBody = src.substring(fnIdx, fnEnd)

        assertTrue(fnBody.contains("FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE"))
        assertTrue(fnBody.contains("catch (sec: SecurityException)"))
        assertTrue(fnBody.contains("catch (ise: IllegalStateException)"))
        assertTrue(fnBody.contains("ForegroundServiceStartNotAllowedException"))
        assertTrue(fnBody.contains("ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE"))
        assertTrue(fnBody.contains("isForegroundPromoted = true"))
    }

    @Test
    fun onStartCommandAbortsSafelyWhenForegroundPromotionFails() {
        val src = locateServiceSource()
        val onStartIdx = src.indexOf("override fun onStartCommand(")
        val endIdx = src.indexOf("private fun restartVpn()", onStartIdx)
        val onStartBody = src.substring(onStartIdx, endIdx)

        assertTrue(onStartBody.contains("!promoteToForeground("))
        assertTrue(onStartBody.contains("stopSelf()"))
        assertTrue(onStartBody.contains("return START_NOT_STICKY"))
    }

    @Test
    fun onCreateDoesNotLeakProtectCallbackAndRestartGuardsIdleState() {
        val src = locateServiceSource()
        val onCreateIdx = src.indexOf("override fun onCreate()")
        val onCreateEnd = src.indexOf("private fun registerSleepWakeReceiver()", onCreateIdx)
        val onCreateBody = src.substring(onCreateIdx, onCreateEnd)
        assertFalse(onCreateBody.contains("VpnSocketProtector.register"))
        assertFalse(onCreateBody.contains("NativeProxy.setProtectCallback"))

        val onDestroyIdx = src.indexOf("override fun onDestroy()")
        val onDestroyBody = src.substring(onDestroyIdx)
        assertTrue(onDestroyBody.contains("protectCallbackRegistered"))
        assertTrue(onDestroyBody.contains("VpnSocketProtector.unregister()"))
        assertTrue(onDestroyBody.contains("NativeProxy.clearProtectCallback()"))

        val restartIdx = src.indexOf("fun restart(context: Context)")
        val restartEnd = src.indexOf("internal fun updateState(", restartIdx)
        val restartBody = src.substring(restartIdx, restartEnd)
        assertTrue(restartBody.contains("!_vpnStatus.value.isRunning && _vpnStatus.value.internalState == VpnInternalState.IDLE"))
    }
}

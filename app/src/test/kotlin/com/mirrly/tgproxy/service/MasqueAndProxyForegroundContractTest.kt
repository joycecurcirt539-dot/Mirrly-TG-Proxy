package com.mirrly.tgproxy.service

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MasqueAndProxyForegroundContractTest {

    private fun locateFile(relative: String): String {
        val candidates = listOf(
            File(relative),
            File("app/$relative"),
            File("../app/$relative")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("$relative not found in $candidates")
        return file.readText()
    }

    @Test
    fun masqueVpnServicePromotesForegroundBeforeEarlyReturnsAndGuardsStartStop() {
        val src = locateFile("src/main/java/com/mirrly/tgproxy/service/masque/MasqueVpnService.kt")
        val onStartIdx = src.indexOf("override fun onStartCommand(")
        assertTrue("onStartCommand must exist", onStartIdx >= 0)
        val onRevokeIdx = src.indexOf("override fun onRevoke()", onStartIdx)
        assertTrue("onRevoke boundary must exist", onRevokeIdx > onStartIdx)

        val onStartBody = src.substring(onStartIdx, onRevokeIdx)
        val promoteIdx = onStartBody.indexOf("startForegroundCompat(")
        val nullCheckIdx = onStartBody.indexOf("if (intent == null")
        val whenIdx = onStartBody.indexOf("when (action)")

        assertTrue("onStartCommand must promote to foreground", promoteIdx >= 0)
        assertTrue("startForegroundCompat must run before null-intent stopSelf", promoteIdx < nullCheckIdx)
        assertTrue("startForegroundCompat must run before when (action)", promoteIdx < whenIdx)
        assertTrue("null-intent stopSelf must call stopForegroundSafely first", onStartBody.contains("stopForegroundSafely()"))
        assertTrue("start/restart callers must set EXTRA_STARTED_AS_FOREGROUND", src.contains("EXTRA_STARTED_AS_FOREGROUND"))
    }

    @Test
    fun proxyForegroundServicePromotesBeforeRestartAndSerializesStartJob() {
        val src = locateFile("src/main/java/com/mirrly/tgproxy/service/ProxyForegroundService.kt")
        val onStartIdx = src.indexOf("override fun onStartCommand(")
        assertTrue("onStartCommand must exist", onStartIdx >= 0)
        val failIdx = src.indexOf("private suspend fun handleProxyStartFailure(", onStartIdx)
        assertTrue("handleProxyStartFailure boundary must exist", failIdx > onStartIdx)

        val onStartBody = src.substring(onStartIdx, failIdx)
        val promoteIdx = onStartBody.indexOf("promoteToForeground(")
        val whenIdx = onStartBody.indexOf("when (action)")

        assertTrue("onStartCommand must promote to foreground before action dispatch", promoteIdx in 0 until whenIdx)
        assertTrue("onStartCommand must abort with stopSelf if foreground promotion fails", onStartBody.contains("!promoteToForeground(") && onStartBody.contains("stopSelf()"))
        assertTrue("Duplicate start requests must be ignored while startJob is active", onStartBody.contains("if (startJob?.isActive == true)"))
        assertTrue("restartIfRunning must tag EXTRA_STARTED_AS_FOREGROUND", src.contains("EXTRA_STARTED_AS_FOREGROUND"))
    }

    @Test
    fun masqueVpnServiceAbortsOnPromotionFailureAndGuardsIdleRestart() {
        val src = locateFile("src/main/java/com/mirrly/tgproxy/service/masque/MasqueVpnService.kt")
        val onStartIdx = src.indexOf("override fun onStartCommand(")
        val onRevokeIdx = src.indexOf("override fun onRevoke()", onStartIdx)
        val onStartBody = src.substring(onStartIdx, onRevokeIdx)

        assertTrue(onStartBody.contains("!startForegroundCompat("))
        assertTrue(onStartBody.contains("stopSelf()"))

        val compatIdx = src.indexOf("private fun startForegroundCompat(")
        val stopCompatIdx = src.indexOf("private fun stopForegroundSafely()", compatIdx)
        val compatBody = src.substring(compatIdx, stopCompatIdx)
        assertTrue(compatBody.contains("catch (ise: IllegalStateException)"))
        assertTrue(compatBody.contains("ForegroundServiceStartNotAllowedException"))

        val restartIdx = src.indexOf("fun restart(context: Context)")
        val restartBody = src.substring(restartIdx)
        assertTrue(restartBody.contains("!isRunning && _vpnState.value == VpnUiState.DISCONNECTED"))
    }
}

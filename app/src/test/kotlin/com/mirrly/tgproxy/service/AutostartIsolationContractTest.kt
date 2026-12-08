package com.mirrly.tgproxy.service

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AutostartIsolationContractTest {

    private fun locateAppSource(relativePath: String): String {
        val candidates = listOf(
            File(relativePath),
            File("app/$relativePath"),
            File("../app/$relativePath")
        )
        val file = candidates.firstOrNull { it.exists() }
            ?: error("$relativePath not found in $candidates")
        return file.readText()
    }

    @Test
    fun masqueVpnServiceResetsActiveFlagOnStopAndGuardsNullIntentRestart() {
        val src = locateAppSource("src/main/java/com/mirrly/tgproxy/service/masque/MasqueVpnService.kt")
        assertTrue(
            "MasqueVpnService.stopVpnInternal must clear vpn_mode_enabled when stopped intentionally",
            src.contains("setVpnModeEnabled(false)")
        )
        assertTrue(
            "MasqueVpnService.onStartCommand must guard against null intent restart when VPN is inactive",
            src.contains("intent == null && !MirrlyApplication.instance.prefsManager.isVpnModeEnabled()")
        )
    }

    @Test
    fun mirrlyVpnServiceSynchronizesActiveFlagOnStartAndStop() {
        val src = locateAppSource("src/main/java/com/mirrly/tgproxy/service/MirrlyVpnService.kt")
        assertTrue(src.contains("setVpnModeEnabled(true)"))
        assertTrue(src.contains("setVpnModeEnabled(false)"))
        assertTrue(src.contains("ProxyResurrectionManager.cancelIfNoActiveServices(this)"))
    }

    @Test
    fun homeScreenAndBootReceiverUseIndependentAutostartPolicyWithoutVpnModeCoupling() {
        val homeSrc = locateAppSource("src/main/java/com/mirrly/tgproxy/ui/HomeScreen.kt")
        val launchStart = homeSrc.indexOf("LaunchedEffect(Unit)")
        val launchEnd = homeSrc.indexOf("val isSwitching by", launchStart)
        assertTrue(launchStart >= 0 && launchEnd > launchStart)
        val launchBlock = homeSrc.substring(launchStart, launchEnd)

        assertTrue(launchBlock.contains("AutostartPolicy.evaluateStartup("))
        assertTrue(launchBlock.contains("vpnAutostartEnabled = app.config.vpnAutostartOnBoot"))
        assertFalse(
            "HomeScreen autostart must not branch on HomeScreenTab.VPN or isVpnModeEnabled",
            launchBlock.contains("isVpnModeEnabled()") || launchBlock.contains("activeTab == HomeScreenTab.VPN")
        )

        val bootSrc = locateAppSource("src/main/java/com/mirrly/tgproxy/service/BootReceiver.kt")
        assertTrue(bootSrc.contains("AutostartPolicy.evaluateStartup("))
        assertTrue(bootSrc.contains("vpnAutostartEnabled = config.vpnAutostartOnBoot"))
        assertFalse(
            "BootReceiver must not branch proxy vs VPN via isVpnModeEnabled()",
            bootSrc.contains("isVpnModeEnabled()")
        )
    }
}

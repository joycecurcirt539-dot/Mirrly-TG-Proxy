package com.mirrly.tgproxy.service

import android.content.pm.PackageManager
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MirrlyBridgeSecurityTest {

    private fun locateManifest(): File {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
            File("../app/src/main/AndroidManifest.xml")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("AndroidManifest.xml not found in $candidates")
    }

    @Test
    fun bridgeReceiverRequiresSignaturePermissionInManifest() {
        val xml = locateManifest().readText()
        assertTrue(xml.contains("android:name=\"com.mirrly.tgproxy.permission.BRIDGE_CONTROL\""))
        assertTrue(xml.contains("android:protectionLevel=\"signature\""))

        val receiverStart = xml.indexOf("android:name=\".service.MirrlyBridgeReceiver\"")
        assertTrue("MirrlyBridgeReceiver declaration must exist", receiverStart >= 0)
        val tagStart = xml.lastIndexOf("<receiver", receiverStart)
        val tagEnd = xml.indexOf(">", receiverStart)
        val receiverOpenTag = xml.substring(tagStart, tagEnd + 1)

        assertTrue(
            "MirrlyBridgeReceiver must require BRIDGE_CONTROL signature permission",
            receiverOpenTag.contains("android:permission=\"com.mirrly.tgproxy.permission.BRIDGE_CONTROL\"")
        )
    }

    @Test
    fun trustedCallerUidAcceptsSameUidOrMatchingSignatureAndRejectsOthers() {
        assertTrue(
            MirrlyBridgeReceiver.isTrustedCallerUid(10100, 10100) { _, _ ->
                PackageManager.SIGNATURE_NO_MATCH
            }
        )
        assertTrue(
            MirrlyBridgeReceiver.isTrustedCallerUid(10100, 10200) { _, _ ->
                PackageManager.SIGNATURE_MATCH
            }
        )
        assertFalse(
            MirrlyBridgeReceiver.isTrustedCallerUid(10100, 10300) { _, _ ->
                PackageManager.SIGNATURE_NO_MATCH
            }
        )
        assertFalse(
            MirrlyBridgeReceiver.isTrustedCallerUid(10100, 10400) { _, _ ->
                throw SecurityException("Signature check denied")
            }
        )
    }
}

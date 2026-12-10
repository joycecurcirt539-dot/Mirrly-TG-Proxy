package com.mirrly.tgproxy.service

import com.mirrly.tgproxy.core.IpFamilyPreference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkDefaultsNoticePolicyTest {

    @Test
    fun freshInstallGetsOptimalDefaultsWithoutShowingNotice() {
        val eval = NetworkDefaultsNoticePolicy.evaluateStartup(
            hadPriorInstallation = false,
            existingNoticeState = NetworkDefaultsNoticePolicy.STATE_UNSET,
            v3AlreadyMigrated = false,
            hasExistingBackup = false,
            preResetSnapshot = NetworkDefaultsSnapshot.legacyPreV3Defaults()
        )

        assertEquals(NetworkDefaultsNoticePolicy.STATE_ACCEPTED, eval.nextNoticeState)
        assertTrue(eval.applyOptimalDefaults)
        assertNull(eval.saveBackupSnapshot)
    }

    @Test
    fun existingInstallResetsTargetDefaultsSavesSnapshotAndQueuesNotice() {
        val previous = NetworkDefaultsSnapshot(
            tlsRecordPaddingEnabled = true,
            flowsealPerDcEnabled = false,
            webSocketKeepAliveSeconds = 30,
            ipFamilyPreferenceName = IpFamilyPreference.IPV6_FIRST.name,
            adaptiveQoSEnabled = false,
            dialThrottlingEnabled = false,
            forceMobileModeEnabled = false,
            tlsSplitAllDomainsEnabled = true,
            wsHttpFallbackEnabled = false,
            socks5SafeMediaHandshakeEnabled = false,
            mediaCdnStripeEnabled = false
        )

        val eval = NetworkDefaultsNoticePolicy.evaluateStartup(
            hadPriorInstallation = true,
            existingNoticeState = NetworkDefaultsNoticePolicy.STATE_UNSET,
            v3AlreadyMigrated = false,
            hasExistingBackup = false,
            preResetSnapshot = previous
        )

        assertEquals(NetworkDefaultsNoticePolicy.STATE_PENDING, eval.nextNoticeState)
        assertTrue(eval.applyOptimalDefaults)
        assertEquals(previous, eval.saveBackupSnapshot)
    }

    @Test
    fun existingInstallWithPriorV3WithoutBackupQueuesNoticeWithLegacyFallbackSnapshot() {
        val eval = NetworkDefaultsNoticePolicy.evaluateStartup(
            hadPriorInstallation = true,
            existingNoticeState = NetworkDefaultsNoticePolicy.STATE_UNSET,
            v3AlreadyMigrated = true,
            hasExistingBackup = false,
            preResetSnapshot = NetworkDefaultsSnapshot.optimalDefaults()
        )

        assertEquals(NetworkDefaultsNoticePolicy.STATE_PENDING, eval.nextNoticeState)
        assertFalse(eval.applyOptimalDefaults)
        assertNotNull(eval.saveBackupSnapshot)
        assertEquals(NetworkDefaultsSnapshot.legacyPreV3Defaults(), eval.saveBackupSnapshot)
    }

    @Test
    fun resolvedOrPendingStateDoesNotReResetOrOverwriteBackup() {
        listOf(
            NetworkDefaultsNoticePolicy.STATE_PENDING,
            NetworkDefaultsNoticePolicy.STATE_ACCEPTED,
            NetworkDefaultsNoticePolicy.STATE_DECLINED
        ).forEach { state ->
            val eval = NetworkDefaultsNoticePolicy.evaluateStartup(
                hadPriorInstallation = true,
                existingNoticeState = state,
                v3AlreadyMigrated = true,
                hasExistingBackup = true,
                preResetSnapshot = NetworkDefaultsSnapshot.optimalDefaults()
            )
            assertEquals(state, eval.nextNoticeState)
            assertFalse(eval.applyOptimalDefaults)
            assertNull(eval.saveBackupSnapshot)
        }
    }

    @Test
    fun snapshotSerializeRoundTripPreservesCustomValues() {
        val original = NetworkDefaultsSnapshot(
            tlsRecordPaddingEnabled = false,
            flowsealPerDcEnabled = true,
            webSocketKeepAliveSeconds = 30,
            ipFamilyPreferenceName = IpFamilyPreference.IPV6_FIRST.name,
            adaptiveQoSEnabled = true,
            dialThrottlingEnabled = false,
            forceMobileModeEnabled = true,
            tlsSplitAllDomainsEnabled = false,
            wsHttpFallbackEnabled = true,
            socks5SafeMediaHandshakeEnabled = false,
            mediaCdnStripeEnabled = true
        )

        val restored = NetworkDefaultsSnapshot.deserialize(original.serialize())
        assertEquals(original, restored)
    }
}

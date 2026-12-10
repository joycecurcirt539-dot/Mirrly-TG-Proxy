package com.mirrly.tgproxy.service

import com.mirrly.tgproxy.core.IpFamilyPreference

/**
 * Pure snapshot and state-transition policy for the one-time network & media
 * defaults migration notice shown only to previously installed users.
 */
data class NetworkDefaultsSnapshot(
    val tlsRecordPaddingEnabled: Boolean = true,
    val flowsealPerDcEnabled: Boolean = false,
    val webSocketKeepAliveSeconds: Int = 60,
    val ipFamilyPreferenceName: String = IpFamilyPreference.IPV4_ONLY.name,
    val adaptiveQoSEnabled: Boolean = false,
    val dialThrottlingEnabled: Boolean = false,
    val forceMobileModeEnabled: Boolean = false,
    val tlsSplitAllDomainsEnabled: Boolean = false,
    val wsHttpFallbackEnabled: Boolean = false,
    val socks5SafeMediaHandshakeEnabled: Boolean = false,
    val mediaCdnStripeEnabled: Boolean = false
) {
    fun serialize(): String = buildString {
        append("tls_record_padding=").append(tlsRecordPaddingEnabled).append('\n')
        append("flowseal_per_dc=").append(flowsealPerDcEnabled).append('\n')
        append("ws_keepalive=").append(webSocketKeepAliveSeconds.coerceIn(15, 120)).append('\n')
        append("ip_family=").append(ipFamilyPreferenceName).append('\n')
        append("adaptive_qos=").append(adaptiveQoSEnabled).append('\n')
        append("dial_throttling=").append(dialThrottlingEnabled).append('\n')
        append("force_mobile=").append(forceMobileModeEnabled).append('\n')
        append("tls_split_all=").append(tlsSplitAllDomainsEnabled).append('\n')
        append("ws_http_fallback=").append(wsHttpFallbackEnabled).append('\n')
        append("socks5_safe_media=").append(socks5SafeMediaHandshakeEnabled).append('\n')
        append("media_cdn_stripe=").append(mediaCdnStripeEnabled)
    }

    companion object {
        fun legacyPreV3Defaults(): NetworkDefaultsSnapshot = NetworkDefaultsSnapshot()

        fun optimalDefaults(): NetworkDefaultsSnapshot = NetworkDefaultsSnapshot(
            tlsRecordPaddingEnabled = false,
            flowsealPerDcEnabled = true,
            webSocketKeepAliveSeconds = 60,
            ipFamilyPreferenceName = IpFamilyPreference.DUAL_STACK.name,
            adaptiveQoSEnabled = true,
            dialThrottlingEnabled = true,
            forceMobileModeEnabled = true,
            tlsSplitAllDomainsEnabled = true,
            wsHttpFallbackEnabled = true,
            socks5SafeMediaHandshakeEnabled = true,
            mediaCdnStripeEnabled = true
        )

        fun deserialize(raw: String?): NetworkDefaultsSnapshot {
            if (raw.isNullOrBlank()) return legacyPreV3Defaults()
            val map = HashMap<String, String>()
            raw.lineSequence().forEach { line ->
                val idx = line.indexOf('=')
                if (idx > 0) {
                    map[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                }
            }
            val defaults = legacyPreV3Defaults()
            val ipPref = map["ip_family"]
                ?.takeIf { candidate -> IpFamilyPreference.entries.any { it.name == candidate } }
                ?: defaults.ipFamilyPreferenceName
            return NetworkDefaultsSnapshot(
                tlsRecordPaddingEnabled = map["tls_record_padding"]?.toBooleanStrictOrNull()
                    ?: defaults.tlsRecordPaddingEnabled,
                flowsealPerDcEnabled = map["flowseal_per_dc"]?.toBooleanStrictOrNull()
                    ?: defaults.flowsealPerDcEnabled,
                webSocketKeepAliveSeconds = map["ws_keepalive"]?.toIntOrNull()?.coerceIn(15, 120)
                    ?: defaults.webSocketKeepAliveSeconds,
                ipFamilyPreferenceName = ipPref,
                adaptiveQoSEnabled = map["adaptive_qos"]?.toBooleanStrictOrNull()
                    ?: defaults.adaptiveQoSEnabled,
                dialThrottlingEnabled = map["dial_throttling"]?.toBooleanStrictOrNull()
                    ?: defaults.dialThrottlingEnabled,
                forceMobileModeEnabled = map["force_mobile"]?.toBooleanStrictOrNull()
                    ?: defaults.forceMobileModeEnabled,
                tlsSplitAllDomainsEnabled = map["tls_split_all"]?.toBooleanStrictOrNull()
                    ?: defaults.tlsSplitAllDomainsEnabled,
                wsHttpFallbackEnabled = map["ws_http_fallback"]?.toBooleanStrictOrNull()
                    ?: defaults.wsHttpFallbackEnabled,
                socks5SafeMediaHandshakeEnabled = map["socks5_safe_media"]?.toBooleanStrictOrNull()
                    ?: defaults.socks5SafeMediaHandshakeEnabled,
                mediaCdnStripeEnabled = map["media_cdn_stripe"]?.toBooleanStrictOrNull()
                    ?: defaults.mediaCdnStripeEnabled
            )
        }
    }
}

object NetworkDefaultsNoticePolicy {
    const val STATE_UNSET = ""
    const val STATE_PENDING = "pending"
    const val STATE_ACCEPTED = "accepted"
    const val STATE_DECLINED = "declined"

    data class StartupEvaluation(
        val nextNoticeState: String,
        val applyOptimalDefaults: Boolean,
        val saveBackupSnapshot: NetworkDefaultsSnapshot?
    )

    /**
     * Determines whether to reset target defaults, record a revert snapshot, and show
     * the migration notice on startup.
     *
     * - Brand-new installations receive optimal defaults immediately with no prompt.
     * - Prior installations receive optimal defaults once, backed up by [preResetSnapshot]
     *   (or legacy pre-v3 defaults if v3 migration ran earlier without a backup), with the
     *   notice queued in [STATE_PENDING].
     */
    fun evaluateStartup(
        hadPriorInstallation: Boolean,
        existingNoticeState: String,
        v3AlreadyMigrated: Boolean,
        hasExistingBackup: Boolean,
        preResetSnapshot: NetworkDefaultsSnapshot
    ): StartupEvaluation {
        if (existingNoticeState == STATE_PENDING ||
            existingNoticeState == STATE_ACCEPTED ||
            existingNoticeState == STATE_DECLINED
        ) {
            return StartupEvaluation(
                nextNoticeState = existingNoticeState,
                applyOptimalDefaults = false,
                saveBackupSnapshot = null
            )
        }

        if (!hadPriorInstallation) {
            return StartupEvaluation(
                nextNoticeState = STATE_ACCEPTED,
                applyOptimalDefaults = true,
                saveBackupSnapshot = null
            )
        }

        val backup = when {
            !v3AlreadyMigrated -> preResetSnapshot
            !hasExistingBackup -> NetworkDefaultsSnapshot.legacyPreV3Defaults()
            else -> null
        }

        return StartupEvaluation(
            nextNoticeState = STATE_PENDING,
            applyOptimalDefaults = !v3AlreadyMigrated,
            saveBackupSnapshot = backup
        )
    }
}

/*
 * Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
 * Copyright (c) 2025 Diniboy1123
 * Copyright (c) 2026 GeorgeXie2333
 * Adapted as an isolated native bridge for Mirrly TG Proxy.
 */

package com.mirrly.tgproxy.service.masque

import com.mirrly.tgproxy.ui.theme.VpnUiState
import org.json.JSONObject

data class MasqueIdentityInfo(
    val ok: Boolean,
    val identityJson: String? = null,
    val deviceId: String? = null,
    val ipv4: String? = null,
    val ipv6: String? = null,
    val entitlement: String? = null,
    val accountType: String? = null,
    val hasLicense: Boolean = false,
    val error: String? = null
)

data class MasqueEngineStatus(
    val phase: String = "disconnected",
    val transport: String? = null,
    val endpointFamily: String? = null,
    val ipv4Available: Boolean = false,
    val ipv6Available: Boolean = false,
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val reconnectCount: Int = 0,
    val activeDnsProvider: String? = null,
    val dnsLatencyMs: Int? = null,
    val activeGameDnsProvider: String? = null,
    val gameDnsLatencyMs: Int? = null,
    val smartDnsQueries: Long = 0L,
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    fun toUiState(): VpnUiState = when (phase) {
        "connected" -> VpnUiState.CONNECTED
        "connecting_h3", "connecting_h2", "reconnecting" -> VpnUiState.CONNECTING
        else -> VpnUiState.DISCONNECTED
    }
}

data class MasqueVpnStatus(
    val state: VpnUiState = VpnUiState.DISCONNECTED,
    val phase: String = "disconnected",
    val transport: String = "",
    val endpointFamily: String = "",
    val assignedIpv4: String = "",
    val assignedIpv6: String = "",
    val entitlement: String = "free",
    val txBytes: Long = 0L,
    val rxBytes: Long = 0L,
    val txRateBps: Long = 0L,
    val rxRateBps: Long = 0L,
    val uptimeMs: Long = 0L,
    val reconnectCount: Int = 0,
    val networkGeneration: Long = 0L,
    val activeDnsProvider: String = "",
    val dnsLatencyMs: Int? = null,
    val activeGameDnsProvider: String = "",
    val gameDnsLatencyMs: Int? = null,
    val smartDnsQueries: Long = 0L,
    val errorCode: String? = null,
    val errorMessage: String? = null
) {
    val isRunning: Boolean
        get() = state == VpnUiState.CONNECTED || state == VpnUiState.CONNECTING
}

interface MasqueServiceCallback {
    fun protectAndBindSocket(fd: Int, expectedGeneration: Long, requireVpnProtection: Boolean): Int
    fun getUnderlyingFamilyMask(): Int
    fun getUnderlyingNetworkGeneration(): Long
    fun resolveUnderlyingHost(host: String): Array<String>
    fun onIdentityRefreshed(portableJsonBytes: ByteArray): Boolean
}

object MasqueNativeEngine {
    const val START_OK = 0
    const val START_ALREADY_RUNNING = 1
    const val START_INVALID_IDENTITY = 2
    const val START_INVALID_CONFIG = 3
    const val START_TUN_FAILURE = 4
    const val START_TRANSPORT_FAILURE = 5
    const val START_PLATFORM_FAILURE = 6

    const val FAMILY_MASK_IPV4 = 1
    const val FAMILY_MASK_IPV6 = 2
    const val FAMILY_MASK_AUTHORITATIVE = 4

    const val BIND_BOUND = 0
    const val BIND_STALE = 1
    const val BIND_REJECTED = 2

    init {
        System.loadLibrary("masquevpn")
    }

    @JvmStatic
    external fun nativeRegisterFree(deviceName: String): String

    @JvmStatic
    external fun nativeBindLicense(
        identityJson: String,
        licenseKey: String,
        deviceName: String
    ): String

    @JvmStatic
    external fun nativeUnbindLicense(identityJson: String, deviceName: String): String

    @JvmStatic
    external fun nativeInspectIdentity(identityJson: String): String

    @JvmStatic
    external fun nativeStartSession(
        identityJson: String,
        configJson: String,
        tunFd: Int,
        serviceCallback: Any
    ): Int

    @JvmStatic
    external fun nativeAttachTun(tunFd: Int): Int

    @JvmStatic
    external fun nativeStopSession()

    @JvmStatic
    external fun nativeNotifyNetworkChanged(generation: Long)

    @JvmStatic
    external fun nativeRequestRecovery()

    @JvmStatic
    external fun nativeGetStatusJson(): String

    fun registerFree(deviceName: String): MasqueIdentityInfo =
        parseIdentityResponse(nativeRegisterFree(deviceName))

    fun bindLicense(
        identityJson: String,
        licenseKey: String,
        deviceName: String
    ): MasqueIdentityInfo =
        parseIdentityResponse(nativeBindLicense(identityJson, licenseKey, deviceName))

    fun unbindLicense(identityJson: String, deviceName: String): MasqueIdentityInfo =
        parseIdentityResponse(nativeUnbindLicense(identityJson, deviceName))

    fun inspectIdentity(identityJson: String): MasqueIdentityInfo =
        parseIdentityResponse(nativeInspectIdentity(identityJson))

    fun getStatus(): MasqueEngineStatus {
        return try {
            val raw = nativeGetStatusJson()
            val obj = JSONObject(raw)
            MasqueEngineStatus(
                phase = obj.optString("phase", "disconnected"),
                transport = obj.optString("transport").takeIf { it.isNotBlank() && it != "null" },
                endpointFamily = obj.optString("endpointFamily").takeIf { it.isNotBlank() && it != "null" },
                ipv4Available = obj.optBoolean("ipv4Available", false),
                ipv6Available = obj.optBoolean("ipv6Available", false),
                txBytes = obj.optLong("txBytes", 0L),
                rxBytes = obj.optLong("rxBytes", 0L),
                reconnectCount = obj.optInt("reconnectCount", 0),
                activeDnsProvider = obj.optString("activeDnsProvider").takeIf { it.isNotBlank() && it != "null" },
                dnsLatencyMs = if (obj.has("dnsLatencyMs") && !obj.isNull("dnsLatencyMs")) obj.optInt("dnsLatencyMs") else null,
                activeGameDnsProvider = obj.optString("activeGameDnsProvider").takeIf { it.isNotBlank() && it != "null" },
                gameDnsLatencyMs = if (obj.has("gameDnsLatencyMs") && !obj.isNull("gameDnsLatencyMs")) obj.optInt("gameDnsLatencyMs") else null,
                smartDnsQueries = obj.optLong("smartDnsQueries", 0L),
                errorCode = obj.optString("errorCode").takeIf { it.isNotBlank() && it != "null" },
                errorMessage = obj.optString("errorMessage").takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (_: Throwable) {
            MasqueEngineStatus()
        }
    }

    private fun parseIdentityResponse(raw: String): MasqueIdentityInfo {
        return try {
            val obj = JSONObject(raw)
            MasqueIdentityInfo(
                ok = obj.optBoolean("ok", false),
                identityJson = obj.optString("identityJson").takeIf { it.isNotBlank() && it != "null" },
                deviceId = obj.optString("deviceId").takeIf { it.isNotBlank() && it != "null" },
                ipv4 = obj.optString("ipv4").takeIf { it.isNotBlank() && it != "null" },
                ipv6 = obj.optString("ipv6").takeIf { it.isNotBlank() && it != "null" },
                entitlement = obj.optString("entitlement").takeIf { it.isNotBlank() && it != "null" },
                accountType = obj.optString("accountType").takeIf { it.isNotBlank() && it != "null" },
                hasLicense = obj.optBoolean("hasLicense", false),
                error = obj.optString("error").takeIf { it.isNotBlank() && it != "null" }
            )
        } catch (t: Throwable) {
            MasqueIdentityInfo(ok = false, error = t.message ?: "invalid identity response")
        }
    }
}

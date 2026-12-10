/*
 * Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
 * Copyright (c) 2025 Diniboy1123
 * Copyright (c) 2026 GeorgeXie2333
 * Adapted as an isolated foreground VpnService for Mirrly TG Proxy.
 */

package com.mirrly.tgproxy.service.masque

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.IpPrefix
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.AppLogger
import com.mirrly.tgproxy.service.ProxyResurrectionManager
import com.mirrly.tgproxy.ui.MainActivity
import com.mirrly.tgproxy.ui.theme.VpnUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

class MasqueVpnService : VpnService(), MasqueServiceCallback {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val destroyed = AtomicBoolean(false)
    private val startingOrStoppingLock = Any()

    @Volatile
    private var isForegroundPromoted: Boolean = false

    private var startJob: Job? = null
    private var monitorJob: Job? = null
    private var tunInterface: ParcelFileDescriptor? = null
    private var physicalMonitor: MasquePhysicalNetworkMonitor? = null

    @Volatile
    private var sessionStartElapsedMs: Long = 0L

    @Volatile
    private var activeEntitlement: String = "free"

    @Volatile
    private var activeIpv4: String = ""

    @Volatile
    private var activeIpv6: String = ""

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        physicalMonitor = MasquePhysicalNetworkMonitor(cm) { gen ->
            MasqueNativeEngine.nativeNotifyNetworkChanged(gen)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        val startedAsForeground = intent?.getBooleanExtra(EXTRA_STARTED_AS_FOREGROUND, false) == true
        val requiresForeground = action == ACTION_START || action == ACTION_RESTART || action == SERVICE_INTERFACE || startedAsForeground
        if (requiresForeground && !startForegroundCompat(buildNotification(VpnUiState.CONNECTING, ""))) {
            AppLogger.e(TAG, "MasqueVpnService failed to promote to foreground for $action; stopping")
            MirrlyApplication.instance.prefsManager.setVpnModeEnabled(false)
            setUiState(VpnUiState.DISCONNECTED)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent == null && !MirrlyApplication.instance.prefsManager.isVpnModeEnabled()) {
            AppLogger.w(TAG, "MASQUE service restarted with null intent while VPN was inactive; stopping")
            stopForegroundSafely()
            stopSelf()
            return START_NOT_STICKY
        }
        when (action) {
            ACTION_STOP -> {
                stopVpnInternal()
                return START_NOT_STICKY
            }
            ACTION_RESTART -> {
                restartVpnInternal()
                return START_STICKY
            }
            ACTION_START, SERVICE_INTERFACE -> {
                startVpnInternal()
                return START_STICKY
            }
            else -> {
                AppLogger.w(TAG, "Unknown MASQUE action: $action")
                if (startedAsForeground) {
                    stopForegroundSafely()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onRevoke() {
        AppLogger.w(TAG, "System revoked MASQUE VPN permission")
        stopVpnInternal()
        super.onRevoke()
    }

    override fun onDestroy() {
        destroyed.set(true)
        isForegroundPromoted = false
        stopVpnInternal(stoppingService = true)
        physicalMonitor?.stop()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startVpnInternal() {
        synchronized(startingOrStoppingLock) {
            if (_vpnState.value == VpnUiState.CONNECTED || _vpnState.value == VpnUiState.CONNECTING) {
                return
            }
            isRunning = true
            MirrlyApplication.instance.prefsManager.setVpnModeEnabled(true)
            setUiState(VpnUiState.CONNECTING)
            startForegroundCompat(buildNotification(VpnUiState.CONNECTING, ""))

            startJob?.cancel()
            startJob = serviceScope.launch {
                runStartSequence()
            }
        }
    }

    private fun restartVpnInternal() {
        synchronized(startingOrStoppingLock) {
            startJob?.cancel()
            monitorJob?.cancel()
            MasqueNativeEngine.nativeStopSession()
            closeTunQuietly()

            isRunning = true
            setUiState(VpnUiState.CONNECTING)
            startForegroundCompat(buildNotification(VpnUiState.CONNECTING, ""))

            startJob = serviceScope.launch {
                delay(180)
                runStartSequence()
            }
        }
    }

    private suspend fun runStartSequence() {
        try {
            android.util.Log.i(TAG, "runStartSequence: starting MASQUE VPN sequence")
            val prefs = MasquePreferences.getInstance(this)
            val monitor = physicalMonitor
            monitor?.start()

            // 1. Load or auto-enroll Consumer WARP MASQUE P-256 identity
            var identityJson = MasqueIdentityStore.loadIdentityJson(this)
            var info = identityJson?.let { MasqueNativeEngine.inspectIdentity(it) }
            if (identityJson == null || info?.ok != true) {
                android.util.Log.i(TAG, "No saved MASQUE identity found; enrolling Free P-256 device...")
                AppLogger.i(TAG, "No saved MASQUE identity found; enrolling Free P-256 device...")
                val reg = MasqueNativeEngine.registerFree("${Build.MANUFACTURER} ${Build.MODEL}")
                android.util.Log.i(TAG, "Registration result: ok=${reg.ok}, deviceId=${reg.deviceId}, err=${reg.error}")
                if (!reg.ok || reg.identityJson.isNullOrBlank()) {
                    failAndStop("REG_FAILED", reg.error ?: "WARP MASQUE registration failed")
                    return
                }
                identityJson = reg.identityJson
                info = reg
                if (!MasqueIdentityStore.saveIdentityJson(this, identityJson)) {
                    AppLogger.w(TAG, "Keystore persist warning; proceeding with active identity")
                }
            } else {
                android.util.Log.i(TAG, "Loaded existing MASQUE identity: deviceId=${info.deviceId}, entitlement=${info.entitlement}")
            }

            val ipv4 = info.ipv4 ?: "172.16.0.2"
            val ipv6 = info.ipv6 ?: "2606:4700:110:8000::2"
            activeIpv4 = ipv4
            activeIpv6 = ipv6
            activeEntitlement = info.entitlement ?: "free"
            android.util.Log.i(TAG, "Assigned IPs: v4=$ipv4, v6=$ipv6, entitlement=$activeEntitlement")

            // 2. Establish Android VpnService TUN + Per-App Split Tunneling + LAN Exclusion
            val established = establishTunInterface(prefs, ipv4, ipv6, monitor)
            if (established == null) {
                failAndStop("TUN_ESTABLISH_FAILED", "Failed to establish Android VPN TUN interface")
                return
            }
            tunInterface = established
            android.util.Log.i(TAG, "TUN interface established successfully: fd=${established.fd}")

            // 3. Start native pure-L3 MASQUE runtime (H3 QUIC with H2 fallback)
            val configJson = prefs.buildEngineConfigJson()
            android.util.Log.i(TAG, "Starting native session with config: $configJson")
            val startCode = MasqueNativeEngine.nativeStartSession(
                identityJson = identityJson,
                configJson = configJson,
                tunFd = established.fd,
                serviceCallback = this@MasqueVpnService
            )
            android.util.Log.i(TAG, "nativeStartSession returned startCode=$startCode")
            if (startCode != MasqueNativeEngine.START_OK) {
                val engineStatus = MasqueNativeEngine.getStatus()
                val errMsg = engineStatus.errorMessage ?: "MASQUE start failed (code=$startCode)"
                val errCode = engineStatus.errorCode ?: "START_CODE_$startCode"
                failAndStop(errCode, errMsg)
                return
            }

            sessionStartElapsedMs = System.currentTimeMillis()
            startTelemetryMonitor()
        } catch (t: Throwable) {
            if (t !is kotlinx.coroutines.CancellationException) {
                android.util.Log.e(TAG, "MASQUE startup error: ${t.message}", t)
                AppLogger.e(TAG, "MASQUE startup error: ${t.message}")
                failAndStop("STARTUP_EXCEPTION", t.message ?: "Unexpected MASQUE error")
            }
        }
    }

    private fun establishTunInterface(
        prefs: MasquePreferences,
        ipv4: String,
        ipv6: String,
        monitor: MasquePhysicalNetworkMonitor?
    ): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession("Mirrly MASQUE VPN")
            .setMtu(prefs.getMtu())
            .setBlocking(false)

        val underlying = monitor?.currentUnderlyingNetwork()
        if (underlying != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                builder.setUnderlyingNetworks(arrayOf(underlying))
            } catch (t: Throwable) {
                android.util.Log.w(TAG, "builder.setUnderlyingNetworks failed: ${t.message}")
            }
        }

        builder.addAddress(InetAddress.getByName(ipv4), 32)
        builder.addAddress(InetAddress.getByName(ipv6), 128)

        if (prefs.getDnsMode() == MasquePreferences.DNS_MODE_STANDARD) {
            // Cloudflare Tunnel DNS (passes natively through CONNECT-IP L3 tunnel)
            builder.addDnsServer(InetAddress.getByName("1.1.1.1"))
            builder.addDnsServer(InetAddress.getByName("1.0.0.1"))
            builder.addDnsServer(InetAddress.getByName("2606:4700:4700::1111"))
            builder.addDnsServer(InetAddress.getByName("2606:4700:4700::1001"))
        } else {
            // Virtual RFC 5737 / RFC 3849 DNS intercepted in-engine by Smart AI-DNS
            // so Android Opportunistic Private DNS does not bypass port 53 via 1.1.1.1:853.
            val virtualV4 = InetAddress.getByName("192.0.2.3")
            val virtualV6 = InetAddress.getByName("2001:db8:1111::3")
            builder.addDnsServer(virtualV4)
            builder.addDnsServer(virtualV6)
            builder.addRoute(virtualV4, 32)
            builder.addRoute(virtualV6, 128)
        }

        val routePlan = MasqueRoutePlanner.plan(
            includeIpv4 = true,
            includeIpv6 = true,
            allowLan = prefs.isAllowLanEnabled(),
            supportsRouteExclusion = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
        )
        routePlan.included.forEach { block ->
            builder.addRoute(block.address, block.prefixLength)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            routePlan.excluded.forEach { block ->
                try {
                    builder.excludeRoute(IpPrefix(block.address, block.prefixLength))
                } catch (e: Throwable) {
                    android.util.Log.w(TAG, "excludeRoute ignored: ${block.address}/${block.prefixLength}: ${e.message}")
                }
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
        }

        // Per-App Split Tunneling
        val splitEnabled = prefs.isSplitTunnelEnabled()
        val packages = prefs.getSplitTunnelPackages()
        if (splitEnabled) {
            val isAllowlist = prefs.isSplitTunnelAllowlist()
            if (isAllowlist) {
                var allowedCount = 0
                for (pkg in packages) {
                    if (pkg == packageName) continue
                    try {
                        packageManager.getApplicationInfo(pkg, 0)
                        builder.addAllowedApplication(pkg)
                        allowedCount++
                    } catch (_: PackageManager.NameNotFoundException) {
                    }
                }
                if (allowedCount == 0) {
                    AppLogger.w(TAG, "Allowlist split tunnel has 0 installed packages; aborting empty allowlist")
                    return null
                }
            } else {
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                }
                for (pkg in packages) {
                    if (pkg == packageName) continue
                    try {
                        packageManager.getApplicationInfo(pkg, 0)
                        builder.addDisallowedApplication(pkg)
                    } catch (_: PackageManager.NameNotFoundException) {
                    }
                }
            }
        } else {
            try {
                builder.addDisallowedApplication(packageName)
            } catch (_: PackageManager.NameNotFoundException) {
            }
        }

        return try {
            builder.establish()
        } catch (t: Throwable) {
            AppLogger.e(TAG, "VpnService.Builder.establish() failed: ${t.message}")
            null
        }
    }

    private fun startTelemetryMonitor() {
        monitorJob?.cancel()
        monitorJob = serviceScope.launch {
            var prevTx = 0L
            var prevRx = 0L
            var prevTimeMs = System.currentTimeMillis()
            var lastNotifTimeMs = 0L
            var lastUiState: VpnUiState? = null
            var lastTransport = ""

            while (isActive && !destroyed.get()) {
                val engine = MasqueNativeEngine.getStatus()
                val now = System.currentTimeMillis()
                val dtMs = (now - prevTimeMs).coerceAtLeast(100L)
                val txRate = ((engine.txBytes - prevTx).coerceAtLeast(0L) * 1000L) / dtMs
                val rxRate = ((engine.rxBytes - prevRx).coerceAtLeast(0L) * 1000L) / dtMs
                prevTx = engine.txBytes
                prevRx = engine.rxBytes
                prevTimeMs = now

                if (engine.phase == "error" || (engine.phase == "disconnected" && sessionStartElapsedMs > 0L && now - sessionStartElapsedMs > 2500L)) {
                    failAndStop(
                        engine.errorCode ?: "SESSION_ENDED",
                        engine.errorMessage ?: "MASQUE tunnel disconnected"
                    )
                    break
                }

                val uiState = engine.toUiState()
                val transportLabel = when (engine.transport) {
                    "http3" -> "HTTP/3 QUIC"
                    "http2" -> "HTTP/2 TLS"
                    else -> ""
                }
                val familyLabel = when (engine.endpointFamily) {
                    "ipv6" -> "IPv6"
                    "ipv4" -> "IPv4"
                    else -> ""
                }
                val uptime = if (uiState == VpnUiState.CONNECTED && sessionStartElapsedMs > 0L) {
                    now - sessionStartElapsedMs
                } else {
                    0L
                }

                setUiState(uiState)
                _vpnStatus.value = MasqueVpnStatus(
                    state = uiState,
                    phase = engine.phase,
                    transport = transportLabel,
                    endpointFamily = familyLabel,
                    assignedIpv4 = activeIpv4,
                    assignedIpv6 = activeIpv6,
                    entitlement = activeEntitlement,
                    txBytes = engine.txBytes,
                    rxBytes = engine.rxBytes,
                    txRateBps = txRate,
                    rxRateBps = rxRate,
                    uptimeMs = uptime,
                    reconnectCount = engine.reconnectCount,
                    networkGeneration = physicalMonitor?.currentGeneration() ?: 0L,
                    activeDnsProvider = engine.activeDnsProvider ?: "",
                    dnsLatencyMs = engine.dnsLatencyMs,
                    activeGameDnsProvider = engine.activeGameDnsProvider ?: "",
                    gameDnsLatencyMs = engine.gameDnsLatencyMs,
                    smartDnsQueries = engine.smartDnsQueries,
                    errorCode = engine.errorCode,
                    errorMessage = engine.errorMessage
                )

                if (uiState != lastUiState || transportLabel != lastTransport || now - lastNotifTimeMs >= 2000L) {
                    updateNotification(buildNotification(uiState, transportLabel))
                    lastUiState = uiState
                    lastTransport = transportLabel
                    lastNotifTimeMs = now
                }

                delay(500L)
            }
        }
    }

    private fun failAndStop(code: String, message: String) {
        AppLogger.e(TAG, "MASQUE VPN failure [$code]: $message")
        _vpnStatus.value = _vpnStatus.value.copy(
            state = VpnUiState.DISCONNECTED,
            phase = "error",
            errorCode = code,
            errorMessage = message
        )
        stopVpnInternal()
    }

    private fun stopVpnInternal(stoppingService: Boolean = false) {
        synchronized(startingOrStoppingLock) {
            startJob?.cancel()
            startJob = null
            monitorJob?.cancel()
            monitorJob = null

            MasqueNativeEngine.nativeStopSession()
            closeTunQuietly()
            physicalMonitor?.stop()

            isRunning = false
            sessionStartElapsedMs = 0L
            if (!stoppingService) {
                MirrlyApplication.instance.prefsManager.setVpnModeEnabled(false)
                ProxyResurrectionManager.cancelIfNoActiveServices(this)
            }
            setUiState(VpnUiState.DISCONNECTED)
            val prevErr = _vpnStatus.value.let {
                if (it.phase == "error") it.errorCode to it.errorMessage else null to null
            }
            _vpnStatus.value = MasqueVpnStatus(
                state = VpnUiState.DISCONNECTED,
                phase = if (prevErr.first != null) "error" else "disconnected",
                errorCode = prevErr.first,
                errorMessage = prevErr.second
            )

            if (!stoppingService) {
                stopForegroundSafely()
                stopSelf()
            }
        }
    }

    private fun closeTunQuietly() {
        try {
            tunInterface?.close()
        } catch (_: Throwable) {
        } finally {
            tunInterface = null
        }
    }

    // ── JNI Callbacks from libmasquevpn.so ──

    override fun protectAndBindSocket(
        fd: Int,
        expectedGeneration: Long,
        requireVpnProtection: Boolean
    ): Int {
        val monitor = physicalMonitor ?: return MasqueNativeEngine.BIND_REJECTED
        return MasqueSocketBinder.bind(
            descriptor = fd,
            expectedGeneration = expectedGeneration,
            requireVpnProtection = requireVpnProtection,
            destroyed = { destroyed.get() },
            monitor = monitor,
            protect = { socketFd -> protect(socketFd) }
        )
    }

    override fun getUnderlyingFamilyMask(): Int =
        physicalMonitor?.familyMask() ?: 0

    override fun getUnderlyingNetworkGeneration(): Long =
        physicalMonitor?.currentGeneration() ?: 0L

    override fun resolveUnderlyingHost(host: String): Array<String> =
        physicalMonitor?.resolveHost(host) ?: emptyArray()

    override fun onIdentityRefreshed(portableJsonBytes: ByteArray): Boolean =
        MasqueIdentityStore.saveIdentityBytes(this, portableJsonBytes)

    // ── Notifications ──

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.masque_vpn_notif_channel),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    startForeground(
                        NOTIF_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED or ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } catch (sec: SecurityException) {
                    AppLogger.w(TAG, "SYSTEM_EXEMPTED FGS fallback to SPECIAL_USE: ${sec.message}")
                    startForeground(
                        NOTIF_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } catch (ise: IllegalStateException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        ise is android.app.ForegroundServiceStartNotAllowedException
                    ) {
                        throw ise
                    }
                    AppLogger.w(TAG, "SYSTEM_EXEMPTED FGS IllegalState fallback to SPECIAL_USE: ${ise.message}")
                    startForeground(
                        NOTIF_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                }
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
            isForegroundPromoted = true
            true
        } catch (t: Throwable) {
            AppLogger.e(TAG, "startForeground failed: ${t.message}")
            false
        }
    }

    private fun stopForegroundSafely() {
        if (!isForegroundPromoted) return
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            AppLogger.w(TAG, "stopForeground failed: ${t.message}")
        } finally {
            isForegroundPromoted = false
        }
    }

    private fun updateNotification(notification: Notification) {
        try {
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(NOTIF_ID, notification)
        } catch (_: Throwable) {
        }
    }

    private fun buildNotification(state: VpnUiState, transportLabel: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPi = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = Intent(this, MasqueVpnService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            1,
            stopIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val title = getString(R.string.masque_vpn_notif_title)
        val text = when (state) {
            VpnUiState.CONNECTED -> {
                if (transportLabel.isNotBlank()) {
                    getString(R.string.masque_vpn_notif_connected_transport, transportLabel)
                } else {
                    getString(R.string.masque_vpn_notif_connected)
                }
            }
            VpnUiState.CONNECTING -> getString(R.string.masque_vpn_notif_connecting)
            else -> getString(R.string.masque_vpn_notif_disconnected)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_qs_warp_active)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(contentPi)
            .addAction(0, getString(R.string.masque_vpn_notif_stop), stopPi)
            .build()
    }

    private fun setUiState(state: VpnUiState) {
        _vpnState.value = state
    }

    companion object {
        private const val TAG = "MasqueVpnService"
        private const val CHANNEL_ID = "mirrly_masque_vpn_channel"
        private const val NOTIF_ID = 4109

        const val ACTION_START = "com.mirrly.tgproxy.masque.START"
        const val ACTION_STOP = "com.mirrly.tgproxy.masque.STOP"
        const val ACTION_RESTART = "com.mirrly.tgproxy.masque.RESTART"
        private const val EXTRA_STARTED_AS_FOREGROUND = "mirrly_masque_started_as_foreground"

        @Volatile
        var isRunning: Boolean = false
            private set

        private val _vpnState = MutableStateFlow(VpnUiState.DISCONNECTED)
        val vpnState: StateFlow<VpnUiState> = _vpnState.asStateFlow()

        private val _vpnStatus = MutableStateFlow(MasqueVpnStatus())
        val vpnStatus: StateFlow<MasqueVpnStatus> = _vpnStatus.asStateFlow()

        fun prepare(context: Context): Intent? = VpnService.prepare(context)

        fun start(context: Context) {
            val useFgs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            val intent = Intent(context, MasqueVpnService::class.java).apply {
                action = ACTION_START
                if (useFgs) putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
            }
            try {
                if (useFgs) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                AppLogger.e(TAG, "Failed to start MasqueVpnService: ${e.message}")
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, MasqueVpnService::class.java).apply {
                action = ACTION_STOP
            }
            try {
                context.startService(intent)
            } catch (e: Exception) {
                AppLogger.w(TAG, "Failed to stop MasqueVpnService: ${e.message}")
            }
        }

        fun restart(context: Context) {
            if (!isRunning && _vpnState.value == VpnUiState.DISCONNECTED) {
                AppLogger.d(TAG, "Skipping MasqueVpnService.restart(): service is not active")
                return
            }
            val useFgs = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
            val intent = Intent(context, MasqueVpnService::class.java).apply {
                action = ACTION_RESTART
                if (useFgs) putExtra(EXTRA_STARTED_AS_FOREGROUND, true)
            }
            try {
                if (useFgs) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (e: Exception) {
                AppLogger.e(TAG, "Failed to restart MasqueVpnService: ${e.message}")
            }
        }
    }
}

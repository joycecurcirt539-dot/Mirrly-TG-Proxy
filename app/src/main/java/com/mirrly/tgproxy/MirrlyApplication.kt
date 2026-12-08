/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */

package com.mirrly.tgproxy

import android.app.Application
import com.mirrly.tgproxy.core.LocalProxyServer
import com.mirrly.tgproxy.core.ProxyConfig
import com.mirrly.tgproxy.service.PreferencesManager
import com.mirrly.tgproxy.service.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MirrlyApplication : Application() {

    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var prefsManager: PreferencesManager
        private set

    lateinit var warpProfileManager: com.mirrly.tgproxy.service.WarpProfileManager
        private set

    lateinit var config: ProxyConfig
        private set

    lateinit var proxyServer: LocalProxyServer
        private set

    override fun onCreate() {
        super.onCreate()
        instance = this
        com.mirrly.tgproxy.core.AppLogger.platformLogSink = { level, tag, msg ->
            when (level) {
                com.mirrly.tgproxy.core.LogLevel.DEBUG -> android.util.Log.d(tag, msg)
                com.mirrly.tgproxy.core.LogLevel.INFO -> android.util.Log.i(tag, msg)
                com.mirrly.tgproxy.core.LogLevel.WARN -> android.util.Log.w(tag, msg)
                com.mirrly.tgproxy.core.LogLevel.ERROR -> android.util.Log.e(tag, msg)
            }
        }
        com.mirrly.tgproxy.service.crash.CrashReportManager.init(this)
        prefsManager = PreferencesManager(this)
        prefsManager.syncLogSettingsToAppLogger()
        com.mirrly.tgproxy.service.AppIconManager.syncOnStartup(this, prefsManager)
        warpProfileManager = com.mirrly.tgproxy.service.WarpProfileManager.getInstance(this)
        com.mirrly.tgproxy.util.LocaleHelper.applyLocale(this, prefsManager.getAppLanguage())
        com.mirrly.tgproxy.service.SessionHistoryManager.init(this)
        com.mirrly.tgproxy.service.WorkerRequestTracker.init(this)
        config = prefsManager.loadConfig()
        proxyServer = LocalProxyServer(config)
        proxyServer.stats.externalByteProvider = {
            val uid = android.os.Process.myUid()
            val rx = android.net.TrafficStats.getUidRxBytes(uid)
            val tx = android.net.TrafficStats.getUidTxBytes(uid)
            Pair(
                if (rx != android.net.TrafficStats.UNSUPPORTED.toLong() && rx > 0) rx else 0L,
                if (tx != android.net.TrafficStats.UNSUPPORTED.toLong() && tx > 0) tx else 0L
            )
        }
        proxyServer.stats.onTotalWsConnectionsChanged = { wsTotal ->
            com.mirrly.tgproxy.service.WorkerRequestTracker.syncNativeConnectionsTotal(wsTotal)
        }
        UpdateManager.onAppInit(this)
        com.mirrly.tgproxy.service.WorkerFailoverManager.init()
        com.mirrly.tgproxy.service.ScheduleManager.syncSchedule(this)

        proxyServer.pingEngine.onProbeCompleted = { probe, target ->
            val snapshot = proxyServer.pingEngine.currentSnapshot
            val generation = proxyServer.currentProfileGeneration.get()
            val observedAtMs = System.nanoTime() / 1_000_000L
            val isWorkerActive = (proxyServer.config.isSocks5Mode &&
                proxyServer.config.socks5UplinkMode == com.mirrly.tgproxy.core.ProxyConfig.SOCKS5_UPLINK_WORKER) ||
                (proxyServer.config.proxyMode == com.mirrly.tgproxy.core.ProxyMode.MTPROTO && proxyServer.config.useWorkerMtproto)
            if (isWorkerActive) {
                applicationScope.launch {
                    com.mirrly.tgproxy.service.WorkerFailoverManager.handleActiveWorkerProbe(
                        probe, target, snapshot, generation, observedAtMs
                    )
                }
            }
        }
    }

    fun saveConfig() {
        prefsManager.saveConfig(config)
    }

    companion object {
        lateinit var instance: MirrlyApplication
            private set
    }
}

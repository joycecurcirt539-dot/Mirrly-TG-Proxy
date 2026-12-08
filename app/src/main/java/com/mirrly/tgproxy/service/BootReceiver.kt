package com.mirrly.tgproxy.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.core.AppLogger
import com.mirrly.tgproxy.core.AutostartPolicy
import com.mirrly.tgproxy.core.ProxyMode
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.service.masque.VpnEngineBridge

class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == "android.intent.action.QUICKBOOT_POWERON" ||
            action == "com.htc.intent.action.QUICKBOOT_POWERON" ||
            action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        ) {
            AppLogger.i("BootReceiver", "System boot intent received: $action")

            if (action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                UpdateManager.onAppInit(context)
            }

            val prefsManager = PreferencesManager(context)
            val config = prefsManager.loadConfig()

            // Clear stale active flags after device reboot when corresponding autostart is disabled
            if (action != Intent.ACTION_MY_PACKAGE_REPLACED) {
                if (!config.autostartOnBoot) {
                    prefsManager.setProxyActive(false)
                }
                if (!config.vpnAutostartOnBoot) {
                    prefsManager.setVpnModeEnabled(false)
                }
            } else if (!config.vpnAutostartOnBoot) {
                prefsManager.setVpnModeEnabled(false)
            }

            // Восстановление будильников расписания после перезагрузки
            ScheduleManager.syncSchedule(context)

            val isSocks5WorkerMissing = config.isSocks5WorkerMissing(
                prefsManager.getActiveWorker(ProxyMode.SOCKS5).domain
            )
            val vpnPrep = if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
                MasqueVpnService.prepare(context)
            } else {
                MirrlyVpnService.prepare(context)
            }

            val plan = AutostartPolicy.evaluateStartup(
                proxyAutostartEnabled = config.autostartOnBoot,
                vpnAutostartEnabled = config.vpnAutostartOnBoot,
                isProxyRunning = false,
                isVpnRunning = false,
                isSocks5WorkerMissing = isSocks5WorkerMissing,
                hasVpnPermission = (vpnPrep == null)
            )

            if (plan.socks5WorkerMissing) {
                AppLogger.w("BootReceiver", "Автозапуск прокси при загрузке пропущен: в режиме SOCKS5 отсутствует персональный воркер")
            } else if (plan.startProxy) {
                AppLogger.i("BootReceiver", "Автозапуск при загрузке: запуск службы прокси...")
                val serviceIntent = Intent(context, ProxyForegroundService::class.java).apply {
                    this.action = ProxyForegroundService.ACTION_START
                }
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startForegroundService(serviceIntent)
                    } else {
                        context.startService(serviceIntent)
                    }
                } catch (e: Exception) {
                    AppLogger.e("BootReceiver", "Сбой автозапуска службы прокси при загрузке: ${e.message}")
                }
            } else {
                AppLogger.i("BootReceiver", "Autostart on boot is disabled")
            }

            if (plan.startVpn) {
                AppLogger.i("BootReceiver", "Автозапуск VPN при загрузке: запуск системного VPN...")
                if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
                    MasqueVpnService.start(context)
                } else {
                    val app = MirrlyApplication.instance
                    if (app.warpProfileManager.getAllProfiles().isEmpty()) {
                        app.warpProfileManager.ensureDefaultProfile()
                    }
                    MirrlyVpnService.start(context)
                }
            } else if (plan.vpnPermissionMissing) {
                AppLogger.w("BootReceiver", "Автозапуск VPN при загрузке пропущен: требуется подтверждение разрешений системы")
            } else if (!config.vpnAutostartOnBoot) {
                AppLogger.i("BootReceiver", "VPN autostart on boot is disabled")
            }
        }
    }
}

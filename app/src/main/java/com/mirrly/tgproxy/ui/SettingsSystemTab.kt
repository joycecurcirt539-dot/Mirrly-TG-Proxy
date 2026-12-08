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

package com.mirrly.tgproxy.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.OemAutostartHelper
import com.mirrly.tgproxy.service.ProxyForegroundService
import com.mirrly.tgproxy.service.ProxyResurrectionManager
import com.mirrly.tgproxy.service.ScheduleManager
import com.mirrly.tgproxy.service.SleepTimerState
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress
import com.mirrly.tgproxy.ui.theme.staggeredEntrance

@Composable
fun SettingsSystemTab(
    autostart: Boolean,
    onAutostartChange: (Boolean) -> Unit,
    vpnAutostart: Boolean,
    onVpnAutostartChange: (Boolean) -> Unit,
    timerState: SleepTimerState,
    onLanguageChange: (String) -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenVpnOnboarding: () -> Unit,
    onOpenAiOnboarding: () -> Unit,
    onOpenDiagnosticReport: () -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val accent = LocalProtocolColors.current.primary

    var scheduleConfig by remember { mutableStateOf(prefs.loadScheduleConfig()) }
    var autoStopOnStartEnabled by remember { mutableStateOf(prefs.isAutoStopOnStartEnabled()) }
    var autoStopMinutes by remember { mutableIntStateOf(prefs.getAutoStopMinutes()) }
    var isSleepTimerExpanded by rememberSaveable { mutableStateOf(false) }
    var isScheduleExpanded by rememberSaveable { mutableStateOf(false) }

    DisposableEffect(context) {
        val rawPrefs = context.getSharedPreferences("mirrly_tg_proxy_prefs", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            when {
                key == null || key.startsWith("schedule_") -> {
                    scheduleConfig = prefs.loadScheduleConfig()
                }
                key == "auto_stop_on_start_enabled" -> {
                    autoStopOnStartEnabled = prefs.isAutoStopOnStartEnabled()
                }
                key == "auto_stop_minutes" -> {
                    autoStopMinutes = prefs.getAutoStopMinutes()
                }
            }
        }
        rawPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { rawPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val currentAppLanguage by prefs.appLanguageFlow.collectAsState()
    var disableAnimations by remember { mutableStateOf(prefs.areAnimationsDisabled()) }
    var isBatteryGuardEnabled by remember(app.config.isBatteryGuardEnabled) {
        mutableStateOf(app.config.isBatteryGuardEnabled)
    }
    var batteryGuardThreshold by remember(app.config.batteryGuardThreshold) {
        mutableStateOf(app.config.batteryGuardThreshold)
    }
    var batteryGuardStopOnPowerSave by remember(app.config.batteryGuardStopOnPowerSave) {
        mutableStateOf(app.config.batteryGuardStopOnPowerSave)
    }
    val isAlarmClockWatchdogEnabled by prefs.isAlarmClockWatchdogEnabledFlow.collectAsState()
    val isCpuAntiFreezeEnabled by prefs.isCpuAntiFreezeEnabledFlow.collectAsState()
    val isTrafficPulseEnabled by prefs.isTrafficPulseEnabledFlow.collectAsState()
    val oemBrandName = remember { OemAutostartHelper.getOemBrandName() }
    val isOemAutostartSupported = remember { OemAutostartHelper.isOemAutostartSupported() }

    val powerManager = remember { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }
    var isIgnoringBatteryOptimizations by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            } else {
                true
            }
        )
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                isIgnoringBatteryOptimizations =
                    powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val openBatterySettings: () -> Unit = {
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            } catch (_: Exception) {
                try {
                    val intent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    context.startActivity(intent)
                } catch (_: Exception) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.settings_err_open_battery_settings),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggeredEntrance(index = 0),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ── 1. ПОВЕДЕНИЕ ─────────────────────────────────────────────────────
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_behavior))
            SettingsGroupCard {
                SettingsSwitchRow(
                    rowKey = "sys_autostart",
                    title = stringResource(R.string.settings_autostart_title),
                    inlineDesc = stringResource(R.string.settings_inline_autostart),
                    checked = autostart,
                    onCheckedChange = onAutostartChange,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_power
                )
                SettingsRowDivider()
                SettingsSwitchRow(
                    rowKey = "sys_vpn_autostart",
                    title = stringResource(R.string.settings_vpn_autostart_title),
                    inlineDesc = stringResource(R.string.settings_inline_vpn_autostart),
                    checked = vpnAutostart,
                    onCheckedChange = onVpnAutostartChange,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_vpn
                )
                SettingsRowDivider()
                val sleepSummary = when {
                    timerState.isActive -> timerState.formatRemainingTime()
                    autoStopOnStartEnabled -> stringResource(R.string.settings_timer_auto_chip, autoStopMinutes)
                    else -> stringResource(R.string.settings_state_off)
                }
                SettingsAccordionRow(
                    title = stringResource(R.string.settings_sleep_timer_title),
                    isExpanded = isSleepTimerExpanded,
                    onToggleExpand = { isSleepTimerExpanded = !isSleepTimerExpanded },
                    summaryText = if (!isSleepTimerExpanded) sleepSummary else null,
                    summaryColor = if (timerState.isActive || autoStopOnStartEnabled) accent else TextMuted,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_timer,
                    rowKey = "sys_sleep_timer",
                    inlineDesc = stringResource(R.string.settings_inline_sleep_timer),
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo
                ) {
                    InlineSleepTimerContent(
                        timerState = timerState,
                        autoStopEnabled = autoStopOnStartEnabled,
                        onAutoStopEnabledChange = { enabled ->
                            autoStopOnStartEnabled = enabled
                            prefs.setAutoStopOnStartEnabled(enabled)
                        },
                        autoStopMinutes = autoStopMinutes,
                        onAutoStopMinutesChange = { minutes ->
                            autoStopMinutes = minutes
                            prefs.setAutoStopMinutes(minutes)
                        },
                        accentColor = accent
                    )
                }
                SettingsRowDivider()
                val scheduleSummary = if (scheduleConfig.isEnabled) {
                    "${scheduleConfig.formatStartTime()}–${scheduleConfig.formatStopTime()}"
                } else {
                    stringResource(R.string.settings_state_off)
                }
                SettingsAccordionRow(
                    title = stringResource(R.string.settings_schedule_title),
                    isExpanded = isScheduleExpanded,
                    onToggleExpand = { isScheduleExpanded = !isScheduleExpanded },
                    summaryText = if (!isScheduleExpanded) scheduleSummary else null,
                    summaryColor = if (scheduleConfig.isEnabled) accent else TextMuted,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_watchdog_clock,
                    rowKey = "sys_schedule",
                    inlineDesc = stringResource(R.string.settings_inline_schedule),
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo
                ) {
                    InlineScheduleContent(
                        scheduleConfig = scheduleConfig,
                        onUpdateSchedule = { updated ->
                            scheduleConfig = updated
                            prefs.saveScheduleConfig(updated)
                            ScheduleManager.syncSchedule(context)
                        },
                        accentColor = accent
                    )
                }
            }
        }

        // ── 2. УСТОЙЧИВОСТЬ И ПИТАНИЕ (свёрнутый аккордеон) ─────────────────
        var isSurvivalExpanded by rememberSaveable { mutableStateOf(false) }
        val survivalSummary = if (isIgnoringBatteryOptimizations) {
            stringResource(R.string.settings_survival_summary_ok)
        } else {
            stringResource(R.string.settings_survival_summary_opt)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_acc_survival).uppercase())
            SettingsGroupCard {
                SettingsAccordionRow(
                    title = stringResource(R.string.settings_acc_survival),
                    isExpanded = isSurvivalExpanded,
                    onToggleExpand = { isSurvivalExpanded = !isSurvivalExpanded },
                    summaryText = if (!isSurvivalExpanded) survivalSummary else null,
                    summaryColor = if (isIgnoringBatteryOptimizations) accent else TextMuted,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_flash_on
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, AmoledBorder.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    ) {
                        SettingsActionRow(
                            rowKey = "sys_doze",
                            title = stringResource(R.string.settings_doze_mode_title),
                            inlineDesc = stringResource(R.string.settings_inline_doze),
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            valueText = if (isIgnoringBatteryOptimizations) {
                                stringResource(R.string.settings_doze_status_active)
                            } else {
                                stringResource(R.string.settings_doze_btn_configure)
                            },
                            valueColor = if (isIgnoringBatteryOptimizations) accent else TextWhite,
                            leadingIcon = R.drawable.ic_flash_on,
                            leadingIconTint = if (isIgnoringBatteryOptimizations) accent else TextMuted,
                            accentColor = accent,
                            onClick = openBatterySettings
                        )

                        SettingsRowDivider()

                        SettingsSwitchRow(
                            rowKey = "sys_battery_guard",
                            title = stringResource(R.string.settings_battery_guard_title),
                            inlineDesc = stringResource(R.string.settings_inline_battery_guard),
                            checked = isBatteryGuardEnabled,
                            onCheckedChange = { checked ->
                                isBatteryGuardEnabled = checked
                                app.config.isBatteryGuardEnabled = checked
                                app.saveConfig()
                            },
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_power,
                            statusText = if (isBatteryGuardEnabled) "${batteryGuardThreshold}%" else null,
                            statusColor = accent
                        ) {
                            Text(
                                text = stringResource(R.string.settings_battery_threshold),
                                color = TextMuted,
                                fontSize = 11.5.sp
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf(5, 10, 15, 20, 25).forEach { threshold ->
                                    val isSelected = batteryGuardThreshold == threshold
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(if (isSelected) accent.copy(alpha = 0.12f) else Color.Transparent)
                                            .border(
                                                1.dp,
                                                if (isSelected) accent else AmoledBorder,
                                                RoundedCornerShape(8.dp)
                                            )
                                            .springPress(onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                                batteryGuardThreshold = threshold
                                                app.config.batteryGuardThreshold = threshold
                                                app.saveConfig()
                                            })
                                            .padding(vertical = 7.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "$threshold%",
                                            fontSize = 11.5.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) accent else TextWhite
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = stringResource(R.string.settings_battery_android_saver),
                                    color = TextWhite.copy(alpha = 0.9f),
                                    fontSize = 12.sp,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )
                                InertialSpringSwitch(
                                    checked = batteryGuardStopOnPowerSave,
                                    activeColor = accent,
                                    onCheckedChange = { checked ->
                                        batteryGuardStopOnPowerSave = checked
                                        app.config.batteryGuardStopOnPowerSave = checked
                                        app.saveConfig()
                                    }
                                )
                            }
                        }

                        SettingsRowDivider()

                        SettingsSwitchRow(
                            rowKey = "sys_power_saver",
                            title = stringResource(R.string.settings_power_saver_title),
                            inlineDesc = stringResource(R.string.settings_inline_power_saver),
                            checked = disableAnimations,
                            onCheckedChange = { newValue ->
                                disableAnimations = newValue
                                prefs.setAnimationsDisabled(newValue)
                            },
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_flash_off
                        )

                        SettingsRowDivider()

                        SettingsSwitchRow(
                            rowKey = "sys_watchdog",
                            title = stringResource(R.string.settings_watchdog_alarm_title),
                            inlineDesc = stringResource(R.string.settings_inline_watchdog),
                            checked = isAlarmClockWatchdogEnabled,
                            onCheckedChange = { checked ->
                                app.config.isAlarmClockWatchdogEnabled = checked
                                app.saveConfig()
                                if (prefs.isProxyActive() || prefs.isVpnModeEnabled()) {
                                    ProxyResurrectionManager.startWatchdog(context)
                                }
                            },
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_watchdog_clock,
                            extraHint = stringResource(R.string.settings_watchdog_alarm_firmware)
                        )

                        SettingsRowDivider()

                        SettingsSwitchRow(
                            rowKey = "sys_cpu_antifreeze",
                            title = stringResource(R.string.settings_cpu_antifreeze_title),
                            inlineDesc = stringResource(R.string.settings_inline_cpu_antifreeze),
                            checked = isCpuAntiFreezeEnabled,
                            onCheckedChange = { checked ->
                                app.config.isCpuAntiFreezeEnabled = checked
                                app.saveConfig()
                                ProxyForegroundService.applyCpuAntiFreezeDirectly(checked)
                            },
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_cpu_antifreeze,
                            extraHint = stringResource(R.string.settings_cpu_antifreeze_firmware)
                        )

                        SettingsRowDivider()

                        SettingsSwitchRow(
                            rowKey = "sys_traffic_pulse",
                            title = stringResource(R.string.settings_traffic_pulse_title),
                            inlineDesc = stringResource(R.string.settings_inline_traffic_pulse),
                            checked = isTrafficPulseEnabled,
                            onCheckedChange = { checked ->
                                app.config.isTrafficPulseEnabled = checked
                                app.saveConfig()
                                ProxyForegroundService.applyTrafficPulseDirectly(checked)
                            },
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_traffic_pulse,
                            extraHint = stringResource(R.string.settings_traffic_pulse_firmware)
                        )

                        SettingsRowDivider()

                        // OEM Autostart shortcuts
                        val oemInfoVisible = expandedInfoKey == "sys_oem_autostart"
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SettingsTitleWithHelp(
                                    title = stringResource(R.string.settings_oem_autostart_title),
                                    fontSize = 13.sp,
                                    accentColor = accent,
                                    isInfoVisible = oemInfoVisible,
                                    onToggleInfo = { onToggleInfo("sys_oem_autostart") },
                                    clickableTitle = true,
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 8.dp)
                                )

                                Text(
                                    text = oemBrandName,
                                    color = if (isOemAutostartSupported) accent else TextMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }

                            SettingsInlineReveal(
                                visible = oemInfoVisible,
                                description = stringResource(R.string.settings_inline_oem_autostart),
                                accentColor = accent,
                                extraHint = stringResource(R.string.settings_oem_autostart_firmware)
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            1.dp,
                                            if (isOemAutostartSupported) accent.copy(alpha = 0.55f) else AmoledBorder,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .springPress(onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            OemAutostartHelper.openAutostartSettings(context)
                                        })
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_oem_autostart_btn),
                                        color = if (isOemAutostartSupported) accent else TextWhite,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .border(
                                            1.dp,
                                            if (isIgnoringBatteryOptimizations) accent.copy(alpha = 0.55f) else AmoledBorder,
                                            RoundedCornerShape(8.dp)
                                        )
                                        .springPress(onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            OemAutostartHelper.requestIgnoreBatteryOptimizations(context)
                                        })
                                        .padding(vertical = 8.dp, horizontal = 6.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = stringResource(R.string.settings_oem_battery_unrestricted_btn),
                                        color = if (isIgnoringBatteryOptimizations) accent else TextWhite,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // ── 3. ПРИЛОЖЕНИЕ ────────────────────────────────────────────────────
        var isLanguageExpanded by rememberSaveable { mutableStateOf(false) }
        var isGuidesExpanded by rememberSaveable { mutableStateOf(false) }

        val activeLangLabel = when (currentAppLanguage) {
            "ru" -> stringResource(R.string.settings_language_ru)
            "en" -> stringResource(R.string.settings_language_en)
            "fa" -> stringResource(R.string.settings_language_fa)
            else -> stringResource(R.string.settings_language_system)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_app))
            SettingsGroupCard {
                SettingsAccordionRow(
                    title = stringResource(R.string.settings_language_title),
                    isExpanded = isLanguageExpanded,
                    onToggleExpand = { isLanguageExpanded = !isLanguageExpanded },
                    summaryText = if (!isLanguageExpanded) activeLangLabel else null,
                    summaryColor = accent,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_globe,
                    rowKey = "sys_language",
                    inlineDesc = stringResource(R.string.settings_inline_language),
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            "system" to stringResource(R.string.settings_language_system),
                            "ru" to stringResource(R.string.settings_language_ru),
                            "en" to stringResource(R.string.settings_language_en),
                            "fa" to stringResource(R.string.settings_language_fa)
                        ).chunked(2).forEach { languageRow ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                languageRow.forEach { (langCode, langLabel) ->
                                    val isSelected = currentAppLanguage == langCode
                                    val chipBorder by animateColorAsState(
                                        targetValue = if (isSelected) accent else AmoledBorder,
                                        animationSpec = tween(180),
                                        label = "langBorder_$langCode"
                                    )
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) accent.copy(alpha = 0.12f) else Color.Transparent)
                                            .border(1.dp, chipBorder, RoundedCornerShape(10.dp))
                                            .springPress(onClick = {
                                                if (currentAppLanguage != langCode) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    onLanguageChange(langCode)
                                                }
                                            })
                                            .padding(vertical = 9.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = langLabel,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                            color = if (isSelected) accent else TextWhite,
                                            maxLines = 1,
                                            textAlign = TextAlign.Center
                                        )
                                    }
                                }
                                if (languageRow.size == 1) Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                SettingsRowDivider()

                SettingsAccordionRow(
                    title = stringResource(R.string.settings_guides_title),
                    isExpanded = isGuidesExpanded,
                    onToggleExpand = { isGuidesExpanded = !isGuidesExpanded },
                    summaryText = if (!isGuidesExpanded) stringResource(R.string.settings_guides_count) else null,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_question_mark,
                    rowKey = "sys_guides",
                    inlineDesc = stringResource(R.string.settings_inline_guides),
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, AmoledBorder.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                    ) {
                        SettingsActionRow(
                            rowKey = "guide_proxy",
                            title = stringResource(R.string.settings_onboarding_replay),
                            accentColor = accent,
                            onClick = onOpenOnboarding
                        )
                        SettingsRowDivider()
                        SettingsActionRow(
                            rowKey = "guide_vpn",
                            title = stringResource(R.string.settings_vpn_onboarding_replay),
                            accentColor = accent,
                            onClick = onOpenVpnOnboarding
                        )
                        SettingsRowDivider()
                        SettingsActionRow(
                            rowKey = "guide_ai",
                            title = stringResource(R.string.settings_ai_onboarding_replay),
                            accentColor = accent,
                            onClick = onOpenAiOnboarding
                        )
                    }
                }

                SettingsRowDivider()

                SettingsActionRow(
                    rowKey = "sys_diagnostic_report",
                    title = stringResource(R.string.settings_tile_diagnostic_report_title),
                    inlineDesc = stringResource(R.string.settings_inline_diagnostic_report),
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    leadingIcon = R.drawable.ic_logs,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = onOpenDiagnosticReport
                )
            }
        }
    }
}

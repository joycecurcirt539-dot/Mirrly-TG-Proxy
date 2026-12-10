/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.ui

import android.Manifest
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.AutoPilotCalibrationStatus
import com.mirrly.tgproxy.core.AutoPilotDecision
import com.mirrly.tgproxy.core.AutoPilotSettingEntry
import com.mirrly.tgproxy.core.NativeProxy
import com.mirrly.tgproxy.service.NetworkIdentityResolver
import com.mirrly.tgproxy.service.PreflightDiagnosticsEngine
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.staggeredEntrance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAutopilotTab(
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val accent = LocalProtocolColors.current.primary
    val scope = rememberCoroutineScope()

    val autoPilotEnabled by prefs.autoPilotEnabledFlow.collectAsState()
    var status by remember { mutableStateOf<AutoPilotCalibrationStatus?>(PreflightDiagnosticsEngine.autoPilotStatus.value) }
    var hasLocationPermission by remember { mutableStateOf(NetworkIdentityResolver.hasLocationPermission(context)) }
    var currentNetworkKey by remember { mutableStateOf("") }

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasLocationPermission = NetworkIdentityResolver.hasLocationPermission(context)
        prefs.setAutoPilotLocationAsked(true)
        scope.launch(Dispatchers.IO) {
            currentNetworkKey = NetworkIdentityResolver.resolve(context).key
        }
    }

    LaunchedEffect(Unit) {
        currentNetworkKey = withContext(Dispatchers.IO) { NetworkIdentityResolver.resolve(context).key }
        while (true) {
            val fresh = withContext(Dispatchers.IO) { NativeProxy.getAutoCalibrationStatus() }
            if (fresh != null) {
                status = fresh
                PreflightDiagnosticsEngine.refreshAutoPilotStatus()
                fresh.appliedProfile?.let { prefs.syncFromAutoPilotProfile(it) }
            }
            delay(if (fresh?.isRunning == true) 180L else 850L)
        }
    }

    val isRunning = status?.isRunning == true
    val progressFrac = ((status?.progressPercent ?: 0).coerceIn(0, 100)) / 100f
    val appliedProfile = status?.appliedProfile

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggeredEntrance(index = 0),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Toggle & Status overview
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.autopilot_sheet_badge))
            SettingsGroupCard {
                val statusSummary = when {
                    !autoPilotEnabled -> stringResource(R.string.autopilot_home_pill_off)
                    isRunning -> stringResource(R.string.autopilot_status_running, status?.progressPercent ?: 0)
                    status?.state == "cached_ready" -> stringResource(R.string.autopilot_status_cached)
                    status?.state == "timed_out_partial_started" -> stringResource(R.string.autopilot_status_timeout)
                    status?.state == "completed" -> stringResource(R.string.autopilot_status_done)
                    else -> stringResource(R.string.autopilot_status_idle)
                }
                SettingsSwitchRow(
                    rowKey = "ap_tab_enabled",
                    title = stringResource(R.string.autopilot_switch_title),
                    inlineDesc = stringResource(R.string.autopilot_switch_inline),
                    checked = autoPilotEnabled,
                    onCheckedChange = { prefs.setAutoPilotEnabled(it) },
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_shield,
                    statusText = statusSummary,
                    statusColor = if (autoPilotEnabled) accent else TextMuted
                )
                if (currentNetworkKey.isNotEmpty()) {
                    SettingsRowDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.autopilot_tab_network_key),
                            color = TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(0.42f)
                        )
                        Text(
                            text = currentNetworkKey,
                            color = TextWhite,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            textAlign = TextAlign.End,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(0.58f)
                        )
                    }
                }
            }
        }

        // 2. Manual Launch + Clear Cache CTA
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch(Dispatchers.IO) {
                        if (!autoPilotEnabled) {
                            withContext(Dispatchers.Main) {
                                prefs.setAutoPilotEnabled(true)
                            }
                        }
                        NativeProxy.setCfProxyCacheDir(context.cacheDir.absolutePath)
                        NativeProxy.setAutoPilotEnabled(true)
                        val workerDom = app.config.getEffectiveCfDomain()
                        val probeDom = if (app.config.isSocks5Mode) {
                            if (app.config.socks5UplinkMode == 1) "" else workerDom
                        } else if (app.config.useWorkerMtproto && workerDom.isNotBlank()) {
                            workerDom
                        } else {
                            ""
                        }
                        NativeProxy.setCfProxyConfig(
                            enabled = app.config.cfProxyEnabled || probeDom.isNotBlank(),
                            userDomain = probeDom
                        )
                        val netId = NetworkIdentityResolver.resolve(context)
                        currentNetworkKey = netId.key
                        val mode = if (app.config.isSocks5Mode) "socks5" else "mtproto"
                        NativeProxy.startAutoCalibration(
                            networkKey = netId.key,
                            localMode = mode,
                            forceRecalibrate = true,
                            timeoutMs = 45_000
                        )
                        status = NativeProxy.getAutoCalibrationStatus()
                    }
                },
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, accent),
                modifier = Modifier.weight(1.4f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    MirrlyIcon(
                        id = R.drawable.ic_refresh,
                        modifier = Modifier.size(16.dp),
                        tint = accent
                    )
                    Box(modifier = Modifier.size(6.dp))
                    Text(
                        text = if (isRunning) {
                            stringResource(R.string.autopilot_tab_running_tests, status?.progressPercent ?: 0)
                        } else {
                            stringResource(R.string.autopilot_tab_run_tests)
                        },
                        color = TextWhite,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    scope.launch(Dispatchers.IO) {
                        NativeProxy.cancelAutoCalibration()
                        NativeProxy.resetAutoCalibrationCache()
                        val fresh = NativeProxy.getAutoCalibrationStatus()
                        withContext(Dispatchers.Main) {
                            status = fresh
                            Toast.makeText(
                                context,
                                context.getString(R.string.autopilot_cache_cleared_toast),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                },
                shape = RoundedCornerShape(12.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, AmoledBorder),
                modifier = Modifier.weight(0.8f)
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.autopilot_btn_clear_cache),
                        color = TextWhite,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // 3. Calibration 4 Phases Progress
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.autopilot_sheet_title))
            SettingsGroupCard {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = when (status?.state) {
                                "running" -> stringResource(R.string.autopilot_status_running, status?.progressPercent ?: 0)
                                "cached_ready" -> stringResource(R.string.autopilot_status_cached)
                                "timed_out_partial_started" -> stringResource(R.string.autopilot_status_timeout)
                                "completed" -> stringResource(R.string.autopilot_status_done)
                                else -> stringResource(R.string.autopilot_status_idle)
                            },
                            color = if (isRunning) accent else TextWhite,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        val elapsed = status?.elapsedMs ?: 0L
                        if (elapsed > 0L) {
                            Text(
                                text = "$elapsed ms",
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                    LinearProgressIndicator(
                        progress = { progressFrac },
                        color = accent,
                        trackColor = AmoledBorder.copy(alpha = 0.5f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(CircleShape)
                    )
                    val phaseOrder = listOf(
                        "ip_stack" to R.string.autopilot_phase_1,
                        "tls_dpi_matrix" to R.string.autopilot_phase_2,
                        "dc_and_media" to R.string.autopilot_phase_3,
                        "cellular_and_qos" to R.string.autopilot_phase_4
                    )
                    val currentIdx = when (status?.phase) {
                        "cache_check", "ip_stack" -> 0
                        "tls_dpi_matrix" -> 1
                        "dc_and_media" -> 2
                        "cellular_and_qos", "qos_commit" -> 3
                        "done" -> 4
                        else -> -1
                    }
                    phaseOrder.forEachIndexed { idx, (_, titleRes) ->
                        val done = currentIdx > idx || status?.state == "completed" || status?.state == "cached_ready"
                        val active = currentIdx == idx && isRunning
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            done -> accent
                                            active -> accent.copy(alpha = 0.7f)
                                            else -> AmoledBorder
                                        }
                                    )
                            )
                            Text(
                                text = stringResource(titleRes),
                                color = when {
                                    active -> accent
                                    done -> TextWhite
                                    else -> TextMuted
                                },
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }
            }
        }

        // 4. DC1..DC5 & Media matrix
        val dcHealth = appliedProfile?.dcHealth.orEmpty()
        if (dcHealth.isNotEmpty()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupHeader(title = stringResource(R.string.autopilot_section_dc_health))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    dcHealth.forEach { dc ->
                        val label = if (dc.isMedia) {
                            stringResource(R.string.autopilot_dc_media_label, dc.dcId)
                        } else {
                            stringResource(R.string.autopilot_dc_chat_label, dc.dcId)
                        }
                        val metricText = if (dc.alive && dc.rttMs >= 0L) {
                            "${dc.rttMs} ms"
                        } else {
                            stringResource(R.string.autopilot_dc_offline)
                        }
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(9.dp))
                                .border(
                                    1.dp,
                                    if (dc.alive) accent.copy(alpha = 0.55f) else AmoledBorder,
                                    RoundedCornerShape(9.dp)
                                )
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (dc.alive) accent else TextMuted.copy(alpha = 0.5f))
                            )
                            Text(
                                text = "$label · $metricText",
                                color = if (dc.alive) TextWhite else TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // 5. Decisions Feed ("Что решил автопилот и почему")
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.autopilot_section_decisions))
            SettingsGroupCard {
                val decisions = appliedProfile?.decisions.orEmpty()
                if (decisions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.autopilot_decisions_empty),
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                } else {
                    decisions.forEachIndexed { idx, d ->
                        AutopilotTabDecisionRow(decision = d, accent = accent)
                        if (idx < decisions.lastIndex) {
                            HorizontalDivider(thickness = 1.dp, color = AmoledBorder.copy(alpha = 0.45f))
                        }
                    }
                }
            }
        }

        // 6. Detailed Probe Trace ("Подробный цикл всех тестов")
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.autopilot_tab_section_probes))
            SettingsGroupCard {
                val traces = appliedProfile?.probeTrace.orEmpty()
                if (traces.isEmpty()) {
                    Text(
                        text = stringResource(R.string.autopilot_tab_probes_empty),
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(14.dp)
                    )
                } else {
                    traces.forEachIndexed { idx, tr ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (tr.passed) accent else Color(0xFFEF4444))
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tr.label,
                                    color = TextWhite,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (tr.target.isNotBlank()) {
                                    Text(
                                        text = tr.target,
                                        color = TextMuted,
                                        fontSize = 10.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Text(
                                text = tr.detail,
                                color = if (tr.passed) accent else TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                textAlign = TextAlign.End,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 132.dp)
                            )
                        }
                        if (idx < traces.lastIndex) {
                            HorizontalDivider(thickness = 1.dp, color = AmoledBorder.copy(alpha = 0.35f))
                        }
                    }
                }
            }
        }

        // 6.5. Network Diagnosis (Whitelist / TSPU 16KB / Degraded / Offline)
        if (appliedProfile != null) {
            val diagCode = appliedProfile.diagnosisCode.ifBlank { "OK" }
            val (diagTitleRes, diagColor) = when (diagCode) {
                "REGIONAL_WHITELIST" -> R.string.autopilot_diag_title_whitelist to Color(0xFFF59E0B)
                "TSPU_CDN_THROTTLED" -> R.string.autopilot_diag_title_tspu to Color(0xFFF59E0B)
                "DEGRADED_OR_RATE_LIMITED" -> R.string.autopilot_diag_title_degraded to Color(0xFFF59E0B)
                "OFFLINE" -> R.string.autopilot_diag_title_offline to Color(0xFFEF4444)
                else -> R.string.autopilot_diag_title_ok to accent
            }
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupHeader(title = stringResource(R.string.autopilot_diag_section_title))
                SettingsGroupCard {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(diagTitleRes),
                                color = diagColor,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = if (appliedProfile.goodputKbps > 0L) {
                                    "${appliedProfile.goodputKbps} kbps"
                                } else {
                                    "DoH: ${appliedProfile.dohProviderUsed}"
                                },
                                color = TextMuted,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                textAlign = TextAlign.End,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.widthIn(max = 130.dp)
                            )
                        }
                        if (appliedProfile.diagnosisDetail.isNotBlank()) {
                            Text(
                                text = appliedProfile.diagnosisDetail,
                                color = TextMuted,
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                        if (appliedProfile.tspu16kbDetected || !appliedProfile.ruWhitelistProbesOk) {
                            Text(
                                text = buildString {
                                    if (appliedProfile.tspu16kbDetected) append("TSPU >16KB · ")
                                    if (!appliedProfile.ruWhitelistProbesOk) append("RU-beacons down · ")
                                    append("DoH: ${appliedProfile.dohProviderUsed}")
                                },
                                color = TextMuted,
                                fontSize = 10.5.sp,
                                fontFamily = FontFamily.Monospace
                            )
                        }
                    }
                }
            }
        }

        // 7. Applied Parameters Summary (All Auto-Pilot Controlled Params + Reasons)
        if (appliedProfile != null) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupHeader(title = stringResource(R.string.autopilot_tab_section_applied))
                SettingsGroupCard {
                    val entries = if (appliedProfile.appliedSettings.isNotEmpty()) {
                        appliedProfile.appliedSettings
                    } else {
                        listOf(
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("IP", "${appliedProfile.ipFamilyPreference} · ${appliedProfile.happyEyeballsDelayMs}ms", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("TLS", if (appliedProfile.tlsEnabled) "ON · ${appliedProfile.tlsFingerprint}" else "HTTP 80", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("TLS Split", "${appliedProfile.tlsSplitMode} (${appliedProfile.tlsSplitDelayMs}ms)", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("TLS Padding", if (appliedProfile.tlsRecordPadding) "ON" else "OFF", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("SNI Split All", if (appliedProfile.tlsSplitAllDomains) "ON" else "OFF", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("Flowseal per-DC", if (appliedProfile.flowsealPerDcEnabled) "ON" else "OFF", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("CDN Stripe", if (appliedProfile.mediaCdnStripe) "ON" else "OFF", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("Safe Media SOCKS5", if (appliedProfile.socks5SafeMediaHandshake) "ON" else "OFF", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("DoH", "${appliedProfile.dohMode} (${appliedProfile.dohProviderUsed})", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("TCP MSS / NoDelay", "${appliedProfile.tcpMss} · ${if (appliedProfile.tcpNodelay) "NoDelay" else "Nagle"}", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("Pool / Zombie", "${appliedProfile.mtprotoPoolSize} · ${appliedProfile.zombiePoolMaxAgeSecs}s", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("Keep-Alive", "${appliedProfile.websocketKeepAliveSeconds}s", ""),
                            com.mirrly.tgproxy.core.AutoPilotSettingEntry("Cellular / QoS", "${if (appliedProfile.cellularProfile) "Cellular" else "Wi-Fi"} · QoS ${if (appliedProfile.adaptiveQos) "ON" else "OFF"}", "")
                        )
                    }
                    entries.forEachIndexed { idx, entry ->
                        AutopilotAppliedSettingRow(entry = entry, accent = accent)
                        if (idx < entries.lastIndex) {
                            HorizontalDivider(thickness = 1.dp, color = AmoledBorder.copy(alpha = 0.35f))
                        }
                    }
                }
            }
        }

        // 8. Location Permission Card for Wi-Fi SSID/BSSID
        SettingsGroupCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = stringResource(R.string.autopilot_location_card_title),
                        color = TextWhite,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = if (hasLocationPermission) {
                            stringResource(R.string.autopilot_location_granted_tag)
                        } else {
                            stringResource(R.string.autopilot_location_fallback_tag)
                        },
                        color = if (hasLocationPermission) accent else TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                Text(
                    text = stringResource(R.string.autopilot_location_card_desc),
                    color = TextMuted,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
                if (!hasLocationPermission) {
                    Surface(
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            locationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION
                                )
                            )
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = accent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.6f))
                    ) {
                        Text(
                            text = stringResource(R.string.autopilot_location_btn_grant),
                            color = accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AutopilotTabDecisionRow(decision: AutoPilotDecision, accent: Color) {
    val text = when (decision.code) {
        "ip_ipv4_only_blackhole" -> stringResource(R.string.autopilot_dec_ip_ipv4_only_blackhole)
        "ip_ipv6_first" -> stringResource(R.string.autopilot_dec_ip_ipv6_first)
        "ip_dual_stack" -> stringResource(R.string.autopilot_dec_ip_dual_stack, decision.metricMs.coerceAtLeast(0L))
        "http80_fallback_winner" -> stringResource(R.string.autopilot_dec_http80_fallback_winner)
        "tls_padding_enabled" -> stringResource(R.string.autopilot_dec_tls_padding_enabled)
        "tls_padding_disabled" -> stringResource(R.string.autopilot_dec_tls_padding_disabled)
        "flowseal_per_dc_calibrated" -> stringResource(R.string.autopilot_dec_flowseal_per_dc_calibrated, decision.value)
        "media_rescue_hardened" -> stringResource(R.string.autopilot_dec_media_rescue_hardened)
        "cellular_throttling_enabled" -> stringResource(R.string.autopilot_dec_cellular_throttling_enabled)
        "worker_media_gateway_selected" -> stringResource(R.string.autopilot_dec_worker_media_gateway_selected)
        "timeout_partial_commit" -> stringResource(R.string.autopilot_dec_timeout_partial_commit)
        "keepalive_nat_adapted" -> stringResource(R.string.autopilot_dec_keepalive_nat_adapted, decision.value)
        "adaptive_qos_engaged" -> stringResource(R.string.autopilot_dec_adaptive_qos_engaged, decision.value)
        else -> stringResource(R.string.autopilot_dec_generic, decision.setting, decision.value)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 9.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        MirrlyIcon(
            id = R.drawable.ic_check_circle,
            modifier = Modifier.size(14.dp),
            tint = accent
        )
        Text(
            text = text,
            color = TextWhite,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun AutopilotAppliedSettingRow(entry: AutoPilotSettingEntry, accent: Color) {
    val label = autopilotSettingLabel(entry.key)
    val reasonText = autopilotSettingReason(entry.reason)
    val isInlineValue = entry.value.length <= 18
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                color = TextWhite,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
            val badgeText = if (isInlineValue) entry.value else reasonText
            if (badgeText.isNotBlank()) {
                Text(
                    text = badgeText,
                    color = if (isInlineValue && (entry.value == "OK" || entry.value == "ON")) accent else TextMuted,
                    fontSize = 11.sp,
                    fontFamily = if (isInlineValue) FontFamily.Monospace else FontFamily.Default,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 152.dp)
                )
            }
        }
        if (!isInlineValue) {
            Text(
                text = entry.value,
                color = TextWhite.copy(alpha = 0.88f),
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 16.sp
            )
        } else if (reasonText.isNotBlank()) {
            Text(
                text = reasonText,
                color = TextMuted.copy(alpha = 0.85f),
                fontSize = 11.sp,
                lineHeight = 15.sp
            )
        }
    }
}

@Composable
private fun autopilotSettingLabel(key: String): String = when (key) {
    "diagnosis" -> stringResource(R.string.autopilot_param_diagnosis)
    "ip_stack" -> stringResource(R.string.autopilot_param_ip_stack)
    "doh_resolver" -> stringResource(R.string.autopilot_param_doh_resolver)
    "tls_transport" -> stringResource(R.string.autopilot_param_tls_transport)
    "dpi_fragmentation" -> stringResource(R.string.autopilot_param_dpi_fragmentation)
    "ws_http_fallback" -> stringResource(R.string.autopilot_param_ws_http_fallback)
    "socks5_uplink" -> stringResource(R.string.autopilot_param_socks5_uplink)
    "media_routing" -> stringResource(R.string.autopilot_param_media_routing)
    "tcp_and_buffers" -> stringResource(R.string.autopilot_param_tcp_and_buffers)
    "pool_and_zombie" -> stringResource(R.string.autopilot_param_pool_and_zombie)
    "adaptive_qos_thermal" -> stringResource(R.string.autopilot_param_adaptive_qos_thermal)
    else -> key
}

@Composable
private fun autopilotSettingReason(reason: String): String = when (reason) {
    "live_probe" -> stringResource(R.string.autopilot_reason_live_probe)
    "DNS integrity" -> stringResource(R.string.autopilot_reason_dns_integrity)
    "16KB bypass" -> stringResource(R.string.autopilot_reason_16kb_bypass)
    "byte_probe" -> stringResource(R.string.autopilot_reason_byte_probe)
    "TSPU evasion" -> stringResource(R.string.autopilot_reason_tspu_evasion)
    "port 80 rescue" -> stringResource(R.string.autopilot_reason_port80_rescue)
    "0-RTT safety" -> stringResource(R.string.autopilot_reason_0rtt_safety)
    "CGNAT anti-zombie" -> stringResource(R.string.autopilot_reason_cgnat_antizombie)
    "thermal_ok" -> stringResource(R.string.autopilot_reason_thermal_ok)
    "thermal_moderate" -> stringResource(R.string.autopilot_reason_thermal_moderate)
    "thermal_severe" -> stringResource(R.string.autopilot_reason_thermal_severe)
    "heating_slope" -> stringResource(R.string.autopilot_reason_heating_slope)
    "high_drain" -> stringResource(R.string.autopilot_reason_high_drain)
    "drain_severe" -> stringResource(R.string.autopilot_reason_drain_severe)
    else -> reason
}

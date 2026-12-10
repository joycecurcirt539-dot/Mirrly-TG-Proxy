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
import androidx.annotation.DrawableRes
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.AutoPilotCalibrationStatus
import com.mirrly.tgproxy.core.AutoPilotDcHealth
import com.mirrly.tgproxy.core.AutoPilotDecision
import com.mirrly.tgproxy.core.NativeProxy
import com.mirrly.tgproxy.service.NetworkIdentityResolver
import com.mirrly.tgproxy.service.PreflightDiagnosticsEngine
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBackground
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AutoPilotCalibrationSheet(
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val accent = LocalProtocolColors.current.primary
    val scope = rememberCoroutineScope()

    var status by remember { mutableStateOf<AutoPilotCalibrationStatus?>(PreflightDiagnosticsEngine.autoPilotStatus.value) }
    var hasLocationPermission by remember { mutableStateOf(NetworkIdentityResolver.hasLocationPermission(context)) }
    val autoPilotEnabled by prefs.autoPilotEnabledFlow.collectAsState()

    val locationLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasLocationPermission = NetworkIdentityResolver.hasLocationPermission(context)
        prefs.setAutoPilotLocationAsked(true)
    }

    LaunchedEffect(Unit) {
        while (true) {
            val fresh = withContext(Dispatchers.IO) { NativeProxy.getAutoCalibrationStatus() }
            if (fresh != null) {
                status = fresh
                fresh.appliedProfile?.let { prefs.syncFromAutoPilotProfile(it) }
            }
            delay(if (fresh?.isRunning == true) 200L else 900L)
        }
    }

    val isRunning = status?.isRunning == true
    val progressFrac = ((status?.progressPercent ?: 0).coerceIn(0, 100)) / 100f
    val appliedProfile = status?.appliedProfile

    MirrlyModalBottomSheet(
        onDismissRequest = onDismiss,
        maxTabletWidth = 480.dp,
        containerColor = AmoledBackground.copy(alpha = 0.94f),
        scrimColor = AmoledBackground.copy(alpha = 0.60f),
        borderWidth = 0.dp,
        enableBackdropBlur = true,
        blurRadiusPx = 60
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fadingEdges(topFadeHeight = 14.dp, bottomFadeHeight = 20.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(accent.copy(alpha = 0.14f))
                    .border(1.dp, accent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(
                    text = stringResource(R.string.autopilot_sheet_badge),
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = stringResource(R.string.autopilot_sheet_title),
                    color = TextWhite,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (isRunning) {
                        stringResource(R.string.autopilot_sheet_subtitle_active)
                    } else {
                        stringResource(R.string.autopilot_sheet_subtitle_idle)
                    },
                    color = TextMuted,
                    fontSize = 12.5.sp,
                    lineHeight = 17.sp
                )
            }

            // Progress bar & current phase indicator
            if (isRunning || (status?.progressPercent ?: 0) > 0) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, if (isRunning) accent.copy(alpha = 0.55f) else AmoledBorder, RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val headline = when (status?.state) {
                            "running" -> stringResource(R.string.autopilot_status_running, status?.progressPercent ?: 0)
                            "cached_ready" -> stringResource(R.string.autopilot_status_cached)
                            "timed_out_partial_started" -> stringResource(R.string.autopilot_status_timeout)
                            "completed" -> stringResource(R.string.autopilot_status_done)
                            else -> stringResource(R.string.autopilot_status_idle)
                        }
                        Text(
                            text = headline,
                            color = if (isRunning) accent else TextWhite,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val elapsedMs = status?.elapsedMs ?: 0L
                        if (elapsedMs > 0L) {
                            Text(
                                text = "${elapsedMs} ms",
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
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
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

            // DC1-DC5 & Media matrix
            val dcHealth = appliedProfile?.dcHealth.orEmpty()
            if (dcHealth.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.autopilot_section_dc_health),
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp
                )
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    dcHealth.forEach { dc ->
                        DcHealthChip(dc = dc, accent = accent)
                    }
                }
            }

            // Decision log
            Text(
                text = stringResource(R.string.autopilot_section_decisions),
                color = TextMuted,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp
            )
            val decisions = appliedProfile?.decisions.orEmpty()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(1.dp, AmoledBorder, RoundedCornerShape(12.dp))
            ) {
                if (decisions.isEmpty()) {
                    Text(
                        text = stringResource(R.string.autopilot_decisions_empty),
                        color = TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                } else {
                    decisions.forEachIndexed { idx, decision ->
                        DecisionRow(decision = decision, accent = accent)
                        if (idx < decisions.lastIndex) {
                            HorizontalDivider(thickness = 1.dp, color = AmoledBorder.copy(alpha = 0.45f))
                        }
                    }
                }
            }

            // Wi-Fi Location fingerprint explanation card
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .border(
                        1.dp,
                        if (hasLocationPermission) accent.copy(alpha = 0.45f) else AmoledBorder,
                        RoundedCornerShape(12.dp)
                    )
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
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
                        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = 0.6f))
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

            // Action buttons: Recalibrate + Clear cache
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
                            val mode = if (app.config.isSocks5Mode) "socks5" else "mtproto"
                            NativeProxy.startAutoCalibration(
                                networkKey = netId.key,
                                localMode = mode,
                                forceRecalibrate = true,
                                timeoutMs = 45_000
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = accent.copy(alpha = 0.10f),
                    border = androidx.compose.foundation.BorderStroke(1.dp, accent),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_refresh,
                            modifier = Modifier.size(15.dp),
                            tint = accent
                        )
                        Box(modifier = Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.autopilot_btn_recalibrate),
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
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmoledBorder),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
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
        }
    }
}

@Composable
private fun DcHealthChip(dc: AutoPilotDcHealth, accent: Color) {
    val label = if (dc.isMedia) {
        stringResource(R.string.autopilot_dc_media_label, dc.dcId)
    } else {
        stringResource(R.string.autopilot_dc_chat_label, dc.dcId)
    }
    val borderColor = if (dc.alive) accent.copy(alpha = 0.55f) else AmoledBorder
    val metricText = if (dc.alive && dc.rttMs >= 0L) {
        "${dc.rttMs} ms"
    } else {
        stringResource(R.string.autopilot_dc_offline)
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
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

@Composable
private fun DecisionRow(decision: AutoPilotDecision, accent: Color) {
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

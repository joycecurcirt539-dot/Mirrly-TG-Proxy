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

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.AwgObfuscationStrategy
import com.mirrly.tgproxy.core.FlowsealDcConfigStatus
import com.mirrly.tgproxy.core.NagleMode
import com.mirrly.tgproxy.core.NativeProxy
import com.mirrly.tgproxy.core.ProxyConfig
import com.mirrly.tgproxy.core.ProxyMode
import com.mirrly.tgproxy.core.SpeedPreset
import com.mirrly.tgproxy.core.VpnDnsMode
import com.mirrly.tgproxy.service.MirrlyVpnService
import com.mirrly.tgproxy.service.masque.VpnEngineBridge
import com.mirrly.tgproxy.ui.masque.MasqueSettingsSection
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.ProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.VpnUiState
import com.mirrly.tgproxy.ui.theme.springPress
import com.mirrly.tgproxy.ui.theme.staggeredEntrance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
fun SettingsNetworkTab(
    activeMode: SettingsProtocolMode,
    isSwitching: Boolean,
    vpnColors: ProtocolColors,
    onModeSelect: (SettingsProtocolMode) -> Unit,
    portText: String,
    onPortChange: (String) -> Unit,
    isPortError: Boolean,
    secretText: String,
    onSecretChange: (String) -> Unit,
    showSecret: Boolean,
    onToggleShowSecret: () -> Unit,
    onRefreshSecret: () -> Unit,
    socks5PortText: String,
    onSocks5PortChange: (String) -> Unit,
    isSocks5PortError: Boolean,
    socks5UserText: String,
    onSocks5UserChange: (String) -> Unit,
    socks5PassText: String,
    onSocks5PassChange: (String) -> Unit,
    showSocks5Pass: Boolean,
    onToggleShowSocks5Pass: () -> Unit,
    onGenerateSocks5Auth: () -> Unit,
    onClearSocks5Auth: () -> Unit,
    useWorkerMtproto: Boolean,
    onToggleWorkerMtproto: (Boolean) -> Unit,
    socks5UplinkMode: Int,
    onSelectSocks5UplinkMode: (Int) -> Unit,
    onOpenWorkerManager: (ProxyMode) -> Unit,
    socks5Optimistic: Boolean,
    onToggleSocks5Optimistic: (Boolean) -> Unit,
    selectedSpeedPresetName: String,
    onPresetSelect: (SpeedPreset) -> Unit,
    isVpnTlsEnabled: Boolean,
    vpnState: VpnUiState,
    vpnDnsMode: VpnDnsMode,
    vpnCustomDnsIps: String,
    vpnSplitTunnelEnabled: Boolean,
    vpnSplitTunnelAllowlist: Boolean,
    vpnSplitTunnelPackagesCount: Int,
    onOpenVpnDnsSelector: () -> Unit,
    onOpenSplitTunnelApps: () -> Unit,
    onOpenMasqueAccountSheet: () -> Unit = {},
    onOpenDnsRoutingRules: () -> Unit = {},
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    onDeepInfoClick: (String) -> Unit,
    onRestartProxy: () -> Unit,
    onOpenAutopilotTab: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val config = app.config
    val accent = LocalProtocolColors.current.primary
    val isVpnMode = activeMode == SettingsProtocolMode.VPN

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggeredEntrance(index = 0),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ── 1. ПРОТОКОЛ ──────────────────────────────────────────────────────
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_protocol))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SettingsProtocolMode.entries.forEach { mode ->
                    val isSelected = activeMode == mode
                    val chipBorder by animateColorAsState(
                        targetValue = if (isSelected) accent else AmoledBorder,
                        animationSpec = tween(180),
                        label = "protoBorder_${mode.name}"
                    )
                    val chipBg by animateColorAsState(
                        targetValue = if (isSelected) accent.copy(alpha = 0.12f) else Color.Transparent,
                        animationSpec = tween(180),
                        label = "protoBg_${mode.name}"
                    )
                    val chipText by animateColorAsState(
                        targetValue = if (isSelected) accent else TextWhite,
                        animationSpec = tween(180),
                        label = "protoText_${mode.name}"
                    )
                    val label = when (mode) {
                        SettingsProtocolMode.MTPROTO -> "MTProto"
                        SettingsProtocolMode.SOCKS5 -> stringResource(R.string.mode_socks5_beta)
                        SettingsProtocolMode.VPN -> stringResource(R.string.mode_vpn_in_dev)
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(chipBg)
                            .border(1.dp, chipBorder, RoundedCornerShape(12.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                if (!isSwitching && !isSelected) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onModeSelect(mode)
                                }
                            }
                            .padding(vertical = 11.dp, horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipText,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        val autoPilotEnabledState by prefs.autoPilotEnabledFlow.collectAsState()
        val lockedHintRoot = stringResource(R.string.autopilot_manual_locked_hint)

        // ── 2. АПЛИНК ────────────────────────────────────────────────────────
        if (activeMode == SettingsProtocolMode.VPN || !autoPilotEnabledState) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupHeader(title = stringResource(R.string.settings_group_uplink))
                SettingsGroupCard {
                    when (activeMode) {
                        SettingsProtocolMode.MTPROTO -> {
                            SettingsSwitchRow(
                                rowKey = "net_mtproto_worker",
                                title = stringResource(R.string.settings_mtproto_worker_title),
                                inlineDesc = stringResource(R.string.settings_inline_mtproto_worker),
                                checked = useWorkerMtproto,
                                onCheckedChange = onToggleWorkerMtproto,
                                expandedInfoKey = expandedInfoKey,
                                onToggleInfo = onToggleInfo,
                                accentColor = accent,
                                leadingIcon = R.drawable.ic_diag_worker,
                                enabled = !autoPilotEnabledState,
                                lockedHint = lockedHintRoot
                            )
                            SettingsRowDivider()
                            SettingsInlineWorkerAccordion(
                                proxyMode = ProxyMode.MTPROTO,
                                useWorkerMtproto = useWorkerMtproto,
                                onEnableWorkerMtproto = { prefs.setUseWorkerMtproto(true) },
                                onOpenFullWorkerManager = { onOpenWorkerManager(ProxyMode.MTPROTO) },
                                onRestartProxy = onRestartProxy,
                                expandedInfoKey = expandedInfoKey,
                                onToggleInfo = onToggleInfo,
                                accentColor = accent
                            )
                        }

                        SettingsProtocolMode.SOCKS5 -> {
                            Socks5UplinkSelectorBlock(
                                uplinkMode = socks5UplinkMode,
                                onSelectUplinkMode = onSelectSocks5UplinkMode,
                                accentColor = accent,
                                expandedInfoKey = expandedInfoKey,
                                onToggleInfo = onToggleInfo
                            )
                            SettingsRowDivider()
                            SettingsInlineWorkerAccordion(
                                proxyMode = ProxyMode.SOCKS5,
                                useWorkerMtproto = true,
                                onEnableWorkerMtproto = {},
                                onOpenFullWorkerManager = { onOpenWorkerManager(ProxyMode.SOCKS5) },
                                onRestartProxy = onRestartProxy,
                                expandedInfoKey = expandedInfoKey,
                                onToggleInfo = onToggleInfo,
                                accentColor = accent
                            )
                        }

                        SettingsProtocolMode.VPN -> {
                            if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
                                MasqueSettingsSection(
                                    accentColor = accent,
                                    vpnState = vpnState,
                                    onOpenAccountSheet = onOpenMasqueAccountSheet,
                                    onOpenSplitTunnelApps = onOpenSplitTunnelApps,
                                    onOpenDnsRoutingRules = onOpenDnsRoutingRules,
                                    expandedInfoKey = expandedInfoKey,
                                    onToggleInfo = onToggleInfo
                                )
                            } else {
                                VpnUplinkGroupContent(
                                    config = config,
                                    accentColor = accent,
                                    vpnState = vpnState,
                                    isVpnTlsEnabled = isVpnTlsEnabled,
                                    vpnDnsMode = vpnDnsMode,
                                    vpnCustomDnsIps = vpnCustomDnsIps,
                                    vpnSplitTunnelEnabled = vpnSplitTunnelEnabled,
                                    vpnSplitTunnelAllowlist = vpnSplitTunnelAllowlist,
                                    vpnSplitTunnelPackagesCount = vpnSplitTunnelPackagesCount,
                                    onOpenVpnDnsSelector = onOpenVpnDnsSelector,
                                    onOpenSplitTunnelApps = onOpenSplitTunnelApps,
                                    expandedInfoKey = expandedInfoKey,
                                    onToggleInfo = onToggleInfo,
                                    onDeepInfoClick = onDeepInfoClick
                                )
                            }
                        }
                    }
                }
            }
        }

        // ── 3. УМНЫЙ АВТОПИЛОТ И НАСТРОЙКИ РЕЖИМА ──────────────────────────
        var showAutoPilotSheet by rememberSaveable { mutableStateOf(false) }
        val autoPilotEnabled by prefs.autoPilotEnabledFlow.collectAsState()
        val autoPilotStatus by com.mirrly.tgproxy.service.PreflightDiagnosticsEngine.autoPilotStatus.collectAsState()
        LaunchedEffect(isVpnMode) {
            if (!isVpnMode) {
                com.mirrly.tgproxy.service.PreflightDiagnosticsEngine.refreshAutoPilotStatus()
            }
        }
        if (showAutoPilotSheet) {
            AutoPilotCalibrationSheet(onDismiss = { showAutoPilotSheet = false })
        }

        if (!isVpnMode) {
            Column(modifier = Modifier.fillMaxWidth()) {
                SettingsGroupHeader(title = stringResource(R.string.autopilot_sheet_badge))
                SettingsGroupCard {
                    val apStatusText = when (autoPilotStatus?.state) {
                        "running" -> stringResource(R.string.autopilot_status_running, autoPilotStatus?.progressPercent ?: 0)
                        "cached_ready" -> stringResource(R.string.autopilot_status_cached)
                        "timed_out_partial_started" -> stringResource(R.string.autopilot_status_timeout)
                        "completed" -> stringResource(R.string.autopilot_status_done)
                        else -> stringResource(R.string.autopilot_status_idle)
                    }
                    SettingsSwitchRow(
                        rowKey = "net_autopilot_enabled",
                        title = stringResource(R.string.autopilot_switch_title),
                        inlineDesc = stringResource(R.string.autopilot_switch_inline),
                        checked = autoPilotEnabled,
                        onCheckedChange = { checked ->
                            prefs.setAutoPilotEnabled(checked)
                            if (checked) {
                                showAutoPilotSheet = true
                            }
                        },
                        expandedInfoKey = expandedInfoKey,
                        onToggleInfo = onToggleInfo,
                        accentColor = accent,
                        leadingIcon = R.drawable.ic_shield,
                        statusText = apStatusText,
                        statusColor = if (autoPilotEnabled) accent else TextMuted
                    )
                    SettingsRowDivider()
                    SettingsActionRow(
                        rowKey = "net_autopilot_open_sheet",
                        title = stringResource(R.string.autopilot_tab_open_tab_btn),
                        leadingIcon = R.drawable.ic_diag_rtt,
                        accentColor = accent,
                        valueText = if (autoPilotStatus?.isRunning == true) {
                            "${autoPilotStatus?.progressPercent ?: 0}%"
                        } else {
                            null
                        },
                        onClick = onOpenAutopilotTab
                    )
                }
            }
        }

        var isPortKeysExpanded by rememberSaveable { mutableStateOf(false) }
        var isMediaExpanded by rememberSaveable { mutableStateOf(false) }
        var isAdvancedExpanded by rememberSaveable { mutableStateOf(false) }

        val isTlsEnabled by prefs.isTlsEnabledFlow.collectAsState()
        val tlsSplitAllDomains by prefs.isTlsSplitAllDomainsEnabledFlow.collectAsState()
        val wsHttpFallback by prefs.isWsHttpFallbackEnabledFlow.collectAsState()
        val safeSocks5Media by prefs.isSocks5SafeMediaHandshakeEnabledFlow.collectAsState()
        val mediaCdnStripe by prefs.isMediaCdnStripeEnabledFlow.collectAsState()
        val mediaGatewayMode by prefs.mediaGatewayModeFlow.collectAsState()

        val mediaActiveCount = remember(
            tlsSplitAllDomains,
            wsHttpFallback,
            safeSocks5Media,
            mediaCdnStripe,
            mediaGatewayMode
        ) {
            listOf(
                tlsSplitAllDomains,
                wsHttpFallback,
                safeSocks5Media,
                mediaCdnStripe,
                mediaGatewayMode != ProxyConfig.MEDIA_GATEWAY_DEFAULT
            ).count { it }
        }

        val speedLabel = when (selectedSpeedPresetName) {
            SpeedPreset.ECO.name -> stringResource(R.string.settings_speed_eco)
            SpeedPreset.BALANCED.name -> stringResource(R.string.settings_speed_balance)
            SpeedPreset.TURBO.name -> stringResource(R.string.settings_speed_turbo)
            SpeedPreset.ULTRA.name -> stringResource(R.string.settings_speed_ultra)
            else -> stringResource(R.string.settings_speed_auto)
        }

        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_tuning))
            SettingsGroupCard {
                if (!isVpnMode) {
                    val portSummary = if (activeMode == SettingsProtocolMode.SOCKS5) {
                        ":$socks5PortText"
                    } else {
                        ":$portText"
                    }
                    SettingsAccordionRow(
                        title = stringResource(R.string.settings_acc_port_keys),
                        isExpanded = isPortKeysExpanded,
                        onToggleExpand = { isPortKeysExpanded = !isPortKeysExpanded },
                        summaryText = if (!isPortKeysExpanded) portSummary else null,
                        summaryColor = accent,
                        accentColor = accent,
                        leadingIcon = R.drawable.ic_shield
                    ) {
                        PortAndKeysContent(
                            isSocks5 = activeMode == SettingsProtocolMode.SOCKS5,
                            portText = portText,
                            onPortChange = onPortChange,
                            isPortError = isPortError,
                            secretText = secretText,
                            onSecretChange = onSecretChange,
                            showSecret = showSecret,
                            onToggleShowSecret = onToggleShowSecret,
                            onRefreshSecret = onRefreshSecret,
                            socks5PortText = socks5PortText,
                            onSocks5PortChange = onSocks5PortChange,
                            isSocks5PortError = isSocks5PortError,
                            socks5UserText = socks5UserText,
                            onSocks5UserChange = onSocks5UserChange,
                            socks5PassText = socks5PassText,
                            onSocks5PassChange = onSocks5PassChange,
                            showSocks5Pass = showSocks5Pass,
                            onToggleShowSocks5Pass = onToggleShowSocks5Pass,
                            onGenerateSocks5Auth = onGenerateSocks5Auth,
                            onClearSocks5Auth = onClearSocks5Auth,
                            accentColor = accent,
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo
                        )
                    }

                    if (!autoPilotEnabled) {
                        SettingsRowDivider()

                        val mediaSummary = if (mediaActiveCount == 0) {
                            stringResource(R.string.settings_media_summary_off)
                        } else {
                            stringResource(R.string.settings_media_summary_on, mediaActiveCount)
                        }
                        SettingsAccordionRow(
                            title = stringResource(R.string.settings_acc_media),
                            isExpanded = isMediaExpanded,
                            onToggleExpand = { isMediaExpanded = !isMediaExpanded },
                            summaryText = if (!isMediaExpanded) mediaSummary else null,
                            summaryColor = if (mediaActiveCount > 0) accent else TextMuted,
                            accentColor = accent,
                            leadingIcon = R.drawable.ic_diag_media
                        ) {
                            MediaRescueContent(
                                accentColor = accent,
                                tlsSplitAllDomains = tlsSplitAllDomains,
                                wsHttpFallback = wsHttpFallback,
                                safeSocks5Media = safeSocks5Media,
                                mediaCdnStripe = mediaCdnStripe,
                                mediaGatewayMode = mediaGatewayMode,
                                expandedInfoKey = expandedInfoKey,
                                onToggleInfo = onToggleInfo,
                                onDeepInfoClick = onDeepInfoClick
                            )
                        }

                        SettingsRowDivider()
                    }
                }

                if (isVpnMode || !autoPilotEnabled) {
                    val advSummary = if (isVpnMode) {
                        stringResource(R.string.settings_sub_profile)
                    } else {
                        "$speedLabel · ${if (isTlsEnabled) "TLS" else "HTTP"}"
                    }
                    SettingsAccordionRow(
                        title = stringResource(R.string.settings_acc_advanced),
                        isExpanded = isAdvancedExpanded,
                        onToggleExpand = { isAdvancedExpanded = !isAdvancedExpanded },
                        summaryText = if (!isAdvancedExpanded) advSummary else null,
                        summaryColor = TextMuted,
                        accentColor = accent,
                        leadingIcon = R.drawable.ic_diag_formula
                    ) {
                        AdvancedTuningContent(
                            isVpnMode = isVpnMode,
                            isSocks5 = activeMode == SettingsProtocolMode.SOCKS5,
                            config = config,
                            accentColor = accent,
                            selectedSpeedPresetName = selectedSpeedPresetName,
                            onPresetSelect = onPresetSelect,
                            socks5Optimistic = socks5Optimistic,
                            onToggleSocks5Optimistic = onToggleSocks5Optimistic,
                            expandedInfoKey = expandedInfoKey,
                            onToggleInfo = onToggleInfo,
                            onDeepInfoClick = onDeepInfoClick,
                            onRestartProxy = onRestartProxy
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Socks5UplinkSelectorBlock(
    uplinkMode: Int,
    onSelectUplinkMode: (Int) -> Unit,
    accentColor: Color,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val isInfoVisible = expandedInfoKey == "net_socks5_uplink"

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsTitleWithHelp(
            title = stringResource(R.string.settings_socks5_uplink_title),
            accentColor = accentColor,
            isInfoVisible = isInfoVisible,
            onToggleInfo = { onToggleInfo("net_socks5_uplink") },
            clickableTitle = true
        )

        SettingsInlineReveal(
            visible = isInfoVisible,
            description = stringResource(R.string.settings_inline_socks5_uplink),
            accentColor = accentColor
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                0 to stringResource(R.string.settings_socks5_uplink_worker_title),
                1 to stringResource(R.string.settings_socks5_uplink_flowseal_title)
            ).forEach { (mode, title) ->
                val isSelected = uplinkMode == mode
                val chipBorder by animateColorAsState(
                    targetValue = if (isSelected) accentColor else AmoledBorder,
                    animationSpec = tween(180),
                    label = "s5UpBorder_$mode"
                )
                val chipBg by animateColorAsState(
                    targetValue = if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent,
                    animationSpec = tween(180),
                    label = "s5UpBg_$mode"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .background(chipBg)
                        .border(1.dp, chipBorder, RoundedCornerShape(10.dp))
                        .springPress(onClick = {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSelectUplinkMode(mode)
                            }
                        })
                        .padding(vertical = 9.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        fontSize = 11.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) accentColor else TextWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun VpnUplinkGroupContent(
    config: ProxyConfig,
    accentColor: Color,
    vpnState: VpnUiState,
    isVpnTlsEnabled: Boolean,
    vpnDnsMode: VpnDnsMode,
    vpnCustomDnsIps: String,
    vpnSplitTunnelEnabled: Boolean,
    vpnSplitTunnelAllowlist: Boolean,
    vpnSplitTunnelPackagesCount: Int,
    onOpenVpnDnsSelector: () -> Unit,
    onOpenSplitTunnelApps: () -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    onDeepInfoClick: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    var activeAwgStrategy by remember(config.awgStrategyName) { mutableStateOf(config.awgStrategy) }
    var customAwgIniText by remember(config.awgCustomIni) { mutableStateOf(config.awgCustomIni) }

    SettingsSwitchRow(
        rowKey = "net_vpn_tls",
        title = stringResource(R.string.settings_vpn_tls_enabled_title),
        inlineDesc = stringResource(R.string.settings_inline_vpn_tls),
        checked = isVpnTlsEnabled,
        onCheckedChange = { checked ->
            app.prefsManager.setVpnTlsEnabled(checked)
            if (MirrlyVpnService.isRunning || vpnState == VpnUiState.CONNECTED) {
                MirrlyVpnService.restart(context)
            }
        },
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo,
        accentColor = accentColor,
        leadingIcon = R.drawable.ic_shield,
        onMoreDetailsClick = { onDeepInfoClick("vpn_tls_enabled") }
    )

    SettingsRowDivider()

    // AWG Obfuscation Strategy
    val awgInfoVisible = expandedInfoKey == "net_awg_strategy"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsTitleWithHelp(
            title = stringResource(R.string.settings_awg_strategy_label),
            accentColor = accentColor,
            isInfoVisible = awgInfoVisible,
            onToggleInfo = { onToggleInfo("net_awg_strategy") },
            clickableTitle = true
        )

        SettingsInlineReveal(
            visible = awgInfoVisible,
            description = stringResource(R.string.settings_inline_awg_strategy),
            accentColor = accentColor,
            onMoreDetailsClick = { onDeepInfoClick("uplink_modes_info") }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            AwgObfuscationStrategy.entries.forEach { strat ->
                val isSelected = strat == activeAwgStrategy
                val chipLabel = when (strat) {
                    AwgObfuscationStrategy.FAST -> stringResource(R.string.settings_awg_strategy_fast)
                    AwgObfuscationStrategy.BALANCED -> stringResource(R.string.settings_awg_strategy_balanced)
                    AwgObfuscationStrategy.DEEP_STEALTH -> stringResource(R.string.settings_awg_strategy_stealth)
                    AwgObfuscationStrategy.CUSTOM -> stringResource(R.string.settings_awg_strategy_custom)
                }
                val chipBorder by animateColorAsState(
                    targetValue = if (isSelected) accentColor else AmoledBorder,
                    animationSpec = tween(180),
                    label = "awgBorder_${strat.name}"
                )
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                        .border(1.dp, chipBorder, RoundedCornerShape(8.dp))
                        .springPress(onClick = {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                activeAwgStrategy = strat
                                config.awgStrategyName = strat.name
                                app.saveConfig()
                                val awgIni = config.getAmneziaWgConfig(cleanEndpoint = config.effectivePeerEndpoint)
                                NativeProxy.setAwgConfig(awgIni)
                                if (MirrlyVpnService.isRunning || vpnState == VpnUiState.CONNECTED) {
                                    MirrlyVpnService.restart(context)
                                }
                            }
                        })
                        .padding(vertical = 8.dp, horizontal = 3.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = chipLabel,
                        fontSize = 10.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = if (isSelected) accentColor else TextWhite,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = activeAwgStrategy == AwgObfuscationStrategy.CUSTOM,
            enter = expandVertically(tween(200)) + fadeIn(),
            exit = shrinkVertically(tween(160)) + fadeOut()
        ) {
            OutlinedTextField(
                value = customAwgIniText,
                onValueChange = {
                    customAwgIniText = it
                    config.awgCustomIni = it
                    app.saveConfig()
                    if (it.isNotBlank()) {
                        NativeProxy.setAwgConfig(it)
                    }
                },
                placeholder = {
                    Text(
                        text = stringResource(R.string.awg_custom_ini_hint),
                        fontSize = 10.5.sp,
                        color = TextMuted
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 84.dp, max = 148.dp),
                shape = RoundedCornerShape(9.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = accentColor,
                    unfocusedBorderColor = AmoledBorder,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    cursorColor = accentColor
                ),
                textStyle = TextStyle(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 10.5.sp,
                    color = TextWhite
                ),
                maxLines = 7
            )
        }
    }

    SettingsRowDivider()

    val dnsValue = when (vpnDnsMode) {
        VpnDnsMode.CLOUDFLARE -> "Cloudflare 1.1.1.1"
        VpnDnsMode.COMSS_DNS -> "Comss.one"
        VpnDnsMode.GOOGLE -> "Google 8.8.8.8"
        VpnDnsMode.QUAD9 -> "Quad9 9.9.9.9"
        VpnDnsMode.CUSTOM -> {
            val dnsItems = vpnCustomDnsIps.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() }
            when {
                dnsItems.isEmpty() -> stringResource(R.string.vpn_dns_title_custom)
                dnsItems.size == 1 -> dnsItems.first()
                else -> "${dnsItems.first()} · ${dnsItems.size}"
            }
        }
    }
    SettingsActionRow(
        rowKey = "net_vpn_dns",
        title = stringResource(R.string.settings_vpn_dns_row),
        valueText = dnsValue,
        valueColor = accentColor,
        leadingIcon = R.drawable.ic_globe,
        leadingIconTint = accentColor,
        onClick = onOpenVpnDnsSelector
    )

    SettingsRowDivider()

    SettingsSwitchRow(
        rowKey = "net_vpn_split",
        title = stringResource(R.string.settings_vpn_split_row),
        inlineDesc = stringResource(R.string.vpn_splittunnel_desc),
        checked = vpnSplitTunnelEnabled,
        onCheckedChange = { enabled ->
            app.prefsManager.setVpnSplitTunnelEnabled(enabled)
            if (vpnState == VpnUiState.CONNECTED) {
                MirrlyVpnService.restart(context)
            }
        },
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo,
        accentColor = accentColor,
        leadingIcon = R.drawable.ic_split_tunnel
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                false to stringResource(R.string.vpn_split_tunnel_mode_disallow),
                true to stringResource(R.string.vpn_split_tunnel_mode_allow)
            ).forEach { (isAllow, label) ->
                val isSelected = vpnSplitTunnelAllowlist == isAllow
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                        .border(
                            1.dp,
                            if (isSelected) accentColor.copy(alpha = 0.6f) else AmoledBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .springPress(onClick = {
                            if (vpnSplitTunnelAllowlist != isAllow) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                app.prefsManager.setVpnSplitTunnelAllowlist(isAllow)
                                if (vpnState == VpnUiState.CONNECTED) {
                                    MirrlyVpnService.restart(context)
                                }
                            }
                        })
                        .padding(vertical = 8.dp, horizontal = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (isSelected) accentColor else TextMuted,
                        fontSize = 11.5.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, accentColor.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                .springPress(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onOpenSplitTunnelApps()
                })
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.vpn_split_tunnel_apps_btn, vpnSplitTunnelPackagesCount),
                color = TextWhite,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
            Icon(
                painter = painterResource(id = R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = accentColor,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun PortAndKeysContent(
    isSocks5: Boolean,
    portText: String,
    onPortChange: (String) -> Unit,
    isPortError: Boolean,
    secretText: String,
    onSecretChange: (String) -> Unit,
    showSecret: Boolean,
    onToggleShowSecret: () -> Unit,
    onRefreshSecret: () -> Unit,
    socks5PortText: String,
    onSocks5PortChange: (String) -> Unit,
    isSocks5PortError: Boolean,
    socks5UserText: String,
    onSocks5UserChange: (String) -> Unit,
    socks5PassText: String,
    onSocks5PassChange: (String) -> Unit,
    showSocks5Pass: Boolean,
    onToggleShowSocks5Pass: () -> Unit,
    onGenerateSocks5Auth: () -> Unit,
    onClearSocks5Auth: () -> Unit,
    accentColor: Color,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit
) {
    val haptic = LocalHapticFeedback.current

    if (!isSocks5) {
        // MTProto Port
        val portInfoVisible = expandedInfoKey == "port_mtproto"
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_port_mtproto),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = portInfoVisible,
                    onToggleInfo = { onToggleInfo("port_mtproto") },
                    clickableTitle = true,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                PortInputField(
                    value = portText,
                    onValueChange = onPortChange,
                    isError = isPortError,
                    accentColor = accentColor
                )
            }
            if (isPortError) {
                Text(
                    text = stringResource(R.string.settings_port_range_hint),
                    color = Color(0xFFEF4444),
                    fontSize = 11.sp
                )
            }
            SettingsInlineReveal(
                visible = portInfoVisible,
                description = stringResource(R.string.settings_inline_port_mtproto),
                accentColor = accentColor
            )
        }

        SettingsRowDivider()

        // MTProto Secret
        val secretInfoVisible = expandedInfoKey == "secret_mtproto"
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_secret_hex),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = secretInfoVisible,
                    onToggleInfo = { onToggleInfo("secret_mtproto") },
                    clickableTitle = true,
                    modifier = Modifier.weight(1f)
                )

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                            .springPress(onClick = {
                                onToggleShowSecret()
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        Crossfade(targetState = showSecret, animationSpec = tween(160), label = "eyeFade") { isVisible ->
                            Icon(
                                painter = painterResource(id = if (isVisible) R.drawable.ic_eye_slash else R.drawable.ic_eye),
                                contentDescription = null,
                                tint = if (isVisible) accentColor else TextMuted,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .size(30.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                            .springPress(onClick = {
                                onRefreshSecret()
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            painter = painterResource(id = R.drawable.ic_refresh),
                            contentDescription = stringResource(R.string.settings_btn_change_secret),
                            tint = TextWhite,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }

            BasicTextField(
                value = secretText,
                onValueChange = onSecretChange,
                singleLine = true,
                readOnly = true,
                visualTransformation = if (showSecret) VisualTransformation.None else PasswordVisualTransformation(),
                textStyle = TextStyle(
                    color = TextWhite,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 0.5.sp
                ),
                cursorBrush = SolidColor(accentColor),
                decorationBox = { innerTextField ->
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 10.dp),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        innerTextField()
                    }
                }
            )

            SettingsInlineReveal(
                visible = secretInfoVisible,
                description = stringResource(R.string.settings_inline_secret),
                accentColor = accentColor
            )
        }
    } else {
        // SOCKS5 Port
        val s5PortInfoVisible = expandedInfoKey == "port_socks5"
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_port_socks5),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = s5PortInfoVisible,
                    onToggleInfo = { onToggleInfo("port_socks5") },
                    clickableTitle = true,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )

                PortInputField(
                    value = socks5PortText,
                    onValueChange = onSocks5PortChange,
                    isError = isSocks5PortError,
                    accentColor = accentColor
                )
            }
            if (isSocks5PortError) {
                Text(
                    text = stringResource(R.string.settings_port_range_hint),
                    color = Color(0xFFEF4444),
                    fontSize = 11.sp
                )
            }
            SettingsInlineReveal(
                visible = s5PortInfoVisible,
                description = stringResource(R.string.settings_inline_port_socks5),
                accentColor = accentColor
            )
        }

        SettingsRowDivider()

        // SOCKS5 Auth
        val hasAuth = socks5UserText.isNotBlank() || socks5PassText.isNotBlank()
        val authInfoVisible = expandedInfoKey == "socks5_auth"
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsTitleWithHelp(
                title = stringResource(R.string.settings_socks5_auth_title),
                fontSize = 13.sp,
                accentColor = accentColor,
                isInfoVisible = authInfoVisible,
                onToggleInfo = { onToggleInfo("socks5_auth") },
                clickableTitle = true
            )

            SettingsInlineReveal(
                visible = authInfoVisible,
                description = stringResource(R.string.settings_inline_socks5_auth),
                accentColor = accentColor
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_login),
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.width(66.dp)
                )
                BasicTextField(
                    value = socks5UserText,
                    onValueChange = onSocks5UserChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextWhite,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier.weight(1f),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 9.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (socks5UserText.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.settings_login_open_desc),
                                    color = TextMuted.copy(alpha = 0.6f),
                                    fontSize = 11.5.sp
                                )
                            }
                            innerTextField()
                        }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_password),
                    color = TextMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.width(66.dp)
                )
                BasicTextField(
                    value = socks5PassText,
                    onValueChange = onSocks5PassChange,
                    singleLine = true,
                    visualTransformation = if (showSocks5Pass) VisualTransformation.None else PasswordVisualTransformation(),
                    textStyle = TextStyle(
                        color = TextWhite,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier.weight(1f),
                    decorationBox = { innerTextField ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                .padding(start = 9.dp, end = 4.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    if (socks5PassText.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.settings_password_open_desc),
                                            color = TextMuted.copy(alpha = 0.6f),
                                            fontSize = 11.5.sp
                                        )
                                    }
                                    innerTextField()
                                }
                                IconButton(
                                    onClick = {
                                        onToggleShowSocks5Pass()
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    },
                                    modifier = Modifier.size(24.dp)
                                ) {
                                    Crossfade(targetState = showSocks5Pass, animationSpec = tween(160), label = "s5EyeFade") { isVisible ->
                                        Icon(
                                            painter = painterResource(id = if (isVisible) R.drawable.ic_eye_slash else R.drawable.ic_eye),
                                            contentDescription = null,
                                            tint = if (isVisible) accentColor else TextMuted,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                        .springPress(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onGenerateSocks5Auth()
                        }),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.settings_btn_generate_creds),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = accentColor
                    )
                }

                if (hasAuth) {
                    Box(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onClearSocks5Auth()
                            })
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.settings_btn_clear),
                            color = TextWhite,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PortInputField(
    value: String,
    onValueChange: (String) -> Unit,
    isError: Boolean,
    accentColor: Color
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = TextStyle(
            color = if (isError) Color(0xFFEF4444) else TextWhite,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            textAlign = TextAlign.Center
        ),
        cursorBrush = SolidColor(if (isError) Color(0xFFEF4444) else accentColor),
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .width(76.dp)
                    .height(34.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(
                        width = 1.dp,
                        color = if (isError) Color(0xFFEF4444) else AmoledBorder,
                        shape = RoundedCornerShape(10.dp)
                    )
                    .padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                innerTextField()
            }
        }
    )
}

@Composable
private fun MediaRescueContent(
    accentColor: Color,
    tlsSplitAllDomains: Boolean,
    wsHttpFallback: Boolean,
    safeSocks5Media: Boolean,
    mediaCdnStripe: Boolean,
    mediaGatewayMode: Int,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    onDeepInfoClick: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val config = app.config
    val autoPilotEnabled by prefs.autoPilotEnabledFlow.collectAsState()
    val lockedHint = stringResource(R.string.autopilot_manual_locked_hint)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, AmoledBorder.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
    ) {
        SettingsSwitchRow(
            rowKey = "media_tls_split",
            title = stringResource(R.string.settings_media_tls_split_all_title),
            inlineDesc = stringResource(R.string.settings_inline_media_tls_split),
            checked = tlsSplitAllDomains,
            onCheckedChange = { checked ->
                prefs.setTlsSplitAllDomainsEnabled(checked)
                app.saveConfig()
            },
            expandedInfoKey = expandedInfoKey,
            onToggleInfo = onToggleInfo,
            accentColor = accentColor,
            enabled = !autoPilotEnabled,
            lockedHint = lockedHint
        )
        SettingsRowDivider()
        SettingsSwitchRow(
            rowKey = "media_http_fallback",
            title = stringResource(R.string.settings_media_http_fallback_title),
            inlineDesc = stringResource(R.string.settings_inline_media_http_fallback),
            checked = wsHttpFallback,
            onCheckedChange = { checked ->
                prefs.setWsHttpFallbackEnabled(checked)
                app.saveConfig()
            },
            expandedInfoKey = expandedInfoKey,
            onToggleInfo = onToggleInfo,
            accentColor = accentColor,
            enabled = !autoPilotEnabled,
            lockedHint = lockedHint
        )
        SettingsRowDivider()
        SettingsSwitchRow(
            rowKey = "media_safe_socks5",
            title = stringResource(R.string.settings_media_safe_socks5_title),
            inlineDesc = stringResource(R.string.settings_inline_media_safe_socks5),
            checked = safeSocks5Media,
            onCheckedChange = { checked ->
                prefs.setSocks5SafeMediaHandshakeEnabled(checked)
                app.saveConfig()
            },
            expandedInfoKey = expandedInfoKey,
            onToggleInfo = onToggleInfo,
            accentColor = accentColor,
            enabled = !autoPilotEnabled,
            lockedHint = lockedHint
        )
        SettingsRowDivider()
        SettingsSwitchRow(
            rowKey = "media_cdn_stripe",
            title = stringResource(R.string.settings_media_cdn_stripe_title),
            inlineDesc = stringResource(R.string.settings_inline_media_cdn_stripe),
            checked = mediaCdnStripe,
            onCheckedChange = { checked ->
                prefs.setMediaCdnStripeEnabled(checked)
                app.saveConfig()
            },
            expandedInfoKey = expandedInfoKey,
            onToggleInfo = onToggleInfo,
            accentColor = accentColor,
            enabled = !autoPilotEnabled,
            lockedHint = lockedHint
        )
        SettingsRowDivider()

        val gwInfoVisible = expandedInfoKey == "media_gateway"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTitleWithHelp(
                title = stringResource(R.string.settings_media_gateway_title),
                fontSize = 13.sp,
                accentColor = accentColor,
                isInfoVisible = gwInfoVisible,
                onToggleInfo = { onToggleInfo("media_gateway") },
                clickableTitle = true
            )

            SettingsInlineReveal(
                visible = gwInfoVisible,
                description = stringResource(R.string.settings_inline_media_gateway),
                accentColor = accentColor,
                onMoreDetailsClick = { onDeepInfoClick("media_rescue_info") }
            )

            val gatewayOptions = listOf(
                ProxyConfig.MEDIA_GATEWAY_DEFAULT to stringResource(R.string.settings_media_gateway_opt_default),
                ProxyConfig.MEDIA_GATEWAY_FLOWSEAL_220 to stringResource(R.string.settings_media_gateway_opt_220),
                ProxyConfig.MEDIA_GATEWAY_PASSTHROUGH to stringResource(R.string.settings_media_gateway_opt_passthrough)
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                gatewayOptions.forEach { (modeCode, label) ->
                    val isSelected = mediaGatewayMode == modeCode
                    val border by animateColorAsState(
                        targetValue = if (isSelected) accentColor.copy(alpha = 0.65f) else AmoledBorder,
                        animationSpec = tween(160),
                        label = "gwBorder_$modeCode"
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, border, RoundedCornerShape(10.dp))
                            .springPress(onClick = {
                                if (!autoPilotEnabled && mediaGatewayMode != modeCode) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    prefs.setMediaGatewayMode(modeCode)
                                    app.saveConfig()
                                }
                            })
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) accentColor else TextWhite,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, accentColor.copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                .springPress(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    NativeProxy.resetNetworkSockets()
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_media_sockets_reconnected),
                        Toast.LENGTH_SHORT
                    ).show()
                }),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.settings_media_reconnect_btn),
                color = accentColor,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .height(38.dp)
                .clip(RoundedCornerShape(10.dp))
                .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                .springPress(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    prefs.resetMediaRescueSettingsToDefaults(config)
                    app.saveConfig()
                    Toast.makeText(
                        context,
                        context.getString(R.string.toast_media_rescue_reset),
                        Toast.LENGTH_SHORT
                    ).show()
                }),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.settings_media_reset_btn),
                color = TextWhite,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
private fun AdvancedTuningContent(
    isVpnMode: Boolean,
    isSocks5: Boolean,
    config: ProxyConfig,
    accentColor: Color,
    selectedSpeedPresetName: String,
    onPresetSelect: (SpeedPreset) -> Unit,
    socks5Optimistic: Boolean,
    onToggleSocks5Optimistic: (Boolean) -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    onDeepInfoClick: (String) -> Unit,
    onRestartProxy: () -> Unit,
    onOpenAutopilotTab: () -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager

    val forceMobileMode by prefs.forceMobileModeFlow.collectAsState()
    val dialThrottling by prefs.dialThrottlingFlow.collectAsState()
    val autoPilotEnabled by prefs.autoPilotEnabledFlow.collectAsState()
    val lockedHint = stringResource(R.string.autopilot_manual_locked_hint)
    var isAdaptiveQoSEnabled by remember(config.isAdaptiveQoSEnabled) {
        mutableStateOf(config.isAdaptiveQoSEnabled)
    }
    var nagleModeState by remember(config.nagleMode) { mutableStateOf(config.nagleMode) }
    val isTlsEnabled by prefs.isTlsEnabledFlow.collectAsState()
    val isTlsRecordPaddingEnabled by prefs.isTlsRecordPaddingEnabledFlow.collectAsState()
    val isFlowsealPerDcEnabled by prefs.isFlowsealPerDcEnabledFlow.collectAsState()
    var happyEyeballsDelay by remember(config.happyEyeballsDelayMs) {
        mutableStateOf(config.happyEyeballsDelayMs)
    }
    var ipFamilyPref by remember(config.ipFamilyPreferenceName) {
        mutableStateOf(config.ipFamilyPreferenceName)
    }
    var customAnycastEndpoint by remember(config.warpUserEndpointOverride) {
        mutableStateOf(config.warpUserEndpointOverride)
    }
    var keepAliveSeconds by remember(config.webSocketKeepAliveSeconds) {
        mutableStateOf(config.webSocketKeepAliveSeconds)
    }

    var flowsealDcConfig by remember { mutableStateOf<FlowsealDcConfigStatus?>(null) }
    LaunchedEffect(isFlowsealPerDcEnabled, isVpnMode) {
        if (isVpnMode || !isFlowsealPerDcEnabled) {
            flowsealDcConfig = null
            return@LaunchedEffect
        }
        while (true) {
            flowsealDcConfig = withContext(Dispatchers.IO) {
                NativeProxy.getFlowsealDcConfig()
            }
            delay(2000L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, AmoledBorder.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
    ) {
        if (!isVpnMode) {
            SettingsSwitchRow(
                rowKey = "adv_force_mobile",
                title = stringResource(R.string.settings_force_mobile_title),
                inlineDesc = stringResource(R.string.settings_inline_force_mobile),
                checked = forceMobileMode,
                onCheckedChange = { prefs.setForceMobileModeEnabled(it) },
                expandedInfoKey = expandedInfoKey,
                onToggleInfo = onToggleInfo,
                accentColor = accentColor,
                enabled = !autoPilotEnabled,
                lockedHint = lockedHint
            )
            SettingsRowDivider()
            SettingsSwitchRow(
                rowKey = "adv_dial_throttling",
                title = stringResource(R.string.settings_dial_throttling_title),
                inlineDesc = stringResource(R.string.settings_inline_dial_throttling),
                checked = dialThrottling,
                onCheckedChange = { prefs.setDialThrottlingEnabled(it) },
                expandedInfoKey = expandedInfoKey,
                onToggleInfo = onToggleInfo,
                accentColor = accentColor,
                enabled = !autoPilotEnabled,
                lockedHint = lockedHint
            )
            SettingsRowDivider()
            if (isSocks5) {
                SettingsSwitchRow(
                    rowKey = "adv_s5_optimistic",
                    title = stringResource(R.string.settings_socks5_optimistic_title),
                    inlineDesc = stringResource(R.string.settings_inline_socks5_optimistic),
                    checked = socks5Optimistic,
                    onCheckedChange = onToggleSocks5Optimistic,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accentColor
                )
                SettingsRowDivider()
            }
        }

        SettingsSwitchRow(
            rowKey = "adv_qos",
            title = stringResource(R.string.settings_qos_title),
            inlineDesc = stringResource(R.string.settings_inline_qos),
            checked = isAdaptiveQoSEnabled,
            onCheckedChange = { checked ->
                isAdaptiveQoSEnabled = checked
                config.isAdaptiveQoSEnabled = checked
                app.saveConfig()
                app.proxyServer.setAdaptiveQoSEnabled(checked)
            },
            expandedInfoKey = expandedInfoKey,
            onToggleInfo = onToggleInfo,
            accentColor = accentColor,
            enabled = isVpnMode || !autoPilotEnabled,
            lockedHint = if (!isVpnMode) lockedHint else null
        )

        if (!isVpnMode) {
            SettingsRowDivider()

            // WsPool SpeedPreset
            val wsPoolInfoVisible = expandedInfoKey == "adv_wspool"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_wspool_modes),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = wsPoolInfoVisible,
                    onToggleInfo = { onToggleInfo("adv_wspool") },
                    clickableTitle = true
                )

                SettingsInlineReveal(
                    visible = wsPoolInfoVisible,
                    description = stringResource(R.string.settings_inline_wspool),
                    accentColor = accentColor
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    SpeedPreset.entries.forEach { preset ->
                        val isSelected = selectedSpeedPresetName == preset.name
                        val titleText = when (preset) {
                            SpeedPreset.ECO -> stringResource(R.string.settings_speed_eco)
                            SpeedPreset.BALANCED -> stringResource(R.string.settings_speed_balance)
                            SpeedPreset.TURBO -> stringResource(R.string.settings_speed_turbo)
                            SpeedPreset.ULTRA -> stringResource(R.string.settings_speed_ultra)
                            SpeedPreset.AUTO -> stringResource(R.string.settings_speed_auto)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSelected) accentColor else AmoledBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .springPress(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    onPresetSelect(preset)
                                })
                                .padding(vertical = 7.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = titleText,
                                fontSize = 10.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) accentColor else TextWhite,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            SettingsRowDivider()

            // Nagle Algorithm
            val nagleInfoVisible = expandedInfoKey == "adv_nagle"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_nagle_title),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = nagleInfoVisible,
                    onToggleInfo = { onToggleInfo("adv_nagle") },
                    clickableTitle = true
                )

                SettingsInlineReveal(
                    visible = nagleInfoVisible,
                    description = stringResource(R.string.settings_inline_nagle),
                    accentColor = accentColor,
                    extraHint = if (nagleModeState == NagleMode.DISABLED) stringResource(R.string.settings_nagle_warning) else null,
                    extraHintColor = Color(0xFFFFB300)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(NagleMode.ENABLED, NagleMode.DISABLED).forEach { mode ->
                        val isSelected = nagleModeState == mode
                        val modeColor = if (mode == NagleMode.DISABLED) Color(0xFFFFB300) else accentColor
                        val label = when (mode) {
                            NagleMode.ENABLED -> stringResource(R.string.settings_nagle_on)
                            NagleMode.DISABLED -> stringResource(R.string.settings_nagle_off)
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) modeColor.copy(alpha = 0.12f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSelected) modeColor else AmoledBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .springPress(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    nagleModeState = mode
                                    config.nagleMode = mode
                                    prefs.setTcpNoDelayUserOverride(mode)
                                    app.proxyServer.setNagleMode(mode)
                                    app.saveConfig()
                                })
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) modeColor else TextWhite
                            )
                        }
                    }
                }
            }

            SettingsRowDivider()

            SettingsSwitchRow(
                rowKey = "adv_tls",
                title = stringResource(R.string.settings_tls_enabled_title),
                inlineDesc = stringResource(R.string.settings_inline_tls_enabled),
                checked = isTlsEnabled,
                onCheckedChange = { checked ->
                    prefs.setTlsEnabled(checked)
                    onRestartProxy()
                },
                expandedInfoKey = expandedInfoKey,
                onToggleInfo = onToggleInfo,
                accentColor = accentColor,
                enabled = !autoPilotEnabled,
                lockedHint = lockedHint,
                onMoreDetailsClick = { onDeepInfoClick("tls_enabled") }
            )

            SettingsRowDivider()

            SettingsSwitchRow(
                rowKey = "adv_tls_padding",
                title = stringResource(R.string.settings_tls_record_padding_title),
                inlineDesc = stringResource(R.string.settings_inline_tls_padding),
                checked = isTlsRecordPaddingEnabled,
                onCheckedChange = { checked ->
                    prefs.setTlsRecordPaddingEnabled(checked)
                    app.saveConfig()
                },
                expandedInfoKey = expandedInfoKey,
                onToggleInfo = onToggleInfo,
                accentColor = accentColor,
                enabled = !autoPilotEnabled,
                lockedHint = lockedHint
            )

            SettingsRowDivider()

            SettingsSwitchRow(
                rowKey = "adv_flowseal_per_dc",
                title = stringResource(R.string.settings_flowseal_per_dc_title),
                inlineDesc = stringResource(R.string.settings_inline_flowseal_per_dc),
                checked = isFlowsealPerDcEnabled,
                onCheckedChange = { checked ->
                    prefs.setFlowsealPerDcEnabled(checked)
                    app.saveConfig()
                },
                expandedInfoKey = expandedInfoKey,
                onToggleInfo = onToggleInfo,
                accentColor = accentColor,
                enabled = !autoPilotEnabled,
                lockedHint = lockedHint,
                onMoreDetailsClick = { onDeepInfoClick("flowseal_per_dc") }
            ) {
                val routes = flowsealDcConfig?.activeRoutes.orEmpty()
                val mediaLabel = stringResource(R.string.settings_flowseal_per_dc_media_tag)
                val chatLabel = stringResource(R.string.settings_flowseal_per_dc_chat_tag)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, accentColor.copy(alpha = 0.3f), RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = stringResource(R.string.settings_flowseal_per_dc_active_routes_title),
                        color = accentColor,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 11.5.sp
                    )
                    if (routes.isEmpty()) {
                        Text(
                            text = stringResource(R.string.settings_flowseal_per_dc_waiting),
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    } else {
                        routes.forEach { route ->
                            val slotTag = if (route.isMedia) mediaLabel else chatLabel
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "DC${route.dcId} · $slotTag",
                                    color = TextWhite,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = route.domain,
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            SettingsRowDivider()

            // WS KeepAlive
            val kaInfoVisible = expandedInfoKey == "adv_ws_keepalive"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.settings_ws_keepalive_title),
                    fontSize = 13.sp,
                    accentColor = accentColor,
                    isInfoVisible = kaInfoVisible,
                    onToggleInfo = { onToggleInfo("adv_ws_keepalive") },
                    clickableTitle = true
                )
                SettingsInlineReveal(
                    visible = kaInfoVisible,
                    description = stringResource(R.string.settings_inline_ws_keepalive),
                    accentColor = accentColor
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(15, 30, 60, 120).forEach { seconds ->
                        val isSelected = keepAliveSeconds == seconds
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                                .border(
                                    1.dp,
                                    if (isSelected) accentColor else AmoledBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .springPress(onClick = {
                                    if (!autoPilotEnabled) {
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        keepAliveSeconds = seconds
                                        config.webSocketKeepAliveSeconds = seconds
                                        prefs.setSocketKeepAliveSeconds(seconds)
                                        app.proxyServer.applyAdvancedNetworkSettings(webSocketKeepAliveSeconds = seconds)
                                        app.saveConfig()
                                    }
                                })
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.unit_sec_format, seconds),
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                color = if (isSelected) accentColor else TextWhite
                            )
                        }
                    }
                }
            }
        }

        SettingsRowDivider()

        // Happy Eyeballs Delay
        val heInfoVisible = expandedInfoKey == "adv_happy_eyeballs"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTitleWithHelp(
                title = stringResource(R.string.settings_happy_eyeballs_title),
                fontSize = 13.sp,
                accentColor = accentColor,
                isInfoVisible = heInfoVisible,
                onToggleInfo = { onToggleInfo("adv_happy_eyeballs") },
                clickableTitle = true
            )
            SettingsInlineReveal(
                visible = heInfoVisible,
                description = stringResource(R.string.settings_inline_happy_eyeballs),
                accentColor = accentColor
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(100L, 200L, 300L).forEach { delayMs ->
                    val isSelected = happyEyeballsDelay == delayMs
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                            .border(
                                1.dp,
                                if (isSelected) accentColor else AmoledBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .springPress(onClick = {
                                if (!autoPilotEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    happyEyeballsDelay = delayMs
                                    config.happyEyeballsDelayMs = delayMs
                                    prefs.setHappyEyeballsDelayMs(delayMs)
                                    app.proxyServer.applyAdvancedNetworkSettings(happyEyeballsDelayMs = delayMs)
                                    app.saveConfig()
                                }
                            })
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.unit_ms_format, delayMs),
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) accentColor else TextWhite
                        )
                    }
                }
            }
        }

        SettingsRowDivider()

        // IP Family Preference
        val ipInfoVisible = expandedInfoKey == "adv_ip_family"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTitleWithHelp(
                title = stringResource(R.string.settings_ip_family_title),
                fontSize = 13.sp,
                accentColor = accentColor,
                isInfoVisible = ipInfoVisible,
                onToggleInfo = { onToggleInfo("adv_ip_family") },
                clickableTitle = true
            )
            SettingsInlineReveal(
                visible = ipInfoVisible,
                description = stringResource(R.string.settings_inline_ip_family),
                accentColor = accentColor
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    "IPV4_ONLY" to stringResource(R.string.settings_ip_family_v4),
                    "DUAL_STACK" to stringResource(R.string.settings_ip_family_dual),
                    "IPV6_FIRST" to stringResource(R.string.settings_ip_family_v6)
                ).forEach { (prefKey, label) ->
                    val isSelected = ipFamilyPref == prefKey
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                            .border(
                                1.dp,
                                if (isSelected) accentColor else AmoledBorder,
                                RoundedCornerShape(8.dp)
                            )
                            .springPress(onClick = {
                                if (!autoPilotEnabled) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    ipFamilyPref = prefKey
                                    config.ipFamilyPreferenceName = prefKey
                                    prefs.setIpFamilyPreference(prefKey)
                                    app.proxyServer.applyAdvancedNetworkSettings(
                                        ipFamilyPreference = config.ipFamilyPreference
                                    )
                                    app.saveConfig()
                                }
                            })
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 10.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) accentColor else TextWhite,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        SettingsRowDivider()

        // Custom Anycast Endpoint
        val anycastInfoVisible = expandedInfoKey == "adv_anycast"
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SettingsTitleWithHelp(
                title = stringResource(R.string.settings_warp_anycast_title),
                fontSize = 13.sp,
                accentColor = accentColor,
                isInfoVisible = anycastInfoVisible,
                onToggleInfo = { onToggleInfo("adv_anycast") },
                clickableTitle = true
            )
            SettingsInlineReveal(
                visible = anycastInfoVisible,
                description = stringResource(R.string.settings_inline_warp_anycast),
                accentColor = accentColor
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BasicTextField(
                    value = customAnycastEndpoint,
                    onValueChange = { newValue ->
                        customAnycastEndpoint = newValue
                        config.warpUserEndpointOverride = newValue.trim()
                        if (config.isVpnAnyWarpUplink) {
                            app.proxyServer.applyWarpEndpoint(config.warpUserEndpointOverride)
                        }
                        app.saveConfig()
                    },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = TextWhite,
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace
                    ),
                    cursorBrush = SolidColor(accentColor),
                    decorationBox = { inner ->
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (customAnycastEndpoint.isEmpty()) {
                                Text(
                                    text = config.warpPeerEndpoint.ifEmpty { "188.114.96.1:8095" },
                                    color = TextMuted.copy(alpha = 0.80f),
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier.weight(1f)
                )

                if (customAnycastEndpoint.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                customAnycastEndpoint = ""
                                config.warpUserEndpointOverride = ""
                                if (config.isVpnAnyWarpUplink) {
                                    app.proxyServer.applyWarpEndpoint(config.warpPeerEndpoint)
                                }
                                app.saveConfig()
                            })
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.action_reset),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextMuted
                        )
                    }
                }
            }
        }
    }

    // Explicit Reset Tuning Action
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                prefs.resetAdvancedSettingsToDefaults(config)
                app.saveConfig()
                app.proxyServer.applyAdvancedNetworkSettings()
                app.proxyServer.applyBufferSizeBytes(config.bufferSizeBytes)
                happyEyeballsDelay = config.happyEyeballsDelayMs
                ipFamilyPref = config.ipFamilyPreferenceName
                customAnycastEndpoint = config.warpUserEndpointOverride
                keepAliveSeconds = config.webSocketKeepAliveSeconds
                onRestartProxy()
                Toast.makeText(
                    context,
                    context.getString(R.string.toast_advanced_settings_reverted),
                    Toast.LENGTH_SHORT
                ).show()
            }),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = stringResource(R.string.settings_advanced_btn_reset_defaults),
            color = TextMuted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

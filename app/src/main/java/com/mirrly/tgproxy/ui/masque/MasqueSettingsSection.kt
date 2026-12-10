/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.ui.masque

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.masque.MasquePreferences
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.ui.InertialSpringSwitch
import com.mirrly.tgproxy.ui.SettingsActionRow
import com.mirrly.tgproxy.ui.SettingsHelpButton
import com.mirrly.tgproxy.ui.SettingsInlineReveal
import com.mirrly.tgproxy.ui.SettingsRowDivider
import com.mirrly.tgproxy.ui.SettingsSwitchRow
import com.mirrly.tgproxy.ui.SettingsTitleWithHelp
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.VpnUiState
import com.mirrly.tgproxy.ui.theme.springPress

@Composable
fun MasqueSettingsSection(
    accentColor: Color,
    vpnState: VpnUiState,
    onOpenAccountSheet: () -> Unit,
    onOpenSplitTunnelApps: () -> Unit,
    onOpenDnsRoutingRules: () -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val masquePrefs = remember { MasquePreferences.getInstance(context) }

    val transportPolicy by masquePrefs.transportPolicyFlow.collectAsState()
    val chromeFingerprint by masquePrefs.chromeFingerprintFlow.collectAsState()
    val congestionControl by masquePrefs.congestionControlFlow.collectAsState()
    val allowLan by masquePrefs.allowLanFlow.collectAsState()
    val splitEnabled by masquePrefs.splitTunnelEnabledFlow.collectAsState()
    val splitAllowlist by masquePrefs.splitTunnelAllowlistFlow.collectAsState()
    val splitPackages by masquePrefs.splitTunnelPackagesFlow.collectAsState()

    val dnsMode by masquePrefs.dnsModeFlow.collectAsState()
    val dnsPreset by masquePrefs.dnsPresetFlow.collectAsState()
    val customDnsEndpoint by masquePrefs.customDnsEndpointFlow.collectAsState()
    val gamesDnsPreset by masquePrefs.gamesDnsPresetFlow.collectAsState()
    val gamesCustomDnsEndpoint by masquePrefs.gamesCustomDnsEndpointFlow.collectAsState()
    val enabledCategories by masquePrefs.enabledDnsCategoriesFlow.collectAsState()
    val customSmartDomains by masquePrefs.customSmartDomainsFlow.collectAsState()
    val domainDnsRules by masquePrefs.domainDnsRulesFlow.collectAsState()
    val appDnsRules by masquePrefs.appDnsRulesFlow.collectAsState()
    val vpnStatus by MasqueVpnService.vpnStatus.collectAsState()

    var customDnsDraft by rememberSaveable(customDnsEndpoint) { mutableStateOf(customDnsEndpoint) }
    var gamesDnsExpanded by rememberSaveable { mutableStateOf(false) }
    var customGamesDnsDraft by rememberSaveable(gamesCustomDnsEndpoint) { mutableStateOf(gamesCustomDnsEndpoint) }

    fun restartIfConnected() {
        if (MasqueVpnService.isRunning || vpnState == VpnUiState.CONNECTED) {
            MasqueVpnService.restart(context)
        }
    }

    // 1. MASQUE Transport selector
    val transportInfoVisible = expandedInfoKey == "masque_transport"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsTitleWithHelp(
            title = stringResource(R.string.masque_settings_transport_label),
            accentColor = accentColor,
            isInfoVisible = transportInfoVisible,
            onToggleInfo = { onToggleInfo("masque_transport") },
            clickableTitle = true
        )
        SettingsInlineReveal(
            visible = transportInfoVisible,
            description = stringResource(R.string.masque_settings_transport_inline),
            accentColor = accentColor
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                MasquePreferences.TRANSPORT_AUTO to stringResource(R.string.masque_settings_transport_auto),
                MasquePreferences.TRANSPORT_HTTP3 to stringResource(R.string.masque_settings_transport_h3),
                MasquePreferences.TRANSPORT_HTTP2 to stringResource(R.string.masque_settings_transport_h2)
            ).forEach { (id, label) ->
                MasqueSegmentedChip(
                    label = label,
                    isSelected = transportPolicy == id,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        masquePrefs.setTransportPolicy(id)
                        restartIfConnected()
                    }
                )
            }
        }
    }

    SettingsRowDivider()

    // 2. Smart AI-DNS & Geo-Unblock
    val dnsInfoVisible = expandedInfoKey == "masque_dns"
    val presetTargetLabel = when (dnsPreset) {
        MasquePreferences.DNS_PRESET_WEBSHIFT -> "d.webshiftvpn.ru"
        MasquePreferences.DNS_PRESET_MALW -> "dns.malw.link"
        MasquePreferences.DNS_PRESET_DNS_AI -> "dns.dns-ai.ru"
        MasquePreferences.DNS_PRESET_MAGICDNS -> "magicdns.ru"
        MasquePreferences.DNS_PRESET_ASTRACAT -> "dns.astracat.ru"
        MasquePreferences.DNS_PRESET_CUSTOM -> customDnsEndpoint.ifBlank { "d.webshiftvpn.ru" }
        else -> "d.webshiftvpn.ru · malw"
    }
    val liveDnsLine = when {
        dnsMode == MasquePreferences.DNS_MODE_STANDARD -> "1.1.1.1"
        vpnState == VpnUiState.CONNECTED && vpnStatus.activeDnsProvider.isNotBlank() -> {
            val rtt = vpnStatus.dnsLatencyMs
            if (rtt != null && rtt > 0) {
                stringResource(R.string.masque_dns_status_live, vpnStatus.activeDnsProvider, rtt)
            } else {
                stringResource(R.string.masque_dns_status_live_no_rtt, vpnStatus.activeDnsProvider)
            }
        }
        else -> stringResource(R.string.masque_dns_status_ready, presetTargetLabel)
    }
    val gamesTargetLabel = when (gamesDnsPreset) {
        MasquePreferences.DNS_PRESET_NULLSPROXY -> "Null's Proxy"
        MasquePreferences.DNS_PRESET_WEBSHIFT -> "WebShift"
        MasquePreferences.DNS_PRESET_GAME_AUTO -> stringResource(R.string.masque_dns_preset_game_auto)
        MasquePreferences.DNS_PRESET_CUSTOM -> gamesCustomDnsEndpoint.ifBlank { stringResource(R.string.masque_dns_preset_custom) }
        else -> "Null's Proxy"
    }
    val liveGamesLine = when {
        vpnState == VpnUiState.CONNECTED && vpnStatus.activeGameDnsProvider.isNotBlank() -> {
            val rtt = vpnStatus.gameDnsLatencyMs
            if (rtt != null && rtt > 0) {
                stringResource(R.string.masque_dns_games_status_live, vpnStatus.activeGameDnsProvider, rtt)
            } else {
                stringResource(R.string.masque_dns_games_status_ready, vpnStatus.activeGameDnsProvider)
            }
        }
        else -> stringResource(R.string.masque_dns_games_status_ready, gamesTargetLabel)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SettingsTitleWithHelp(
                    title = stringResource(R.string.masque_settings_dns_label),
                    accentColor = accentColor,
                    isInfoVisible = dnsInfoVisible,
                    onToggleInfo = { onToggleInfo("masque_dns") },
                    clickableTitle = true
                )
            }
            Text(
                text = liveDnsLine,
                color = if (dnsMode != MasquePreferences.DNS_MODE_STANDARD) accentColor else TextMuted,
                fontSize = 10.5.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        SettingsInlineReveal(
            visible = dnsInfoVisible,
            description = stringResource(R.string.masque_settings_dns_inline),
            accentColor = accentColor
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                MasquePreferences.DNS_MODE_STANDARD to stringResource(R.string.masque_dns_mode_standard),
                MasquePreferences.DNS_MODE_SMART to stringResource(R.string.masque_dns_mode_smart),
                MasquePreferences.DNS_MODE_FULL to stringResource(R.string.masque_dns_mode_full)
            ).forEach { (modeId, label) ->
                MasqueSegmentedChip(
                    label = label,
                    isSelected = dnsMode == modeId,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        masquePrefs.setDnsMode(modeId)
                        restartIfConnected()
                    }
                )
            }
        }

        AnimatedVisibility(
            visible = dnsMode != MasquePreferences.DNS_MODE_STANDARD,
            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = stringResource(R.string.masque_dns_preset_label),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1
                )

                // Row 1 of Smart DNS server presets (3 balanced chips)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        MasquePreferences.DNS_PRESET_AUTO to stringResource(R.string.masque_dns_preset_auto),
                        MasquePreferences.DNS_PRESET_WEBSHIFT to stringResource(R.string.masque_dns_preset_webshift),
                        MasquePreferences.DNS_PRESET_MALW to stringResource(R.string.masque_dns_preset_malw)
                    ).forEach { (presetId, label) ->
                        MasqueSegmentedChip(
                            label = label,
                            isSelected = dnsPreset == presetId,
                            accentColor = accentColor,
                            modifier = Modifier.weight(1f),
                            fontSizeSp = 11f,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                masquePrefs.setDnsPreset(presetId)
                                restartIfConnected()
                            }
                        )
                    }
                }

                // Row 2 of Smart DNS server presets (4 compact chips)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    listOf(
                        MasquePreferences.DNS_PRESET_DNS_AI to stringResource(R.string.masque_dns_preset_dns_ai),
                        MasquePreferences.DNS_PRESET_MAGICDNS to stringResource(R.string.masque_dns_preset_magicdns),
                        MasquePreferences.DNS_PRESET_ASTRACAT to stringResource(R.string.masque_dns_preset_astracat),
                        MasquePreferences.DNS_PRESET_CUSTOM to stringResource(R.string.masque_dns_preset_custom)
                    ).forEach { (presetId, label) ->
                        MasqueSegmentedChip(
                            label = label,
                            isSelected = dnsPreset == presetId,
                            accentColor = accentColor,
                            modifier = Modifier.weight(1f),
                            fontSizeSp = 10.5f,
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                masquePrefs.setDnsPreset(presetId)
                                if (presetId != MasquePreferences.DNS_PRESET_CUSTOM || customDnsEndpoint.isNotBlank()) {
                                    restartIfConnected()
                                }
                            }
                        )
                    }
                }

                // Inline Custom DoH / DoT endpoint field (Zero-Popup)
                AnimatedVisibility(
                    visible = dnsPreset == MasquePreferences.DNS_PRESET_CUSTOM,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                ) {
                    val commitCustomEndpoint = {
                        val trimmed = customDnsDraft.trim()
                        if (trimmed.isNotEmpty() && trimmed != customDnsEndpoint) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            masquePrefs.setCustomDnsEndpoint(trimmed)
                            focusManager.clearFocus()
                            restartIfConnected()
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            if (customDnsDraft.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.masque_dns_custom_hint),
                                    color = TextMuted,
                                    fontSize = 11.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = customDnsDraft,
                                onValueChange = { customDnsDraft = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    color = TextWhite,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                cursorBrush = SolidColor(accentColor),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Uri,
                                    imeAction = ImeAction.Done
                                ),
                                keyboardActions = KeyboardActions(onDone = { commitCustomEndpoint() }),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.dp, accentColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                .springPress(onClick = commitCustomEndpoint)
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.masque_dns_custom_apply),
                                color = accentColor,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        }
                    }
                }

                // Gaming DNS sub-collapse (active when Full DNS or Games category is enabled)
                AnimatedVisibility(
                    visible = dnsMode == MasquePreferences.DNS_MODE_FULL ||
                        MasquePreferences.CAT_GAMES in enabledCategories,
                    enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
                ) {
                    val gamesChevronRot by animateFloatAsState(
                        targetValue = if (gamesDnsExpanded) 180f else 0f,
                        animationSpec = tween(180),
                        label = "masqueGamesDnsChevron"
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .springPress(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    gamesDnsExpanded = !gamesDnsExpanded
                                })
                                .padding(vertical = 3.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.masque_dns_games_preset_label),
                                color = TextWhite.copy(alpha = 0.90f),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = liveGamesLine,
                                    color = accentColor,
                                    fontSize = 10.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    painter = painterResource(id = R.drawable.ic_chevron_down),
                                    contentDescription = null,
                                    tint = if (gamesDnsExpanded) accentColor else TextMuted,
                                    modifier = Modifier
                                        .size(15.dp)
                                        .rotate(gamesChevronRot)
                                )
                            }
                        }

                        AnimatedVisibility(
                            visible = gamesDnsExpanded,
                            enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                            exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
                        ) {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    listOf(
                                        MasquePreferences.DNS_PRESET_NULLSPROXY to stringResource(R.string.masque_dns_preset_nullsproxy),
                                        MasquePreferences.DNS_PRESET_WEBSHIFT to stringResource(R.string.masque_dns_preset_webshift),
                                        MasquePreferences.DNS_PRESET_GAME_AUTO to stringResource(R.string.masque_dns_preset_game_auto),
                                        MasquePreferences.DNS_PRESET_CUSTOM to stringResource(R.string.masque_dns_preset_custom)
                                    ).forEach { (presetId, label) ->
                                        MasqueSegmentedChip(
                                            label = label,
                                            isSelected = gamesDnsPreset == presetId,
                                            accentColor = accentColor,
                                            modifier = Modifier.weight(1f),
                                            fontSizeSp = 10.5f,
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                masquePrefs.setGamesDnsPreset(presetId)
                                                if (presetId != MasquePreferences.DNS_PRESET_CUSTOM || gamesCustomDnsEndpoint.isNotBlank()) {
                                                    restartIfConnected()
                                                }
                                            }
                                        )
                                    }
                                }

                                AnimatedVisibility(
                                    visible = gamesDnsPreset == MasquePreferences.DNS_PRESET_CUSTOM,
                                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                                ) {
                                    val commitGamesCustom = {
                                        val trimmed = customGamesDnsDraft.trim()
                                        if (trimmed.isNotEmpty() && trimmed != gamesCustomDnsEndpoint) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            masquePrefs.setGamesCustomDnsEndpoint(trimmed)
                                            focusManager.clearFocus()
                                            restartIfConnected()
                                        }
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                                .padding(horizontal = 10.dp, vertical = 9.dp),
                                            contentAlignment = Alignment.CenterStart
                                        ) {
                                            if (customGamesDnsDraft.isEmpty()) {
                                                Text(
                                                    text = stringResource(R.string.masque_dns_custom_hint),
                                                    color = TextMuted,
                                                    fontSize = 11.5.sp,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            BasicTextField(
                                                value = customGamesDnsDraft,
                                                onValueChange = { customGamesDnsDraft = it },
                                                singleLine = true,
                                                textStyle = TextStyle(
                                                    color = TextWhite,
                                                    fontSize = 12.sp,
                                                    fontFamily = FontFamily.Monospace
                                                ),
                                                cursorBrush = SolidColor(accentColor),
                                                keyboardOptions = KeyboardOptions(
                                                    keyboardType = KeyboardType.Uri,
                                                    imeAction = ImeAction.Done
                                                ),
                                                keyboardActions = KeyboardActions(onDone = { commitGamesCustom() }),
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(8.dp))
                                                .border(1.dp, accentColor.copy(alpha = 0.65f), RoundedCornerShape(8.dp))
                                                .springPress(onClick = commitGamesCustom)
                                                .padding(horizontal = 12.dp, vertical = 9.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = stringResource(R.string.masque_dns_custom_apply),
                                                color = accentColor,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // YouTube & Twitch foreign-region ads notice in Full DNS mode
                AnimatedVisibility(
                    visible = dnsMode == MasquePreferences.DNS_MODE_FULL,
                    enter = expandVertically(tween(180)) + fadeIn(tween(160)),
                    exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
                ) {
                    MasqueDnsAdsNotice(
                        text = stringResource(R.string.masque_dns_ads_disclaimer_full)
                    )
                }
            }
        }
    }

    // Sub-controls specific to Selective mode (7 category filters + YouTube/Twitch disclaimer)
    AnimatedVisibility(
        visible = dnsMode == MasquePreferences.DNS_MODE_SMART,
        enter = expandVertically(tween(180)) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsRowDivider()

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.masque_dns_categories_label, enabledCategories.size),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    modifier = Modifier.padding(bottom = 2.dp)
                )

                val categoryEntries = listOf(
                    Triple(MasquePreferences.CAT_AI, R.string.masque_cat_ai_title, R.string.masque_cat_ai_sub),
                    Triple(MasquePreferences.CAT_GAMES, R.string.masque_cat_games_title, R.string.masque_cat_games_sub),
                    Triple(MasquePreferences.CAT_MUSIC, R.string.masque_cat_music_title, R.string.masque_cat_music_sub),
                    Triple(MasquePreferences.CAT_SOCIAL, R.string.masque_cat_social_title, R.string.masque_cat_social_sub),
                    Triple(MasquePreferences.CAT_WORK_DEV, R.string.masque_cat_work_dev_title, R.string.masque_cat_work_dev_sub),
                    Triple(MasquePreferences.CAT_CINEMA, R.string.masque_cat_cinema_title, R.string.masque_cat_cinema_sub),
                    Triple(MasquePreferences.CAT_VIDEO_STREAMS, R.string.masque_cat_video_streams_title, R.string.masque_cat_video_streams_sub)
                )

                categoryEntries.forEach { (catId, titleRes, subRes) ->
                    val isEnabled = catId in enabledCategories
                    MasqueCategoryFilterRow(
                        title = stringResource(titleRes),
                        subtitle = stringResource(subRes),
                        checked = isEnabled,
                        accentColor = accentColor,
                        onToggle = {
                            masquePrefs.setDnsCategoryEnabled(catId, !isEnabled)
                            restartIfConnected()
                        }
                    )
                }

                AnimatedVisibility(
                    visible = MasquePreferences.CAT_VIDEO_STREAMS in enabledCategories,
                    enter = expandVertically(tween(180)) + fadeIn(tween(150)),
                    exit = shrinkVertically(tween(150)) + fadeOut(tween(120))
                ) {
                    Box(modifier = Modifier.padding(top = 4.dp)) {
                        MasqueDnsAdsNotice(
                            text = stringResource(R.string.masque_dns_ads_disclaimer_video)
                        )
                    }
                }
            }
        }
    }

    // Per-site & Per-app DNS routing rules (available in both Selective & Full DNS modes)
    AnimatedVisibility(
        visible = dnsMode != MasquePreferences.DNS_MODE_STANDARD,
        enter = expandVertically(tween(180)) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(160)) + fadeOut(tween(120))
    ) {
        val rulesInfoVisible = expandedInfoKey == "masque_dns_rules"
        val totalRulesCount = appDnsRules.size + domainDnsRules.size +
            customSmartDomains.count { legacy -> domainDnsRules.none { it.domain == legacy } }
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsRowDivider()
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onOpenDnsRoutingRules()
                    })
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        SettingsTitleWithHelp(
                            title = if (totalRulesCount == 0) {
                                stringResource(R.string.masque_dns_rules_row)
                            } else {
                                stringResource(R.string.masque_dns_rules_count, totalRulesCount)
                            },
                            accentColor = accentColor,
                            isInfoVisible = rulesInfoVisible,
                            onToggleInfo = { onToggleInfo("masque_dns_rules") },
                            clickableTitle = false
                        )
                    }
                    Icon(
                        painter = painterResource(id = R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(14.dp)
                    )
                }

                SettingsInlineReveal(
                    visible = rulesInfoVisible,
                    description = stringResource(R.string.masque_dns_rules_inline_help),
                    accentColor = accentColor
                )
            }
        }
    }

    SettingsRowDivider()

    // 3. Chrome 155 TLS Fingerprint
    SettingsSwitchRow(
        rowKey = "masque_chrome_fp",
        title = stringResource(R.string.masque_settings_chrome_fp_title),
        inlineDesc = stringResource(R.string.masque_settings_chrome_fp_inline),
        checked = chromeFingerprint,
        onCheckedChange = { checked ->
            masquePrefs.setChromeFingerprintEnabled(checked)
            restartIfConnected()
        },
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo,
        accentColor = accentColor,
        leadingIcon = R.drawable.ic_shield
    )

    SettingsRowDivider()

    // 4. QUIC Congestion Control
    val ccInfoVisible = expandedInfoKey == "masque_cc"
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        SettingsTitleWithHelp(
            title = stringResource(R.string.masque_settings_cc_label),
            accentColor = accentColor,
            isInfoVisible = ccInfoVisible,
            onToggleInfo = { onToggleInfo("masque_cc") },
            clickableTitle = true
        )
        SettingsInlineReveal(
            visible = ccInfoVisible,
            description = stringResource(R.string.masque_settings_cc_inline),
            accentColor = accentColor
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            listOf(
                MasquePreferences.CC_BBR3 to "BBRv3",
                MasquePreferences.CC_BBR to "BBRv2",
                MasquePreferences.CC_CUBIC to "CUBIC",
                MasquePreferences.CC_RENO to "Reno"
            ).forEach { (id, label) ->
                MasqueSegmentedChip(
                    label = label,
                    isSelected = congestionControl == id,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    fontSizeSp = 11f,
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        masquePrefs.setCongestionControl(id)
                        restartIfConnected()
                    }
                )
            }
        }
    }

    SettingsRowDivider()

    // 5. Allow LAN Bypass
    SettingsSwitchRow(
        rowKey = "masque_allow_lan",
        title = stringResource(R.string.masque_settings_allow_lan_title),
        inlineDesc = stringResource(R.string.masque_settings_allow_lan_inline),
        checked = allowLan,
        onCheckedChange = { checked ->
            masquePrefs.setAllowLanEnabled(checked)
            restartIfConnected()
        },
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo,
        accentColor = accentColor,
        leadingIcon = R.drawable.ic_globe
    )

    SettingsRowDivider()

    // 6. WARP+ Key / Account management
    SettingsActionRow(
        rowKey = "masque_account",
        title = stringResource(R.string.masque_settings_account_row),
        leadingIcon = R.drawable.ic_user,
        leadingIconTint = accentColor,
        accentColor = accentColor,
        onClick = onOpenAccountSheet
    )

    SettingsRowDivider()

    // 7. Per-App Split Tunneling
    SettingsSwitchRow(
        rowKey = "masque_split_tunnel",
        title = stringResource(R.string.settings_vpn_split_row),
        inlineDesc = stringResource(R.string.vpn_splittunnel_desc),
        checked = splitEnabled,
        onCheckedChange = { enabled ->
            masquePrefs.setSplitTunnelEnabled(enabled)
            restartIfConnected()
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
                val isSelected = splitAllowlist == isAllow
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
                            if (splitAllowlist != isAllow) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                masquePrefs.setSplitTunnelAllowlist(isAllow)
                                restartIfConnected()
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
                text = stringResource(R.string.vpn_split_tunnel_apps_btn, splitPackages.size),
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
private fun MasqueSegmentedChip(
    label: String,
    isSelected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    fontSizeSp: Float = 11.5f,
    onClick: () -> Unit
) {
    val border by animateColorAsState(
        targetValue = if (isSelected) accentColor else AmoledBorder,
        animationSpec = tween(180),
        label = "masqueChip_$label"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
            .border(1.dp, border, RoundedCornerShape(8.dp))
            .springPress(onClick = {
                if (!isSelected) {
                    onClick()
                }
            })
            .padding(vertical = 8.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = fontSizeSp.sp,
            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
            color = if (isSelected) accentColor else TextWhite,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

@Composable
private fun MasqueCategoryFilterRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    accentColor: Color,
    onToggle: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle()
            })
            .padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = title,
                color = if (checked) TextWhite else TextWhite.copy(alpha = 0.78f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = TextMuted,
                fontSize = 11.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        InertialSpringSwitch(
            checked = checked,
            activeColor = accentColor,
            onCheckedChange = { onToggle() }
        )
    }
}

@Composable
private fun MasqueDnsAdsNotice(
    text: String
) {
    val amberBorder = Color(0xFFFFBD22).copy(alpha = 0.45f)
    val amberText = Color(0xFFFFD54F)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(9.dp))
            .background(Color.Transparent)
            .border(1.dp, amberBorder, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = text,
            color = amberText,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}

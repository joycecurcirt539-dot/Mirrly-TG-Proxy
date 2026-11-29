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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.HapticProfile
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress

/**
 * Minimalist tactile haptic feedback customization accordion card.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsHapticCard(
    accentColor: Color = MtprotoAccent,
    expandedInfoKey: String? = null,
    onToggleInfo: (String) -> Unit = {},
    onInfoClick: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val prefs = MirrlyApplication.instance.prefsManager
    val activeProfile by prefs.hapticProfileFlow.collectAsState()
    val isVibrationDisabled by prefs.vibrationDisabledFlow.collectAsState()
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()
    val dynamicAccent = LocalProtocolColors.current.primary
    val effectiveAccent = if (accentColor == MtprotoAccent) dynamicAccent else accentColor
    val isHapticActive = !HapticProfile.isVibrationMuted(isVibrationDisabled, activeProfile)

    var isExpanded by rememberSaveable { mutableStateOf(false) }

    val profiles = remember {
        listOf(
            HapticProfile.MECHANICAL_CLICK to R.string.settings_customization_haptic_mechanical,
            HapticProfile.SUBBASS_PULSE to R.string.settings_customization_haptic_subbass,
            HapticProfile.CYBERNETIC_DOUBLE_TICK to R.string.settings_customization_haptic_double_tick,
            HapticProfile.STEALTH to R.string.settings_customization_haptic_stealth
        )
    }

    val activeLabelRes = remember(activeProfile) {
        profiles.firstOrNull { it.first == activeProfile }?.second
            ?: R.string.settings_customization_haptic_mechanical
    }

    val summaryText = if (isVibrationDisabled) {
        stringResource(R.string.settings_state_off)
    } else {
        stringResource(activeLabelRes)
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_customization_haptic_title),
        isExpanded = isExpanded,
        onToggleExpand = { isExpanded = !isExpanded },
        summaryText = if (!isExpanded) summaryText else null,
        summaryColor = if (isHapticActive) effectiveAccent else TextMuted,
        accentColor = effectiveAccent,
        leadingIcon = if (isHapticActive) R.drawable.ic_vibrate else R.drawable.ic_vibrate_off,
        rowKey = "appearance_haptic",
        inlineDesc = stringResource(R.string.settings_inline_haptic),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        SettingsInlineSwitchLine(
            title = stringResource(R.string.settings_disable_vibration_title),
            checked = isVibrationDisabled,
            onCheckedChange = { disabled -> prefs.setVibrationDisabled(disabled) },
            accentColor = effectiveAccent
        )

        AnimatedVisibility(
            visible = !isVibrationDisabled,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            androidx.compose.foundation.layout.Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                profiles.chunked(2).forEach { rowProfiles ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        rowProfiles.forEach { (profile, labelRes) ->
                            SettingsOptionChip(
                                label = stringResource(labelRes),
                                selected = activeProfile == profile,
                                accentColor = effectiveAccent,
                                modifier = Modifier.weight(1f),
                                onClick = {
                                    prefs.setHapticProfile(profile)
                                    HapticHelper.performTapClick(context, overrideProfile = profile)
                                }
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = activeProfile != HapticProfile.STEALTH,
                    enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                        tween(180)
                    ) + fadeIn(tween(150)),
                    exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                        tween(150)
                    ) + fadeOut(tween(120))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                HapticHelper.performTapClick(context, overrideProfile = activeProfile)
                            })
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_vibrate,
                            contentDescription = null,
                            tint = effectiveAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.settings_customization_haptic_test),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = TextWhite
                        )
                    }
                }
            }
        }
    }
}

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
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.CardCornerStyle
import com.mirrly.tgproxy.service.PreferencesManager
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress
import java.util.Locale

/**
 * Minimalist UI scale, typography, spheres, glass, and card corner customization accordion.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsUiDimensionsCard(
    accentColor: Color = MtprotoAccent,
    expandedInfoKey: String? = null,
    onToggleInfo: (String) -> Unit = {},
    onInfoClick: (String) -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val prefs = MirrlyApplication.instance.prefsManager
    val dynamicAccent = LocalProtocolColors.current.primary
    val effectiveAccent = if (accentColor == MtprotoAccent) dynamicAccent else accentColor
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()

    val uiScale by prefs.uiScaleFlow.collectAsState()
    val textScale by prefs.textScaleFlow.collectAsState()
    val orbitalScale by prefs.orbitalSpheresScaleFlow.collectAsState()
    val homeRingsEnabled by prefs.homeRingsEnabledFlow.collectAsState()
    val liquidGlassEnabled by prefs.liquidGlassEnabledFlow.collectAsState()
    val cardCornerStyle by prefs.cardCornerStyleFlow.collectAsState()
    val cardCornerRadiusDp by prefs.cardCornerRadiusDpFlow.collectAsState()

    var isExpanded by rememberSaveable { mutableStateOf(false) }

    var sliderUiScale by remember(uiScale) { mutableFloatStateOf(uiScale) }
    var sliderTextScale by remember(textScale) { mutableFloatStateOf(textScale) }
    var sliderOrbitalScale by remember(orbitalScale) { mutableFloatStateOf(orbitalScale) }
    var sliderCornerRadius by remember(cardCornerRadiusDp) { mutableFloatStateOf(cardCornerRadiusDp) }

    val isDefaultProportions = remember(uiScale, textScale, orbitalScale, cardCornerStyle, cardCornerRadiusDp) {
        uiScale == PreferencesManager.UI_SCALE_DEFAULT &&
            textScale == PreferencesManager.TEXT_SCALE_DEFAULT &&
            orbitalScale == PreferencesManager.ORBITAL_SPHERES_SCALE_DEFAULT &&
            cardCornerStyle == CardCornerStyle.ROUNDED &&
            cardCornerRadiusDp == PreferencesManager.CARD_CORNER_RADIUS_DP_DEFAULT
    }

    val summaryText = remember(uiScale, textScale) {
        "${(uiScale * 100).toInt()}% · ${(textScale * 100).toInt()}%"
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_customization_dimensions_title),
        isExpanded = isExpanded,
        onToggleExpand = { isExpanded = !isExpanded },
        summaryText = if (!isExpanded) summaryText else null,
        summaryColor = if (isDefaultProportions) TextMuted else effectiveAccent,
        accentColor = effectiveAccent,
        leadingIcon = R.drawable.ic_expand,
        rowKey = "appearance_dimensions",
        inlineDesc = stringResource(R.string.settings_inline_dimensions),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        SettingsCompactSliderRow(
            label = stringResource(R.string.settings_customization_ui_scale),
            valueText = String.format(Locale.US, "%.2fx", sliderUiScale),
            value = sliderUiScale,
            onValueChange = {
                sliderUiScale = it
                prefs.setUiScale(it, persist = false)
            },
            onValueChangeFinished = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                prefs.setUiScale(sliderUiScale, persist = true)
            },
            valueRange = PreferencesManager.UI_SCALE_MIN..PreferencesManager.UI_SCALE_MAX,
            accentColor = effectiveAccent
        )

        SettingsCompactSliderRow(
            label = stringResource(R.string.settings_customization_text_scale),
            valueText = String.format(Locale.US, "%.2fx", sliderTextScale),
            value = sliderTextScale,
            onValueChange = {
                sliderTextScale = it
                prefs.setTextScale(it, persist = false)
            },
            onValueChangeFinished = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                prefs.setTextScale(sliderTextScale, persist = true)
            },
            valueRange = PreferencesManager.TEXT_SCALE_MIN..PreferencesManager.TEXT_SCALE_MAX,
            accentColor = effectiveAccent
        )

        SettingsCompactSliderRow(
            label = stringResource(R.string.settings_customization_orbital_spheres_scale),
            valueText = String.format(Locale.US, "%.2fx", sliderOrbitalScale),
            value = sliderOrbitalScale,
            onValueChange = {
                sliderOrbitalScale = it
                prefs.setOrbitalSpheresScale(it, persist = false)
            },
            onValueChangeFinished = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                prefs.setOrbitalSpheresScale(sliderOrbitalScale, persist = true)
            },
            valueRange = PreferencesManager.ORBITAL_SPHERES_SCALE_MIN..PreferencesManager.ORBITAL_SPHERES_SCALE_MAX,
            accentColor = effectiveAccent
        )

        SettingsRowDivider()

        SettingsInlineSwitchLine(
            title = stringResource(R.string.settings_customization_home_rings),
            checked = homeRingsEnabled,
            onCheckedChange = { checked -> prefs.setHomeRingsEnabled(checked) },
            accentColor = effectiveAccent
        )

        SettingsRowDivider()

        SettingsInlineSwitchLine(
            title = stringResource(R.string.settings_customization_liquid_glass_title),
            checked = liquidGlassEnabled,
            onCheckedChange = { checked -> prefs.setLiquidGlassEnabled(checked) },
            accentColor = effectiveAccent
        )

        SettingsRowDivider()

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.settings_customization_corner_geometry_title),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextWhite
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val cornerOptions = listOf(
                    CardCornerStyle.ROUNDED to R.string.settings_customization_corner_style_rounded,
                    CardCornerStyle.SHARP to R.string.settings_customization_corner_style_sharp,
                    CardCornerStyle.CYBER_CHISEL to R.string.settings_customization_corner_style_chisel
                )

                cornerOptions.forEach { (style, labelRes) ->
                    val isSelected = cardCornerStyle == style
                    val borderColor by animateColorAsState(
                        targetValue = if (isSelected) effectiveAccent else AmoledBorder,
                        animationSpec = tween(if (animationsDisabled) 0 else 160),
                        label = "cornerBorder_${style.name}"
                    )
                    val previewShape = remember(style) {
                        when (style) {
                            CardCornerStyle.ROUNDED -> RoundedCornerShape(10.dp)
                            CardCornerStyle.SHARP -> RoundedCornerShape(2.dp)
                            CardCornerStyle.CYBER_CHISEL -> CutCornerShape(8.dp)
                        }
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(previewShape)
                            .background(if (isSelected) effectiveAccent.copy(alpha = 0.12f) else Color.Transparent)
                            .border(1.dp, borderColor, previewShape)
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                prefs.setCardCornerStyle(style)
                            })
                            .padding(horizontal = 6.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) effectiveAccent else TextWhite.copy(alpha = 0.88f),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            AnimatedVisibility(
                visible = cardCornerStyle == CardCornerStyle.ROUNDED,
                enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                    tween(180, easing = FastOutSlowInEasing)
                ) + fadeIn(tween(150)),
                exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                    tween(150, easing = FastOutSlowInEasing)
                ) + fadeOut(tween(120))
            ) {
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_corner_radius),
                    valueText = String.format(Locale.US, "%.0fdp", sliderCornerRadius),
                    value = sliderCornerRadius,
                    onValueChange = {
                        sliderCornerRadius = it
                        prefs.setCardCornerRadiusDp(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setCardCornerRadiusDp(sliderCornerRadius, persist = true)
                    },
                    valueRange = PreferencesManager.CARD_CORNER_RADIUS_DP_MIN..PreferencesManager.CARD_CORNER_RADIUS_DP_MAX,
                    accentColor = effectiveAccent
                )
            }
        }

        AnimatedVisibility(
            visible = !isDefaultProportions,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(tween(180)) + fadeIn(tween(150)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(tween(150)) + fadeOut(tween(120))
        ) {
            val resetRed = Color(0xFFEF4444)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 36.dp)
                    .clip(RoundedCornerShape(9.dp))
                    .border(1.dp, resetRed.copy(alpha = 0.55f), RoundedCornerShape(9.dp))
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        prefs.resetAllUiDimensions()
                        prefs.setCardCornerStyle(CardCornerStyle.ROUNDED)
                        prefs.setCardCornerRadiusDp(PreferencesManager.CARD_CORNER_RADIUS_DP_DEFAULT)
                        sliderCornerRadius = PreferencesManager.CARD_CORNER_RADIUS_DP_DEFAULT
                    })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.settings_customization_dimensions_reset),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = resetRed
                )
            }
        }
    }
}

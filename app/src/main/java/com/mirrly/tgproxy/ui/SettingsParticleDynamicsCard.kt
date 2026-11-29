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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.ParticleStyle
import com.mirrly.tgproxy.service.PreferencesManager
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.TextMuted
import java.util.Locale

/**
 * Minimalist background particles & gyroscopic 3D parallax accordion card.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsParticleDynamicsCard(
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

    val particlesEnabled by prefs.customBackgroundParticlesFlow.collectAsState()
    val activeStyleName by prefs.wallpaperParticlesStyleFlow.collectAsState()
    val activeStyle = remember(activeStyleName) { ParticleStyle.fromString(activeStyleName) }

    val particleCount by prefs.wallpaperParticlesCountFlow.collectAsState()
    val particleSpeed by prefs.wallpaperParticlesSpeedFlow.collectAsState()
    val particleSize by prefs.wallpaperParticlesSizeFlow.collectAsState()
    val parallaxEnabled by prefs.wallpaperParallaxEnabledFlow.collectAsState()
    val parallaxDepth by prefs.wallpaperParallaxDepthFlow.collectAsState()

    var isExpanded by rememberSaveable { mutableStateOf(false) }

    var sliderCount by remember(particleCount) { mutableIntStateOf(particleCount) }
    var sliderSpeed by remember(particleSpeed) { mutableFloatStateOf(particleSpeed) }
    var sliderSize by remember(particleSize) { mutableFloatStateOf(particleSize) }
    var sliderDepth by remember(parallaxDepth) { mutableFloatStateOf(parallaxDepth) }

    val styles = remember {
        listOf(
            ParticleStyle.BOKEH_DUST to R.string.settings_customization_wallpaper_particles_style_bokeh,
            ParticleStyle.BITSTREAM_MATRIX to R.string.settings_customization_wallpaper_particles_style_matrix,
            ParticleStyle.STARFIELD_WARP to R.string.settings_customization_wallpaper_particles_style_warp
        )
    }

    val activeStyleLabelRes = remember(activeStyle) {
        styles.firstOrNull { it.first == activeStyle }?.second
            ?: R.string.settings_customization_wallpaper_particles_style_bokeh
    }
    val summaryText = if (particlesEnabled) {
        stringResource(activeStyleLabelRes)
    } else {
        stringResource(R.string.settings_state_off)
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_customization_wallpaper_particles_style),
        isExpanded = isExpanded,
        onToggleExpand = { isExpanded = !isExpanded },
        summaryText = if (!isExpanded) summaryText else null,
        summaryColor = if (particlesEnabled) effectiveAccent else TextMuted,
        accentColor = effectiveAccent,
        leadingIcon = R.drawable.ic_star,
        rowKey = "appearance_particles",
        inlineDesc = stringResource(R.string.settings_inline_particles),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        SettingsInlineSwitchLine(
            title = stringResource(R.string.settings_customization_wallpaper_particles),
            checked = particlesEnabled,
            onCheckedChange = { checked -> prefs.setWallpaperParticlesEnabled(checked) },
            accentColor = effectiveAccent
        )

        AnimatedVisibility(
            visible = particlesEnabled,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    styles.forEach { (style, labelRes) ->
                        SettingsOptionChip(
                            label = stringResource(labelRes),
                            selected = activeStyle == style,
                            accentColor = effectiveAccent,
                            modifier = Modifier.weight(1f),
                            onClick = { prefs.setWallpaperParticlesStyle(style) }
                        )
                    }
                }

                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_particles_size),
                    valueText = String.format(Locale.US, "%.2fx", sliderSize),
                    value = sliderSize,
                    onValueChange = {
                        sliderSize = it
                        prefs.setWallpaperParticlesSize(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setWallpaperParticlesSize(sliderSize, persist = true)
                    },
                    valueRange = PreferencesManager.WALLPAPER_PARTICLES_SIZE_MIN..PreferencesManager.WALLPAPER_PARTICLES_SIZE_MAX,
                    accentColor = effectiveAccent
                )

                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_wallpaper_particles_speed),
                    valueText = String.format(Locale.US, "%.2fx", sliderSpeed),
                    value = sliderSpeed,
                    onValueChange = {
                        sliderSpeed = it
                        prefs.setWallpaperParticlesSpeed(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setWallpaperParticlesSpeed(sliderSpeed, persist = true)
                    },
                    valueRange = PreferencesManager.WALLPAPER_PARTICLES_SPEED_MIN..PreferencesManager.WALLPAPER_PARTICLES_SPEED_MAX,
                    accentColor = effectiveAccent
                )

                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_wallpaper_particles_count),
                    valueText = "$sliderCount",
                    value = sliderCount.toFloat(),
                    onValueChange = {
                        sliderCount = it.toInt()
                        prefs.setWallpaperParticlesCount(it.toInt(), persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setWallpaperParticlesCount(sliderCount, persist = true)
                    },
                    valueRange = PreferencesManager.WALLPAPER_PARTICLES_COUNT_MIN.toFloat()..PreferencesManager.WALLPAPER_PARTICLES_COUNT_MAX.toFloat(),
                    accentColor = effectiveAccent
                )
            }
        }

        SettingsRowDivider()

        SettingsInlineSwitchLine(
            title = stringResource(R.string.settings_customization_wallpaper_parallax),
            checked = parallaxEnabled,
            onCheckedChange = { checked -> prefs.setWallpaperParallaxEnabled(checked) },
            accentColor = effectiveAccent
        )

        AnimatedVisibility(
            visible = parallaxEnabled,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(180, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(150)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(150, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            SettingsCompactSliderRow(
                label = stringResource(R.string.settings_customization_wallpaper_parallax_depth),
                valueText = String.format(Locale.US, "%.1fx", sliderDepth),
                value = sliderDepth,
                onValueChange = {
                    sliderDepth = it
                    prefs.setWallpaperParallaxDepth(it, persist = false)
                },
                onValueChangeFinished = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    prefs.setWallpaperParallaxDepth(sliderDepth, persist = true)
                },
                valueRange = PreferencesManager.WALLPAPER_PARALLAX_DEPTH_MIN..PreferencesManager.WALLPAPER_PARALLAX_DEPTH_MAX,
                accentColor = effectiveAccent
            )
        }
    }
}

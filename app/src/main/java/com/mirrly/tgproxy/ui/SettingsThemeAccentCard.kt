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

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.ColorEngine
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.ThemeAccentMode
import com.mirrly.tgproxy.ui.theme.ThemePresets
import com.mirrly.tgproxy.ui.theme.horizontalFadingEdges
import com.mirrly.tgproxy.ui.theme.springPress

/**
 * Minimalist accent color mode, preset, custom HEX/Hue, and collapsible tone tuning accordion.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsThemeAccentCard(
    expandedInfoKey: String? = null,
    onToggleInfo: (String) -> Unit = {},
    onInfoClick: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val prefs = MirrlyApplication.instance.prefsManager
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()

    val currentMode by prefs.themeAccentModeFlow.collectAsState()
    val currentPresetId by prefs.themePresetIdFlow.collectAsState()
    val customHex by prefs.themeCustomColorHexFlow.collectAsState()
    val brightness by prefs.themeBrightnessFlow.collectAsState()
    val saturation by prefs.themeSaturationFlow.collectAsState()
    val alpha by prefs.themeAlphaFlow.collectAsState()

    var isExpanded by rememberSaveable { mutableStateOf(false) }
    var showFineTuning by rememberSaveable { mutableStateOf(false) }

    val baseActiveColor = remember(currentMode, currentPresetId, customHex) {
        when (currentMode) {
            ThemeAccentMode.PROTOCOL_DEFAULT -> MtprotoAccent
            ThemeAccentMode.STEALTH -> Color.White
            ThemeAccentMode.PRESET -> ThemePresets.getPresetById(currentPresetId)?.primaryColor ?: Color(0xFFFF2A6D)
            ThemeAccentMode.MONET -> ColorEngine.getSystemMonetAccent(context)
            ThemeAccentMode.CUSTOM -> ColorEngine.parseHexColor(customHex) ?: MtprotoAccent
        }
    }

    val activeColor = remember(baseActiveColor, brightness, saturation, alpha) {
        ColorEngine.adjustColor(baseActiveColor, brightness, saturation, alpha)
    }

    val modes = remember {
        listOf(
            ThemeAccentMode.PROTOCOL_DEFAULT to R.string.settings_theme_mode_protocol,
            ThemeAccentMode.STEALTH to R.string.settings_theme_mode_stealth,
            ThemeAccentMode.PRESET to R.string.settings_theme_mode_preset,
            ThemeAccentMode.MONET to R.string.settings_theme_mode_monet,
            ThemeAccentMode.CUSTOM to R.string.settings_theme_mode_custom
        )
    }

    val activeModeLabelRes = remember(currentMode) {
        modes.firstOrNull { it.first == currentMode }?.second ?: R.string.settings_theme_mode_protocol
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_theme_accent_title),
        isExpanded = isExpanded,
        onToggleExpand = { isExpanded = !isExpanded },
        summaryText = if (!isExpanded) stringResource(activeModeLabelRes) else null,
        summaryColor = activeColor,
        accentColor = activeColor,
        leadingIconSlot = {
            Box(
                modifier = Modifier
                    .size(14.dp)
                    .clip(CircleShape)
                    .background(activeColor)
            )
        },
        rowKey = "appearance_theme",
        inlineDesc = stringResource(R.string.settings_inline_theme_accent),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        val modeScrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalFadingEdges(modeScrollState)
                .horizontalScroll(modeScrollState),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            modes.forEach { (mode, labelRes) ->
                SettingsOptionChip(
                    label = stringResource(labelRes),
                    selected = currentMode == mode,
                    accentColor = activeColor,
                    horizontalPadding = 10.dp,
                    verticalPadding = 7.dp,
                    onClick = { prefs.setThemeAccentMode(mode) }
                )
            }
        }

        if (currentMode == ThemeAccentMode.MONET && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            Text(
                text = stringResource(R.string.settings_theme_desc_monet_unsupported),
                fontSize = 11.5.sp,
                color = TextMuted
            )
        }

        AnimatedVisibility(
            visible = currentMode == ThemeAccentMode.PRESET,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            val presetScrollState = rememberScrollState()
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalFadingEdges(presetScrollState)
                    .horizontalScroll(presetScrollState),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ThemePresets.all.forEach { preset ->
                    val isSelected = currentPresetId.equals(preset.id, ignoreCase = true)
                    val borderColor by animateColorAsState(
                        targetValue = if (isSelected) preset.primaryColor else AmoledBorder,
                        animationSpec = tween(if (animationsDisabled) 0 else 160),
                        label = "presetBorder_${preset.id}"
                    )
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isSelected) preset.primaryColor.copy(alpha = 0.12f) else Color.Transparent)
                            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                prefs.setThemePresetId(preset.id)
                            })
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(preset.primaryColor)
                        )
                        Text(
                            text = stringResource(preset.nameResId),
                            fontSize = 11.5.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isSelected) TextWhite else TextMuted,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = currentMode == ThemeAccentMode.CUSTOM,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val quickColors = remember {
                    listOf("#00F5D4", "#00BBF9", "#2979FF", "#9D4EDD", "#FF007F", "#FF2A6D", "#FF6B2B", "#00E676")
                }
                val swatchScrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalFadingEdges(swatchScrollState)
                        .horizontalScroll(swatchScrollState),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickColors.forEach { hex ->
                        val color = ColorEngine.parseHexColor(hex) ?: Color.Cyan
                        val isSelected = customHex.equals(hex, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(color.copy(alpha = if (isSelected) 0.30f else 0.12f))
                                .border(if (isSelected) 1.5.dp else 1.dp, if (isSelected) color else AmoledBorder, CircleShape)
                                .springPress(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    prefs.setThemeCustomColorHex(hex)
                                }),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(color)
                            )
                        }
                    }
                }

                var sliderHue by rememberSaveable(customHex) {
                    val parsed = ColorEngine.parseHexColor(customHex) ?: MtprotoAccent
                    val hsl = ColorEngine.rgbToHsl(parsed.red, parsed.green, parsed.blue)
                    mutableFloatStateOf(hsl[0])
                }
                val hueGradient = remember {
                    Brush.horizontalGradient(
                        listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.settings_theme_custom_hue_slider),
                            fontSize = 12.sp,
                            color = TextWhite
                        )
                        Text(
                            text = "${sliderHue.toInt()}°",
                            fontSize = 11.5.sp,
                            color = activeColor,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(32.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(hueGradient)
                        )
                        Slider(
                            value = sliderHue,
                            onValueChange = { newHue ->
                                sliderHue = newHue
                                val generated = ColorEngine.hslToColor(newHue, 0.90f, 0.52f)
                                val hexString = String.format(
                                    "#%02X%02X%02X",
                                    (generated.red * 255f).toInt(),
                                    (generated.green * 255f).toInt(),
                                    (generated.blue * 255f).toInt()
                                )
                                prefs.setThemeCustomColorHex(hexString)
                            },
                            onValueChangeFinished = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            },
                            valueRange = 0f..360f,
                            colors = SliderDefaults.colors(
                                thumbColor = activeColor,
                                activeTrackColor = Color.Transparent,
                                inactiveTrackColor = Color.Transparent
                            ),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                var inputHexText by remember(customHex) { mutableStateOf(customHex.removePrefix("#")) }
                var isInputError by remember { mutableStateOf(false) }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .border(
                            1.dp,
                            if (isInputError) Color(0xFFFF4D4D) else AmoledBorder,
                            RoundedCornerShape(9.dp)
                        )
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "#",
                        fontSize = 12.5.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold,
                        color = TextMuted
                    )
                    BasicTextField(
                        value = inputHexText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() || it in 'a'..'f' || it in 'A'..'F' }.take(8)
                            inputHexText = filtered
                            val parsed = ColorEngine.parseHexColor(filtered)
                            if (parsed != null && (filtered.length == 6 || filtered.length == 8)) {
                                isInputError = false
                                prefs.setThemeCustomColorHex("#$filtered")
                            } else {
                                isInputError = filtered.length >= 6
                            }
                        },
                        textStyle = TextStyle(
                            color = TextWhite,
                            fontSize = 12.5.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.SemiBold
                        ),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            capitalization = KeyboardCapitalization.Characters,
                            imeAction = ImeAction.Done
                        ),
                        keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                        cursorBrush = SolidColor(activeColor),
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        modifier = Modifier
                            .size(16.dp)
                            .clip(CircleShape)
                            .background(activeColor)
                            .border(1.dp, AmoledBorder, CircleShape)
                    )
                }
            }
        }

        SettingsRowDivider()

        val hasCustomTone = brightness != 1.0f || saturation != 1.0f || alpha != 1.0f
        val toneChevronRot by animateFloatAsState(
            targetValue = if (showFineTuning) 180f else 0f,
            animationSpec = tween(if (animationsDisabled) 0 else 180),
            label = "toneChevron"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showFineTuning = !showFineTuning
                }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.settings_theme_adjustments_title),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (hasCustomTone) {
                    Text(
                        text = stringResource(R.string.settings_theme_adjustments_reset),
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = activeColor,
                        modifier = Modifier.springPress(onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            prefs.resetThemeAdjustments()
                        })
                    )
                } else if (!showFineTuning) {
                    Text(
                        text = "${(brightness * 100).toInt()}% · ${(saturation * 100).toInt()}% · ${(alpha * 100).toInt()}%",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextMuted
                    )
                }
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_down),
                    contentDescription = null,
                    tint = if (showFineTuning) activeColor else TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer { rotationZ = toneChevronRot }
                )
            }
        }

        AnimatedVisibility(
            visible = showFineTuning,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_theme_brightness),
                    valueText = "${(brightness * 100).toInt()}%",
                    value = brightness,
                    onValueChange = { prefs.setThemeBrightness(it) },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    valueRange = 0.3f..1.5f,
                    accentColor = activeColor
                )
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_theme_saturation),
                    valueText = "${(saturation * 100).toInt()}%",
                    value = saturation,
                    onValueChange = { prefs.setThemeSaturation(it) },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    valueRange = 0.0f..1.5f,
                    accentColor = activeColor
                )
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_theme_alpha),
                    valueText = "${(alpha * 100).toInt()}%",
                    value = alpha,
                    onValueChange = { prefs.setThemeAlpha(it) },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    },
                    valueRange = 0.2f..1.0f,
                    accentColor = activeColor
                )
            }
        }
    }
}

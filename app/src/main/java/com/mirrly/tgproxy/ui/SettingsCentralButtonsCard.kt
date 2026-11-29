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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.ui.icon.CentralButtonPresets
import com.mirrly.tgproxy.ui.icon.CentralButtonView
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.icon.SvgPathDataParser
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.horizontalFadingEdges
import com.mirrly.tgproxy.ui.theme.Socks5Accent
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.ThemeAccentMode
import com.mirrly.tgproxy.ui.theme.VpnAccent
import com.mirrly.tgproxy.ui.theme.rememberAnimatedProtocolColors
import com.mirrly.tgproxy.ui.theme.springPress
import kotlin.math.roundToInt

/**
 * Minimalist main connect-button shape, geometry, glow, and SVG customization accordion.
 */
@Composable
fun SettingsCentralButtonsCard(
    accentColor: Color? = null,
    expandedInfoKey: String? = null,
    onToggleInfo: (String) -> Unit = {},
    onInfoClick: (String) -> Unit = {},
    onOpenAiChat: ((String?) -> Unit)? = null
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val prefs = MirrlyApplication.instance.prefsManager
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    val mtprotoPreset by prefs.centralButtonIconMtprotoFlow.collectAsState()
    val socks5Preset by prefs.centralButtonIconSocks5Flow.collectAsState()
    val vpnPreset by prefs.centralButtonIconVpnFlow.collectAsState()

    val mtprotoCustomCode by prefs.customIconCodeMtprotoFlow.collectAsState()
    val socks5CustomCode by prefs.customIconCodeSocks5Flow.collectAsState()
    val vpnCustomCode by prefs.customIconCodeVpnFlow.collectAsState()

    val iconScale by prefs.centralButtonScaleFlow.collectAsState()
    val strokeWidth by prefs.centralButtonStrokeWidthFlow.collectAsState()
    val glowIntensity by prefs.centralButtonGlowIntensityFlow.collectAsState()

    var sliderScale by remember(iconScale) { mutableFloatStateOf(iconScale) }
    var sliderGlow by remember(glowIntensity) { mutableFloatStateOf(glowIntensity) }

    var isExpanded by rememberSaveable { mutableStateOf(false) }
    var showGeometry by rememberSaveable { mutableStateOf(false) }
    var selectedProtocol by rememberSaveable { mutableStateOf("mtproto") }
    var previewState by rememberSaveable { mutableStateOf(ProxyUiState.CONNECTED) }

    val activePresetId = when (selectedProtocol) {
        "mtproto" -> mtprotoPreset
        "socks5" -> socks5Preset
        "vpn" -> vpnPreset
        else -> mtprotoPreset
    }

    val activeCustomCode = when (selectedProtocol) {
        "mtproto" -> mtprotoCustomCode
        "socks5" -> socks5CustomCode
        "vpn" -> vpnCustomCode
        else -> mtprotoCustomCode
    }

    var codeInput by remember(selectedProtocol, activeCustomCode) { mutableStateOf(activeCustomCode) }
    var isPromptCopied by remember { mutableStateOf(false) }

    val currentThemeMode by prefs.themeAccentModeFlow.collectAsState()

    val protoAccent = when (selectedProtocol) {
        "mtproto" -> MtprotoAccent
        "socks5" -> Socks5Accent
        "vpn" -> VpnAccent
        else -> MtprotoAccent
    }
    val effectiveAccent = remember(currentThemeMode, accentColor, protoAccent) {
        if (currentThemeMode == ThemeAccentMode.PROTOCOL_DEFAULT) protoAccent else (accentColor ?: protoAccent)
    }

    val availablePresets = remember(selectedProtocol) {
        CentralButtonPresets.getPresetsForProtocol(selectedProtocol)
    }
    val isInputValid = remember(codeInput) {
        codeInput.isNotBlank() && SvgPathDataParser.validatePathData(codeInput)
    }
    val summaryLabel = remember(selectedProtocol, activePresetId, activeCustomCode) {
        if (activeCustomCode.isNotBlank()) "SVG" else getPresetDisplayName(context, selectedProtocol, activePresetId)
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_customization_buttons_title),
        isExpanded = isExpanded,
        onToggleExpand = { isExpanded = !isExpanded },
        summaryText = if (!isExpanded) summaryLabel else null,
        summaryColor = effectiveAccent,
        accentColor = effectiveAccent,
        leadingIconSlot = {
            CentralButtonsGlyph(color = effectiveAccent, modifier = Modifier.size(18.dp))
        },
        rowKey = "appearance_central_buttons",
        inlineDesc = stringResource(R.string.settings_inline_central_buttons),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        val tabs = listOf(
            "mtproto" to stringResource(R.string.settings_customization_buttons_tab_mtproto),
            "socks5" to stringResource(R.string.settings_customization_buttons_tab_socks5),
            "vpn" to stringResource(R.string.settings_customization_buttons_tab_vpn)
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            tabs.forEach { (tabId, tabTitle) ->
                val tabColor = if (currentThemeMode == ThemeAccentMode.PROTOCOL_DEFAULT) {
                    when (tabId) {
                        "mtproto" -> MtprotoAccent
                        "socks5" -> Socks5Accent
                        "vpn" -> VpnAccent
                        else -> MtprotoAccent
                    }
                } else {
                    effectiveAccent
                }
                SettingsOptionChip(
                    label = tabTitle,
                    selected = selectedProtocol == tabId,
                    accentColor = tabColor,
                    modifier = Modifier.weight(1f),
                    onClick = { selectedProtocol = tabId }
                )
            }
        }

        // Compact live button strip (tap button or state label to cycle preview state)
        val cyclePreviewState = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            previewState = when (previewState) {
                ProxyUiState.DISCONNECTED -> ProxyUiState.CONNECTING
                ProxyUiState.CONNECTING -> ProxyUiState.CONNECTED
                ProxyUiState.CONNECTED -> ProxyUiState.DISCONNECTED
                else -> ProxyUiState.CONNECTED
            }
        }
        val stateLabel = when (previewState) {
            ProxyUiState.DISCONNECTED -> stringResource(R.string.settings_customization_buttons_state_idle)
            ProxyUiState.CONNECTING -> stringResource(R.string.settings_customization_buttons_state_connecting)
            else -> stringResource(R.string.settings_customization_buttons_state_connected)
        }
        val testProtoColors = rememberAnimatedProtocolColors(
            proxyMode = if (selectedProtocol == "socks5") com.mirrly.tgproxy.core.ProxyMode.SOCKS5 else com.mirrly.tgproxy.core.ProxyMode.MTPROTO,
            isSocks5 = selectedProtocol == "socks5",
            isVpn = selectedProtocol == "vpn"
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .border(1.dp, effectiveAccent.copy(alpha = 0.4f), CircleShape)
                    .springPress(onClick = cyclePreviewState),
                contentAlignment = Alignment.Center
            ) {
                CentralButtonView(
                    protocol = selectedProtocol,
                    presetId = activePresetId,
                    customCode = activeCustomCode,
                    state = previewState,
                    isSocks5 = selectedProtocol == "socks5",
                    customColors = testProtoColors,
                    scaleFactor = sliderScale,
                    strokeWidthDp = strokeWidth,
                    glowIntensity = sliderGlow,
                    modifier = Modifier.size(38.dp)
                )
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = cyclePreviewState
                    ),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = getPresetDisplayName(context, selectedProtocol, activePresetId),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = TextWhite,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = stateLabel,
                    fontSize = 11.5.sp,
                    color = effectiveAccent
                )
            }
        }

        // Preset selector
        val presetScrollState = rememberScrollState()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalFadingEdges(presetScrollState)
                .horizontalScroll(presetScrollState),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            availablePresets.forEach { preset ->
                SettingsOptionChip(
                    label = stringResource(preset.titleRes),
                    selected = activePresetId == preset.id,
                    accentColor = effectiveAccent,
                    horizontalPadding = 10.dp,
                    verticalPadding = 7.dp,
                    onClick = { prefs.setCentralButtonIcon(selectedProtocol, preset.id) }
                )
            }
        }

        SettingsRowDivider()

        // Collapsible geometry & glow sub-section
        val geoChevronRot by animateFloatAsState(
            targetValue = if (showGeometry) 180f else 0f,
            animationSpec = tween(if (animationsDisabled) 0 else 180),
            label = "geoChevron"
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    showGeometry = !showGeometry
                }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.settings_customization_buttons_geometry_title),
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
                if (!showGeometry) {
                    Text(
                        text = "${(sliderScale * 100f).roundToInt()}% · ${strokeWidth}dp",
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextMuted
                    )
                }
                Icon(
                    painter = painterResource(id = R.drawable.ic_arrow_down),
                    contentDescription = null,
                    tint = if (showGeometry) effectiveAccent else TextMuted,
                    modifier = Modifier
                        .size(14.dp)
                        .graphicsLayer { rotationZ = geoChevronRot }
                )
            }
        }

        AnimatedVisibility(
            visible = showGeometry,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_buttons_scale_title),
                    valueText = "${(sliderScale * 100f).roundToInt()}%",
                    value = sliderScale,
                    onValueChange = {
                        sliderScale = it
                        prefs.setCentralButtonScale(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setCentralButtonScale(sliderScale, persist = true)
                    },
                    valueRange = 0.70f..1.30f,
                    accentColor = effectiveAccent
                )

                val strokeOptions = listOf(
                    1.2f to stringResource(R.string.settings_customization_buttons_stroke_thin),
                    1.5f to stringResource(R.string.settings_customization_buttons_stroke_normal),
                    2.0f to stringResource(R.string.settings_customization_buttons_stroke_bold),
                    2.4f to stringResource(R.string.settings_customization_buttons_stroke_cyber)
                )
                val strokeScrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalFadingEdges(strokeScrollState)
                        .horizontalScroll(strokeScrollState),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    strokeOptions.forEach { (stVal, stLabel) ->
                        SettingsOptionChip(
                            label = stLabel,
                            selected = kotlin.math.abs(strokeWidth - stVal) < 0.05f,
                            accentColor = effectiveAccent,
                            horizontalPadding = 9.dp,
                            verticalPadding = 6.dp,
                            onClick = { prefs.setCentralButtonStrokeWidth(stVal) }
                        )
                    }
                }

                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_buttons_glow_title),
                    valueText = "${(sliderGlow * 100f).roundToInt()}%",
                    value = sliderGlow,
                    onValueChange = {
                        sliderGlow = it
                        prefs.setCentralButtonGlowIntensity(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setCentralButtonGlowIntensity(sliderGlow, persist = true)
                    },
                    valueRange = 0.0f..2.0f,
                    accentColor = effectiveAccent
                )
            }
        }

        AnimatedVisibility(
            visible = activePresetId == "custom",
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, effectiveAccent.copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, if (isPromptCopied) effectiveAccent else AmoledBorder, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                val prompt = CentralButtonPresets.buildAiPromptForProtocol(selectedProtocol)
                                clipboard.setPrimaryClip(ClipData.newPlainText("AI Prompt", prompt))
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                isPromptCopied = true
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_copy,
                            contentDescription = stringResource(R.string.settings_customization_buttons_btn_copy_prompt),
                            tint = if (isPromptCopied) effectiveAccent else TextWhite.copy(alpha = 0.85f),
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(effectiveAccent.copy(alpha = 0.12f))
                            .border(1.dp, effectiveAccent, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                val prompt = CentralButtonPresets.buildAiPromptForProtocol(selectedProtocol)
                                onOpenAiChat?.invoke(prompt)
                            })
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_ai_chat,
                            contentDescription = null,
                            tint = effectiveAccent,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.size(6.dp))
                        Text(
                            text = stringResource(R.string.settings_customization_buttons_btn_ai_generate),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = effectiveAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onInfoClick("buttons_guide")
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_info_circle,
                            contentDescription = stringResource(R.string.settings_customization_buttons_btn_guide),
                            tint = TextMuted,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = codeInput,
                    onValueChange = { codeInput = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(80.dp),
                    placeholder = {
                        Text(
                            text = stringResource(R.string.settings_customization_buttons_code_hint),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.outline
                        )
                    },
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 11.5.sp,
                        color = TextWhite
                    ),
                    shape = RoundedCornerShape(9.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = if (isInputValid) effectiveAccent else MaterialTheme.colorScheme.error,
                        unfocusedBorderColor = if (codeInput.isBlank()) AmoledBorder else if (isInputValid) effectiveAccent.copy(alpha = 0.5f) else MaterialTheme.colorScheme.error,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent
                    )
                )

                AnimatedVisibility(visible = !isInputValid && codeInput.isNotBlank()) {
                    Text(
                        text = stringResource(R.string.settings_customization_buttons_code_invalid),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (isInputValid) effectiveAccent.copy(alpha = 0.14f) else Color.Transparent)
                            .border(1.dp, if (isInputValid) effectiveAccent else AmoledBorder, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                if (isInputValid) {
                                    val clean = SvgPathDataParser.extractPathData(codeInput)
                                    prefs.setCustomIconCode(selectedProtocol, clean)
                                    prefs.setCentralButtonIcon(selectedProtocol, "custom")
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            })
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.settings_customization_buttons_code_apply),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isInputValid) effectiveAccent else TextMuted
                        )
                    }

                    AnimatedVisibility(
                        visible = codeInput.isNotBlank(),
                        enter = expandHorizontally(tween(160)) + fadeIn(tween(160)),
                        exit = shrinkHorizontally(tween(140)) + fadeOut(tween(140))
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                                .springPress(onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    codeInput = ""
                                    prefs.setCustomIconCode(selectedProtocol, "")
                                })
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.settings_customization_buttons_code_clear),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CentralButtonsGlyph(color: Color, modifier: Modifier = Modifier) {
    val deltaPath = remember { Path() }
    Canvas(modifier = modifier) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = color.copy(alpha = 0.35f),
            radius = size.minDimension * 0.46f,
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.minDimension * 0.26f
        deltaPath.reset()
        deltaPath.moveTo(cx, cy - r * 1.1f)
        deltaPath.lineTo(cx + r, cy + r * 0.8f)
        deltaPath.lineTo(cx, cy + r * 0.4f)
        deltaPath.lineTo(cx - r, cy + r * 0.8f)
        deltaPath.close()
        drawPath(
            path = deltaPath,
            color = color,
            style = Stroke(width = stroke * 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

private fun getPresetDisplayName(context: Context, protocol: String, presetId: String): String {
    val presets = CentralButtonPresets.getPresetsForProtocol(protocol)
    val found = presets.find { it.id == presetId }
    return if (found != null) context.getString(found.titleRes) else presetId
}

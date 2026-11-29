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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.AgslShaderPreset
import com.mirrly.tgproxy.service.PreferencesManager
import com.mirrly.tgproxy.service.WallpaperPreset
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.MtprotoAccent
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.horizontalFadingEdges
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

/** Supported wallpaper visual media modes in MirrlyUI. */
enum class WallpaperMediaType {
    PHOTO,
    VIDEO,
    SHADER
}

/**
 * Minimalist custom wallpaper accordion card: Photo / Video / AGSL Shader, shared sliders, and presets.
 * Ambient particles and gyroscopic parallax are consolidated inside [SettingsParticleDynamicsCard].
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun SettingsWallpaperCard(
    accentColor: Color = MtprotoAccent,
    autoExpand: Boolean = false,
    expandedInfoKey: String? = null,
    onToggleInfo: (String) -> Unit = {},
    onInfoClick: (String) -> Unit = {}
) {
    val haptic = LocalHapticFeedback.current
    val coroutineScope = rememberCoroutineScope()
    val prefs = MirrlyApplication.instance.prefsManager
    val dynamicAccent = LocalProtocolColors.current.primary
    val effectiveAccent = if (accentColor == MtprotoAccent) dynamicAccent else accentColor
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()

    var isWallpaperExpanded by rememberSaveable(autoExpand) { mutableStateOf(autoExpand) }

    val wallpaperUri by prefs.customBackgroundUriFlow.collectAsState()
    val wallpaperRevision by prefs.customBackgroundRevisionFlow.collectAsState()
    val wallpaperType by prefs.customBackgroundTypeFlow.collectAsState()
    val videoPowerSave by prefs.customBackgroundVideoPowerSaveFlow.collectAsState()
    val videoMetadata by prefs.customBackgroundVideoMetadataFlow.collectAsState()
    val blurDp by prefs.customBackgroundBlurFlow.collectAsState()
    val dimFactor by prefs.customBackgroundDimFlow.collectAsState()
    val activePresetId by prefs.customBackgroundActivePresetIdFlow.collectAsState()
    val userPresets by prefs.customBackgroundUserPresetsFlow.collectAsState()
    val allPresets = remember(userPresets) { WallpaperPreset.BUILTIN_PRESETS + userPresets }

    val activeShaderPreset by prefs.wallpaperShaderPresetFlow.collectAsState()
    val shaderSpeed by prefs.wallpaperShaderSpeedFlow.collectAsState()

    var armedReset by remember { mutableStateOf(false) }
    var showSavePresetCard by remember { mutableStateOf(false) }
    var newPresetTitle by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    var sliderBlur by remember(blurDp) { mutableFloatStateOf(blurDp) }
    var sliderDim by remember(dimFactor) { mutableFloatStateOf(dimFactor) }
    var sliderShaderSpeed by remember(shaderSpeed) { mutableFloatStateOf(shaderSpeed) }

    val mediaPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { selectedUri ->
        if (selectedUri != null) {
            coroutineScope.launch {
                isProcessing = true
                errorMessage = null
                try {
                    val result = prefs.setCustomMediaWallpaper(selectedUri)
                    if (result.isFailure) {
                        errorMessage = result.exceptionOrNull()?.localizedMessage ?: "Unknown error"
                    } else {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        armedReset = false
                    }
                } catch (e: Exception) {
                    errorMessage = e.localizedMessage ?: "Unknown error"
                } finally {
                    isProcessing = false
                }
            }
        }
    }

    val hasCustomWallpaper = !wallpaperUri.isNullOrBlank()
    val isVideo = wallpaperType == PreferencesManager.WALLPAPER_TYPE_VIDEO
    val isShader = wallpaperType == PreferencesManager.WALLPAPER_TYPE_SHADER
    val isPhoto = hasCustomWallpaper && !isVideo && !isShader

    val previewPath = remember(wallpaperUri, wallpaperRevision, wallpaperType) {
        prefs.getWallpaperPreviewFile()?.absolutePath
    }
    val wallpaperImage = rememberWallpaperImage(previewPath, wallpaperRevision)

    val activeMode = when {
        isShader -> WallpaperMediaType.SHADER
        isVideo -> WallpaperMediaType.VIDEO
        hasCustomWallpaper -> WallpaperMediaType.PHOTO
        else -> null
    }
    var selectedTab by rememberSaveable(activeMode) {
        mutableStateOf(activeMode ?: WallpaperMediaType.PHOTO)
    }

    val statusText = when {
        isShader -> {
            val name = when (activeShaderPreset) {
                AgslShaderPreset.PERSPECTIVE_GRID -> stringResource(R.string.settings_customization_wallpaper_shader_grid)
                AgslShaderPreset.DIGITAL_STREAM -> stringResource(R.string.settings_customization_wallpaper_shader_stream)
                AgslShaderPreset.SCANLINES -> stringResource(R.string.settings_customization_wallpaper_shader_scanlines)
            }
            "${stringResource(R.string.settings_customization_wallpaper_shader_active)} · $name"
        }
        hasCustomWallpaper && isVideo -> stringResource(R.string.settings_customization_wallpaper_active_video)
        hasCustomWallpaper -> stringResource(R.string.settings_customization_wallpaper_active_image)
        else -> stringResource(R.string.settings_customization_wallpaper_default)
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_customization_wallpaper_title),
        isExpanded = isWallpaperExpanded,
        onToggleExpand = {
            isWallpaperExpanded = !isWallpaperExpanded
            if (!isWallpaperExpanded) armedReset = false
        },
        summaryText = if (!isWallpaperExpanded) statusText else null,
        summaryColor = if (hasCustomWallpaper) effectiveAccent else TextMuted,
        accentColor = effectiveAccent,
        leadingIconSlot = {
            WallpaperGlyph(
                color = if (hasCustomWallpaper) effectiveAccent else TextMuted,
                pulse = if (isProcessing) 1f else 0f,
                modifier = Modifier.size(18.dp)
            )
        },
        rowKey = "appearance_wallpaper",
        inlineDesc = stringResource(R.string.settings_inline_wallpaper),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        AnimatedVisibility(visible = errorMessage != null) {
            Text(
                text = errorMessage.orEmpty(),
                fontSize = 11.sp,
                color = Color(0xFFEF4444)
            )
        }

        // Mode switcher
        val modes = listOf(
            WallpaperMediaType.PHOTO to R.string.settings_customization_wallpaper_mode_photo,
            WallpaperMediaType.VIDEO to R.string.settings_customization_wallpaper_mode_video,
            WallpaperMediaType.SHADER to R.string.settings_customization_wallpaper_mode_shader
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            modes.forEach { (mode, labelRes) ->
                SettingsOptionChip(
                    label = stringResource(labelRes),
                    selected = selectedTab == mode,
                    accentColor = effectiveAccent,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        selectedTab = mode
                        armedReset = false
                    }
                )
            }
        }

        // Shader selection when SHADER tab active
        if (selectedTab == WallpaperMediaType.SHADER) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                Text(
                    text = stringResource(R.string.settings_customization_wallpaper_shader_legacy_unsupported),
                    fontSize = 11.5.sp,
                    color = TextMuted
                )
            }
            val shaderPresets = listOf(
                AgslShaderPreset.PERSPECTIVE_GRID to R.string.settings_customization_wallpaper_shader_grid,
                AgslShaderPreset.DIGITAL_STREAM to R.string.settings_customization_wallpaper_shader_stream,
                AgslShaderPreset.SCANLINES to R.string.settings_customization_wallpaper_shader_scanlines
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                shaderPresets.forEach { (preset, labelRes) ->
                    SettingsOptionChip(
                        label = stringResource(labelRes),
                        selected = isShader && activeShaderPreset == preset,
                        accentColor = effectiveAccent,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                prefs.activateShaderWallpaper(preset)
                                armedReset = false
                            }
                        }
                    )
                }
            }
        }

        // Single shared live preview stage
        val showMediaPreview =
            (selectedTab == WallpaperMediaType.PHOTO && isPhoto && wallpaperImage != null) ||
                (selectedTab == WallpaperMediaType.VIDEO && isVideo && wallpaperImage != null) ||
                (selectedTab == WallpaperMediaType.SHADER && isShader)

        if (showMediaPreview) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(88.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
            ) {
                if (selectedTab == WallpaperMediaType.SHADER && isShader) {
                    AgslWallpaperShader(
                        preset = activeShaderPreset,
                        accentColor = effectiveAccent,
                        speed = sliderShaderSpeed,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (wallpaperImage != null) {
                    WallpaperBlurredImage(
                        image = wallpaperImage,
                        blurDp = sliderBlur,
                        modifier = Modifier.fillMaxSize()
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = sliderDim))
                )
                val badgeMetrics = when {
                    selectedTab == WallpaperMediaType.SHADER -> "AGSL"
                    selectedTab == WallpaperMediaType.VIDEO && videoMetadata != null -> {
                        val sizeMb = String.format(Locale.US, "%.1f", videoMetadata!!.fileSizeBytes / (1024f * 1024f))
                        stringResource(
                            R.string.settings_customization_wallpaper_video_metrics,
                            videoMetadata!!.width,
                            videoMetadata!!.height,
                            videoMetadata!!.durationSec,
                            sizeMb
                        )
                    }
                    wallpaperImage != null -> {
                        val sizeKb = (wallpaperImage.fileSizeBytes / 1024L).coerceAtLeast(1L)
                        stringResource(
                            R.string.settings_customization_wallpaper_metrics,
                            wallpaperImage.width,
                            wallpaperImage.height,
                            sizeKb.toString()
                        )
                    }
                    else -> ""
                }
                if (badgeMetrics.isNotEmpty()) {
                    Text(
                        text = badgeMetrics,
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = TextWhite.copy(alpha = 0.88f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                    )
                }
            }
        }

        // Single media action row (choose / replace / 2-tap reset)
        when (selectedTab) {
            WallpaperMediaType.PHOTO, WallpaperMediaType.VIDEO -> {
                val isTabActive = if (selectedTab == WallpaperMediaType.PHOTO) isPhoto else isVideo
                val visualFilter = if (selectedTab == WallpaperMediaType.PHOTO) {
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                } else {
                    ActivityResultContracts.PickVisualMedia.ImageAndVideo
                }
                if (isTabActive) {
                    WallpaperActionBar(
                        replaceText = stringResource(
                            if (selectedTab == WallpaperMediaType.PHOTO) R.string.settings_customization_wallpaper_replace_image
                            else R.string.settings_customization_wallpaper_replace_video
                        ),
                        armedReset = armedReset,
                        enabled = !isProcessing,
                        onReplace = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            mediaPickerLauncher.launch(PickVisualMediaRequest(visualFilter))
                        },
                        onResetClick = {
                            if (!armedReset) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                armedReset = true
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                prefs.clearCustomWallpaper()
                                armedReset = false
                            }
                        }
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                if (!isProcessing) {
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    mediaPickerLauncher.launch(PickVisualMediaRequest(visualFilter))
                                }
                            })
                            .padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectedTab == WallpaperMediaType.VIDEO) {
                            MirrlyIcon(
                                id = R.drawable.ic_video,
                                contentDescription = null,
                                tint = effectiveAccent,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = stringResource(
                                if (selectedTab == WallpaperMediaType.PHOTO) R.string.settings_customization_wallpaper_choose_image
                                else R.string.settings_customization_wallpaper_choose_video
                            ),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = TextWhite
                        )
                    }
                }
            }
            WallpaperMediaType.SHADER -> {
                if (isShader) {
                    WallpaperResetOnlyButton(
                        armedReset = armedReset,
                        onResetClick = {
                            if (!armedReset) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                armedReset = true
                            } else {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                prefs.clearCustomWallpaper()
                                armedReset = false
                            }
                        }
                    )
                }
            }
        }

        // Single shared tuning sliders
        if (hasCustomWallpaper) {
            if ((selectedTab == WallpaperMediaType.PHOTO && isPhoto) || (selectedTab == WallpaperMediaType.VIDEO && isVideo)) {
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_wallpaper_blur),
                    valueText = "${sliderBlur.roundToInt()} dp",
                    value = sliderBlur,
                    onValueChange = {
                        sliderBlur = it
                        prefs.setWallpaperBlur(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setWallpaperBlur(sliderBlur, persist = true)
                    },
                    valueRange = 0f..25f,
                    steps = 24,
                    accentColor = effectiveAccent
                )
            }

            if (selectedTab == WallpaperMediaType.SHADER && isShader) {
                SettingsCompactSliderRow(
                    label = stringResource(R.string.settings_customization_wallpaper_shader_speed),
                    valueText = String.format(Locale.US, "%.1fx", sliderShaderSpeed),
                    value = sliderShaderSpeed,
                    onValueChange = {
                        sliderShaderSpeed = it
                        prefs.setWallpaperShaderSpeed(it, persist = false)
                    },
                    onValueChangeFinished = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        prefs.setWallpaperShaderSpeed(sliderShaderSpeed, persist = true)
                    },
                    valueRange = PreferencesManager.WALLPAPER_SHADER_SPEED_MIN..PreferencesManager.WALLPAPER_SHADER_SPEED_MAX,
                    accentColor = effectiveAccent
                )
            }

            SettingsCompactSliderRow(
                label = stringResource(R.string.settings_customization_wallpaper_dim),
                valueText = "${(sliderDim * 100f).roundToInt()}%",
                value = sliderDim,
                onValueChange = {
                    sliderDim = it
                    prefs.setWallpaperDim(it, persist = false)
                },
                onValueChangeFinished = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    prefs.setWallpaperDim(sliderDim, persist = true)
                },
                valueRange = 0.10f..0.85f,
                accentColor = effectiveAccent
            )

            if (selectedTab == WallpaperMediaType.VIDEO && isVideo) {
                SettingsInlineSwitchLine(
                    title = stringResource(R.string.settings_customization_wallpaper_video_power_save),
                    checked = videoPowerSave,
                    onCheckedChange = { checked -> prefs.setWallpaperVideoPowerSave(checked) },
                    accentColor = effectiveAccent
                )
            }
        }

        SettingsRowDivider()

        // Presets strip
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_customization_presets_title),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextWhite
                )

                AnimatedVisibility(
                    visible = hasCustomWallpaper,
                    enter = if (animationsDisabled) EnterTransition.None else fadeIn(tween(160)) + expandHorizontally(tween(180)),
                    exit = if (animationsDisabled) ExitTransition.None else fadeOut(tween(140)) + shrinkHorizontally(tween(150))
                ) {
                    Text(
                        text = "+ ${stringResource(R.string.settings_customization_preset_save_btn)}",
                        color = effectiveAccent,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(enabled = !isProcessing) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                showSavePresetCard = !showSavePresetCard
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            AnimatedVisibility(
                visible = showSavePresetCard && hasCustomWallpaper,
                enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                    tween(180, easing = FastOutSlowInEasing)
                ) + fadeIn(tween(150)),
                exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                    tween(150, easing = FastOutSlowInEasing)
                ) + fadeOut(tween(120))
            ) {
                val defaultPresetName = stringResource(
                    when {
                        isShader -> R.string.settings_wallpaper_shader_preset_default
                        isVideo -> R.string.settings_wallpaper_video_preset_default
                        else -> R.string.settings_wallpaper_photo_preset_default
                    }
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BasicTextField(
                        value = newPresetTitle,
                        onValueChange = { newPresetTitle = it },
                        singleLine = true,
                        textStyle = TextStyle(color = TextWhite, fontSize = 12.sp),
                        cursorBrush = SolidColor(effectiveAccent),
                        modifier = Modifier.weight(1f),
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 34.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .border(1.dp, AmoledBorder, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (newPresetTitle.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.settings_customization_preset_name_hint),
                                        color = TextMuted,
                                        fontSize = 11.5.sp,
                                        maxLines = 1
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    SettingsOptionChip(
                        label = stringResource(R.string.settings_customization_preset_save_btn),
                        selected = true,
                        accentColor = effectiveAccent,
                        horizontalPadding = 12.dp,
                        onClick = {
                            val titleToSave = newPresetTitle.trim().ifEmpty { defaultPresetName }
                            coroutineScope.launch {
                                prefs.saveCurrentAsUserPreset(titleToSave)
                                newPresetTitle = ""
                                showSavePresetCard = false
                            }
                        }
                    )
                }
            }

            val presetsScrollState = rememberScrollState()

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalFadingEdges(presetsScrollState)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(presetsScrollState),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    allPresets.forEach { preset ->
                        val isPresetActive = if (preset.id == WallpaperPreset.PRESET_ID_DEFAULT_AMOLED) {
                            !hasCustomWallpaper
                        } else {
                            hasCustomWallpaper && activePresetId == preset.id
                        }
                        WallpaperPresetCard(
                            preset = preset,
                            isActive = isPresetActive,
                            accentColor = effectiveAccent,
                            onSelect = {
                                coroutineScope.launch {
                                    isProcessing = true
                                    errorMessage = null
                                    try {
                                        val res = prefs.applyPreset(preset)
                                        if (res.isFailure) {
                                            errorMessage = res.exceptionOrNull()?.localizedMessage ?: "Unknown error"
                                        } else {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            armedReset = false
                                        }
                                    } catch (e: Exception) {
                                        errorMessage = e.localizedMessage ?: "Unknown error"
                                    } finally {
                                        isProcessing = false
                                    }
                                }
                            },
                            onDelete = if (!preset.isBuiltIn) {
                                {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    prefs.deleteUserPreset(preset.id)
                                }
                            } else null
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WallpaperActionBar(
    replaceText: String,
    armedReset: Boolean,
    enabled: Boolean,
    onReplace: () -> Unit,
    onResetClick: () -> Unit
) {
    val red = Color(0xFFEF4444)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(9.dp))
                .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
                .springPress(onClick = { if (enabled) onReplace() })
                .padding(vertical = 8.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MirrlyIcon(id = R.drawable.ic_refresh, contentDescription = null, tint = TextWhite, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = replaceText,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(9.dp))
                .border(1.dp, if (armedReset) red else AmoledBorder, RoundedCornerShape(9.dp))
                .springPress(onClick = { if (enabled) onResetClick() })
                .padding(vertical = 8.dp, horizontal = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            MirrlyIcon(id = R.drawable.ic_trash, contentDescription = null, tint = red, modifier = Modifier.size(13.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = stringResource(
                    if (armedReset) R.string.settings_wallpaper_reset_confirm_short
                    else R.string.settings_customization_wallpaper_reset
                ),
                fontSize = 11.5.sp,
                fontWeight = if (armedReset) FontWeight.Bold else FontWeight.Medium,
                color = red,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun WallpaperResetOnlyButton(
    armedReset: Boolean,
    onResetClick: () -> Unit
) {
    val red = Color(0xFFEF4444)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 36.dp)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, if (armedReset) red else AmoledBorder, RoundedCornerShape(9.dp))
            .springPress(onClick = onResetClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        MirrlyIcon(id = R.drawable.ic_trash, contentDescription = null, tint = red, modifier = Modifier.size(13.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(
            text = stringResource(
                if (armedReset) R.string.settings_wallpaper_reset_confirm_short
                else R.string.settings_customization_wallpaper_reset
            ),
            fontSize = 11.5.sp,
            fontWeight = if (armedReset) FontWeight.Bold else FontWeight.Medium,
            color = red
        )
    }
}

@Composable
internal fun WallpaperPresetCard(
    preset: WallpaperPreset,
    isActive: Boolean,
    accentColor: Color,
    onSelect: () -> Unit,
    onDelete: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val previewPath = remember(preset) { preset.resolveStaticPreviewPath() }
    val previewImage = rememberWallpaperImage(path = previewPath, revision = 0L)

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Transparent,
        border = BorderStroke(
            width = if (isActive) 1.5.dp else 1.dp,
            color = if (isActive) accentColor else AmoledBorder
        ),
        modifier = modifier
            .width(96.dp)
            .heightIn(min = 132.dp)
            .clip(RoundedCornerShape(12.dp))
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onSelect()
            })
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(86.dp)
                    .clip(RoundedCornerShape(topStart = 11.dp, topEnd = 11.dp))
                    .background(Color.Black)
            ) {
                if (preset.type == PreferencesManager.WALLPAPER_TYPE_VIDEO) {
                    PresetVideoPreview(
                        videoPath = preset.filePath,
                        assetPath = preset.previewAssetPath?.takeIf { it.endsWith(".mp4") } ?: preset.assetPath,
                        previewImage = previewImage,
                        startDelayMs = 150L,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (previewImage != null) {
                    Image(
                        bitmap = previewImage.bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                }

                if (onDelete != null && !preset.isBuiltIn) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(4.dp)
                            .size(18.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.72f))
                            .border(1.dp, Color(0xFFEF4444).copy(alpha = 0.6f), CircleShape)
                            .clickable {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDelete()
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "×",
                            color = Color(0xFFEF4444),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp)
            ) {
                val displayTitle = preset.titleRes?.let { stringResource(it) } ?: preset.title
                Text(
                    text = displayTitle,
                    fontSize = 10.5.sp,
                    fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                    color = if (isActive) TextWhite else TextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "${preset.blurDp.roundToInt()} dp · ${(preset.dimFactor * 100).roundToInt()}%",
                    fontSize = 9.sp,
                    fontFamily = FontFamily.Monospace,
                    color = TextMuted,
                    maxLines = 1
                )
            }
        }
    }
}

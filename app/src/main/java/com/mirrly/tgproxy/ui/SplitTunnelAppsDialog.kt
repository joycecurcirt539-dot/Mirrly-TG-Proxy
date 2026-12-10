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
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.vpn.SplitTunnelPresets
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBackground
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.AmoledSurfaceHigh
import com.mirrly.tgproxy.ui.theme.ProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SplitTunnelAppsDialog(
    vpnColors: ProtocolColors,
    selectedPackages: Set<String>,
    isAllowlist: Boolean = false,
    onSave: (Set<String>, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var currentSelection by remember { mutableStateOf(selectedPackages) }
    var draftAllowlist by remember { mutableStateOf(isAllowlist) }
    var searchQuery by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(true) }
    var installedApps by remember { mutableStateOf<List<InstalledAppEntry>>(emptyList()) }
    var isPresetHelpExpanded by remember { mutableStateOf(false) }
    var presetFeedback by remember { mutableStateOf<String?>(null) }
    val decodedIcons = remember { mutableStateMapOf<String, ImageBitmap>() }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val list = loadInstalledAppEntries(
                context = context,
                extraPackages = SplitTunnelPresets.TELEMETRY_PACKAGES + selectedPackages
            )
            withContext(Dispatchers.Main) {
                installedApps = list
                isLoading = false
            }
        }
    }

    val filteredApps = remember(installedApps, searchQuery) {
        if (searchQuery.isBlank()) {
            installedApps
        } else {
            val q = searchQuery.trim().lowercase()
            installedApps.filter {
                it.label.lowercase().contains(q) || it.packageName.lowercase().contains(q)
            }
        }
    }

    val installedPackageSet = remember(installedApps) {
        installedApps.mapTo(LinkedHashSet()) { it.packageName }
    }
    val visiblePackages = remember(filteredApps) {
        filteredApps.mapTo(LinkedHashSet()) { it.packageName }
    }
    val hasActiveFilter = searchQuery.isNotBlank()
    val canSelectVisible = visiblePackages.any { it !in currentSelection }
    val canDeselectVisible = if (hasActiveFilter) {
        visiblePackages.any { it in currentSelection }
    } else {
        currentSelection.isNotEmpty()
    }

    MirrlyModalBottomSheet(
        onDismissRequest = onDismiss,
        maxTabletWidth = 480.dp,
        containerColor = AmoledBackground.copy(alpha = 0.94f),
        scrimColor = AmoledBackground.copy(alpha = 0.65f),
        enableBackdropBlur = true,
        blurRadiusPx = 60
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
        ) {
            val headerSubtitle = if (hasActiveFilter) {
                stringResource(
                    R.string.vpn_split_tunnel_filtered_count,
                    currentSelection.size,
                    filteredApps.size,
                    installedApps.size
                )
            } else {
                stringResource(R.string.vpn_selected_count, currentSelection.size, installedApps.size)
            }

            MirrlyBottomSheetHeader(
                title = stringResource(R.string.vpn_split_tunnel_dialog_title),
                subtitle = headerSubtitle,
                onClose = onDismiss
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
            ) {
                // Mode switch strip (Exclude vs Allowlist)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(
                        false to stringResource(R.string.vpn_split_tunnel_mode_disallow),
                        true to stringResource(R.string.vpn_split_tunnel_mode_allow)
                    ).forEach { (isAllow, label) ->
                        val isSelected = draftAllowlist == isAllow
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 36.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (isSelected) vpnColors.primary.copy(alpha = 0.12f)
                                    else Color.Transparent
                                )
                                .border(
                                    1.dp,
                                    if (isSelected) vpnColors.primary.copy(alpha = 0.6f)
                                    else AmoledBorder,
                                    RoundedCornerShape(8.dp)
                                )
                                .springPress(
                                    onClick = {
                                        if (draftAllowlist != isAllow) {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            draftAllowlist = isAllow
                                            presetFeedback = null
                                            if (isAllow) {
                                                isPresetHelpExpanded = false
                                            }
                                        }
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 7.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                color = if (isSelected) vpnColors.primary else TextMuted,
                                fontSize = 11.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                textAlign = TextAlign.Center,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Search input
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, AmoledBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = {
                                searchQuery = it
                                presetFeedback = null
                            },
                            singleLine = true,
                            cursorBrush = SolidColor(vpnColors.primary),
                            textStyle = TextStyle(color = TextWhite, fontSize = 13.sp),
                            modifier = Modifier.weight(1f),
                            decorationBox = { innerTextField ->
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.vpn_split_tunnel_search_hint),
                                        color = TextMuted,
                                        fontSize = 13.sp
                                    )
                                }
                                innerTextField()
                            }
                        )
                        if (searchQuery.isNotEmpty()) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(28.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .springPress(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            searchQuery = ""
                                        }
                                    )
                            ) {
                                MirrlyIcon(
                                    id = R.drawable.ic_close,
                                    contentDescription = stringResource(R.string.vpn_split_tunnel_reset_search),
                                    tint = TextMuted,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // Search-scoped Select / Deselect row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val selectLabel = if (hasActiveFilter) {
                        stringResource(R.string.vpn_split_tunnel_select_filtered)
                    } else {
                        stringResource(R.string.vpn_split_tunnel_select_all)
                    }
                    val deselectLabel = if (hasActiveFilter) {
                        stringResource(R.string.vpn_split_tunnel_deselect_filtered)
                    } else {
                        stringResource(R.string.vpn_split_tunnel_deselect_all)
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (canSelectVisible) AmoledBorder else AmoledBorder.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .springPress(
                                enabled = canSelectVisible,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentSelection = currentSelection + visiblePackages
                                    presetFeedback = null
                                }
                            )
                    ) {
                        Text(
                            text = selectLabel,
                            color = if (canSelectVisible) TextWhite.copy(alpha = 0.85f) else TextMuted.copy(alpha = 0.45f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                        )
                    }

                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = Color.Transparent,
                        border = BorderStroke(
                            1.dp,
                            if (canDeselectVisible) AmoledBorder else AmoledBorder.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .springPress(
                                enabled = canDeselectVisible,
                                onClick = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentSelection = if (hasActiveFilter) {
                                        currentSelection - visiblePackages
                                    } else {
                                        emptySet()
                                    }
                                    presetFeedback = null
                                }
                            )
                    ) {
                        Text(
                            text = deselectLabel,
                            color = if (canDeselectVisible) TextMuted else TextMuted.copy(alpha = 0.45f),
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                        )
                    }
                }

                // Mode-aware quick presets (only in Exclude mode)
                AnimatedVisibility(
                    visible = !draftAllowlist && !isLoading,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = vpnColors.primary.copy(alpha = 0.08f),
                                border = BorderStroke(1.dp, vpnColors.primary.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .springPress(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val matches = SplitTunnelPresets.findRussianServicePackages(installedPackageSet)
                                            val added = (matches - currentSelection).size
                                            currentSelection = currentSelection + matches
                                            presetFeedback = when {
                                                matches.isEmpty() -> context.getString(R.string.vpn_split_tunnel_preset_ru_none)
                                                added == 0 -> context.getString(R.string.vpn_split_tunnel_preset_ru_already, matches.size)
                                                else -> context.getString(R.string.vpn_split_tunnel_preset_ru_added, added)
                                            }
                                        }
                                    )
                            ) {
                                Text(
                                    text = stringResource(R.string.vpn_split_tunnel_preset_ru),
                                    color = vpnColors.primary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, AmoledBorder),
                                modifier = Modifier
                                    .weight(1f)
                                    .springPress(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val matches = SplitTunnelPresets.findTelemetryPackages(installedPackageSet)
                                            val added = (matches - currentSelection).size
                                            currentSelection = currentSelection + matches
                                            presetFeedback = when {
                                                matches.isEmpty() -> context.getString(R.string.vpn_split_tunnel_preset_telemetry_none)
                                                added == 0 -> context.getString(R.string.vpn_split_tunnel_preset_telemetry_already, matches.size)
                                                else -> context.getString(R.string.vpn_split_tunnel_preset_telemetry_added, added)
                                            }
                                        }
                                    )
                            ) {
                                Text(
                                    text = stringResource(R.string.vpn_split_tunnel_preset_telemetry),
                                    color = TextWhite.copy(alpha = 0.85f),
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                )
                            }

                            SettingsHelpButton(
                                isExpanded = isPresetHelpExpanded,
                                accentColor = vpnColors.primary,
                                onClick = { isPresetHelpExpanded = !isPresetHelpExpanded }
                            )
                        }

                        SettingsInlineReveal(
                            visible = isPresetHelpExpanded,
                            description = stringResource(R.string.vpn_split_tunnel_presets_help),
                            accentColor = vpnColors.primary
                        )

                        AnimatedVisibility(
                            visible = !presetFeedback.isNullOrBlank(),
                            enter = expandVertically() + fadeIn(),
                            exit = shrinkVertically() + fadeOut()
                        ) {
                            Text(
                                text = presetFeedback.orEmpty(),
                                color = vpnColors.primary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(color = vpnColors.primary, strokeWidth = 2.dp)
                    }
                } else if (filteredApps.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 140.dp)
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)
                    ) {
                        Text(
                            text = stringResource(R.string.vpn_split_tunnel_empty_search),
                            color = TextMuted,
                            fontSize = 12.5.sp,
                            textAlign = TextAlign.Center
                        )
                        if (hasActiveFilter) {
                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = Color.Transparent,
                                border = BorderStroke(1.dp, vpnColors.primary.copy(alpha = 0.5f)),
                                modifier = Modifier.springPress(
                                    onClick = {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        searchQuery = ""
                                    }
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.vpn_split_tunnel_reset_search),
                                    color = vpnColors.primary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .heightIn(max = 320.dp)
                            .fadingEdges(topFadeHeight = 12.dp, bottomFadeHeight = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        items(filteredApps.size, key = { filteredApps[it].packageName }) { idx ->
                            val app = filteredApps[idx]
                            val isChecked = currentSelection.contains(app.packageName)

                            if (app.icon != null && !decodedIcons.containsKey(app.packageName)) {
                                LaunchedEffect(app.packageName) {
                                    val rendered = withContext(Dispatchers.IO) {
                                        renderBoundedAppIcon(app.icon)
                                    }
                                    if (rendered != null) {
                                        decodedIcons[app.packageName] = rendered
                                    }
                                }
                            }

                            val iconBitmap = decodedIcons[app.packageName]

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (isChecked) vpnColors.primary.copy(alpha = 0.08f) else Color.Transparent,
                                border = BorderStroke(
                                    1.dp,
                                    if (isChecked) vpnColors.primary.copy(alpha = 0.35f) else Color.Transparent
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .springPress(
                                        onClick = {
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            presetFeedback = null
                                            currentSelection = if (isChecked) {
                                                currentSelection - app.packageName
                                            } else {
                                                currentSelection + app.packageName
                                            }
                                        }
                                    )
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (iconBitmap != null) {
                                        Image(
                                            bitmap = iconBitmap,
                                            contentDescription = null,
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .size(32.dp)
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(AmoledSurfaceHigh),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = app.label.take(1).uppercase(),
                                                color = TextMuted,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = app.label,
                                            color = TextWhite,
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = app.packageName,
                                            color = TextMuted,
                                            fontSize = 10.5.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }

                                    InertialSpringSwitch(
                                        checked = isChecked,
                                        onCheckedChange = { checked ->
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            presetFeedback = null
                                            currentSelection = if (checked) {
                                                currentSelection + app.packageName
                                            } else {
                                                currentSelection - app.packageName
                                            }
                                        },
                                        activeColor = vpnColors.primary,
                                        modifier = Modifier.graphicsLayer { scaleX = 0.85f; scaleY = 0.85f }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(6.dp))

            MirrlyActionDock {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = vpnColors.primary,
                    modifier = Modifier
                        .fillMaxWidth()
                        .springPress(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onSave(currentSelection, draftAllowlist)
                            }
                        )
                ) {
                    Text(
                        text = stringResource(R.string.vpn_split_tunnel_apply),
                        color = Color.Black,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            }
        }
    }
}

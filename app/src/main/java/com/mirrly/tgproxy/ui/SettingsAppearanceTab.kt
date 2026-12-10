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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.staggeredEntrance

@Composable
fun SettingsAppearanceTab(
    expandWallpaperOnOpen: Boolean,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    onDeepInfoClick: (String) -> Unit,
    onOpenAiChat: ((String?) -> Unit)? = null
) {
    val prefs = MirrlyApplication.instance.prefsManager
    val accent = LocalProtocolColors.current.primary
    val isHomeModeSwipeEnabled by prefs.isHomeModeSwipeEnabledFlow.collectAsState()
    val isWorkerSwipeEnabled by prefs.isWorkerSwipeEnabledFlow.collectAsState()
    val isRonButtonEnabled by prefs.ronButtonEnabledFlow.collectAsState()
    var showSuggestIdeaDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggeredEntrance(index = 0),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // ── 1. ОФОРМЛЕНИЕ ────────────────────────────────────────────────────
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_appearance))
            SettingsGroupCard {
                SettingsWallpaperCard(
                    accentColor = accent,
                    autoExpand = expandWallpaperOnOpen,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
                SettingsRowDivider()
                SettingsThemeAccentCard(
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
                SettingsRowDivider()
                SettingsCentralButtonsCard(
                    accentColor = accent,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick,
                    onOpenAiChat = onOpenAiChat
                )
                SettingsRowDivider()
                SettingsAppIconCard(
                    accentColor = accent,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
                SettingsRowDivider()
                SettingsParticleDynamicsCard(
                    accentColor = accent,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
                SettingsRowDivider()
                SettingsUiDimensionsCard(
                    accentColor = accent,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
                SettingsRowDivider()
                SettingsHapticCard(
                    accentColor = accent,
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    onInfoClick = onDeepInfoClick
                )
            }
        }

        // ── 2. ЖЕСТЫ ─────────────────────────────────────────────────────────
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_gestures))
            SettingsGroupCard {
                SettingsSwitchRow(
                    rowKey = "gesture_home_mode_swipe",
                    title = stringResource(R.string.settings_home_mode_swipe_title),
                    inlineDesc = stringResource(R.string.settings_inline_home_swipe),
                    checked = isHomeModeSwipeEnabled,
                    onCheckedChange = { prefs.setHomeModeSwipeEnabled(it) },
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_diag_protocol
                )
                SettingsRowDivider()
                SettingsSwitchRow(
                    rowKey = "gesture_worker_swipe",
                    title = stringResource(R.string.settings_worker_swipe_title),
                    inlineDesc = stringResource(R.string.settings_inline_worker_swipe),
                    checked = isWorkerSwipeEnabled,
                    onCheckedChange = { prefs.setWorkerSwipeEnabled(it) },
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_arrow_down
                )
            }
        }

        // ── 3. ПРИКОЛЮШКИ ПОДПИСЧИКОВ ─────────────────────────────────────────
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_subscriber_perks))
            SettingsGroupCard {
                SettingsSwitchRow(
                    rowKey = "perks_ron_button",
                    title = stringResource(R.string.settings_ron_button_title),
                    inlineDesc = stringResource(R.string.settings_inline_ron_button),
                    checked = isRonButtonEnabled,
                    onCheckedChange = { prefs.setRonButtonEnabled(it) },
                    expandedInfoKey = expandedInfoKey,
                    onToggleInfo = onToggleInfo,
                    accentColor = accent,
                    leadingIcon = R.drawable.ic_star
                )
                SettingsRowDivider()
                Text(
                    text = stringResource(R.string.settings_subscriber_perks_desc),
                    color = TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.5.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 2.dp)
                )
                SettingsActionRow(
                    rowKey = "perks_suggest_idea",
                    title = stringResource(R.string.settings_subscriber_perks_suggest),
                    valueText = stringResource(R.string.tg_channel_tag_handle),
                    valueColor = accent,
                    leadingIcon = R.drawable.ic_telegram,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = { showSuggestIdeaDialog = true }
                )
            }
        }
    }

    if (showSuggestIdeaDialog) {
        ExternalLinkConfirmDialog(
            url = "https://t.me/WhyOKyHb",
            onDismiss = { showSuggestIdeaDialog = false },
            title = stringResource(R.string.settings_subscriber_perks_dialog_title),
            description = stringResource(R.string.settings_subscriber_perks_dialog_desc)
        )
    }
}

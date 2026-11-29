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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.UpdateManager
import com.mirrly.tgproxy.ui.theme.LocalCardShape
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.lightSweep
import com.mirrly.tgproxy.ui.theme.staggeredEntrance
import kotlinx.coroutines.launch

@Composable
fun SettingsAboutTab(
    onOpenAbout: () -> Unit,
    onOpenTelegramChannel: () -> Unit,
    onDonateClick: () -> Unit,
    onOpenUpdate: () -> Unit,
    onOpenHallOfFame: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val accent = LocalProtocolColors.current.primary
    val cardShape = LocalCardShape.current

    var isCheckingUpdate by remember { mutableStateOf(false) }
    val currentUpdateInfo by UpdateManager.updateState.collectAsState()
    val isUpdateAvailable = currentUpdateInfo?.isUpdateAvailable == true

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .staggeredEntrance(index = 0),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            SettingsGroupHeader(title = stringResource(R.string.settings_group_about))
            SettingsGroupCard {
                SettingsActionRow(
                    rowKey = "about_hall_of_fame",
                    title = stringResource(R.string.settings_hall_of_fame_title),
                    leadingIcon = R.drawable.ic_hall_of_fame,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = onOpenHallOfFame,
                    modifier = Modifier.lightSweep(
                        isEnabled = true,
                        shape = cardShape,
                        sweepColor = accent
                    )
                )
                SettingsRowDivider()
                SettingsActionRow(
                    rowKey = "about_tg_channel",
                    title = stringResource(R.string.tg_channel_topbar_title),
                    leadingIcon = R.drawable.ic_telegram,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = onOpenTelegramChannel
                )
                SettingsRowDivider()
                SettingsActionRow(
                    rowKey = "about_dev",
                    title = stringResource(R.string.settings_about_dev_title),
                    leadingIcon = R.drawable.ic_user,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = onOpenAbout
                )
                SettingsRowDivider()
                SettingsActionRow(
                    rowKey = "about_donate",
                    title = stringResource(R.string.settings_support_dev),
                    leadingIcon = R.drawable.ic_donate,
                    leadingIconTint = accent,
                    accentColor = accent,
                    onClick = onDonateClick
                )
                SettingsRowDivider()
                SettingsActionRow(
                    rowKey = "about_update",
                    title = if (isUpdateAvailable) {
                        stringResource(R.string.settings_update_available)
                    } else {
                        stringResource(R.string.settings_btn_check_updates)
                    },
                    titleColor = if (isUpdateAvailable) accent else TextWhite,
                    valueText = when {
                        isCheckingUpdate -> stringResource(R.string.settings_update_checking)
                        isUpdateAvailable -> currentUpdateInfo?.versionName
                        else -> null
                    },
                    valueColor = accent,
                    leadingIcon = R.drawable.ic_refresh,
                    leadingIconTint = accent,
                    accentColor = accent,
                    trailingContent = if (isCheckingUpdate) {
                        {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = accent,
                                strokeWidth = 2.dp
                            )
                        }
                    } else null,
                    onClick = {
                        if (isUpdateAvailable) {
                            onOpenUpdate()
                        } else if (!isCheckingUpdate) {
                            isCheckingUpdate = true
                            coroutineScope.launch {
                                val result = UpdateManager.checkForUpdates(
                                    context,
                                    notifyIfFound = false,
                                    forceRefresh = true
                                )
                                isCheckingUpdate = false
                                result.fold(
                                    onSuccess = { info ->
                                        if (info.isUpdateAvailable) {
                                            onOpenUpdate()
                                        } else {
                                            Toast.makeText(
                                                context,
                                                context.getString(R.string.settings_update_actual),
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    },
                                    onFailure = { err ->
                                        Toast.makeText(
                                            context,
                                            context.getString(
                                                R.string.settings_update_check_err,
                                                err.localizedMessage ?: ""
                                            ),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                )
                            }
                        }
                    }
                )
            }
        }
    }
}

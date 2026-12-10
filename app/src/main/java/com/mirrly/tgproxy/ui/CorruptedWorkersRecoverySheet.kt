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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.ForeignConfigKind
import com.mirrly.tgproxy.core.WorkerDomainNormalizer
import com.mirrly.tgproxy.core.WorkerProfile
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBackground
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.BloodRed
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import com.mirrly.tgproxy.ui.theme.lightSweep
import com.mirrly.tgproxy.ui.theme.springPress

private fun sanitizeSingleLine(raw: String): String {
    return raw.replace(Regex("""[\r\n\t]+"""), " ").trim()
}

/**
 * One-time recovery sheet shown on startup if previously saved corrupted worker entries
 * (such as an entire pasted WireGuard / AmneziaWG config) are detected.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CorruptedWorkersRecoverySheet(
    corruptedWorkers: List<WorkerProfile>,
    onDeleteCorrupted: () -> Unit,
    onKeepForMemories: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val accentColor = LocalProtocolColors.current.primary
    val firstBroken = corruptedWorkers.firstOrNull() ?: return
    val detectedKind = corruptedWorkers
        .map { WorkerDomainNormalizer.detectForeignConfigKind(it.domain) }
        .firstOrNull { it != ForeignConfigKind.NONE }
        ?: ForeignConfigKind.NONE
    val hasExposedPrivateKey = corruptedWorkers.any {
        WorkerDomainNormalizer.containsWireGuardPrivateKey(it.domain)
    }

    val safePreviewName = sanitizeSingleLine(firstBroken.name).ifEmpty {
        stringResource(R.string.wm_default_custom_name)
    }
    val safePreviewDomain = sanitizeSingleLine(firstBroken.domain)

    MirrlyModalBottomSheet(
        onDismissRequest = onKeepForMemories,
        maxTabletWidth = 480.dp,
        containerColor = AmoledBackground.copy(alpha = 0.94f),
        scrimColor = AmoledBackground.copy(alpha = 0.65f),
        borderWidth = 0.dp,
        enableBackdropBlur = true,
        blurRadiusPx = 60
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .fadingEdges(topFadeHeight = 10.dp, bottomFadeHeight = 16.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = CircleShape,
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, BloodRed.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_bug,
                            modifier = Modifier.size(14.dp),
                            tint = BloodRed
                        )
                        Text(
                            text = stringResource(R.string.corrupted_worker_badge),
                            color = BloodRed,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.6.sp
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.corrupted_worker_title),
                        color = TextWhite,
                        fontSize = 19.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 24.sp
                    )
                    Text(
                        text = stringResource(
                            when (detectedKind) {
                                ForeignConfigKind.WIREGUARD_AWG -> R.string.corrupted_worker_message_wg
                                ForeignConfigKind.PROXY_URI -> R.string.corrupted_worker_message_proxy_uri
                                ForeignConfigKind.WORKER_SCRIPT -> R.string.corrupted_worker_message_script
                                ForeignConfigKind.STRUCTURED_CONFIG -> R.string.corrupted_worker_message_config
                                ForeignConfigKind.NONE -> R.string.corrupted_worker_message_generic
                            }
                        ),
                        color = TextMuted,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }

                // Compact bounded preview (never expands off-screen regardless of pasted config length)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color.Transparent)
                        .border(1.dp, BloodRed.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Text(
                        text = stringResource(R.string.corrupted_worker_preview_badge),
                        color = BloodRed,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.5.sp
                    )
                    Text(
                        text = safePreviewName,
                        color = TextWhite,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = safePreviewDomain,
                        color = TextMuted,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (corruptedWorkers.size > 1) {
                        Text(
                            text = stringResource(R.string.corrupted_worker_more_count, corruptedWorkers.size - 1),
                            color = accentColor,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }

                if (hasExposedPrivateKey) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, AmoledBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        MirrlyIcon(
                            id = R.drawable.ic_shield,
                            tint = accentColor,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(15.dp)
                        )
                        Text(
                            text = stringResource(R.string.corrupted_worker_key_warning),
                            color = TextMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            MirrlyActionDock {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, AmoledBorder),
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .springPress(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onKeepForMemories()
                            }
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.corrupted_worker_action_keep),
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = BloodRed.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, BloodRed),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .lightSweep(shape = RoundedCornerShape(12.dp), sweepColor = BloodRed)
                        .springPress(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                onDeleteCorrupted()
                            }
                        )
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.corrupted_worker_action_delete),
                            color = BloodRed,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

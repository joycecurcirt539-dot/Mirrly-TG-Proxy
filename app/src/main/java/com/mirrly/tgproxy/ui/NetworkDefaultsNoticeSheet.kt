/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBackground
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import com.mirrly.tgproxy.ui.theme.lightSweep
import com.mirrly.tgproxy.ui.theme.springPress

private data class DefaultsNoticeEntry(
    @DrawableRes val iconRes: Int,
    val titleRes: Int,
    val reasonRes: Int
)

/**
 * One-time bottom-sheet notification shown to existing users after resetting
 * network & media defaults to the optimal baseline, letting them keep the
 * changes or revert only those settings back to their previous values.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkDefaultsNoticeSheet(
    onAccept: () -> Unit,
    onDeclineAndRevert: () -> Unit
) {
    val context = LocalContext.current
    val primaryAccent = LocalProtocolColors.current.primary
    val shownAtMs = remember { android.os.SystemClock.elapsedRealtime() }

    val entries = listOf(
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_shield,
            titleRes = R.string.defaults_notice_item_tls_padding_title,
            reasonRes = R.string.defaults_notice_item_tls_padding_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_diag_cloudflare,
            titleRes = R.string.defaults_notice_item_flowseal_dc_title,
            reasonRes = R.string.defaults_notice_item_flowseal_dc_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_diag_rtt,
            titleRes = R.string.defaults_notice_item_keepalive_title,
            reasonRes = R.string.defaults_notice_item_keepalive_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_globe,
            titleRes = R.string.defaults_notice_item_dualstack_title,
            reasonRes = R.string.defaults_notice_item_dualstack_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_diag_bufferbloat,
            titleRes = R.string.defaults_notice_item_qos_title,
            reasonRes = R.string.defaults_notice_item_qos_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_diag_antenna,
            titleRes = R.string.defaults_notice_item_cellular_title,
            reasonRes = R.string.defaults_notice_item_cellular_desc
        ),
        DefaultsNoticeEntry(
            iconRes = R.drawable.ic_diag_media,
            titleRes = R.string.defaults_notice_item_media_title,
            reasonRes = R.string.defaults_notice_item_media_desc
        )
    )

    MirrlyModalBottomSheet(
        onDismissRequest = {
            if (android.os.SystemClock.elapsedRealtime() - shownAtMs >= 500L) {
                onAccept()
            }
        },
        maxTabletWidth = 480.dp,
        containerColor = AmoledBackground.copy(alpha = 0.92f),
        scrimColor = AmoledBackground.copy(alpha = 0.60f),
        borderWidth = 0.dp,
        enableBackdropBlur = true,
        blurRadiusPx = 60
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fadingEdges(topFadeHeight = 14.dp, bottomFadeHeight = 20.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = Color.Transparent,
                border = BorderStroke(1.dp, primaryAccent.copy(alpha = 0.45f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    MirrlyIcon(
                        id = R.drawable.ic_shield,
                        modifier = Modifier.size(14.dp),
                        tint = primaryAccent
                    )
                    Text(
                        text = stringResource(R.string.defaults_notice_badge),
                        color = primaryAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.5.sp
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.defaults_notice_title),
                    color = TextWhite,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Bold,
                    lineHeight = 24.sp
                )
                Text(
                    text = stringResource(R.string.defaults_notice_reason),
                    color = TextMuted,
                    fontSize = 13.sp,
                    lineHeight = 18.5.sp
                )
            }

            val listShape = RoundedCornerShape(16.dp)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(listShape)
                    .background(Color.Transparent)
                    .border(1.dp, AmoledBorder, listShape)
            ) {
                entries.forEachIndexed { index, entry ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MirrlyIcon(
                            id = entry.iconRes,
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(17.dp),
                            tint = primaryAccent
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = stringResource(entry.titleRes),
                                color = TextWhite,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                lineHeight = 18.sp
                            )
                            Text(
                                text = stringResource(entry.reasonRes),
                                color = TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 16.sp
                            )
                        }
                    }
                    if (index < entries.lastIndex) {
                        HorizontalDivider(
                            thickness = 1.dp,
                            color = AmoledBorder.copy(alpha = 0.45f)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                NoticeSheetActionButton(
                    text = stringResource(R.string.defaults_notice_action_accept),
                    iconRes = R.drawable.ic_check_circle,
                    borderColor = primaryAccent,
                    contentColor = TextWhite,
                    iconTint = primaryAccent,
                    containerTint = primaryAccent.copy(alpha = 0.09f),
                    enableLightSweep = true,
                    sweepColor = primaryAccent,
                    onClick = {
                        HapticHelper.performTapClick(context)
                        onAccept()
                    }
                )

                NoticeSheetActionButton(
                    text = stringResource(R.string.defaults_notice_action_revert),
                    iconRes = R.drawable.ic_refresh,
                    borderColor = AmoledBorder,
                    contentColor = TextWhite,
                    iconTint = TextMuted,
                    containerTint = Color.Transparent,
                    enableLightSweep = false,
                    sweepColor = primaryAccent,
                    onClick = {
                        HapticHelper.performTapClick(context)
                        onDeclineAndRevert()
                    }
                )
            }
        }
    }
}

@Composable
private fun NoticeSheetActionButton(
    text: String,
    @DrawableRes iconRes: Int,
    borderColor: Color,
    contentColor: Color,
    iconTint: Color,
    containerTint: Color,
    enableLightSweep: Boolean,
    sweepColor: Color,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(containerTint)
            .border(1.dp, borderColor, shape)
            .then(
                if (enableLightSweep) {
                    Modifier.lightSweep(
                        isEnabled = true,
                        shape = shape,
                        borderWidth = 1.2.dp,
                        sweepColor = sweepColor
                    )
                } else {
                    Modifier
                }
            )
            .springPress(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        MirrlyIcon(
            id = iconRes,
            modifier = Modifier
                .padding(end = 8.dp)
                .size(18.dp),
            tint = iconTint
        )
        Text(
            text = text,
            color = contentColor,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

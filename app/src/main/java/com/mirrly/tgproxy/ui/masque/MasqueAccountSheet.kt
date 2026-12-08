/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.ui.masque

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.masque.MasqueIdentityInfo
import com.mirrly.tgproxy.service.masque.MasqueIdentityStore
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.ui.MirrlyModalBottomSheet
import com.mirrly.tgproxy.ui.MirrlyBottomSheetHeader
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.ProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.VpnUiState
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MasqueAccountSheet(
    vpnColors: ProtocolColors,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val vpnState by MasqueVpnService.vpnState.collectAsState()

    var identityInfo by remember { mutableStateOf<MasqueIdentityInfo?>(null) }
    var licenseInput by remember { mutableStateOf("") }
    var isBusy by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    suspend fun reloadIdentity() {
        identityInfo = withContext(Dispatchers.IO) {
            val raw = MasqueIdentityStore.loadIdentityJson(context)
            raw?.let { MasqueNativeEngine.inspectIdentity(it) }
        }
    }

    LaunchedEffect(Unit) {
        reloadIdentity()
    }

    val deviceName = "${Build.MANUFACTURER} ${Build.MODEL}"

    MirrlyModalBottomSheet(
        onDismissRequest = { if (!isBusy) onDismiss() },
        enableBackdropBlur = true
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MirrlyBottomSheetHeader(
                title = stringResource(R.string.masque_sheet_title),
                badgeText = if (identityInfo?.entitlement == "warp_plus") {
                    stringResource(R.string.masque_tile_tier_plus)
                } else {
                    stringResource(R.string.masque_tile_tier_free)
                },
                badgeColor = vpnColors.primary,
                onClose = { if (!isBusy) onDismiss() }
            )

            // Current identity status card (Outline-Only)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color.Transparent)
                    .border(1.dp, AmoledBorder, RoundedCornerShape(14.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val info = identityInfo
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.masque_sheet_device_id),
                        color = TextMuted,
                        fontSize = 12.sp
                    )
                    Text(
                        text = info?.deviceId?.take(14)?.plus("…")
                            ?: stringResource(R.string.masque_tile_account_unregistered),
                        color = TextWhite,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (info?.ipv4 != null || info?.ipv6 != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.masque_sheet_addresses),
                            color = TextMuted,
                            fontSize = 12.sp
                        )
                        Text(
                            text = listOfNotNull(info.ipv4, info.ipv6?.take(18)?.plus("…"))
                                .joinToString(" · "),
                            color = vpnColors.primary,
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // WARP+ license input
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = stringResource(R.string.masque_sheet_license_label),
                    color = TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
                OutlinedTextField(
                    value = licenseInput,
                    onValueChange = {
                        licenseInput = it
                        errorMessage = null
                    },
                    enabled = !isBusy,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.masque_sheet_license_hint),
                            fontSize = 12.sp,
                            color = TextMuted
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = vpnColors.primary,
                        unfocusedBorderColor = AmoledBorder,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        cursorColor = vpnColors.primary
                    ),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.5.sp,
                        color = TextWhite
                    )
                )
            }

            if (!errorMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, Color(0xFFFF5252).copy(alpha = 0.55f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = errorMessage.orEmpty(),
                        color = Color(0xFFFF8A80),
                        fontSize = 11.5.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val canBind = licenseInput.trim().isNotEmpty() && !isBusy
                Surface(
                    onClick = {
                        if (!canBind) return@Surface
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        isBusy = true
                        errorMessage = null
                        val key = licenseInput.trim()
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                var raw = MasqueIdentityStore.loadIdentityJson(context)
                                if (raw == null) {
                                    val reg = MasqueNativeEngine.registerFree(deviceName)
                                    if (!reg.ok || reg.identityJson == null) return@withContext reg
                                    MasqueIdentityStore.saveIdentityJson(context, reg.identityJson)
                                    raw = reg.identityJson
                                }
                                MasqueNativeEngine.bindLicense(raw, key, deviceName).also { bound ->
                                    if (bound.ok && bound.identityJson != null) {
                                        MasqueIdentityStore.saveIdentityJson(context, bound.identityJson)
                                    }
                                }
                            }
                            isBusy = false
                            if (res.ok) {
                                identityInfo = res
                                licenseInput = ""
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.masque_toast_license_bound),
                                    Toast.LENGTH_SHORT
                                ).show()
                                if (vpnState == VpnUiState.CONNECTED || vpnState == VpnUiState.CONNECTING) {
                                    MasqueVpnService.restart(context)
                                }
                            } else {
                                errorMessage = res.error ?: "Failed to bind WARP+ license"
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(44.dp)
                        .springPress(),
                    shape = RoundedCornerShape(12.dp),
                    color = if (canBind) vpnColors.primary.copy(alpha = 0.14f) else Color.Transparent,
                    border = BorderStroke(
                        1.dp,
                        if (canBind) vpnColors.primary.copy(alpha = 0.7f) else AmoledBorder
                    )
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = vpnColors.primary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.masque_sheet_working),
                                color = TextWhite,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                        } else {
                            Text(
                                text = stringResource(R.string.masque_sheet_btn_bind),
                                color = if (canBind) TextWhite else TextMuted,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Secondary row: Re-enroll OR Unbind License
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    onClick = {
                        if (isBusy) return@Surface
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        isBusy = true
                        errorMessage = null
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                MasqueNativeEngine.registerFree(deviceName).also { reg ->
                                    if (reg.ok && reg.identityJson != null) {
                                        MasqueIdentityStore.saveIdentityJson(context, reg.identityJson)
                                    }
                                }
                            }
                            isBusy = false
                            if (res.ok) {
                                identityInfo = res
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.masque_toast_enrolled),
                                    Toast.LENGTH_SHORT
                                ).show()
                                if (vpnState == VpnUiState.CONNECTED || vpnState == VpnUiState.CONNECTING) {
                                    MasqueVpnService.restart(context)
                                }
                            } else {
                                errorMessage = res.error ?: "Enrollment failed"
                            }
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .springPress(),
                    shape = RoundedCornerShape(10.dp),
                    color = Color.Transparent,
                    border = BorderStroke(1.dp, AmoledBorder)
                ) {
                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                        Text(
                            text = stringResource(R.string.masque_sheet_btn_reenroll),
                            color = TextMuted,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                if (identityInfo?.hasLicense == true || identityInfo?.entitlement == "warp_plus") {
                    Surface(
                        onClick = {
                            if (isBusy) return@Surface
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            isBusy = true
                            errorMessage = null
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    val raw = MasqueIdentityStore.loadIdentityJson(context)
                                        ?: return@withContext MasqueIdentityInfo(ok = false, error = "No identity")
                                    MasqueNativeEngine.unbindLicense(raw, deviceName).also { upd ->
                                        if (upd.ok && upd.identityJson != null) {
                                            MasqueIdentityStore.saveIdentityJson(context, upd.identityJson)
                                        }
                                    }
                                }
                                isBusy = false
                                if (res.ok) {
                                    identityInfo = res
                                    Toast.makeText(
                                        context,
                                        context.getString(R.string.masque_toast_license_unbound),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    if (vpnState == VpnUiState.CONNECTED || vpnState == VpnUiState.CONNECTING) {
                                        MasqueVpnService.restart(context)
                                    }
                                } else {
                                    errorMessage = res.error ?: "Failed to unbind license"
                                }
                            }
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(40.dp)
                            .springPress(),
                        shape = RoundedCornerShape(10.dp),
                        color = Color.Transparent,
                        border = BorderStroke(1.dp, AmoledBorder)
                    ) {
                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 8.dp)) {
                            Text(
                                text = stringResource(R.string.masque_sheet_btn_unbind),
                                color = TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            Text(
                text = stringResource(R.string.masque_sheet_credit),
                color = TextMuted.copy(alpha = 0.72f),
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

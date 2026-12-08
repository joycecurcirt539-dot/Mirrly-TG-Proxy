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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.masque.MasqueIdentityStore
import com.mirrly.tgproxy.service.masque.MasqueNativeEngine
import com.mirrly.tgproxy.service.masque.MasquePreferences
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.service.masque.MasqueVpnStatus
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.ProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.VpnUiState
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun MasqueVpnHomePanel(
    isCompact: Boolean,
    vpnState: VpnUiState,
    vpnStatus: MasqueVpnStatus,
    vpnColors: ProtocolColors,
    onTapAccount: () -> Unit,
    onTapSplitTunnel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val masquePrefs = remember { MasquePreferences.getInstance(context) }

    val transportPolicy by masquePrefs.transportPolicyFlow.collectAsState()
    val chromeFp by masquePrefs.chromeFingerprintFlow.collectAsState()
    val dnsMode by masquePrefs.dnsModeFlow.collectAsState()
    val splitEnabled by masquePrefs.splitTunnelEnabledFlow.collectAsState()
    val splitAllowlist by masquePrefs.splitTunnelAllowlistFlow.collectAsState()
    val splitPackages by masquePrefs.splitTunnelPackagesFlow.collectAsState()

    var hasSavedIdentity by remember { mutableStateOf(false) }
    var savedTier by remember { mutableStateOf("free") }

    LaunchedEffect(vpnState, vpnStatus.entitlement) {
        withContext(Dispatchers.IO) {
            val raw = MasqueIdentityStore.loadIdentityJson(context)
            val inspected = raw?.let { MasqueNativeEngine.inspectIdentity(it) }
            hasSavedIdentity = inspected?.ok == true
            savedTier = inspected?.entitlement ?: vpnStatus.entitlement
        }
    }

    val isConnected = vpnState == VpnUiState.CONNECTED
    val borderCol = if (isConnected) vpnColors.primary.copy(alpha = 0.42f) else AmoledBorder

    val transportSummary = if (isConnected && vpnStatus.transport.isNotBlank()) {
        if (vpnStatus.endpointFamily.isNotBlank()) {
            "${vpnStatus.transport} · ${vpnStatus.endpointFamily}"
        } else {
            vpnStatus.transport
        }
    } else {
        when (transportPolicy) {
            MasquePreferences.TRANSPORT_HTTP3 -> "MASQUE · HTTP/3"
            MasquePreferences.TRANSPORT_HTTP2 -> "MASQUE · HTTP/2"
            else -> if (chromeFp) "MASQUE · Chrome 155" else "MASQUE · Auto"
        }
    }

    val accountSummary = when {
        !hasSavedIdentity && !isConnected -> stringResource(R.string.masque_tile_account_unregistered)
        savedTier == "warp_plus" -> stringResource(R.string.masque_tile_tier_plus)
        else -> stringResource(R.string.masque_tile_tier_free)
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (isCompact) 6.dp else 10.dp)
    ) {
        // Two-tile outline summary card (Zero Background / Outline-Only)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(14.dp))
                .background(Color.Transparent)
                .border(1.dp, borderCol, RoundedCornerShape(14.dp))
                .padding(horizontal = 12.dp, vertical = if (isCompact) 9.dp else 11.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.masque_tile_transport_label),
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = transportSummary,
                    color = if (isConnected) vpnColors.primary else TextWhite,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isConnected) {
                    val dnsBadge = if (dnsMode != MasquePreferences.DNS_MODE_STANDARD && vpnStatus.activeDnsProvider.isNotBlank()) {
                        " · ${vpnStatus.activeDnsProvider}"
                    } else {
                        ""
                    }
                    Text(
                        text = "↓ ${formatMasqueBytes(vpnStatus.rxBytes)} · ↑ ${formatMasqueBytes(vpnStatus.txBytes)}$dnsBadge",
                        color = TextMuted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else if (dnsMode != MasquePreferences.DNS_MODE_STANDARD) {
                    Text(
                        text = "DNS · ${stringResource(if (dnsMode == MasquePreferences.DNS_MODE_SMART) R.string.masque_dns_mode_smart else R.string.masque_dns_mode_full)}",
                        color = TextMuted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Box(
                modifier = Modifier
                    .padding(horizontal = 10.dp)
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(AmoledBorder.copy(alpha = 0.65f))
            )

            Column(
                modifier = Modifier
                    .weight(0.85f)
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onTapAccount()
                    }),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.masque_tile_account_label),
                    color = TextMuted,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = accountSummary,
                    color = if (savedTier == "warp_plus") vpnColors.primary else TextWhite,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (isConnected && vpnStatus.assignedIpv4.isNotBlank()) {
                    Text(
                        text = vpnStatus.assignedIpv4,
                        color = TextMuted,
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (!isConnected && vpnStatus.phase == "error" && !vpnStatus.errorMessage.isNullOrBlank()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color.Transparent)
                    .border(1.dp, Color(0xFFFF5252).copy(alpha = 0.45f), RoundedCornerShape(10.dp))
                    .padding(horizontal = 12.dp, vertical = 7.dp)
            ) {
                Text(
                    text = vpnStatus.errorMessage,
                    color = Color(0xFFFF8A80),
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Action dock: Account/Key & Split Tunneling (no custom DNS button)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTapAccount()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .springPress(),
                shape = RoundedCornerShape(12.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, AmoledBorder)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    MirrlyIcon(
                        id = R.drawable.ic_shield,
                        contentDescription = stringResource(R.string.masque_action_account),
                        tint = if (savedTier == "warp_plus") vpnColors.primary else TextMuted.copy(alpha = 0.85f),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.masque_action_account),
                        color = TextWhite.copy(alpha = 0.85f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Surface(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTapSplitTunnel()
                },
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .springPress(),
                shape = RoundedCornerShape(12.dp),
                color = if (splitEnabled && splitPackages.isNotEmpty()) {
                    vpnColors.primary.copy(alpha = 0.10f)
                } else {
                    Color.Transparent
                },
                border = BorderStroke(
                    1.dp,
                    if (splitEnabled && splitPackages.isNotEmpty()) {
                        vpnColors.primary.copy(alpha = 0.48f)
                    } else {
                        AmoledBorder
                    }
                )
            ) {
                Row(
                    modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    MirrlyIcon(
                        id = R.drawable.ic_split_tunnel,
                        contentDescription = stringResource(R.string.vpn_action_split_tunnel),
                        tint = if (splitEnabled && splitPackages.isNotEmpty()) {
                            vpnColors.primary
                        } else {
                            TextMuted.copy(alpha = 0.85f)
                        },
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    val splitLabel = when {
                        splitEnabled && splitPackages.isNotEmpty() && splitAllowlist ->
                            stringResource(R.string.masque_action_split_include_count, splitPackages.size)
                        splitEnabled && splitPackages.isNotEmpty() ->
                            stringResource(R.string.masque_action_split_count, splitPackages.size)
                        else ->
                            stringResource(R.string.vpn_action_split_tunnel)
                    }
                    Text(
                        text = splitLabel,
                        color = if (splitEnabled && splitPackages.isNotEmpty()) vpnColors.primary else TextWhite.copy(alpha = 0.85f),
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

private fun formatMasqueBytes(bytes: Long): String {
    return when {
        bytes < 1024L -> "$bytes B"
        bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
        bytes < 1024L * 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        else -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }
}

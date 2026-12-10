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

import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.ProxyMode
import com.mirrly.tgproxy.core.WorkerProfile
import com.mirrly.tgproxy.core.WorkerStatus
import com.mirrly.tgproxy.service.WorkerPingTester
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.ActiveGreenLed
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.launch

/**
 * Compact inline Worker Manager embedded directly inside Settings -> Network -> Uplink.
 * Covers everyday actions (switch active worker, ping latency, add/remove node) without
 * navigating away, while preserving a footer shortcut to full Cloudflare Deploy & QR Scanner.
 */
@Composable
fun SettingsInlineWorkerAccordion(
    proxyMode: ProxyMode,
    useWorkerMtproto: Boolean,
    onEnableWorkerMtproto: () -> Unit,
    onOpenFullWorkerManager: () -> Unit,
    onRestartProxy: () -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    accentColor: Color
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val keyboardController = LocalSoftwareKeyboardController.current
    val app = MirrlyApplication.instance
    val prefs = app.prefsManager
    val animationsDisabled by prefs.animationsDisabledFlow.collectAsState()

    val activeMtprotoId by prefs.activeWorkerIdMtprotoFlow.collectAsState()
    val activeSocks5Id by prefs.activeWorkerIdSocks5Flow.collectAsState()
    val activeWorkerId = if (proxyMode == ProxyMode.MTPROTO) activeMtprotoId else activeSocks5Id

    var customWorkers by remember { mutableStateOf(prefs.getCustomWorkers()) }
    DisposableEffect(context) {
        val rawPrefs = context.getSharedPreferences("mirrly_tg_proxy_prefs", Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "custom_workers_json") {
                customWorkers = prefs.getCustomWorkers()
            }
        }
        rawPrefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { rawPrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    val rowKey = if (proxyMode == ProxyMode.MTPROTO) "net_mtproto_worker_mgr" else "net_socks5_worker_mgr"
    var isExpanded by rememberSaveable(proxyMode.name) { mutableStateOf(false) }
    val pingResults = remember { mutableStateMapOf<String, Pair<WorkerStatus, Long?>>() }
    var isPinging by remember { mutableStateOf(false) }
    var showAddForm by rememberSaveable(proxyMode.name) { mutableStateOf(false) }
    var domainInput by rememberSaveable(proxyMode.name) { mutableStateOf("") }
    var nameInput by rememberSaveable(proxyMode.name) { mutableStateOf("") }
    var addError by remember(proxyMode.name) { mutableStateOf<String?>(null) }
    var pendingDeleteId by remember(proxyMode.name) { mutableStateOf<String?>(null) }

    val activeWorker = remember(customWorkers, activeWorkerId, proxyMode) {
        customWorkers.firstOrNull { it.id == activeWorkerId } ?: prefs.getActiveWorker(proxyMode)
    }
    val hasActiveDomain = activeWorker.domain.isNotBlank()
    val activePing = pingResults[activeWorker.domain]
    val summaryText = when {
        proxyMode == ProxyMode.MTPROTO && (!useWorkerMtproto || !hasActiveDomain) -> {
            if (!hasActiveDomain) stringResource(R.string.settings_worker_none)
            else stringResource(R.string.settings_mtproto_worker_cdn)
        }
        !hasActiveDomain -> stringResource(R.string.settings_worker_none)
        activePing?.first == WorkerStatus.ONLINE && activePing.second != null -> {
            "${activeWorker.name} · ${stringResource(R.string.wm_status_ms, activePing.second ?: 0L)}"
        }
        else -> activeWorker.name
    }

    fun submitNewWorker() {
        val result = prefs.addCustomWorker(nameInput, domainInput)
        result.fold(
            onSuccess = { added ->
                prefs.setActiveWorkerId(added.id, mode = proxyMode, fromUserAction = true)
                customWorkers = prefs.getCustomWorkers()
                domainInput = ""
                nameInput = ""
                addError = null
                showAddForm = false
                keyboardController?.hide()
                if (proxyMode == ProxyMode.MTPROTO && !useWorkerMtproto) {
                    onEnableWorkerMtproto()
                }
                onRestartProxy()
                Toast.makeText(
                    context,
                    context.getString(R.string.wm_toast_worker_added, added.name),
                    Toast.LENGTH_SHORT
                ).show()
            },
            onFailure = { error ->
                addError = error.message ?: context.getString(R.string.wm_toast_specify_valid)
            }
        )
    }

    SettingsAccordionRow(
        title = stringResource(R.string.settings_worker_manager),
        isExpanded = isExpanded,
        onToggleExpand = {
            isExpanded = !isExpanded
            if (!isExpanded) pendingDeleteId = null
        },
        summaryText = if (!isExpanded) summaryText else null,
        summaryColor = if (hasActiveDomain && (proxyMode == ProxyMode.SOCKS5 || useWorkerMtproto)) accentColor else TextMuted,
        accentColor = accentColor,
        leadingIcon = R.drawable.ic_diag_worker,
        rowKey = rowKey,
        inlineDesc = stringResource(R.string.settings_inline_worker_manager),
        expandedInfoKey = expandedInfoKey,
        onToggleInfo = onToggleInfo
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SettingsOptionChip(
                    label = if (isPinging) {
                        stringResource(R.string.settings_worker_pinging)
                    } else {
                        stringResource(R.string.settings_worker_ping)
                    },
                    selected = isPinging,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        if (!isPinging && customWorkers.isNotEmpty()) {
                            isPinging = true
                            scope.launch {
                                try {
                                    for (worker in customWorkers) {
                                        pingResults[worker.domain] = WorkerPingTester.pingWorker(worker.domain)
                                    }
                                } finally {
                                    isPinging = false
                                }
                            }
                        }
                    }
                )
                SettingsOptionChip(
                    label = stringResource(R.string.settings_worker_add),
                    selected = showAddForm,
                    accentColor = accentColor,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        showAddForm = !showAddForm
                        addError = null
                        pendingDeleteId = null
                    }
                )
            }

            AnimatedVisibility(
                visible = showAddForm,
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
                        .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    InlineWorkerTextField(
                        value = domainInput,
                        onValueChange = {
                            domainInput = it
                            addError = null
                        },
                        placeholder = stringResource(R.string.settings_worker_domain_hint),
                        accentColor = accentColor,
                        isMonospace = true,
                        imeAction = ImeAction.Next
                    )
                    InlineWorkerTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        placeholder = stringResource(R.string.settings_worker_name_hint),
                        accentColor = accentColor,
                        isMonospace = false,
                        imeAction = ImeAction.Done,
                        onDone = { submitNewWorker() }
                    )
                    if (!addError.isNullOrBlank()) {
                        Text(
                            text = addError ?: "",
                            color = Color(0xFFEF4444),
                            fontSize = 11.sp
                        )
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 36.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .border(1.dp, accentColor, RoundedCornerShape(9.dp))
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                submitNewWorker()
                            })
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.settings_worker_save),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = accentColor
                        )
                    }
                }
            }

            if (customWorkers.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, AmoledBorder.copy(alpha = 0.7f), RoundedCornerShape(10.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.wm_list_empty),
                        fontSize = 12.sp,
                        color = TextMuted
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                ) {
                    customWorkers.forEachIndexed { index, worker ->
                        val isSelected = worker.id == activeWorkerId
                        val isArmedForDelete = pendingDeleteId == worker.id
                        val pingPair = pingResults[worker.domain]
                        InlineWorkerRow(
                            worker = worker,
                            isSelected = isSelected,
                            pingInfo = pingPair,
                            isArmedForDelete = isArmedForDelete,
                            accentColor = accentColor,
                            onSelect = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                pendingDeleteId = null
                                prefs.setActiveWorkerId(worker.id, mode = proxyMode, fromUserAction = true)
                                if (proxyMode == ProxyMode.MTPROTO && !useWorkerMtproto) {
                                    onEnableWorkerMtproto()
                                }
                                onRestartProxy()
                            },
                            onArmDelete = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                pendingDeleteId = worker.id
                            },
                            onConfirmDelete = {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                prefs.deleteCustomWorker(worker.id)
                                val remaining = prefs.getCustomWorkers()
                                app.config.customCfDomain = if (remaining.isEmpty()) "" else prefs.getActiveWorker().domain
                                app.saveConfig()
                                customWorkers = remaining
                                pendingDeleteId = null
                                onRestartProxy()
                            }
                        )
                        if (index < customWorkers.lastIndex) {
                            SettingsRowDivider()
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenFullWorkerManager()
                    })
                    .padding(horizontal = 2.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.settings_worker_open_full),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = accentColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                )
                Icon(
                    painter = painterResource(id = R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

@Composable
private fun InlineWorkerRow(
    worker: WorkerProfile,
    isSelected: Boolean,
    pingInfo: Pair<WorkerStatus, Long?>?,
    isArmedForDelete: Boolean,
    accentColor: Color,
    onSelect: () -> Unit,
    onArmDelete: () -> Unit,
    onConfirmDelete: () -> Unit
) {
    val deleteRed = Color(0xFFEF4444)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .springPress(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .size(14.dp)
                .clip(CircleShape)
                .border(1.5.dp, if (isSelected) accentColor else TextMuted.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accentColor)
                )
            }
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = worker.name.replace(Regex("""[\r\n\t]+"""), " ").trim(),
                color = if (isSelected) accentColor else TextWhite,
                fontSize = 13.sp,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = worker.domain.replace(Regex("""[\r\n\t]+"""), " ").trim(),
                color = TextMuted,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (pingInfo != null) {
            val (status, rttMs) = pingInfo
            val statusText = when (status) {
                WorkerStatus.ONLINE -> if (rttMs != null) {
                    stringResource(R.string.wm_status_ms, rttMs)
                } else {
                    "OK"
                }
                WorkerStatus.RATE_LIMITED_429 -> "429"
                else -> stringResource(R.string.wm_status_unreachable)
            }
            val statusColor = when (status) {
                WorkerStatus.ONLINE -> ActiveGreenLed
                WorkerStatus.RATE_LIMITED_429 -> Color(0xFFFFA000)
                else -> deleteRed
            }
            Text(
                text = statusText,
                color = statusColor,
                fontSize = 11.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1
            )
        }

        if (isArmedForDelete) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(7.dp))
                    .border(1.dp, deleteRed.copy(alpha = 0.75f), RoundedCornerShape(7.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onConfirmDelete
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            ) {
                Text(
                    text = stringResource(R.string.settings_worker_delete_confirm),
                    color = deleteRed,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .sizeIn(minWidth = 28.dp, minHeight = 28.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onArmDelete
                    )
            ) {
                MirrlyIcon(
                    id = R.drawable.ic_trash,
                    contentDescription = null,
                    tint = TextMuted,
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun InlineWorkerTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    accentColor: Color,
    isMonospace: Boolean,
    imeAction: ImeAction,
    onDone: (() -> Unit)? = null
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (isMonospace) KeyboardType.Uri else KeyboardType.Text,
            imeAction = imeAction
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        textStyle = TextStyle(
            color = TextWhite,
            fontSize = 12.5.sp,
            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default
        ),
        cursorBrush = SolidColor(accentColor),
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
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = TextMuted.copy(alpha = 0.65f),
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                innerTextField()
            }
        }
    )
}

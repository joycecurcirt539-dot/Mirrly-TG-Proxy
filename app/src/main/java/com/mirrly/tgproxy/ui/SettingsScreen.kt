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

import android.app.Activity
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.core.AppLogger
import com.mirrly.tgproxy.core.NativeProxy
import com.mirrly.tgproxy.core.ProxyConfig
import com.mirrly.tgproxy.core.ProxyMode
import com.mirrly.tgproxy.service.MirrlyVpnService
import com.mirrly.tgproxy.service.PortConflictMonitor
import com.mirrly.tgproxy.service.ProtocolSwitchManager
import com.mirrly.tgproxy.service.ProxyForegroundService
import com.mirrly.tgproxy.service.SleepTimerManager
import com.mirrly.tgproxy.service.cloudflare.CloudflareOAuthManager
import com.mirrly.tgproxy.service.cloudflare.ServerAuthState
import com.mirrly.tgproxy.service.masque.MasquePreferences
import com.mirrly.tgproxy.service.masque.MasqueVpnService
import com.mirrly.tgproxy.service.masque.VpnEngineBridge
import com.mirrly.tgproxy.ui.masque.DnsRoutingRulesSheet
import com.mirrly.tgproxy.ui.masque.MasqueAccountSheet
import com.mirrly.tgproxy.ui.theme.VpnThemeManager
import com.mirrly.tgproxy.ui.theme.VpnUiState
import com.mirrly.tgproxy.ui.theme.adaptiveContainerWidth
import com.mirrly.tgproxy.ui.theme.adaptiveContentPadding
import com.mirrly.tgproxy.ui.theme.fadingEdges
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Suppress("UNUSED_PARAMETER")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    onBack: () -> Unit,
    onOpenAbout: () -> Unit = {},
    onOpenTelegramChannel: () -> Unit = {},
    onOpenUpdate: () -> Unit = {},
    onOpenWorkerGuide: () -> Unit = {},
    onOpenWorkerManager: (ProxyMode?) -> Unit = {},
    onOpenHallOfFame: () -> Unit = {},
    onOpenOnboarding: () -> Unit = {},
    onOpenVpnOnboarding: (() -> Unit)? = null,
    onOpenDiagnosticReport: () -> Unit = {},
    onOpenSecurityAdvisory: () -> Unit = {},
    onOpenAiChat: ((String?) -> Unit)? = null,
    initialIsVpn: Boolean = false,
    initialCategory: SettingsCategory = SettingsCategory.NETWORK,
    initialCategoryNonce: Int = 0,
    expandWallpaperOnOpen: Boolean = false
) {
    val context = LocalContext.current
    val app = MirrlyApplication.instance
    val config = app.config
    val server = app.proxyServer
    val systemVpnColors = remember { VpnThemeManager.getSystemVpnPalette(context) }

    var portText by remember { mutableStateOf(config.bindPort.toString()) }
    val isPortError by remember {
        derivedStateOf {
            portText.toIntOrNull()?.let { it < 1 || it > 65535 } ?: portText.isNotEmpty()
        }
    }
    var socks5PortText by remember { mutableStateOf(config.socks5Port.toString()) }
    val portOverrideRevision by PortConflictMonitor.portOverrideRevision.collectAsState()
    LaunchedEffect(portOverrideRevision) {
        if (portOverrideRevision > 0) {
            portText = config.bindPort.toString()
            socks5PortText = config.socks5Port.toString()
        }
    }
    val isSocks5PortError by remember {
        derivedStateOf {
            socks5PortText.toIntOrNull()?.let { it < 1 || it > 65535 } ?: socks5PortText.isNotEmpty()
        }
    }

    var socks5UserText by remember(config.socks5Username) { mutableStateOf(config.socks5Username) }
    var socks5PassText by remember(config.socks5Password) { mutableStateOf(config.socks5Password) }
    var showSocks5Pass by remember { mutableStateOf(false) }
    var secretText by remember(config.secretHex) { mutableStateOf(config.secretHex) }
    var showSecret by remember { mutableStateOf(false) }
    var socks5Optimistic by remember { mutableStateOf(app.prefsManager.isSocks5OptimisticResponse()) }
    val proxyMode by app.prefsManager.proxyModeFlow.collectAsState(initial = app.config.proxyMode)
    val socks5UplinkMode by app.prefsManager.socks5UplinkModeFlow.collectAsState(initial = app.config.socks5UplinkMode)
    val useWorkerMtproto by app.prefsManager.useWorkerMtprotoFlow.collectAsState()
    val isSwitching by ProtocolSwitchManager.isSwitching.collectAsState()

    var activeProtocolMode by remember(proxyMode, initialIsVpn) {
        mutableStateOf(
            if (initialIsVpn) {
                SettingsProtocolMode.VPN
            } else {
                when (proxyMode) {
                    ProxyMode.SOCKS5 -> SettingsProtocolMode.SOCKS5
                    ProxyMode.MTPROTO -> SettingsProtocolMode.MTPROTO
                }
            }
        )
    }
    LaunchedEffect(proxyMode, initialIsVpn) {
        if (!initialIsVpn) {
            activeProtocolMode = when (proxyMode) {
                ProxyMode.SOCKS5 -> SettingsProtocolMode.SOCKS5
                ProxyMode.MTPROTO -> SettingsProtocolMode.MTPROTO
            }
        }
    }

    var selectedSpeedPresetName by remember { mutableStateOf(config.speedPresetName) }
    var autostart by remember { mutableStateOf(config.autostartOnBoot) }
    var vpnAutostart by remember { mutableStateOf(config.vpnAutostartOnBoot) }
    val vpnAutostartPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            vpnAutostart = true
            config.vpnAutostartOnBoot = true
            app.saveConfig()
        } else {
            vpnAutostart = false
            config.vpnAutostartOnBoot = false
            app.saveConfig()
            Toast.makeText(context, context.getString(R.string.vpn_permission_denied), Toast.LENGTH_SHORT).show()
        }
    }
    var infoKey by remember { mutableStateOf<String?>(null) }
    var expandedInfoKey by rememberSaveable { mutableStateOf<String?>(null) }
    val onToggleInlineInfo: (String) -> Unit = { key ->
        expandedInfoKey = if (expandedInfoKey == key) null else key
    }

    var isProxyRunning by remember { mutableStateOf(server.isRunning) }
    LaunchedEffect(Unit) {
        while (isActive) {
            val running = server.isRunning
            if (isProxyRunning != running) {
                isProxyRunning = running
            }
            delay(300)
        }
    }

    val coroutineScope = rememberCoroutineScope()
    val timerState by SleepTimerManager.timerState.collectAsState()
    val isVpnTlsEnabled by app.prefsManager.vpnTlsEnabledFlow.collectAsState()
    val legacyVpnState by MirrlyVpnService.vpnState.collectAsState()
    val masqueVpnState by MasqueVpnService.vpnState.collectAsState()
    val vpnState = if (VpnEngineBridge.USE_MASQUE_PRIMARY) masqueVpnState else legacyVpnState
    val masquePrefs = remember { MasquePreferences.getInstance(context) }
    val masqueSplitPackages by masquePrefs.splitTunnelPackagesFlow.collectAsState()
    val masqueSplitAllowlist by masquePrefs.splitTunnelAllowlistFlow.collectAsState()
    val vpnSplitTunnelEnabled by app.prefsManager.vpnSplitTunnelEnabledFlow.collectAsState()
    val legacySplitTunnelAllowlist by app.prefsManager.vpnSplitTunnelAllowlistFlow.collectAsState()
    val legacySplitTunnelPackages by app.prefsManager.vpnSplitTunnelPackagesFlow.collectAsState()
    val vpnSplitTunnelPackages = if (VpnEngineBridge.USE_MASQUE_PRIMARY) masqueSplitPackages else legacySplitTunnelPackages
    val vpnSplitTunnelAllowlist = if (VpnEngineBridge.USE_MASQUE_PRIMARY) masqueSplitAllowlist else legacySplitTunnelAllowlist
    val vpnDnsMode by app.prefsManager.vpnDnsModeFlow.collectAsState()
    val vpnCustomDnsIps by app.prefsManager.vpnCustomDnsIpsFlow.collectAsState()

    var showVpnDnsDialog by rememberSaveable { mutableStateOf(false) }
    var showSplitTunnelAppsDialog by rememberSaveable { mutableStateOf(false) }
    var showMasqueAccountSheet by rememberSaveable { mutableStateOf(false) }
    var showDnsRoutingRulesSheet by rememberSaveable { mutableStateOf(false) }
    var showDonationDialog by remember { mutableStateOf(false) }
    var showCfAuthDialog by remember { mutableStateOf(false) }
    var showOnboardingDialog by remember { mutableStateOf(false) }
    var showVpnOnboardingDialog by remember { mutableStateOf(false) }
    var showAiOnboardingDialog by remember { mutableStateOf(false) }
    val triggerVpnOnboarding: () -> Unit = onOpenVpnOnboarding ?: { showVpnOnboardingDialog = true }

    val cfAuthState by CloudflareOAuthManager.authState.collectAsState()
    LaunchedEffect(cfAuthState) {
        val state = cfAuthState
        if (state is ServerAuthState.Success && showCfAuthDialog) {
            showCfAuthDialog = false
            CloudflareOAuthManager.finalizeSuccessfulAuth(state.tokens, app.prefsManager)
            CloudflareOAuthManager.cancelActiveListener()
            showOnboardingDialog = true
        }
    }

    val density = LocalDensity.current.density
    val langBlurAnim = remember { Animatable(0f) }
    val isSheetOpen = BottomSheetStateTracker.isAnySheetOpen
    val effectiveBlurVal = if (isSheetOpen) 1f else langBlurAnim.value

    val langBlurModifier = if (effectiveBlurVal > 0.005f) {
        Modifier.graphicsLayer {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val blurPx = effectiveBlurVal * 20f * density
                if (blurPx > 0.5f) {
                    renderEffect = RenderEffect.createBlurEffect(
                        blurPx,
                        blurPx,
                        Shader.TileMode.CLAMP
                    ).asComposeRenderEffect()
                }
            }
            alpha = (1f - effectiveBlurVal * 0.45f).coerceIn(0.55f, 1f)
        }
    } else {
        Modifier
    }

    fun restartProxyIfNeeded() {
        ProxyForegroundService.restartIfRunning(context)
    }

    val onLanguageChange: (String) -> Unit = { newLang ->
        if (!langBlurAnim.isRunning) {
            coroutineScope.launch {
                langBlurAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 130, easing = FastOutLinearInEasing)
                )
                val previousTls = app.prefsManager.isTlsEnabled()
                app.prefsManager.setAppLanguage(newLang)
                if (app.prefsManager.isTlsEnabled() != previousTls) {
                    restartProxyIfNeeded()
                }
                langBlurAnim.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing)
                )
            }
        }
    }

    LaunchedEffect(portText) {
        delay(600)
        val p = portText.toIntOrNull()
        if (p != null && p in 1..65535 && p != config.bindPort) {
            config.bindPort = p
            restartProxyIfNeeded()
        }
    }

    LaunchedEffect(socks5PortText) {
        delay(600)
        val p = socks5PortText.toIntOrNull()
        if (p != null && p in 1..65535 && p != config.socks5Port) {
            config.socks5Port = p
            restartProxyIfNeeded()
        }
    }

    LaunchedEffect(socks5UserText) {
        delay(600)
        val trimmed = socks5UserText.trim()
        if (trimmed != config.socks5Username) {
            config.socks5Username = trimmed
            NativeProxy.setSocks5Auth(config.socks5Username, config.socks5Password)
            restartProxyIfNeeded()
        }
    }

    LaunchedEffect(socks5PassText) {
        delay(600)
        val trimmed = socks5PassText.trim()
        if (trimmed != config.socks5Password) {
            config.socks5Password = trimmed
            NativeProxy.setSocks5Auth(config.socks5Username, config.socks5Password)
            restartProxyIfNeeded()
        }
    }

    LaunchedEffect(secretText) {
        delay(600)
        val trimmed = secretText.trim()
        if (trimmed.isNotBlank() && trimmed != config.secretHex) {
            config.secretHex = trimmed
            restartProxyIfNeeded()
        }
    }

    infoKey?.let { key ->
        SettingsInfoDialog(infoKey = key, onDismiss = { infoKey = null })
    }

    if (showSplitTunnelAppsDialog) {
        SplitTunnelAppsDialog(
            vpnColors = systemVpnColors,
            selectedPackages = vpnSplitTunnelPackages,
            isAllowlist = vpnSplitTunnelAllowlist,
            onSave = { newSelection, newAllowlist ->
                if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
                    masquePrefs.setSplitTunnelAllowlist(newAllowlist)
                    masquePrefs.setSplitTunnelPackages(newSelection)
                    if (newSelection.isNotEmpty() && !masquePrefs.isSplitTunnelEnabled()) {
                        masquePrefs.setSplitTunnelEnabled(true)
                    }
                    showSplitTunnelAppsDialog = false
                    if (MasqueVpnService.isRunning || vpnState == VpnUiState.CONNECTED) {
                        MasqueVpnService.restart(context)
                    }
                } else {
                    app.prefsManager.setVpnSplitTunnelAllowlist(newAllowlist)
                    app.prefsManager.setVpnSplitTunnelPackages(newSelection)
                    if (newSelection.isNotEmpty() && !app.prefsManager.isVpnSplitTunnelEnabled()) {
                        app.prefsManager.setVpnSplitTunnelEnabled(true)
                    }
                    showSplitTunnelAppsDialog = false
                    if (vpnState == VpnUiState.CONNECTED) {
                        MirrlyVpnService.restart(context)
                    }
                }
            },
            onDismiss = { showSplitTunnelAppsDialog = false }
        )
    }

    if (showVpnDnsDialog) {
        VpnDnsSelectorDialog(
            vpnColors = systemVpnColors,
            onDismiss = { showVpnDnsDialog = false }
        )
    }

    var selectedCategory by rememberSaveable { mutableStateOf(initialCategory) }
    val scrollState = rememberScrollState()

    LaunchedEffect(initialCategoryNonce) {
        if (initialCategoryNonce > 0) {
            selectedCategory = initialCategory
            expandedInfoKey = null
        }
    }

    LaunchedEffect(selectedCategory) {
        expandedInfoKey = null
        scrollState.animateScrollTo(0)
    }

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(langBlurModifier),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            SettingsTopBar(
                selectedCategory = selectedCategory,
                onSelectCategory = { selectedCategory = it },
                onBack = onBack
            )

            Column(
                modifier = Modifier
                    .adaptiveContainerWidth(600.dp)
                    .weight(1f)
                    .fadingEdges(scrollState = scrollState)
                    .verticalScroll(scrollState)
                    .padding(
                        top = 4.dp,
                        bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 20.dp
                    )
                    .adaptiveContentPadding()
            ) {
            Crossfade(
                targetState = selectedCategory,
                animationSpec = tween(durationMillis = 160),
                label = "settingsCategoryCrossfade"
            ) { category ->
                when (category) {
                    SettingsCategory.NETWORK -> SettingsNetworkTab(
                        activeMode = activeProtocolMode,
                        isSwitching = isSwitching,
                        vpnColors = systemVpnColors,
                        onModeSelect = { mode ->
                            activeProtocolMode = mode
                            when (mode) {
                                SettingsProtocolMode.MTPROTO -> {
                                    if (proxyMode != ProxyMode.MTPROTO) {
                                        ProtocolSwitchManager.switchProtocol(context, ProxyMode.MTPROTO)
                                    }
                                }
                                SettingsProtocolMode.SOCKS5 -> {
                                    if (proxyMode != ProxyMode.SOCKS5) {
                                        ProtocolSwitchManager.switchProtocol(context, ProxyMode.SOCKS5)
                                    }
                                }
                                SettingsProtocolMode.VPN -> Unit
                            }
                        },
                        portText = portText,
                        onPortChange = { portText = it },
                        isPortError = isPortError,
                        secretText = secretText,
                        onSecretChange = { secretText = it },
                        showSecret = showSecret,
                        onToggleShowSecret = { showSecret = !showSecret },
                        onRefreshSecret = {
                            val newSecret = ProxyConfig.generateRandomSecret()
                            secretText = newSecret
                            config.secretHex = newSecret
                            restartProxyIfNeeded()
                        },
                        socks5PortText = socks5PortText,
                        onSocks5PortChange = { socks5PortText = it },
                        isSocks5PortError = isSocks5PortError,
                        socks5UserText = socks5UserText,
                        onSocks5UserChange = { socks5UserText = it },
                        socks5PassText = socks5PassText,
                        onSocks5PassChange = { socks5PassText = it },
                        showSocks5Pass = showSocks5Pass,
                        onToggleShowSocks5Pass = { showSocks5Pass = !showSocks5Pass },
                        onGenerateSocks5Auth = {
                            val (u, p) = ProxyConfig.generateRandomSocks5Credentials()
                            socks5UserText = u
                            socks5PassText = p
                            config.socks5Username = u
                            config.socks5Password = p
                            NativeProxy.setSocks5Auth(u, p)
                            restartProxyIfNeeded()
                        },
                        onClearSocks5Auth = {
                            socks5UserText = ""
                            socks5PassText = ""
                            config.socks5Username = ""
                            config.socks5Password = ""
                            NativeProxy.setSocks5Auth("", "")
                            restartProxyIfNeeded()
                        },
                        useWorkerMtproto = useWorkerMtproto,
                        onToggleWorkerMtproto = { enabled ->
                            val activeWorker = app.prefsManager.getActiveWorker(ProxyMode.MTPROTO)
                            if (enabled && activeWorker.domain.isBlank()) {
                                showCfAuthDialog = true
                            } else {
                                app.prefsManager.setUseWorkerMtproto(enabled)
                            }
                        },
                        socks5UplinkMode = socks5UplinkMode,
                        onSelectSocks5UplinkMode = { mode ->
                            app.prefsManager.setSocks5UplinkMode(mode)
                            config.socks5UplinkMode = mode
                            restartProxyIfNeeded()
                        },
                        onOpenWorkerManager = { mode -> onOpenWorkerManager(mode) },
                        socks5Optimistic = socks5Optimistic,
                        onToggleSocks5Optimistic = { checked ->
                            socks5Optimistic = checked
                            config.socks5OptimisticResponse = checked
                            app.prefsManager.setSocks5OptimisticResponse(checked)
                            app.saveConfig()
                        },
                        selectedSpeedPresetName = selectedSpeedPresetName,
                        onPresetSelect = { preset ->
                            selectedSpeedPresetName = preset.name
                            config.speedPresetName = preset.name
                            config.applyPreset(preset)
                            app.saveConfig()
                            restartProxyIfNeeded()
                        },
                        isVpnTlsEnabled = isVpnTlsEnabled,
                        vpnState = vpnState,
                        vpnDnsMode = vpnDnsMode,
                        vpnCustomDnsIps = vpnCustomDnsIps,
                        vpnSplitTunnelEnabled = vpnSplitTunnelEnabled,
                        vpnSplitTunnelAllowlist = vpnSplitTunnelAllowlist,
                        vpnSplitTunnelPackagesCount = vpnSplitTunnelPackages.size,
                        onOpenVpnDnsSelector = { showVpnDnsDialog = true },
                        onOpenSplitTunnelApps = { showSplitTunnelAppsDialog = true },
                        onOpenMasqueAccountSheet = { showMasqueAccountSheet = true },
                        onOpenDnsRoutingRules = { showDnsRoutingRulesSheet = true },
                        expandedInfoKey = expandedInfoKey,
                        onToggleInfo = onToggleInlineInfo,
                        onDeepInfoClick = { infoKey = it },
                        onRestartProxy = { restartProxyIfNeeded() },
                        onOpenAutopilotTab = { selectedCategory = SettingsCategory.AUTOPILOT }
                    )

                    SettingsCategory.AUTOPILOT -> SettingsAutopilotTab(
                        expandedInfoKey = expandedInfoKey,
                        onToggleInfo = onToggleInlineInfo
                    )

                    SettingsCategory.APPEARANCE -> SettingsAppearanceTab(
                        expandWallpaperOnOpen = expandWallpaperOnOpen,
                        expandedInfoKey = expandedInfoKey,
                        onToggleInfo = onToggleInlineInfo,
                        onDeepInfoClick = { infoKey = it },
                        onOpenAiChat = onOpenAiChat
                    )

                    SettingsCategory.SYSTEM -> SettingsSystemTab(
                        autostart = autostart,
                        onAutostartChange = { newValue ->
                            autostart = newValue
                            config.autostartOnBoot = newValue
                            app.saveConfig()
                        },
                        vpnAutostart = vpnAutostart,
                        onVpnAutostartChange = { newValue ->
                            if (newValue) {
                                val prepIntent = if (VpnEngineBridge.USE_MASQUE_PRIMARY) {
                                    MasqueVpnService.prepare(context)
                                } else {
                                    MirrlyVpnService.prepare(context)
                                }
                                if (prepIntent != null) {
                                    vpnAutostartPermissionLauncher.launch(prepIntent)
                                } else {
                                    vpnAutostart = true
                                    config.vpnAutostartOnBoot = true
                                    app.saveConfig()
                                }
                            } else {
                                vpnAutostart = false
                                config.vpnAutostartOnBoot = false
                                app.saveConfig()
                            }
                        },
                        timerState = timerState,
                        onLanguageChange = onLanguageChange,
                        onOpenOnboarding = onOpenOnboarding,
                        onOpenVpnOnboarding = if (VpnEngineBridge.USE_MASQUE_PRIMARY) { {} } else triggerVpnOnboarding,
                        onOpenAiOnboarding = { showAiOnboardingDialog = true },
                        onOpenDiagnosticReport = onOpenDiagnosticReport,
                        expandedInfoKey = expandedInfoKey,
                        onToggleInfo = onToggleInlineInfo
                    )

                    SettingsCategory.ABOUT -> SettingsAboutTab(
                        onOpenAbout = onOpenAbout,
                        onOpenTelegramChannel = onOpenTelegramChannel,
                        onDonateClick = { showDonationDialog = true },
                        onOpenUpdate = onOpenUpdate,
                        onOpenHallOfFame = onOpenHallOfFame
                    )
                }
            }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        CyberParticlesOverlay(
            modifier = Modifier.fillMaxSize(),
            particleCount = 14,
            alphaMultiplier = 0.50f
        )

        if (showDonationDialog) {
            DonationDialog(
                onDismiss = { showDonationDialog = false }
            )
        }

        if (showCfAuthDialog) {
            Socks5CloudflareAuthDialog(
                onDismiss = { showCfAuthDialog = false },
                onAuthSuccess = {
                    showCfAuthDialog = false
                    showOnboardingDialog = true
                },
                onCustomWorkerSaved = { domain ->
                    showCfAuthDialog = false
                    app.config.customCfDomain = domain
                    app.config.useDefaultWorkerSocks5 = false
                    app.prefsManager.saveConfig(app.config)
                    app.prefsManager.setUseWorkerMtproto(true)
                },
                onOpenManualGuide = {
                    showCfAuthDialog = false
                    onOpenWorkerGuide()
                }
            )
        }

        if (showOnboardingDialog) {
            Socks5OnboardingDialog(
                onDismiss = {
                    showOnboardingDialog = false
                    if (app.prefsManager.getActiveWorker(ProxyMode.MTPROTO).domain.isNotBlank()) {
                        app.prefsManager.setUseWorkerMtproto(true)
                    }
                },
                onOpenWorkerManager = {
                    showOnboardingDialog = false
                    app.prefsManager.setSocks5OnboardingCompleted(true)
                    app.prefsManager.setUseWorkerMtproto(true)
                    onOpenWorkerManager(ProxyMode.MTPROTO)
                }
            )
        }

        if (showVpnOnboardingDialog && !VpnEngineBridge.USE_MASQUE_PRIMARY) {
            VpnOnboardingDialog(
                onDismiss = { showVpnOnboardingDialog = false },
                onCreateProfileAuto = { showVpnOnboardingDialog = false },
                onOpenImport = { showVpnOnboardingDialog = false }
            )
        }

        if (showMasqueAccountSheet && VpnEngineBridge.USE_MASQUE_PRIMARY) {
            MasqueAccountSheet(
                vpnColors = systemVpnColors,
                onDismiss = { showMasqueAccountSheet = false }
            )
        }

        if (showDnsRoutingRulesSheet && VpnEngineBridge.USE_MASQUE_PRIMARY) {
            val currentAppRules by masquePrefs.appDnsRulesFlow.collectAsState()
            val currentDomainRules by masquePrefs.domainDnsRulesFlow.collectAsState()
            val currentLegacyDomains by masquePrefs.customSmartDomainsFlow.collectAsState()
            DnsRoutingRulesSheet(
                vpnColors = systemVpnColors,
                initialAppRules = currentAppRules,
                initialDomainRules = currentDomainRules,
                legacyCustomDomains = currentLegacyDomains,
                onSave = { newAppRules, newDomainRules ->
                    masquePrefs.setAppDnsRules(newAppRules)
                    masquePrefs.setDomainDnsRules(newDomainRules)
                    // Clear migrated legacy domains so removals stay deleted without stale re-injection
                    currentLegacyDomains.forEach { masquePrefs.removeCustomSmartDomain(it) }
                    showDnsRoutingRulesSheet = false
                    if (MasqueVpnService.isRunning || vpnState == VpnUiState.CONNECTED) {
                        MasqueVpnService.restart(context)
                    }
                },
                onDismiss = { showDnsRoutingRulesSheet = false }
            )
        }

        if (showAiOnboardingDialog) {
            AiOnboardingScreen(
                isReplay = true,
                onDismiss = { showAiOnboardingDialog = false },
                onComplete = { showAiOnboardingDialog = false }
            )
        }
    }
}

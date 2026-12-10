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

import android.Manifest
import com.mirrly.tgproxy.R
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.AssetManager
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import kotlinx.coroutines.launch
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import android.graphics.RenderEffect
import android.graphics.Shader
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.service.crash.CrashReportManager
import com.mirrly.tgproxy.ui.AiChatScreen
import com.mirrly.tgproxy.ui.snake.SnakeGameScreen
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.MirrlyTheme
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * High-performance RenderEffect blur cache to prevent GPU shader pipeline churn.
 */
private class RenderEffectBlurCache(private val density: Float) {
    private var lastQuantizedPx = -1
    private var cachedEffect: androidx.compose.ui.graphics.RenderEffect? = null
    var fullBlurEffect: androidx.compose.ui.graphics.RenderEffect? = null

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val fullPx = 16f * density
                fullBlurEffect = RenderEffect.createBlurEffect(
                    fullPx,
                    fullPx,
                    Shader.TileMode.CLAMP
                ).asComposeRenderEffect()
            } catch (_: Throwable) {}
        }
    }

    fun getBlurEffect(progress: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || progress <= 0.02f) return null
        if (progress >= 0.98f) return fullBlurEffect

        val radiusPx = progress * 16f * density
        val quantizedPx = (radiusPx / 2f).roundToInt() * 2
        if (quantizedPx <= 1) return null
        if (quantizedPx == lastQuantizedPx && cachedEffect != null) {
            return cachedEffect
        }
        lastQuantizedPx = quantizedPx
        return try {
            val effect = RenderEffect.createBlurEffect(
                quantizedPx.toFloat(),
                quantizedPx.toFloat(),
                Shader.TileMode.CLAMP
            ).asComposeRenderEffect()
            cachedEffect = effect
            effect
        } catch (_: Throwable) {
            null
        }
    }
}

class MainActivity : ComponentActivity() {

    val testBannerState = mutableStateOf<String?>(null)
    private var onDeepLinkReceived: ((Pair<String, String>) -> Unit)? = null

    override fun attachBaseContext(newBase: Context) {
        val wrapped = try {
            val prefs = com.mirrly.tgproxy.service.PreferencesManager(newBase)
            val lang = prefs.getAppLanguage()
            com.mirrly.tgproxy.util.LocaleHelper.wrapContext(newBase, lang)
        } catch (_: Throwable) {
            newBase
        }
        super.attachBaseContext(wrapped)
    }

    override fun onStart() {
        super.onStart()
        com.mirrly.tgproxy.service.PortConflictMonitor.setForegroundState(true)
    }

    override fun onStop() {
        com.mirrly.tgproxy.service.PortConflictMonitor.setForegroundState(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        testBannerState.value = intent.getStringExtra("test_banner")
        handleOAuthReturn(intent)
        handlePortConflictNotificationIntent(intent)
        extractWorkerDeepLink(intent)?.let {
            onDeepLinkReceived?.invoke(it)
        }
    }

    private fun handlePortConflictNotificationIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(com.mirrly.tgproxy.service.NotificationHelper.EXTRA_OPEN_PORT_CONFLICT, false) == true) {
            intent.removeExtra(com.mirrly.tgproxy.service.NotificationHelper.EXTRA_OPEN_PORT_CONFLICT)
            MirrlyApplication.instance.applicationScope.launch {
                if (com.mirrly.tgproxy.service.PortConflictMonitor.conflictReport.value == null) {
                    com.mirrly.tgproxy.service.PortConflictMonitor.checkOnAppStartup(applicationContext, force = true)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        checkClipboardForOAuthCallback()
    }

    private fun checkClipboardForOAuthCallback() {
        val authState = com.mirrly.tgproxy.service.cloudflare.CloudflareOAuthManager.authState.value
        if (authState is com.mirrly.tgproxy.service.cloudflare.ServerAuthState.WaitingCallback) {
            try {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                val clipText = clipboard?.primaryClip?.getItemAt(0)?.text?.toString()?.trim()
                if (!clipText.isNullOrBlank() && clipText.contains("code=") && (clipText.contains("localhost:8976") || clipText.contains("state=") || clipText.contains("oauth/callback"))) {
                    com.mirrly.tgproxy.core.AppLogger.i("MainActivity", "Auto-detected OAuth callback in clipboard on resume")
                    val processed = com.mirrly.tgproxy.service.cloudflare.CloudflareOAuthManager.processCallbackUrl(clipText)
                    if (processed) {
                        Toast.makeText(this, getString(R.string.cf_oauth_clipboard_detected), Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                com.mirrly.tgproxy.core.AppLogger.d("MainActivity", "Clipboard check skipped: ${e.message}")
            }
        }
    }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        testBannerState.value = intent?.getStringExtra("test_banner")
        handleOAuthReturn(intent)
        handlePortConflictNotificationIntent(intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )

        // Lock screen orientation to Portrait only
        requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT

        // Force hardware acceleration at window level to eliminate OpenGLRenderer swap errors
        window.setFlags(
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        optimizeForHighRefreshRate()

        setContent {
            val app = MirrlyApplication.instance
            val currentLanguage by app.prefsManager.appLanguageFlow.collectAsState()
            val uiScale by app.prefsManager.uiScaleFlow.collectAsState()
            val textScale by app.prefsManager.textScaleFlow.collectAsState()
            val context = LocalContext.current
            val currentConfig = LocalConfiguration.current
            val systemDensity = LocalDensity.current

            val targetLocale = remember(currentLanguage) {
                com.mirrly.tgproxy.util.LocaleHelper.getTargetLocale(currentLanguage)
            }

            val localizedContext = remember(context, targetLocale) {
                val config = Configuration(context.resources.configuration).apply {
                    setLocale(targetLocale)
                }
                val configContext = context.createConfigurationContext(config)
                object : ContextWrapper(context) {
                    override fun getResources(): Resources = configContext.resources
                    override fun getAssets(): AssetManager = configContext.assets
                }
            }

            val localizedConfig = remember(currentConfig, targetLocale, textScale) {
                Configuration(currentConfig).apply {
                    setLocale(targetLocale)
                    fontScale = textScale
                }
            }
            // The visual system was designed around a 390dp phone. On a 320–359dp
            // viewport, reduce every dp/sp measurement together so fixed control rows
            // retain their proportions instead of clipping or overlapping.
            val compactScale = (currentConfig.screenWidthDp / 390f).coerceIn(0.82f, 1f)
            val designDensity = remember(systemDensity.density, compactScale, uiScale, textScale) {
                Density(
                    density = systemDensity.density * compactScale * uiScale,
                    fontScale = textScale
                )
            }
            val layoutDirection = if (targetLocale.language == "fa") LayoutDirection.Rtl else LayoutDirection.Ltr

            CompositionLocalProvider(
                LocalConfiguration provides localizedConfig,
                LocalContext provides localizedContext,
                LocalDensity provides designDensity,
                androidx.compose.ui.platform.LocalLayoutDirection provides layoutDirection,
                LocalActivityResultRegistryOwner provides this@MainActivity
            ) {
                MirrlyTheme {
                    val server = app.proxyServer
                    var isProxyRunning by remember { mutableStateOf(server.isRunning) }

                val signatureStatus = remember {
                    com.mirrly.tgproxy.util.SignatureVerifier.verify(applicationContext)
                }
                val isUnofficial = remember {
                    val isClonedPackage = applicationContext.packageName != "com.mirrly.tgproxy"
                    val isDebug = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0

                    (signatureStatus == com.mirrly.tgproxy.util.SignatureStatus.UNOFFICIAL_MODIFIED ||
                     isClonedPackage) && !isDebug
                }
                val isSecurityNoticeDismissedForever = remember {
                    com.mirrly.tgproxy.service.LaunchCountManager.isSecurityNoticeDismissedForever(applicationContext)
                }
                val isDailySecurityDue = remember {
                    com.mirrly.tgproxy.service.LaunchCountManager.shouldShowDailySecurityNotice(applicationContext)
                }
                var showUnofficialDialog by remember {
                    mutableStateOf((isUnofficial || isDailySecurityDue) && !isSecurityNoticeDismissedForever)
                }
                var isUnofficialManualOpen by remember { mutableStateOf(false) }

                val shouldShowStarDialog = remember {
                    com.mirrly.tgproxy.service.LaunchCountManager.onAppLaunched(applicationContext)
                    com.mirrly.tgproxy.service.LaunchCountManager.shouldShowStarDialog(applicationContext)
                }
                val currentTestBanner = testBannerState.value
                var showGithubStarDialog by remember(shouldShowStarDialog, currentTestBanner) {
                    mutableStateOf((shouldShowStarDialog || currentTestBanner == "star_dialog") && !showUnofficialDialog)
                }

                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) {
                        com.mirrly.tgproxy.service.UpdateManager.checkForUpdates(applicationContext, notifyIfFound = true)
                    }
                }

                val portConflictReport by com.mirrly.tgproxy.service.PortConflictMonitor.conflictReport.collectAsState()
                val isPortConflictScanning by com.mirrly.tgproxy.service.PortConflictMonitor.isScanning.collectAsState()
                val isPortConflictResolved by com.mirrly.tgproxy.service.PortConflictMonitor.isResolvedInSheet.collectAsState()

                LaunchedEffect(Unit) {
                    withContext(Dispatchers.IO) {
                        while (isActive) {
                            val running = server.isRunning
                            withContext(Dispatchers.Main) {
                                isProxyRunning = running
                            }
                            delay(500)
                        }
                    }
                }

                val switchPhase by com.mirrly.tgproxy.service.ProtocolSwitchManager.switchPhase.collectAsState()

                val globalProxyState = when (switchPhase) {
                    com.mirrly.tgproxy.service.SwitchPhase.DISCONNECTING -> ProxyUiState.DISCONNECTING
                    com.mirrly.tgproxy.service.SwitchPhase.PAUSE_DARK -> ProxyUiState.DISCONNECTED
                    com.mirrly.tgproxy.service.SwitchPhase.RECONNECTING -> ProxyUiState.CONNECTING
                    com.mirrly.tgproxy.service.SwitchPhase.IDLE -> if (isProxyRunning || server.isRunning) ProxyUiState.CONNECTED else ProxyUiState.DISCONNECTED
                }

                val screenStack = remember { mutableStateListOf("home") }
                val currentScreen = screenStack.lastOrNull() ?: "home"
                var lastBackTime by remember { mutableLongStateOf(0L) }
                val scope = rememberCoroutineScope()
                var workerManagerSection by remember { mutableStateOf(ManagerSection.WORKERS) }
                var workerManagerProtocol by remember { mutableStateOf<com.mirrly.tgproxy.core.ProxyMode?>(null) }
                val workerManagerOpenProgress = remember { Animatable(0f) }
                val isWorkerManager = currentScreen == "worker_manager"

                var isWmVisible by remember { mutableStateOf(false) }

                // Synchronize workerManagerOpenProgress with current screen
                LaunchedEffect(currentScreen) {
                    if (isWorkerManager) {
                        isWmVisible = true
                        if (workerManagerOpenProgress.value < 0.99f) {
                            workerManagerOpenProgress.animateTo(
                                1f,
                                spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                    } else if (currentScreen == "home") {
                        if (workerManagerOpenProgress.value > 0.01f) {
                            workerManagerOpenProgress.animateTo(
                                0f,
                                spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                            )
                        }
                        isWmVisible = false
                    } else {
                        isWmVisible = false
                    }
                }

                // Stable navigation action callbacks
                val navigateTo: (String) -> Unit = remember {
                    { screen ->
                        if (screen == "worker_manager") {
                            workerManagerSection = ManagerSection.WORKERS
                            if (screenStack.lastOrNull() != "worker_manager") {
                                screenStack.add("worker_manager")
                            }
                            isWmVisible = true
                            scope.launch {
                                workerManagerOpenProgress.animateTo(
                                    1f,
                                    spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                )
                            }
                        } else {
                            if (screenStack.lastOrNull() != screen) {
                                screenStack.add(screen)
                            }
                        }
                    }
                }

                var lastNavigateBackTime by remember { mutableLongStateOf(0L) }

                val navigateBack: () -> Unit = remember {
                    {
                        val now = System.currentTimeMillis()
                        if (now - lastNavigateBackTime >= 240) {
                            lastNavigateBackTime = now

                            if (screenStack.size > 1) {
                                val topScreen = screenStack.removeAt(screenStack.size - 1)
                                if (topScreen == "worker_manager") {
                                    scope.launch {
                                        workerManagerOpenProgress.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                        )
                                        if (screenStack.lastOrNull() != "worker_manager") {
                                            isWmVisible = false
                                        }
                                    }
                                }
                            } else if (workerManagerOpenProgress.value > 0.01f) {
                                screenStack.removeAll { it == "worker_manager" }
                                scope.launch {
                                    workerManagerOpenProgress.animateTo(
                                        0f,
                                        spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                    )
                                    isWmVisible = false
                                }
                            } else {
                                if (now - lastBackTime < 2000) {
                                    finish()
                                } else {
                                    lastBackTime = now
                                    Toast.makeText(this@MainActivity, getString(R.string.exit_press_again), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                }

                BackHandler {
                    navigateBack()
                }

                val currentUpdateInfo by com.mirrly.tgproxy.service.UpdateManager.updateState.collectAsState()
                var globalTouchPoint by remember { mutableStateOf<Offset?>(null) }
                var isVpnTabActive by remember { mutableStateOf(false) }
                var onboardingInitialStep by rememberSaveable {
                    mutableIntStateOf(0)
                }
                var showOnboarding by rememberSaveable {
                    mutableStateOf(!app.prefsManager.hasSeenOnboarding())
                }
                var showAiChat by rememberSaveable { mutableStateOf(false) }
                var aiChatInitialPrompt by rememberSaveable { mutableStateOf<String?>(null) }

                LaunchedEffect(showOnboarding) {
                    if (!showOnboarding) {
                        withContext(Dispatchers.IO) {
                            if (!app.config.autostartOnBoot) {
                                com.mirrly.tgproxy.service.PortConflictMonitor.checkOnAppStartup(applicationContext)
                            }
                        }
                    }
                }

                val customWallpaperPath by app.prefsManager.customBackgroundUriFlow.collectAsState()
                val customWallpaperRevision by app.prefsManager.customBackgroundRevisionFlow.collectAsState()
                val customWallpaperType by app.prefsManager.customBackgroundTypeFlow.collectAsState()
                val customWallpaperBlur by app.prefsManager.customBackgroundBlurFlow.collectAsState()
                val customWallpaperDim by app.prefsManager.customBackgroundDimFlow.collectAsState()
                val customWallpaperVideoPowerSave by app.prefsManager.customBackgroundVideoPowerSaveFlow.collectAsState()
                val wallpaperParallaxEnabled by app.prefsManager.wallpaperParallaxEnabledFlow.collectAsState()
                val wallpaperParallaxDepth by app.prefsManager.wallpaperParallaxDepthFlow.collectAsState()
                val wallpaperShaderSpeed by app.prefsManager.wallpaperShaderSpeedFlow.collectAsState()
                val wallpaperParticlesStyle by app.prefsManager.wallpaperParticlesStyleFlow.collectAsState()
                val wallpaperParticlesCount by app.prefsManager.wallpaperParticlesCountFlow.collectAsState()
                val wallpaperParticlesSpeed by app.prefsManager.wallpaperParticlesSpeedFlow.collectAsState()
                val hasCustomWallpaper = customWallpaperPath != null
                val isVideoWallpaperPowerSaving = hasCustomWallpaper && customWallpaperType == com.mirrly.tgproxy.service.PreferencesManager.WALLPAPER_TYPE_VIDEO && customWallpaperVideoPowerSave
                val tiltOffsetState = rememberSensorTilt(
                    enabled = wallpaperParallaxEnabled,
                    powerSaveActive = isVideoWallpaperPowerSaving,
                    depthMultiplier = wallpaperParallaxDepth
                )
                val previewFile = remember(customWallpaperPath, customWallpaperRevision, customWallpaperType) {
                    app.prefsManager.getWallpaperPreviewFile()?.absolutePath
                }
                val customWallpaperImage = rememberWallpaperImage(previewFile, customWallpaperRevision)

                var settingsInitialCategory by remember { mutableStateOf(SettingsCategory.NETWORK) }
                var settingsCategoryNonce by remember { mutableIntStateOf(0) }
                var expandWallpaperOnSettingsOpen by remember { mutableStateOf(false) }

                // Stable callbacks for child screens (Enables Smart Recomposition Skipping)
                val onOpenSettings = remember {
                    {
                        settingsInitialCategory = SettingsCategory.NETWORK
                        expandWallpaperOnSettingsOpen = false
                        settingsCategoryNonce++
                        navigateTo("settings")
                    }
                }
                val onOpenAutopilot = remember {
                    {
                        settingsInitialCategory = SettingsCategory.AUTOPILOT
                        expandWallpaperOnSettingsOpen = false
                        settingsCategoryNonce++
                        navigateTo("settings")
                    }
                }
                val onOpenLogs = remember { { navigateTo("logs") } }
                val onOpenHistory = remember { { navigateTo("history") } }
                val onOpenUpdate = remember { { navigateTo("update") } }
                val onOpenWorkerGuide = remember {
                    {
                        workerManagerProtocol = null
                        workerManagerSection = ManagerSection.GUIDE
                        navigateTo("worker_manager")
                    }
                }
                val onOpenWorkerManager: (com.mirrly.tgproxy.core.ProxyMode?) -> Unit = remember {
                    { mode ->
                        workerManagerProtocol = mode
                        workerManagerSection = ManagerSection.WORKERS
                        navigateTo("worker_manager")
                    }
                }
                val onOpenWorkerManagerSection: (ManagerSection) -> Unit = remember {
                    { section ->
                        workerManagerProtocol = null
                        workerManagerSection = section
                        navigateTo("worker_manager")
                    }
                }
                val onOpenAbout = remember { { navigateTo("about") } }
                val onOpenLicense = remember { { navigateTo("license") } }
                val onOpenTerms = remember { { navigateTo("terms") } }
                val onOpenDiagnostics = remember { { navigateTo("diagnostics") } }
                val onOpenSpeedTest = remember { { navigateTo("speed_test") } }
                val onOpenWorkerAnalytics = remember { { navigateTo("worker_analytics") } }
                val onOpenHallOfFame = remember { { navigateTo("hall_of_fame") } }
                val onOpenOnboarding = remember {
                    {
                        onboardingInitialStep = 0
                        showOnboarding = true
                    }
                }
                val onOpenAiChatWithPrompt: (String?) -> Unit = remember {
                    { prompt ->
                        aiChatInitialPrompt = prompt
                        showAiChat = true
                    }
                }
                val onOpenAiChat = remember { { onOpenAiChatWithPrompt(null) } }
                val onOpenSnake = remember { { navigateTo("snake") } }
                val onOpenTelegramChannel = remember { { navigateTo("telegram_channel") } }
                val onOpenDiagnosticReport = remember { { navigateTo("diagnostic_report") } }
                val onOpenVpnMode = remember { {
                    isVpnTabActive = true
                    while (screenStack.size > 1) {
                        screenStack.removeAt(screenStack.size - 1)
                    }
                } }
                val onNavigateBack = remember { { navigateBack() } }

                val density = LocalDensity.current.density
                val blurCache = remember(density) { RenderEffectBlurCache(density) }

                // Active screens tracking for smooth transition without recomposition storms
                var activeScreens by remember { mutableStateOf(setOf("home")) }

                LaunchedEffect(currentScreen, screenStack.toList()) {
                    val newSet = activeScreens.toMutableSet()
                    newSet.addAll(screenStack)
                    newSet.add(currentScreen)
                    activeScreens = newSet

                    // Keep screens alive for transition duration (420ms) then prune inactive ones
                    delay(420)

                    val targetSet = screenStack.toSet() + currentScreen + "home"
                    activeScreens = targetSet
                }

                val standardBackdropAlpha = animateFloatAsState(
                    targetValue = if (currentScreen == "home") 0f else 0.48f,
                    animationSpec = tween(durationMillis = 350, easing = FastOutSlowInEasing),
                    label = "backdropAlpha"
                )

                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .pointerInput(Unit) {
                            awaitPointerEventScope {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull()
                                    if (change != null) {
                                        globalTouchPoint = if (change.pressed) change.position else null
                                    }
                                }
                            }
                        }
                ) {
                    val widthPx = constraints.maxWidth.toFloat()
                    val heightPx = constraints.maxHeight.toFloat()
                    val pushMs = 380
                    val navEasing = FastOutSlowInEasing

                    val onDragWorkerManager: (Float) -> Unit = remember(heightPx) {
                        { totalDragY ->
                            if (totalDragY > 0f) {
                                isWmVisible = true
                                val fraction = (totalDragY / (heightPx * 0.28f)).coerceIn(0f, 1f)
                                scope.launch { workerManagerOpenProgress.snapTo(fraction) }
                            } else {
                                scope.launch { workerManagerOpenProgress.snapTo(0f) }
                            }
                        }
                    }

                    val onSettleWorkerManager: (Float) -> Unit = remember(heightPx) {
                        { totalDragY ->
                            if (totalDragY > 0f) {
                                val fraction = (totalDragY / (heightPx * 0.28f)).coerceIn(0f, 1f)
                                if (fraction > 0.08f) {
                                    workerManagerSection = ManagerSection.WORKERS
                                    if (screenStack.lastOrNull() != "worker_manager") {
                                        screenStack.add("worker_manager")
                                    }
                                    isWmVisible = true
                                    scope.launch {
                                        workerManagerOpenProgress.animateTo(
                                            1f,
                                            spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                } else {
                                    if (screenStack.lastOrNull() == "worker_manager") {
                                        screenStack.removeAt(screenStack.size - 1)
                                    }
                                    scope.launch {
                                        workerManagerOpenProgress.animateTo(
                                            0f,
                                            spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                        )
                                        if (screenStack.lastOrNull() != "worker_manager") {
                                            isWmVisible = false
                                        }
                                    }
                                }
                            } else {
                                if (screenStack.lastOrNull() == "worker_manager") {
                                    screenStack.removeAt(screenStack.size - 1)
                                }
                                scope.launch {
                                    workerManagerOpenProgress.animateTo(
                                        0f,
                                        spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                    )
                                    if (screenStack.lastOrNull() != "worker_manager") {
                                        isWmVisible = false
                                    }
                                }
                            }
                        }
                    }

                    val isHome = currentScreen == "home"
                    val isSettings = currentScreen == "settings"
                    val isLogs = currentScreen == "logs"
                    val isHistory = currentScreen == "history"
                    val isAbout = currentScreen == "about"
                    val isLicense = currentScreen == "license"
                    val isTerms = currentScreen == "terms"
                    val isUpdate = currentScreen == "update"
                    val isDiagnostic = currentScreen == "diagnostics"
                    val isSpeedTest = currentScreen == "speed_test"
                    val isAnalytics = currentScreen == "worker_analytics"
                    val isHallOfFame = currentScreen == "hall_of_fame"
                    val isTelegramChannel = currentScreen == "telegram_channel"
                    val isDiagnosticReport = currentScreen == "diagnostic_report"
                    val isWorkerGuide = currentScreen == "worker_guide"
                    val isSnake = currentScreen == "snake"

                    // Animated States for All Screens
                    val snakeOffsetFraction = animateFloatAsState(
                        targetValue = if (isSnake) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "snakeOffset"
                    )
                    val snakeScale = animateFloatAsState(
                        targetValue = if (isSnake) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "snakeScale"
                    )
                    val snakeAlpha = animateFloatAsState(
                        targetValue = if (isSnake) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "snakeAlpha"
                    )
                    val workerGuideOffsetFraction = animateFloatAsState(
                        targetValue = if (isWorkerGuide) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "workerGuideOffset"
                    )
                    val workerGuideScale = animateFloatAsState(
                        targetValue = if (isWorkerGuide) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "workerGuideScale"
                    )
                    val workerGuideAlpha = animateFloatAsState(
                        targetValue = if (isWorkerGuide) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "workerGuideAlpha"
                    )
                    val diagnosticReportOffsetFraction = animateFloatAsState(
                        targetValue = if (isDiagnosticReport) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "diagnosticReportOffset"
                    )
                    val diagnosticReportScale = animateFloatAsState(
                        targetValue = if (isDiagnosticReport) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "diagnosticReportScale"
                    )
                    val diagnosticReportAlpha = animateFloatAsState(
                        targetValue = if (isDiagnosticReport) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "diagnosticReportAlpha"
                    )
                    val telegramChannelOffsetFraction = animateFloatAsState(
                        targetValue = if (isTelegramChannel) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "telegramChannelOffset"
                    )
                    val telegramChannelScale = animateFloatAsState(
                        targetValue = if (isTelegramChannel) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "telegramChannelScale"
                    )
                    val telegramChannelAlpha = animateFloatAsState(
                        targetValue = if (isTelegramChannel) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "telegramChannelAlpha"
                    )

                    val hallOfFameOffsetFraction = animateFloatAsState(
                        targetValue = if (isHallOfFame) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "hallOfFameOffset"
                    )
                    val hallOfFameScale = animateFloatAsState(
                        targetValue = if (isHallOfFame) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "hallOfFameScale"
                    )
                    val hallOfFameAlpha = animateFloatAsState(
                        targetValue = if (isHallOfFame) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "hallOfFameAlpha"
                    )

                    val updateOffsetFraction = animateFloatAsState(
                        targetValue = if (isUpdate) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "updateOffset"
                    )
                    val updateScale = animateFloatAsState(
                        targetValue = if (isUpdate) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "updateScale"
                    )
                    val updateAlpha = animateFloatAsState(
                        targetValue = if (isUpdate) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "updateAlpha"
                    )

                    val diagnosticOffsetFraction = animateFloatAsState(
                        targetValue = when {
                            isDiagnostic -> 0f
                            isSpeedTest || isDiagnosticReport -> -0.15f
                            else -> 1.0f
                        },
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "diagnosticOffset"
                    )
                    val diagnosticScale = animateFloatAsState(
                        targetValue = if (isDiagnostic) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "diagnosticScale"
                    )
                    val diagnosticAlpha = animateFloatAsState(
                        targetValue = if (isDiagnostic) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "diagnosticAlpha"
                    )

                    val speedTestOffsetFraction = animateFloatAsState(
                        targetValue = if (isSpeedTest) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "speedTestOffset"
                    )
                    val speedTestScale = animateFloatAsState(
                        targetValue = if (isSpeedTest) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "speedTestScale"
                    )
                    val speedTestAlpha = animateFloatAsState(
                        targetValue = if (isSpeedTest) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "speedTestAlpha"
                    )

                    val analyticsOffsetFraction = animateFloatAsState(
                        targetValue = if (isAnalytics) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "analyticsOffset"
                    )
                    val analyticsScale = animateFloatAsState(
                        targetValue = if (isAnalytics) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "analyticsScale"
                    )
                    val analyticsAlpha = animateFloatAsState(
                        targetValue = if (isAnalytics) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "analyticsAlpha"
                    )

                    val homeOffsetFraction = animateFloatAsState(
                        targetValue = when {
                            isHome -> 0f
                            isSettings || isAbout || isLicense || isTerms || isUpdate || isDiagnostic || isSpeedTest || isAnalytics || isHallOfFame || isTelegramChannel || isDiagnosticReport -> -0.15f
                            isLogs || isHistory -> 0.15f
                            else -> 0f
                        },
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "homeOffset"
                    )
                    val homeScale = animateFloatAsState(
                        targetValue = if (isHome) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "homeScale"
                    )
                    val homeAlpha = animateFloatAsState(
                        targetValue = if (isHome) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "homeAlpha"
                    )

                    val settingsOffsetFraction = animateFloatAsState(
                        targetValue = when {
                            isSettings -> 0f
                            isAbout || isLicense || isTerms || isWorkerManager || isAnalytics || isHallOfFame || isDiagnosticReport -> -0.15f
                            else -> 1.0f
                        },
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "settingsOffset"
                    )
                    val settingsScale = animateFloatAsState(
                        targetValue = if (isSettings) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "settingsScale"
                    )
                    val settingsAlpha = animateFloatAsState(
                        targetValue = if (isSettings) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "settingsAlpha"
                    )

                    val logsOffsetFraction = animateFloatAsState(
                        targetValue = if (isLogs) 0f else -1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "logsOffset"
                    )
                    val logsScale = animateFloatAsState(
                        targetValue = if (isLogs) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "logsScale"
                    )
                    val logsAlpha = animateFloatAsState(
                        targetValue = if (isLogs) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "logsAlpha"
                    )

                    val historyOffsetFraction = animateFloatAsState(
                        targetValue = if (isHistory) 0f else -1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "historyOffset"
                    )
                    val historyScale = animateFloatAsState(
                        targetValue = if (isHistory) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "historyScale"
                    )
                    val historyAlpha = animateFloatAsState(
                        targetValue = if (isHistory) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "historyAlpha"
                    )

                    val aboutOffsetFraction = animateFloatAsState(
                        targetValue = when {
                            isAbout -> 0f
                            isLicense || isTerms || isHallOfFame -> -0.15f
                            else -> 1.0f
                        },
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "aboutOffset"
                    )
                    val aboutScale = animateFloatAsState(
                        targetValue = if (isAbout) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "aboutScale"
                    )
                    val aboutAlpha = animateFloatAsState(
                        targetValue = if (isAbout) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "aboutAlpha"
                    )

                    val licenseOffsetFraction = animateFloatAsState(
                        targetValue = when {
                            isLicense -> 0f
                            isTerms -> -0.15f
                            else -> 1.0f
                        },
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "licenseOffset"
                    )
                    val licenseScale = animateFloatAsState(
                        targetValue = if (isLicense) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "licenseScale"
                    )
                    val licenseAlpha = animateFloatAsState(
                        targetValue = if (isLicense) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "licenseAlpha"
                    )

                    val termsOffsetFraction = animateFloatAsState(
                        targetValue = if (isTerms) 0f else 1.0f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "termsOffset"
                    )
                    val termsScale = animateFloatAsState(
                        targetValue = if (isTerms) 1.0f else 0.94f,
                        animationSpec = tween(pushMs, easing = navEasing),
                        label = "termsScale"
                    )
                    val termsAlpha = animateFloatAsState(
                        targetValue = if (isTerms) 1.0f else 0.0f,
                        animationSpec = tween(220),
                        label = "termsAlpha"
                    )

                    // ── CUSTOM WALLPAPER BACKGROUND LAYER (Persistent across all screens) ──
                    if (hasCustomWallpaper) {
                        CustomWallpaperBackground(
                            wallpaperType = customWallpaperType,
                            wallpaperPath = customWallpaperPath,
                            image = customWallpaperImage,
                            blurDp = customWallpaperBlur,
                            dim = customWallpaperDim,
                            powerSaveEnabled = customWallpaperVideoPowerSave,
                            shaderSpeed = wallpaperShaderSpeed,
                            pauseVideo = showOnboarding,
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    if (wallpaperParallaxEnabled && !isVideoWallpaperPowerSaving) {
                                        val scaleFactor = 1.0f + 0.08f * wallpaperParallaxDepth
                                        scaleX = scaleFactor
                                        scaleY = scaleFactor
                                        val tilt = tiltOffsetState.value
                                        translationX = -tilt.x * 14.dp.toPx()
                                        translationY = -tilt.y * 14.dp.toPx()
                                    }
                                }
                        )
                    }

                    // ── BACKGROUND CANVAS (Overdraw-Optimized: rendered only when visible) ──
                    val isSheetOpen = BottomSheetStateTracker.isAnySheetOpen
                    val sheetBackdropAlpha by animateFloatAsState(
                        targetValue = if (isSheetOpen) 1f else 0f,
                        animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing),
                        label = "sheetBackdropAlpha"
                    )
                    val isCanvasVisible = activeScreens.contains("home") || isWmVisible || showOnboarding || showAiChat || isSheetOpen
                    if (isCanvasVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val wmP = workerManagerOpenProgress.value
                                    val isNonHome = (currentScreen != "home" && currentScreen != "worker_manager") || showOnboarding || showAiChat || isSheetOpen
                                    val effProgress = if (isNonHome) 1f else wmP
                                    val blurEffect = blurCache.getBlurEffect(effProgress)

                                    compositingStrategy = if (blurEffect != null) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                                    renderEffect = blurEffect
                                }
                        ) {
                            val isSocks5 by app.prefsManager.isSocks5Flow.collectAsState()
                            val proxyMode by app.prefsManager.proxyModeFlow.collectAsState(initial = app.config.proxyMode)
                            val isCustomTheme = app.prefsManager.getThemeAccentMode() != com.mirrly.tgproxy.ui.theme.ThemeAccentMode.PROTOCOL_DEFAULT
                            val systemVpnColors = remember { com.mirrly.tgproxy.ui.theme.VpnThemeManager.getSystemVpnPalette(applicationContext) }
                            val effectiveVpnColors = if (isCustomTheme) LocalProtocolColors.current else systemVpnColors
                            val density = LocalDensity.current

                            val aiPauseParticles by app.prefsManager.aiPauseBackgroundParticlesFlow.collectAsState()
                            val isConstellationPausedEff = (currentScreen != "home" && !showOnboarding && !showAiChat && !isSheetOpen) || (showAiChat && aiPauseParticles)

                            CyberEnergyCanvas(
                                state = globalProxyState,
                                proxyMode = proxyMode,
                                isSocks5 = isSocks5,
                                isVpnMode = isVpnTabActive,
                                vpnColors = effectiveVpnColors,
                                externalTouchPoint = globalTouchPoint,
                                isConstellationPaused = isConstellationPausedEff,
                                hasCustomBackground = hasCustomWallpaper,
                                parallaxOffsetProvider = {
                                    if (wallpaperParallaxEnabled && !isVideoWallpaperPowerSaving) {
                                        val tilt = tiltOffsetState.value
                                        with(density) { Offset(tilt.x * 24.dp.toPx(), tilt.y * 24.dp.toPx()) }
                                    } else {
                                        Offset.Zero
                                    }
                                },
                                particleStyle = remember(wallpaperParticlesStyle) { com.mirrly.tgproxy.service.ParticleStyle.fromString(wallpaperParticlesStyle) },
                                particleCount = wallpaperParticlesCount,
                                particleSpeed = wallpaperParticlesSpeed,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // ── GAUSSIAN FROSTED DARK BACKDROP OVERLAY FOR NON-HOME TABS ──
                    val isStandardBackdropVisible = (currentScreen != "home" && !showOnboarding && !showAiChat) || isWmVisible || activeScreens.any { it != "home" }
                    if (isStandardBackdropVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val wmP = workerManagerOpenProgress.value
                                    val isHomeTab = currentScreen == "home" && !showOnboarding && !showAiChat
                                    val alphaVal = if (showOnboarding || showAiChat) {
                                        0f
                                    } else if (isHomeTab) {
                                        wmP * 0.48f
                                    } else if (currentScreen == "worker_manager") {
                                        wmP.coerceIn(0f, 1f) * 0.48f
                                    } else {
                                        standardBackdropAlpha.value
                                    }
                                    alpha = alphaVal
                                }
                                .background(Color.Black)
                        )
                    }

                    // ── SOFT VERTICAL GRADIENT BACKDROP FOR BOTTOM SHEETS (Option 2: 0..26% crystal clear, 50% dark under sheet) ──
                    if (sheetBackdropAlpha > 0.005f) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    alpha = sheetBackdropAlpha
                                }
                                .background(
                                    Brush.verticalGradient(
                                        0.00f to Color.Transparent,
                                        0.26f to Color.Transparent,
                                        0.38f to Color.Black.copy(alpha = 0.32f),
                                        0.50f to Color.Black.copy(alpha = 0.50f),
                                        1.00f to Color.Black.copy(alpha = 0.50f)
                                    )
                                )
                        )
                    }

                    // ── 1. HOME SCREEN (Layered & Hardware Blur Cached) ──
                    if (activeScreens.contains("home")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val wmP = workerManagerOpenProgress.value
                                    val isInteractiveWm = (currentScreen == "home" || currentScreen == "worker_manager") && !showOnboarding && !showAiChat && !isSheetOpen
                                    val baseScale = homeScale.value
                                    val baseAlpha = homeAlpha.value
                                    val effectiveScale = if (isInteractiveWm) (1.0f - 0.04f * wmP) else baseScale
                                    val effectiveAlpha = if (isInteractiveWm) (1.0f - 0.25f * wmP) else baseAlpha

                                    translationX = widthPx * homeOffsetFraction.value
                                    scaleX = effectiveScale
                                    scaleY = effectiveScale
                                    alpha = effectiveAlpha

                                    val blurEffect = blurCache.getBlurEffect(if (isInteractiveWm) wmP else if (currentScreen != "home" || showOnboarding || showAiChat || isSheetOpen) 1f else 0f)
                                    renderEffect = blurEffect
                                }
                        ) {
                            HomeScreen(
                                onOpenSettings = onOpenSettings,
                                onOpenAutopilot = onOpenAutopilot,
                                onOpenLogs = onOpenLogs,
                                onOpenHistory = onOpenHistory,
                                onOpenUpdate = onOpenUpdate,
                                onOpenWorkerGuide = onOpenWorkerGuide,
                                onOpenWorkerManager = onOpenWorkerManager,
                                onOpenWorkerManagerSection = onOpenWorkerManagerSection,
                                onOpenDiagnostics = onOpenDiagnostics,
                                onOpenSpeedTest = onOpenSpeedTest,
                                onOpenVpnMode = onOpenVpnMode,
                                onOpenAiChat = onOpenAiChat,
                                onOpenSnake = onOpenSnake,
                                onDragWorkerManager = onDragWorkerManager,
                                onSettleWorkerManager = onSettleWorkerManager,
                                isVpnTabActive = isVpnTabActive,
                                onVpnTabChange = { isVpnTabActive = it },
                                onOpenTelegramChannel = onOpenTelegramChannel,
                                isInteractive = (currentScreen == "home" && !showOnboarding && !showAiChat && !isSheetOpen)
                            )
                        }
                    }

                    // ── 2. LOGS SCREEN ──
                    if (activeScreens.contains("logs")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * logsOffsetFraction.value
                                    scaleX = logsScale.value
                                    scaleY = logsScale.value
                                    alpha = logsAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            LogsScreen(
                                onBack = onNavigateBack,
                                onOpenSettings = onOpenSettings,
                                isVisible = isLogs
                            )
                        }
                    }

                    // ── 3. HISTORY SCREEN ──
                    if (activeScreens.contains("history")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * historyOffsetFraction.value
                                    scaleX = historyScale.value
                                    scaleY = historyScale.value
                                    alpha = historyAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            HistoryScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 4. SETTINGS SCREEN ──
                    if (activeScreens.contains("settings")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * settingsOffsetFraction.value
                                    scaleX = settingsScale.value
                                    scaleY = settingsScale.value
                                    alpha = settingsAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            SettingsScreen(
                                onBack = onNavigateBack,
                                onOpenAbout = onOpenAbout,
                                onOpenTelegramChannel = onOpenTelegramChannel,
                                onOpenUpdate = onOpenUpdate,
                                onOpenWorkerGuide = onOpenWorkerGuide,
                                onOpenWorkerManager = onOpenWorkerManager,
                                onOpenHallOfFame = onOpenHallOfFame,
                                onOpenOnboarding = onOpenOnboarding,
                                onOpenDiagnosticReport = onOpenDiagnosticReport,
                                onOpenSecurityAdvisory = {
                                    isUnofficialManualOpen = true
                                    showUnofficialDialog = true
                                },
                                onOpenAiChat = onOpenAiChatWithPrompt,
                                initialIsVpn = isVpnTabActive,
                                initialCategory = settingsInitialCategory,
                                initialCategoryNonce = settingsCategoryNonce,
                                expandWallpaperOnOpen = expandWallpaperOnSettingsOpen
                            )
                        }
                    }

                    // ── 5. WORKER MANAGER SCREEN (Top-to-Bottom Interactive Sheet) ──
                    if (isWmVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val wmP = workerManagerOpenProgress.value
                                    translationY = heightPx * (-(1.0f - wmP))
                                    val wmScale = 0.96f + 0.04f * wmP
                                    scaleX = wmScale
                                    scaleY = wmScale
                                    alpha = wmP.coerceIn(0f, 1f)
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            WorkerManagerScreen(
                                prefs = app.prefsManager,
                                onBack = onNavigateBack,
                                initialSection = workerManagerSection,
                                initialProtocol = workerManagerProtocol,
                                onOpenAnalytics = onOpenWorkerAnalytics,
                                onOpenSpeedTest = onOpenSpeedTest
                            )
                        }
                    }

                    // ── 6. ABOUT SCREEN ──
                    if (activeScreens.contains("about")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * aboutOffsetFraction.value
                                    scaleX = aboutScale.value
                                    scaleY = aboutScale.value
                                    alpha = aboutAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            AboutScreen(
                                onBack = onNavigateBack,
                                onOpenLicense = onOpenLicense,
                                onOpenTerms = onOpenTerms,
                                onOpenUpdate = onOpenUpdate,
                                onOpenHallOfFame = onOpenHallOfFame
                            )
                        }
                    }

                    // ── 7. LICENSE SCREEN ──
                    if (activeScreens.contains("license")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * licenseOffsetFraction.value
                                    scaleX = licenseScale.value
                                    scaleY = licenseScale.value
                                    alpha = licenseAlpha.value
                                }
                        ) {
                            LicenseScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 8. TERMS SCREEN ──
                    if (activeScreens.contains("terms")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * termsOffsetFraction.value
                                    scaleX = termsScale.value
                                    scaleY = termsScale.value
                                    alpha = termsAlpha.value
                                }
                        ) {
                            TermsScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 9. UPDATE SCREEN ──
                    if (activeScreens.contains("update")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * updateOffsetFraction.value
                                    scaleX = updateScale.value
                                    scaleY = updateScale.value
                                    alpha = updateAlpha.value
                                }
                        ) {
                            UpdateScreen(
                                releaseInfo = currentUpdateInfo,
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 10. DIAGNOSTICS SCREEN (Full Tab) ──
                    if (activeScreens.contains("diagnostics")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * diagnosticOffsetFraction.value
                                    scaleX = diagnosticScale.value
                                    scaleY = diagnosticScale.value
                                    alpha = diagnosticAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            NetworkDiagnosticScreen(
                                onBack = onNavigateBack,
                                onOpenAnalytics = onOpenWorkerAnalytics,
                                onOpenSpeedTest = onOpenSpeedTest,
                                onOpenDiagnosticReport = onOpenDiagnosticReport
                            )
                        }
                    }

                    // ── 10.1 TUNNEL SPEED TEST SCREEN (Full Tab) ──
                    if (activeScreens.contains("speed_test")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * speedTestOffsetFraction.value
                                    scaleX = speedTestScale.value
                                    scaleY = speedTestScale.value
                                    alpha = speedTestAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            TunnelSpeedTestScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 11. WORKER ANALYTICS SCREEN (Full Tab) ──
                    if (activeScreens.contains("worker_analytics")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * analyticsOffsetFraction.value
                                    scaleX = analyticsScale.value
                                    scaleY = analyticsScale.value
                                    alpha = analyticsAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            WorkerAnalyticsScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 12. HALL OF FAME / ACKNOWLEDGMENTS SCREEN (Full Tab) ──
                    if (activeScreens.contains("hall_of_fame")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * hallOfFameOffsetFraction.value
                                    scaleX = hallOfFameScale.value
                                    scaleY = hallOfFameScale.value
                                    alpha = hallOfFameAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            HallOfFameScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 13. TELEGRAM CHANNEL SCREEN (Full Tab) ──
                    if (activeScreens.contains("telegram_channel")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * telegramChannelOffsetFraction.value
                                    scaleX = telegramChannelScale.value
                                    scaleY = telegramChannelScale.value
                                    alpha = telegramChannelAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            TelegramChannelScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 14. DIAGNOSTIC REPORT SCREEN (Full Tab) ──
                    if (activeScreens.contains("diagnostic_report")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * diagnosticReportOffsetFraction.value
                                    scaleX = diagnosticReportScale.value
                                    scaleY = diagnosticReportScale.value
                                    alpha = diagnosticReportAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            DiagnosticReportScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    // ── 15. WORKER GUIDE SCREEN (Dedicated Full Screen) ──
                    if (activeScreens.contains("worker_guide")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * workerGuideOffsetFraction.value
                                    scaleX = workerGuideScale.value
                                    scaleY = workerGuideScale.value
                                    alpha = workerGuideAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            WorkerGuideScreen(
                                onBack = onNavigateBack,
                                onOpenWorkerManager = {
                                    onNavigateBack()
                                    workerManagerSection = ManagerSection.DEPLOY
                                    if (screenStack.lastOrNull() != "worker_manager") {
                                        screenStack.add("worker_manager")
                                    }
                                    isWmVisible = true
                                    scope.launch {
                                        workerManagerOpenProgress.animateTo(
                                            1f,
                                            spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow)
                                        )
                                    }
                                }
                            )
                        }
                    }

                    // ── 17. CYBER SNAKE GAME SCREEN ──
                    if (activeScreens.contains("snake")) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    translationX = widthPx * snakeOffsetFraction.value
                                    scaleX = snakeScale.value
                                    scaleY = snakeScale.value
                                    alpha = snakeAlpha.value
                                    renderEffect = if (showOnboarding || showAiChat || isSheetOpen) blurCache.getBlurEffect(1f) else null
                                }
                        ) {
                            SnakeGameScreen(
                                onBack = onNavigateBack
                            )
                        }
                    }

                    if (showUnofficialDialog) {
                        UnofficialBuildDialog(
                            isUnofficialDetected = isUnofficial,
                            isManualOpen = isUnofficialManualOpen,
                            onDismiss = {
                                if (!isUnofficialManualOpen) {
                                    com.mirrly.tgproxy.service.LaunchCountManager.onDailySecurityNoticeDismissed(applicationContext)
                                }
                                showUnofficialDialog = false
                                isUnofficialManualOpen = false
                            }
                        )
                    } else if (showGithubStarDialog && !showOnboarding && !showAiChat) {
                        GithubStarDialog(
                            onDismiss = {
                                testBannerState.value = null
                                showGithubStarDialog = false
                            },
                            onStarClicked = {
                                com.mirrly.tgproxy.service.LaunchCountManager.setStarDismissed(applicationContext, true)
                                testBannerState.value = null
                                showGithubStarDialog = false
                            },
                            onNeverShowAgain = {
                                com.mirrly.tgproxy.service.LaunchCountManager.setStarDismissed(applicationContext, true)
                                testBannerState.value = null
                                showGithubStarDialog = false
                            }
                        )
                    }


                    if (showOnboarding) {
                        OnboardingScreen(
                            initialLanguage = app.prefsManager.getAppLanguage(),
                            prefsManager = app.prefsManager,
                            initialStep = onboardingInitialStep,
                            onLanguageSelected = { selectedLang ->
                                app.prefsManager.setAppLanguage(selectedLang)
                            },
                            onComplete = {
                                app.prefsManager.setHasSeenOnboarding(true)
                                app.prefsManager.setHasCompletedBackgroundOnboarding(true)
                                showOnboarding = false
                            }
                        )
                    }

                    AnimatedVisibility(
                        visible = showAiChat,
                        enter = slideInVertically(
                            initialOffsetY = { it },
                            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)
                        ) + fadeIn(animationSpec = tween(250)),
                        exit = slideOutVertically(
                            targetOffsetY = { it },
                            animationSpec = tween(220, easing = FastOutSlowInEasing)
                        ) + fadeOut(animationSpec = tween(180))
                    ) {
                        AiChatScreen(
                            onClose = {
                                showAiChat = false
                                aiChatInitialPrompt = null
                            },
                            initialPrompt = aiChatInitialPrompt
                        )
                    }

                    // Deep Link Import Worker Dialog
                    var pendingImportWorker by remember { mutableStateOf(extractWorkerDeepLink(intent)) }

                    DisposableEffect(Unit) {
                        onDeepLinkReceived = { deepLinkWorker ->
                            pendingImportWorker = deepLinkWorker
                        }
                        onDispose {
                            onDeepLinkReceived = null
                        }
                    }

                    val pendingCrash by CrashReportManager.pendingCrashFlow.collectAsState()
                    pendingCrash?.let { report ->
                        CrashReportSheet(
                            report = report,
                            onDismiss = {
                                CrashReportManager.clearPendingCrash(applicationContext)
                            }
                        )
                    }

                    val pendingMigratedWallpaperPreset by app.prefsManager.pendingMigratedWallpaperPresetFlow.collectAsState()
                    pendingMigratedWallpaperPreset?.takeIf {
                        !showOnboarding && !showUnofficialDialog && !showAiChat && pendingCrash == null
                    }?.let { migratedPreset ->
                        CustomWallpaperMigratedSheet(
                            preset = migratedPreset,
                            onRestoreMyBackground = {
                                scope.launch {
                                    try {
                                        app.prefsManager.applyPreset(migratedPreset)
                                    } finally {
                                        app.prefsManager.dismissPendingMigratedWallpaperNotice()
                                    }
                                }
                            },
                            onOpenWallpaperSettings = {
                                app.prefsManager.dismissPendingMigratedWallpaperNotice()
                                settingsInitialCategory = SettingsCategory.APPEARANCE
                                expandWallpaperOnSettingsOpen = true
                                settingsCategoryNonce++
                                navigateTo("settings")
                            },
                            onKeepBlackAndDismiss = {
                                app.prefsManager.dismissPendingMigratedWallpaperNotice()
                            }
                        )
                    }

                    val pendingCorruptedWorkers by app.prefsManager.pendingCorruptedWorkersFlow.collectAsState()
                    if (pendingCorruptedWorkers.isNotEmpty() &&
                        !showOnboarding &&
                        !showUnofficialDialog &&
                        !showAiChat &&
                        pendingCrash == null &&
                        pendingMigratedWallpaperPreset == null
                    ) {
                        CorruptedWorkersRecoverySheet(
                            corruptedWorkers = pendingCorruptedWorkers,
                            onDeleteCorrupted = {
                                val removed = app.prefsManager.deleteCorruptedCustomWorkers()
                                if (removed > 0) {
                                    app.config.customCfDomain = app.prefsManager.getActiveWorker().domain
                                    app.saveConfig()
                                    Toast.makeText(
                                        applicationContext,
                                        getString(R.string.corrupted_worker_deleted_toast),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            },
                            onKeepForMemories = {
                                app.prefsManager.dismissPendingCorruptedWorkersNotice()
                            }
                        )
                    }

                    val pendingNetworkDefaultsNotice by app.prefsManager.pendingNetworkDefaultsNoticeFlow.collectAsState()
                    if (pendingNetworkDefaultsNotice &&
                        !showOnboarding &&
                        !showUnofficialDialog &&
                        !showAiChat &&
                        pendingCrash == null &&
                        pendingMigratedWallpaperPreset == null &&
                        pendingCorruptedWorkers.isEmpty()
                    ) {
                        NetworkDefaultsNoticeSheet(
                            onAccept = {
                                app.prefsManager.acceptNetworkDefaultsNotice()
                            },
                            onDeclineAndRevert = {
                                app.prefsManager.declineAndRevertNetworkDefaultsNotice()
                                Toast.makeText(
                                    applicationContext,
                                    getString(R.string.defaults_notice_reverted_toast),
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        )
                    }

                    portConflictReport?.takeIf { !showOnboarding && !showUnofficialDialog && pendingCrash == null }?.let { conflict ->
                        PortConflictSheet(
                            report = conflict,
                            isScanning = isPortConflictScanning,
                            isResolved = isPortConflictResolved,
                            onRecheck = {
                                scope.launch {
                                    com.mirrly.tgproxy.service.PortConflictMonitor.recheck(applicationContext)
                                }
                            },
                            onAutoSwitchPorts = {
                                scope.launch {
                                    val switched = com.mirrly.tgproxy.service.PortConflictMonitor.switchConflictingPortsToFree(applicationContext)
                                    if (switched.isNotEmpty()) {
                                        val summary = switched.joinToString(", ") { "${it.first} ${it.second}" }
                                        Toast.makeText(
                                            applicationContext,
                                            getString(R.string.port_conflict_toast_ports_updated, summary),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else {
                                        Toast.makeText(
                                            applicationContext,
                                            getString(R.string.port_conflict_toast_no_free_port),
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                            },
                            onStartProxy = {
                                val fallbackSocks5Worker = app.prefsManager.getActiveWorker(com.mirrly.tgproxy.core.ProxyMode.SOCKS5).domain
                                if (app.config.isSocks5WorkerMissing(fallbackSocks5Worker)) {
                                    Toast.makeText(
                                        applicationContext,
                                        getString(R.string.socks5_no_worker_error),
                                        Toast.LENGTH_LONG
                                    ).show()
                                    return@PortConflictSheet
                                }
                                com.mirrly.tgproxy.service.PortConflictMonitor.dismiss()
                                com.mirrly.tgproxy.service.NotificationHelper.cancelPortConflictNotification(applicationContext)
                                val serviceIntent = Intent(
                                    applicationContext,
                                    com.mirrly.tgproxy.service.ProxyForegroundService::class.java
                                ).apply {
                                    action = com.mirrly.tgproxy.service.ProxyForegroundService.ACTION_START
                                }
                                try {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        startForegroundService(serviceIntent)
                                    } else {
                                        startService(serviceIntent)
                                    }
                                } catch (e: Exception) {
                                    com.mirrly.tgproxy.core.AppLogger.e("MainActivity", "Failed to start proxy after conflict resolution: ${e.message}")
                                }
                            },
                            onDismiss = {
                                com.mirrly.tgproxy.service.PortConflictMonitor.dismiss()
                            }
                        )
                    }

                    pendingImportWorker?.let { (importName, importDomain) ->
                        ImportWorkerDialog(
                            name = importName,
                            domain = importDomain,
                            onDismiss = { pendingImportWorker = null },
                            onImport = { name, domain ->
                                val res = app.prefsManager.addCustomWorker(name, domain)
                                res.fold(
                                    onSuccess = { added ->
                                        app.prefsManager.setActiveWorkerId(added.id)
                                        pendingImportWorker = null
                                        Toast.makeText(applicationContext, getString(R.string.worker_imported_activated, added.name), Toast.LENGTH_LONG).show()
                                    },
                                    onFailure = { err ->
                                        // If already exists, activate it
                                        val existing = app.prefsManager.getCustomWorkers().find { it.domain.equals(domain.trim(), ignoreCase = true) }
                                        if (existing != null) {
                                            app.prefsManager.setActiveWorkerId(existing.id)
                                            pendingImportWorker = null
                                            Toast.makeText(applicationContext, getString(R.string.worker_already_exists_activated), Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(applicationContext, err.message ?: getString(R.string.worker_import_error), Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                )
                            }
                        )
                    }
                }
            }
        }
    }
}


    private fun extractWorkerDeepLink(intent: android.content.Intent?): Pair<String, String>? {
        val data = intent?.data ?: return null
        val scheme = data.scheme?.lowercase() ?: ""
        val host = data.host?.lowercase() ?: ""
        val path = data.path ?: ""

        val isMirrlyScheme = scheme == "mirrly" && (host == "worker" || path.contains("worker"))
        val isWebScheme = (scheme == "https" || scheme == "http") &&
                (host == "mirrly.app" || host == "www.mirrly.app" || host == "mirrly.me" || host == "www.mirrly.me")

        if (isMirrlyScheme || isWebScheme) {
            val rawDomain = data.getQueryParameter("domain")
                ?: data.getQueryParameter("d")
                ?: data.getQueryParameter("host")
                ?: data.getQueryParameter("worker")
                ?: data.getQueryParameter("url")
                ?: data.lastPathSegment?.takeIf { it != "worker" && it.isNotEmpty() }
                ?: ""
            val rawName = data.getQueryParameter("name")
                ?: data.getQueryParameter("n")
                ?: data.getQueryParameter("title")
                ?: ""
            val cleanDomain = com.mirrly.tgproxy.core.ProxyConfig.sanitizeDomain(rawDomain)
            if (cleanDomain.isNotBlank()) {
                return Pair(rawName.trim(), cleanDomain)
            }
        }
        return null
    }

    private fun handleOAuthReturn(intent: Intent?) {
        val data = intent?.data ?: return
        val scheme = data.scheme?.lowercase() ?: ""
        val host = data.host?.lowercase() ?: ""
        val path = data.path?.lowercase() ?: ""

        val isOAuth = (scheme == "mirrly" && (host == "oauth" || host == "cloudflare" || path.contains("oauth"))) ||
                ((scheme == "https" || scheme == "http") && (host == "mirrly.app" || host == "www.mirrly.app" || host == "mirrly.me" || host == "www.mirrly.me") && path.startsWith("/oauth"))

        if (isOAuth) {
            val sanitizedUri = buildString {
                if (scheme.isNotEmpty()) append(scheme).append("://")
                if (host.isNotEmpty()) append(host)
                append(data.path.orEmpty())
                if (!data.encodedQuery.isNullOrEmpty() || !data.encodedFragment.isNullOrEmpty()) {
                    append("?[REDACTED]")
                }
            }
            com.mirrly.tgproxy.core.AppLogger.i("MainActivity", "Returned from Cloudflare OAuth flow ($sanitizedUri)")
            val rawData = data.toString()
            if (rawData.contains("code=")) {
                com.mirrly.tgproxy.service.cloudflare.CloudflareOAuthManager.processCallbackUrl(rawData)
            }
        }
    }

    private fun optimizeForHighRefreshRate() {
        try {
            val activeDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                display
            } else {
                @Suppress("DEPRECATION")
                window.windowManager.defaultDisplay
            } ?: return
            val current = activeDisplay.mode ?: return
            val currentCandidate = DisplayModeCandidate(
                modeId = current.modeId,
                physicalWidth = current.physicalWidth,
                physicalHeight = current.physicalHeight,
                refreshRate = current.refreshRate
            )
            val supportedCandidates = activeDisplay.supportedModes.orEmpty().map {
                DisplayModeCandidate(
                    modeId = it.modeId,
                    physicalWidth = it.physicalWidth,
                    physicalHeight = it.physicalHeight,
                    refreshRate = it.refreshRate
                )
            }
            val targetRefreshRate = selectPreferredRefreshRateHz(currentCandidate, supportedCandidates)
                ?: return
            window.attributes = window.attributes.apply {
                // Keep preferredDisplayModeId unset so Pixel/LTPO devices never switch
                // physical display resolution (e.g. 1080p <-> 1440p) on launch or minimize.
                preferredDisplayModeId = 0
                preferredRefreshRate = targetRefreshRate
            }
        } catch (_: Exception) {}
    }
}

internal data class DisplayModeCandidate(
    val modeId: Int,
    val physicalWidth: Int,
    val physicalHeight: Int,
    val refreshRate: Float
)

internal fun selectPreferredRefreshRateHz(
    currentMode: DisplayModeCandidate?,
    supportedModes: List<DisplayModeCandidate>
): Float? {
    if (currentMode == null || currentMode.physicalWidth <= 0 || currentMode.physicalHeight <= 0) {
        return null
    }
    val maxSameResolutionRate = supportedModes
        .asSequence()
        .filter {
            it.physicalWidth == currentMode.physicalWidth &&
                it.physicalHeight == currentMode.physicalHeight
        }
        .maxOfOrNull { it.refreshRate }
        ?: return null
    return maxSameResolutionRate.takeIf { it > 60f }
}

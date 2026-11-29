package com.mirrly.tgproxy.ui.theme

import android.app.Activity
import com.mirrly.tgproxy.util.findActivity
import androidx.compose.animation.core.*
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay

// Deep True Pure Black AMOLED Neutral Android Palette (0% Blue Tint)
val AmoledBackground = Color(0xFF000000)
val AmoledSurfaceLow = Color(0xFF08080A)
val AmoledSurface = Color(0xFF101012)
val AmoledSurfaceHigh = Color(0xFF18181C)
val AmoledBorder = Color(0xFF222226)

val ActiveGreenLed: Color
    @Composable
    get() = LocalProtocolColors.current.primary

val ActiveGreenGlow: Color
    @Composable
    get() = LocalProtocolColors.current.glow

val InactiveGrayLed = Color(0xFF383840)
val TextWhite = Color(0xFFFFFFFF)
val TextMuted = Color(0xFF888894)
val MinimalAccent = Color(0xFF00F5D4)
val BloodRed = Color(0xFFFF1744)
val BloodRedDark = Color(0xFFD50000)

// MTProto Protocol Theme (Signature Neon Cyan / Emerald)
val MtprotoAccent = Color(0xFF00F5D4)
val MtprotoGlow = Color(0x3D00F5D4)
val MtprotoSecondary = Color(0xFF00B4D8)
val MtprotoLight = Color(0xFF00FF87)
val MtprotoEmerald = Color(0xFF00E676)

// SOCKS5 Protocol Theme (Neon Violet / Purple)
val Socks5Accent = Color(0xFFB388FF)
val Socks5Glow = Color(0x3DB388FF)

// VPN Protocol Theme (Electric Amber / Gold)
val VpnAccent = Color(0xFFFFA000)
val VpnGlow = Color(0x3DFFA000)
val Socks5Secondary = Color(0xFF7C4DFF)
val Socks5Light = Color(0xFFC084FC)
val Socks5Indigo = Color(0xFF818CF8)


data class ProtocolColors(
    val primary: Color,
    val glow: Color,
    val secondary: Color,
    val light: Color,
    val orb1: Color,
    val orb2: Color,
    val orb3: Color,
    val orb4: Color
)

val MtprotoPalette = ProtocolColors(
    primary = MtprotoAccent,
    glow = MtprotoGlow,
    secondary = MtprotoSecondary,
    light = MtprotoLight,
    orb1 = Color(0xFF00F5D4),
    orb2 = Color(0xFF00FF87),
    orb3 = Color(0xFF00E676),
    orb4 = Color(0xFF00B4D8)
)

val Socks5Palette = ProtocolColors(
    primary = Socks5Accent,
    glow = Socks5Glow,
    secondary = Socks5Secondary,
    light = Socks5Light,
    orb1 = Color(0xFFB388FF),
    orb2 = Color(0xFFC084FC),
    orb3 = Color(0xFF7C4DFF),
    orb4 = Color(0xFF818CF8)
)


@Composable
fun rememberAnimatedProtocolColors(
    proxyMode: com.mirrly.tgproxy.core.ProxyMode? = null,
    isSocks5: Boolean = proxyMode == com.mirrly.tgproxy.core.ProxyMode.SOCKS5,
    isVpn: Boolean = false,
    vpnPalette: ProtocolColors? = null
): ProtocolColors {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = com.mirrly.tgproxy.MirrlyApplication.instance.prefsManager
    val accentMode by prefs.themeAccentModeFlow.collectAsState()
    val presetId by prefs.themePresetIdFlow.collectAsState()
    val customColorHex by prefs.themeCustomColorHexFlow.collectAsState()
    val brightness by prefs.themeBrightnessFlow.collectAsState()
    val saturation by prefs.themeSaturationFlow.collectAsState()
    val alpha by prefs.themeAlphaFlow.collectAsState()

    val target = remember(accentMode, presetId, customColorHex, brightness, saturation, alpha, proxyMode, isSocks5, isVpn, vpnPalette) {
        calculateEffectiveProtocolColors(
            mode = accentMode,
            presetId = presetId,
            customColorHex = customColorHex,
            context = context,
            proxyMode = proxyMode,
            isSocks5 = isSocks5,
            isVpn = isVpn,
            vpnPalette = vpnPalette,
            brightness = brightness,
            saturation = saturation,
            alpha = alpha
        )
    }
    val spec = tween<Color>(durationMillis = 650, easing = FastOutSlowInEasing)

    val primary by androidx.compose.animation.animateColorAsState(target.primary, spec, label = "protoPrimary")
    val glow by androidx.compose.animation.animateColorAsState(target.glow, spec, label = "protoGlow")
    val secondary by androidx.compose.animation.animateColorAsState(target.secondary, spec, label = "protoSecondary")
    val light by androidx.compose.animation.animateColorAsState(target.light, spec, label = "protoLight")
    val orb1 by androidx.compose.animation.animateColorAsState(target.orb1, spec, label = "protoOrb1")
    val orb2 by androidx.compose.animation.animateColorAsState(target.orb2, spec, label = "protoOrb2")
    val orb3 by androidx.compose.animation.animateColorAsState(target.orb3, spec, label = "protoOrb3")
    val orb4 by androidx.compose.animation.animateColorAsState(target.orb4, spec, label = "protoOrb4")

    return remember(primary, glow, secondary, light, orb1, orb2, orb3, orb4) {
        ProtocolColors(
            primary = primary,
            glow = glow,
            secondary = secondary,
            light = light,
            orb1 = orb1,
            orb2 = orb2,
            orb3 = orb3,
            orb4 = orb4
        )
    }
}

val LocalCardShape = androidx.compose.runtime.compositionLocalOf<Shape> {
    RoundedCornerShape(16.dp)
}

@Composable
fun rememberEffectiveCardShape(): Shape {
    val prefs = com.mirrly.tgproxy.MirrlyApplication.instance.prefsManager
    val cornerStyle by prefs.cardCornerStyleFlow.collectAsState()
    val radiusDp by prefs.cardCornerRadiusDpFlow.collectAsState()

    return remember(cornerStyle, radiusDp) {
        when (cornerStyle) {
            com.mirrly.tgproxy.service.CardCornerStyle.ROUNDED -> RoundedCornerShape(radiusDp.dp)
            com.mirrly.tgproxy.service.CardCornerStyle.SHARP -> RoundedCornerShape(2.dp)
            com.mirrly.tgproxy.service.CardCornerStyle.CYBER_CHISEL -> CutCornerShape(12.dp)
        }
    }
}

val LocalProtocolColors = androidx.compose.runtime.compositionLocalOf { MtprotoPalette }

private val AmoledDarkColorScheme = darkColorScheme(
    primary = TextWhite,
    secondary = TextMuted,
    tertiary = MtprotoAccent,
    background = AmoledBackground,
    surface = AmoledBackground,
    surfaceContainerLow = AmoledSurfaceLow,
    surfaceContainer = AmoledSurface,
    surfaceContainerHigh = AmoledSurfaceHigh,
    outline = AmoledBorder,
    outlineVariant = AmoledBorder,
    onPrimary = Color.Black,
    onBackground = TextWhite,
    onSurface = TextWhite,
    onSurfaceVariant = TextMuted
)

private object NoOpHapticFeedback : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@Composable
fun MirrlyTheme(
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    val prefsManager = remember {
        try {
            com.mirrly.tgproxy.MirrlyApplication.instance.prefsManager
        } catch (_: Throwable) {
            null
        }
    }
    val isVibrationDisabled by (prefsManager?.vibrationDisabledFlow?.collectAsState()
        ?: remember { mutableStateOf(false) })
    val hapticProfile by (prefsManager?.hapticProfileFlow?.collectAsState()
        ?: remember { mutableStateOf(com.mirrly.tgproxy.service.HapticProfile.MECHANICAL_CLICK) })
    val isUiHapticMuted = com.mirrly.tgproxy.service.HapticProfile.isVibrationMuted(
        isGlobalDisabled = isVibrationDisabled,
        profile = hapticProfile
    )
    val platformHaptic = LocalHapticFeedback.current
    val effectiveHaptic = if (isUiHapticMuted) NoOpHapticFeedback else platformHaptic

    if (!view.isInEditMode) {
        SideEffect {
            view.isHapticFeedbackEnabled = !isUiHapticMuted
        }
        DisposableEffect(view) {
            val window = (view.context.findActivity())?.window
            if (window != null) {
                WindowCompat.setDecorFitsSystemWindows(window, false)
                val insetsController = WindowCompat.getInsetsController(window, view)
                insetsController.isAppearanceLightStatusBars = false
                insetsController.isAppearanceLightNavigationBars = false
                // On API 35+ edge-to-edge transparency is enforced by the system.
                // On API 26–34 we must set it explicitly, otherwise the system places
                // an opaque black scrim behind the status bar and nav bar.
                if (android.os.Build.VERSION.SDK_INT < 35) {
                    @Suppress("DEPRECATION")
                    window.statusBarColor = android.graphics.Color.TRANSPARENT
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = android.graphics.Color.TRANSPARENT
                }
            }
            onDispose {}
        }
    }

    val proxyMode by com.mirrly.tgproxy.MirrlyApplication.instance.prefsManager.proxyModeFlow.collectAsState(initial = com.mirrly.tgproxy.core.ProxyMode.MTPROTO)
    val isSocks5 by com.mirrly.tgproxy.MirrlyApplication.instance.prefsManager.isSocks5Flow.collectAsState(initial = false)
    val vpnState by com.mirrly.tgproxy.service.MirrlyVpnService.vpnState.collectAsState()
    val isVpnActive = vpnState == VpnUiState.CONNECTED || vpnState == VpnUiState.CONNECTING
    val vpnPalette = remember { com.mirrly.tgproxy.ui.theme.VpnThemeManager.getSystemVpnPalette(view.context) }

    val protoColors = rememberAnimatedProtocolColors(
        proxyMode = proxyMode,
        isSocks5 = isSocks5,
        isVpn = isVpnActive,
        vpnPalette = vpnPalette
    )

    val cardShape = rememberEffectiveCardShape()

    androidx.compose.runtime.CompositionLocalProvider(
        LocalProtocolColors provides protoColors,
        LocalCardShape provides cardShape,
        LocalHapticFeedback provides effectiveHaptic
    ) {
        ProvideAdaptiveMetrics {
            MaterialTheme(
                colorScheme = AmoledDarkColorScheme.copy(tertiary = protoColors.primary),
                content = content
            )
        }
    }
}

private val TopFadeColors = listOf(Color.Transparent, Color.Black)
private val BottomFadeColors = listOf(Color.Black, Color.Transparent)
private val StartFadeColors = listOf(Color.Transparent, Color.Black)
private val EndFadeColors = listOf(Color.Black, Color.Transparent)

/**
 * Universal Smooth Fading Edges extension modifier.
 * Dissolves top & bottom content edges when scrolling instead of hard clipping.
 * Optimized with zero-allocation draw passes and tight fillrate bounding for butter-smooth 120 FPS performance.
 */
fun Modifier.fadingEdges(
    topFadeHeight: Dp = 32.dp,
    bottomFadeHeight: Dp = 32.dp
): Modifier = composed {
    val density = LocalDensity.current
    val topPx = with(density) { topFadeHeight.toPx() }
    val bottomPx = with(density) { bottomFadeHeight.toPx() }

    if (topPx <= 0f && bottomPx <= 0f) return@composed this

    val topBrush = remember(topPx) {
        if (topPx > 0f) Brush.verticalGradient(TopFadeColors, startY = 0f, endY = topPx) else null
    }

    var cachedHeight by remember { mutableFloatStateOf(-1f) }
    var cachedBottomBrush by remember { mutableStateOf<Brush?>(null) }

    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            val w = size.width
            if (h <= 0f || w <= 0f) return@drawWithContent

            val effTopPx = topPx.coerceAtMost(h / 2f)
            val effBottomPx = bottomPx.coerceAtMost(h / 2f)

            if (topBrush != null && effTopPx > 0f) {
                drawRect(
                    brush = topBrush,
                    topLeft = Offset.Zero,
                    size = Size(w, effTopPx),
                    blendMode = BlendMode.DstIn
                )
            }
            if (effBottomPx > 0f) {
                if (cachedHeight != h || cachedBottomBrush == null) {
                    cachedHeight = h
                    cachedBottomBrush = Brush.verticalGradient(
                        colors = BottomFadeColors,
                        startY = h - effBottomPx,
                        endY = h
                    )
                }
                cachedBottomBrush?.let { brush ->
                    drawRect(
                        brush = brush,
                        topLeft = Offset(0f, h - effBottomPx),
                        size = Size(w, effBottomPx),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
}

/**
 * Universal Smooth Horizontal Fading Edges extension modifier.
 * Dissolves start & end content edges when scrolling horizontally instead of hard clipping.
 * Optimized with zero-allocation draw passes and tight fillrate bounding for butter-smooth 120 FPS performance.
 */
fun Modifier.horizontalFadingEdges(
    startFadeWidth: Dp = 20.dp,
    endFadeWidth: Dp = 24.dp
): Modifier = composed {
    val density = LocalDensity.current
    val startPx = with(density) { startFadeWidth.toPx() }
    val endPx = with(density) { endFadeWidth.toPx() }

    if (startPx <= 0f && endPx <= 0f) return@composed this

    val startBrush = remember(startPx) {
        if (startPx > 0f) Brush.horizontalGradient(StartFadeColors, startX = 0f, endX = startPx) else null
    }

    var cachedWidth by remember { mutableFloatStateOf(-1f) }
    var cachedEndBrush by remember { mutableStateOf<Brush?>(null) }

    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            val w = size.width
            if (h <= 0f || w <= 0f) return@drawWithContent

            val effStartPx = startPx.coerceAtMost(w / 3f)
            val effEndPx = endPx.coerceAtMost(w / 3f)

            if (startBrush != null && effStartPx > 0f) {
                drawRect(
                    brush = startBrush,
                    topLeft = Offset.Zero,
                    size = Size(effStartPx, h),
                    blendMode = BlendMode.DstIn
                )
            }
            if (effEndPx > 0f) {
                if (cachedWidth != w || cachedEndBrush == null) {
                    cachedWidth = w
                    cachedEndBrush = Brush.horizontalGradient(
                        colors = EndFadeColors,
                        startX = w - effEndPx,
                        endX = w
                    )
                }
                cachedEndBrush?.let { brush ->
                    drawRect(
                        brush = brush,
                        topLeft = Offset(w - effEndPx, 0f),
                        size = Size(effEndPx, h),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
}

/**
 * Universal 4-Way Smooth Fading Edges extension modifier (Top, Bottom, Start, End).
 * Softly dissolves content along all 4 viewport borders into dark vignette.
 * Optimized with zero-allocation draw passes and tight fillrate bounding for butter-smooth 120 FPS performance.
 */
fun Modifier.fourWayFadingEdges(
    topFadeHeight: Dp = 24.dp,
    bottomFadeHeight: Dp = 44.dp,
    startFadeWidth: Dp = 14.dp,
    endFadeWidth: Dp = 14.dp
): Modifier = composed {
    val density = LocalDensity.current
    val topPx = with(density) { topFadeHeight.toPx() }
    val bottomPx = with(density) { bottomFadeHeight.toPx() }
    val startPx = with(density) { startFadeWidth.toPx() }
    val endPx = with(density) { endFadeWidth.toPx() }

    if (topPx <= 0f && bottomPx <= 0f && startPx <= 0f && endPx <= 0f) return@composed this

    val topBrush = remember(topPx) {
        if (topPx > 0f) Brush.verticalGradient(TopFadeColors, startY = 0f, endY = topPx) else null
    }
    val startBrush = remember(startPx) {
        if (startPx > 0f) Brush.horizontalGradient(StartFadeColors, startX = 0f, endX = startPx) else null
    }

    var cachedHeight by remember { mutableFloatStateOf(-1f) }
    var cachedBottomBrush by remember { mutableStateOf<Brush?>(null) }
    var cachedWidth by remember { mutableFloatStateOf(-1f) }
    var cachedEndBrush by remember { mutableStateOf<Brush?>(null) }

    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val h = size.height
            val w = size.width
            if (h <= 0f || w <= 0f) return@drawWithContent

            val effTopPx = topPx.coerceAtMost(h / 2f)
            val effBottomPx = bottomPx.coerceAtMost(h / 2f)
            val effStartPx = startPx.coerceAtMost(w / 3f)
            val effEndPx = endPx.coerceAtMost(w / 3f)

            if (topBrush != null && effTopPx > 0f) {
                drawRect(
                    brush = topBrush,
                    topLeft = Offset.Zero,
                    size = Size(w, effTopPx),
                    blendMode = BlendMode.DstIn
                )
            }
            if (effBottomPx > 0f) {
                if (cachedHeight != h || cachedBottomBrush == null) {
                    cachedHeight = h
                    cachedBottomBrush = Brush.verticalGradient(
                        colors = BottomFadeColors,
                        startY = h - effBottomPx,
                        endY = h
                    )
                }
                cachedBottomBrush?.let { brush ->
                    drawRect(
                        brush = brush,
                        topLeft = Offset(0f, h - effBottomPx),
                        size = Size(w, effBottomPx),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
            if (startBrush != null && effStartPx > 0f) {
                drawRect(
                    brush = startBrush,
                    topLeft = Offset.Zero,
                    size = Size(effStartPx, h),
                    blendMode = BlendMode.DstIn
                )
            }
            if (effEndPx > 0f) {
                if (cachedWidth != w || cachedEndBrush == null) {
                    cachedWidth = w
                    cachedEndBrush = Brush.horizontalGradient(
                        colors = EndFadeColors,
                        startX = w - effEndPx,
                        endX = w
                    )
                }
                cachedEndBrush?.let { brush ->
                    drawRect(
                        brush = brush,
                        topLeft = Offset(w - effEndPx, 0f),
                        size = Size(effEndPx, h),
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
}

/**
 * Scroll-state-aware vertical fading edges: dissolves scrolling items only toward
 * directions that actually have overflow content (`canScrollBackward` / `canScrollForward`).
 */
fun Modifier.fadingEdges(
    scrollState: ScrollState,
    maxTopFadeHeight: Dp = 24.dp,
    maxBottomFadeHeight: Dp = 44.dp
): Modifier = composed {
    val topFade by animateDpAsState(
        targetValue = if (scrollState.canScrollBackward) maxTopFadeHeight else 0.dp,
        animationSpec = tween(durationMillis = 160),
        label = "vScrollTopFade"
    )
    val bottomFade by animateDpAsState(
        targetValue = if (scrollState.canScrollForward) maxBottomFadeHeight else 0.dp,
        animationSpec = tween(durationMillis = 160),
        label = "vScrollBottomFade"
    )
    this.fadingEdges(topFadeHeight = topFade, bottomFadeHeight = bottomFade)
}

/**
 * Scroll-state-aware horizontal fading edges for chips, presets, and swatches strips.
 */
fun Modifier.horizontalFadingEdges(
    scrollState: ScrollState,
    maxStartFadeWidth: Dp = 14.dp,
    maxEndFadeWidth: Dp = 20.dp
): Modifier = composed {
    val startFade by animateDpAsState(
        targetValue = if (scrollState.canScrollBackward) maxStartFadeWidth else 0.dp,
        animationSpec = tween(durationMillis = 160),
        label = "hScrollStartFade"
    )
    val endFade by animateDpAsState(
        targetValue = if (scrollState.canScrollForward) maxEndFadeWidth else 0.dp,
        animationSpec = tween(durationMillis = 160),
        label = "hScrollEndFade"
    )
    this.horizontalFadingEdges(startFadeWidth = startFade, endFadeWidth = endFade)
}

/**
 * Universal 4-Way Screen Perimeter Vignette Modifier.
 * Casts a smooth optical vignette across all 4 screen edges:
 * - Top: softly shades the system status bar (clock, battery, Wi-Fi) without harsh rectangular cutoffs.
 * - Bottom: softly shades the system navigation bar.
 * - Start/End: adds subtle edge falloff so floating content seamlessly dissolves towards viewport borders.
 */
fun Modifier.screenPerimeterVignette(
    topHeight: Dp = 80.dp,
    bottomHeight: Dp = 64.dp,
    sideWidth: Dp = 16.dp,
    topAlpha: Float = 0.65f,
    bottomAlpha: Float = 0.50f,
    sideAlpha: Float = 0.30f
): Modifier = this.drawBehind {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawBehind

    val topPx = topHeight.toPx().coerceAtMost(h / 3f)
    val bottomPx = bottomHeight.toPx().coerceAtMost(h / 3f)
    val sidePx = sideWidth.toPx().coerceAtMost(w / 4f)

    // 1. Top status bar falloff vignette
    if (topPx > 0f) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = topAlpha.coerceIn(0f, 1f)),
                    Color.Black.copy(alpha = (topAlpha * 0.45f).coerceIn(0f, 1f)),
                    Color.Transparent
                ),
                startY = 0f,
                endY = topPx
            )
        )
    }

    // 2. Bottom navigation bar falloff vignette
    if (bottomPx > 0f) {
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.Black.copy(alpha = (bottomAlpha * 0.45f).coerceIn(0f, 1f)),
                    Color.Black.copy(alpha = bottomAlpha.coerceIn(0f, 1f))
                ),
                startY = h - bottomPx,
                endY = h
            )
        )
    }

    // 3. Start (Left) edge falloff
    if (sidePx > 0f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = sideAlpha.coerceIn(0f, 1f)),
                    Color.Transparent
                ),
                startX = 0f,
                endX = sidePx
            )
        )
    }

    // 4. End (Right) edge falloff
    if (sidePx > 0f) {
        drawRect(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    Color.Transparent,
                    Color.Black.copy(alpha = sideAlpha.coerceIn(0f, 1f))
                ),
                startX = w - sidePx,
                endX = w
            )
        )
    }
}

/**
 * Universal Staggered Entrance Animation Modifier.
 * Sequentially animates cards and menu items floating upwards with smooth deceleration (Fade + Slide).
 * Preserves entered state via rememberSaveable so it never re-animates on back navigation.
 */
@Composable
fun Modifier.staggeredEntrance(
    index: Int,
    baseDelayMs: Int = 45,
    durationMs: Int = 380
): Modifier {
    var visible by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!visible) {
            if (index > 0) {
                delay((index * baseDelayMs).toLong())
            }
            visible = true
        }
    }

    val alpha by animateFloatAsState(
        targetValue = if (visible) 1f else 0f,
        animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
        label = "staggeredAlpha_$index"
    )
    val offsetY by animateDpAsState(
        targetValue = if (visible) 0.dp else 24.dp,
        animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing),
        label = "staggeredOffsetY_$index"
    )

    return this.graphicsLayer {
        this.alpha = alpha
        translationY = offsetY.toPx()
    }
}

/**
 * Universal Tactile 3D Spring Press Modifier.
 * Compresses scale by 3% on touch press, with physical spring bounce on release.
 * Reliably handles clicks without dropping events or interfering with parent scroll gestures.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.springPress(
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    pressScale: Float = 0.97f,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    if (!enabled) return@composed this
    val internalInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    var pointerPressed by remember { mutableStateOf(false) }
    val sourcePressed by internalInteractionSource.collectIsPressedAsState()
    val isPressed = pointerPressed || sourcePressed

    val scaleState = animateFloatAsState(
        targetValue = if (isPressed) pressScale else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessLow
        ),
        label = "springPressScale"
    )

    this
        .graphicsLayer {
            val s = scaleState.value
            scaleX = s
            scaleY = s
        }
        .then(
            if (onLongClick != null && onClick != null) {
                Modifier.combinedClickable(
                    interactionSource = internalInteractionSource,
                    indication = null,
                    onClick = onClick,
                    onLongClick = onLongClick
                )
            } else if (onClick != null) {
                Modifier.clickable(
                    interactionSource = internalInteractionSource,
                    indication = null,
                    onClick = onClick
                )
            } else {
                Modifier.pointerInput(Unit) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull()
                            if (change != null) {
                                pointerPressed = change.pressed
                            }
                        }
                    }
                }
            }
        )
}

/**
 * Universal Running Light Sweep (Shimmer Beam) Modifier.
 * Periodically sweeps a subtle running light shimmer beam across active card borders.
 */
fun Modifier.lightSweep(
    isEnabled: Boolean = true,
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = 1.dp,
    sweepColor: Color? = null
): Modifier = composed {
    if (!isEnabled) return@composed this

    val lifecycleOwner = LocalLifecycleOwner.current
    var isAppResumed by remember {
        mutableStateOf<Boolean>(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            isAppResumed = event == Lifecycle.Event.ON_RESUME ||
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val effectiveSweepColor = sweepColor ?: LocalProtocolColors.current.primary
    val infiniteTransition = rememberInfiniteTransition(label = "lightSweepTransition")
    val progress = infiniteTransition.animateFloat(
        initialValue = 0.0f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "lightSweepProgress"
    )

    val sweepColors = remember(effectiveSweepColor) {
        listOf(
            Color.Transparent,
            effectiveSweepColor.copy(alpha = 0.85f),
            Color.Transparent
        )
    }

    var cachedSize by remember { mutableStateOf(Size.Zero) }
    var cachedOutline by remember { mutableStateOf<Outline?>(null) }

    this.drawWithContent {
        drawContent()
        if (!isAppResumed) return@drawWithContent

        val strokeWidthPx = borderWidth.toPx()
        val beamWidthPx = size.width * 0.45f + 100.dp.toPx()
        val totalTravel = size.width + beamWidthPx * 2
        val currentCenterX = -beamWidthPx + totalTravel * progress.value

        val brush = Brush.linearGradient(
            colors = sweepColors,
            start = Offset(currentCenterX - beamWidthPx * 0.5f, 0f),
            end = Offset(currentCenterX + beamWidthPx * 0.5f, size.height)
        )

        if (cachedSize != size || cachedOutline == null) {
            cachedSize = size
            cachedOutline = shape.createOutline(size, layoutDirection, this)
        }

        when (val outline = cachedOutline) {
            is Outline.Rectangle -> {
                drawRect(brush = brush, style = Stroke(width = strokeWidthPx))
            }
            is Outline.Rounded -> {
                val rect = outline.roundRect
                drawRoundRect(
                    brush = brush,
                    topLeft = Offset(rect.left, rect.top),
                    size = Size(rect.width, rect.height),
                    cornerRadius = CornerRadius(rect.topLeftCornerRadius.x, rect.topLeftCornerRadius.y),
                    style = Stroke(width = strokeWidthPx)
                )
            }
            is Outline.Generic -> {
                drawPath(path = outline.path, brush = brush, style = Stroke(width = strokeWidthPx))
            }
            null -> {}
        }
    }
}

/**
 * Universal Frosted Glass Card with Gaussian Ambient Glow & Optical Vignette Modifier.
 * Designed for prominent floating banners and one-time prompt cards (Donation, GitHub Star, etc.).
 *
 * Provides:
 * 1. Base Dark Acrylic Shield: Deep obsidian acrylic tint (Color(0xFF070C09) at 92-94% opacity)
 *    ensuring underlying text and buttons do not bleed through.
 * 2. Gaussian-Dispersed Ambient Glow: Soft radial ambient glow in the card's interior.
 * 3. Optical Lens Vignette: Radial darkening falloff towards edges and corners for depth.
 * 4. Micro Specular Cut-Glass Highlight: Crisp bevel at the top edge.
 * 5. High-Precision Border & Outer Elevation Shadow.
 */
fun Modifier.frostedVignetteCard(
    shape: Shape = RoundedCornerShape(22.dp),
    accentColor: Color = Color(0xFF00E676),
    secondaryAccentColor: Color? = null,
    baseColor: Color = Color(0xFF070C09),
    baseAlpha: Float = 0.92f,
    vignetteStrength: Float = 0.70f,
    borderBrush: Brush? = null,
    borderWidth: Dp = 1.dp
): Modifier = this
    .shadow(
        elevation = 14.dp,
        shape = shape,
        ambientColor = Color.Black.copy(alpha = 0.75f),
        spotColor = Color.Black.copy(alpha = 0.75f)
    )
    .clip(shape)
    .drawBehind {
        val w = size.width
        val h = size.height
        val maxDim = maxOf(w, h)

        // 1. Base dark obsidian acrylic glass (eliminates any bleed-through from underlying UI)
        drawRect(color = baseColor.copy(alpha = baseAlpha))

        // 2. Soft Gaussian ambient diffusion glow
        if (secondaryAccentColor != null) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.16f),
                        accentColor.copy(alpha = 0.05f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.22f, h * 0.35f),
                    radius = maxDim * 0.55f
                ),
                center = Offset(w * 0.22f, h * 0.35f),
                radius = maxDim * 0.55f
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        secondaryAccentColor.copy(alpha = 0.13f),
                        secondaryAccentColor.copy(alpha = 0.04f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.78f, h * 0.65f),
                    radius = maxDim * 0.55f
                ),
                center = Offset(w * 0.78f, h * 0.65f),
                radius = maxDim * 0.55f
            )
        } else {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.18f),
                        accentColor.copy(alpha = 0.06f),
                        Color.Transparent
                    ),
                    center = Offset(w * 0.50f, h * 0.30f),
                    radius = maxDim * 0.65f
                ),
                center = Offset(w * 0.50f, h * 0.30f),
                radius = maxDim * 0.65f
            )
        }

        // 3. Optical Vignette (delicate yet clearly defined edge/corner darkening)
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.00f to Color.Transparent,
                    0.40f to Color.Transparent,
                    0.72f to Color.Black.copy(alpha = (vignetteStrength * 0.38f).coerceIn(0f, 1f)),
                    1.00f to Color.Black.copy(alpha = (vignetteStrength * 0.78f).coerceIn(0f, 1f))
                ),
                center = Offset(w * 0.5f, h * 0.5f),
                radius = maxDim * 0.72f
            )
        )

        // 4. Subtle vertical framing vignette for top & bottom anchors
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Black.copy(alpha = (vignetteStrength * 0.22f).coerceIn(0f, 1f)),
                    Color.Transparent,
                    Color.Black.copy(alpha = (vignetteStrength * 0.32f).coerceIn(0f, 1f))
                )
            )
        )

        // 5. Specular cut-glass top bevel highlight
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.10f),
                    Color.Transparent
                ),
                startY = 0f,
                endY = 2.5.dp.toPx()
            )
        )
    }
    .then(
        if (borderBrush != null) {
            Modifier.border(width = borderWidth, brush = borderBrush, shape = shape)
        } else {
            Modifier.border(
                width = borderWidth,
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        accentColor.copy(alpha = 0.45f),
                        accentColor.copy(alpha = 0.20f),
                        accentColor.copy(alpha = 0.35f)
                    )
                ),
                shape = shape
            )
        }
    )


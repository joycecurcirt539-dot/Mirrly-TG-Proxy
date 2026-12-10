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

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.ui.icon.MirrlyIcon
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.LocalAdaptiveMetrics
import com.mirrly.tgproxy.ui.theme.LocalCardShape
import com.mirrly.tgproxy.ui.theme.LocalProtocolColors
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.fadingEdges
import com.mirrly.tgproxy.ui.theme.springPress

enum class SettingsCategory(@StringRes val titleRes: Int) {
    NETWORK(R.string.settings_category_network),
    AUTOPILOT(R.string.settings_category_autopilot),
    APPEARANCE(R.string.settings_category_appearance),
    SYSTEM(R.string.settings_category_system),
    ABOUT(R.string.settings_category_about)
}

enum class SettingsProtocolMode {
    MTPROTO,
    SOCKS5,
    VPN
}

@Composable
fun InertialSpringSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    activeColor: Color = LocalProtocolColors.current.primary,
    enabled: Boolean = true,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val targetOffset = if (checked) 22.dp else 2.dp
    val animOffset by animateDpAsState(
        targetValue = targetOffset,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "switchInertiaOffset"
    )

    val effectiveActive = if (enabled) activeColor else activeColor.copy(alpha = 0.35f)
    val trackColor by animateColorAsState(
        targetValue = if (checked) effectiveActive else Color(0xFF181C28).copy(alpha = if (enabled) 1f else 0.5f),
        animationSpec = tween(180),
        label = "switchTrackColor"
    )

    Box(
        modifier = modifier
            .width(48.dp)
            .height(26.dp)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                enabled = enabled,
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onCheckedChange(!checked)
            },
        contentAlignment = Alignment.CenterStart
    ) {
        Box(
            modifier = Modifier
                .offsetX(animOffset.coerceAtLeast(0.dp))
                .size(22.dp)
                .clip(CircleShape)
                .background(if (enabled) Color.White else Color.White.copy(alpha = 0.45f))
        )
    }
}

private fun Modifier.offsetX(x: androidx.compose.ui.unit.Dp): Modifier =
    this.graphicsLayer { translationX = x.toPx() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsTopBar(
    selectedCategory: SettingsCategory,
    onSelectCategory: (SettingsCategory) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val accent = LocalProtocolColors.current.primary
    val adaptive = LocalAdaptiveMetrics.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(
                brush = Brush.verticalGradient(
                    0.0f to Color.Black,
                    0.82f to Color.Black,
                    1.0f to Color.Transparent
                )
            )
            .padding(bottom = 8.dp)
    ) {
        TopAppBar(
            title = {
                Text(
                    text = stringResource(R.string.action_settings),
                    color = TextWhite,
                    fontWeight = FontWeight.Bold,
                    fontSize = 18.sp,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            },
            navigationIcon = {
                IconButton(onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onBack()
                }) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_arrow_left),
                        contentDescription = stringResource(R.string.action_back),
                        tint = TextWhite,
                        modifier = Modifier.size(22.dp)
                    )
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = adaptive.horizontalPadding),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val categoryFontSize = if (adaptive.isCompact) 9.5.sp else 10.sp
            SettingsCategory.entries.forEach { category ->
                val isSelected = selectedCategory == category
                val chipBg by animateColorAsState(
                    targetValue = if (isSelected) accent.copy(alpha = 0.14f) else Color.Transparent,
                    animationSpec = tween(180),
                    label = "catBg_${category.name}"
                )
                val chipBorder by animateColorAsState(
                    targetValue = if (isSelected) accent.copy(alpha = 0.65f) else AmoledBorder,
                    animationSpec = tween(180),
                    label = "catBorder_${category.name}"
                )
                val chipText by animateColorAsState(
                    targetValue = if (isSelected) accent else TextMuted,
                    animationSpec = tween(180),
                    label = "catText_${category.name}"
                )

                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = chipBg,
                    border = BorderStroke(1.dp, chipBorder),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!isSelected) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onSelectCategory(category)
                            }
                        }
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 8.dp, horizontal = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(category.titleRes),
                            fontSize = categoryFontSize,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            color = chipText,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun SettingsGroupHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = title,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = 1.1.sp,
        color = TextMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.padding(start = 4.dp, bottom = 6.dp)
    )
}

@Composable
fun SettingsGroupCard(
    modifier: Modifier = Modifier,
    borderColor: Color = AmoledBorder,
    content: @Composable ColumnScope.() -> Unit
) {
    val cardShape = LocalCardShape.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(Color.Transparent)
            .border(1.dp, borderColor, cardShape),
        content = content
    )
}

@Composable
fun SettingsRowDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(AmoledBorder.copy(alpha = 0.45f))
    )
}

/**
 * Legacy small circular "i" hint button retained for shared screens
 * (HomeScreen, NetworkDiagnosticScreen, WorkerAnalyticsScreen).
 */
@Composable
fun InfoButton(
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(1.dp, TextMuted.copy(alpha = 0.55f), CircleShape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
    ) {
        Text(
            text = "i",
            color = TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontStyle = FontStyle.Normal,
            lineHeight = 10.sp
        )
    }
}

/**
 * Compact circular "?" indicator for Inline Reveal explanations.
 */
@Composable
fun SettingsHelpButton(
    isExpanded: Boolean,
    accentColor: Color = LocalProtocolColors.current.primary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val borderColor by animateColorAsState(
        targetValue = if (isExpanded) accentColor.copy(alpha = 0.85f) else TextMuted.copy(alpha = 0.45f),
        animationSpec = tween(160),
        label = "helpBtnBorder"
    )
    val textColor by animateColorAsState(
        targetValue = if (isExpanded) accentColor else TextMuted,
        animationSpec = tween(160),
        label = "helpBtnText"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .sizeIn(minWidth = 28.dp, minHeight = 28.dp)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(18.dp)
                .clip(CircleShape)
                .border(1.dp, borderColor, CircleShape)
        ) {
            Text(
                text = "?",
                color = textColor,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = 10.sp
            )
        }
    }
}

/**
 * Shared title row paired with an optional inline "?" help trigger.
 */
@Composable
fun SettingsTitleWithHelp(
    title: String,
    accentColor: Color = LocalProtocolColors.current.primary,
    isInfoVisible: Boolean = false,
    onToggleInfo: (() -> Unit)? = null,
    clickableTitle: Boolean = false,
    titleColor: Color = TextWhite,
    fontSize: TextUnit = 13.5.sp,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val clickableModifier = if (clickableTitle && onToggleInfo != null) {
        Modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onToggleInfo()
        }
    } else {
        Modifier
    }

    Row(
        modifier = modifier.then(clickableModifier),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = title,
            color = titleColor,
            fontSize = fontSize,
            fontWeight = FontWeight.Medium,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (onToggleInfo != null) {
            SettingsHelpButton(
                isExpanded = isInfoVisible,
                accentColor = accentColor,
                onClick = onToggleInfo
            )
        }
    }
}

@Composable
fun SettingsInlineReveal(
    visible: Boolean,
    description: String,
    accentColor: Color = LocalProtocolColors.current.primary,
    extraHint: String? = null,
    extraHintColor: Color = TextMuted,
    onMoreDetailsClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    AnimatedVisibility(
        visible = visible,
        enter = if (animationsDisabled) EnterTransition.None else expandVertically(
            animationSpec = tween(durationMillis = 200, easing = FastOutSlowInEasing)
        ) + fadeIn(animationSpec = tween(durationMillis = 160)),
        exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
            animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
        ) + fadeOut(animationSpec = tween(durationMillis = 120)),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = description,
                color = TextMuted,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
            if (!extraHint.isNullOrBlank()) {
                Text(
                    text = extraHint,
                    color = extraHintColor,
                    fontSize = 11.sp,
                    lineHeight = 15.sp
                )
            }
            if (onMoreDetailsClick != null) {
                Text(
                    text = stringResource(R.string.settings_action_more),
                    color = accentColor,
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { onMoreDetailsClick() }
                        .padding(vertical = 2.dp)
                )
            }
        }
    }
}

/**
 * Switch row following Variant A:
 * - Tapping the left title area or "?" toggles inline description (never flips switch).
 * - Tapping the switch on the right toggles the boolean state.
 */
@Composable
fun SettingsSwitchRow(
    rowKey: String,
    title: String,
    inlineDesc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    expandedInfoKey: String?,
    onToggleInfo: (String) -> Unit,
    accentColor: Color = LocalProtocolColors.current.primary,
    @DrawableRes leadingIcon: Int? = null,
    statusText: String? = null,
    statusColor: Color = TextMuted,
    extraHint: String? = null,
    extraHintColor: Color = TextMuted,
    enabled: Boolean = true,
    lockedHint: String? = null,
    onMoreDetailsClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    expandedContent: (@Composable ColumnScope.() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val isInfoVisible = expandedInfoKey == rowKey

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onToggleInfo(rowKey)
                    }
            ) {
                if (leadingIcon != null) {
                    MirrlyIcon(
                        id = leadingIcon,
                        contentDescription = null,
                        tint = if (checked) accentColor else TextMuted,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    SettingsTitleWithHelp(
                        title = title,
                        accentColor = accentColor,
                        isInfoVisible = isInfoVisible,
                        onToggleInfo = { onToggleInfo(rowKey) }
                    )
                    val effectiveStatus = if (!enabled && !lockedHint.isNullOrBlank()) lockedHint else statusText
                    if (!effectiveStatus.isNullOrBlank()) {
                        Text(
                            text = effectiveStatus,
                            color = if (!enabled && !lockedHint.isNullOrBlank()) accentColor.copy(alpha = 0.85f) else statusColor,
                            fontSize = 11.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            InertialSpringSwitch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                activeColor = accentColor,
                enabled = enabled
            )
        }

        SettingsInlineReveal(
            visible = isInfoVisible,
            description = inlineDesc,
            accentColor = accentColor,
            extraHint = extraHint,
            extraHintColor = extraHintColor,
            onMoreDetailsClick = onMoreDetailsClick
        )

        if (expandedContent != null) {
            val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
            AnimatedVisibility(
                visible = checked,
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
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = expandedContent
                )
            }
        }
    }
}

/**
 * Navigation / action row following Variant A:
 * - Tapping the row triggers [onClick].
 * - Tapping "?" next to title toggles the inline description without triggering [onClick].
 */
@Composable
fun SettingsActionRow(
    rowKey: String,
    title: String,
    inlineDesc: String? = null,
    expandedInfoKey: String? = null,
    onToggleInfo: ((String) -> Unit)? = null,
    valueText: String? = null,
    valueColor: Color = TextMuted,
    titleColor: Color = TextWhite,
    @DrawableRes leadingIcon: Int? = null,
    leadingIconTint: Color = LocalProtocolColors.current.primary,
    accentColor: Color = LocalProtocolColors.current.primary,
    showChevron: Boolean = true,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val isInfoVisible = inlineDesc != null && expandedInfoKey == rowKey

    Column(
        modifier = modifier
            .fillMaxWidth()
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onClick()
            })
            .padding(horizontal = 14.dp, vertical = 12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                if (leadingIcon != null) {
                    MirrlyIcon(
                        id = leadingIcon,
                        contentDescription = null,
                        tint = leadingIconTint,
                        modifier = Modifier.size(18.dp)
                    )
                }

                SettingsTitleWithHelp(
                    title = title,
                    titleColor = titleColor,
                    accentColor = accentColor,
                    isInfoVisible = isInfoVisible,
                    onToggleInfo = if (inlineDesc != null && onToggleInfo != null) {
                        { onToggleInfo(rowKey) }
                    } else null
                )
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (!valueText.isNullOrBlank()) {
                    Text(
                        text = valueText,
                        color = valueColor,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 165.dp)
                    )
                }
                if (trailingContent != null) {
                    trailingContent()
                } else if (showChevron) {
                    Icon(
                        painter = painterResource(id = R.drawable.ic_chevron_right),
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }
        }

        if (inlineDesc != null) {
            SettingsInlineReveal(
                visible = isInfoVisible,
                description = inlineDesc,
                accentColor = accentColor
            )
        }
    }
}

/**
 * Unified expandable accordion row inside a [SettingsGroupCard].
 */
@Composable
fun SettingsAccordionRow(
    title: String,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    summaryText: String? = null,
    summaryColor: Color = TextMuted,
    accentColor: Color = LocalProtocolColors.current.primary,
    @DrawableRes leadingIcon: Int? = null,
    leadingIconSlot: (@Composable () -> Unit)? = null,
    rowKey: String? = null,
    inlineDesc: String? = null,
    expandedInfoKey: String? = null,
    onToggleInfo: ((String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    val chevronRotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(durationMillis = if (animationsDisabled) 0 else 200, easing = FastOutSlowInEasing),
        label = "accordionChevron"
    )
    val isInfoVisible = rowKey != null && inlineDesc != null && expandedInfoKey == rowKey

    Column(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleExpand()
                }
                .padding(horizontal = 14.dp, vertical = 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    if (leadingIconSlot != null) {
                        leadingIconSlot()
                    } else if (leadingIcon != null) {
                        MirrlyIcon(
                            id = leadingIcon,
                            contentDescription = null,
                            tint = if (isExpanded) accentColor else TextMuted,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    SettingsTitleWithHelp(
                        title = title,
                        accentColor = accentColor,
                        isInfoVisible = isInfoVisible,
                        onToggleInfo = if (rowKey != null && inlineDesc != null && onToggleInfo != null) {
                            { onToggleInfo(rowKey) }
                        } else null
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!summaryText.isNullOrBlank()) {
                        Text(
                            text = summaryText,
                            color = summaryColor,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 165.dp)
                        )
                    }
                    Icon(
                        painter = painterResource(id = R.drawable.ic_arrow_down),
                        contentDescription = null,
                        tint = if (isExpanded) accentColor else TextMuted,
                        modifier = Modifier
                            .size(15.dp)
                            .graphicsLayer { rotationZ = chevronRotation }
                    )
                }
            }

            if (inlineDesc != null) {
                SettingsInlineReveal(
                    visible = isInfoVisible,
                    description = inlineDesc,
                    accentColor = accentColor
                )
            }
        }

        AnimatedVisibility(
            visible = isExpanded,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(220, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(180)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(180, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(140))
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content
            )
        }
    }
}

/**
 * Legacy helper retained for standalone cards when [inGroup] is false.
 */
@Composable
fun SettingsCollapseButton(
    isExpanded: Boolean,
    onToggle: () -> Unit,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val rotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        animationSpec = tween(200, easing = FastOutSlowInEasing),
        label = "collapseBtnRot"
    )
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(30.dp)
            .clip(RoundedCornerShape(8.dp))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onToggle()
            }
    ) {
        Icon(
            painter = painterResource(id = R.drawable.ic_arrow_down),
            contentDescription = null,
            tint = if (isExpanded) accentColor else TextMuted,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = rotation }
        )
    }
}

// =============================================================================
// Deep Protocol Help Sheet (kept for heavy topics: AWG, Per-DC, TLS, SVG guide)
// =============================================================================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoDialog(title: String, body: String, onDismiss: () -> Unit) {
    val haptic = LocalHapticFeedback.current

    MirrlyModalBottomSheet(
        onDismissRequest = onDismiss,
        maxTabletWidth = 460.dp
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .fadingEdges(topFadeHeight = 16.dp, bottomFadeHeight = 24.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp, top = 4.dp)
        ) {
            Text(
                text = title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = TextWhite,
                textAlign = TextAlign.Center,
                letterSpacing = 0.3.sp
            )

            FormattedInfoBody(body = body)

            InfoFootnoteCard(title = title, body = body)

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(1.dp, AmoledBorder, RoundedCornerShape(14.dp))
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onDismiss()
                    }),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.action_close),
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextWhite
                )
            }
        }
    }
}

@Composable
fun SettingsInfoDialog(infoKey: String, onDismiss: () -> Unit) {
    val (dlgTitleRes, dlgBodyRes) = when (infoKey) {
        "uplink_modes_info" -> R.string.info_uplink_modes_title to R.string.info_uplink_modes_body
        "protocols_info" -> R.string.info_protocols_title to R.string.info_protocols_body
        "tls_enabled" -> R.string.info_tls_enabled_title to R.string.info_tls_enabled_body
        "flowseal_per_dc" -> R.string.info_flowseal_per_dc_title to R.string.info_flowseal_per_dc_body
        "media_rescue_info" -> R.string.info_media_rescue_title to R.string.info_media_rescue_body
        "vpn_tls_enabled" -> R.string.info_vpn_tls_enabled_title to R.string.info_vpn_tls_enabled_body
        "buttons_guide" -> R.string.settings_customization_buttons_guide_title to R.string.settings_customization_buttons_guide_desc
        else -> return
    }
    val dlgTitle = stringResource(dlgTitleRes)
    val dlgBody = stringResource(dlgBodyRes)
    InfoDialog(title = dlgTitle, body = dlgBody, onDismiss = onDismiss)
}

@Composable
private fun FormattedInfoBody(body: String) {
    val sections = remember(body) { parseInfoSections(body) }
    val accent = LocalProtocolColors.current.primary

    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        sections.forEach { section ->
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Color.Transparent,
                border = BorderStroke(1.dp, AmoledBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    section.heading?.let { heading ->
                        Text(
                            text = heading,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = accent,
                            letterSpacing = 0.35.sp
                        )
                    }

                    section.lines.forEach { line ->
                        when {
                            isInfoHeading(line) -> Text(
                                text = line.trim().trimEnd(':'),
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = accent.copy(alpha = 0.9f),
                                letterSpacing = 0.3.sp
                            )
                            line.startsWith("•") -> InfoBulletItem(
                                text = line.removePrefix("•").trim(),
                                accent = accent
                            )
                            line.startsWith("-") -> InfoBulletItem(
                                text = line.removePrefix("-").trim(),
                                accent = accent
                            )
                            else -> InfoParagraph(text = line)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun InfoFootnoteCard(title: String, body: String) {
    val accent = LocalProtocolColors.current.primary
    val combinedText = remember(title, body) { "$title $body".lowercase() }
    val currentLang = remember {
        val app = MirrlyApplication.instance
        app.prefsManager.getAppLanguage().lowercase().ifEmpty { "ru" }
    }

    val definitions = remember(combinedText, currentLang) {
        getRelevantTermExplanations(combinedText, currentLang)
    }

    if (definitions.isEmpty()) return

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = when (currentLang) {
                    "en" -> "Term explanations"
                    "fa" -> "توضیح اصطلاحات"
                    else -> "Пояснение терминов"
                },
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = accent,
                letterSpacing = 0.3.sp
            )

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                definitions.forEach { item ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "•",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Black,
                            color = accent,
                            modifier = Modifier.padding(top = 1.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = item.term,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextWhite
                            )
                            Text(
                                text = item.definition,
                                fontSize = 12.sp,
                                color = TextWhite.copy(alpha = 0.82f),
                                lineHeight = 16.5.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

internal data class TermGlossaryItem(
    val term: String,
    val definition: String,
    val keywords: List<String>
)

internal fun getRelevantTermExplanations(text: String, lang: String): List<TermGlossaryItem> {
    val allTerms = when (lang) {
        "en" -> listOf(
            TermGlossaryItem(
                term = "Proxy Gateway",
                definition = "A secure intermediate server routing Telegram data to bypass network restrictions without affecting other apps.",
                keywords = listOf("proxy", "gateway", "relay", "port")
            ),
            TermGlossaryItem(
                term = "MTProto",
                definition = "Telegram's native encrypted protocol. Ideal for fast chat messaging, channels, and low data usage.",
                keywords = listOf("mtproto", "1080", "1443")
            ),
            TermGlossaryItem(
                term = "SOCKS5",
                definition = "Universal network protocol supporting high-bandwidth audio/video calls and heavy media files.",
                keywords = listOf("socks5", "10808")
            ),
            TermGlossaryItem(
                term = "Cloudflare Worker",
                definition = "A cloud microserver receiving traffic from your phone and securely forwarding it to Telegram data centers.",
                keywords = listOf("worker", "cloudflare", "domain")
            ),
            TermGlossaryItem(
                term = "System VPN",
                definition = "Android system-level network interface routing app traffic through an encrypted tunnel without manual proxy configuration.",
                keywords = listOf("vpn", "tunnel", "vpnservice")
            ),
            TermGlossaryItem(
                term = "WireGuard and AmneziaWG",
                definition = "High-performance encrypted protocols optimized for mobile networks and DPI resistance.",
                keywords = listOf("wireguard", "amnezia", "awg")
            ),
            TermGlossaryItem(
                term = "Traffic Cloaking FakeTLS",
                definition = "Disguising proxy data as normal HTTPS website browsing to prevent ISP deep packet inspection from blocking it.",
                keywords = listOf("obfuscation", "faketls", "cloaking", "secret", "tls")
            )
        )
        "fa" -> listOf(
            TermGlossaryItem(
                term = "درگاه پروکسی",
                definition = "سرور واسط امنی که ترافیک تلگرام را بدون درگیر کردن کل سیستم به سرورها می‌رساند.",
                keywords = listOf("proxy", "پروکسی", "درگاه", "پورت")
            ),
            TermGlossaryItem(
                term = "پروتکل MTProto",
                definition = "پروتکل اختصاصی و رمزنگاری‌شده تلگرام، ایده‌آل برای پیام‌های متنی، کانال‌ها و سرعت بالای چت.",
                keywords = listOf("mtproto", "1080", "1443")
            ),
            TermGlossaryItem(
                term = "پروتکل SOCKS5",
                definition = "پروتکل همه‌منظوره شبکه مناسب برای تماس‌های صوتی و تصویری و دانلود بدون قطعی رسانه‌ها.",
                keywords = listOf("socks5", "10808")
            ),
            TermGlossaryItem(
                term = "ورکر کلودفلر",
                definition = "میکروسرور ابری که ترافیک گوشی را دریافت کرده و با امنیت کامل به دیتاسنترهای تلگرام هدایت می‌کند.",
                keywords = listOf("worker", "ورکر", "کلودفلر", "دامنه")
            ),
            TermGlossaryItem(
                term = "پروتکل‌های WireGuard و AmneziaWG",
                definition = "پروتکل‌های پرسرعت رمزنگاری‌شده با مقاومت در برابر فیلترینگ عمیق بسته‌ها.",
                keywords = listOf("wireguard", "amnezia", "awg")
            ),
            TermGlossaryItem(
                term = "استتار FakeTLS",
                definition = "شبیه‌سازی ترافیک پروکسی به عنوان وبگردی عادی و امن جهت جلوگیری از شناسایی و فیلترینگ.",
                keywords = listOf("استتار", "faketls", "رمزنگاری", "tls", "مبدل")
            )
        )
        else -> listOf(
            TermGlossaryItem(
                term = "Прокси-шлюз",
                definition = "Промежуточный узел, который безопасно перенаправляет сетевой трафик в обход ограничений, не влияя на другие приложения и экономя батарею.",
                keywords = listOf("прокси", "релей", "proxy", "relay", "шлюз", "порт")
            ),
            TermGlossaryItem(
                term = "MTProto",
                definition = "Официальный защищенный протокол Telegram. Оптимален для мгновенной переписки, чтения каналов и экономии трафика.",
                keywords = listOf("mtproto", "мтпрото", "1080", "1443")
            ),
            TermGlossaryItem(
                term = "SOCKS5",
                definition = "Универсальный сетевой протокол. Необходим для четких аудио и видеозвонков и быстрой загрузки больших медиафайлов.",
                keywords = listOf("socks5", "сокс", "10808")
            ),
            TermGlossaryItem(
                term = "Cloudflare Worker",
                definition = "Облачный микросервер, принимающий трафик от смартфона и безопасно передающий его на целевые дата-центры.",
                keywords = listOf("воркер", "worker", "cloudflare", "домен")
            ),
            TermGlossaryItem(
                term = "Протоколы WireGuard и AmneziaWG",
                definition = "Высокоскоростные криптографические протоколы с защитой от глубокого анализа пакетов ТСПУ.",
                keywords = listOf("wireguard", "amnezia", "awg")
            ),
            TermGlossaryItem(
                term = "Маскировка FakeTLS",
                definition = "Технология сокрытия сетевого трафика под стандартный защищенный веб-сайт для предотвращения блокировок провайдером.",
                keywords = listOf("маскировк", "обфус", "faketls", "tls", "секрет", "secret")
            )
        )
    }

    val matched = allTerms.filter { item ->
        item.keywords.any { text.contains(it) }
    }

    return if (matched.isNotEmpty()) matched.take(3) else emptyList()
}

internal data class InfoSection(
    val heading: String?,
    val lines: List<String>
)

internal fun parseInfoSections(body: String): List<InfoSection> {
    val normalized = body
        .replace("\\n", "\n")
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .trim()
        .let(::restoreCollapsedInfoMarkup)

    if (normalized.isEmpty()) return emptyList()

    val parsed = mutableListOf<InfoSection>()
    var heading: String? = null
    val content = mutableListOf<String>()

    fun flush() {
        if (heading != null || content.isNotEmpty()) {
            parsed += InfoSection(heading, content.toList())
        }
        heading = null
        content.clear()
    }

    normalized.lines().forEach { rawLine ->
        val line = rawLine.trim()
        when {
            line.isEmpty() -> {
                if (content.isNotEmpty()) flush()
            }
            isInfoHeading(line) -> {
                flush()
                heading = line.trimEnd(':').trim()
            }
            else -> content += line
        }
    }
    flush()

    val nonEmpty = parsed.filter { it.heading != null || it.lines.isNotEmpty() }
    if (nonEmpty.size <= 5) return nonEmpty

    val firstFour = nonEmpty.take(4)
    val tail = nonEmpty.drop(4)
    val tailLines = buildList {
        tail.forEachIndexed { index, section ->
            if (index > 0) section.heading?.let { add("$it:") }
            addAll(section.lines)
        }
    }
    return firstFour + InfoSection(tail.firstOrNull()?.heading, tailLines)
}

private fun restoreCollapsedInfoMarkup(value: String): String {
    val withBullets = value.replace(Regex("\\s*•\\s*"), "\n• ")
    val inlineUppercaseHeading = Regex(
        """([.!?])\s+((?:\d+\.\s*)?[\p{Lu}\d][\p{Lu}\p{M}\d\s&+()/.–—-]{2,95}:)(?=\s|\n)"""
    )
    return withBullets
        .replace(inlineUppercaseHeading) { match ->
            "${match.groupValues[1]}\n\n${match.groupValues[2].trim()}\n"
        }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private fun isInfoHeading(line: String): Boolean {
    val candidate = line.trim()
    if (candidate.isEmpty() || candidate.startsWith("•") || candidate.startsWith("-")) return false
    if (candidate.length > 96) return false
    val letters = candidate.filter { it.isLetter() }
    val isUppercase = letters.length >= 3 && letters == letters.uppercase(java.util.Locale.ROOT)
    return candidate.endsWith(":") || isUppercase
}

@Composable
private fun InfoParagraph(text: String) {
    val colonIndex = text.indexOf(':').takeIf { it in 1..42 }
    val annotated = buildAnnotatedString {
        if (colonIndex != null) {
            withStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = TextWhite)) {
                append(text.substring(0, colonIndex + 1))
            }
            append(text.substring(colonIndex + 1))
        } else {
            append(text)
        }
    }
    Text(
        text = annotated,
        fontSize = 13.sp,
        color = TextWhite.copy(alpha = 0.86f),
        lineHeight = 19.sp,
        textAlign = TextAlign.Start
    )
}

@Composable
private fun InfoBulletItem(text: String, accent: Color) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .padding(top = 7.dp)
                .size(5.dp)
                .background(accent, CircleShape)
        )
        Box(modifier = Modifier.weight(1f)) {
            InfoParagraph(text = text)
        }
    }
}

/**
 * Compact outline-only selectable chip shared across inline timer, schedule, and worker controls.
 */
@Composable
fun SettingsOptionChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    accentColor: Color = LocalProtocolColors.current.primary,
    selectedTextColor: Color = accentColor,
    horizontalPadding: Dp = 6.dp,
    verticalPadding: Dp = 8.dp,
    fontSize: TextUnit = 11.5.sp,
    useMonospace: Boolean = false,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    val borderColor by animateColorAsState(
        targetValue = if (selected) accentColor else AmoledBorder,
        animationSpec = tween(if (animationsDisabled) 0 else 160),
        label = "chipBorder"
    )
    val bgColor by animateColorAsState(
        targetValue = if (selected) accentColor.copy(alpha = 0.12f) else Color.Transparent,
        animationSpec = tween(if (animationsDisabled) 0 else 160),
        label = "chipBg"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bgColor)
            .border(1.dp, borderColor, RoundedCornerShape(9.dp))
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            })
            .padding(horizontal = horizontalPadding, vertical = verticalPadding),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = fontSize,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            fontFamily = if (useMonospace) FontFamily.Monospace else FontFamily.Default,
            color = if (selected) selectedTextColor else TextWhite.copy(alpha = 0.88f),
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center
        )
    }
}

/**
 * Compact outline stepper button for inline hour and minute adjustments.
 */
@Composable
fun SettingsMiniStepperButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .border(1.dp, AmoledBorder, RoundedCornerShape(9.dp))
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = TextWhite
        )
    }
}

/**
 * Compact 1-line header + slider row without nested borders or verbose descriptions.
 */
@Composable
fun SettingsCompactSliderRow(
    label: String,
    valueText: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color = LocalProtocolColors.current.primary,
    steps: Int = 0,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = TextWhite,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            Text(
                text = valueText,
                fontSize = 11.5.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = accentColor,
                maxLines = 1
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = accentColor,
                activeTrackColor = accentColor,
                inactiveTrackColor = AmoledBorder
            ),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

/**
 * Clean 1-line switch row for direct use inside expanded accordion sections.
 */
@Composable
fun SettingsInlineSwitchLine(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accentColor: Color = LocalProtocolColors.current.primary,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = TextWhite,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .weight(1f)
                .padding(end = 10.dp)
        )
        InertialSpringSwitch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            activeColor = accentColor
        )
    }
}

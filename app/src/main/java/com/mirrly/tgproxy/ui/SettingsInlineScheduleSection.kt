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

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import com.mirrly.tgproxy.MirrlyApplication
import com.mirrly.tgproxy.R
import com.mirrly.tgproxy.service.ScheduleConfig
import com.mirrly.tgproxy.service.ScheduleDaysMode
import com.mirrly.tgproxy.service.SleepTimerManager
import com.mirrly.tgproxy.service.SleepTimerState
import com.mirrly.tgproxy.ui.theme.AmoledBorder
import com.mirrly.tgproxy.ui.theme.TextMuted
import com.mirrly.tgproxy.ui.theme.TextWhite
import com.mirrly.tgproxy.ui.theme.springPress
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private enum class InlineScheduleTimeTarget {
    START,
    STOP
}

/**
 * Ultra-minimalist inline sleep timer and auto-stop panel embedded inside Settings -> Behavior.
 */
@Composable
fun InlineSleepTimerContent(
    timerState: SleepTimerState,
    autoStopEnabled: Boolean,
    onAutoStopEnabledChange: (Boolean) -> Unit,
    autoStopMinutes: Int,
    onAutoStopMinutesChange: (Int) -> Unit,
    accentColor: Color
) {
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    var customMinutes by rememberSaveable { mutableFloatStateOf(45f) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (timerState.isActive) {
            val targetTimeStr = remember(timerState.targetTimeMs) {
                if (timerState.targetTimeMs > 0L) {
                    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timerState.targetTimeMs))
                } else ""
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = timerState.formatRemainingTime(),
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Black,
                    fontFamily = FontFamily.Monospace,
                    color = accentColor
                )
                if (targetTimeStr.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.settings_timer_stop_at, targetTimeStr),
                        fontSize = 12.sp,
                        color = TextMuted
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    5 to stringResource(R.string.sleep_timer_plus_5m),
                    15 to stringResource(R.string.sleep_timer_plus_15m),
                    30 to stringResource(R.string.sleep_timer_plus_30m),
                    60 to stringResource(R.string.sleep_timer_plus_1h)
                ).forEach { (extraMin, label) ->
                    SettingsOptionChip(
                        label = label,
                        selected = false,
                        accentColor = accentColor,
                        modifier = Modifier.weight(1f),
                        onClick = { SleepTimerManager.extendTimer(context, extraMin) }
                    )
                }
            }

            val stopColor = Color(0xFFEF4444)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, stopColor.copy(alpha = 0.65f), RoundedCornerShape(10.dp))
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        SleepTimerManager.cancelTimer(context)
                    })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.action_stop),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = stopColor
                )
            }
        } else {
            val selectedMinutes = customMinutes.roundToInt().coerceIn(1, 360)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(15, 30, 60, 120, 240).forEach { minutes ->
                    val label = if (minutes >= 60 && minutes % 60 == 0) {
                        stringResource(R.string.settings_timer_hour_short_fmt, minutes / 60)
                    } else {
                        stringResource(R.string.settings_timer_min_short_fmt, minutes)
                    }
                    SettingsOptionChip(
                        label = label,
                        selected = selectedMinutes == minutes,
                        accentColor = accentColor,
                        modifier = Modifier.weight(1f),
                        onClick = { customMinutes = minutes.toFloat() }
                    )
                }
            }

            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.settings_timer_duration_label),
                        fontSize = 11.5.sp,
                        color = TextMuted
                    )
                    Text(
                        text = formatTimerCompactDuration(selectedMinutes),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = accentColor
                    )
                }
                Slider(
                    value = customMinutes,
                    onValueChange = { customMinutes = it },
                    valueRange = 1f..360f,
                    colors = SliderDefaults.colors(
                        thumbColor = accentColor,
                        activeTrackColor = accentColor,
                        inactiveTrackColor = AmoledBorder
                    )
                )
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, accentColor, RoundedCornerShape(10.dp))
                    .springPress(onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        SleepTimerManager.startTimer(context, selectedMinutes)
                    })
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.sleep_timer_btn_start),
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = accentColor
                )
            }
        }

        SettingsRowDivider()

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            ) {
                Text(
                    text = stringResource(R.string.sleep_timer_autostop_title),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = TextWhite
                )
                if (autoStopEnabled) {
                    Text(
                        text = stringResource(R.string.settings_timer_auto_chip, autoStopMinutes),
                        fontSize = 11.sp,
                        color = accentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            InertialSpringSwitch(
                checked = autoStopEnabled,
                onCheckedChange = onAutoStopEnabledChange,
                activeColor = accentColor
            )
        }

        AnimatedVisibility(
            visible = autoStopEnabled,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(5, 10, 15, 30, 60).forEach { min ->
                    SettingsOptionChip(
                        label = stringResource(R.string.settings_timer_min_short_fmt, min),
                        selected = autoStopMinutes == min,
                        accentColor = accentColor,
                        modifier = Modifier.weight(1f),
                        onClick = { onAutoStopMinutesChange(min) }
                    )
                }
            }
        }
    }
}

/**
 * Ultra-minimalist inline proxy schedule editor embedded inside Settings -> Behavior.
 */
@Composable
fun InlineScheduleContent(
    scheduleConfig: ScheduleConfig,
    onUpdateSchedule: (ScheduleConfig) -> Unit,
    accentColor: Color
) {
    val haptic = LocalHapticFeedback.current
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    var activeTimeTarget by remember { mutableStateOf<InlineScheduleTimeTarget?>(null) }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(R.string.sleep_timer_enable_schedule),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = TextWhite,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp)
            )
            InertialSpringSwitch(
                checked = scheduleConfig.isEnabled,
                onCheckedChange = { enabled ->
                    onUpdateSchedule(scheduleConfig.copy(isEnabled = enabled))
                },
                activeColor = accentColor
            )
        }

        SettingsRowDivider()

        val stopColor = Color(0xFFEF4444)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            ScheduleTimeTile(
                label = stringResource(R.string.sleep_timer_start_time_label),
                timeText = scheduleConfig.formatStartTime(),
                isSelected = activeTimeTarget == InlineScheduleTimeTarget.START,
                accentColor = accentColor,
                modifier = Modifier.weight(1f),
                onClick = {
                    activeTimeTarget = if (activeTimeTarget == InlineScheduleTimeTarget.START) {
                        null
                    } else {
                        InlineScheduleTimeTarget.START
                    }
                }
            )
            ScheduleTimeTile(
                label = stringResource(R.string.sleep_timer_stop_time_label),
                timeText = scheduleConfig.formatStopTime(),
                isSelected = activeTimeTarget == InlineScheduleTimeTarget.STOP,
                accentColor = stopColor,
                modifier = Modifier.weight(1f),
                onClick = {
                    activeTimeTarget = if (activeTimeTarget == InlineScheduleTimeTarget.STOP) {
                        null
                    } else {
                        InlineScheduleTimeTarget.STOP
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = activeTimeTarget != null,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            val isStart = (activeTimeTarget ?: InlineScheduleTimeTarget.START) == InlineScheduleTimeTarget.START
            val targetAccent = if (isStart) accentColor else stopColor
            val currentHour = if (isStart) scheduleConfig.startHour else scheduleConfig.stopHour
            val currentMin = if (isStart) scheduleConfig.startMinute else scheduleConfig.stopMinute

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, AmoledBorder, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ScheduleNumberStepper(
                        caption = stringResource(R.string.settings_timer_hours_short),
                        valueText = "%02d".format(currentHour),
                        accentColor = targetAccent,
                        onDecrement = {
                            val newH = (currentHour - 1 + 24) % 24
                            onUpdateSchedule(
                                if (isStart) scheduleConfig.copy(startHour = newH)
                                else scheduleConfig.copy(stopHour = newH)
                            )
                        },
                        onIncrement = {
                            val newH = (currentHour + 1) % 24
                            onUpdateSchedule(
                                if (isStart) scheduleConfig.copy(startHour = newH)
                                else scheduleConfig.copy(stopHour = newH)
                            )
                        }
                    )

                    Text(
                        text = ":",
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextMuted
                    )

                    ScheduleNumberStepper(
                        caption = stringResource(R.string.settings_timer_minutes_short),
                        valueText = "%02d".format(currentMin),
                        accentColor = targetAccent,
                        onDecrement = {
                            val newM = (currentMin - 5 + 60) % 60
                            onUpdateSchedule(
                                if (isStart) scheduleConfig.copy(startMinute = newM)
                                else scheduleConfig.copy(stopMinute = newM)
                            )
                        },
                        onIncrement = {
                            val newM = (currentMin + 5) % 60
                            onUpdateSchedule(
                                if (isStart) scheduleConfig.copy(startMinute = newM)
                                else scheduleConfig.copy(stopMinute = newM)
                            )
                        }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0, 15, 30, 45).forEach { minutePreset ->
                        SettingsOptionChip(
                            label = ":%02d".format(minutePreset),
                            selected = currentMin == minutePreset,
                            accentColor = targetAccent,
                            useMonospace = true,
                            verticalPadding = 6.dp,
                            modifier = Modifier.weight(1f),
                            onClick = {
                                onUpdateSchedule(
                                    if (isStart) scheduleConfig.copy(startMinute = minutePreset)
                                    else scheduleConfig.copy(stopMinute = minutePreset)
                                )
                            }
                        )
                    }
                }
            }
        }

        SettingsRowDivider()

        Text(
            text = stringResource(R.string.sleep_timer_working_days_label),
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = TextMuted
        )

        val dayModes = listOf(
            ScheduleDaysMode.EVERY_DAY to stringResource(R.string.schedule_mode_every_day),
            ScheduleDaysMode.WEEKDAYS to stringResource(R.string.schedule_mode_weekdays),
            ScheduleDaysMode.WEEKENDS to stringResource(R.string.schedule_mode_weekends),
            ScheduleDaysMode.CUSTOM to stringResource(R.string.schedule_mode_custom)
        )
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            dayModes.chunked(2).forEach { rowModes ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    rowModes.forEach { (mode, title) ->
                        SettingsOptionChip(
                            label = title,
                            selected = scheduleConfig.daysMode == mode,
                            accentColor = accentColor,
                            modifier = Modifier.weight(1f),
                            onClick = { onUpdateSchedule(scheduleConfig.copy(daysMode = mode)) }
                        )
                    }
                    if (rowModes.size == 1) Spacer(modifier = Modifier.weight(1f))
                }
            }
        }

        AnimatedVisibility(
            visible = scheduleConfig.daysMode == ScheduleDaysMode.CUSTOM,
            enter = if (animationsDisabled) EnterTransition.None else expandVertically(
                tween(200, easing = FastOutSlowInEasing)
            ) + fadeIn(tween(160)),
            exit = if (animationsDisabled) ExitTransition.None else shrinkVertically(
                tween(160, easing = FastOutSlowInEasing)
            ) + fadeOut(tween(120))
        ) {
            val dayNames = listOf(
                Calendar.MONDAY to stringResource(R.string.day_mon_short),
                Calendar.TUESDAY to stringResource(R.string.day_tue_short),
                Calendar.WEDNESDAY to stringResource(R.string.day_wed_short),
                Calendar.THURSDAY to stringResource(R.string.day_thu_short),
                Calendar.FRIDAY to stringResource(R.string.day_fri_short),
                Calendar.SATURDAY to stringResource(R.string.day_sat_short),
                Calendar.SUNDAY to stringResource(R.string.day_sun_short)
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                dayNames.forEach { (calDay, label) ->
                    val isDaySelected = calDay in scheduleConfig.customDays
                    val border by animateColorAsState(
                        targetValue = if (isDaySelected) accentColor else AmoledBorder,
                        animationSpec = tween(if (animationsDisabled) 0 else 160),
                        label = "dayBorder_$calDay"
                    )
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(if (isDaySelected) accentColor.copy(alpha = 0.12f) else Color.Transparent)
                            .border(1.dp, border, CircleShape)
                            .springPress(onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val updatedDays = scheduleConfig.customDays.toMutableSet()
                                if (isDaySelected) {
                                    if (updatedDays.size > 1) updatedDays.remove(calDay)
                                } else {
                                    updatedDays.add(calDay)
                                }
                                onUpdateSchedule(scheduleConfig.copy(customDays = updatedDays))
                            }),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            fontWeight = if (isDaySelected) FontWeight.Bold else FontWeight.Medium,
                            color = if (isDaySelected) accentColor else TextMuted,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScheduleTimeTile(
    label: String,
    timeText: String,
    isSelected: Boolean,
    accentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val animationsDisabled by MirrlyApplication.instance.prefsManager.animationsDisabledFlow.collectAsState()
    val border by animateColorAsState(
        targetValue = if (isSelected) accentColor else AmoledBorder,
        animationSpec = tween(if (animationsDisabled) 0 else 160),
        label = "timeTileBorder"
    )
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (isSelected) accentColor.copy(alpha = 0.08f) else Color.Transparent)
            .border(1.dp, border, RoundedCornerShape(10.dp))
            .springPress(onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            })
            .padding(vertical = 8.dp, horizontal = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.6.sp,
                color = if (isSelected) accentColor else TextMuted,
                maxLines = 1,
                softWrap = false
            )
            Text(
                text = timeText,
                fontSize = 18.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = accentColor
            )
        }
    }
}

@Composable
private fun ScheduleNumberStepper(
    caption: String,
    valueText: String,
    accentColor: Color,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = caption,
            fontSize = 9.5.sp,
            fontWeight = FontWeight.Bold,
            color = TextMuted,
            letterSpacing = 0.6.sp
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SettingsMiniStepperButton(label = "−", onClick = onDecrement)
            Text(
                text = valueText,
                fontSize = 17.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                color = accentColor
            )
            SettingsMiniStepperButton(label = "+", onClick = onIncrement)
        }
    }
}

@Composable
private fun formatTimerCompactDuration(totalMinutes: Int): String {
    val hours = totalMinutes / 60
    val mins = totalMinutes % 60
    return when {
        hours > 0 && mins > 0 -> {
            "${stringResource(R.string.settings_timer_hour_short_fmt, hours)} ${
                stringResource(R.string.settings_timer_min_short_fmt, mins)
            }"
        }
        hours > 0 -> stringResource(R.string.settings_timer_hour_short_fmt, hours)
        else -> stringResource(R.string.settings_timer_min_short_fmt, mins)
    }
}

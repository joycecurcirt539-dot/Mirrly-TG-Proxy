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

package com.mirrly.tgproxy.core

enum class QoSThrottleLevel(val maxPoolSize: Int, val maxBufferSizeBytes: Int, val description: String) {
    NONE(4, 1048576, "Полная производительность"),
    MODERATE(2, 262144, "Ограничение Balanced (умеренный нагрев / высокий расход)"),
    SEVERE(1, 131072, "Энергосбережение Eco (сильный нагрев / экстремальный расход)")
}

data class DeviceThermalState(
    val batteryPercent: Int = 100,
    val isCharging: Boolean = false,
    val isPowerSaveMode: Boolean = false,
    val thermalStatus: Int = 0, // 0 = THERMAL_STATUS_NONE
    val tempTenthsC: Int = 0, // e.g. 395 = 39.5 C
    val currentNowMa: Int = 0, // positive discharge magnitude in mA on battery
    val heatRateTenthsPerMin: Int = 0 // tenths C per minute from sliding window
)

private data class ThermalPowerSample(
    val timestampMs: Long,
    val tempTenthsC: Int,
    val currentNowMa: Int,
    val isCharging: Boolean
)

class BatteryThermalQoSEngine(
    isEnabled: Boolean = false,
    private val onThrottleLevelChanged: ((QoSThrottleLevel) -> Unit)? = null
) {
    constructor(onThrottleLevelChanged: ((QoSThrottleLevel) -> Unit)?) : this(false, onThrottleLevelChanged)

    @Volatile
    var isEnabled: Boolean = isEnabled
        private set

    @Volatile
    var currentState: DeviceThermalState = DeviceThermalState()
        private set

    @Volatile
    var currentThrottleLevel: QoSThrottleLevel = QoSThrottleLevel.NONE
        private set

    @Volatile
    var lastHeatRateTenthsPerMin: Int = 0
        private set

    private val sampleLock = Any()
    private val samples = ArrayDeque<ThermalPowerSample>()
    private var coolDownSinceMs: Long = 0L

    val maxAllowedPoolSize: Int
        get() = currentThrottleLevel.maxPoolSize

    val maxAllowedBufferSizeBytes: Int
        get() = currentThrottleLevel.maxBufferSizeBytes

    fun setEnabled(enabled: Boolean) {
        if (isEnabled != enabled) {
            isEnabled = enabled
            synchronized(sampleLock) {
                coolDownSinceMs = 0L
            }
            val newLevel = evaluateThrottleLevel(currentState, isEnabled)
            if (newLevel != currentThrottleLevel) {
                val oldLevel = currentThrottleLevel
                currentThrottleLevel = newLevel
                AppLogger.i(
                    "QoS",
                    "Переключение активности QoS ($enabled): ${oldLevel.name} -> ${newLevel.name} (${newLevel.description})"
                )
                onThrottleLevelChanged?.invoke(newLevel)
            }
        }
    }

    fun updateState(
        batteryPercent: Int,
        isCharging: Boolean,
        isPowerSaveMode: Boolean,
        thermalStatus: Int,
        tempTenthsC: Int = 0,
        currentNowMa: Int = 0,
        nowMs: Long = System.currentTimeMillis()
    ) {
        val computedSlope: Int
        val smoothedCurrentMa: Int
        synchronized(sampleLock) {
            if (tempTenthsC > 0 || currentNowMa != 0) {
                samples.addLast(
                    ThermalPowerSample(
                        timestampMs = nowMs,
                        tempTenthsC = tempTenthsC,
                        currentNowMa = currentNowMa.coerceAtLeast(0),
                        isCharging = isCharging
                    )
                )
            }
            while (samples.isNotEmpty() && nowMs - samples.first().timestampMs > WINDOW_DURATION_MS) {
                samples.removeFirst()
            }
            while (samples.size > MAX_SAMPLES) {
                samples.removeFirst()
            }

            computedSlope = computeSlopeLocked()
            smoothedCurrentMa = computeAvgDischargeMaLocked(currentNowMa)
            lastHeatRateTenthsPerMin = computedSlope
        }

        val newState = DeviceThermalState(
            batteryPercent = batteryPercent.coerceIn(0, 100),
            isCharging = isCharging,
            isPowerSaveMode = isPowerSaveMode,
            thermalStatus = thermalStatus,
            tempTenthsC = tempTenthsC,
            currentNowMa = smoothedCurrentMa,
            heatRateTenthsPerMin = computedSlope
        )
        currentState = newState

        val rawTarget = evaluateThrottleLevel(newState, isEnabled)
        val effectiveTarget = applyHysteresis(rawTarget, nowMs)
        if (effectiveTarget != currentThrottleLevel) {
            val oldLevel = currentThrottleLevel
            currentThrottleLevel = effectiveTarget
            AppLogger.i(
                "QoS",
                "Изменение уровня троттлинга QoS: ${oldLevel.name} -> ${effectiveTarget.name} " +
                    "(T=${tempTenthsC / 10.0}C, dT=${computedSlope / 10.0}C/min, I=${smoothedCurrentMa}mA, th=$thermalStatus)"
            )
            onThrottleLevelChanged?.invoke(effectiveTarget)
        }
    }

    private fun computeSlopeLocked(): Int {
        val valid = samples.filter { it.tempTenthsC > 0 }
        if (valid.size < 2) return 0
        val oldest = valid.first()
        val newest = valid.last()
        val elapsedMs = newest.timestampMs - oldest.timestampMs
        if (elapsedMs < MIN_SLOPE_ELAPSED_MS) return 0
        val deltaTenths = newest.tempTenthsC - oldest.tempTenthsC
        return ((deltaTenths * 60_000L) / elapsedMs).toInt().coerceIn(-500, 500)
    }

    private fun computeAvgDischargeMaLocked(fallbackMa: Int): Int {
        val unplugged = samples.filter { !it.isCharging && it.currentNowMa > 0 }
        if (unplugged.size >= 2) {
            val sum = unplugged.sumOf { it.currentNowMa.toLong() }
            return (sum / unplugged.size).toInt()
        }
        return fallbackMa.coerceAtLeast(0)
    }

    private fun applyHysteresis(rawTarget: QoSThrottleLevel, nowMs: Long): QoSThrottleLevel {
        val current = currentThrottleLevel
        if (rawTarget.ordinal >= current.ordinal) {
            synchronized(sampleLock) { coolDownSinceMs = 0L }
            return rawTarget
        }
        // De-escalation requires sustained cooldown inside hysteresis window
        synchronized(sampleLock) {
            if (coolDownSinceMs == 0L) {
                coolDownSinceMs = nowMs
                return current
            }
            if (nowMs - coolDownSinceMs >= COOLDOWN_HYSTERESIS_MS) {
                coolDownSinceMs = 0L
                return rawTarget
            }
            return current
        }
    }

    companion object {
        const val THERMAL_STATUS_NONE = 0
        const val THERMAL_STATUS_LIGHT = 1
        const val THERMAL_STATUS_MODERATE = 2
        const val THERMAL_STATUS_SEVERE = 3
        const val THERMAL_STATUS_CRITICAL = 4
        const val THERMAL_STATUS_EMERGENCY = 5
        const val THERMAL_STATUS_SHUTDOWN = 6

        const val WINDOW_DURATION_MS = 60_000L
        const val MIN_SLOPE_ELAPSED_MS = 15_000L
        const val COOLDOWN_HYSTERESIS_MS = 60_000L
        private const val MAX_SAMPLES = 24

        fun evaluateThrottleLevel(state: DeviceThermalState, isEnabled: Boolean = true): QoSThrottleLevel {
            if (!isEnabled) {
                if (state.thermalStatus >= THERMAL_STATUS_CRITICAL || state.tempTenthsC >= 440) {
                    return QoSThrottleLevel.SEVERE
                }
                return QoSThrottleLevel.NONE
            }

            // 1. Strong overheating, extreme battery drain, or OS power save
            if (state.thermalStatus >= THERMAL_STATUS_SEVERE ||
                state.tempTenthsC >= 420 ||
                (state.heatRateTenthsPerMin >= 25 && state.tempTenthsC >= 380) ||
                state.isPowerSaveMode ||
                (!state.isCharging && (state.batteryPercent <= 10 || state.currentNowMa >= 1400))
            ) {
                return QoSThrottleLevel.SEVERE
            }

            // 2. Moderate heat, rapid temp rise slope, or elevated battery discharge
            if (state.thermalStatus >= THERMAL_STATUS_MODERATE ||
                state.tempTenthsC >= 390 ||
                (state.heatRateTenthsPerMin >= 12 && state.tempTenthsC >= 360) ||
                (!state.isCharging && (state.batteryPercent <= 20 || state.currentNowMa >= 900))
            ) {
                return QoSThrottleLevel.MODERATE
            }

            // 3. Normal cool operation
            return QoSThrottleLevel.NONE
        }
    }
}

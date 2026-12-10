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

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class BatteryThermalQoSTest {

    @Test
    fun testNormalStateReturnsNoThrottle() {
        val state = DeviceThermalState(
            batteryPercent = 85,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.NONE, level)
        assertEquals(4, level.maxPoolSize)
        assertEquals(1048576, level.maxBufferSizeBytes)
    }

    @Test
    fun testPowerSaveModeEnforcesSevereThrottle() {
        val state = DeviceThermalState(
            batteryPercent = 50,
            isCharging = false,
            isPowerSaveMode = true,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.SEVERE, level)
        assertEquals(1, level.maxPoolSize)
        assertEquals(131072, level.maxBufferSizeBytes)
    }

    @Test
    fun testThermalSevereEnforcesSevereThrottle() {
        val state = DeviceThermalState(
            batteryPercent = 90,
            isCharging = true,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_SEVERE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.SEVERE, level)
        assertEquals(1, level.maxPoolSize)
    }

    @Test
    fun testLowBatteryUnpluggedEnforcesModerateThrottle() {
        val state = DeviceThermalState(
            batteryPercent = 18,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.MODERATE, level)
        assertEquals(2, level.maxPoolSize)
        assertEquals(262144, level.maxBufferSizeBytes)
    }

    @Test
    fun testLowBatteryPluggedInAllowsFullSpeed() {
        val state = DeviceThermalState(
            batteryPercent = 15,
            isCharging = true, // Phone is charging
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.NONE, level, "Charging should allow full performance even at low battery")
    }

    @Test
    fun testCriticalBatteryUnpluggedEnforcesSevereThrottle() {
        val state = DeviceThermalState(
            batteryPercent = 8,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state)
        assertEquals(QoSThrottleLevel.SEVERE, level)
    }

    @Test
    fun testDisabledQoSAllowsFullSpeedEvenInPowerSaveAndLowBattery() {
        val state = DeviceThermalState(
            batteryPercent = 5,
            isCharging = false,
            isPowerSaveMode = true,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_MODERATE
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state, isEnabled = false)
        assertEquals(QoSThrottleLevel.NONE, level, "Disabled QoS must allow full performance without power save restrictions")
        assertEquals(4, level.maxPoolSize)
        assertEquals(1048576, level.maxBufferSizeBytes)
    }

    @Test
    fun testDisabledQoSStillProtectsHardwareAtCriticalThermal() {
        val state = DeviceThermalState(
            batteryPercent = 90,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_CRITICAL
        )
        val level = BatteryThermalQoSEngine.evaluateThrottleLevel(state, isEnabled = false)
        assertEquals(QoSThrottleLevel.SEVERE, level, "Critical thermal status must protect hardware even if QoS is disabled")
    }

    @Test
    fun testDynamicSetEnabledUpdatesThrottleLevel() {
        var notifiedLevel: QoSThrottleLevel? = null
        val engine = BatteryThermalQoSEngine(isEnabled = true) { newLevel ->
            notifiedLevel = newLevel
        }

        engine.updateState(
            batteryPercent = 5,
            isCharging = false,
            isPowerSaveMode = true,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        assertEquals(QoSThrottleLevel.SEVERE, engine.currentThrottleLevel)
        assertEquals(1, engine.maxAllowedPoolSize)

        // User turns off QoS throttling ("пофиг на телефон, пусть работает на максимум")
        engine.setEnabled(false)
        assertEquals(QoSThrottleLevel.NONE, engine.currentThrottleLevel)
        assertEquals(4, engine.maxAllowedPoolSize)
        assertEquals(1048576, engine.maxAllowedBufferSizeBytes)
        assertEquals(QoSThrottleLevel.NONE, notifiedLevel)

        // User re-enables QoS throttling
        engine.setEnabled(true)
        assertEquals(QoSThrottleLevel.SEVERE, engine.currentThrottleLevel)
        assertEquals(1, engine.maxAllowedPoolSize)
        assertEquals(QoSThrottleLevel.SEVERE, notifiedLevel)
    }

    @Test
    fun testDefaultEngineHasQoSDisabled() {
        val engine = BatteryThermalQoSEngine()
        org.junit.jupiter.api.Assertions.assertFalse(engine.isEnabled)
        assertEquals(QoSThrottleLevel.NONE, engine.currentThrottleLevel)
        engine.updateState(
            batteryPercent = 5,
            isCharging = false,
            isPowerSaveMode = true,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE
        )
        assertEquals(QoSThrottleLevel.NONE, engine.currentThrottleLevel)
    }

    @Test
    fun testTimedTemperatureSlopeAndBatteryCurrentTriggerQoSWithHysteresis() {
        val engine = BatteryThermalQoSEngine(isEnabled = true)
        engine.updateState(
            batteryPercent = 80,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 360,
            currentNowMa = 420,
            nowMs = 1_000L
        )
        assertEquals(QoSThrottleLevel.NONE, engine.currentThrottleLevel)

        // +2.0C rise over 30s (+4.0C/min) while at 38.0C -> triggers SEVERE immediately
        engine.updateState(
            batteryPercent = 79,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 380,
            currentNowMa = 750,
            nowMs = 31_000L
        )
        assertEquals(QoSThrottleLevel.SEVERE, engine.currentThrottleLevel)

        // Cooling down at 50s (< 60s hysteresis) must stay throttled
        engine.updateState(
            batteryPercent = 78,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 340,
            currentNowMa = 350,
            nowMs = 50_000L
        )
        assertEquals(QoSThrottleLevel.SEVERE, engine.currentThrottleLevel)

        // After >= 60s sustained cool window, hysteresis allows de-escalation
        engine.updateState(
            batteryPercent = 77,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 335,
            currentNowMa = 350,
            nowMs = 115_000L
        )
        assertEquals(QoSThrottleLevel.NONE, engine.currentThrottleLevel)

        // High battery discharge (> 900 mA avg) while unplugged triggers MODERATE when sustained across samples
        engine.updateState(
            batteryPercent = 76,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 335,
            currentNowMa = 1250,
            nowMs = 135_000L
        )
        engine.updateState(
            batteryPercent = 75,
            isCharging = false,
            isPowerSaveMode = false,
            thermalStatus = BatteryThermalQoSEngine.THERMAL_STATUS_NONE,
            tempTenthsC = 335,
            currentNowMa = 1250,
            nowMs = 155_000L
        )
        assertEquals(QoSThrottleLevel.MODERATE, engine.currentThrottleLevel)
    }
}

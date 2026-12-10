/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.service

import com.mirrly.tgproxy.util.LocaleHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsLanguageDefaultTest {

    @Test
    fun testIsPersianLanguageDetection() {
        assertTrue(LocaleHelper.isPersianLanguage("fa", systemLanguage = "en"))
        assertTrue(LocaleHelper.isPersianLanguage("fa-IR", systemLanguage = "ru"))
        assertTrue(LocaleHelper.isPersianLanguage("fa_IR", systemLanguage = "en"))
        assertTrue(LocaleHelper.isPersianLanguage("system", systemLanguage = "fa"))
        assertTrue(LocaleHelper.isPersianLanguage("", systemLanguage = "fa"))

        assertFalse(LocaleHelper.isPersianLanguage("ru", systemLanguage = "fa"))
        assertFalse(LocaleHelper.isPersianLanguage("en", systemLanguage = "fa"))
        assertFalse(LocaleHelper.isPersianLanguage("system", systemLanguage = "ru"))
        assertFalse(LocaleHelper.isPersianLanguage("system", systemLanguage = "en"))
    }

    @Test
    fun testFreshInstallDefaultsTlsDisabledAcrossLanguages() {
        val faFresh = PreferencesManager.resolveTlsStartupState(
            langCode = "system",
            systemLanguage = "fa",
            hasStoredTlsValue = false,
            storedTlsValue = false,
            v1MigrationDone = false,
            faMigrationDone = false,
            hasUserOverride = false,
            v2AllTlsMigrationDone = false,
            v3AllDisabledMigrationDone = false
        )
        assertFalse(faFresh.isTlsEnabled)
        assertTrue(faFresh.shouldPersistTls)
        assertTrue(faFresh.markV1Migrated)
        assertTrue(faFresh.markFaDefaultMigrated)
        assertTrue(faFresh.markV2AllTlsMigrated)
        assertTrue(faFresh.markV3AllDisabledMigrated)
        assertFalse(faFresh.markUserOverride)

        val ruFresh = PreferencesManager.resolveTlsStartupState(
            langCode = "system",
            systemLanguage = "ru",
            hasStoredTlsValue = false,
            storedTlsValue = false,
            v1MigrationDone = false,
            faMigrationDone = false,
            hasUserOverride = false,
            v2AllTlsMigrationDone = false,
            v3AllDisabledMigrationDone = false
        )
        assertFalse(ruFresh.isTlsEnabled)
        assertTrue(ruFresh.shouldPersistTls)
        assertTrue(ruFresh.markV1Migrated)
        assertTrue(ruFresh.markFaDefaultMigrated)
        assertTrue(ruFresh.markV2AllTlsMigrated)
        assertTrue(ruFresh.markV3AllDisabledMigrated)
    }

    @Test
    fun testUpgradeFromV2ForceDisablesTlsEvenWithManualUserOverride() {
        val existingAutoOnUser = PreferencesManager.resolveTlsStartupState(
            langCode = "ru",
            systemLanguage = "ru",
            hasStoredTlsValue = true,
            storedTlsValue = true,
            v1MigrationDone = true,
            faMigrationDone = true,
            hasUserOverride = false,
            v2AllTlsMigrationDone = true,
            v3AllDisabledMigrationDone = false
        )
        assertFalse(existingAutoOnUser.isTlsEnabled)
        assertTrue(existingAutoOnUser.shouldPersistTls)
        assertTrue(existingAutoOnUser.markV3AllDisabledMigrated)
        assertFalse(existingAutoOnUser.clearUserOverride)

        val existingManualOnUser = PreferencesManager.resolveTlsStartupState(
            langCode = "ru",
            systemLanguage = "ru",
            hasStoredTlsValue = true,
            storedTlsValue = true,
            v1MigrationDone = true,
            faMigrationDone = true,
            hasUserOverride = true,
            v2AllTlsMigrationDone = true,
            v3AllDisabledMigrationDone = false
        )
        assertFalse(existingManualOnUser.isTlsEnabled)
        assertTrue(existingManualOnUser.shouldPersistTls)
        assertTrue(existingManualOnUser.markV3AllDisabledMigrated)
        assertTrue(existingManualOnUser.clearUserOverride)
    }

    @Test
    fun testManualEnablePersistsAfterV3MigrationAlreadyApplied() {
        val state = PreferencesManager.resolveTlsStartupState(
            langCode = "ru",
            systemLanguage = "ru",
            hasStoredTlsValue = true,
            storedTlsValue = true,
            v1MigrationDone = true,
            faMigrationDone = true,
            hasUserOverride = true,
            v2AllTlsMigrationDone = true,
            v3AllDisabledMigrationDone = true
        )
        assertTrue(state.isTlsEnabled)
        assertFalse(state.shouldPersistTls)
        assertFalse(state.markV3AllDisabledMigrated)
    }

    @Test
    fun testLanguageChangePreservesTlsStateWithoutAutoEnablingForPersian() {
        val toFa = PreferencesManager.resolveTlsOnLanguageChange(
            previousLangCode = "ru",
            newLangCode = "fa",
            systemLanguage = "ru",
            currentTlsEnabled = false,
            hasUserOverride = false
        )
        assertFalse(toFa.shouldUpdateTls)
        assertFalse(toFa.newTlsEnabled)
        assertFalse(toFa.clearUserOverride)

        val faBackToRuWithManualOn = PreferencesManager.resolveTlsOnLanguageChange(
            previousLangCode = "fa",
            newLangCode = "ru",
            systemLanguage = "ru",
            currentTlsEnabled = true,
            hasUserOverride = true
        )
        assertFalse(faBackToRuWithManualOn.shouldUpdateTls)
        assertTrue(faBackToRuWithManualOn.newTlsEnabled)

        val faToSystemOnPersianPhone = PreferencesManager.resolveTlsOnLanguageChange(
            previousLangCode = "fa",
            newLangCode = "system",
            systemLanguage = "fa",
            currentTlsEnabled = false,
            hasUserOverride = true
        )
        assertFalse(faToSystemOnPersianPhone.shouldUpdateTls)
        assertEquals(false, faToSystemOnPersianPhone.newTlsEnabled)
    }
}

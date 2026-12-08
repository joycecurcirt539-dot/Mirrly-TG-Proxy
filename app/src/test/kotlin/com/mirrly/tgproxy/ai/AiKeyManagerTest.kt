/*
 * Mirrly TG Proxy - Native MTProto & Cloudflare WebSocket Proxy for Android
 * Copyright (C) 2026 R1Xern (Mirrly Dev)
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 */

package com.mirrly.tgproxy.ai

import android.content.SharedPreferences
import com.mirrly.tgproxy.core.WarpKeystoreEncryption
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiKeyManagerTest {

    @Test
    fun saveAndReadUsesEncryptedPrefixAndClearsLegacyFallback() {
        val primary = InMemorySharedPreferences()
        val legacy = InMemorySharedPreferences()
        val syntheticKey = listOf("gk", "unit", "test", "987654").joinToString("-")

        legacy.edit().putString("gemini_api_key_v1", "enc:v1:stale").apply()

        AiKeyManager.saveKeyToPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "gemini_api_key_v1",
            apiKey = "  $syntheticKey  ",
            encryptFn = WarpKeystoreEncryption::encrypt
        )

        val stored = primary.getString("gemini_api_key_v1", null)!!
        assertTrue(stored.startsWith("enc:v1:"))
        assertFalse(stored.contains(syntheticKey))
        assertNull(legacy.getString("gemini_api_key_v1", null))

        val loaded = AiKeyManager.readKeyFromPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "gemini_api_key_v1",
            decryptFn = WarpKeystoreEncryption::decrypt,
            encryptFn = WarpKeystoreEncryption::encrypt
        )
        assertEquals(syntheticKey, loaded)
    }

    @Test
    fun migratesLegacyFallbackCipherToPrimaryPrefs() {
        val primary = InMemorySharedPreferences()
        val legacy = InMemorySharedPreferences()
        val syntheticOrKey = listOf("or", "unit", "legacy", "12345").joinToString("-")

        legacy.edit()
            .putString("openrouter_api_key_v1", WarpKeystoreEncryption.encrypt(syntheticOrKey))
            .apply()

        val loaded = AiKeyManager.readKeyFromPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "openrouter_api_key_v1",
            decryptFn = WarpKeystoreEncryption::decrypt,
            encryptFn = WarpKeystoreEncryption::encrypt
        )

        assertEquals(syntheticOrKey, loaded)
        assertTrue((primary.getString("openrouter_api_key_v1", null) ?: "").startsWith("enc:v1:"))
        assertNull(legacy.getString("openrouter_api_key_v1", null))
    }

    @Test
    fun failedDecryptionDoesNotLeakRawCiphertext() {
        val primary = InMemorySharedPreferences()
        val legacy = InMemorySharedPreferences()

        primary.edit().putString("gemini_api_key_v1", "enc:v1:corruptedPayloadBase64==").apply()

        val loaded = AiKeyManager.readKeyFromPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "gemini_api_key_v1",
            decryptFn = WarpKeystoreEncryption::decrypt,
            encryptFn = WarpKeystoreEncryption::encrypt
        )

        assertEquals("", loaded)
    }

    @Test
    fun unencryptedStoredValueAndBlankSaveAreRejectedAndCleared() {
        val primary = InMemorySharedPreferences()
        val legacy = InMemorySharedPreferences()
        val unencrypted = listOf("plain", "text", "secret").joinToString("-")

        primary.edit().putString("gemini_api_key_v1", unencrypted).apply()
        assertEquals(
            "",
            AiKeyManager.readKeyFromPrefs(
                primaryPrefs = primary,
                legacyFallbackPrefs = legacy,
                keyName = "gemini_api_key_v1",
                decryptFn = WarpKeystoreEncryption::decrypt,
                encryptFn = WarpKeystoreEncryption::encrypt
            )
        )

        AiKeyManager.saveKeyToPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "gemini_api_key_v1",
            apiKey = "raw_key_when_encrypt_broken",
            encryptFn = { it }
        )
        assertEquals(unencrypted, primary.getString("gemini_api_key_v1", null))

        AiKeyManager.saveKeyToPrefs(
            primaryPrefs = primary,
            legacyFallbackPrefs = legacy,
            keyName = "gemini_api_key_v1",
            apiKey = "   ",
            encryptFn = WarpKeystoreEncryption::encrypt
        )
        assertNull(primary.getString("gemini_api_key_v1", null))
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? MutableSet<String>) ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toMutableSet()
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                pending.clear()
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                for ((k, v) in pending) {
                    if (v == null) data.remove(k) else data[k] = v
                }
            }
        }
    }
}

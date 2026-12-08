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

import android.content.Context
import android.content.SharedPreferences
import com.mirrly.tgproxy.core.AppLogger
import com.mirrly.tgproxy.core.WarpKeystoreEncryption

/**
 * Менеджер защищенного хранения API-ключей Google Gemini и OpenRouter.
 * Использует [WarpKeystoreEncryption] (`AES-256-GCM` поверх аппаратного `AndroidKeyStore`)
 * без deprecated-библиотеки `androidx.security:security-crypto`.
 */
object AiKeyManager {

    private const val TAG = "AiKeyManager"
    private const val SECURE_PREFS_FILE = "mirrly_ai_secure_prefs"
    private const val LEGACY_FALLBACK_PREFS_FILE = "mirrly_gemini_fallback_prefs"
    private const val LEGACY_TINK_PREFS_FILE = "mirrly_gemini_encrypted_prefs"
    private const val KEY_GEMINI_API = "gemini_api_key_v1"
    private const val KEY_OPENROUTER_API = "openrouter_api_key_v1"
    private const val ENCRYPTED_PREFIX = "enc:v1:"

    private fun getPrimaryPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(SECURE_PREFS_FILE, Context.MODE_PRIVATE)

    private fun getLegacyFallbackPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(LEGACY_FALLBACK_PREFS_FILE, Context.MODE_PRIVATE)

    /** Сохраняет API-ключ Google Gemini в зашифрованное хранилище. */
    fun saveApiKey(context: Context, apiKey: String) {
        saveKeyToPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            keyName = KEY_GEMINI_API,
            apiKey = apiKey,
            encryptFn = WarpKeystoreEncryption::encrypt
        )
    }

    /** Возвращает сохраненный API-ключ Google Gemini или пустую строку. */
    fun getApiKey(context: Context): String =
        readKeyFromPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            keyName = KEY_GEMINI_API,
            decryptFn = WarpKeystoreEncryption::decrypt,
            encryptFn = WarpKeystoreEncryption::encrypt
        )

    /** Проверяет наличие сохраненного API-ключа Google Gemini. */
    fun hasApiKey(context: Context): Boolean = getApiKey(context).isNotBlank()

    /** Удаляет API-ключ Google Gemini из всех хранилищ. */
    fun clearApiKey(context: Context) {
        clearKeyFromPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            legacyTinkPrefs = runCatching {
                context.getSharedPreferences(LEGACY_TINK_PREFS_FILE, Context.MODE_PRIVATE)
            }.getOrNull(),
            keyName = KEY_GEMINI_API
        )
    }

    /** Сохраняет API-ключ OpenRouter в зашифрованное хранилище. */
    fun saveOpenRouterApiKey(context: Context, apiKey: String) {
        saveKeyToPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            keyName = KEY_OPENROUTER_API,
            apiKey = apiKey,
            encryptFn = WarpKeystoreEncryption::encrypt
        )
    }

    /** Возвращает сохраненный API-ключ OpenRouter или пустую строку. */
    fun getOpenRouterApiKey(context: Context): String =
        readKeyFromPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            keyName = KEY_OPENROUTER_API,
            decryptFn = WarpKeystoreEncryption::decrypt,
            encryptFn = WarpKeystoreEncryption::encrypt
        )

    /** Проверяет наличие сохраненного API-ключа OpenRouter. */
    fun hasOpenRouterApiKey(context: Context): Boolean = getOpenRouterApiKey(context).isNotBlank()

    /** Удаляет API-ключ OpenRouter из всех хранилищ. */
    fun clearOpenRouterApiKey(context: Context) {
        clearKeyFromPrefs(
            primaryPrefs = getPrimaryPrefs(context),
            legacyFallbackPrefs = getLegacyFallbackPrefs(context),
            legacyTinkPrefs = runCatching {
                context.getSharedPreferences(LEGACY_TINK_PREFS_FILE, Context.MODE_PRIVATE)
            }.getOrNull(),
            keyName = KEY_OPENROUTER_API
        )
    }

    internal fun saveKeyToPrefs(
        primaryPrefs: SharedPreferences,
        legacyFallbackPrefs: SharedPreferences,
        keyName: String,
        apiKey: String,
        encryptFn: (String) -> String
    ) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isEmpty()) {
            clearKeyFromPrefs(primaryPrefs, legacyFallbackPrefs, null, keyName)
            return
        }

        try {
            val cipherText = encryptFn(cleanKey)
            // Запрещаем запись открытого текста, если шифрование не вернуло префикс enc:v1:
            if (!cipherText.startsWith(ENCRYPTED_PREFIX)) {
                AppLogger.e(TAG, "Шифрование ключа вернуло неожиданный формат, запись отменена")
                return
            }
            primaryPrefs.edit().putString(keyName, cipherText).apply()
            legacyFallbackPrefs.edit().remove(keyName).apply()
        } catch (e: Exception) {
            AppLogger.e(TAG, "Ошибка шифрования и сохранения API-ключа ($keyName)", e)
        }
    }

    internal fun readKeyFromPrefs(
        primaryPrefs: SharedPreferences,
        legacyFallbackPrefs: SharedPreferences,
        keyName: String,
        decryptFn: (String) -> String,
        encryptFn: (String) -> String
    ): String {
        val primaryCipher = primaryPrefs.getString(keyName, null)
        val decryptedPrimary = decryptStoredCipher(primaryCipher, keyName, decryptFn)
        if (decryptedPrimary.isNotEmpty()) {
            return decryptedPrimary
        }

        val legacyCipher = legacyFallbackPrefs.getString(keyName, null)
        val decryptedLegacy = decryptStoredCipher(legacyCipher, keyName, decryptFn)
        if (decryptedLegacy.isNotEmpty()) {
            runCatching {
                val reEncrypted = encryptFn(decryptedLegacy)
                if (reEncrypted.startsWith(ENCRYPTED_PREFIX)) {
                    primaryPrefs.edit().putString(keyName, reEncrypted).apply()
                    legacyFallbackPrefs.edit().remove(keyName).apply()
                }
            }
            return decryptedLegacy
        }

        return ""
    }

    internal fun clearKeyFromPrefs(
        primaryPrefs: SharedPreferences,
        legacyFallbackPrefs: SharedPreferences,
        legacyTinkPrefs: SharedPreferences?,
        keyName: String
    ) {
        runCatching { primaryPrefs.edit().remove(keyName).apply() }
        runCatching { legacyFallbackPrefs.edit().remove(keyName).apply() }
        runCatching { legacyTinkPrefs?.edit()?.remove(keyName)?.apply() }
    }

    private fun decryptStoredCipher(
        storedValue: String?,
        keyName: String,
        decryptFn: (String) -> String
    ): String {
        if (storedValue.isNullOrBlank()) return ""
        if (!storedValue.startsWith(ENCRYPTED_PREFIX)) {
            AppLogger.w(TAG, "Игнорируется незашифрованное значение для $keyName")
            return ""
        }
        return try {
            val decrypted = decryptFn(storedValue).trim()
            // WarpKeystoreEncryption.decrypt при ошибке возвращает исходный enc:v1:... как fallback
            if (decrypted.startsWith(ENCRYPTED_PREFIX)) {
                AppLogger.w(TAG, "Не удалось расшифровать ключ $keyName")
                ""
            } else {
                decrypted
            }
        } catch (e: Exception) {
            AppLogger.w(TAG, "Ошибка расшифровки ключа $keyName: ${e.message}")
            ""
        }
    }
}

/*
 * Derived from https://github.com/GeorgeXie2333/usque-app (MIT License)
 * Copyright (c) 2026 GeorgeXie2333
 * Adapted with AndroidKeyStore AES-256-GCM encryption for Mirrly TG Proxy.
 */

package com.mirrly.tgproxy.service.masque

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.mirrly.tgproxy.core.AppLogger
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object MasqueIdentityStore {
    private const val TAG = "MasqueIdentityStore"
    private const val KEY_ALIAS = "mirrly_masque_identity_v1"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val CIPHER_TRANSFORM = "AES/GCM/NoPadding"
    private const val FILE_NAME = "masque_identity_v1.enc"
    private const val GCM_TAG_BITS = 128

    private val lock = Any()

    private fun storeFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    fun hasIdentity(context: Context): Boolean = synchronized(lock) {
        val file = storeFile(context)
        file.exists() && file.length() > 16
    }

    fun saveIdentityJson(context: Context, identityJson: String): Boolean =
        saveIdentityBytes(context, identityJson.toByteArray(StandardCharsets.UTF_8))

    fun saveIdentityBytes(context: Context, rawBytes: ByteArray): Boolean = synchronized(lock) {
        if (rawBytes.isEmpty()) return false
        return try {
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
            val encrypted = cipher.doFinal(rawBytes)

            val payload = ByteArrayOutputStream().use { baos ->
                DataOutputStream(baos).use { dos ->
                    dos.writeInt(iv.size)
                    dos.write(iv)
                    dos.writeInt(encrypted.size)
                    dos.write(encrypted)
                }
                baos.toByteArray()
            }

            val target = storeFile(context)
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, "${FILE_NAME}.tmp")
            tmp.writeBytes(payload)
            if (target.exists() && !target.delete()) {
                target.writeBytes(payload)
                tmp.delete()
            } else if (!tmp.renameTo(target)) {
                target.writeBytes(payload)
                tmp.delete()
            }
            true
        } catch (t: Throwable) {
            AppLogger.e(TAG, "Failed to persist MASQUE identity: ${t.message}")
            false
        }
    }

    fun loadIdentityJson(context: Context): String? = synchronized(lock) {
        val file = storeFile(context)
        if (!file.exists()) return null
        return try {
            val raw = file.readBytes()
            val (iv, encrypted) = DataInputStream(raw.inputStream()).use { dis ->
                val ivLen = dis.readInt()
                if (ivLen !in 12..32) return null
                val ivBytes = ByteArray(ivLen)
                dis.readFully(ivBytes)
                val encLen = dis.readInt()
                if (encLen <= 0 || encLen > 256 * 1024) return null
                val encBytes = ByteArray(encLen)
                dis.readFully(encBytes)
                ivBytes to encBytes
            }
            val secretKey = getOrCreateSecretKey()
            val cipher = Cipher.getInstance(CIPHER_TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(encrypted), StandardCharsets.UTF_8)
        } catch (t: Throwable) {
            AppLogger.e(TAG, "Failed to load MASQUE identity: ${t.message}")
            null
        }
    }

    fun clearIdentity(context: Context): Boolean = synchronized(lock) {
        val file = storeFile(context)
        val tmp = File(context.noBackupFilesDir, "${FILE_NAME}.tmp")
        tmp.delete()
        !file.exists() || file.delete()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        keyGen.init(spec)
        return keyGen.generateKey()
    }
}

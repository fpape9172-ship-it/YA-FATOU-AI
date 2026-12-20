package com.example.core

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val KEY_PREFS_NAME = "yafatou_gemini_key_prefs"
private const val PREF_ENCRYPTED_KEY = "enc_personal_gemini_key"
private const val PREF_KEY_HINT = "personal_gemini_key_hint"
private const val ANDROID_KEYSTORE_PROVIDER = "AndroidKeyStore"
private const val KEYSTORE_ALIAS = "yafatou_gemini_api_key_v1"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val GCM_IV_LENGTH = 12
private const val GCM_TAG_BITS = 128

private val GEMINI_KEY_REGEX = Regex("^AIza[0-9A-Za-z_-]{30,}$")

interface LocalKeyCipher {
    fun encrypt(plainBytes: ByteArray): ByteArray
    fun decrypt(payload: ByteArray): ByteArray
}

object AndroidKeyStoreCipher : LocalKeyCipher {
    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE_PROVIDER).apply { load(null) }
        val existing = keyStore.getKey(KEYSTORE_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEYSTORE_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    override fun encrypt(plainBytes: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plainBytes)
        return ByteArray(iv.size + ciphertext.size).apply {
            System.arraycopy(iv, 0, this, 0, iv.size)
            System.arraycopy(ciphertext, 0, this, iv.size, ciphertext.size)
        }
    }

    override fun decrypt(payload: ByteArray): ByteArray {
        require(payload.size > GCM_IV_LENGTH) { "Données chiffrées invalides." }
        val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(ciphertext)
    }
}

object GeminiKeyStore {
    @Volatile
    internal var cipherProvider: LocalKeyCipher = AndroidKeyStoreCipher

    fun isValidGeminiApiKeyFormat(raw: String?): Boolean {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.isEmpty()) return false
        val lower = cleaned.lowercase()
        if ("placeholder" in lower || "your_api_key" in lower || "remplacez" in lower) return false
        return GEMINI_KEY_REGEX.matches(cleaned)
    }

    fun maskApiKey(raw: String?): String {
        val cleaned = raw?.trim().orEmpty()
        if (cleaned.length < 10) return "••••"
        return "${cleaned.take(4)}••••${cleaned.takeLast(4)}"
    }

    fun savePersonalApiKey(context: Context, rawKey: String): Result<String> {
        val cleaned = rawKey.trim()
        if (!isValidGeminiApiKeyFormat(cleaned)) {
            return Result.failure(
                IllegalArgumentException(
                    "Format de clé invalide. Collez votre clé Gemini complète créée sur Google AI Studio (commençant par « AIza », sans espaces)."
                )
            )
        }
        return try {
            val encrypted = cipherProvider.encrypt(cleaned.toByteArray(Charsets.UTF_8))
            val encoded = Base64.encodeToString(encrypted, Base64.NO_WRAP)
            val hint = maskApiKey(cleaned)
            val prefs = context.applicationContext.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
            val committed = prefs.edit()
                .putString(PREF_ENCRYPTED_KEY, encoded)
                .putString(PREF_KEY_HINT, hint)
                .commit()
            if (!committed) {
                return Result.failure(IllegalStateException("Impossible d'enregistrer la clé chiffrée sur l'appareil."))
            }
            GeminiRuntimeState.updateKeyPresence(hasKey = true, maskedHint = hint)
            Result.success(hint)
        } catch (e: Exception) {
            Result.failure(
                IllegalStateException(
                    "Chiffrement local impossible via Android Keystore (${e.javaClass.simpleName}). Réessayez ou redémarrez l'appareil."
                )
            )
        }
    }

    fun loadPersonalApiKey(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
        val encoded = prefs.getString(PREF_ENCRYPTED_KEY, null)?.takeIf { it.isNotBlank() } ?: return ""
        return try {
            val payload = Base64.decode(encoded, Base64.NO_WRAP)
            val plain = cipherProvider.decrypt(payload)
            String(plain, Charsets.UTF_8).trim()
        } catch (_: Exception) {
            ""
        }
    }

    fun getMaskedHint(context: Context): String {
        val prefs = context.applicationContext.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getString(PREF_KEY_HINT, null).orEmpty()
    }

    fun hasPersonalApiKey(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getString(PREF_ENCRYPTED_KEY, null).isNullOrBlank()
    }

    fun clearPersonalApiKey(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(KEY_PREFS_NAME, Context.MODE_PRIVATE)
        val ok = prefs.edit()
            .remove(PREF_ENCRYPTED_KEY)
            .remove(PREF_KEY_HINT)
            .commit()
        if (ok) {
            GeminiRuntimeState.updateKeyPresence(hasKey = false, maskedHint = "")
        }
        return ok
    }

    fun refreshRuntimeState(context: Context) {
        val hasKey = hasPersonalApiKey(context)
        val hint = if (hasKey) getMaskedHint(context) else ""
        GeminiRuntimeState.updateKeyPresence(hasKey = hasKey, maskedHint = hint)
    }
}

package com.example.core

import android.content.Context
import android.content.Intent
import android.util.Log
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.security.MessageDigest

private const val TAG = "AppCheckInit"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"
private val INSTALL_LOCK = Any()

internal fun installVariantAppCheckProvider(context: Context, intent: Intent?) {
    synchronized(INSTALL_LOCK) {
        val current = AppCheckDiagnosticState.getSnapshot()
        if (!current.isDebugBuild && current.initialized && current.recaptchaKeyPresent) {
            Log.d(TAG, "RecaptchaAppCheckProviderFactory already initialized for ${context.packageName}; preserving cached client.")
            return
        }
        installReleaseRecaptchaProviderLocked(context)
    }
}

private fun installReleaseRecaptchaProviderLocked(context: Context) {
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId != 0) {
        val siteKey = context.getString(resId).trim()
        val isPlaceholder = siteKey.equals("recaptcha-site-key-pending-publish", ignoreCase = true) ||
            siteKey.startsWith("YOUR_", ignoreCase = true) ||
            siteKey.contains("placeholder", ignoreCase = true)
        if (siteKey.isNotBlank() && !isPlaceholder) {
            FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                RecaptchaAppCheckProviderFactory.getInstance(siteKey)
            )
            val opts = runCatching { com.google.firebase.FirebaseApp.getInstance().options }.getOrNull()
            val keySha256Prefix = runCatching {
                MessageDigest.getInstance("SHA-256")
                    .digest(siteKey.toByteArray(Charsets.UTF_8))
                    .take(6)
                    .joinToString("") { "%02x".format(it) }
            }.getOrDefault("")
            AppCheckDiagnosticState.update(
                AppCheckDiagnosticSnapshot(
                    providerName = "reCAPTCHA Enterprise",
                    isDebugBuild = false,
                    debugTokenFromIntent = false,
                    recaptchaKeyPresent = true,
                    initialized = true,
                    initError = null,
                    firebaseProjectId = opts?.projectId.orEmpty(),
                    firebaseAppId = opts?.applicationId.orEmpty(),
                    recaptchaKeyLength = siteKey.length,
                    recaptchaKeySha256Prefix = keySha256Prefix
                )
            )
            Log.i(
                TAG,
                "RecaptchaAppCheckProviderFactory installed for ${context.packageName} " +
                    "(projectId=${opts?.projectId ?: "unknown"}, appId=${opts?.applicationId ?: "unknown"}, " +
                    "keyLength=${siteKey.length}, keySha256Prefix=$keySha256Prefix)."
            )
        } else {
            val err = if (isPlaceholder) {
                "recaptcha_site_key placeholder non publié"
            } else {
                "recaptcha_site_key vide"
            }
            Log.e(TAG, "Invalid recaptcha_site_key resource string ($err).")
            AppCheckDiagnosticState.update(
                AppCheckDiagnosticSnapshot(
                    providerName = "reCAPTCHA Enterprise",
                    isDebugBuild = false,
                    debugTokenFromIntent = false,
                    recaptchaKeyPresent = false,
                    initialized = false,
                    initError = err
                )
            )
        }
    } else {
        val err = "recaptcha_site_key introuvable"
        Log.e(TAG, "recaptcha_site_key string resource not found in package.")
        AppCheckDiagnosticState.update(
            AppCheckDiagnosticSnapshot(
                providerName = "reCAPTCHA Enterprise",
                isDebugBuild = false,
                debugTokenFromIntent = false,
                recaptchaKeyPresent = false,
                initialized = false,
                initError = err
            )
        )
    }
}

internal fun readVariantLocalDebugAppCheckToken(context: Context): String? = null

internal fun copyVariantSensitiveTokenToClipboard(context: Context, token: String): Boolean = false

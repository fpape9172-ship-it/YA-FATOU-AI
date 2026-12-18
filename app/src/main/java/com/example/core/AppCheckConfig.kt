package com.example.core

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

fun configureAppCheck(context: Context, intent: Intent?) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val app = FirebaseApp.getInstance()
        val options = app.options
        val apiKey = options.apiKey
        val projectId = options.projectId.orEmpty()
        val looksLikePlaceholder = apiKey.isBlank() ||
            apiKey.contains("Placeholder", ignoreCase = true) ||
            projectId.contains("placeholder", ignoreCase = true)

        Log.i(
            TAG,
            "Firebase initialized: projectId=${options.projectId}, appId=${options.applicationId}, " +
                "debugBuild=${BuildConfig.DEBUG}, apiKeyPresent=${apiKey.isNotBlank()}, " +
                "apiKeyLen=${apiKey.length}, isPlaceholder=$looksLikePlaceholder"
        )
        if (looksLikePlaceholder) {
            Log.e(
                TAG,
                "CRITICAL: Placeholder or missing Firebase API key/projectId detected in this APK! " +
                    "Gemini AI calls will fail until built with real app/google-services.json."
            )
        }

        val appCheck = FirebaseAppCheck.getInstance()
        appCheck.addAppCheckListener { token ->
            Log.d(
                TAG,
                "App Check token updated: tokenPresent=${token.token.isNotBlank()}, expireTimeMs=${token.expireTimeMillis}"
            )
        }

        if (BuildConfig.DEBUG) {
            val persistenceKey = app.persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
            if (!debugToken.isNullOrEmpty()) {
                // Synchronous commit ensures DebugAppCheckProviderFactory sees the secret immediately.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                Log.d(TAG, "App Check debug secret configured from launch Intent.")
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                Log.i(TAG, "Installed DebugAppCheckProviderFactory (Intent debug token).")
                return
            }

            val savedDebugSecret = prefs.getString(DEBUG_SECRET_KEY, null)
            val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
            if (!savedDebugSecret.isNullOrEmpty() || isRobolectric) {
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                Log.i(TAG, "Installed DebugAppCheckProviderFactory (stored/Robolectric context).")
                return
            }

            // Personal device sideloaded Debug APK without an emulator debug token:
            // use the provisioned reCAPTCHA Enterprise site key when available.
            if (installRecaptchaProvider(context)) {
                Log.i(TAG, "No debug token supplied; installed RecaptchaAppCheckProviderFactory.")
            } else {
                Log.w(TAG, "No debug token or reCAPTCHA site key found; falling back to DebugAppCheckProviderFactory.")
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
            }
        } else {
            installRecaptchaProvider(context)
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

private fun installRecaptchaProvider(context: Context): Boolean {
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId == 0) {
        Log.e(TAG, "recaptcha_site_key string resource not found in package ${context.packageName}.")
        return false
    }
    val siteKey = context.getString(resId)
    if (siteKey.isBlank()) {
        Log.e(TAG, "recaptcha_site_key resource string is blank.")
        return false
    }
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
    )
    Log.i(TAG, "Installed RecaptchaAppCheckProviderFactory (siteKeyLen=${siteKey.length}).")
    return true
}

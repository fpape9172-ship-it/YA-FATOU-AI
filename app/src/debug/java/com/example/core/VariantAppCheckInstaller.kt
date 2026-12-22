package com.example.core

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory

private const val TAG = "AppCheckInit"

// App Check contract keys defined by the Firebase SDK and runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"

internal fun installVariantAppCheckProvider(context: Context, intent: Intent?) {
    val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)
    val hasIntentToken = !debugToken.isNullOrEmpty()
    if (hasIntentToken) {
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        // CRITICAL: MUST use commit() instead of apply() so the secret is stored
        // synchronously before DebugAppCheckProviderFactory reads it.
        val committed = prefs.edit()
            .putString(DEBUG_SECRET_KEY, debugToken)
            .commit()
        Log.i(
            TAG,
            "App Check debug secret persisted synchronously (committed=$committed, length=${debugToken.length})."
        )
    } else {
        Log.w(
            TAG,
            "No $DEBUG_TOKEN_EXTRA Intent extra provided. DebugAppCheckProvider will " +
                "generate or reuse a local device debug token. To avoid HTTP 403 on a physical device, " +
                "read the token from Logcat tag 'DebugAppCheckProvider' or Profil & Paramètres and register it in " +
                "Firebase Console > App Check > Apps > ${context.packageName} > Manage debug tokens."
        )
    }

    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        DebugAppCheckProviderFactory.getInstance()
    )
    AppCheckDiagnosticState.update(
        AppCheckDiagnosticSnapshot(
            providerName = "DebugAppCheckProvider",
            isDebugBuild = true,
            debugTokenFromIntent = hasIntentToken,
            recaptchaKeyPresent = false,
            initialized = true,
            initError = null
        )
    )
    Log.i(TAG, "DebugAppCheckProviderFactory installed for ${context.packageName}.")
}

internal fun readVariantLocalDebugAppCheckToken(context: Context): String? = runCatching {
    if (FirebaseApp.getApps(context).isEmpty()) {
        FirebaseApp.initializeApp(context)
    }
    val persistenceKey = FirebaseApp.getInstance().persistenceKey
    val prefs = context.getSharedPreferences(
        "$DEBUG_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )
    prefs.getString(DEBUG_SECRET_KEY, null)?.trim()?.takeIf { it.isNotEmpty() }
}.getOrNull()

internal fun copyVariantSensitiveTokenToClipboard(context: Context, token: String): Boolean {
    if (token.isBlank()) return false
    return runCatching {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            ?: return false
        val clip = ClipData.newPlainText("App Check Debug Token", token)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        cm.setPrimaryClip(clip)
        true
    }.getOrDefault(false)
}

package com.example.core

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

private const val TAG = "AppCheckInit"

// App Check contract keys defined by the Firebase SDK and runtime harness.
private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

/**
 * Non-secret diagnostic snapshot describing how Firebase App Check was initialized.
 * Secret debug tokens and full reCAPTCHA keys are intentionally never stored here.
 */
data class AppCheckDiagnosticSnapshot(
    val providerName: String = "Non initialisé",
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val debugTokenFromIntent: Boolean = false,
    val recaptchaKeyPresent: Boolean = false,
    val initialized: Boolean = false,
    val initError: String? = null
) {
    fun summaryLabel(): String = when {
        !initialized -> "Non initialisé${initError?.let { " ($it)" }.orEmpty()}"
        isDebugBuild && debugTokenFromIntent -> "$providerName · Debug (jeton de lancement fourni)"
        isDebugBuild -> "$providerName · Debug (jeton local appareil)"
        recaptchaKeyPresent -> "$providerName · Release (clé reCAPTCHA présente)"
        else -> "$providerName · Release (clé reCAPTCHA absente)"
    }
}

object AppCheckDiagnosticState {
    private val _stateFlow = MutableStateFlow(AppCheckDiagnosticSnapshot())
    val stateFlow: StateFlow<AppCheckDiagnosticSnapshot> = _stateFlow.asStateFlow()

    fun getSnapshot(): AppCheckDiagnosticSnapshot = _stateFlow.value

    internal fun update(snapshot: AppCheckDiagnosticSnapshot) {
        _stateFlow.value = snapshot
    }

    fun resetForTest(snapshot: AppCheckDiagnosticSnapshot = AppCheckDiagnosticSnapshot()) {
        _stateFlow.value = snapshot
    }
}

/**
 * Configures Firebase App Check before any UI rendering, ViewModel creation, or Firebase AI call.
 * Uses synchronous commit() for debug secret persistence so DebugAppCheckProviderFactory
 * reads the token immediately without a race condition.
 */
fun configureAppCheck(context: Context, intent: Intent?) {
    val isDebug = BuildConfig.DEBUG
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        if (isDebug) {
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
                        "read the token from Logcat tag 'DebugAppCheckProvider' and register it in " +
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
        } else {
            val resId = context.resources.getIdentifier(
                RECAPTCHA_SITE_KEY_RES,
                "string",
                context.packageName
            )
            if (resId != 0) {
                val siteKey = context.getString(resId)
                if (siteKey.isNotBlank()) {
                    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                        RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                    )
                    AppCheckDiagnosticState.update(
                        AppCheckDiagnosticSnapshot(
                            providerName = "reCAPTCHA Enterprise",
                            isDebugBuild = false,
                            debugTokenFromIntent = false,
                            recaptchaKeyPresent = true,
                            initialized = true,
                            initError = null
                        )
                    )
                    Log.i(
                        TAG,
                        "RecaptchaAppCheckProviderFactory installed for ${context.packageName} (keyLength=${siteKey.length})."
                    )
                } else {
                    val err = "recaptcha_site_key vide"
                    Log.e(TAG, "recaptcha_site_key resource string is blank.")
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
    } catch (e: Exception) {
        val safeMsg = redactSecrets(e.message.orEmpty().ifBlank { e::class.java.simpleName }).take(120)
        Log.e(TAG, "Failed to initialize Firebase App Check [${e::class.java.simpleName}]: $safeMsg", e)
        AppCheckDiagnosticState.update(
            AppCheckDiagnosticSnapshot(
                providerName = if (isDebug) "DebugAppCheckProvider" else "reCAPTCHA Enterprise",
                isDebugBuild = isDebug,
                initialized = false,
                initError = safeMsg
            )
        )
    }
}

/**
 * Debug-only helper that reads the local Firebase App Check debug secret generated by
 * DebugAppCheckProviderFactory on this device so users without ADB/PC can register it
 * in Firebase Console. Always returns null in Release builds and never logs the token.
 */
fun readLocalDebugAppCheckToken(context: Context): String? {
    if (!BuildConfig.DEBUG) return null
    return runCatching {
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
}

/**
 * Always masks the debug token before explicit user reveal.
 */
fun maskDebugTokenForDisplay(token: String): String {
    if (token.isBlank()) return ""
    return "••••••••-••••-••••-••••-••••••••••••"
}

/**
 * Copies the local debug token using Android 13+ EXTRA_IS_SENSITIVE so clipboard previews
 * do not expose the secret on screen. Strictly disabled in Release builds.
 */
fun copySensitiveTokenToClipboard(context: Context, token: String): Boolean {
    if (!BuildConfig.DEBUG || token.isBlank()) return false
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

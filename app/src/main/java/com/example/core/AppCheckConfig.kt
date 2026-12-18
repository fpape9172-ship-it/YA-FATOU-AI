package com.example.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private val FIREBASE_API_KEY_REGEX = Regex("^AIza[0-9A-Za-z_-]{30,}$")

/**
 * Non-secret runtime diagnostics snapshot so testers and users on any Android device
 * can see exact Firebase, App Check, package, and signing-certificate status without logcat.
 */
data class AppCheckDiagnostics(
    val firebaseInitialized: Boolean = false,
    val projectId: String = "",
    val applicationId: String = "",
    val packageName: String = "",
    val apiKeyStatus: String = "Inconnue",
    val isConfigPlaceholder: Boolean = false,
    val providerInstalled: String = "Non initialisé",
    val recaptchaKeyPresent: Boolean = false,
    val hasStoredDebugToken: Boolean = false,
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val signingSha1Hex: String = "",
    val signingSha256Hex: String = "",
    val lastInitError: String? = null
)

sealed interface AppCheckProbeResult {
    data class Success(val expireTimeMs: Long, val provider: String) : AppCheckProbeResult
    data class Failure(val reason: String, val rawType: String) : AppCheckProbeResult
}

object AppCheckRuntimeState {
    @Volatile
    private var current: AppCheckDiagnostics = AppCheckDiagnostics()

    fun getSnapshot(): AppCheckDiagnostics = current

    internal fun update(snapshot: AppCheckDiagnostics) {
        current = snapshot
    }
}

internal fun isValidFirebaseApiKeyFormat(apiKey: String): Boolean {
    val cleaned = apiKey.trim()
    return cleaned.isNotEmpty() &&
        !cleaned.contains("placeholder", ignoreCase = true) &&
        FIREBASE_API_KEY_REGEX.matches(cleaned)
}

internal fun isValidRecaptchaSiteKey(siteKey: String?): Boolean {
    val cleaned = siteKey?.trim().orEmpty()
    return cleaned.length >= 20 &&
        !cleaned.contains("placeholder", ignoreCase = true) &&
        !cleaned.contains("YOUR_RECAPTCHA", ignoreCase = true) &&
        !cleaned.contains("replace", ignoreCase = true)
}

internal fun isPlaceholderProjectId(projectId: String): Boolean {
    val cleaned = projectId.trim()
    return cleaned.isBlank() ||
        cleaned.contains("placeholder", ignoreCase = true) ||
        cleaned.equals("remixed-project-id", ignoreCase = true)
}

fun configureAppCheck(context: Context, intent: Intent?) {
    val (sha1, sha256) = readSigningFingerprints(context)
    val recaptchaSiteKey = readRecaptchaSiteKey(context)
    val recaptchaValid = isValidRecaptchaSiteKey(recaptchaSiteKey)
    val pkgName = context.packageName

    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val app = FirebaseApp.getInstance()
        val options = app.options
        val apiKey = options.apiKey.trim()
        val projectId = options.projectId.orEmpty().trim()
        val appId = options.applicationId.trim()
        val apiKeyFormatOk = isValidFirebaseApiKeyFormat(apiKey)
        val projectPlaceholder = isPlaceholderProjectId(projectId)
        val looksLikePlaceholder = !apiKeyFormatOk || projectPlaceholder || appId.isBlank()

        val apiKeyStatus = when {
            apiKey.isBlank() -> "Absente"
            apiKey.contains("Placeholder", ignoreCase = true) -> "Factice (Placeholder)"
            !apiKey.startsWith("AIza") -> "Format invalide"
            apiKey.length < 34 -> "Invalide (trop courte)"
            else -> "Présente (${apiKey.length} car.)"
        }

        Log.i(
            TAG,
            "Firebase initialized: projectId=$projectId, package=$pkgName, " +
                "debugBuild=${BuildConfig.DEBUG}, apiKeyStatus=$apiKeyStatus, " +
                "recaptchaValid=$recaptchaValid, signingSha1=${sha1.take(20)}..., " +
                "isPlaceholder=$looksLikePlaceholder"
        )
        if (looksLikePlaceholder) {
            Log.e(
                TAG,
                "CRITICAL: Placeholder or invalid Firebase API key/projectId detected in this APK! " +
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

        val providerName: String
        var initError: String? = null
        var hasStoredDebugToken = false

        if (BuildConfig.DEBUG) {
            val persistenceKey = app.persistenceKey
            val prefs = context.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val debugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
            if (!debugToken.isNullOrEmpty()) {
                // Synchronous commit ensures DebugAppCheckProviderFactory sees the secret immediately.
                prefs.edit()
                    .putString(DEBUG_SECRET_KEY, debugToken)
                    .commit()
                hasStoredDebugToken = true
                Log.d(TAG, "App Check debug secret configured from launch Intent.")
                appCheck.installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                providerName = "Debug Token (Intent)"
                Log.i(TAG, "Installed DebugAppCheckProviderFactory (Intent debug token).")
            } else {
                val savedDebugSecret = prefs.getString(DEBUG_SECRET_KEY, null)?.trim()
                hasStoredDebugToken = !savedDebugSecret.isNullOrEmpty()
                val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)
                if (hasStoredDebugToken || isRobolectric) {
                    appCheck.installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    providerName = if (isRobolectric) "Debug (Robolectric)" else "Debug Token (Stocké)"
                    Log.i(TAG, "Installed DebugAppCheckProviderFactory (stored/Robolectric context).")
                } else if (installRecaptchaProvider(recaptchaSiteKey)) {
                    providerName = "reCAPTCHA Enterprise"
                    Log.i(TAG, "No debug token supplied; installed RecaptchaAppCheckProviderFactory.")
                } else {
                    Log.w(
                        TAG,
                        "No debug token or valid reCAPTCHA site key found; falling back to DebugAppCheckProviderFactory (will likely fail HTTP 403 on other devices)."
                    )
                    appCheck.installAppCheckProviderFactory(
                        DebugAppCheckProviderFactory.getInstance()
                    )
                    providerName = "Debug sans jeton (non enregistré)"
                    initError = "Clé recaptcha_site_key absente ou invalide : l'attestation App Check risque d'être refusée sur cet appareil."
                }
            }
        } else {
            if (installRecaptchaProvider(recaptchaSiteKey)) {
                providerName = "reCAPTCHA Enterprise"
            } else {
                providerName = "Non installé"
                initError = "Clé recaptcha_site_key absente ou invalide dans cette version Release. Les appels Gemini seront refusés (403)."
            }
        }

        AppCheckRuntimeState.update(
            AppCheckDiagnostics(
                firebaseInitialized = true,
                projectId = projectId,
                applicationId = appId,
                packageName = pkgName,
                apiKeyStatus = apiKeyStatus,
                isConfigPlaceholder = looksLikePlaceholder,
                providerInstalled = providerName,
                recaptchaKeyPresent = recaptchaValid,
                hasStoredDebugToken = hasStoredDebugToken,
                isDebugBuild = BuildConfig.DEBUG,
                signingSha1Hex = sha1,
                signingSha256Hex = sha256,
                lastInitError = initError
            )
        )
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
        val existingApp = runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseApp.getInstance() else null
        }.getOrNull()
        AppCheckRuntimeState.update(
            AppCheckDiagnostics(
                firebaseInitialized = existingApp != null,
                projectId = existingApp?.options?.projectId.orEmpty(),
                applicationId = existingApp?.options?.applicationId.orEmpty(),
                packageName = pkgName,
                providerInstalled = "Erreur d'initialisation",
                recaptchaKeyPresent = recaptchaValid,
                isDebugBuild = BuildConfig.DEBUG,
                signingSha1Hex = sha1,
                signingSha256Hex = sha256,
                lastInitError = e.localizedMessage ?: e::class.java.simpleName
            )
        )
    }
}

/**
 * Removes any locally cached App Check debug secret so a Debug APK stuck on an
 * unregistered debug token can switch back to reCAPTCHA Enterprise on next restart
 * without erasing the user's local guest chats or preferences.
 */
fun clearStoredDebugAppCheckToken(context: Context): Boolean {
    return try {
        val app = if (FirebaseApp.getApps(context).isNotEmpty()) {
            FirebaseApp.getInstance()
        } else {
            FirebaseApp.initializeApp(context) ?: return false
        }
        val prefs = context.getSharedPreferences(
            "$DEBUG_STORE_PREFIX${app.persistenceKey}",
            Context.MODE_PRIVATE
        )
        val committed = prefs.edit().remove(DEBUG_SECRET_KEY).commit()
        val current = AppCheckRuntimeState.getSnapshot()
        AppCheckRuntimeState.update(
            current.copy(
                hasStoredDebugToken = false,
                providerInstalled = if (current.providerInstalled == "Debug Token (Stocké)") {
                    "Réinitialisé (redémarrer)"
                } else {
                    current.providerInstalled
                }
            )
        )
        Log.i(TAG, "Cleared stored App Check debug token (committed=$committed).")
        committed
    } catch (e: Exception) {
        Log.e(TAG, "Failed to clear stored App Check debug token: ${e.message}", e)
        false
    }
}

private fun readRecaptchaSiteKey(context: Context): String? {
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId == 0) {
        Log.e(TAG, "recaptcha_site_key string resource not found in package ${context.packageName}.")
        return null
    }
    return context.getString(resId).trim().takeIf { it.isNotBlank() }
}

private fun installRecaptchaProvider(siteKey: String?): Boolean {
    if (!isValidRecaptchaSiteKey(siteKey)) {
        Log.e(TAG, "recaptcha_site_key resource string is blank, too short, or placeholder.")
        return false
    }
    val cleanKey = siteKey!!.trim()
    FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
        RecaptchaAppCheckProviderFactory.getInstance(cleanKey)
    )
    Log.i(TAG, "Installed RecaptchaAppCheckProviderFactory (siteKeyLen=${cleanKey.length}).")
    return true
}

/**
 * Performs a real Firebase App Check token fetch (no mocking) so users and testers
 * can immediately diagnose attestation / Play Services / signature issues on device.
 */
suspend fun probeAppCheckToken(forceRefresh: Boolean = true): AppCheckProbeResult {
    val diag = AppCheckRuntimeState.getSnapshot()
    if (!diag.firebaseInitialized) {
        return AppCheckProbeResult.Failure(
            reason = diag.lastInitError ?: "Firebase n'est pas initialisé dans cet APK.",
            rawType = "FirebaseNotInitialized"
        )
    }
    if (diag.isConfigPlaceholder) {
        return AppCheckProbeResult.Failure(
            reason = "Configuration Firebase absente ou invalide dans cet APK (projet=${diag.projectId}).",
            rawType = "PlaceholderConfig"
        )
    }
    return try {
        val result = FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh).await()
        if (result.token.isNotBlank()) {
            Log.i(TAG, "App Check probe succeeded (expireTimeMs=${result.expireTimeMillis}).")
            AppCheckProbeResult.Success(
                expireTimeMs = result.expireTimeMillis,
                provider = diag.providerInstalled
            )
        } else {
            AppCheckProbeResult.Failure(
                reason = "Jeton App Check vide retourné par Firebase.",
                rawType = "EmptyToken"
            )
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val msg = generateSequence<Throwable>(e) { it.cause }
            .mapNotNull { t -> t.localizedMessage?.trim()?.takeIf { it.isNotBlank() }?.let { "${t::class.java.simpleName}: $it" } }
            .distinct()
            .joinToString(" -> ")
            .ifBlank { e::class.java.simpleName }
        Log.e(TAG, "App Check probe failed: $msg", e)
        AppCheckProbeResult.Failure(reason = msg, rawType = e::class.java.simpleName)
    }
}

@Suppress("DEPRECATION")
private fun readSigningFingerprints(context: Context): Pair<String, String> {
    return try {
        val pm = context.packageManager
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            val signingInfo = info.signingInfo ?: return "" to ""
            if (signingInfo.hasMultipleSigners()) {
                signingInfo.apkContentsSigners
            } else {
                signingInfo.signingCertificateHistory
            }
        } else {
            val info = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            info.signatures
        }
        val certBytes = signatures?.firstOrNull()?.toByteArray() ?: return "" to ""
        digestHex(certBytes, "SHA-1") to digestHex(certBytes, "SHA-256")
    } catch (e: Exception) {
        Log.w(TAG, "Unable to read APK signing certificate fingerprints: ${e.message}")
        "" to ""
    }
}

private fun digestHex(bytes: ByteArray, algorithm: String): String {
    val digest = MessageDigest.getInstance(algorithm).digest(bytes)
    return digest.joinToString(":") { "%02X".format(it) }
}

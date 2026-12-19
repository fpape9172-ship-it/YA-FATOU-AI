package com.example.core

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.BuildConfig
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException
import kotlin.system.exitProcess

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val APP_CHECK_TOKEN_STORE_PREFIX = "com.google.firebase.appcheck.store."
private const val APP_CHECK_TOKEN_KEY = "com.google.firebase.appcheck.APP_CHECK_TOKEN"
private const val APP_CHECK_TOKEN_TYPE_KEY = "com.google.firebase.appcheck.TOKEN_TYPE"
private const val META_PREFS_NAME = "yafatou_appcheck_meta"
private const val META_DEBUG_TOKEN_SOURCE_KEY = "debug_token_source"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

internal const val DEBUG_PROVIDER_LOGCAT_TAG =
    "com.google.firebase.appcheck.debug.internal.DebugAppCheckProvider"

private val appCheckListenerRegistered = AtomicBoolean(false)
@Volatile
private var activeProcessDebugSecretHash: String? = null
@Volatile
private var debugProviderCreatedInProcess: Boolean = false

internal fun resetAppCheckProcessStateForTest() {
    activeProcessDebugSecretHash = null
    debugProviderCreatedInProcess = false
}

internal const val EXPECTED_PACKAGE_NAME = "com.aistudio.yafatouai.x9k4mv"
internal const val EXPECTED_FIREBASE_PROJECT_ID = "gen-lang-client-0373461867"
internal const val REGISTERED_DEBUG_SHA1_HEX =
    "89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A"

private val FIREBASE_API_KEY_REGEX = Regex("^AIza[0-9A-Za-z_-]{30,}$")
private val SECRET_REDACTION_REGEX = Regex("AIza[0-9A-Za-z_-]{20,}")

enum class Http403Cause(val code: String) {
    NONE("OK"),
    API_KEY_INVALID("API_KEY_INVALID"),
    API_KEY_ANDROID_RESTRICTED("API_KEY_ANDROID_APP_BLOCKED"),
    AI_LOGIC_DISABLED("FIREBASE_AI_LOGIC_DISABLED"),
    APP_CHECK_DEBUG_TOKEN_UNREGISTERED("APP_CHECK_DEBUG_TOKEN_UNREGISTERED"),
    APP_CHECK_PLAY_INTEGRITY_REJECTED("APP_CHECK_PLAY_INTEGRITY_REJECTED"),
    APP_CHECK_RECAPTCHA_REJECTED("APP_CHECK_RECAPTCHA_REJECTED"),
    SIGNATURE_MISMATCH("APK_SIGNATURE_NOT_REGISTERED"),
    PERMISSION_MISSING_IAM("FIREBASE_PERMISSION_DENIED_403"),
    PLAY_SERVICES_UNAVAILABLE("PLAY_SERVICES_UNAVAILABLE"),
    BILLING_REQUIRED("FIREBASE_BILLING_REQUIRED"),
    AUTH_401("UNAUTHENTICATED_401"),
    QUOTA_EXCEEDED("QUOTA_EXCEEDED_429"),
    MODEL_NOT_FOUND("MODEL_NOT_FOUND_404"),
    SERVICE_UNAVAILABLE("SERVICE_UNAVAILABLE_503"),
    CLOCK_SKEW_OR_SSL("SSL_OR_CLOCK_SKEW"),
    NETWORK_OR_DNS("NETWORK_OR_DNS"),
    UNKNOWN("UNKNOWN_ERROR")
}

data class DiagnosticFailureReport(
    val source: String,
    val cause: Http403Cause,
    val title: String,
    val explanation: String,
    val nextSteps: String,
    val technicalSummary: String,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class DebugTokenSource(val label: String) {
    NONE("Aucun (sera auto-généré par le SDK)"),
    INTENT("Configuré via Intent (masqué)"),
    MANUAL("Enregistré manuellement (masqué)"),
    AUTO_GENERATED("Auto-généré par le SDK (à enregistrer dans Firebase Console)")
}

sealed interface DebugTokenSaveResult {
    data class Success(val requiresRestart: Boolean) : DebugTokenSaveResult
    data class Invalid(val reason: String) : DebugTokenSaveResult
    data class Failure(val reason: String) : DebugTokenSaveResult
}

/**
 * Non-secret runtime diagnostics snapshot so testers and users on any Android device
 * can see exact Firebase, App Check, Play Services, signature, and HTTP 403 status without logcat.
 */
data class AppCheckDiagnostics(
    val firebaseInitialized: Boolean = false,
    val projectId: String = "",
    val applicationId: String = "",
    val packageName: String = "",
    val expectedPackageNameMatch: Boolean = true,
    val apiKeyStatus: String = "Inconnue",
    val isConfigPlaceholder: Boolean = false,
    val providerInstalled: String = "Non initialisé",
    val appCheckStrategyNote: String = "Debug : Debug App Check · Release : Play Integrity",
    val recaptchaKeyPresent: Boolean = false,
    val hasStoredDebugToken: Boolean = false,
    val debugTokenSource: DebugTokenSource = DebugTokenSource.NONE,
    val requiresProcessRestart: Boolean = false,
    val playServicesAvailable: Boolean = true,
    val playServicesStatus: String = "Non vérifié",
    val isDebugBuild: Boolean = BuildConfig.DEBUG,
    val signingSha1Hex: String = "",
    val signingSha256Hex: String = "",
    val signatureMatchesRegisteredDebug: Boolean = false,
    val lastInitError: String? = null,
    val lastFailure: DiagnosticFailureReport? = null,
    val lastSuccessSource: String? = null,
    val lastSuccessAtMs: Long? = null
)

sealed interface AppCheckProbeResult {
    data class Success(val expireTimeMs: Long, val provider: String) : AppCheckProbeResult
    data class Failure(val report: DiagnosticFailureReport) : AppCheckProbeResult {
        val reason: String get() = "${report.title} — ${report.explanation}"
        val rawType: String get() = report.cause.code
    }
}

object AppCheckRuntimeState {
    private val _stateFlow = MutableStateFlow(AppCheckDiagnostics())
    val stateFlow: StateFlow<AppCheckDiagnostics> = _stateFlow.asStateFlow()

    fun getSnapshot(): AppCheckDiagnostics = _stateFlow.value

    internal fun update(snapshot: AppCheckDiagnostics) {
        _stateFlow.value = snapshot
    }

    fun recordFailure(report: DiagnosticFailureReport) {
        val current = _stateFlow.value
        _stateFlow.value = current.copy(lastFailure = report)
    }

    fun recordSuccess(source: String) {
        val current = _stateFlow.value
        _stateFlow.value = current.copy(
            lastFailure = null,
            lastSuccessSource = source,
            lastSuccessAtMs = System.currentTimeMillis()
        )
    }

    fun clearLastFailure() {
        _stateFlow.value = _stateFlow.value.copy(lastFailure = null)
    }
}

internal fun redactDiagnosticSecrets(text: String): String =
    SECRET_REDACTION_REGEX.replace(text, "[CLÉ_MASQUÉE]")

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

private fun collectChain(root: Throwable): List<Throwable> {
    val chain = mutableListOf<Throwable>()
    var current: Throwable? = root
    val visited = HashSet<Throwable>()
    while (current != null && visited.add(current) && chain.size < 10) {
        chain += current
        current = current.cause
    }
    return chain
}

internal fun classifyFirebaseFailure(
    error: Throwable,
    diag: AppCheckDiagnostics = AppCheckRuntimeState.getSnapshot(),
    source: String = "Gemini IA"
): DiagnosticFailureReport {
    val chain = collectChain(error)
    val combinedLower = chain.joinToString(" | ") {
        "${it::class.java.simpleName} ${it.message.orEmpty()}"
    }.lowercase()

    val technicalRaw = chain
        .mapNotNull { t ->
            val msg = t.message?.trim().orEmpty()
                .takeUnless { it.equals("Something unexpected happened.", ignoreCase = true) }
            if (msg.isNullOrBlank()) t::class.java.simpleName else "${t::class.java.simpleName}: $msg"
        }
        .distinct()
        .joinToString(" -> ")
        .ifBlank { error::class.java.simpleName }
    val technical = redactDiagnosticSecrets(technicalRaw).take(450)

    val isUsingDebugProvider = diag.providerInstalled.contains("Debug", ignoreCase = true)
    val hasDistinctSignature = diag.signingSha1Hex.isNotBlank() && !diag.signatureMatchesRegisteredDebug

    return when {
        chain.any { it is InvalidAPIKeyException } ||
            "api key not valid" in combinedLower ||
            "api_key_invalid" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.API_KEY_INVALID,
                title = "Clé API Firebase invalide",
                explanation = "La clé API contenue dans app/google-services.json est refusée par Firebase pour le projet $EXPECTED_FIREBASE_PROJECT_ID.",
                nextSteps = "Vérifiez le vrai fichier app/google-services.json (ou le secret FIREBASE_API_KEY dans GitHub Actions) puis recompilez l'APK.",
                technicalSummary = technical
            )

        "api_key_android_app_blocked" in combinedLower ||
            "requests from this android client application are blocked" in combinedLower ||
            "api_key_http_referrer_blocked" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.API_KEY_ANDROID_RESTRICTED,
                title = "HTTP 403 — Clé API bloquée pour cette application Android",
                explanation = "Les restrictions de la clé API dans Google Cloud Console bloquent le package $EXPECTED_PACKAGE_NAME ou son empreinte SHA-1.",
                nextSteps = "Dans Google Cloud Console → Identifiants → Clé Android, autorisez le package $EXPECTED_PACKAGE_NAME et le SHA-1 affiché ci-dessus.",
                technicalSummary = technical
            )

        chain.any { it is APINotConfiguredException || it is ServiceDisabledException } ||
            "has not been used in project" in combinedLower ||
            "is disabled" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.AI_LOGIC_DISABLED,
                title = "HTTP 403 — API Firebase AI Logic désactivée",
                explanation = "Le service Firebase AI Logic n'est pas activé ou pas encore initialisé sur le projet $EXPECTED_FIREBASE_PROJECT_ID.",
                nextSteps = "Activez Firebase AI Logic dans Firebase Console (projet $EXPECTED_FIREBASE_PROJECT_ID) et vérifiez les API Google Cloud associées.",
                technicalSummary = technical
            )

        "billing" in combinedLower || "blaze" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.BILLING_REQUIRED,
                title = "Facturation Firebase requise (plan Blaze)",
                explanation = "Le modèle demandé ou le quota dépasse le palier gratuit Firebase.",
                nextSteps = "Vérifiez le plan de facturation du projet $EXPECTED_FIREBASE_PROJECT_ID dans Firebase Console.",
                technicalSummary = technical
            )

        !diag.playServicesAvailable && (
            "play services" in combinedLower ||
                "googleplayservices" in combinedLower ||
                "recaptcha" in combinedLower ||
                "app attestation" in combinedLower ||
                "403" in combinedLower
            ) ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.PLAY_SERVICES_UNAVAILABLE,
                title = "HTTP 403 — Google Play Services indisponible",
                explanation = "L'attestation App Check (Play Integrity / Android) nécessite Google Play Services à jour sur ce téléphone (état : ${diag.playServicesStatus}).",
                nextSteps = "Mettez à jour ou activez Google Play Services depuis le Play Store puis relancez « Tester App Check ».",
                technicalSummary = technical
            )

        (isUsingDebugProvider) && (
            "app check" in combinedLower ||
                "app_check" in combinedLower ||
                "app attestation" in combinedLower ||
                "invalid_app_check_token" in combinedLower ||
                "403" in combinedLower
            ) ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED,
                title = "HTTP 403 — Jeton debug App Check refusé ou non enregistré",
                explanation = "Cet APK Debug utilise Debug App Check, mais son jeton local n'est pas encore autorisé dans Firebase App Check pour $EXPECTED_FIREBASE_PROJECT_ID.",
                nextSteps = "Dans Firebase Console → App Check → Apps → $EXPECTED_PACKAGE_NAME → Manage debug tokens, enregistrez le jeton affiché dans Logcat (tag : $DEBUG_PROVIDER_LOGCAT_TAG, ligne « Firebase App Check debug token: »), ou collez un jeton déjà enregistré dans le champ masqué ci-dessous puis appuyez sur « Redémarrer pour activer ».",
                technicalSummary = technical
            )

        hasDistinctSignature && (
            "app check" in combinedLower ||
                "app_check" in combinedLower ||
                "app attestation" in combinedLower ||
                "play integrity" in combinedLower ||
                "recaptcha" in combinedLower ||
                "403" in combinedLower
            ) ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.SIGNATURE_MISMATCH,
                title = "HTTP 403 — Signature APK non reconnue par Firebase",
                explanation = "Le SHA-1 réel de cet APK (${diag.signingSha1Hex}) diffère du SHA-1 Debug enregistré ($REGISTERED_DEBUG_SHA1_HEX) dans app/google-services.json.",
                nextSteps = "Utilisez le keystore Debug officiel (SHA-1 $REGISTERED_DEBUG_SHA1_HEX) ou ajoutez ce SHA-1 et son SHA-256 dans Firebase Console → Paramètres du projet → $EXPECTED_PACKAGE_NAME et App Check (Play Integrity).",
                technicalSummary = technical
            )

        diag.providerInstalled.contains("Play Integrity", ignoreCase = true) && (
            "play integrity" in combinedLower ||
                "integrity" in combinedLower ||
                "app check" in combinedLower ||
                "app_check" in combinedLower ||
                "app attestation" in combinedLower ||
                "invalid_app_check_token" in combinedLower ||
                "403" in combinedLower
            ) ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.APP_CHECK_PLAY_INTEGRITY_REJECTED,
                title = "HTTP 403 — Attestation Play Integrity refusée",
                explanation = "Firebase App Check a rejeté l'attestation Play Integrity de cet appareil ou de cette installation.",
                nextSteps = "Vérifiez dans Firebase Console → App Check → Apps → $EXPECTED_PACKAGE_NAME que Play Integrity est activé avec le SHA-256 de cet APK, que le projet est lié à Google Play Console (pour la production), et que Google Play Services est à jour.",
                technicalSummary = technical
            )

        "recaptcha" in combinedLower ||
            "app check" in combinedLower ||
            "app_check" in combinedLower ||
            "app attestation" in combinedLower ||
            "invalid_app_check_token" in combinedLower ||
            "app_check_token_expired" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.APP_CHECK_RECAPTCHA_REJECTED,
                title = "HTTP 403 — Attestation App Check / reCAPTCHA refusée",
                explanation = "Firebase App Check a rejeté la vérification reCAPTCHA Enterprise de cet appareil ou de cette session.",
                nextSteps = "Utilisez Play Integrity en version Release ou Debug App Check (avec jeton enregistré dans Firebase Console) en version Debug. Vérifiez aussi la date/heure automatique et Google Play Services.",
                technicalSummary = technical
            )

        chain.any { it is PermissionMissingException } ||
            "403" in combinedLower ||
            "permission_denied" in combinedLower ||
            "permission denied" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.PERMISSION_MISSING_IAM,
                title = "HTTP 403 — Autorisation Firebase refusée",
                explanation = "Firebase a renvoyé un refus HTTP 403 (autorisation manquante, application non reconnue ou App Check imposé).",
                nextSteps = "Appuyez sur « Tester App Check » pour isoler le refus d'attestation, puis vérifiez Firebase AI Logic et les SHA-1/SHA-256 dans Firebase Console ($EXPECTED_FIREBASE_PROJECT_ID).",
                technicalSummary = technical
            )

        "401" in combinedLower || "unauthenticated" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.AUTH_401,
                title = "HTTP 401 — Requête non authentifiée",
                explanation = "Firebase a rejeté l'authentification de la requête (clé API, projet ou jeton App Check invalide).",
                nextSteps = "Vérifiez app/google-services.json et relancez « Tester App Check ».",
                technicalSummary = technical
            )

        chain.any { it is QuotaExceededException } ||
            "429" in combinedLower ||
            "quota" in combinedLower ||
            "resource_exhausted" in combinedLower ||
            "too many requests" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.QUOTA_EXCEEDED,
                title = "HTTP 429 — Quota Gemini temporairement atteint",
                explanation = "Trop de requêtes ont été envoyées dans un court délai sur le projet Firebase.",
                nextSteps = "Patientez quelques secondes puis réessayez ou passez en mode Rapide.",
                technicalSummary = technical
            )

        chain.any { it is SSLException } ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.CLOCK_SKEW_OR_SSL,
                title = "Erreur SSL ou date/heure incorrecte",
                explanation = "La connexion sécurisée HTTPS vers Firebase/reCAPTCHA a échoué.",
                nextSteps = "Activez la date et l'heure automatiques dans les réglages Android et désactivez tout proxy/VPN filtrant.",
                technicalSummary = technical
            )

        chain.any {
            it is UnknownHostException ||
                it is ConnectException ||
                it is SocketTimeoutException ||
                it is RequestTimeoutException ||
                it is TimeoutCancellationException ||
                it is EOFException ||
                it is ServiceConnectionHandshakeFailedException ||
                it is IOException
        } || "timeout" in combinedLower || "unable to resolve host" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.NETWORK_OR_DNS,
                title = "Erreur réseau ou DNS vers Firebase",
                explanation = "Impossible de joindre les serveurs Firebase, App Check ou Gemini depuis cette connexion.",
                nextSteps = "Vérifiez le Wi-Fi / données mobiles, essayez sans VPN, puis relancez le test.",
                technicalSummary = technical
            )

        "404" in combinedLower || "model not found" in combinedLower || "model_not_found" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.MODEL_NOT_FOUND,
                title = "HTTP 404 — Modèle Gemini indisponible",
                explanation = "Le modèle demandé n'est pas disponible pour ce projet ou cette région.",
                nextSteps = "Réessayez (le secours automatique bascule sur gemini-3.5-flash-lite) ou vérifiez la région du projet.",
                technicalSummary = technical
            )

        "503" in combinedLower || "502" in combinedLower || "overloaded" in combinedLower || "unavailable" in combinedLower ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.SERVICE_UNAVAILABLE,
                title = "HTTP 503 — Service Gemini temporairement indisponible",
                explanation = "Les serveurs Gemini sont momentanément surchargés.",
                nextSteps = "Patientez quelques instants puis réessayez.",
                technicalSummary = technical
            )

        else ->
            DiagnosticFailureReport(
                source = source,
                cause = Http403Cause.UNKNOWN,
                title = "Échec Firebase / Gemini",
                explanation = "Une erreur inattendue est survenue pendant la communication avec Firebase.",
                nextSteps = "Appuyez sur « Tester App Check » et « Copier » pour partager le rapport technique sans clé secrète.",
                technicalSummary = technical
            )
    }
}

private fun checkGooglePlayServices(context: Context): Pair<Boolean, String> {
    if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
        return true to "Environnement test (Robolectric)"
    }
    return try {
        val code = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context)
        when (code) {
            ConnectionResult.SUCCESS -> true to "Disponible et à jour"
            ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED -> false to "Mise à jour requise"
            ConnectionResult.SERVICE_MISSING -> false to "Absent sur l'appareil"
            ConnectionResult.SERVICE_DISABLED -> false to "Désactivé dans les réglages"
            ConnectionResult.SERVICE_INVALID -> false to "Installation invalide"
            ConnectionResult.SERVICE_UPDATING -> false to "Mise à jour en cours"
            else -> false to "Indisponible (code $code)"
        }
    } catch (e: Exception) {
        Log.w(TAG, "Unable to check Google Play Services availability: ${e.message}")
        true to "Non vérifiable"
    }
}

fun configureAppCheck(context: Context, intent: Intent?) {
    val (sha1, sha256) = readSigningFingerprints(context)
    val recaptchaSiteKey = readRecaptchaSiteKey(context)
    val recaptchaValid = isValidRecaptchaSiteKey(recaptchaSiteKey)
    val pkgName = context.packageName
    val pkgMatch = pkgName == EXPECTED_PACKAGE_NAME
    val sha1MatchesDebug = sha1.equals(REGISTERED_DEBUG_SHA1_HEX, ignoreCase = true)
    val (gmsAvailable, gmsStatus) = checkGooglePlayServices(context)
    val existingFailure = AppCheckRuntimeState.getSnapshot().lastFailure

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
            "Firebase initialized: projectId=$projectId, package=$pkgName (match=$pkgMatch), " +
                "debugBuild=${BuildConfig.DEBUG}, apiKeyStatus=$apiKeyStatus, " +
                "recaptchaValid=$recaptchaValid, gms=$gmsStatus, " +
                "sha1MatchDebug=$sha1MatchesDebug, isPlaceholder=$looksLikePlaceholder"
        )
        if (looksLikePlaceholder) {
            Log.e(
                TAG,
                "CRITICAL: Placeholder or invalid Firebase API key/projectId detected in this APK! " +
                    "Gemini AI calls will fail until built with real app/google-services.json."
            )
        }

        val appCheck = FirebaseAppCheck.getInstance()
        val appContext = context.applicationContext ?: context
        val providerName: String
        var initError: String? = null
        var hasStoredDebugToken = false
        var debugTokenSource = DebugTokenSource.NONE
        var requiresProcessRestart = false

        if (BuildConfig.DEBUG) {
            val persistenceKey = app.persistenceKey
            val debugPrefs = appContext.getSharedPreferences(
                "$DEBUG_STORE_PREFIX$persistenceKey",
                Context.MODE_PRIVATE
            )
            val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
            val previousStoredSecret = debugPrefs.getString(DEBUG_SECRET_KEY, null)?.trim()
            val intentDebugToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim()
            val isRobolectric = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

            if (!intentDebugToken.isNullOrEmpty()) {
                val intentHash = sha256HexCompact(intentDebugToken)
                val secretChanged = previousStoredSecret != intentDebugToken
                // Synchronous commit ensures DebugAppCheckProviderFactory reads this secret immediately.
                debugPrefs.edit()
                    .putString(DEBUG_SECRET_KEY, intentDebugToken)
                    .commit()
                if (secretChanged) {
                    clearCachedExchangedAppCheckToken(appContext, persistenceKey)
                }
                metaPrefs.edit()
                    .putString(META_DEBUG_TOKEN_SOURCE_KEY, DebugTokenSource.INTENT.name)
                    .commit()

                hasStoredDebugToken = true
                debugTokenSource = DebugTokenSource.INTENT
                if (debugProviderCreatedInProcess && activeProcessDebugSecretHash != intentHash) {
                    requiresProcessRestart = true
                } else {
                    activeProcessDebugSecretHash = intentHash
                    debugProviderCreatedInProcess = true
                }

                installDebugAppCheckProvider(appCheck)
                providerName = if (requiresProcessRestart) {
                    "Debug Token (Intent — redémarrage requis)"
                } else {
                    "Debug Token (Intent)"
                }
                Log.i(TAG, "Installed DebugAppCheckProviderFactory (Intent debug token, restartNeeded=$requiresProcessRestart).")
            } else {
                val savedSourceRaw = metaPrefs.getString(META_DEBUG_TOKEN_SOURCE_KEY, null)
                val savedSecretHash = previousStoredSecret?.takeIf { it.isNotEmpty() }?.let(::sha256HexCompact)
                hasStoredDebugToken = !previousStoredSecret.isNullOrEmpty()
                debugTokenSource = when {
                    !hasStoredDebugToken -> DebugTokenSource.NONE
                    savedSourceRaw == DebugTokenSource.INTENT.name -> DebugTokenSource.INTENT
                    savedSourceRaw == DebugTokenSource.MANUAL.name -> DebugTokenSource.MANUAL
                    else -> DebugTokenSource.AUTO_GENERATED
                }
                if (debugProviderCreatedInProcess && activeProcessDebugSecretHash != savedSecretHash) {
                    if (debugTokenSource == DebugTokenSource.AUTO_GENERATED && activeProcessDebugSecretHash == null) {
                        // First launch generated this UUID inside DebugAppCheckProvider; adopt it in memory
                        // so a screen rotation before restart does not falsely block App Check or Gemini.
                        activeProcessDebugSecretHash = savedSecretHash
                    } else {
                        requiresProcessRestart = true
                    }
                } else {
                    activeProcessDebugSecretHash = savedSecretHash
                    debugProviderCreatedInProcess = true
                }

                // Always use DebugAppCheckProviderFactory on Debug builds instead of falling back
                // to reCAPTCHA Enterprise (which causes HTTP 403 APP_CHECK_RECAPTCHA_REJECTED on test devices).
                installDebugAppCheckProvider(appCheck)
                providerName = when {
                    requiresProcessRestart -> "Debug Token (Modifié — redémarrage requis)"
                    isRobolectric -> "Debug (Robolectric)"
                    debugTokenSource == DebugTokenSource.MANUAL -> "Debug Token (Manuel)"
                    debugTokenSource == DebugTokenSource.INTENT -> "Debug Token (Intent)"
                    debugTokenSource == DebugTokenSource.AUTO_GENERATED -> "Debug App Check (auto-généré — à enregistrer)"
                    else -> "Debug App Check (à enregistrer)"
                }
                Log.i(
                    TAG,
                    "Installed DebugAppCheckProviderFactory (source=${debugTokenSource.name}, " +
                        "hasSecret=$hasStoredDebugToken, restartNeeded=$requiresProcessRestart, " +
                        "logcatTag=$DEBUG_PROVIDER_LOGCAT_TAG)."
                )
            }
        } else {
            // Production Android builds use Firebase's native Play Integrity provider.
            installReleaseAppCheckProvider(appCheck)
            providerName = "Play Integrity"
            Log.i(TAG, "Installed PlayIntegrityAppCheckProviderFactory for Release build.")
        }

        appCheck.setTokenAutoRefreshEnabled(true)
        if (appCheckListenerRegistered.compareAndSet(false, true)) {
            appCheck.addAppCheckListener { token ->
                Log.d(
                    TAG,
                    "App Check token updated: tokenPresent=${token.token.isNotBlank()}, expireTimeMs=${token.expireTimeMillis}"
                )
            }
        }

        AppCheckRuntimeState.update(
            AppCheckDiagnostics(
                firebaseInitialized = true,
                projectId = projectId,
                applicationId = appId,
                packageName = pkgName,
                expectedPackageNameMatch = pkgMatch,
                apiKeyStatus = apiKeyStatus,
                isConfigPlaceholder = looksLikePlaceholder,
                providerInstalled = providerName,
                recaptchaKeyPresent = recaptchaValid,
                hasStoredDebugToken = hasStoredDebugToken,
                debugTokenSource = debugTokenSource,
                requiresProcessRestart = requiresProcessRestart,
                playServicesAvailable = gmsAvailable,
                playServicesStatus = gmsStatus,
                isDebugBuild = BuildConfig.DEBUG,
                signingSha1Hex = sha1,
                signingSha256Hex = sha256,
                signatureMatchesRegisteredDebug = sha1MatchesDebug,
                lastInitError = initError,
                lastFailure = existingFailure
            )
        )
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
        val existingApp = runCatching {
            if (FirebaseApp.getApps(context).isNotEmpty()) FirebaseApp.getInstance() else null
        }.getOrNull()
        val diag = AppCheckDiagnostics(
            firebaseInitialized = existingApp != null,
            projectId = existingApp?.options?.projectId.orEmpty(),
            applicationId = existingApp?.options?.applicationId.orEmpty(),
            packageName = pkgName,
            expectedPackageNameMatch = pkgMatch,
            providerInstalled = "Erreur d'initialisation",
            recaptchaKeyPresent = recaptchaValid,
            playServicesAvailable = gmsAvailable,
            playServicesStatus = gmsStatus,
            isDebugBuild = BuildConfig.DEBUG,
            signingSha1Hex = sha1,
            signingSha256Hex = sha256,
            signatureMatchesRegisteredDebug = sha1MatchesDebug,
            lastInitError = redactDiagnosticSecrets(e.localizedMessage ?: e::class.java.simpleName)
        )
        AppCheckRuntimeState.update(
            diag.copy(lastFailure = classifyFirebaseFailure(e, diag, source = "Initialisation App Check"))
        )
    }
}

private fun clearCachedExchangedAppCheckToken(context: Context, persistenceKey: String): Boolean {
    val tokenPrefs = context.getSharedPreferences(
        "$APP_CHECK_TOKEN_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )
    return tokenPrefs.edit()
        .remove(APP_CHECK_TOKEN_KEY)
        .remove(APP_CHECK_TOKEN_TYPE_KEY)
        .commit()
}

private fun sha256HexCompact(value: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { "%02x".format(it) }
}

/**
 * Removes any locally cached App Check debug secret and exchanged App Check JWT so a Debug APK
 * stuck on an unregistered debug token can regenerate a fresh debug secret (or accept a registered one)
 * on next cold restart without erasing the user's local guest chats or preferences.
 */
fun clearStoredDebugAppCheckToken(context: Context): Boolean {
    return try {
        val appContext = context.applicationContext ?: context
        val app = if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            FirebaseApp.getInstance()
        } else {
            FirebaseApp.initializeApp(appContext) ?: return false
        }
        val persistenceKey = app.persistenceKey
        val prefs = appContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
        val committed = prefs.edit().remove(DEBUG_SECRET_KEY).commit()
        clearCachedExchangedAppCheckToken(appContext, persistenceKey)
        metaPrefs.edit().remove(META_DEBUG_TOKEN_SOURCE_KEY).commit()
        val needsRestart = debugProviderCreatedInProcess && activeProcessDebugSecretHash != null
        val current = AppCheckRuntimeState.getSnapshot()
        AppCheckRuntimeState.update(
            current.copy(
                hasStoredDebugToken = false,
                debugTokenSource = DebugTokenSource.NONE,
                requiresProcessRestart = needsRestart,
                lastFailure = null,
                providerInstalled = if (current.providerInstalled.contains("Debug", ignoreCase = true)) {
                    if (needsRestart) "Réinitialisé (redémarrage requis)" else "Debug App Check (à enregistrer)"
                } else {
                    current.providerInstalled
                }
            )
        )
        Log.i(TAG, "Cleared stored App Check debug token and token cache (committed=$committed, needsRestart=$needsRestart).")
        committed
    } catch (e: Exception) {
        Log.e(TAG, "Failed to clear stored App Check debug token: ${e.message}", e)
        false
    }
}

/**
 * Validates, persists synchronously, clears any stale exchanged App Check token cache,
 * and verifies read-back of a user-provided Firebase App Check debug token (Debug builds only).
 * Never logs or exposes the token value.
 */
fun saveDebugAppCheckTokenDetailed(context: Context, rawToken: String): DebugTokenSaveResult {
    if (!BuildConfig.DEBUG) {
        return DebugTokenSaveResult.Failure("Disponible uniquement en build Debug.")
    }
    val cleaned = rawToken.trim()
    when {
        cleaned.isEmpty() ->
            return DebugTokenSaveResult.Invalid("Le champ du jeton debug est vide.")
        cleaned.contains("debug token", ignoreCase = true) || cleaned.contains(':') ->
            return DebugTokenSaveResult.Invalid("Collez uniquement le jeton (ex. UUID), sans texte ni préfixe.")
        cleaned.startsWith('"') || cleaned.endsWith('"') || cleaned.startsWith('\'') || cleaned.endsWith('\'') ->
            return DebugTokenSaveResult.Invalid("Retirez les guillemets autour du jeton debug.")
        cleaned.any { it.isWhitespace() } ->
            return DebugTokenSaveResult.Invalid("Le jeton debug ne doit contenir aucun espace ni retour à la ligne.")
        cleaned.length < 16 ->
            return DebugTokenSaveResult.Invalid("Jeton debug trop court (minimum 16 caractères).")
    }

    return try {
        val appContext = context.applicationContext ?: context
        val app = if (FirebaseApp.getApps(appContext).isNotEmpty()) {
            FirebaseApp.getInstance()
        } else {
            FirebaseApp.initializeApp(appContext)
                ?: return DebugTokenSaveResult.Failure("Firebase n'est pas initialisé.")
        }
        val persistenceKey = app.persistenceKey
        val prefs = appContext.getSharedPreferences(
            "$DEBUG_STORE_PREFIX$persistenceKey",
            Context.MODE_PRIVATE
        )
        val metaPrefs = appContext.getSharedPreferences(META_PREFS_NAME, Context.MODE_PRIVATE)
        val committed = prefs.edit()
            .putString(DEBUG_SECRET_KEY, cleaned)
            .commit()
        val persistedReadBack = prefs.getString(DEBUG_SECRET_KEY, null)
        if (!committed || persistedReadBack != cleaned) {
            return DebugTokenSaveResult.Failure("Impossible de vérifier la sauvegarde locale du jeton debug.")
        }
        clearCachedExchangedAppCheckToken(appContext, persistenceKey)
        metaPrefs.edit()
            .putString(META_DEBUG_TOKEN_SOURCE_KEY, DebugTokenSource.MANUAL.name)
            .commit()

        val savedHash = sha256HexCompact(cleaned)
        // DebugAppCheckProvider caches its secretTask once inside its constructor for the lifetime
        // of the OS process, so a cold restart is required whenever the secret changes at runtime.
        val needsRestart = debugProviderCreatedInProcess && activeProcessDebugSecretHash != savedHash
        val current = AppCheckRuntimeState.getSnapshot()
        AppCheckRuntimeState.update(
            current.copy(
                hasStoredDebugToken = true,
                debugTokenSource = DebugTokenSource.MANUAL,
                requiresProcessRestart = needsRestart,
                lastFailure = null,
                providerInstalled = if (needsRestart) {
                    "Debug Token (Manuel — redémarrage requis)"
                } else {
                    "Debug Token (Manuel)"
                }
            )
        )
        Log.i(
            TAG,
            "Saved App Check debug token securely and verified read-back (length=${cleaned.length}, restartNeeded=$needsRestart)."
        )
        DebugTokenSaveResult.Success(requiresRestart = needsRestart)
    } catch (e: Exception) {
        Log.e(TAG, "Failed to save App Check debug token: ${e.message}", e)
        DebugTokenSaveResult.Failure("Erreur lors de l'enregistrement du jeton debug.")
    }
}

/**
 * Convenience boolean wrapper around [saveDebugAppCheckTokenDetailed].
 */
fun saveDebugAppCheckToken(context: Context, rawToken: String): Boolean =
    saveDebugAppCheckTokenDetailed(context, rawToken) is DebugTokenSaveResult.Success

/**
 * Restarts the app process cleanly so DebugAppCheckProvider constructs fresh and reads
 * the newly saved debug token from SharedPreferences.
 */
fun restartAppProcessForAppCheck(context: Context) {
    if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) {
        return
    }
    val launchIntent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
    val component = launchIntent.component ?: return
    val restartIntent = Intent.makeRestartActivityTask(component).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
    context.startActivity(restartIntent)
    Handler(Looper.getMainLooper()).postDelayed({
        exitProcess(0)
    }, 150L)
}

private fun readRecaptchaSiteKey(context: Context): String? {
    val resId = context.resources.getIdentifier(
        RECAPTCHA_SITE_KEY_RES,
        "string",
        context.packageName
    )
    if (resId == 0) {
        return null
    }
    return context.getString(resId).trim().takeIf { it.isNotBlank() }
}

/**
 * Performs a real Firebase App Check token fetch (no mocking) so users and testers
 * can immediately diagnose HTTP 403 / attestation / Play Services / signature issues on device.
 */
suspend fun probeAppCheckToken(forceRefresh: Boolean = true): AppCheckProbeResult {
    val diag = AppCheckRuntimeState.getSnapshot()
    if (!diag.firebaseInitialized) {
        val report = DiagnosticFailureReport(
            source = "Test App Check",
            cause = Http403Cause.UNKNOWN,
            title = "Firebase non initialisé",
            explanation = diag.lastInitError ?: "Firebase n'est pas initialisé dans cet APK.",
            nextSteps = "Vérifiez app/google-services.json et recompilez l'APK.",
            technicalSummary = "FirebaseNotInitialized"
        )
        AppCheckRuntimeState.recordFailure(report)
        return AppCheckProbeResult.Failure(report)
    }
    if (diag.isConfigPlaceholder) {
        val report = DiagnosticFailureReport(
            source = "Test App Check",
            cause = Http403Cause.API_KEY_INVALID,
            title = "Configuration Firebase invalide",
            explanation = "Clé API ou identifiant projet manquant/factice (projet=${diag.projectId}).",
            nextSteps = "Recompilez l'APK avec le vrai app/google-services.json du projet $EXPECTED_FIREBASE_PROJECT_ID.",
            technicalSummary = "PlaceholderConfig"
        )
        AppCheckRuntimeState.recordFailure(report)
        return AppCheckProbeResult.Failure(report)
    }
    if (diag.requiresProcessRestart) {
        val report = DiagnosticFailureReport(
            source = "Test App Check",
            cause = Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED,
            title = "Redémarrage requis pour activer le nouveau jeton debug",
            explanation = "Le nouveau jeton debug App Check est bien enregistré sur l'appareil, mais le SDK Firebase garde l'ancien jeton en mémoire jusqu'au redémarrage complet du processus.",
            nextSteps = "Appuyez sur « Redémarrer pour activer » dans Profil & Paramètres, puis relancez « Tester App Check ».",
            technicalSummary = "DebugTokenRestartRequired"
        )
        AppCheckRuntimeState.recordFailure(report)
        return AppCheckProbeResult.Failure(report)
    }
    return try {
        val result = FirebaseAppCheck.getInstance().getAppCheckToken(forceRefresh).await()
        if (result.token.isNotBlank()) {
            Log.i(TAG, "App Check probe succeeded (expireTimeMs=${result.expireTimeMillis}).")
            AppCheckRuntimeState.recordSuccess("Test App Check")
            AppCheckProbeResult.Success(
                expireTimeMs = result.expireTimeMillis,
                provider = diag.providerInstalled
            )
        } else {
            val emptyCause = when {
                diag.providerInstalled.contains("Debug", ignoreCase = true) ->
                    Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED
                diag.providerInstalled.contains("Play Integrity", ignoreCase = true) ->
                    Http403Cause.APP_CHECK_PLAY_INTEGRITY_REJECTED
                else ->
                    Http403Cause.APP_CHECK_RECAPTCHA_REJECTED
            }
            val report = DiagnosticFailureReport(
                source = "Test App Check",
                cause = emptyCause,
                title = "HTTP 403 potentiel — Jeton App Check vide",
                explanation = "Firebase App Check a retourné un jeton vide.",
                nextSteps = "Vérifiez votre connexion réseau, Google Play Services, la date/heure du téléphone et la configuration App Check dans Firebase Console.",
                technicalSummary = "EmptyToken"
            )
            AppCheckRuntimeState.recordFailure(report)
            AppCheckProbeResult.Failure(report)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val report = classifyFirebaseFailure(e, diag, source = "Test App Check")
        Log.e(TAG, "App Check probe failed [${report.cause.code}]: ${report.technicalSummary}", e)
        AppCheckRuntimeState.recordFailure(report)
        AppCheckProbeResult.Failure(report)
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
        val certBytes = signatures?.lastOrNull()?.toByteArray() ?: return "" to ""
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

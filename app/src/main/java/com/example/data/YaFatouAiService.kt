package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiHealthResult
import com.example.core.GeminiRuntimeState
import com.example.core.redactSecrets
import com.example.model.AiSpace
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import com.google.firebase.appcheck.FirebaseAppCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val TAG = "YaFatouAiService"
private const val PRIMARY_TIMEOUT_MS = 20_000L
private const val FALLBACK_TIMEOUT_MS = 20_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val HEALTH_CHECK_TIMEOUT_MS = 18_000L
private const val MAX_INLINE_MEDIA_BYTES = 20 * 1024 * 1024

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val SERVER_HTTP_STATUS_REGEX = Regex("\\b(500|502|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val GENAI_CONFIG_NOT_FOUND_PHRASES = listOf(
    "genai config not found",
    "firebase ai logic genai config",
    "config not found",
    "api has not been used",
    "service is disabled",
    "firebasevertexai.googleapis.com has not been used",
    "generativelanguage.googleapis.com has not been used",
    "firebase ai logic is not enabled"
)
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded"
)

private val DEFAULT_SYSTEM_INSTRUCTION = listOf(
    "Tu es YA FATOU AI, un assistant fiable, précis et pédagogique.",
    "1. Réponds par défaut en français simple, clair, naturel et précis (sauf si l'utilisateur demande une autre langue).",
    "2. Ne fabrique jamais de faits, de citations, de chiffres, d'URLs ou de résultats. Si une information est incertaine ou impossible à vérifier, dis-le clairement.",
    "3. Présentation épurée : évite les **, les ### et le LaTeX brut ($...$). Utilise des phrases courtes, des étapes numérotées ou des tirets simples. Réserve ``` uniquement au code informatique.",
    "4. En mathématiques : utilise ², ³, ×, √, ≈, ≠, ≤, ≥, π et présente chaque étape clairement sur sa propre ligne.",
    "5. Va droit à l'essentiel sans phrase d'introduction inutile."
).joinToString("\n")

private val ALLOWED_INLINE_MIMES = setOf(
    "image/jpeg",
    "image/png",
    "image/webp",
    "image/gif",
    "image/heic",
    "image/heif",
    "application/pdf",
    "video/mp4",
    "video/webm",
    "text/plain"
)

/**
 * Guarantees alternating user -> model history with trailing user turn(s) stripped.
 */
internal fun sanitizeChatHistoryPairs(
    historyMessages: List<ChatMessage>,
    maxMessages: Int = 12
): List<Pair<String, String>> {
    val cleaned = mutableListOf<Pair<String, String>>()
    for (msg in historyMessages) {
        val text = msg.content.trim()
        if (text.isBlank()) continue
        val role = if (msg.role == "model") "model" else "user"
        if (cleaned.isNotEmpty() && cleaned.last().first == role) {
            val prev = cleaned.removeAt(cleaned.lastIndex)
            cleaned += role to "${prev.second}\n\n$text"
        } else {
            cleaned += role to text
        }
    }
    while (cleaned.isNotEmpty() && cleaned.first().first != "user") {
        cleaned.removeAt(0)
    }
    while (cleaned.isNotEmpty() && cleaned.last().first != "model") {
        cleaned.removeAt(cleaned.lastIndex)
    }
    val bounded = if (cleaned.size > maxMessages) {
        cleaned.takeLast(maxMessages).toMutableList()
    } else {
        cleaned
    }
    while (bounded.isNotEmpty() && bounded.first().first != "user") {
        bounded.removeAt(0)
    }
    while (bounded.isNotEmpty() && bounded.last().first != "model") {
        bounded.removeAt(bounded.lastIndex)
    }
    return bounded
}

internal fun isGenAiConfigNotFoundMessage(lowerMessage: String): Boolean =
    GENAI_CONFIG_NOT_FOUND_PHRASES.any { phrase -> phrase in lowerMessage }

internal fun isModelOnlyNotFoundFailure(e: Throwable): Boolean {
    if (e is GeminiApiException) {
        return e.code == GeminiErrorCode.MODEL_NOT_FOUND.code && e.httpStatus == 404
    }
    val lower = e.message.orEmpty().lowercase()
    if (isGenAiConfigNotFoundMessage(lower)) return false
    return "404" in lower || ("not found" in lower && "model" in lower)
}

/**
 * Determines whether a Firebase AI Logic exception warrants transient model failover.
 * App Check / HTTP 400 / 401 / 403 / CancellationException must never fail over.
 */
internal fun isTransientFirebaseAiFailure(e: Throwable): Boolean {
    if (e is RequestTimeoutException || e is QuotaExceededException) {
        return true
    }
    if (e is GeminiApiException) {
        return e.code == GeminiErrorCode.QUOTA_EXCEEDED.code ||
            e.code == GeminiErrorCode.UPSTREAM_TIMEOUT.code ||
            e.httpStatus == 429 || e.httpStatus == 503 || e.httpStatus == 504
    }
    if (e is ServerException) {
        val message = e.message.orEmpty().lowercase()
        if (
            "app check" in message ||
            "appcheck" in message ||
            "attestation" in message ||
            "unauthenticated" in message ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)
        ) {
            return false
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
}

/**
 * Determines whether a bounded single-pass fallback should advance to the next distinct
 * supported model. Never advances on App Check, 400/401/403, or project-level genai-config 404.
 */
internal fun shouldTryNextFallbackModel(e: Throwable): Boolean {
    if (e is TimeoutCancellationException) return true
    if (e is GeminiApiException) {
        return when (e.code) {
            GeminiErrorCode.APP_CHECK_ERROR.code,
            GeminiErrorCode.PERMISSION_DENIED.code,
            GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code,
            GeminiErrorCode.BAD_REQUEST.code,
            GeminiErrorCode.SSL_ERROR.code,
            GeminiErrorCode.NETWORK_ERROR.code -> false
            else -> isTransientFirebaseAiFailure(e) || isModelOnlyNotFoundFailure(e)
        }
    }
    val lower = e.message.orEmpty().lowercase()
    if ("app check" in lower || "appcheck" in lower || "attestation" in lower || "unauthenticated" in lower || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lower)) {
        return false
    }
    if (isGenAiConfigNotFoundMessage(lower)) return false
    return isTransientFirebaseAiFailure(e) || isModelOnlyNotFoundFailure(e)
}

private const val MAX_DIAGNOSTIC_DETAIL_LEN = 280

private val API_ERROR_CODE_REGEX = Regex("\\bcode\\s*[:=]\\s*(\\d{3})\\b", RegexOption.IGNORE_CASE)
private val HTTP_STATUS_CODE_REGEX = Regex("\\bhttp\\s*[:/-]?\\s*(\\d{3})\\b", RegexOption.IGNORE_CASE)
private val API_ERROR_BODY_REGEX = Regex("\\bbody\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)

internal fun extractAppCheckHttpStatus(raw: String): Int {
    val lower = raw.lowercase()
    API_ERROR_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    HTTP_STATUS_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    return when {
        Regex("\\b401\\b").containsMatchIn(lower) || "unauthenticated" in lower -> 401
        Regex("\\b403\\b").containsMatchIn(lower) || "permission_denied" in lower || "forbidden" in lower -> 403
        Regex("\\b400\\b").containsMatchIn(lower) || "invalid argument" in lower -> 400
        Regex("\\b429\\b").containsMatchIn(lower) || "too many attempts" in lower || "resource_exhausted" in lower -> 429
        Regex("\\b503\\b").containsMatchIn(lower) || "service unavailable" in lower -> 503
        Regex("\\b504\\b").containsMatchIn(lower) -> 504
        Regex("\\b500\\b").containsMatchIn(lower) -> 500
        else -> 0
    }
}

internal fun isReplayAppCheckMessage(lower: String): Boolean =
    "replay" in lower ||
        "already been consumed" in lower ||
        "already consumed" in lower ||
        "token has already been used" in lower ||
        "limited-use" in lower ||
        "limited_use" in lower ||
        "single-use" in lower

internal fun isInvalidAppCheckTokenMessage(lower: String): Boolean =
    "app check token is invalid" in lower ||
        "invalid app check token" in lower ||
        "app check token expired" in lower ||
        "token is invalid" in lower

internal fun isAppCheckExchangeMessage(lower: String): Boolean =
    "error returned from api" in lower ||
        "app attestation failed" in lower ||
        "exchangerecaptcha" in lower ||
        "exchangedebug" in lower

internal fun resolveAppCheckErrorEndpoint(raw: String, fromProbe: Boolean): String {
    if (fromProbe) return GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
    val lower = raw.lowercase()
    return if (isAppCheckExchangeMessage(lower) || "no appcheckprovider installed" in lower || "too many attempts" in lower) {
        GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
    } else {
        GeminiDirectDefaults.AI_ENDPOINT_URL
    }
}

internal fun detectAppCheckFailureStep(e: Throwable, raw: String): String {
    val chain = generateSequence(e) { it.cause }.take(4).toList()
    val classNames = chain.joinToString(" ") { it::class.java.name }
    val lower = raw.lowercase()
    return when {
        "IntegrityServiceException" in classNames || "play.core.integrity" in classNames ->
            "Attestation Play Integrity (utilisée par reCAPTCHA Enterprise)"
        "RecaptchaException" in classNames || "com.google.android.recaptcha" in classNames ->
            "Génération du jeton reCAPTCHA Enterprise (SDK client)"
        "no appcheckprovider installed" in lower ->
            "Initialisation du fournisseur App Check"
        "too many attempts" in lower ->
            "Limitation locale RetryManager (App Check)"
        isReplayAppCheckMessage(lower) ->
            "Protection anti-rejeu App Check (jeton à usage limité)"
        isAppCheckExchangeMessage(lower) ->
            "Échange du jeton App Check (firebaseappcheck.googleapis.com)"
        isInvalidAppCheckTokenMessage(lower) ->
            "Vérification du jeton App Check (firebasevertexai.googleapis.com)"
        e is TimeoutCancellationException || e is SocketTimeoutException || e is RequestTimeoutException ->
            "Validation du jeton App Check (délai dépassé)"
        else ->
            "Obtention du jeton Firebase App Check"
    }
}

internal fun extractBackendErrorBody(raw: String): String? =
    API_ERROR_BODY_REGEX.find(raw.replace(Regex("\\s+"), " ").trim())
        ?.groupValues?.getOrNull(1)
        ?.let(::redactSecrets)
        ?.trim()
        ?.take(200)
        ?.takeIf { it.isNotBlank() }

internal fun formatSanitizedDiagnosticDetail(e: Throwable, raw: String): String {
    val cleanRaw = redactSecrets(raw.replace(Regex("\\s+"), " ").trim())
        .take(MAX_DIAGNOSTIC_DETAIL_LEN)
    val typeName = e::class.java.simpleName.ifBlank { "Exception" }
    val parts = mutableListOf(if (cleanRaw.isNotBlank()) "[$typeName] $cleanRaw" else "[$typeName]")
    var prevMsg = cleanRaw
    var cause = e.cause
    var depth = 0
    val visited = mutableSetOf<Throwable>(e)
    while (cause != null && depth < 3 && visited.add(cause)) {
        val causeType = cause::class.java.simpleName.ifBlank { "Throwable" }
        val causeMsg = redactSecrets(cause.message.orEmpty().replace(Regex("\\s+"), " ").trim())
            .take(160)
        parts += if (causeMsg.isNotBlank() && causeMsg != prevMsg) {
            "cause: [$causeType] $causeMsg"
        } else {
            "cause: [$causeType]"
        }
        prevMsg = causeMsg
        cause = cause.cause
        depth++
    }
    return parts.joinToString(" | ")
}

internal fun formatDiagnosticContext(
    appCheckState: AppCheckDiagnosticSnapshot,
    modelName: String?,
    endpoint: String,
    httpStatus: Int,
    step: String? = null
): String {
    val variant = if (appCheckState.isDebugBuild) "Debug" else "Release"
    val model = modelName?.takeIf { it.isNotBlank() } ?: "inconnu"
    val stepPart = step?.takeIf { it.isNotBlank() }?.let { "Étape : $it · " }.orEmpty()
    val httpPart = if (httpStatus > 0) " · HTTP $httpStatus" else " · Sans code HTTP (erreur SDK client)"
    return "${stepPart}Fournisseur : ${appCheckState.providerName} ($variant) · Modèle : $model · Endpoint : $endpoint$httpPart."
}

internal fun buildAppCheckGuidance(
    appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot()
): String = when {
    !appCheckState.initialized ->
        "App Check n'est pas initialisé (${appCheckState.initError ?: "erreur inconnue"}). Vérifiez google-services.json et firebase_applet_config.xml."
    appCheckState.isDebugBuild && !appCheckState.debugTokenFromIntent ->
        "Mode Debug (DebugAppCheckProvider) sans jeton de lancement : cet APK Debug utilise un jeton local non enregistré. Utilisez la variante Release signée (reCAPTCHA Enterprise / Fraud Defense) ou enregistrez le jeton local dans Firebase Console → App Check → Apps → com.aistudio.yafatouai.x9k4mv → Manage debug tokens."
    appCheckState.isDebugBuild ->
        "Vérifiez que le jeton de débogage est bien enregistré dans Firebase Console → App Check → Apps → com.aistudio.yafatouai.x9k4mv → Manage debug tokens."
    !appCheckState.recaptchaKeyPresent ->
        "La ressource recaptcha_site_key est absente, vide ou encore en placeholder dans firebase_applet_config.xml."
    else ->
        "Vérifiez la clé Android Fraud Defense (reCAPTCHA Enterprise) pour com.aistudio.yafatouai.x9k4mv (package, empreintes SHA-1/SHA-256 Release et API reCAPTCHA Enterprise activée) ainsi que l'activation Firebase AI Logic."
}

internal fun mapAppCheckProbeFailure(
    e: Throwable,
    appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot(),
    modelName: String? = null
): GeminiApiException {
    if (e is GeminiApiException) return e
    val raw = redactSecrets(e.message.orEmpty().trim())
    val lower = raw.lowercase()
    return when {
        e is UnknownHostException || "unable to resolve host" in lower || "dns" in lower ->
            mapFirebaseAiException(e, appCheckState, modelName = modelName)
        e is SSLException || "ssl" in lower ->
            mapFirebaseAiException(e, appCheckState, modelName = modelName)
        e is IOException ->
            mapFirebaseAiException(e, appCheckState, modelName = modelName)
        e is TimeoutCancellationException || e is SocketTimeoutException || e is RequestTimeoutException -> {
            val diag = formatDiagnosticContext(
                appCheckState = appCheckState,
                modelName = modelName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                httpStatus = 504,
                step = detectAppCheckFailureStep(e, raw)
            )
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = 504,
                message = "Délai dépassé lors de la validation Firebase App Check. ${buildAppCheckGuidance(appCheckState)} $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            )
        }
        else -> {
            val status = extractAppCheckHttpStatus(raw)
            val step = detectAppCheckFailureStep(e, raw)
            val endpoint = resolveAppCheckErrorEndpoint(raw, fromProbe = true)
            val backendCause = extractBackendErrorBody(raw)?.let { " Cause backend : $it." }.orEmpty()
            val statusHeadline = if (status > 0) "(HTTP $status)" else "(erreur SDK client, sans code HTTP)"
            val diag = formatDiagnosticContext(
                appCheckState = appCheckState,
                modelName = modelName,
                endpoint = endpoint,
                httpStatus = status,
                step = step
            )
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = status,
                message = "Validation du jeton Firebase App Check refusée $statusHeadline. ${buildAppCheckGuidance(appCheckState)} $diag$backendCause Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e,
                endpoint = endpoint
            )
        }
    }
}

internal fun mapFirebaseAiException(
    e: Throwable,
    appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot(),
    modelName: String? = null
): GeminiApiException {
    if (e is GeminiApiException) return e
    val raw = redactSecrets(e.message.orEmpty().trim())
    val lower = raw.lowercase()
    val modelInfo = modelName?.takeIf { it.isNotBlank() }?.let { "Modèle : $it · " }.orEmpty()
    val serverStatus = SERVER_HTTP_STATUS_REGEX.find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val isAppCheckError = "app check" in lower ||
        "appcheck" in lower ||
        "attestation" in lower ||
        "firebaseappcheck" in lower ||
        isReplayAppCheckMessage(lower)
    val effectiveEndpoint = if (isAppCheckError) {
        resolveAppCheckErrorEndpoint(raw, fromProbe = false)
    } else {
        GeminiDirectDefaults.AI_ENDPOINT_URL
    }
    return when {
        e is UnknownHostException || "unable to resolve host" in lower || "dns" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                message = "Service Firebase AI Logic introuvable (DNS). Vérifiez votre connexion Internet.",
                cause = e
            )
        e is SSLException || "ssl" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.SSL_ERROR.code,
                message = "Connexion sécurisée HTTPS (SSL) impossible. Vérifiez la date et l'heure du téléphone.",
                cause = e
            )
        e is TimeoutCancellationException || e is SocketTimeoutException || e is RequestTimeoutException -> {
            val diag = formatDiagnosticContext(
                appCheckState = appCheckState,
                modelName = modelName,
                endpoint = effectiveEndpoint,
                httpStatus = 504,
                step = "Appel Firebase AI Logic / Gemini"
            )
            GeminiApiException(
                code = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
                httpStatus = 504,
                message = "Le modèle Gemini a mis trop de temps à répondre (délai dépassé). Réessayez. $diag",
                cause = e
            )
        }
        isAppCheckError -> {
            val status = extractAppCheckHttpStatus(raw)
            val step = detectAppCheckFailureStep(e, raw)
            val backendCause = extractBackendErrorBody(raw)?.let { " Cause backend : $it." }.orEmpty()
            val statusHeadline = if (status > 0) "(HTTP $status)" else "(erreur SDK client, sans code HTTP)"
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = step)
            val replayNote = if (isReplayAppCheckMessage(lower)) {
                " Mode jeton à usage limité (Replay Protection) actif côté client."
            } else {
                ""
            }
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = status,
                message = "Vérification Firebase App Check refusée $statusHeadline.$replayNote ${buildAppCheckGuidance(appCheckState)} $diag$backendCause Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e,
                endpoint = effectiveEndpoint
            )
        }
        e is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower || "rate limit" in lower -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 429, step = "Appel Firebase AI Logic / Gemini")
            GeminiApiException(
                code = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = 429,
                message = "Quota temporaire Gemini atteint (HTTP 429). Patientez quelques instants et réessayez. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        isGenAiConfigNotFoundMessage(lower) -> {
            val status = if ("403" in lower || "permission_denied" in lower) 403 else 404
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = "Configuration Firebase AI Logic")
            runCatching {
                Log.e(
                    TAG,
                    "AI Logic config/API error (HTTP $status) on project=${GeminiDirectDefaults.FIREBASE_PROJECT_ID} " +
                        "backend=${GeminiDirectDefaults.AI_PROVIDER_LABEL} provider=${appCheckState.providerName} endpoint=$effectiveEndpoint"
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code,
                httpStatus = status,
                message = "Configuration ou API Firebase AI Logic désactivée/introuvable sur le projet Firebase configuré (HTTP $status). Vérifiez l'activation du service AI Logic. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        "401" in lower || "unauthenticated" in lower -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 401, step = "Appel Firebase AI Logic / Gemini")
            runCatching {
                Log.e(
                    TAG,
                    "HTTP 401 on project=${GeminiDirectDefaults.FIREBASE_PROJECT_ID} " +
                        "provider=${appCheckState.providerName} model=${modelName ?: "unknown"} endpoint=$effectiveEndpoint"
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = 401,
                message = "Authentification refusée par Firebase AI Logic (HTTP 401). Vérifiez la validité du jeton App Check et la configuration du projet Firebase. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        "403" in lower || "permission_denied" in lower || "forbidden" in lower -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 403, step = "Appel Firebase AI Logic / Gemini")
            runCatching {
                Log.e(
                    TAG,
                    "HTTP 403 on project=${GeminiDirectDefaults.FIREBASE_PROJECT_ID} " +
                        "provider=${appCheckState.providerName} model=${modelName ?: "unknown"} endpoint=$effectiveEndpoint"
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = 403,
                message = "Accès refusé par Firebase AI Logic (HTTP 403). Vérifiez l'activation AI Logic et App Check sur le projet Firebase. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        "404" in lower || "not found" in lower -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 404)
            runCatching {
                Log.e(
                    TAG,
                    "Model not found (HTTP 404) ${modelInfo}project=${GeminiDirectDefaults.FIREBASE_PROJECT_ID} " +
                        "backend=${GeminiDirectDefaults.AI_PROVIDER_LABEL} provider=${appCheckState.providerName} endpoint=$effectiveEndpoint"
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.MODEL_NOT_FOUND.code,
                httpStatus = 404,
                message = "Modèle Gemini indisponible via Firebase AI Logic (HTTP 404). $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        "400" in lower || "invalid argument" in lower -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 400)
            GeminiApiException(
                code = GeminiErrorCode.BAD_REQUEST.code,
                httpStatus = 400,
                message = "Requête refusée par Firebase AI Logic (HTTP 400). $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        serverStatus != null || "internal" in lower || "bad gateway" in lower || "service unavailable" in lower -> {
            val code = serverStatus ?: 500
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, code)
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = code,
                message = "Erreur serveur Firebase AI Logic / Gemini (HTTP $code). Réessayez dans quelques instants. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        e is IOException ->
            GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                message = "Erreur réseau vers Firebase AI Logic : ${raw.ifBlank { "connexion interrompue" }}.",
                cause = e
            )
        else -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 500)
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = 500,
                message = "Erreur Firebase AI Logic inattendue (HTTP 500). $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
    }
}

open class YaFatouAiService(
    private val primaryModelName: String = GeminiDirectDefaults.PRIMARY_MODEL,
    private val fallbackModelName: String = GeminiDirectDefaults.FALLBACK_MODEL,
    private val secondaryFallbackModelName: String = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL,
    private val imageModelName: String = GeminiDirectDefaults.IMAGE_MODEL
) {
    private val systemContent: Content by lazy {
        content { text(DEFAULT_SYSTEM_INSTRUCTION) }
    }

    // Explicitly bind Google AI (Gemini Developer API) via https://firebasevertexai.googleapis.com
    // with limited-use App Check tokens enabled so Replay Protection is supported when enforced.
    private val firebaseAi by lazy {
        Firebase.ai(
            backend = GenerativeBackend.googleAI(),
            useLimitedUseAppCheckTokens = true
        )
    }

    private fun createTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        firebaseAi.generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            systemInstruction = systemContent
        )

    // Lazy initialization ensures Firebase.ai is only evaluated after App Check is configured.
    private val primaryLowModel by lazy {
        // gemini-4-hydrogen rejects ThinkingLevel.MINIMAL with HTTP 400; LOW minimizes latency safely.
        createTextModel(modelName = primaryModelName, level = ThinkingLevel.LOW)
    }

    private val primaryMediumModel by lazy {
        createTextModel(modelName = primaryModelName, level = ThinkingLevel.MEDIUM)
    }

    private val fallbackLiteModel by lazy {
        createTextModel(modelName = fallbackModelName, level = ThinkingLevel.MINIMAL)
    }

    private val secondaryFallbackModel by lazy {
        // gemini-3.8-flash rejects ThinkingLevel.MINIMAL with HTTP 400; LOW minimizes latency safely.
        createTextModel(modelName = secondaryFallbackModelName, level = ThinkingLevel.LOW)
    }

    private val imageGenModel by lazy {
        firebaseAi.generativeModel(
            modelName = imageModelName,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun modelGetterForName(modelName: String): () -> GenerativeModel = when (modelName) {
        fallbackModelName -> ({ fallbackLiteModel })
        secondaryFallbackModelName -> ({ secondaryFallbackModel })
        else -> ({ primaryLowModel })
    }

    private fun buildUserContent(
        promptText: String,
        attachment: MediaAttachment?
    ): Content = content("user") {
        if (attachment != null) {
            val displayName = attachment.displayName.take(160)
            val mimeType = attachment.mimeType.trim().lowercase()
            if (attachment.kind == AttachmentKind.CODE_OR_TEXT) {
                val extracted = attachment.extractedText.orEmpty().take(200_000)
                if (extracted.isNotBlank()) {
                    text("=== FICHIER JOINT : $displayName (${mimeType.ifBlank { "text/plain" }}) ===\n$extracted\n=== FIN DU FICHIER ===\n")
                }
            } else {
                val bytes = attachment.inlineBytes
                if (bytes != null && bytes.isNotEmpty()) {
                    if (mimeType !in ALLOWED_INLINE_MIMES) {
                        throw GeminiApiException(
                            code = GeminiErrorCode.UNSUPPORTED_MIME.code,
                            httpStatus = 400,
                            message = "Type de fichier non pris en charge par Gemini : ${mimeType.ifBlank { "inconnu" }}."
                        )
                    }
                    if (bytes.size > MAX_INLINE_MEDIA_BYTES) {
                        throw GeminiApiException(
                            code = GeminiErrorCode.BAD_REQUEST.code,
                            httpStatus = 413,
                            message = "Fichier trop volumineux (${bytes.size / (1024 * 1024)} Mo). Limite maximale : 20 Mo."
                        )
                    }
                    if (mimeType.startsWith("image/")) {
                        val decoded = try {
                            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        } catch (_: OutOfMemoryError) {
                            null
                        } catch (_: Exception) {
                            null
                        }
                        if (decoded != null) {
                            image(decoded)
                        } else {
                            inlineData(bytes, mimeType)
                        }
                    } else {
                        inlineData(bytes, mimeType)
                    }
                }
            }
        }
        text(promptText)
    }

    private suspend fun runWithFallback(
        reasoningMode: ReasoningMode,
        sourceLabel: String,
        block: suspend (model: GenerativeModel, modelName: String) -> String
    ): String {
        val primaryGetter: () -> GenerativeModel =
            if (reasoningMode == ReasoningMode.DEEP) ({ primaryMediumModel }) else ({ primaryLowModel })
        val rawAttempts: List<Pair<() -> GenerativeModel, Pair<String, Long>>> =
            if (reasoningMode == ReasoningMode.FAST) {
                listOf(
                    { fallbackLiteModel } to (fallbackModelName to PRIMARY_TIMEOUT_MS),
                    { primaryLowModel } to (primaryModelName to FALLBACK_TIMEOUT_MS),
                    { secondaryFallbackModel } to (secondaryFallbackModelName to FALLBACK_TIMEOUT_MS)
                )
            } else {
                listOf(
                    primaryGetter to (primaryModelName to PRIMARY_TIMEOUT_MS),
                    { fallbackLiteModel } to (fallbackModelName to FALLBACK_TIMEOUT_MS),
                    { secondaryFallbackModel } to (secondaryFallbackModelName to FALLBACK_TIMEOUT_MS)
                )
            }
        // Single-pass deduplicated chain: each supported model is tried at most once (no loops).
        val seen = mutableSetOf<String>()
        val attempts = rawAttempts.filter { (_, meta) -> seen.add(meta.first) }
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val firstModelName = attempts.firstOrNull()?.second?.first

        // Pre-flight App Check probe prevents firebase-ai 18.1.0 from timing out at 10s
        // and silently sending a dummy error token inside X-Firebase-AppCheck.
        probeAppCheckToken().exceptionOrNull()?.let { probeError ->
            val mapped = mapAppCheckProbeFailure(probeError, appCheckSnap, modelName = firstModelName)
            runCatching {
                Log.e(
                    TAG,
                    "Blocking Gemini request before firebase-ai dispatch: " +
                        "provider=${appCheckSnap.providerName} model=${firstModelName ?: "unknown"} " +
                        "endpoint=${GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL} http=${mapped.httpStatus}"
                )
            }
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = firstModelName,
                attestationProvider = appCheckSnap.providerName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            )
            throw mapped
        }

        var lastError: Exception? = null
        var lastModelName: String? = null
        for (index in attempts.indices) {
            val (modelGetter, meta) = attempts[index]
            val (modelName, timeoutMs) = meta
            lastModelName = modelName
            try {
                val result = withTimeout(timeoutMs) {
                    block(modelGetter(), modelName)
                }
                if (result.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess(
                        source = sourceLabel,
                        model = modelName,
                        attestationProvider = appCheckSnap.providerName,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                    )
                    return result
                }
                throw GeminiApiException(
                    code = GeminiErrorCode.EMPTY_RESPONSE.code,
                    message = "Réponse vide reçue du modèle Gemini ($modelName)."
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Firebase AI model $modelName timed out after ${timeoutMs}ms (attempt ${index + 1}/${attempts.size})", e)
                lastError = e
                if (index == attempts.lastIndex) {
                    val currentSnap = AppCheckDiagnosticState.getSnapshot()
                    val mapped = mapFirebaseAiException(e, currentSnap, modelName = modelName)
                    GeminiRuntimeState.recordError(
                        code = mapped.code,
                        message = mapped.message,
                        httpStatus = mapped.httpStatus,
                        model = modelName,
                        attestationProvider = currentSnap.providerName,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                    )
                    throw mapped
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val currentSnap = AppCheckDiagnosticState.getSnapshot()
                Log.e(
                    TAG,
                    "Firebase AI model $modelName failed (attempt ${index + 1}/${attempts.size}, " +
                        "backend=${GeminiDirectDefaults.AI_PROVIDER_LABEL}, " +
                        "endpoint=${GeminiDirectDefaults.AI_ENDPOINT_URL}, " +
                        "provider=${currentSnap.providerName}, " +
                        "debugTokenFromIntent=${currentSnap.debugTokenFromIntent}) " +
                        formatSanitizedDiagnosticDetail(e, e.message.orEmpty()),
                    e
                )
                if (index == attempts.lastIndex || !shouldTryNextFallbackModel(e)) {
                    val mapped = mapFirebaseAiException(e, currentSnap, modelName = modelName)
                    val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
                    GeminiRuntimeState.recordError(
                        code = mapped.code,
                        message = mapped.message,
                        httpStatus = mapped.httpStatus,
                        model = modelName,
                        attestationProvider = currentSnap.providerName,
                        endpoint = endpoint
                    )
                    throw mapped
                }
                Log.w(TAG, "Advancing to next supported model after recoverable error on $modelName.")
                lastError = e
            }
        }
        val currentSnap = AppCheckDiagnosticState.getSnapshot()
        val mapped = mapFirebaseAiException(
            lastError ?: IllegalStateException("Aucune réponse générée par Firebase AI Logic."),
            currentSnap,
            modelName = lastModelName
        )
        val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
        GeminiRuntimeState.recordError(
            code = mapped.code,
            message = mapped.message,
            httpStatus = mapped.httpStatus,
            model = lastModelName,
            attestationProvider = currentSnap.providerName,
            endpoint = endpoint
        )
        throw mapped
    }

    /**
     * Non-bypassing pre-flight probe that checks whether Firebase App Check can issue a token
     * without ever returning, storing, or logging the token value itself.
     */
    open suspend fun probeAppCheckToken(): Result<Unit> = try {
        val appOptions = runCatching { com.google.firebase.FirebaseApp.getInstance().options }.getOrNull()
        val activeProjectId = appOptions?.projectId.orEmpty()
        if (activeProjectId.isNotBlank() && activeProjectId != GeminiDirectDefaults.FIREBASE_PROJECT_ID) {
            Log.e(
                TAG,
                "Firebase projectId mismatch: active=$activeProjectId expected=${GeminiDirectDefaults.FIREBASE_PROJECT_ID}"
            )
        }
        withTimeout(HEALTH_CHECK_TIMEOUT_MS) {
            suspendCancellableCoroutine<Unit> { cont ->
                FirebaseAppCheck.getInstance().getAppCheckToken(false)
                    .addOnSuccessListener {
                        if (cont.isActive) cont.resume(Unit)
                    }
                    .addOnFailureListener { error ->
                        if (cont.isActive) cont.resumeWithException(error)
                    }
                    .addOnCanceledListener {
                        if (cont.isActive) cont.cancel()
                    }
            }
        }
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        Log.i(
            TAG,
            "App Check pre-flight probe succeeded (provider=${appCheckSnap.providerName}, project=$activeProjectId, limitedUseTokens=true)."
        )
        Result.success(Unit)
    } catch (e: CancellationException) {
        if (e is TimeoutCancellationException) {
            val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
            Log.e(
                TAG,
                "App Check pre-flight probe timed out (provider=${appCheckSnap.providerName}).",
                e
            )
            Result.failure(e)
        } else {
            throw e
        }
    } catch (e: Exception) {
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val step = detectAppCheckFailureStep(e, e.message.orEmpty())
        val status = extractAppCheckHttpStatus(e.message.orEmpty())
        Log.e(
            TAG,
            "App Check pre-flight probe failed (step=$step, http=$status, " +
                "provider=${appCheckSnap.providerName}, " +
                "debugTokenFromIntent=${appCheckSnap.debugTokenFromIntent}, " +
                "recaptchaKeyPresent=${appCheckSnap.recaptchaKeyPresent}) " +
                formatSanitizedDiagnosticDetail(e, e.message.orEmpty()),
            e
        )
        Result.failure(e)
    }

    open suspend fun pingHealthModel(): String =
        fallbackLiteModel.generateContent("Réponds uniquement : OK").text.orEmpty().trim()

    open suspend fun pingModel(modelName: String): String =
        if (modelName == fallbackModelName) {
            pingHealthModel()
        } else {
            modelGetterForName(modelName)().generateContent("Réponds uniquement : OK").text.orEmpty().trim()
        }

    open suspend fun checkConnection(): GeminiHealthResult {
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val appCheckProbe = probeAppCheckToken()
        appCheckProbe.exceptionOrNull()?.let { probeError ->
            val mapped = mapAppCheckProbeFailure(probeError, appCheckSnap, modelName = fallbackModelName)
            GeminiRuntimeState.recordConnectionCheck(
                reachable = false,
                primaryModel = primaryModelName,
                fallbackModel = fallbackModelName,
                imageModel = imageModelName,
                errorCode = mapped.code,
                errorMessage = mapped.message,
                httpStatus = mapped.httpStatus,
                attestationProvider = appCheckSnap.providerName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            )
            return GeminiHealthResult.NotReady(mapped.code, mapped.message, mapped.httpStatus)
        }

        // Single-pass bounded probe across distinct supported models (never loops).
        val probeModels = listOf(fallbackModelName, primaryModelName, secondaryFallbackModelName).distinct()
        var lastMapped: GeminiApiException? = null
        val failedModels = mutableListOf<String>()

        for (index in probeModels.indices) {
            val candidateModel = probeModels[index]
            try {
                val responseText = withTimeout(HEALTH_CHECK_TIMEOUT_MS) {
                    pingModel(candidateModel)
                }
                if (responseText.isBlank()) {
                    val errMsg = "Réponse vide reçue lors du test Firebase AI Logic (modèle $candidateModel)."
                    GeminiRuntimeState.recordConnectionCheck(
                        reachable = false,
                        primaryModel = primaryModelName,
                        fallbackModel = fallbackModelName,
                        imageModel = imageModelName,
                        errorCode = GeminiErrorCode.EMPTY_RESPONSE.code,
                        errorMessage = errMsg,
                        httpStatus = 500,
                        attestationProvider = appCheckSnap.providerName,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                    )
                    return GeminiHealthResult.NotReady(GeminiErrorCode.EMPTY_RESPONSE.code, errMsg, 500)
                }
                Log.i(
                    TAG,
                    "Firebase AI health check succeeded with model=$candidateModel " +
                        "(backend=${GeminiDirectDefaults.AI_PROVIDER_LABEL}, tried=${failedModels + candidateModel})."
                )
                GeminiRuntimeState.recordConnectionCheck(
                    reachable = true,
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName,
                    activeModel = candidateModel,
                    httpStatus = 200,
                    attestationProvider = appCheckSnap.providerName,
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                )
                return GeminiHealthResult.Ready(
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName,
                    activeModel = candidateModel
                )
            } catch (e: CancellationException) {
                if (e is TimeoutCancellationException) {
                    currentCoroutineContext().ensureActive()
                    val mapped = mapFirebaseAiException(e, appCheckSnap, modelName = candidateModel)
                    Log.w(TAG, "Health check timed out on $candidateModel (${index + 1}/${probeModels.size})")
                    failedModels += "$candidateModel(timeout)"
                    lastMapped = mapped
                    if (index == probeModels.lastIndex) break
                } else {
                    throw e
                }
            } catch (e: Exception) {
                val mapped = mapFirebaseAiException(e, appCheckSnap, modelName = candidateModel)
                Log.e(
                    TAG,
                    "Firebase AI health check failed on model=$candidateModel " +
                        "code=${mapped.code} http=${mapped.httpStatus} " +
                        "(provider=${appCheckSnap.providerName}) " +
                        formatSanitizedDiagnosticDetail(e, e.message.orEmpty()),
                    e
                )
                failedModels += "$candidateModel(${mapped.httpStatus.takeIf { it > 0 } ?: mapped.code})"
                lastMapped = mapped
                if (index == probeModels.lastIndex || !shouldTryNextFallbackModel(e)) {
                    break
                }
                Log.w(TAG, "Health check advancing to next supported model after error on $candidateModel.")
            }
        }

        val finalError = lastMapped ?: GeminiApiException(
            code = GeminiErrorCode.SERVER_ERROR.code,
            httpStatus = 500,
            message = "Aucun modèle Gemini disponible via Firebase AI Logic."
        )
        val finalMessage = if (failedModels.size > 1) {
            "${finalError.message} (Modèles testés : ${failedModels.joinToString(", ")})"
        } else {
            finalError.message
        }
        val finalEndpoint = finalError.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
        GeminiRuntimeState.recordConnectionCheck(
            reachable = false,
            primaryModel = primaryModelName,
            fallbackModel = fallbackModelName,
            imageModel = imageModelName,
            errorCode = finalError.code,
            errorMessage = finalMessage,
            httpStatus = finalError.httpStatus,
            attestationProvider = appCheckSnap.providerName,
            endpoint = finalEndpoint
        )
        return GeminiHealthResult.NotReady(finalError.code, finalMessage, finalError.httpStatus)
    }

    open suspend fun streamChatTurn(
        historyMessages: List<ChatMessage>,
        userText: String,
        attachment: MediaAttachment?,
        webContext: String?,
        space: AiSpace,
        language: String,
        reasoningMode: ReasoningMode,
        onStreamChunk: (String) -> Unit
    ): String {
        val historyContents = sanitizeChatHistoryPairs(historyMessages).map { (role, text) ->
            content(role) { text(text) }
        }
        val promptLines = buildList {
            add("[Espace: ${space.name} | Langue: $language]")
            if (!webContext.isNullOrBlank()) {
                add(webContext.trim().take(20_000))
                add("Synthétise la réponse à partir de ces sources récentes et indique les numéros [1], [2]. Si une donnée manque, dis-le clairement.")
            }
            add(userText)
        }
        val userContent = buildUserContent(promptLines.joinToString("\n"), attachment)

        return runWithFallback(
            reasoningMode = reasoningMode,
            sourceLabel = "Chat Gemini"
        ) { model, _ ->
            val chat = model.startChat(history = historyContents)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
    }

    open suspend fun streamSinglePrompt(
        promptText: String,
        attachment: MediaAttachment? = null,
        reasoningMode: ReasoningMode = ReasoningMode.BALANCED,
        onStreamChunk: (String) -> Unit
    ): String {
        val userContent = buildUserContent(promptText, attachment)
        return runWithFallback(
            reasoningMode = reasoningMode,
            sourceLabel = "Génération IA"
        ) { model, _ ->
            val accumulated = StringBuilder()
            model.generateContentStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            accumulated.toString().trim()
        }
    }

    open suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        probeAppCheckToken().exceptionOrNull()?.let { probeError ->
            val mapped = mapAppCheckProbeFailure(probeError, appCheckSnap, modelName = imageModelName)
            runCatching {
                Log.e(
                    TAG,
                    "Blocking image request before firebase-ai dispatch: " +
                        "provider=${appCheckSnap.providerName} model=$imageModelName " +
                        "endpoint=${GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL} http=${mapped.httpStatus}"
                )
            }
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = imageModelName,
                attestationProvider = appCheckSnap.providerName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            )
            throw mapped
        }
        return try {
            val bitmap = withTimeout(IMAGE_TIMEOUT_MS) {
                val response = if (referenceBitmap != null) {
                    imageGenModel.generateContent(
                        content {
                            image(referenceBitmap)
                            text(prompt)
                        }
                    )
                } else {
                    imageGenModel.generateContent(prompt)
                }
                response.candidates.firstOrNull()
                    ?.content?.parts?.filterIsInstance<ImagePart>()
                    ?.firstOrNull()?.image
            }
            if (bitmap != null) {
                GeminiRuntimeState.recordSuccess(
                    source = "Image IA",
                    model = imageModelName,
                    attestationProvider = appCheckSnap.providerName,
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                )
            }
            bitmap
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                val currentSnap = AppCheckDiagnosticState.getSnapshot()
                val mapped = mapFirebaseAiException(e, currentSnap, modelName = imageModelName)
                GeminiRuntimeState.recordError(
                    code = mapped.code,
                    message = mapped.message,
                    httpStatus = mapped.httpStatus,
                    model = imageModelName,
                    attestationProvider = currentSnap.providerName,
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                )
                throw mapped
            }
            throw e
        } catch (e: Exception) {
            val currentSnap = AppCheckDiagnosticState.getSnapshot()
            val mapped = mapFirebaseAiException(e, currentSnap, modelName = imageModelName)
            val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
            Log.e(
                TAG,
                "Firebase AI image generation failed model=$imageModelName " +
                    "provider=${currentSnap.providerName} endpoint=$endpoint http=${mapped.httpStatus} " +
                    "[${e::class.java.simpleName}]",
                e
            )
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = imageModelName,
                attestationProvider = currentSnap.providerName,
                endpoint = endpoint
            )
            throw mapped
        }
    }
}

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
import com.google.firebase.ai.type.GenerateContentResponse
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.TextPart
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"
private const val PERF_TAG = "YaFatouPerf"
private const val FAST_TIMEOUT_MS = 20_000L
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 20_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val HEALTH_CHECK_TIMEOUT_MS = 20_000L
private const val STREAM_COMPLETION_TIMEOUT_MS = 60_000L
private const val MAX_INLINE_MEDIA_BYTES = 20 * 1024 * 1024
private const val MAX_IMAGE_EDGE_PX = 1600
private const val BALANCED_FAST_PROMPT_THRESHOLD = 600
private const val STREAM_EMIT_INTERVAL_NS = 50_000_000L // 50 ms UI coalescing after immediate first chunk

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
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
private val TRUNCATED_JSON_PHRASES = listOf(
    "expected end of the object",
    "expected start of the object",
    "unexpected end of input",
    "but had 'eof'",
    "but had eof",
    "jsondecodingexception",
    "unexpected json token",
    "unexpected response:"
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

internal fun newAttemptId(): String = UUID.randomUUID().toString().take(8)

/**
 * Returns the exact exception class hierarchy (bounded, cycle-safe) for Logcat diagnostics
 * without including user prompts, API keys, or App Check tokens.
 */
internal fun describeExceptionClassChain(e: Throwable, maxDepth: Int = 5): String {
    val visited = mutableSetOf<Throwable>()
    val classes = mutableListOf<String>()
    var current: Throwable? = e
    var depth = 0
    while (current != null && depth < maxDepth && visited.add(current)) {
        classes += current::class.java.name
        current = current.cause
        depth++
    }
    return classes.joinToString(" -> ")
}

/**
 * Formats safe structured diagnostic log fields. Secrets, tokens, and API keys are strictly
 * redacted, and user prompts are never passed into this helper.
 */
internal fun formatSafeDiagnosticLogFields(
    e: Throwable,
    attemptId: String? = null,
    requestSource: String? = null,
    attemptIndex: String? = null,
    durationMs: Long? = null,
    modelName: String? = null,
    endpoint: String? = null,
    providerName: String? = null,
    httpStatus: Int = 0,
    errorCode: String? = null,
    status: String? = null
): String = buildList {
    attemptId?.takeIf { it.isNotBlank() }?.let { add("attemptId=$it") }
    requestSource?.takeIf { it.isNotBlank() }?.let { add("requestSource=$it") }
    attemptIndex?.takeIf { it.isNotBlank() }?.let { add("attemptIndex=$it") }
    status?.takeIf { it.isNotBlank() }?.let { add("status=$it") }
    durationMs?.let { add("durationMs=$it") }
    modelName?.takeIf { it.isNotBlank() }?.let { add("model=$it") }
    endpoint?.takeIf { it.isNotBlank() }?.let { add("endpoint=$it") }
    providerName?.takeIf { it.isNotBlank() }?.let { add("provider=$it") }
    errorCode?.takeIf { it.isNotBlank() }?.let { add("errorCode=$it") }
    add("httpStatus=${if (httpStatus > 0) httpStatus else "none"}")
    add("exceptionClass=${e::class.java.name}")
    add("causeChain=[${describeExceptionClassChain(e)}]")
    val rawLen = e.message?.length ?: 0
    add("messageLength=$rawLen")
    val preview = redactSecrets(e.message.orEmpty().replace(Regex("\\s+"), " ").trim())
        .take(MAX_DIAGNOSTIC_DETAIL_LEN)
    if (preview.isNotBlank()) {
        add("sanitizedPreview=\"$preview\"")
    }
}.joinToString(" ")

/**
 * Flattens top-level and nested exception messages (bounded, cycle-safe) for accurate
 * App Check and HTTP status classification without losing real server codes.
 */
internal fun collectExceptionChainText(e: Throwable, maxDepth: Int = 5): String {
    val visited = mutableSetOf<Throwable>()
    val parts = mutableListOf<String>()
    var current: Throwable? = e
    var depth = 0
    while (current != null && depth < maxDepth && visited.add(current)) {
        val msg = current.message.orEmpty().trim()
        if (msg.isNotBlank()) parts += msg
        current = current.cause
        depth++
    }
    return redactSecrets(parts.joinToString(" | "))
}

/**
 * Returns true if any throwable in the chain represents a Firebase App Check, reCAPTCHA
 * Enterprise, Play Integrity, or attestation token failure.
 * Such errors must NEVER fail over to another Gemini model or be mapped as HTTP 500.
 */
internal fun isAppCheckFailureChain(e: Throwable, maxDepth: Int = 5): Boolean {
    if (hasQuotaExceededInChain(e, maxDepth)) return false
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = e
    var depth = 0
    while (current != null && depth < maxDepth && visited.add(current)) {
        val fqcn = current::class.java.name
        if (
            "RecaptchaException" in fqcn ||
            "IntegrityServiceException" in fqcn ||
            "com.google.android.recaptcha" in fqcn ||
            "com.google.android.play.core.integrity" in fqcn ||
            "com.google.firebase.appcheck" in fqcn
        ) {
            return true
        }
        val lower = current.message.orEmpty().lowercase()
        if (
            "app check" in lower ||
            "appcheck" in lower ||
            "attestation" in lower ||
            "firebaseappcheck" in lower ||
            "exchangerecaptcha" in lower ||
            "exchangedebug" in lower ||
            "no appcheckprovider installed" in lower ||
            isReplayAppCheckMessage(lower) ||
            isInvalidAppCheckTokenMessage(lower)
        ) {
            return true
        }
        current = current.cause
        depth++
    }
    return false
}

/**
 * Detects truncated or malformed JSON responses (e.g. SSE chunk cut off mid-object in
 * firebase-ai 18.1.0 decodeToFlow, or non-200 error body failing GRpcErrorResponse decoding).
 * App Check, authentication, and HTTP 400/401/403 failures are strictly excluded.
 */
internal fun isTruncatedOrMalformedJsonFailure(e: Throwable): Boolean {
    if (isAppCheckFailureChain(e)) return false
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = e
    var depth = 0
    var matchedTruncated = false
    while (current != null && depth < 5 && visited.add(current)) {
        val lowerMsg = current.message.orEmpty().lowercase()
        if (
            "unauthenticated" in lowerMsg ||
            NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lowerMsg)
        ) {
            return false
        }
        val simpleName = current::class.java.simpleName
        if (
            current is EOFException ||
            "JsonDecodingException" in simpleName ||
            "SerializationException" in simpleName ||
            TRUNCATED_JSON_PHRASES.any { phrase -> phrase in lowerMsg }
        ) {
            matchedTruncated = true
        }
        current = current.cause
        depth++
    }
    return matchedTruncated
}

/**
 * Determines whether a Firebase AI Logic exception warrants transient model failover.
 * App Check / HTTP 400 / 401 / 403 / CancellationException must never fail over.
 */
internal fun isTransientFirebaseAiFailure(e: Throwable): Boolean {
    if (isAppCheckFailureChain(e)) return false
    if (e is RequestTimeoutException || e is QuotaExceededException || hasQuotaExceededInChain(e)) {
        return true
    }
    if (e is GeminiApiException) {
        return e.code != GeminiErrorCode.APP_CHECK_ERROR.code &&
            (
                e.code == GeminiErrorCode.QUOTA_EXCEEDED.code ||
                    e.code == GeminiErrorCode.UPSTREAM_TIMEOUT.code ||
                    e.httpStatus == 429 || e.httpStatus == 503 || e.httpStatus == 504 ||
                    isTruncatedOrMalformedJsonFailure(e)
                )
    }
    if (isTruncatedOrMalformedJsonFailure(e)) {
        return true
    }
    if (e is ServerException) {
        val message = e.message.orEmpty().lowercase()
        if (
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
    if (isAppCheckFailureChain(e)) return false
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
    val lower = collectExceptionChainText(e).lowercase()
    if ("unauthenticated" in lower || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(lower)) {
        return false
    }
    if (isGenAiConfigNotFoundMessage(lower)) return false
    return isTransientFirebaseAiFailure(e) || isModelOnlyNotFoundFailure(e)
}

private const val MAX_DIAGNOSTIC_DETAIL_LEN = 280

private val API_ERROR_CODE_REGEX = Regex("\"?\\bcode\"?\\s*[:=]\\s*([45]\\d{2})\\b", RegexOption.IGNORE_CASE)
private val HTTP_STATUS_CODE_REGEX = Regex("\\bhttp\\s*(?:status)?\\s*[:/-]?\\s*([45]\\d{2})\\b", RegexOption.IGNORE_CASE)
private val PAREN_HTTP_STATUS_REGEX = Regex("\\(([45]\\d{2})\\)")
private val API_ERROR_BODY_REGEX = Regex("\\bbody\\s*:\\s*(.+)$", RegexOption.IGNORE_CASE)

/**
 * Extracts ONLY explicitly confirmed numeric HTTP 4xx/5xx status codes from error payloads.
 * Never fabricates or infers an HTTP status from bare SDK/error keywords.
 */
internal fun extractExplicitHttpStatus(raw: String): Int {
    API_ERROR_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    HTTP_STATUS_CODE_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    PAREN_HTTP_STATUS_REGEX.find(raw)?.groupValues?.getOrNull(1)?.toIntOrNull()?.let { return it }
    return 0
}

internal fun extractAppCheckHttpStatus(raw: String): Int = extractExplicitHttpStatus(raw)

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

internal fun classifyAttestationFailurePhase(step: String?, raw: String): String {
    val s = step.orEmpty()
    val lower = raw.lowercase()
    return when {
        s.startsWith("Génération du jeton reCAPTCHA") ||
            s.startsWith("Attestation Play Integrity") ||
            s.startsWith("Initialisation du fournisseur") ->
            "Avant l'échange Firebase (SDK client)"
        s.startsWith("Limitation locale RetryManager") ->
            "Avant l'échange Firebase (throttling client RetryManager)"
        s.startsWith("Échange du jeton App Check") || isAppCheckExchangeMessage(lower) ->
            "Pendant l'échange Firebase (POST :exchangeRecaptchaEnterpriseToken)"
        s.startsWith("Protection anti-rejeu") || s.startsWith("Vérification du jeton App Check") ->
            "Après l'échange Firebase (vérification AI Logic)"
        else -> ""
    }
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
    val phase = classifyAttestationFailurePhase(step, "").takeIf { it.isNotBlank() }?.let { "Phase : $it · " }.orEmpty()
    val identityParts = buildList {
        appCheckState.firebaseProjectId.takeIf { it.isNotBlank() }?.let { add("projet=$it") }
        appCheckState.firebaseAppId.takeIf { it.isNotBlank() }?.let { add("appId=$it") }
        if (appCheckState.recaptchaKeyLength > 0) add("keyLen=${appCheckState.recaptchaKeyLength}")
        appCheckState.recaptchaKeySha256Prefix.takeIf { it.isNotBlank() }?.let { add("keyHash=$it") }
    }
    val identityPart = if (identityParts.isNotEmpty()) " · Identité : ${identityParts.joinToString(", ")}" else ""
    val httpPart = if (httpStatus > 0) " · HTTP $httpStatus confirmé" else " · Sans code HTTP confirmé"
    return "${stepPart}${phase}Fournisseur : ${appCheckState.providerName} ($variant) · Modèle : $model · Endpoint : $endpoint$httpPart$identityPart."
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

/**
 * Synchronous, zero-network local guard executed before dispatching a Gemini request to
 * firebase-ai 18.1.0. Ensures App Check is initialized, Release builds have a non-placeholder
 * reCAPTCHA Enterprise site key, and the active Firebase projectId matches the expected project.
 * Token acquisition itself is delegated once per attempt to firebase-ai
 * (useLimitedUseAppCheckTokens = true) to avoid duplicate getLimitedUseAppCheckToken() calls.
 */
internal fun validateLocalAppCheckConfig(
    appCheckState: AppCheckDiagnosticSnapshot,
    modelName: String? = null
): GeminiApiException? {
    val reason: String? = when {
        !appCheckState.initialized ->
            "Initialisation Firebase App Check requise (${appCheckState.initError?.takeIf { it.isNotBlank() } ?: "non initialisé"})."
        !appCheckState.isDebugBuild && !appCheckState.recaptchaKeyPresent ->
            "Clé reCAPTCHA Enterprise absente ou invalide en Release."
        appCheckState.firebaseProjectId.isNotBlank() &&
            appCheckState.firebaseProjectId != GeminiDirectDefaults.FIREBASE_PROJECT_ID ->
            "Projet Firebase incohérent (${appCheckState.firebaseProjectId} au lieu de ${GeminiDirectDefaults.FIREBASE_PROJECT_ID})."
        else -> null
    }
    if (reason == null) return null
    val safeReason = redactSecrets(reason)
    val diag = formatDiagnosticContext(
        appCheckState = appCheckState,
        modelName = modelName,
        endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
        httpStatus = 0,
        step = "Validation locale de la configuration App Check"
    )
    return GeminiApiException(
        code = GeminiErrorCode.APP_CHECK_ERROR.code,
        httpStatus = 0,
        message = redactSecrets(
            "Requête Gemini bloquée avant l'envoi : $safeReason ${buildAppCheckGuidance(appCheckState)} $diag"
        ),
        endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
        model = modelName,
        attestationProvider = appCheckState.providerName
    )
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
                httpStatus = 0,
                step = detectAppCheckFailureStep(e, raw)
            )
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = 0,
                message = "Délai dépassé côté client lors de la validation Firebase App Check (sans code HTTP confirmé). ${buildAppCheckGuidance(appCheckState)} $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                model = modelName,
                attestationProvider = appCheckState.providerName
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
                endpoint = endpoint,
                model = modelName,
                attestationProvider = appCheckState.providerName
            )
        }
    }
}

internal fun mapFirebaseAiException(
    e: Throwable,
    appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot(),
    modelName: String? = null,
    attemptId: String? = null,
    requestSource: String? = null,
    attemptIndex: String? = null,
    durationMs: Long? = null
): GeminiApiException {
    if (e is GeminiApiException) {
        return e.withContextIfMissing(
            model = modelName,
            attestationProvider = appCheckState.providerName,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = attemptIndex
        )
    }
    unwrapGeminiApiException(e)?.let {
        return it.withContextIfMissing(
            model = modelName,
            attestationProvider = appCheckState.providerName,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = attemptIndex
        )
    }
    val raw = redactSecrets(e.message.orEmpty().trim())
    val lower = raw.lowercase()
    val chainText = collectExceptionChainText(e)
    val chainLower = chainText.lowercase()
    val modelInfo = modelName?.takeIf { it.isNotBlank() }?.let { "Modèle : $it · " }.orEmpty()
    val explicitHttpStatus = extractExplicitHttpStatus(chainText)
    val serverStatus = explicitHttpStatus.takeIf { it in 500..599 }
    val isAppCheckError = isAppCheckFailureChain(e)
    val effectiveEndpoint = if (isAppCheckError) {
        resolveAppCheckErrorEndpoint(chainText, fromProbe = false)
    } else {
        GeminiDirectDefaults.AI_ENDPOINT_URL
    }
    val mapped = when {
        e is UnknownHostException || "unable to resolve host" in lower || "dns" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                httpStatus = 0,
                message = "Service Firebase AI Logic introuvable (DNS). Vérifiez votre connexion Internet.",
                cause = e
            )
        e is SSLException || "ssl" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.SSL_ERROR.code,
                httpStatus = 0,
                message = "Connexion sécurisée HTTPS (SSL) impossible. Vérifiez la date et l'heure du téléphone.",
                cause = e
            )
        e is TimeoutCancellationException || e is SocketTimeoutException || e is RequestTimeoutException -> {
            val diag = formatDiagnosticContext(
                appCheckState = appCheckState,
                modelName = modelName,
                endpoint = effectiveEndpoint,
                httpStatus = 0,
                step = "Appel Firebase AI Logic / Gemini"
            )
            GeminiApiException(
                code = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
                httpStatus = 0,
                message = "Le modèle Gemini a mis trop de temps à répondre (délai dépassé côté client, sans code HTTP confirmé). Réessayez. $diag",
                cause = e
            )
        }
        isAppCheckError -> {
            val status = explicitHttpStatus
            val step = detectAppCheckFailureStep(e, chainText)
            val backendCause = extractBackendErrorBody(chainText)?.let { " Cause backend : $it." }.orEmpty()
            val statusHeadline = if (status > 0) "(HTTP $status confirmé)" else "(erreur détectée sans code HTTP confirmé)"
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = step)
            val replayNote = if (isReplayAppCheckMessage(chainLower)) {
                " Mode jeton à usage limité (Replay Protection) actif côté client."
            } else {
                ""
            }
            val sdkDummyNote = if (isInvalidAppCheckTokenMessage(chainLower) && effectiveEndpoint == GeminiDirectDefaults.AI_ENDPOINT_URL) {
                " Remarque SDK firebase-ai 18.1.0 : si la seconde acquisition interne getLimitedUseToken() a échoué transitoirement, le SDK peut transmettre le jeton factice UNKNOWN_ERROR."
            } else {
                ""
            }
            runCatching {
                Log.e(
                    TAG,
                    "App Check exception mapped " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.APP_CHECK_ERROR.code,
                        status = "mapped_app_check_error"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = status,
                message = "Vérification Firebase App Check refusée $statusHeadline.$replayNote$sdkDummyNote ${buildAppCheckGuidance(appCheckState)} $diag$backendCause Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e,
                endpoint = effectiveEndpoint,
                model = modelName,
                attestationProvider = appCheckState.providerName
            )
        }
        hasQuotaExceededInChain(e) ||
            explicitHttpStatus == 429 ||
            "quota" in chainLower ||
            "resource_exhausted" in chainLower ||
            "rate limit" in chainLower ||
            "too many requests" in chainLower -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = "Appel Firebase AI Logic / Gemini")
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(quota dépassé détecté, sans code HTTP confirmé)"
            runCatching {
                Log.w(
                    TAG,
                    "Gemini quota exceeded mapped " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.QUOTA_EXCEEDED.code,
                        status = "mapped_quota_exceeded"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = status,
                message = "Quota temporaire Gemini atteint $statusLabel. Patientez quelques instants et réessayez. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        isGenAiConfigNotFoundMessage(lower) -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = "Configuration Firebase AI Logic")
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(sans code HTTP confirmé)"
            runCatching {
                Log.e(
                    TAG,
                    "AI Logic config/API error " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code,
                        status = "mapped_genai_config_error"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code,
                httpStatus = status,
                message = "Configuration ou API Firebase AI Logic désactivée/introuvable sur le projet Firebase configuré $statusLabel. Vérifiez l'activation du service AI Logic. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        explicitHttpStatus == 401 || "unauthenticated" in lower -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = "Appel Firebase AI Logic / Gemini")
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(authentification refusée détectée, sans code HTTP confirmé)"
            runCatching {
                Log.e(
                    TAG,
                    "Authentication error mapped " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.PERMISSION_DENIED.code,
                        status = "mapped_unauthenticated"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = status,
                message = "Authentification refusée par Firebase AI Logic $statusLabel. Vérifiez la validité du jeton App Check et la configuration du projet Firebase. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        explicitHttpStatus == 403 || "permission_denied" in lower || "forbidden" in lower -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status, step = "Appel Firebase AI Logic / Gemini")
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(accès refusé détecté, sans code HTTP confirmé)"
            runCatching {
                Log.e(
                    TAG,
                    "Permission error mapped " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.PERMISSION_DENIED.code,
                        status = "mapped_permission_denied"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = status,
                message = "Accès refusé par Firebase AI Logic $statusLabel. Vérifiez l'activation AI Logic et App Check sur le projet Firebase. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        explicitHttpStatus == 404 || "not found" in lower -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status)
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(modèle introuvable détecté, sans code HTTP confirmé)"
            runCatching {
                Log.e(
                    TAG,
                    "Model not found mapped " + modelInfo + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = status,
                        errorCode = GeminiErrorCode.MODEL_NOT_FOUND.code,
                        status = "mapped_model_not_found"
                    )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.MODEL_NOT_FOUND.code,
                httpStatus = status,
                message = "Modèle Gemini indisponible via Firebase AI Logic $statusLabel. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        explicitHttpStatus == 400 || "invalid argument" in lower -> {
            val status = explicitHttpStatus
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status)
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(requête invalide détectée, sans code HTTP confirmé)"
            GeminiApiException(
                code = GeminiErrorCode.BAD_REQUEST.code,
                httpStatus = status,
                message = "Requête refusée par Firebase AI Logic $statusLabel. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        isTruncatedOrMalformedJsonFailure(e) -> {
            val realStatus = serverStatus ?: 0
            val diag = formatDiagnosticContext(
                appCheckState = appCheckState,
                modelName = modelName,
                endpoint = effectiveEndpoint,
                httpStatus = realStatus,
                step = "Lecture du flux Firebase AI Logic / Gemini"
            )
            runCatching {
                Log.e(
                    TAG,
                    "Truncated/malformed JSON from Firebase AI Logic " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndex,
                        durationMs = durationMs,
                        modelName = modelName,
                        endpoint = effectiveEndpoint,
                        providerName = appCheckState.providerName,
                        httpStatus = realStatus,
                        errorCode = GeminiErrorCode.SERVER_ERROR.code,
                        status = "mapped_truncated_json"
                    )
                )
            }
            val headline = if (realStatus > 0) {
                "Réponse serveur Firebase AI Logic / Gemini interrompue ou incomplète (HTTP $realStatus). Touchez Réessayer dans quelques instants."
            } else {
                "Flux de réponse Gemini interrompu ou incomplet (réponse JSON tronquée, sans code HTTP serveur). Vérifiez votre connexion puis touchez Réessayer."
            }
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = realStatus,
                message = "$headline $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        serverStatus != null || "internal" in lower || "bad gateway" in lower || "service unavailable" in lower -> {
            val status = serverStatus ?: 0
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, status)
            val statusLabel = if (status > 0) "(HTTP $status confirmé)" else "(erreur serveur détectée, sans code HTTP confirmé)"
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = status,
                message = "Erreur serveur Firebase AI Logic / Gemini $statusLabel. Réessayez dans quelques instants. $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
        e is IOException ->
            GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                httpStatus = 0,
                message = "Erreur réseau vers Firebase AI Logic : ${raw.ifBlank { "connexion interrompue" }}.",
                cause = e
            )
        else -> {
            val diag = formatDiagnosticContext(appCheckState, modelName, effectiveEndpoint, 0)
            runCatching {
                Log.e(
                    TAG,
                    "Unexpected Firebase AI Logic exception mapped (no HTTP status) " +
                        formatSafeDiagnosticLogFields(
                            e = e,
                            attemptId = attemptId,
                            requestSource = requestSource,
                            attemptIndex = attemptIndex,
                            durationMs = durationMs,
                            modelName = modelName,
                            endpoint = effectiveEndpoint,
                            providerName = appCheckState.providerName,
                            httpStatus = 0,
                            errorCode = GeminiErrorCode.SERVER_ERROR.code,
                            status = "mapped_unexpected_no_http_status"
                        )
                )
            }
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = 0,
                message = "Erreur Firebase AI Logic inattendue (sans code HTTP confirmé). $diag Détail : ${formatSanitizedDiagnosticDetail(e, raw)}",
                cause = e
            )
        }
    }
    return mapped.withContextIfMissing(
        model = modelName,
        endpoint = effectiveEndpoint,
        attestationProvider = appCheckState.providerName,
        attemptId = attemptId,
        requestSource = requestSource,
        attemptIndex = attemptIndex
    )
}

internal fun selectModelAttemptOrder(
    reasoningMode: ReasoningMode,
    hasAttachment: Boolean,
    userPromptLength: Int,
    primaryModelName: String = GeminiDirectDefaults.PRIMARY_MODEL,
    fallbackModelName: String = GeminiDirectDefaults.FALLBACK_MODEL,
    secondaryFallbackModelName: String = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL
): List<Pair<String, Long>> {
    val preferFastFirst = when (reasoningMode) {
        ReasoningMode.FAST -> true
        ReasoningMode.BALANCED -> !hasAttachment && userPromptLength <= BALANCED_FAST_PROMPT_THRESHOLD
        ReasoningMode.DEEP -> false
    }
    val raw = if (preferFastFirst) {
        listOf(
            fallbackModelName to FAST_TIMEOUT_MS,
            primaryModelName to PRIMARY_TIMEOUT_MS,
            secondaryFallbackModelName to FALLBACK_TIMEOUT_MS
        )
    } else {
        listOf(
            primaryModelName to PRIMARY_TIMEOUT_MS,
            fallbackModelName to FALLBACK_TIMEOUT_MS,
            secondaryFallbackModelName to FALLBACK_TIMEOUT_MS
        )
    }
    val seen = mutableSetOf<String>()
    return raw.filter { (model, _) -> seen.add(model) }
}

private fun decodeSampledBitmap(bytes: ByteArray, maxEdgePx: Int = MAX_IMAGE_EDGE_PX): Bitmap? = try {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sampleSize = 1
    val maxDim = maxOf(bounds.outWidth, bounds.outHeight)
    while (maxDim > 0 && (maxDim / sampleSize) > maxEdgePx) {
        sampleSize *= 2
    }
    val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
} catch (_: OutOfMemoryError) {
    null
} catch (_: Exception) {
    null
}

open class YaFatouAiService(
    private val primaryModelName: String = GeminiDirectDefaults.PRIMARY_MODEL,
    private val fallbackModelName: String = GeminiDirectDefaults.FALLBACK_MODEL,
    private val secondaryFallbackModelName: String = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL,
    private val imageModelName: String = GeminiDirectDefaults.IMAGE_MODEL
) {
    companion object {
        @Volatile
        private var sharedInstance: YaFatouAiService? = null

        fun getShared(): YaFatouAiService =
            sharedInstance ?: synchronized(this) {
                sharedInstance ?: YaFatouAiService().also { sharedInstance = it }
            }
    }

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

    private suspend fun buildUserContent(
        promptText: String,
        attachment: MediaAttachment?
    ): Content = withContext(Dispatchers.Default) {
        content("user") {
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
                            val decoded = decodeSampledBitmap(bytes)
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
    }

    private suspend fun runWithFallback(
        reasoningMode: ReasoningMode,
        sourceLabel: String,
        hasAttachment: Boolean,
        promptLength: Int,
        block: suspend (model: GenerativeModel, modelName: String, onFirstToken: () -> Unit) -> String
    ): String {
        val totalStartNs = System.nanoTime()
        val appCheckStartNs = System.nanoTime()
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val appCheckMs = (System.nanoTime() - appCheckStartNs) / 1_000_000L
        GeminiRuntimeState.recordTiming(appCheckMs = appCheckMs)

        val orderedMeta = selectModelAttemptOrder(
            reasoningMode = reasoningMode,
            hasAttachment = hasAttachment,
            userPromptLength = promptLength,
            primaryModelName = primaryModelName,
            fallbackModelName = fallbackModelName,
            secondaryFallbackModelName = secondaryFallbackModelName
        )
        val attempts = orderedMeta.map { (modelName, timeoutMs) ->
            val getter: () -> GenerativeModel = when (modelName) {
                fallbackModelName -> ({ fallbackLiteModel })
                secondaryFallbackModelName -> ({ secondaryFallbackModel })
                else -> if (reasoningMode == ReasoningMode.DEEP) ({ primaryMediumModel }) else ({ primaryLowModel })
            }
            getter to (modelName to timeoutMs)
        }
        val attemptId = newAttemptId()
        val firstModelName = attempts.firstOrNull()?.second?.first

        // Synchronous zero-network guard only: firebase-ai 18.1.0 with
        // useLimitedUseAppCheckTokens = true acquires the single limited-use token actually
        // attached to X-Firebase-AppCheck, avoiding duplicate attestation / RetryManager pressure.
        validateLocalAppCheckConfig(appCheckSnap, modelName = firstModelName)?.let { rawMapped ->
            val mapped = rawMapped.withContextIfMissing(
                model = firstModelName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                attestationProvider = appCheckSnap.providerName,
                attemptId = attemptId,
                requestSource = sourceLabel,
                attemptIndex = "local_guard"
            )
            runCatching {
                Log.e(
                    TAG,
                    "Blocking Gemini request locally before firebase-ai dispatch " +
                        formatSafeDiagnosticLogFields(
                            e = mapped,
                            attemptId = attemptId,
                            requestSource = sourceLabel,
                            attemptIndex = "local_guard",
                            durationMs = (System.nanoTime() - totalStartNs) / 1_000_000L,
                            modelName = firstModelName,
                            endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                            providerName = appCheckSnap.providerName,
                            httpStatus = mapped.httpStatus,
                            errorCode = mapped.code,
                            status = "blocked_local_guard"
                        )
                )
            }
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = firstModelName,
                attestationProvider = appCheckSnap.providerName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                attemptId = attemptId,
                requestSource = sourceLabel,
                attemptIndex = "local_guard"
            )
            throw mapped
        }

        var lastError: Exception? = null
        var lastModelName: String? = null
        var lastAttemptIndex: String? = null
        val failedAttempts = mutableListOf<String>()
        for (index in attempts.indices) {
            val (modelGetter, meta) = attempts[index]
            val (modelName, timeoutMs) = meta
            val attemptIndexLabel = "${index + 1}/${attempts.size}"
            lastModelName = modelName
            lastAttemptIndex = attemptIndexLabel
            val requestStartNs = System.nanoTime()
            var ttftMs = 0L
            try {
                val firstTokenDeferred = CompletableDeferred<Unit>()
                val wrappedOnFirstToken: () -> Unit = {
                    if (ttftMs == 0L) {
                        ttftMs = (System.nanoTime() - requestStartNs) / 1_000_000L
                    }
                    firstTokenDeferred.complete(Unit)
                }

                val result = coroutineScope {
                    val executionJob = async(Dispatchers.Default) {
                        try {
                            block(modelGetter(), modelName, wrappedOnFirstToken)
                        } finally {
                            firstTokenDeferred.complete(Unit)
                        }
                    }

                    try {
                        withTimeout(timeoutMs) {
                            firstTokenDeferred.await()
                        }
                    } catch (e: TimeoutCancellationException) {
                        executionJob.cancel()
                        throw e
                    }

                    withTimeout(STREAM_COMPLETION_TIMEOUT_MS) {
                        executionJob.await()
                    }
                }
                if (result.isNotBlank()) {
                    val durationMs = (System.nanoTime() - requestStartNs) / 1_000_000L
                    val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
                    val connectMs = durationMs.coerceAtMost(totalMs)
                    val outcome = if (failedAttempts.isEmpty()) "succeeded" else "succeeded_after_retry"
                    GeminiRuntimeState.recordTiming(
                        appCheckMs = appCheckMs,
                        ttftMs = ttftMs,
                        totalMs = totalMs
                    )
                    runCatching {
                        Log.i(
                            PERF_TAG,
                            "attemptId=$attemptId requestSource=$sourceLabel attemptIndex=$attemptIndexLabel " +
                                "status=$outcome model=$modelName mode=$reasoningMode " +
                                "endpoint=${GeminiDirectDefaults.AI_ENDPOINT_URL} provider=${appCheckSnap.providerName} " +
                                "appCheck=sdk_limited_use ttftMs=$ttftMs durationMs=$durationMs totalMs=$totalMs " +
                                "failedAttempts=${failedAttempts.joinToString(",").ifBlank { "none" }}"
                        )
                    }
                    GeminiRuntimeState.recordSuccess(
                        source = sourceLabel,
                        model = modelName,
                        attestationProvider = appCheckSnap.providerName,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                        attemptId = attemptId,
                        attemptIndex = attemptIndexLabel
                    )
                    return result
                }
                throw GeminiApiException(
                    code = GeminiErrorCode.EMPTY_RESPONSE.code,
                    httpStatus = 0,
                    message = "Réponse vide reçue du modèle Gemini ($modelName).",
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                    model = modelName,
                    attestationProvider = appCheckSnap.providerName,
                    attemptId = attemptId,
                    requestSource = sourceLabel,
                    attemptIndex = attemptIndexLabel
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                val durationMs = (System.nanoTime() - requestStartNs) / 1_000_000L
                val isFinal = index == attempts.lastIndex
                failedAttempts += "$modelName(timeout,${durationMs}ms)"
                runCatching {
                    Log.w(
                        TAG,
                        "Firebase AI attempt timed out " + formatSafeDiagnosticLogFields(
                            e = e,
                            attemptId = attemptId,
                            requestSource = sourceLabel,
                            attemptIndex = attemptIndexLabel,
                            durationMs = durationMs,
                            modelName = modelName,
                            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                            providerName = AppCheckDiagnosticState.getSnapshot().providerName,
                            httpStatus = 0,
                            errorCode = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
                            status = if (isFinal) "failed_final_timeout" else "retrying_next_model"
                        )
                    )
                }
                lastError = e
                if (isFinal) {
                    val currentSnap = AppCheckDiagnosticState.getSnapshot()
                    val mapped = mapFirebaseAiException(
                        e = e,
                        appCheckState = currentSnap,
                        modelName = modelName,
                        attemptId = attemptId,
                        requestSource = sourceLabel,
                        attemptIndex = attemptIndexLabel,
                        durationMs = durationMs
                    )
                    GeminiRuntimeState.recordError(
                        code = mapped.code,
                        message = mapped.message,
                        httpStatus = mapped.httpStatus,
                        model = mapped.model ?: modelName,
                        attestationProvider = mapped.attestationProvider ?: currentSnap.providerName,
                        endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                        attemptId = attemptId,
                        requestSource = sourceLabel,
                        attemptIndex = attemptIndexLabel
                    )
                    throw mapped
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val durationMs = (System.nanoTime() - requestStartNs) / 1_000_000L
                val currentSnap = AppCheckDiagnosticState.getSnapshot()
                val baseMapped = mapFirebaseAiException(
                    e = e,
                    appCheckState = currentSnap,
                    modelName = modelName,
                    attemptId = attemptId,
                    requestSource = sourceLabel,
                    attemptIndex = attemptIndexLabel,
                    durationMs = durationMs
                )
                val willStop = index == attempts.lastIndex || !shouldTryNextFallbackModel(e)
                failedAttempts += "$modelName(${baseMapped.httpStatus.takeIf { it > 0 } ?: baseMapped.code},${durationMs}ms)"
                runCatching {
                    Log.e(
                        TAG,
                        "Firebase AI attempt failed " + formatSafeDiagnosticLogFields(
                            e = e,
                            attemptId = attemptId,
                            requestSource = sourceLabel,
                            attemptIndex = attemptIndexLabel,
                            durationMs = durationMs,
                            modelName = modelName,
                            endpoint = baseMapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                            providerName = currentSnap.providerName,
                            httpStatus = baseMapped.httpStatus,
                            errorCode = baseMapped.code,
                            status = if (willStop) "failed_final" else "retrying_next_model"
                        )
                    )
                }
                if (willStop) {
                    val mapped = enrichInvalidAppCheckErrorIfNeeded(baseMapped, currentSnap, modelName = modelName)
                    val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
                    GeminiRuntimeState.recordError(
                        code = mapped.code,
                        message = mapped.message,
                        httpStatus = mapped.httpStatus,
                        model = mapped.model ?: modelName,
                        attestationProvider = mapped.attestationProvider ?: currentSnap.providerName,
                        endpoint = endpoint,
                        attemptId = attemptId,
                        requestSource = sourceLabel,
                        attemptIndex = attemptIndexLabel
                    )
                    throw mapped
                }
                lastError = e
            }
        }
        val currentSnap = AppCheckDiagnosticState.getSnapshot()
        val mapped = mapFirebaseAiException(
            e = lastError ?: IllegalStateException("Aucune réponse générée par Firebase AI Logic."),
            appCheckState = currentSnap,
            modelName = lastModelName,
            attemptId = attemptId,
            requestSource = sourceLabel,
            attemptIndex = lastAttemptIndex
        )
        val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
        GeminiRuntimeState.recordError(
            code = mapped.code,
            message = mapped.message,
            httpStatus = mapped.httpStatus,
            model = mapped.model ?: lastModelName,
            attestationProvider = mapped.attestationProvider ?: currentSnap.providerName,
            endpoint = endpoint,
            attemptId = attemptId,
            requestSource = sourceLabel,
            attemptIndex = lastAttemptIndex
        )
        throw mapped
    }

    /**
     * When firebasevertexai.googleapis.com rejects a token with "Firebase App Check token is invalid",
     * firebase-ai 18.1.0 may have silently replaced an upstream getLimitedUseToken() failure with
     * its UNKNOWN_ERROR dummy token. Run a single diagnostic probe ONLY on that failure (never
     * on normal requests, never retrying Gemini or switching models) to surface the real cause.
     */
    internal suspend fun enrichInvalidAppCheckErrorIfNeeded(
        mapped: GeminiApiException,
        appCheckSnap: AppCheckDiagnosticSnapshot,
        modelName: String?
    ): GeminiApiException {
        if (mapped.code != GeminiErrorCode.APP_CHECK_ERROR.code) return mapped
        if (mapped.endpoint != GeminiDirectDefaults.AI_ENDPOINT_URL) return mapped
        if (!isInvalidAppCheckTokenMessage(mapped.message.lowercase())) return mapped
        val probeResult = try {
            probeAppCheckToken()
        } catch (ce: CancellationException) {
            if (ce is TimeoutCancellationException) {
                Result.failure(ce)
            } else {
                throw ce
            }
        } catch (t: Throwable) {
            Result.failure(t)
        }
        val upstreamNote = probeResult.exceptionOrNull()?.let { probeErr ->
            val probeMapped = mapAppCheckProbeFailure(probeErr, appCheckSnap, modelName = modelName)
            val statusLabel = if (probeMapped.httpStatus > 0) "HTTP ${probeMapped.httpStatus}" else "sans code HTTP"
            val step = detectAppCheckFailureStep(probeErr, collectExceptionChainText(probeErr))
            "Cause amont getLimitedUseAppCheckToken() ($statusLabel, $step) : ${formatSanitizedDiagnosticDetail(probeErr, probeErr.message.orEmpty())}"
        } ?: "Sonde getLimitedUseAppCheckToken() locale : OK (le jeton est bien généré côté client ; le rejet provient du serveur firebasevertexai.googleapis.com, de Replay Protection ou d'une divergence clé/projet dans Firebase Console)."
        runCatching {
            Log.e(
                TAG,
                "App Check invalid-token upstream diagnostic " +
                    "attemptId=${mapped.attemptId ?: "none"} requestSource=${mapped.requestSource ?: "none"} " +
                    "attemptIndex=${mapped.attemptIndex ?: "none"} model=${modelName ?: "unknown"} " +
                    "httpStatus=${if (mapped.httpStatus > 0) mapped.httpStatus else "none"} " +
                    "provider=${appCheckSnap.providerName}: ${redactSecrets(upstreamNote)}"
            )
        }
        return GeminiApiException(
            code = mapped.code,
            httpStatus = mapped.httpStatus,
            message = "${mapped.message} | $upstreamNote",
            cause = mapped.cause,
            endpoint = mapped.endpoint,
            model = mapped.model ?: modelName,
            attestationProvider = mapped.attestationProvider ?: appCheckSnap.providerName,
            attemptId = mapped.attemptId,
            requestSource = mapped.requestSource,
            attemptIndex = mapped.attemptIndex
        )
    }

    /**
     * Public-API pre-flight guard that calls FirebaseAppCheck.getLimitedUseAppCheckToken()
     * (matching useLimitedUseAppCheckTokens = true) and rejects blank, expired, failed, or
     * UNKNOWN_ERROR dummy tokens locally before Firebase.ai dispatches any Gemini request.
     */
    open suspend fun probeAppCheckToken(): Result<Unit> =
        StrictAppCheckTokenGuard.verifyLimitedUseToken()

    open suspend fun pingHealthModel(): String =
        fallbackLiteModel.generateContent("Réponds uniquement : OK").text.orEmpty().trim()

    open suspend fun pingModel(modelName: String): String =
        if (modelName == fallbackModelName) {
            pingHealthModel()
        } else {
            modelGetterForName(modelName)().generateContent("Réponds uniquement : OK").text.orEmpty().trim()
        }

    open suspend fun checkConnection(): GeminiHealthResult {
        val attemptId = newAttemptId()
        val requestSource = "HealthCheck"
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val probeStartNs = System.nanoTime()
        val appCheckProbe = probeAppCheckToken()
        appCheckProbe.exceptionOrNull()?.let { probeError ->
            val probeDurationMs = (System.nanoTime() - probeStartNs) / 1_000_000L
            val mapped = mapAppCheckProbeFailure(probeError, appCheckSnap, modelName = fallbackModelName)
            runCatching {
                Log.e(
                    TAG,
                    "Firebase AI health probe failed " + formatSafeDiagnosticLogFields(
                        e = probeError,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = "probe",
                        durationMs = probeDurationMs,
                        modelName = fallbackModelName,
                        endpoint = mapped.endpoint ?: GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                        providerName = appCheckSnap.providerName,
                        httpStatus = mapped.httpStatus,
                        errorCode = mapped.code,
                        status = "failed_probe"
                    )
                )
            }
            GeminiRuntimeState.recordConnectionCheck(
                reachable = false,
                primaryModel = primaryModelName,
                fallbackModel = fallbackModelName,
                imageModel = imageModelName,
                errorCode = mapped.code,
                errorMessage = mapped.message,
                httpStatus = mapped.httpStatus,
                attestationProvider = appCheckSnap.providerName,
                endpoint = mapped.endpoint ?: GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            )
            return GeminiHealthResult.NotReady(mapped.code, mapped.message, mapped.httpStatus)
        }

        // Single-pass bounded probe across distinct supported models (never loops).
        val probeModels = listOf(fallbackModelName, primaryModelName, secondaryFallbackModelName).distinct()
        var lastMapped: GeminiApiException? = null
        val failedModels = mutableListOf<String>()

        for (index in probeModels.indices) {
            val candidateModel = probeModels[index]
            val attemptIndexLabel = "${index + 1}/${probeModels.size}"
            val attemptStartNs = System.nanoTime()
            try {
                val responseText = withTimeout(HEALTH_CHECK_TIMEOUT_MS) {
                    pingModel(candidateModel)
                }
                val durationMs = (System.nanoTime() - attemptStartNs) / 1_000_000L
                if (responseText.isBlank()) {
                    val errMsg = "Réponse vide reçue lors du test Firebase AI Logic (modèle $candidateModel)."
                    val emptyEx = GeminiApiException(
                        code = GeminiErrorCode.EMPTY_RESPONSE.code,
                        httpStatus = 0,
                        message = errMsg,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                        model = candidateModel,
                        attestationProvider = appCheckSnap.providerName,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndexLabel
                    )
                    runCatching {
                        Log.e(
                            TAG,
                            "Firebase AI health check returned empty response " + formatSafeDiagnosticLogFields(
                                e = emptyEx,
                                attemptId = attemptId,
                                requestSource = requestSource,
                                attemptIndex = attemptIndexLabel,
                                durationMs = durationMs,
                                modelName = candidateModel,
                                endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                                providerName = appCheckSnap.providerName,
                                httpStatus = 0,
                                errorCode = GeminiErrorCode.EMPTY_RESPONSE.code,
                                status = "failed_final"
                            )
                        )
                    }
                    GeminiRuntimeState.recordConnectionCheck(
                        reachable = false,
                        primaryModel = primaryModelName,
                        fallbackModel = fallbackModelName,
                        imageModel = imageModelName,
                        errorCode = GeminiErrorCode.EMPTY_RESPONSE.code,
                        errorMessage = errMsg,
                        httpStatus = 0,
                        attestationProvider = appCheckSnap.providerName,
                        endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL
                    )
                    return GeminiHealthResult.NotReady(GeminiErrorCode.EMPTY_RESPONSE.code, errMsg, 0)
                }
                val outcome = if (failedModels.isEmpty()) "succeeded" else "succeeded_after_retry"
                runCatching {
                    Log.i(
                        TAG,
                        "attemptId=$attemptId requestSource=$requestSource attemptIndex=$attemptIndexLabel " +
                            "status=$outcome durationMs=$durationMs model=$candidateModel " +
                            "endpoint=${GeminiDirectDefaults.AI_ENDPOINT_URL} provider=${appCheckSnap.providerName} " +
                            "httpStatus=200 failedAttempts=${failedModels.joinToString(",").ifBlank { "none" }}"
                    )
                }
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
                    val durationMs = (System.nanoTime() - attemptStartNs) / 1_000_000L
                    val mapped = mapFirebaseAiException(
                        e = e,
                        appCheckState = appCheckSnap,
                        modelName = candidateModel,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = attemptIndexLabel,
                        durationMs = durationMs
                    )
                    val isFinal = index == probeModels.lastIndex
                    failedModels += "$candidateModel(timeout,${durationMs}ms)"
                    runCatching {
                        Log.w(
                            TAG,
                            "Firebase AI health check timed out " + formatSafeDiagnosticLogFields(
                                e = e,
                                attemptId = attemptId,
                                requestSource = requestSource,
                                attemptIndex = attemptIndexLabel,
                                durationMs = durationMs,
                                modelName = candidateModel,
                                endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                                providerName = appCheckSnap.providerName,
                                httpStatus = mapped.httpStatus,
                                errorCode = mapped.code,
                                status = if (isFinal) "failed_final_timeout" else "retrying_next_model"
                            )
                        )
                    }
                    lastMapped = mapped
                    if (isFinal) break
                } else {
                    throw e
                }
            } catch (e: Exception) {
                val durationMs = (System.nanoTime() - attemptStartNs) / 1_000_000L
                val mapped = mapFirebaseAiException(
                    e = e,
                    appCheckState = appCheckSnap,
                    modelName = candidateModel,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = attemptIndexLabel,
                    durationMs = durationMs
                )
                val willStop = index == probeModels.lastIndex || !shouldTryNextFallbackModel(e)
                failedModels += "$candidateModel(${mapped.httpStatus.takeIf { it > 0 } ?: mapped.code},${durationMs}ms)"
                runCatching {
                    Log.e(
                        TAG,
                        "Firebase AI health check attempt failed " + formatSafeDiagnosticLogFields(
                            e = e,
                            attemptId = attemptId,
                            requestSource = requestSource,
                            attemptIndex = attemptIndexLabel,
                            durationMs = durationMs,
                            modelName = candidateModel,
                            endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                            providerName = appCheckSnap.providerName,
                            httpStatus = mapped.httpStatus,
                            errorCode = mapped.code,
                            status = if (willStop) "failed_final" else "retrying_next_model"
                        )
                    )
                }
                lastMapped = mapped
                if (willStop) {
                    break
                }
            }
        }

        val finalError = lastMapped ?: GeminiApiException(
            code = GeminiErrorCode.SERVER_ERROR.code,
            httpStatus = 0,
            message = "Aucun modèle Gemini disponible via Firebase AI Logic.",
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            model = fallbackModelName,
            attestationProvider = appCheckSnap.providerName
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
        val historyContents = withContext(Dispatchers.Default) {
            sanitizeChatHistoryPairs(historyMessages).map { (role, text) ->
                content(role) { text(text) }
            }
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
            sourceLabel = "Chat Gemini",
            hasAttachment = attachment != null,
            promptLength = userText.length
        ) { model, _, onFirstToken ->
            val chat = model.startChat(history = historyContents)
            val accumulated = StringBuilder()
            var emittedOnce = false
            var lastEmitNs = 0L
            chat.sendMessageStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    val nowNs = System.nanoTime()
                    if (!emittedOnce) {
                        onFirstToken()
                        onStreamChunk(accumulated.toString())
                        emittedOnce = true
                        lastEmitNs = nowNs
                    } else if (nowNs - lastEmitNs >= STREAM_EMIT_INTERVAL_NS) {
                        onStreamChunk(accumulated.toString())
                        lastEmitNs = nowNs
                    }
                }
            }
            val finalText = accumulated.toString().trim()
            if (finalText.isNotEmpty()) onStreamChunk(finalText)
            finalText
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
            sourceLabel = "Génération IA",
            hasAttachment = attachment != null,
            promptLength = promptText.length
        ) { model, _, onFirstToken ->
            val accumulated = StringBuilder()
            var emittedOnce = false
            var lastEmitNs = 0L
            model.generateContentStream(userContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    val nowNs = System.nanoTime()
                    if (!emittedOnce) {
                        onFirstToken()
                        onStreamChunk(accumulated.toString())
                        emittedOnce = true
                        lastEmitNs = nowNs
                    } else if (nowNs - lastEmitNs >= STREAM_EMIT_INTERVAL_NS) {
                        onStreamChunk(accumulated.toString())
                        lastEmitNs = nowNs
                    }
                }
            }
            val finalText = accumulated.toString().trim()
            if (finalText.isNotEmpty()) onStreamChunk(finalText)
            finalText
        }
    }

    open suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val attemptId = newAttemptId()
        val requestSource = "Image IA"
        val startNs = System.nanoTime()
        validateLocalAppCheckConfig(appCheckSnap, modelName = imageModelName)?.let { rawMapped ->
            val mapped = rawMapped.withContextIfMissing(
                model = imageModelName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                attestationProvider = appCheckSnap.providerName,
                attemptId = attemptId,
                requestSource = requestSource,
                attemptIndex = "local_guard"
            )
            runCatching {
                Log.e(
                    TAG,
                    "Blocking image request locally before firebase-ai dispatch " +
                        formatSafeDiagnosticLogFields(
                            e = mapped,
                            attemptId = attemptId,
                            requestSource = requestSource,
                            attemptIndex = "local_guard",
                            durationMs = (System.nanoTime() - startNs) / 1_000_000L,
                            modelName = imageModelName,
                            endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                            providerName = appCheckSnap.providerName,
                            httpStatus = mapped.httpStatus,
                            errorCode = mapped.code,
                            status = "blocked_local_guard"
                        )
                )
            }
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = imageModelName,
                attestationProvider = appCheckSnap.providerName,
                endpoint = GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL,
                attemptId = attemptId,
                requestSource = requestSource,
                attemptIndex = "local_guard"
            )
            throw mapped
        }

        val preparedRefBitmap = referenceBitmap?.let { bmp ->
            AttachmentProcessor.downscaleBitmapInMemory(bmp, MAX_IMAGE_EDGE_PX)
        }

        return try {
            val extraction = withTimeout(IMAGE_TIMEOUT_MS) {
                executeImageCallWithBoundedRetry {
                    val response = if (preparedRefBitmap != null) {
                        imageGenModel.generateContent(
                            content {
                                image(preparedRefBitmap)
                                text(prompt)
                            }
                        )
                    } else {
                        imageGenModel.generateContent(prompt)
                    }
                    extractImageGenerationResult(response)
                }
            }
            val bitmap = extraction.bitmap
            if (bitmap == null && !extraction.companionText.isNullOrBlank()) {
                val durationMs = (System.nanoTime() - startNs) / 1_000_000L
                val safeTextHint = redactSecrets(
                    extraction.companionText.replace(Regex("\\s+"), " ").trim()
                ).take(140)
                val textOnlyEx = GeminiApiException(
                    code = GeminiErrorCode.EMPTY_IMAGE.code,
                    httpStatus = 0,
                    message = "Le modèle a répondu uniquement par du texte sans image : « $safeTextHint ». Précisez votre description visuelle.",
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                    model = imageModelName,
                    attestationProvider = appCheckSnap.providerName,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = "1/1"
                )
                runCatching {
                    Log.w(
                        TAG,
                        "Firebase AI image model returned text-only response " + formatSafeDiagnosticLogFields(
                            e = textOnlyEx,
                            attemptId = attemptId,
                            requestSource = requestSource,
                            attemptIndex = "1/1",
                            durationMs = durationMs,
                            modelName = imageModelName,
                            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                            providerName = appCheckSnap.providerName,
                            httpStatus = 0,
                            errorCode = GeminiErrorCode.EMPTY_IMAGE.code,
                            status = "text_only_no_image"
                        )
                    )
                }
                GeminiRuntimeState.recordError(
                    code = textOnlyEx.code,
                    message = textOnlyEx.message,
                    httpStatus = 0,
                    model = imageModelName,
                    attestationProvider = appCheckSnap.providerName,
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = "1/1"
                )
                throw textOnlyEx
            }
            val durationMs = (System.nanoTime() - startNs) / 1_000_000L
            recordImageGenerationOutcome(
                bitmap = bitmap,
                attemptId = attemptId,
                requestSource = requestSource,
                durationMs = durationMs,
                imageModelName = imageModelName,
                providerName = appCheckSnap.providerName
            )
            bitmap
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                val durationMs = (System.nanoTime() - startNs) / 1_000_000L
                val currentSnap = AppCheckDiagnosticState.getSnapshot()
                val mapped = mapFirebaseAiException(
                    e = e,
                    appCheckState = currentSnap,
                    modelName = imageModelName,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = "1/1",
                    durationMs = durationMs
                )
                runCatching {
                    Log.w(
                        TAG,
                        "Firebase AI image generation timed out " + formatSafeDiagnosticLogFields(
                            e = e,
                            attemptId = attemptId,
                            requestSource = requestSource,
                            attemptIndex = "1/1",
                            durationMs = durationMs,
                            modelName = imageModelName,
                            endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                            providerName = currentSnap.providerName,
                            httpStatus = mapped.httpStatus,
                            errorCode = mapped.code,
                            status = "failed_final_timeout"
                        )
                    )
                }
                GeminiRuntimeState.recordError(
                    code = mapped.code,
                    message = mapped.message,
                    httpStatus = mapped.httpStatus,
                    model = mapped.model ?: imageModelName,
                    attestationProvider = mapped.attestationProvider ?: currentSnap.providerName,
                    endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = "1/1"
                )
                throw mapped
            }
            throw e
        } catch (e: Exception) {
            val durationMs = (System.nanoTime() - startNs) / 1_000_000L
            val currentSnap = AppCheckDiagnosticState.getSnapshot()
            val baseMapped = mapFirebaseAiException(
                e = e,
                appCheckState = currentSnap,
                modelName = imageModelName,
                attemptId = attemptId,
                requestSource = requestSource,
                attemptIndex = "1/1",
                durationMs = durationMs
            )
            val mapped = enrichInvalidAppCheckErrorIfNeeded(baseMapped, currentSnap, modelName = imageModelName)
            val endpoint = mapped.endpoint ?: GeminiDirectDefaults.AI_ENDPOINT_URL
            runCatching {
                Log.e(
                    TAG,
                    "Firebase AI image generation failed " + formatSafeDiagnosticLogFields(
                        e = e,
                        attemptId = attemptId,
                        requestSource = requestSource,
                        attemptIndex = "1/1",
                        durationMs = durationMs,
                        modelName = mapped.model ?: imageModelName,
                        endpoint = endpoint,
                        providerName = mapped.attestationProvider ?: currentSnap.providerName,
                        httpStatus = mapped.httpStatus,
                        errorCode = mapped.code,
                        status = "failed_final"
                    )
                )
            }
            GeminiRuntimeState.recordError(
                code = mapped.code,
                message = mapped.message,
                httpStatus = mapped.httpStatus,
                model = mapped.model ?: imageModelName,
                attestationProvider = mapped.attestationProvider ?: currentSnap.providerName,
                endpoint = endpoint,
                attemptId = attemptId,
                requestSource = requestSource,
                attemptIndex = "1/1"
            )
            throw mapped
        }
    }
}

internal data class ExtractedImageResult(
    val bitmap: Bitmap?,
    val companionText: String? = null
)

internal fun extractImageGenerationResult(response: GenerateContentResponse): ExtractedImageResult {
    val parts = response.candidates.firstOrNull()?.content?.parts.orEmpty()
    return extractImageGenerationResultFromParts(parts)
}

internal fun extractImageGenerationResultFromParts(
    parts: List<com.google.firebase.ai.type.Part>
): ExtractedImageResult {
    val bitmap = parts.filterIsInstance<ImagePart>().firstOrNull()?.image
    val companionText = parts.filterIsInstance<TextPart>()
        .map { it.text.trim() }
        .filter { it.isNotEmpty() }
        .joinToString("\n")
        .takeIf { it.isNotEmpty() }
    return ExtractedImageResult(bitmap = bitmap, companionText = companionText)
}

internal fun isTransientServer5xxImageFailure(e: Throwable): Boolean {
    if (isAppCheckFailureChain(e) || hasQuotaExceededInChain(e)) return false
    if (e is CancellationException) return false
    if (e is GeminiApiException) {
        return e.code == GeminiErrorCode.SERVER_ERROR.code && e.httpStatus in 500..599
    }
    val text = collectExceptionChainText(e)
    val status = extractExplicitHttpStatus(text)
    if (status == 429 || status in 400..499) return false
    if (status in 500..599) return true
    val lower = text.lowercase()
    return e is ServerException &&
        ("internal" in lower || "service unavailable" in lower || "bad gateway" in lower || "unavailable" in lower || "overloaded" in lower) &&
        "quota" !in lower &&
        "rate limit" !in lower &&
        "too many requests" !in lower
}

internal suspend fun <T> executeImageCallWithBoundedRetry(
    maxRetries: Int = 1,
    delayFn: suspend (Long) -> Unit = { delay(it) },
    block: suspend () -> T
): T {
    var attempt = 0
    while (true) {
        try {
            return block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (attempt >= maxRetries || !isTransientServer5xxImageFailure(e)) {
                throw e
            }
            attempt++
            val serverHint = parseServerRetryAfterMs(collectExceptionChainText(e))
            val waitMs = (serverHint ?: 1_200L).coerceIn(500L, 5_000L)
            delayFn(waitMs)
        }
    }
}

internal fun recordImageGenerationOutcome(
    bitmap: Bitmap?,
    attemptId: String,
    requestSource: String,
    durationMs: Long,
    imageModelName: String,
    providerName: String
) {
    if (bitmap != null) {
        runCatching {
            Log.i(
                PERF_TAG,
                "attemptId=$attemptId requestSource=$requestSource attemptIndex=1/1 " +
                    "status=succeeded durationMs=$durationMs model=$imageModelName " +
                    "endpoint=${GeminiDirectDefaults.AI_ENDPOINT_URL} provider=$providerName"
            )
        }
        GeminiRuntimeState.recordSuccess(
            source = requestSource,
            model = imageModelName,
            attestationProvider = providerName,
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            attemptId = attemptId,
            attemptIndex = "1/1"
        )
    } else {
        val emptyEx = GeminiApiException(
            code = GeminiErrorCode.EMPTY_IMAGE.code,
            httpStatus = 0,
            message = "Aucune image retournée par le modèle Gemini ($imageModelName).",
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            model = imageModelName,
            attestationProvider = providerName,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = "1/1"
        )
        runCatching {
            Log.e(
                TAG,
                "Firebase AI image generation returned empty image " + formatSafeDiagnosticLogFields(
                    e = emptyEx,
                    attemptId = attemptId,
                    requestSource = requestSource,
                    attemptIndex = "1/1",
                    durationMs = durationMs,
                    modelName = imageModelName,
                    endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                    providerName = providerName,
                    httpStatus = 0,
                    errorCode = GeminiErrorCode.EMPTY_IMAGE.code,
                    status = "failed_final"
                )
            )
        }
        GeminiRuntimeState.recordError(
            code = emptyEx.code,
            message = emptyEx.message,
            httpStatus = 0,
            model = imageModelName,
            attestationProvider = providerName,
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = "1/1"
        )
    }
}


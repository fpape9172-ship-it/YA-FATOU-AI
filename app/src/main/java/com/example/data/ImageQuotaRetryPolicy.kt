package com.example.data

import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.redactSecrets
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import kotlinx.coroutines.TimeoutCancellationException
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

const val IMAGE_QUOTA_EXCEEDED_USER_MESSAGE =
    "Le service de génération d’images a atteint sa limite temporaire. Réessayez plus tard."

enum class ImageErrorCategory(val isTemporary: Boolean) {
    QUOTA_EXCEEDED(isTemporary = true),
    TRANSIENT_SERVER_OR_NETWORK(isTemporary = true),
    AUTH_401(isTemporary = false),
    FORBIDDEN_403(isTemporary = false),
    APP_CHECK(isTemporary = false),
    CLIENT_OR_MODEL_ERROR(isTemporary = false)
}

data class ImageErrorPolicyDecision(
    val category: ImageErrorCategory,
    val code: String,
    val httpStatus: Int,
    val isTemporary: Boolean,
    val userMessage: String,
    val retryDelayMs: Long,
    val nextTemporaryFailureCount: Int
)

object ImageQuotaRetryPolicy {
    private const val QUOTA_BASE_BACKOFF_MS = 15_000L
    private const val QUOTA_MAX_BACKOFF_MS = 120_000L
    private const val TRANSIENT_BASE_BACKOFF_MS = 3_000L
    private const val TRANSIENT_MAX_BACKOFF_MS = 30_000L
    private const val JITTER_MIN_MULTIPLIER = 0.85
    private const val JITTER_SPAN = 0.30

    /**
     * Classifies Studio Images errors cleanly without ever misattributing a Gemini quota
     * error to App Check, and computes an exponential backoff + jitter cooldown ONLY for
     * temporary errors. Billable image generations are never automatically retried.
     */
    fun classify(
        e: Throwable,
        consecutiveTemporaryFailures: Int = 0,
        appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot(),
        modelName: String = GeminiDirectDefaults.IMAGE_MODEL,
        jitterFactorProvider: () -> Double = { Random.nextDouble() }
    ): ImageErrorPolicyDecision {
        val mapped = mapFirebaseAiException(
            e = e,
            appCheckState = appCheckState,
            modelName = modelName,
            requestSource = "Image IA"
        )
        val httpStatus = mapped.httpStatus
        val code = mapped.code

        val category = when {
            code == GeminiErrorCode.QUOTA_EXCEEDED.code || httpStatus == 429 || hasQuotaExceededInChain(e) ->
                ImageErrorCategory.QUOTA_EXCEEDED

            code == GeminiErrorCode.APP_CHECK_ERROR.code ->
                ImageErrorCategory.APP_CHECK

            code == GeminiErrorCode.PERMISSION_DENIED.code && httpStatus == 401 ->
                ImageErrorCategory.AUTH_401

            code == GeminiErrorCode.PERMISSION_DENIED.code ||
                code == GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code ||
                httpStatus == 403 ->
                ImageErrorCategory.FORBIDDEN_403

            code == GeminiErrorCode.SERVER_ERROR.code ||
                code == GeminiErrorCode.UPSTREAM_TIMEOUT.code ||
                code == GeminiErrorCode.NETWORK_ERROR.code ||
                code == GeminiErrorCode.EMPTY_IMAGE.code ||
                httpStatus in 500..599 ||
                e is TimeoutCancellationException ||
                e is SocketTimeoutException ||
                e is RequestTimeoutException ||
                e is UnknownHostException ||
                (e is IOException && e !is SSLException) ->
                ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK

            else -> ImageErrorCategory.CLIENT_OR_MODEL_ERROR
        }

        val resolvedCode = when (category) {
            ImageErrorCategory.QUOTA_EXCEEDED -> GeminiErrorCode.QUOTA_EXCEEDED.code
            else -> code
        }

        val userMessage = when (category) {
            ImageErrorCategory.QUOTA_EXCEEDED ->
                IMAGE_QUOTA_EXCEEDED_USER_MESSAGE

            ImageErrorCategory.AUTH_401 ->
                "Authentification refusée par le service d’images (HTTP 401). Vérifiez la session et la configuration Firebase du projet."

            ImageErrorCategory.FORBIDDEN_403 ->
                if (resolvedCode == GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code) {
                    "Service de génération d’images non configuré ou désactivé sur le projet Firebase. Vérifiez l’activation de Firebase AI Logic."
                } else {
                    val statusSuffix = if (httpStatus > 0) " (HTTP $httpStatus)" else ""
                    "Accès au service de génération d’images refusé$statusSuffix. Vérifiez les autorisations Firebase AI Logic du projet."
                }

            ImageErrorCategory.APP_CHECK -> {
                val statusSuffix = if (httpStatus > 0) " (HTTP $httpStatus)" else ""
                "Vérification de sécurité Firebase App Check refusée$statusSuffix. Réessayez après vérification de l’application."
            }

            ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK -> when {
                resolvedCode == GeminiErrorCode.UPSTREAM_TIMEOUT.code ||
                    e is TimeoutCancellationException ||
                    e is SocketTimeoutException ||
                    e is RequestTimeoutException ->
                    "La génération d’image a expiré. Réessayez dans quelques instants."

                resolvedCode == GeminiErrorCode.NETWORK_ERROR.code ||
                    e is UnknownHostException ||
                    (e is IOException && e !is SSLException) ->
                    "Connexion réseau interrompue pendant la génération d’image. Vérifiez votre accès Internet et réessayez."

                resolvedCode == GeminiErrorCode.EMPTY_IMAGE.code ->
                    "Aucune image n’a été retournée par le serveur. Réessayez dans quelques instants."

                httpStatus in 500..599 ->
                    "Erreur temporaire du serveur de génération d’images (HTTP $httpStatus). Réessayez dans quelques instants."

                else ->
                    "Le service de génération d’images est momentanément indisponible. Réessayez dans quelques instants."
            }

            ImageErrorCategory.CLIENT_OR_MODEL_ERROR -> when (resolvedCode) {
                GeminiErrorCode.SSL_ERROR.code ->
                    "Connexion sécurisée (SSL) impossible vers le service d’images. Vérifiez la date et l’heure du téléphone."
                GeminiErrorCode.MODEL_NOT_FOUND.code ->
                    "Le modèle de génération d’images est momentanément indisponible sur le projet configuré."
                GeminiErrorCode.UNSUPPORTED_MIME.code,
                GeminiErrorCode.BAD_REQUEST.code ->
                    "La demande ou l’image de référence n’a pas pu être traitée. Vérifiez la description ou choisissez une autre image."
                else ->
                    redactSecrets(mapped.message).ifBlank { "Échec de la génération d’image." }
            }
        }

        val nextTempFailures = if (category.isTemporary) {
            (consecutiveTemporaryFailures + 1).coerceAtLeast(1)
        } else {
            0
        }
        val retryDelayMs = if (category.isTemporary) {
            computeExponentialBackoffWithJitterMs(
                category = category,
                failureCount = nextTempFailures,
                jitterFactorProvider = jitterFactorProvider
            )
        } else {
            0L
        }

        return ImageErrorPolicyDecision(
            category = category,
            code = resolvedCode,
            httpStatus = httpStatus,
            isTemporary = category.isTemporary,
            userMessage = userMessage,
            retryDelayMs = retryDelayMs,
            nextTemporaryFailureCount = nextTempFailures
        )
    }

    /**
     * Computes a bounded exponential backoff with jitter for temporary errors only.
     * Returns 0 ms for non-temporary errors (401, 403, App Check, 400, 404, SSL).
     */
    fun computeExponentialBackoffWithJitterMs(
        category: ImageErrorCategory,
        failureCount: Int,
        jitterFactorProvider: () -> Double = { Random.nextDouble() }
    ): Long {
        if (!category.isTemporary) return 0L
        val safeAttempt = failureCount.coerceAtLeast(1)
        val (baseMs, maxMs) = when (category) {
            ImageErrorCategory.QUOTA_EXCEEDED -> QUOTA_BASE_BACKOFF_MS to QUOTA_MAX_BACKOFF_MS
            else -> TRANSIENT_BASE_BACKOFF_MS to TRANSIENT_MAX_BACKOFF_MS
        }
        val exponent = (safeAttempt - 1).coerceIn(0, 6)
        val expMs = min(maxMs, baseMs * (1L shl exponent))
        val jitterUnit = jitterFactorProvider().coerceIn(0.0, 0.999999)
        val multiplier = JITTER_MIN_MULTIPLIER + JITTER_SPAN * jitterUnit
        val jittered = (expMs * multiplier).roundToLong()
        return jittered.coerceIn(baseMs / 2L, maxMs)
    }

    /**
     * Formats non-PII, secret-free telemetry summary for Studio Images diagnostics.
     * User prompts, reference images, tokens, and API keys are strictly excluded.
     */
    fun formatSafeImageTelemetry(
        attemptId: String,
        status: String,
        category: String,
        errorCode: String,
        httpStatus: Int,
        retryDelayMs: Long,
        temporary: Boolean,
        cooldownBlocked: Boolean,
        modelName: String = GeminiDirectDefaults.IMAGE_MODEL,
        endpoint: String = GeminiDirectDefaults.AI_ENDPOINT_URL
    ): String = listOf(
        "attemptId=$attemptId",
        "requestSource=Image IA",
        "status=$status",
        "category=$category",
        "errorCode=$errorCode",
        "httpStatus=${if (httpStatus > 0) httpStatus else "none"}",
        "temporary=$temporary",
        "retryDelayMs=$retryDelayMs",
        "cooldownBlocked=$cooldownBlocked",
        "model=$modelName",
        "endpoint=$endpoint"
    ).joinToString(" ")
}

internal fun hasQuotaExceededInChain(e: Throwable, maxDepth: Int = 5): Boolean {
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = e
    var depth = 0
    while (current != null && depth < maxDepth && visited.add(current)) {
        if (current is QuotaExceededException) return true
        current = current.cause
        depth++
    }
    return false
}

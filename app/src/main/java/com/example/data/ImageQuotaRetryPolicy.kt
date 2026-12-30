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
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.net.ssl.SSLException
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.random.Random

const val IMAGE_QUOTA_EXCEEDED_USER_MESSAGE =
    "Le service de génération d’images a atteint sa limite temporaire. Réessayez plus tard."

private const val MIN_SERVER_RETRY_AFTER_MS = 1_000L
private const val MAX_SERVER_RETRY_AFTER_MS = 300_000L
private const val MAX_DAILY_RETRY_AFTER_MS = 86_400_000L

/**
 * Formats cooldown durations cleanly in French for both short rate-limit waits (e.g., "26 s")
 * and daily UTC quota resets (e.g., "7 h 12 min").
 */
fun formatSafeCooldownDurationFr(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    if (safe < 120) return "$safe s"
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    return when {
        hours > 0 && minutes > 0 -> "$hours h $minutes min"
        hours > 0 -> "$hours h"
        else -> "$minutes min"
    }
}

private val RETRY_AFTER_SECONDS_REGEX = Regex(
    """\bretry[-_\s]?after\b\s*[:=]\s*["']?(\d+(?:\.\d+)?)\s*(?:s|sec|secs|seconds)?\b""",
    RegexOption.IGNORE_CASE
)
private val GOOGLE_RETRY_DELAY_REGEX = Regex(
    """["']?retryDelay["']?\s*[:=]\s*["']?(\d+(?:\.\d+)?)s["']?""",
    RegexOption.IGNORE_CASE
)
private val PLEASE_RETRY_IN_REGEX = Regex(
    """\b(?:please\s+retry|try\s+again|r[ée]essayer)\s+(?:in|dans)\s+(\d+(?:\.\d+)?)\s*(?:s|sec|secs|seconds?|secondes?)\b""",
    RegexOption.IGNORE_CASE
)
private val RETRY_AFTER_HTTP_DATE_REGEX = Regex(
    """\bretry[-_\s]?after\b\s*[:=]\s*([A-Za-z]{3},\s+\d{1,2}\s+[A-Za-z]{3}\s+\d{4}\s+\d{2}:\d{2}:\d{2}\s+GMT)""",
    RegexOption.IGNORE_CASE
)

internal fun parseServerRetryAfterMs(
    raw: String,
    nowMs: Long = System.currentTimeMillis()
): Long? {
    if (raw.isBlank()) return null

    listOf(RETRY_AFTER_SECONDS_REGEX, GOOGLE_RETRY_DELAY_REGEX, PLEASE_RETRY_IN_REGEX).forEach { regex ->
        val secondsStr = regex.find(raw)?.groupValues?.getOrNull(1)
        val seconds = secondsStr?.toDoubleOrNull()
        if (seconds != null && seconds > 0.0) {
            val ms = ceil(seconds * 1000.0).toLong()
            return ms.coerceIn(MIN_SERVER_RETRY_AFTER_MS, MAX_SERVER_RETRY_AFTER_MS)
        }
    }

    val httpDate = RETRY_AFTER_HTTP_DATE_REGEX.find(raw)?.groupValues?.getOrNull(1)
    if (!httpDate.isNullOrBlank()) {
        val parsedMs = runCatching {
            val fmt = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            fmt.parse(httpDate)?.time
        }.getOrNull()
        if (parsedMs != null && parsedMs > nowMs) {
            return (parsedMs - nowMs).coerceIn(MIN_SERVER_RETRY_AFTER_MS, MAX_SERVER_RETRY_AFTER_MS)
        }
    }

    return null
}

internal fun isBillingOrPlanQuotaMessage(lower: String): Boolean =
    "check your plan" in lower ||
        "billing" in lower ||
        "free_tier" in lower ||
        "limit: 0" in lower ||
        "quota_limit_value" in lower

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
    val nextTemporaryFailureCount: Int,
    val detailHint: String? = null,
    val canRetryImmediately: Boolean = retryDelayMs == 0L,
    val serverRetryAfterMs: Long? = null
)

object ImageQuotaRetryPolicy {
    private const val QUOTA_BASE_BACKOFF_MS = 15_000L
    private const val QUOTA_MAX_BACKOFF_MS = 120_000L
    private const val TRANSIENT_BASE_BACKOFF_MS = 3_000L
    private const val TRANSIENT_MAX_BACKOFF_MS = 30_000L
    private const val JITTER_MIN_MULTIPLIER = 0.85
    private const val JITTER_SPAN = 0.30

    /**
     * Classifies Studio Images errors cleanly without ever misattributing a quota
     * error to App Check, respects server Retry-After hints (including daily UTC resets
     * from the Cloudflare Worker), never locks out the button after network/timeout/empty-image
     * issues, and applies bounded exponential backoff + jitter only to transient rate-limit
     * or 5xx overload failures.
     */
    fun classify(
        e: Throwable,
        consecutiveTemporaryFailures: Int = 0,
        appCheckState: AppCheckDiagnosticSnapshot = AppCheckDiagnosticState.getSnapshot(),
        modelName: String = GeminiDirectDefaults.IMAGE_MODEL,
        jitterFactorProvider: () -> Double = { Random.nextDouble() },
        nowMs: Long = System.currentTimeMillis()
    ): ImageErrorPolicyDecision {
        if (e is CloudflareImageException) {
            return classifyCloudflareException(
                e = e,
                consecutiveTemporaryFailures = consecutiveTemporaryFailures,
                jitterFactorProvider = jitterFactorProvider
            )
        }

        val mapped = mapFirebaseAiException(
            e = e,
            appCheckState = appCheckState,
            modelName = modelName,
            requestSource = "Image IA"
        )
        val httpStatus = mapped.httpStatus
        val code = mapped.code
        val chainText = collectExceptionChainText(e)
        val chainLower = chainText.lowercase()
        val serverRetryAfterMs = parseServerRetryAfterMs(chainText, nowMs = nowMs)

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

        val isNetworkDrop = category == ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK && (
            resolvedCode == GeminiErrorCode.NETWORK_ERROR.code ||
                e is UnknownHostException ||
                (e is IOException && e !is SSLException)
            )
        val isTimeout = category == ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK && (
            resolvedCode == GeminiErrorCode.UPSTREAM_TIMEOUT.code ||
                e is TimeoutCancellationException ||
                e is SocketTimeoutException ||
                e is RequestTimeoutException
            )
        val isEmptyImage = category == ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK &&
            resolvedCode == GeminiErrorCode.EMPTY_IMAGE.code

        val shouldApplyCooldown = when (category) {
            ImageErrorCategory.QUOTA_EXCEEDED -> true
            ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK -> !isNetworkDrop && !isTimeout && !isEmptyImage
            else -> false
        }

        val isBillingQuota = category == ImageErrorCategory.QUOTA_EXCEEDED && isBillingOrPlanQuotaMessage(chainLower)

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
                isTimeout ->
                    "La génération d’image a expiré. Vous pouvez réessayer dès maintenant."

                isNetworkDrop ->
                    "Connexion réseau interrompue pendant la génération d’image. Vérifiez votre accès Internet puis réessayez."

                isEmptyImage ->
                    if ("texte seul" in mapped.message.lowercase() || "sans image" in mapped.message.lowercase()) {
                        redactSecrets(mapped.message)
                    } else {
                        "Aucune image n’a été retournée par le serveur. Ajustez votre description et réessayez."
                    }

                httpStatus in 500..599 ->
                    "Erreur temporaire du serveur de génération d’images (HTTP $httpStatus). Réessayez dans quelques instants."

                else ->
                    "Le service de génération d’images est momentanément indisponible. Réessayez dans quelques instants."
            }

            ImageErrorCategory.CLIENT_OR_MODEL_ERROR -> when (resolvedCode) {
                GeminiErrorCode.SSL_ERROR.code ->
                    "Connexion sécurisée (SSL) impossible vers le service d’images. Vérifiez la date et l’heure du téléphone."
                GeminiErrorCode.MODEL_NOT_FOUND.code ->
                    "Le modèle de génération d’images ($modelName) est indisponible sur le projet configuré."
                GeminiErrorCode.UNSUPPORTED_MIME.code,
                GeminiErrorCode.BAD_REQUEST.code ->
                    "La demande ou l’image de référence n’a pas pu être traitée. Vérifiez la description ou choisissez une autre image."
                else ->
                    redactSecrets(mapped.message).ifBlank { "Échec de la génération d’image." }
            }
        }

        val detailHint = when (category) {
            ImageErrorCategory.QUOTA_EXCEEDED -> when {
                isBillingQuota ->
                    "Cause : quota ou plan Firebase Blaze requis/épuisé sur le projet $modelName. Aucune relance automatique effectuée."
                serverRetryAfterMs != null ->
                    "Indication serveur Retry-After : ${((serverRetryAfterMs + 999L) / 1000L)} s."
                else ->
                    "Cause : limitation temporaire de débit sur $modelName (HTTP ${if (httpStatus > 0) httpStatus else 429})."
            }

            ImageErrorCategory.AUTH_401,
            ImageErrorCategory.FORBIDDEN_403,
            ImageErrorCategory.APP_CHECK ->
                "Nouvelle tentative inutile tant que la configuration Firebase/App Check du projet n’est pas corrigée."

            ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK -> when {
                isNetworkDrop -> "Vous pouvez relancer immédiatement dès le retour d’Internet."
                isTimeout -> "Vous pouvez relancer immédiatement ou simplifier la description."
                isEmptyImage -> "Vous pouvez modifier le prompt ou l’image importée et relancer immédiatement."
                serverRetryAfterMs != null -> "Indication serveur Retry-After : ${((serverRetryAfterMs + 999L) / 1000L)} s."
                else -> "Surcharge serveur temporaire — nouvelle tentative possible après un court délai."
            }

            ImageErrorCategory.CLIENT_OR_MODEL_ERROR ->
                if (resolvedCode == GeminiErrorCode.UNSUPPORTED_MIME.code || resolvedCode == GeminiErrorCode.BAD_REQUEST.code) {
                    "Vous pouvez ajuster la description ou remplacer l’image de référence."
                } else {
                    null
                }
        }

        val nextTempFailures = if (shouldApplyCooldown) {
            (consecutiveTemporaryFailures + 1).coerceAtLeast(1)
        } else {
            0
        }
        val retryDelayMs = if (shouldApplyCooldown) {
            serverRetryAfterMs ?: computeExponentialBackoffWithJitterMs(
                category = category,
                failureCount = nextTempFailures,
                jitterFactorProvider = jitterFactorProvider
            )
        } else {
            0L
        }

        val canRetryImmediately = when (category) {
            ImageErrorCategory.AUTH_401,
            ImageErrorCategory.FORBIDDEN_403,
            ImageErrorCategory.APP_CHECK -> false
            else -> retryDelayMs == 0L
        }

        return ImageErrorPolicyDecision(
            category = category,
            code = resolvedCode,
            httpStatus = httpStatus,
            isTemporary = category.isTemporary,
            userMessage = userMessage,
            retryDelayMs = retryDelayMs,
            nextTemporaryFailureCount = nextTempFailures,
            detailHint = detailHint,
            canRetryImmediately = canRetryImmediately,
            serverRetryAfterMs = serverRetryAfterMs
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

    private fun classifyCloudflareException(
        e: CloudflareImageException,
        consecutiveTemporaryFailures: Int,
        jitterFactorProvider: () -> Double
    ): ImageErrorPolicyDecision {
        val code = e.code.uppercase()
        val http = e.httpStatus
        val serverRetryMs = if (e.retryAfterSeconds > 0) {
            (e.retryAfterSeconds.toLong() * 1000L).coerceIn(MIN_SERVER_RETRY_AFTER_MS, MAX_DAILY_RETRY_AFTER_MS)
        } else {
            null
        }
        val safeMsg = redactSecrets(e.message).trim()

        return when (code) {
            "SERVICE_NOT_CONFIGURED" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.CLIENT_OR_MODEL_ERROR,
                code = code,
                httpStatus = http,
                isTemporary = false,
                userMessage = safeMsg.ifBlank {
                    "Le service Studio Images (Cloudflare Workers AI) n’est pas encore configuré sur cette version."
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                detailHint = "Déployez le Worker Cloudflare et renseignez son URL HTTPS publique dans cloudflare_image_worker_url.",
                canRetryImmediately = false
            )

            "DEVICE_DAILY_LIMIT" -> {
                val delayMs = serverRetryMs ?: 0L
                val waitHint = if (delayMs > 0L) {
                    "Quota quotidien atteint (5 images/jour sur cet appareil). Réinitialisation à 00h00 UTC (${formatSafeCooldownDurationFr(((delayMs + 999L) / 1000L).toInt())})."
                } else {
                    "Quota quotidien atteint (5 images/jour sur cet appareil). Réinitialisation à 00h00 UTC."
                }
                ImageErrorPolicyDecision(
                    category = ImageErrorCategory.QUOTA_EXCEEDED,
                    code = code,
                    httpStatus = if (http > 0) http else 429,
                    isTemporary = true,
                    userMessage = safeMsg.ifBlank {
                        "Vous avez atteint la limite gratuite de 5 images par jour sur cet appareil. Revenez après 00h00 UTC."
                    },
                    retryDelayMs = delayMs,
                    nextTemporaryFailureCount = consecutiveTemporaryFailures + 1,
                    detailHint = waitHint,
                    canRetryImmediately = delayMs == 0L,
                    serverRetryAfterMs = serverRetryMs
                )
            }

            "IP_DAILY_LIMIT" -> {
                val delayMs = serverRetryMs ?: 0L
                ImageErrorPolicyDecision(
                    category = ImageErrorCategory.QUOTA_EXCEEDED,
                    code = code,
                    httpStatus = if (http > 0) http else 429,
                    isTemporary = true,
                    userMessage = safeMsg.ifBlank {
                        "Limite quotidienne atteinte sur ce réseau. Réessayez après 00h00 UTC."
                    },
                    retryDelayMs = delayMs,
                    nextTemporaryFailureCount = consecutiveTemporaryFailures + 1,
                    detailHint = "Plafond de sécurité par réseau (réinitialisation à 00h00 UTC).",
                    canRetryImmediately = delayMs == 0L,
                    serverRetryAfterMs = serverRetryMs
                )
            }

            "GLOBAL_DAILY_LIMIT" -> {
                val delayMs = serverRetryMs ?: 60_000L
                ImageErrorPolicyDecision(
                    category = ImageErrorCategory.QUOTA_EXCEEDED,
                    code = code,
                    httpStatus = if (http > 0) http else 429,
                    isTemporary = true,
                    userMessage = safeMsg.ifBlank {
                        "Le service gratuit de génération d’images a atteint son plafond quotidien global. Réessayez après 00h00 UTC."
                    },
                    retryDelayMs = delayMs,
                    nextTemporaryFailureCount = consecutiveTemporaryFailures + 1,
                    detailHint = "Plafond global gratuit Cloudflare Workers AI (9 000 Neurons/jour) atteint — aucun dépassement facturé.",
                    canRetryImmediately = false,
                    serverRetryAfterMs = serverRetryMs
                )
            }

            "CONCURRENT_REQUEST" -> {
                val delayMs = (serverRetryMs ?: 5_000L).coerceAtMost(60_000L)
                ImageErrorPolicyDecision(
                    category = ImageErrorCategory.QUOTA_EXCEEDED,
                    code = code,
                    httpStatus = if (http > 0) http else 429,
                    isTemporary = true,
                    userMessage = safeMsg.ifBlank {
                        "Une génération d’image est déjà en cours pour cet appareil. Patientez quelques secondes."
                    },
                    retryDelayMs = delayMs,
                    nextTemporaryFailureCount = consecutiveTemporaryFailures + 1,
                    detailHint = "Une seule requête à la fois est autorisée par appareil.",
                    canRetryImmediately = false,
                    serverRetryAfterMs = serverRetryMs
                )
            }

            "TOKEN_REPLAYED",
            "APP_CHECK_ERROR",
            "APP_CHECK_MISSING",
            "APP_CHECK_INVALID",
            "APP_CHECK_EXPIRED",
            "APP_CHECK_MISSING_JTI",
            "APP_CHECK_CLAIMS_INVALID",
            "APP_CHECK_KEY_UNKNOWN",
            "APP_CHECK_MISCONFIGURED" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.APP_CHECK,
                code = code,
                httpStatus = http,
                isTemporary = false,
                userMessage = safeMsg.ifBlank {
                    val statusSuffix = if (http > 0) " (HTTP $http)" else ""
                    "Vérification de sécurité Firebase App Check refusée$statusSuffix."
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                detailHint = if (code == "TOKEN_REPLAYED") {
                    "Ce jeton App Check a déjà été consommé. Relancez une nouvelle génération manuellement."
                } else {
                    "Nouvelle tentative inutile tant que la vérification Firebase App Check n’est pas valide."
                },
                canRetryImmediately = code == "TOKEN_REPLAYED"
            )

            "PAYLOAD_TOO_LARGE" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.CLIENT_OR_MODEL_ERROR,
                code = code,
                httpStatus = if (http > 0) http else 413,
                isTemporary = false,
                userMessage = safeMsg.ifBlank {
                    "L’image de référence dépasse la taille maximale autorisée (1,5 Mo)."
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                detailHint = "Choisissez une photo plus légère depuis la galerie ou reprenez une photo.",
                canRetryImmediately = true
            )

            "UNSUPPORTED_MEDIA",
            "UNSUPPORTED_CONTENT_TYPE",
            "INVALID_PROMPT",
            "INVALID_IMAGE_FIELD",
            "EMPTY_REFERENCE_IMAGE",
            "INVALID_DEVICE_ID" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.CLIENT_OR_MODEL_ERROR,
                code = code,
                httpStatus = http,
                isTemporary = false,
                userMessage = safeMsg.ifBlank {
                    "La demande ou l’image de référence n’a pas pu être traitée (JPEG, PNG ou WebP requis)."
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                detailHint = "Ajustez votre description ou choisissez une autre image.",
                canRetryImmediately = true
            )

            "NETWORK_ERROR", "UPSTREAM_TIMEOUT", "EMPTY_IMAGE" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK,
                code = code,
                httpStatus = http,
                isTemporary = true,
                userMessage = safeMsg.ifBlank {
                    when (code) {
                        "UPSTREAM_TIMEOUT" -> "La génération d’image a expiré. Vous pouvez réessayer dès maintenant."
                        "EMPTY_IMAGE" -> "Aucune image n’a été retournée par le modèle. Ajustez votre description et réessayez."
                        else -> "Connexion réseau interrompue pendant la génération d’image."
                    }
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                detailHint = "Vous pouvez relancer immédiatement.",
                canRetryImmediately = true
            )

            "SSL_ERROR" -> ImageErrorPolicyDecision(
                category = ImageErrorCategory.CLIENT_OR_MODEL_ERROR,
                code = code,
                httpStatus = http,
                isTemporary = false,
                userMessage = safeMsg.ifBlank {
                    "Connexion sécurisée (SSL) impossible vers le service Studio Images. Vérifiez la date et l’heure du téléphone."
                },
                retryDelayMs = 0L,
                nextTemporaryFailureCount = 0,
                canRetryImmediately = false
            )

            else -> {
                val isServer = http in 500..599 || code == "UPSTREAM_AI_ERROR" || code == "QUOTA_GUARD_UNAVAILABLE"
                val nextCount = if (isServer) consecutiveTemporaryFailures + 1 else 0
                val delayMs = if (isServer) {
                    (serverRetryMs ?: computeExponentialBackoffWithJitterMs(
                        category = ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK,
                        failureCount = nextCount,
                        jitterFactorProvider = jitterFactorProvider
                    )).coerceAtMost(60_000L)
                } else {
                    0L
                }
                val category = when {
                    http == 401 -> ImageErrorCategory.AUTH_401
                    http == 403 -> ImageErrorCategory.FORBIDDEN_403
                    http == 429 -> ImageErrorCategory.QUOTA_EXCEEDED
                    isServer -> ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK
                    else -> ImageErrorCategory.CLIENT_OR_MODEL_ERROR
                }
                ImageErrorPolicyDecision(
                    category = category,
                    code = code,
                    httpStatus = http,
                    isTemporary = category.isTemporary,
                    userMessage = safeMsg.ifBlank {
                        "Erreur temporaire du service de génération d’images. Réessayez dans quelques instants."
                    },
                    retryDelayMs = delayMs,
                    nextTemporaryFailureCount = nextCount,
                    detailHint = if (delayMs > 0L) {
                        "Nouvelle tentative possible après un court délai."
                    } else {
                        null
                    },
                    canRetryImmediately = delayMs == 0L && category != ImageErrorCategory.AUTH_401 && category != ImageErrorCategory.FORBIDDEN_403,
                    serverRetryAfterMs = serverRetryMs
                )
            }
        }
    }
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

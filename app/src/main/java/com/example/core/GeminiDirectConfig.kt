package com.example.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object GeminiDirectDefaults {
    const val FIREBASE_PROJECT_ID = "gen-lang-client-0373461867"
    const val PRIMARY_MODEL = "gemini-4-hydrogen"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    const val SECONDARY_FALLBACK_MODEL = "gemini-3.8-flash"
    const val IMAGE_MODEL = "gemini-nano-banana-2.1"
    const val BACKEND_LABEL = "Firebase AI Logic · App Check"
    const val AI_PROVIDER_LABEL = "Google AI (Gemini Developer API)"
    const val AI_ENDPOINT_URL = "https://firebasevertexai.googleapis.com"
    const val APP_CHECK_ENDPOINT_URL = "https://firebaseappcheck.googleapis.com"
    const val AI_SDK_VERSION = "firebase-ai 18.1.0 (BoM 35.1.0)"
}

enum class GeminiErrorCode(val code: String) {
    APP_CHECK_ERROR("APP_CHECK_ERROR"),
    PERMISSION_DENIED("PERMISSION_DENIED"),
    GENAI_CONFIG_NOT_FOUND("GENAI_CONFIG_NOT_FOUND"),
    MODEL_NOT_FOUND("MODEL_NOT_FOUND"),
    QUOTA_EXCEEDED("QUOTA_EXCEEDED"),
    UNSUPPORTED_MIME("UNSUPPORTED_MIME"),
    BAD_REQUEST("BAD_REQUEST"),
    UPSTREAM_TIMEOUT("UPSTREAM_TIMEOUT"),
    NETWORK_ERROR("NETWORK_ERROR"),
    SSL_ERROR("SSL_ERROR"),
    EMPTY_RESPONSE("EMPTY_RESPONSE"),
    EMPTY_IMAGE("EMPTY_IMAGE"),
    SERVER_ERROR("SERVER_ERROR")
}

data class GeminiRuntimeSnapshot(
    val backendLabel: String = GeminiDirectDefaults.BACKEND_LABEL,
    val firebaseProjectId: String = GeminiDirectDefaults.FIREBASE_PROJECT_ID,
    val primaryModel: String = GeminiDirectDefaults.PRIMARY_MODEL,
    val fallbackModel: String = GeminiDirectDefaults.FALLBACK_MODEL,
    val secondaryFallbackModel: String = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL,
    val imageModel: String = GeminiDirectDefaults.IMAGE_MODEL,
    val activeModel: String? = null,
    val lastAttestationProvider: String? = null,
    val lastEndpoint: String? = null,
    val apiReachable: Boolean? = null,
    val lastSuccessSource: String? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
    val lastHttpStatus: Int = 0,
    val lastCheckedAtMs: Long = 0L,
    val lastAppCheckMs: Long = 0L,
    val lastTtftMs: Long = 0L,
    val lastTotalMs: Long = 0L,
    val lastWebSearchMs: Long = 0L,
    val lastAttemptId: String? = null,
    val lastRequestSource: String? = null,
    val lastAttemptIndex: String? = null,
    val imageAttemptCount: Int = 0,
    val imageQuotaExceededCount: Int = 0,
    val imageCooldownBlockedCount: Int = 0,
    val lastImageErrorCategory: String? = null,
    val lastImageRetryDelayMs: Long = 0L,
    val lastImageCooldownUntilMs: Long = 0L
)

object GeminiRuntimeState {
    private val _stateFlow = MutableStateFlow(GeminiRuntimeSnapshot())
    val stateFlow: StateFlow<GeminiRuntimeSnapshot> = _stateFlow.asStateFlow()

    fun getSnapshot(): GeminiRuntimeSnapshot = _stateFlow.value

    fun recordTiming(
        appCheckMs: Long? = null,
        ttftMs: Long? = null,
        totalMs: Long? = null,
        webSearchMs: Long? = null
    ) {
        val current = _stateFlow.value
        _stateFlow.value = current.copy(
            lastAppCheckMs = appCheckMs ?: current.lastAppCheckMs,
            lastTtftMs = ttftMs ?: current.lastTtftMs,
            lastTotalMs = totalMs ?: current.lastTotalMs,
            lastWebSearchMs = webSearchMs ?: current.lastWebSearchMs
        )
    }

    fun recordConnectionCheck(
        reachable: Boolean,
        primaryModel: String = GeminiDirectDefaults.PRIMARY_MODEL,
        fallbackModel: String = GeminiDirectDefaults.FALLBACK_MODEL,
        imageModel: String = GeminiDirectDefaults.IMAGE_MODEL,
        errorCode: String? = null,
        errorMessage: String? = null,
        activeModel: String? = null,
        httpStatus: Int = 0,
        attestationProvider: String? = null,
        endpoint: String? = null
    ) {
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = reachable,
            primaryModel = primaryModel.ifBlank { _stateFlow.value.primaryModel },
            fallbackModel = fallbackModel.ifBlank { _stateFlow.value.fallbackModel },
            imageModel = imageModel.ifBlank { _stateFlow.value.imageModel },
            activeModel = if (reachable) activeModel?.ifBlank { fallbackModel } else _stateFlow.value.activeModel,
            lastAttestationProvider = attestationProvider ?: _stateFlow.value.lastAttestationProvider,
            lastEndpoint = endpoint ?: _stateFlow.value.lastEndpoint,
            lastErrorCode = if (reachable) null else errorCode,
            lastErrorMessage = if (reachable) null else errorMessage?.let(::redactSecrets),
            lastHttpStatus = if (reachable) 200 else httpStatus,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun recordSuccess(
        source: String,
        model: String = "",
        attestationProvider: String? = null,
        endpoint: String = GeminiDirectDefaults.AI_ENDPOINT_URL,
        attemptId: String? = null,
        attemptIndex: String? = null
    ) {
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = true,
            lastSuccessSource = source,
            activeModel = model.takeIf { it.isNotBlank() },
            lastAttestationProvider = attestationProvider?.takeIf { it.isNotBlank() },
            lastEndpoint = endpoint.takeIf { it.isNotBlank() },
            primaryModel = _stateFlow.value.primaryModel,
            lastErrorCode = null,
            lastErrorMessage = null,
            lastHttpStatus = 200,
            lastCheckedAtMs = System.currentTimeMillis(),
            lastAttemptId = attemptId?.takeIf { it.isNotBlank() },
            lastRequestSource = source.takeIf { it.isNotBlank() },
            lastAttemptIndex = attemptIndex?.takeIf { it.isNotBlank() }
        )
    }

    fun recordError(
        code: String,
        message: String,
        httpStatus: Int = 0,
        model: String? = null,
        attestationProvider: String? = null,
        endpoint: String? = null,
        attemptId: String? = null,
        requestSource: String? = null,
        attemptIndex: String? = null
    ) {
        val blocksReachability = code == GeminiErrorCode.APP_CHECK_ERROR.code ||
            code == GeminiErrorCode.PERMISSION_DENIED.code ||
            code == GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = if (blocksReachability) false else _stateFlow.value.apiReachable,
            activeModel = model?.takeIf { it.isNotBlank() },
            lastAttestationProvider = attestationProvider?.takeIf { it.isNotBlank() },
            lastEndpoint = endpoint?.takeIf { it.isNotBlank() },
            lastErrorCode = code,
            lastErrorMessage = redactSecrets(message),
            lastHttpStatus = httpStatus,
            lastCheckedAtMs = System.currentTimeMillis(),
            lastAttemptId = attemptId?.takeIf { it.isNotBlank() },
            lastRequestSource = requestSource?.takeIf { it.isNotBlank() },
            lastAttemptIndex = attemptIndex?.takeIf { it.isNotBlank() }
        )
    }

    fun recordImageTelemetry(
        incrementAttempt: Boolean = false,
        incrementQuotaExceeded: Boolean = false,
        incrementCooldownBlocked: Boolean = false,
        errorCategory: String? = null,
        retryDelayMs: Long? = null,
        cooldownUntilMs: Long? = null
    ) {
        val current = _stateFlow.value
        _stateFlow.value = current.copy(
            imageAttemptCount = current.imageAttemptCount + if (incrementAttempt) 1 else 0,
            imageQuotaExceededCount = current.imageQuotaExceededCount + if (incrementQuotaExceeded) 1 else 0,
            imageCooldownBlockedCount = current.imageCooldownBlockedCount + if (incrementCooldownBlocked) 1 else 0,
            lastImageErrorCategory = errorCategory ?: current.lastImageErrorCategory,
            lastImageRetryDelayMs = retryDelayMs ?: current.lastImageRetryDelayMs,
            lastImageCooldownUntilMs = cooldownUntilMs ?: current.lastImageCooldownUntilMs
        )
    }

    fun resetForTest() {
        _stateFlow.value = GeminiRuntimeSnapshot()
    }
}

sealed interface GeminiHealthResult {
    data class Ready(
        val primaryModel: String,
        val fallbackModel: String,
        val imageModel: String,
        val primaryAvailable: Boolean = true,
        val fallbackAvailable: Boolean = true,
        val imageAvailable: Boolean = true,
        val activeModel: String = fallbackModel
    ) : GeminiHealthResult

    data class NotReady(
        val code: String,
        val message: String,
        val httpStatus: Int = 0
    ) : GeminiHealthResult
}

class GeminiApiException(
    val code: String,
    val httpStatus: Int = 0,
    override val message: String,
    cause: Throwable? = null,
    val endpoint: String? = null,
    val model: String? = null,
    val attestationProvider: String? = null,
    val attemptId: String? = null,
    val requestSource: String? = null,
    val attemptIndex: String? = null
) : Exception(message, cause) {
    fun withContextIfMissing(
        model: String? = null,
        endpoint: String? = null,
        attestationProvider: String? = null,
        attemptId: String? = null,
        requestSource: String? = null,
        attemptIndex: String? = null
    ): GeminiApiException {
        val resolvedModel = this.model ?: model
        val resolvedEndpoint = this.endpoint ?: endpoint
        val resolvedProvider = this.attestationProvider ?: attestationProvider
        val resolvedAttemptId = this.attemptId ?: attemptId
        val resolvedRequestSource = this.requestSource ?: requestSource
        val resolvedAttemptIndex = this.attemptIndex ?: attemptIndex
        return if (
            resolvedModel == this.model &&
            resolvedEndpoint == this.endpoint &&
            resolvedProvider == this.attestationProvider &&
            resolvedAttemptId == this.attemptId &&
            resolvedRequestSource == this.requestSource &&
            resolvedAttemptIndex == this.attemptIndex
        ) {
            this
        } else {
            GeminiApiException(
                code = code,
                httpStatus = httpStatus,
                message = message,
                cause = cause,
                endpoint = resolvedEndpoint,
                model = resolvedModel,
                attestationProvider = resolvedProvider,
                attemptId = resolvedAttemptId,
                requestSource = resolvedRequestSource,
                attemptIndex = resolvedAttemptIndex
            )
        }
    }
}

fun redactSecrets(text: String): String = text
    .replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "[CLÉ_MASQUÉE]")
    .replace(Regex("AQ\\.[0-9A-Za-z_.-]{20,}"), "[CLÉ_MASQUÉE]")
    .replace(Regex("eyJ[0-9A-Za-z_-]{10,}\\.[0-9A-Za-z_-]{10,}\\.[0-9A-Za-z_-]{6,}"), "[JETON_MASQUÉ]")
    .replace(Regex("((?:debug[_ -]?token|debug[_ -]?secret|appcheck[_ -]?token)[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',}]+", RegexOption.IGNORE_CASE), "$1[JETON_MASQUÉ]")
    .replace(Regex("(x-goog-api-key[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',}]+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")
    .replace(Regex("(GEMINI_API_KEY\\s*[:=]\\s*[\"']?)[^\\s\"',}]+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")
    .replace(Regex("([?&]key=)[^&\\s\"']+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")

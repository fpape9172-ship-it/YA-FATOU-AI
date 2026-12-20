package com.example.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object GeminiDirectDefaults {
    const val FIREBASE_PROJECT_ID = "gen-lang-client-0373461867"
    const val PRIMARY_MODEL = "gemini-4-hydrogen"
    const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    const val IMAGE_MODEL = "gemini-nano-banana-2.1"
    const val BACKEND_LABEL = "Firebase AI Logic · App Check"
}

enum class GeminiErrorCode(val code: String) {
    APP_CHECK_ERROR("APP_CHECK_ERROR"),
    PERMISSION_DENIED("PERMISSION_DENIED"),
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
    val imageModel: String = GeminiDirectDefaults.IMAGE_MODEL,
    val apiReachable: Boolean? = null,
    val lastSuccessSource: String? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
    val lastCheckedAtMs: Long = 0L
)

object GeminiRuntimeState {
    private val _stateFlow = MutableStateFlow(GeminiRuntimeSnapshot())
    val stateFlow: StateFlow<GeminiRuntimeSnapshot> = _stateFlow.asStateFlow()

    fun getSnapshot(): GeminiRuntimeSnapshot = _stateFlow.value

    fun recordConnectionCheck(
        reachable: Boolean,
        primaryModel: String = GeminiDirectDefaults.PRIMARY_MODEL,
        fallbackModel: String = GeminiDirectDefaults.FALLBACK_MODEL,
        imageModel: String = GeminiDirectDefaults.IMAGE_MODEL,
        errorCode: String? = null,
        errorMessage: String? = null
    ) {
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = reachable,
            primaryModel = primaryModel.ifBlank { _stateFlow.value.primaryModel },
            fallbackModel = fallbackModel.ifBlank { _stateFlow.value.fallbackModel },
            imageModel = imageModel.ifBlank { _stateFlow.value.imageModel },
            lastErrorCode = if (reachable) null else errorCode,
            lastErrorMessage = if (reachable) null else errorMessage?.let(::redactSecrets),
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun recordSuccess(source: String, model: String = "") {
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = true,
            lastSuccessSource = source,
            primaryModel = model.ifBlank { _stateFlow.value.primaryModel },
            lastErrorCode = null,
            lastErrorMessage = null,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun recordError(code: String, message: String) {
        _stateFlow.value = _stateFlow.value.copy(
            apiReachable = if (code == GeminiErrorCode.APP_CHECK_ERROR.code || code == GeminiErrorCode.PERMISSION_DENIED.code) false else _stateFlow.value.apiReachable,
            lastErrorCode = code,
            lastErrorMessage = redactSecrets(message),
            lastCheckedAtMs = System.currentTimeMillis()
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
        val imageAvailable: Boolean = true
    ) : GeminiHealthResult

    data class NotReady(
        val code: String,
        val message: String
    ) : GeminiHealthResult
}

class GeminiApiException(
    val code: String,
    val httpStatus: Int = 0,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

fun redactSecrets(text: String): String = text
    .replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "[CLÉ_MASQUÉE]")
    .replace(Regex("AQ\\.[0-9A-Za-z_.-]{20,}"), "[CLÉ_MASQUÉE]")
    .replace(Regex("(x-goog-api-key[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"',}]+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")
    .replace(Regex("(GEMINI_API_KEY\\s*[:=]\\s*[\"']?)[^\\s\"',}]+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")
    .replace(Regex("([?&]key=)[^&\\s\"']+", RegexOption.IGNORE_CASE), "$1[CLÉ_MASQUÉE]")

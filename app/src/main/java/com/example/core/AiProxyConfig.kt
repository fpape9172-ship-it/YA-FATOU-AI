package com.example.core

import android.content.Context
import com.example.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.URI

private const val PROXY_PREFS_NAME = "yafatou_ai_proxy_prefs"
private const val PROXY_URL_KEY = "proxy_base_url"

enum class AiProxyErrorCode(val code: String) {
    PROXY_NOT_CONFIGURED("PROXY_NOT_CONFIGURED"),
    GEMINI_NOT_CONFIGURED("GEMINI_NOT_CONFIGURED"),
    GEMINI_AUTH_ERROR("GEMINI_AUTH_ERROR"),
    MODEL_NOT_FOUND("MODEL_NOT_FOUND"),
    QUOTA_EXCEEDED("QUOTA_EXCEEDED"),
    RATE_LIMITED("RATE_LIMITED"),
    UPSTREAM_TIMEOUT("UPSTREAM_TIMEOUT"),
    NETWORK_ERROR("NETWORK_ERROR"),
    SSL_ERROR("SSL_ERROR"),
    EMPTY_RESPONSE("EMPTY_RESPONSE"),
    SERVER_ERROR("SERVER_ERROR")
}

data class AiProxyRuntimeSnapshot(
    val serverUrl: String = "",
    val isConfigured: Boolean = false,
    val serverReachable: Boolean? = null,
    val geminiConfiguredOnServer: Boolean? = null,
    val primaryModel: String = "",
    val fallbackModel: String = "",
    val imageModel: String = "",
    val lastSuccessSource: String? = null,
    val lastErrorCode: String? = null,
    val lastErrorMessage: String? = null,
    val lastCheckedAtMs: Long = 0L
)

object AiProxyRuntimeState {
    private val _stateFlow = MutableStateFlow(AiProxyRuntimeSnapshot())
    val stateFlow: StateFlow<AiProxyRuntimeSnapshot> = _stateFlow.asStateFlow()

    fun getSnapshot(): AiProxyRuntimeSnapshot = _stateFlow.value

    fun updateConfiguredUrl(url: String) {
        val clean = normalizeProxyUrl(url)
        _stateFlow.value = _stateFlow.value.copy(
            serverUrl = clean,
            isConfigured = clean.isNotEmpty()
        )
    }

    fun recordHealthCheck(
        reachable: Boolean,
        geminiConfigured: Boolean?,
        primaryModel: String = "",
        fallbackModel: String = "",
        imageModel: String = "",
        errorMessage: String? = null,
        errorCode: String? = null
    ) {
        _stateFlow.value = _stateFlow.value.copy(
            serverReachable = reachable,
            geminiConfiguredOnServer = geminiConfigured,
            primaryModel = primaryModel.ifBlank { _stateFlow.value.primaryModel },
            fallbackModel = fallbackModel.ifBlank { _stateFlow.value.fallbackModel },
            imageModel = imageModel.ifBlank { _stateFlow.value.imageModel },
            lastErrorCode = if (reachable && geminiConfigured == true) null else errorCode,
            lastErrorMessage = if (reachable && geminiConfigured == true) null else errorMessage,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun recordSuccess(source: String, model: String = "") {
        _stateFlow.value = _stateFlow.value.copy(
            serverReachable = true,
            lastSuccessSource = source,
            primaryModel = model.ifBlank { _stateFlow.value.primaryModel },
            lastErrorCode = null,
            lastErrorMessage = null,
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun recordError(code: String, message: String) {
        _stateFlow.value = _stateFlow.value.copy(
            lastErrorCode = code,
            lastErrorMessage = redactSecrets(message),
            lastCheckedAtMs = System.currentTimeMillis()
        )
    }

    fun resetForTest() {
        _stateFlow.value = AiProxyRuntimeSnapshot()
    }
}

sealed interface AiProxyHealthResult {
    data class Ready(
        val primaryModel: String,
        val fallbackModel: String,
        val imageModel: String,
        val primaryAvailable: Boolean?,
        val fallbackAvailable: Boolean?,
        val imageAvailable: Boolean?
    ) : AiProxyHealthResult

    data class NotReady(
        val code: String,
        val message: String
    ) : AiProxyHealthResult
}

class AiProxyException(
    val code: String,
    val httpStatus: Int = 0,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)

fun normalizeProxyUrl(raw: String?): String {
    val trimmed = raw?.trim().orEmpty().trimEnd('/')
    if (trimmed.isEmpty()) return ""
    return trimmed
}

fun isValidProxyUrl(raw: String?, allowCleartextLocal: Boolean = BuildConfig.DEBUG): Boolean {
    val cleaned = normalizeProxyUrl(raw)
    if (cleaned.isEmpty()) return false
    return try {
        val uri = URI(cleaned)
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        if (host.isBlank()) return false
        when (scheme) {
            "https" -> true
            "http" -> allowCleartextLocal && (host == "10.0.2.2" || host == "localhost" || host == "127.0.0.1")
            else -> false
        }
    } catch (_: Exception) {
        false
    }
}

fun redactSecrets(text: String): String =
    text.replace(Regex("AIza[0-9A-Za-z_-]{20,}"), "[CLÉ_MASQUÉE]")

fun loadAiProxyUrl(context: Context): String {
    val prefs = context.applicationContext.getSharedPreferences(PROXY_PREFS_NAME, Context.MODE_PRIVATE)
    val saved = normalizeProxyUrl(prefs.getString(PROXY_URL_KEY, null))
    val resolved = when {
        saved.isNotEmpty() -> saved
        else -> normalizeProxyUrl(BuildConfig.AI_PROXY_URL)
    }
    AiProxyRuntimeState.updateConfiguredUrl(resolved)
    return resolved
}

fun saveAiProxyUrl(context: Context, rawUrl: String): Result<String> {
    val cleaned = normalizeProxyUrl(rawUrl)
    val prefs = context.applicationContext.getSharedPreferences(PROXY_PREFS_NAME, Context.MODE_PRIVATE)
    if (cleaned.isEmpty()) {
        prefs.edit().remove(PROXY_URL_KEY).commit()
        val fallback = normalizeProxyUrl(BuildConfig.AI_PROXY_URL)
        AiProxyRuntimeState.updateConfiguredUrl(fallback)
        return Result.success(fallback)
    }
    if (!isValidProxyUrl(cleaned)) {
        return Result.failure(
            IllegalArgumentException(
                "URL invalide. Entrez une adresse HTTPS valide du serveur intermédiaire (ex. https://votre-serveur.run.app)."
            )
        )
    }
    prefs.edit().putString(PROXY_URL_KEY, cleaned).commit()
    AiProxyRuntimeState.updateConfiguredUrl(cleaned)
    return Result.success(cleaned)
}

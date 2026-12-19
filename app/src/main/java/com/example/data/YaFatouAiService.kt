package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.example.core.AiProxyErrorCode
import com.example.core.AiProxyException
import com.example.core.AiProxyHealthResult
import com.example.core.AiProxyRuntimeState
import com.example.core.isValidProxyUrl
import com.example.core.normalizeProxyUrl
import com.example.core.redactSecrets
import com.example.model.AiSpace
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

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

open class YaFatouAiService(
    private val baseUrlProvider: () -> String = { AiProxyRuntimeState.getSnapshot().serverUrl },
    private val client: OkHttpClient = defaultHttpClient()
) {

    private fun requireBaseUrl(): String {
        val url = normalizeProxyUrl(baseUrlProvider())
        if (url.isEmpty() || !isValidProxyUrl(url)) {
            throw AiProxyException(
                code = AiProxyErrorCode.PROXY_NOT_CONFIGURED.code,
                message = "Le serveur intermédiaire Gemini n'est pas encore configuré. " +
                    "Ajoutez son URL HTTPS dans Profil & Paramètres → Serveur IA (ou via AI_PROXY_URL à la compilation)."
            )
        }
        return url
    }

    private fun attachmentToJson(attachment: MediaAttachment?): JSONObject? {
        if (attachment == null) return null
        return JSONObject().apply {
            put("displayName", attachment.displayName)
            put("mimeType", attachment.mimeType)
            put("kind", attachment.kind.name)
            when (attachment.kind) {
                AttachmentKind.CODE_OR_TEXT -> put("extractedText", attachment.extractedText.orEmpty())
                AttachmentKind.IMAGE, AttachmentKind.PDF, AttachmentKind.VIDEO -> {
                    attachment.inlineBytes?.let { bytes ->
                        put("inlineBase64", Base64.encodeToString(bytes, Base64.NO_WRAP))
                    }
                }
            }
        }
    }

    private suspend fun executeJsonRequest(request: Request): JSONObject = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val json = runCatching {
                    if (rawBody.isNotBlank()) JSONObject(rawBody) else JSONObject()
                }.getOrElse { JSONObject() }

                if (!response.isSuccessful) {
                    val code = json.optString("error").ifBlank {
                        when (response.code) {
                            404 -> AiProxyErrorCode.MODEL_NOT_FOUND.code
                            429 -> AiProxyErrorCode.QUOTA_EXCEEDED.code
                            504 -> AiProxyErrorCode.UPSTREAM_TIMEOUT.code
                            else -> AiProxyErrorCode.SERVER_ERROR.code
                        }
                    }
                    val serverMsg = redactSecrets(json.optString("message").trim())
                    val finalMsg = serverMsg.ifBlank {
                        "Erreur du serveur intermédiaire (HTTP ${response.code})."
                    }
                    throw AiProxyException(code = code, httpStatus = response.code, message = finalMsg)
                }
                json
            }
        } catch (e: AiProxyException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw AiProxyException(
                code = AiProxyErrorCode.UPSTREAM_TIMEOUT.code,
                message = "Le serveur intermédiaire met trop de temps à répondre. Réessayez.",
                cause = e
            )
        } catch (e: UnknownHostException) {
            throw AiProxyException(
                code = AiProxyErrorCode.NETWORK_ERROR.code,
                message = "Adresse du serveur IA introuvable (DNS). Vérifiez votre connexion Internet et l'URL du serveur.",
                cause = e
            )
        } catch (e: SSLException) {
            throw AiProxyException(
                code = AiProxyErrorCode.SSL_ERROR.code,
                message = "Connexion sécurisée HTTPS (SSL) impossible vers le serveur IA. Vérifiez la date/heure du téléphone et l'URL.",
                cause = e
            )
        } catch (e: IOException) {
            throw AiProxyException(
                code = AiProxyErrorCode.NETWORK_ERROR.code,
                message = "Impossible de joindre le serveur IA (${e.message ?: "erreur réseau"}).",
                cause = e
            )
        }
    }

    open suspend fun checkServerHealth(): AiProxyHealthResult {
        val baseUrl = try {
            requireBaseUrl()
        } catch (e: AiProxyException) {
            AiProxyRuntimeState.recordHealthCheck(
                reachable = false,
                geminiConfigured = null,
                errorCode = e.code,
                errorMessage = e.message
            )
            return AiProxyHealthResult.NotReady(e.code, e.message)
        }

        return try {
            val healthJson = executeJsonRequest(
                Request.Builder().url("$baseUrl/health").get().build()
            )
            val geminiConfigured = healthJson.optBoolean("geminiConfigured", false)
            val primaryModel = healthJson.optString("primaryModel")
            val fallbackModel = healthJson.optString("fallbackModel")
            val imageModel = healthJson.optString("imageModel")

            if (!geminiConfigured) {
                val msg = "Serveur joint, mais GEMINI_API_KEY n'est pas configurée côté serveur (backend/.env)."
                AiProxyRuntimeState.recordHealthCheck(
                    reachable = true,
                    geminiConfigured = false,
                    primaryModel = primaryModel,
                    fallbackModel = fallbackModel,
                    imageModel = imageModel,
                    errorCode = AiProxyErrorCode.GEMINI_NOT_CONFIGURED.code,
                    errorMessage = msg
                )
                return AiProxyHealthResult.NotReady(AiProxyErrorCode.GEMINI_NOT_CONFIGURED.code, msg)
            }

            val modelsResult = runCatching {
                executeJsonRequest(Request.Builder().url("$baseUrl/api/ai/models").get().build())
            }.getOrNull()

            val primaryAvailable = modelsResult?.let {
                if (it.has("primaryAvailable")) it.optBoolean("primaryAvailable") else null
            }
            val fallbackAvailable = modelsResult?.let {
                if (it.has("fallbackAvailable")) it.optBoolean("fallbackAvailable") else null
            }
            val imageAvailable = modelsResult?.let {
                if (it.has("imageAvailable")) it.optBoolean("imageAvailable") else null
            }

            AiProxyRuntimeState.recordHealthCheck(
                reachable = true,
                geminiConfigured = true,
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel
            )
            AiProxyHealthResult.Ready(
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel,
                primaryAvailable = primaryAvailable,
                fallbackAvailable = fallbackAvailable,
                imageAvailable = imageAvailable
            )
        } catch (e: AiProxyException) {
            AiProxyRuntimeState.recordHealthCheck(
                reachable = false,
                geminiConfigured = null,
                errorCode = e.code,
                errorMessage = e.message
            )
            AiProxyHealthResult.NotReady(e.code, e.message)
        }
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
        val baseUrl = requireBaseUrl()
        val historyArray = JSONArray().apply {
            sanitizeChatHistoryPairs(historyMessages).forEach { (role, text) ->
                put(JSONObject().put("role", role).put("text", text))
            }
        }
        val payload = JSONObject().apply {
            put("message", userText)
            put("history", historyArray)
            put("space", space.name)
            put("language", language)
            put("reasoningMode", reasoningMode.name)
            if (!webContext.isNullOrBlank()) {
                put("webContext", webContext)
            }
            attachmentToJson(attachment)?.let { put("attachment", it) }
        }

        val request = Request.Builder()
            .url("$baseUrl/api/ai/chat")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        Log.i(TAG, "POST /api/ai/chat space=${space.name} lang=$language mode=${reasoningMode.name}")
        val json = executeJsonRequest(request)
        val text = json.optString("text").trim()
        val model = json.optString("model")
        if (text.isBlank()) {
            throw AiProxyException(
                code = AiProxyErrorCode.EMPTY_RESPONSE.code,
                message = "Réponse vide reçue du serveur Gemini."
            )
        }
        AiProxyRuntimeState.recordSuccess("Chat Gemini", model)
        onStreamChunk(text)
        return text
    }

    open suspend fun streamSinglePrompt(
        promptText: String,
        attachment: MediaAttachment? = null,
        reasoningMode: ReasoningMode = ReasoningMode.BALANCED,
        onStreamChunk: (String) -> Unit
    ): String {
        val baseUrl = requireBaseUrl()
        val payload = JSONObject().apply {
            put("prompt", promptText)
            put("reasoningMode", reasoningMode.name)
            attachmentToJson(attachment)?.let { put("attachment", it) }
        }

        val request = Request.Builder()
            .url("$baseUrl/api/ai/generate")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val json = executeJsonRequest(request)
        val text = json.optString("text").trim()
        val model = json.optString("model")
        if (text.isBlank()) {
            throw AiProxyException(
                code = AiProxyErrorCode.EMPTY_RESPONSE.code,
                message = "Réponse vide reçue du serveur Gemini."
            )
        }
        AiProxyRuntimeState.recordSuccess("Génération IA", model)
        onStreamChunk(text)
        return text
    }

    open suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        val baseUrl = requireBaseUrl()
        val payload = JSONObject().apply {
            put("prompt", prompt)
            if (referenceBitmap != null) {
                val out = ByteArrayOutputStream()
                referenceBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
                put("referenceImageBase64", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                put("referenceMimeType", "image/jpeg")
            }
        }

        val request = Request.Builder()
            .url("$baseUrl/api/ai/image")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val json = executeJsonRequest(request)
        val base64Image = json.optString("imageBase64").trim()
        if (base64Image.isBlank()) return null
        val bytes = Base64.decode(base64Image, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also {
            AiProxyRuntimeState.recordSuccess("Image IA", json.optString("model"))
        }
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(65, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiHealthResult
import com.example.core.GeminiKeyStore
import com.example.core.GeminiRuntimeState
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
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"
private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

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
    "application/pdf",
    "video/mp4",
    "video/webm",
    "text/plain"
)

private fun isValidModelId(name: String): Boolean =
    Regex("^[a-zA-Z0-9._-]{3,100}$").matches(name)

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
    private val apiKeyProvider: () -> String = { "" },
    private val baseUrl: String = GeminiDirectDefaults.BASE_URL,
    private val primaryModel: String = GeminiDirectDefaults.PRIMARY_MODEL,
    private val fallbackModel: String = GeminiDirectDefaults.FALLBACK_MODEL,
    private val imageModel: String = GeminiDirectDefaults.IMAGE_MODEL,
    private val client: OkHttpClient = defaultHttpClient()
) {

    private fun requireApiKey(): String {
        val key = apiKeyProvider().trim()
        if (key.isEmpty()) {
            throw GeminiApiException(
                code = GeminiErrorCode.API_KEY_MISSING.code,
                message = "Aucune clé Gemini personnelle configurée. " +
                    "Créez-la gratuitement sur Google AI Studio puis enregistrez-la dans Profil & Paramètres."
            )
        }
        if (!GeminiKeyStore.isValidGeminiApiKeyFormat(key)) {
            throw GeminiApiException(
                code = GeminiErrorCode.API_KEY_INVALID.code,
                message = "La clé Gemini enregistrée est invalide. Vérifiez-la dans Profil & Paramètres."
            )
        }
        return key
    }

    private fun buildAttachmentParts(attachment: MediaAttachment?): JSONArray {
        val parts = JSONArray()
        if (attachment == null) return parts
        val displayName = attachment.displayName.take(160)
        val mimeType = attachment.mimeType.trim().lowercase()

        if (attachment.kind == AttachmentKind.CODE_OR_TEXT) {
            val extracted = attachment.extractedText.orEmpty().take(200_000)
            if (extracted.isNotBlank()) {
                parts.put(
                    JSONObject().put(
                        "text",
                        "=== FICHIER JOINT : $displayName (${mimeType.ifBlank { "text/plain" }}) ===\n$extracted\n=== FIN DU FICHIER ===\n"
                    )
                )
            }
            return parts
        }

        val bytes = attachment.inlineBytes
        if (bytes != null && bytes.isNotEmpty()) {
            if (mimeType !in ALLOWED_INLINE_MIMES) {
                throw GeminiApiException(
                    code = GeminiErrorCode.UNSUPPORTED_MIME.code,
                    httpStatus = 400,
                    message = "Type de fichier non pris en charge par Gemini : ${mimeType.ifBlank { "inconnu" }}."
                )
            }
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", mimeType)
                        .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP))
                )
            )
        }
        return parts
    }

    private fun thinkingConfigFor(modelName: String, reasoningMode: ReasoningMode): JSONObject? =
        when {
            modelName.contains("flash-lite") -> JSONObject().put("thinkingLevel", "MINIMAL")
            modelName.contains("gemini-3.8-flash") || modelName.contains("gemini-4-hydrogen") ->
                JSONObject().put("thinkingLevel", if (reasoningMode == ReasoningMode.DEEP) "MEDIUM" else "LOW")
            else -> null
        }

    private fun pickModels(reasoningMode: ReasoningMode): List<String> =
        if (reasoningMode == ReasoningMode.FAST) {
            listOf(fallbackModel, primaryModel)
        } else {
            listOf(primaryModel, fallbackModel)
        }.filter { it.isNotBlank() }.distinct()

    private fun mapHttpError(status: Int, rawMessage: String): GeminiApiException {
        val safeMsg = redactSecrets(rawMessage).trim().take(280)
        return when (status) {
            401, 403 -> GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = status,
                message = "Clé Gemini refusée par Google (HTTP $status). Vérifiez que votre clé personnelle est active et autorisée pour l'API Gemini."
            )
            404 -> GeminiApiException(
                code = GeminiErrorCode.MODEL_NOT_FOUND.code,
                httpStatus = 404,
                message = "Modèle Gemini introuvable ou non disponible pour votre clé.${if (safeMsg.isNotBlank()) " ($safeMsg)" else ""}"
            )
            429 -> GeminiApiException(
                code = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = 429,
                message = "Quota temporaire Gemini atteint pour votre clé. Patientez quelques instants et réessayez."
            )
            400 -> {
                val lower = safeMsg.lowercase()
                if ("api key" in lower || "api_key" in lower) {
                    GeminiApiException(
                        code = GeminiErrorCode.API_KEY_INVALID.code,
                        httpStatus = 400,
                        message = "Clé Gemini invalide (HTTP 400). Vérifiez votre clé dans Profil & Paramètres."
                    )
                } else {
                    GeminiApiException(
                        code = GeminiErrorCode.BAD_REQUEST.code,
                        httpStatus = 400,
                        message = safeMsg.ifBlank { "Requête refusée par l'API Gemini (HTTP 400)." }
                    )
                }
            }
            in 500..599 -> GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = status,
                message = "Le service Google Gemini est temporairement indisponible (HTTP $status)."
            )
            else -> GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                httpStatus = status,
                message = "Erreur inattendue de l'API Gemini (HTTP $status)."
            )
        }
    }

    private fun isFailoverEligible(err: GeminiApiException): Boolean =
        err.httpStatus == 404 || err.httpStatus == 429 || err.httpStatus >= 500

    private suspend fun executeJsonRequest(request: Request): JSONObject = withContext(Dispatchers.IO) {
        try {
            client.newCall(request).execute().use { response ->
                val rawBody = response.body?.string().orEmpty()
                val json = runCatching {
                    if (rawBody.isNotBlank()) JSONObject(rawBody) else JSONObject()
                }.getOrElse { JSONObject() }

                if (!response.isSuccessful) {
                    val errorMsg = json.optJSONObject("error")?.optString("message")
                        ?.takeIf { it.isNotBlank() }
                        ?: rawBody.take(240)
                    throw mapHttpError(response.code, errorMsg)
                }
                json
            }
        } catch (e: GeminiApiException) {
            throw e
        } catch (e: SocketTimeoutException) {
            throw GeminiApiException(
                code = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
                message = "L'API Google Gemini a mis trop de temps à répondre. Réessayez.",
                cause = e
            )
        } catch (e: UnknownHostException) {
            throw GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                message = "Serveur Google Gemini introuvable (DNS). Vérifiez votre connexion Internet.",
                cause = e
            )
        } catch (e: SSLException) {
            throw GeminiApiException(
                code = GeminiErrorCode.SSL_ERROR.code,
                message = "Connexion sécurisée HTTPS (SSL) impossible vers Google Gemini. Vérifiez la date/heure du téléphone.",
                cause = e
            )
        } catch (e: IOException) {
            throw GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                message = "Impossible de joindre Google Gemini (${redactSecrets(e.message ?: "erreur réseau")}).",
                cause = e
            )
        }
    }

    private suspend fun invokeGenerateContent(
        apiKey: String,
        modelName: String,
        contents: JSONArray,
        systemInstruction: String?,
        reasoningMode: ReasoningMode,
        isImage: Boolean = false
    ): JSONObject {
        if (!isValidModelId(modelName)) {
            throw GeminiApiException(
                code = GeminiErrorCode.MODEL_NOT_FOUND.code,
                httpStatus = 400,
                message = "Nom de modèle Gemini invalide."
            )
        }
        val payload = JSONObject().put("contents", contents)
        if (!systemInstruction.isNullOrBlank()) {
            payload.put(
                "systemInstruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemInstruction)))
            )
        }
        val genConfig = JSONObject()
        if (isImage) {
            genConfig.put("responseModalities", JSONArray().put("IMAGE"))
        } else {
            thinkingConfigFor(modelName, reasoningMode)?.let { genConfig.put("thinkingConfig", it) }
        }
        if (genConfig.length() > 0) {
            payload.put("generationConfig", genConfig)
        }

        val cleanBase = baseUrl.trimEnd('/')
        val encodedModel = URLEncoder.encode(modelName, "UTF-8")
        val request = Request.Builder()
            .url("$cleanBase/v1beta/models/$encodedModel:generateContent")
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", apiKey)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        Log.i(TAG, "POST /v1beta/models/$modelName:generateContent image=$isImage mode=${reasoningMode.name}")
        return executeJsonRequest(request)
    }

    private fun extractCandidateText(data: JSONObject): Pair<String, String> {
        val candidates = data.optJSONArray("candidates")
        if (candidates == null || candidates.length() == 0) {
            val blockReason = data.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            return "" to blockReason
        }
        val first = candidates.optJSONObject(0) ?: return "" to ""
        val finishReason = first.optString("finishReason")
        val parts = first.optJSONObject("content")?.optJSONArray("parts") ?: return "" to finishReason
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val part = parts.optJSONObject(i) ?: continue
            if (part.optBoolean("thought", false)) continue
            val text = part.optString("text")
            if (text.isNotEmpty()) sb.append(text)
        }
        return sb.toString().trim() to finishReason
    }

    private suspend fun runTextWithFailover(
        contents: JSONArray,
        systemInstruction: String?,
        reasoningMode: ReasoningMode,
        sourceLabel: String
    ): String {
        val apiKey = requireApiKey()
        val candidates = pickModels(reasoningMode)
        var lastErr: GeminiApiException? = null

        for (index in candidates.indices) {
            val model = candidates[index]
            try {
                val json = invokeGenerateContent(
                    apiKey = apiKey,
                    modelName = model,
                    contents = contents,
                    systemInstruction = systemInstruction,
                    reasoningMode = reasoningMode,
                    isImage = false
                )
                val (text, finishReason) = extractCandidateText(json)
                if (text.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess(sourceLabel, model)
                    return text
                }
                lastErr = GeminiApiException(
                    code = GeminiErrorCode.EMPTY_RESPONSE.code,
                    message = if (finishReason.isNotBlank()) {
                        "Réponse vide ou interrompue par Gemini (raison : $finishReason)."
                    } else {
                        "Réponse vide reçue du modèle Gemini."
                    }
                )
            } catch (e: GeminiApiException) {
                lastErr = e
                if (index == candidates.lastIndex || !isFailoverEligible(e)) {
                    throw e
                }
            }
        }
        throw lastErr ?: GeminiApiException(
            code = GeminiErrorCode.EMPTY_RESPONSE.code,
            message = "Aucune réponse générée par Gemini."
        )
    }

    open suspend fun checkConnection(): GeminiHealthResult {
        val apiKey = try {
            requireApiKey()
        } catch (e: GeminiApiException) {
            GeminiRuntimeState.recordConnectionCheck(
                reachable = false,
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel,
                errorCode = e.code,
                errorMessage = e.message
            )
            return GeminiHealthResult.NotReady(e.code, e.message)
        }

        return try {
            val cleanBase = baseUrl.trimEnd('/')
            val request = Request.Builder()
                .url("$cleanBase/v1beta/models?pageSize=100")
                .header("x-goog-api-key", apiKey)
                .get()
                .build()
            val json = executeJsonRequest(request)
            val modelsArr = json.optJSONArray("models") ?: JSONArray()
            val names = buildSet {
                for (i in 0 until modelsArr.length()) {
                    val rawName = modelsArr.optJSONObject(i)?.optString("name").orEmpty()
                    val normalized = rawName.removePrefix("models/").trim()
                    if (normalized.isNotEmpty()) add(normalized)
                }
            }
            GeminiRuntimeState.recordConnectionCheck(
                reachable = true,
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel
            )
            GeminiHealthResult.Ready(
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel,
                primaryAvailable = primaryModel in names,
                fallbackAvailable = fallbackModel in names,
                imageAvailable = imageModel in names
            )
        } catch (e: GeminiApiException) {
            GeminiRuntimeState.recordConnectionCheck(
                reachable = false,
                primaryModel = primaryModel,
                fallbackModel = fallbackModel,
                imageModel = imageModel,
                errorCode = e.code,
                errorMessage = e.message
            )
            GeminiHealthResult.NotReady(e.code, e.message)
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
        val contents = JSONArray()
        sanitizeChatHistoryPairs(historyMessages).forEach { (role, text) ->
            contents.put(
                JSONObject()
                    .put("role", role)
                    .put("parts", JSONArray().put(JSONObject().put("text", text)))
            )
        }

        val userParts = buildAttachmentParts(attachment)
        val promptLines = buildList {
            add("[Espace: ${space.name} | Langue: $language]")
            if (!webContext.isNullOrBlank()) {
                add(webContext.trim().take(20_000))
                add("Synthétise la réponse à partir de ces sources récentes et indique les numéros [1], [2]. Si une donnée manque, dis-le clairement.")
            }
            add(userText)
        }
        userParts.put(JSONObject().put("text", promptLines.joinToString("\n")))
        contents.put(JSONObject().put("role", "user").put("parts", userParts))

        val reply = runTextWithFailover(
            contents = contents,
            systemInstruction = DEFAULT_SYSTEM_INSTRUCTION,
            reasoningMode = reasoningMode,
            sourceLabel = "Chat Gemini"
        )
        onStreamChunk(reply)
        return reply
    }

    open suspend fun streamSinglePrompt(
        promptText: String,
        attachment: MediaAttachment? = null,
        reasoningMode: ReasoningMode = ReasoningMode.BALANCED,
        onStreamChunk: (String) -> Unit
    ): String {
        val parts = buildAttachmentParts(attachment)
        parts.put(JSONObject().put("text", promptText))
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))

        val reply = runTextWithFailover(
            contents = contents,
            systemInstruction = DEFAULT_SYSTEM_INSTRUCTION,
            reasoningMode = reasoningMode,
            sourceLabel = "Génération IA"
        )
        onStreamChunk(reply)
        return reply
    }

    open suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        val apiKey = requireApiKey()
        val parts = JSONArray()
        if (referenceBitmap != null) {
            val out = ByteArrayOutputStream()
            referenceBitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
            parts.put(
                JSONObject().put(
                    "inlineData",
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
                )
            )
        }
        parts.put(JSONObject().put("text", prompt))
        val contents = JSONArray().put(JSONObject().put("role", "user").put("parts", parts))

        val json = invokeGenerateContent(
            apiKey = apiKey,
            modelName = imageModel,
            contents = contents,
            systemInstruction = null,
            reasoningMode = ReasoningMode.BALANCED,
            isImage = true
        )

        val candidates = json.optJSONArray("candidates") ?: return null
        val respParts = candidates.optJSONObject(0)
            ?.optJSONObject("content")
            ?.optJSONArray("parts") ?: return null
        for (i in 0 until respParts.length()) {
            val base64Image = respParts.optJSONObject(i)
                ?.optJSONObject("inlineData")
                ?.optString("data")
                ?.trim()
                .orEmpty()
            if (base64Image.isNotBlank()) {
                val bytes = Base64.decode(base64Image, Base64.DEFAULT)
                return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.also {
                    GeminiRuntimeState.recordSuccess("Image IA", imageModel)
                }
            }
        }
        return null
    }

    companion object {
        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}

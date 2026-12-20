package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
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
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L
private const val HEALTH_CHECK_TIMEOUT_MS = 20_000L
private const val MAX_INLINE_MEDIA_BYTES = 20 * 1024 * 1024

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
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
        if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
            return false
        }
        return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
            TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
    }
    return false
}

internal fun mapFirebaseAiException(e: Throwable): GeminiApiException {
    if (e is GeminiApiException) return e
    val raw = redactSecrets(e.message.orEmpty().trim())
    val lower = raw.lowercase()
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
        e is TimeoutCancellationException || e is SocketTimeoutException || e is RequestTimeoutException ->
            GeminiApiException(
                code = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
                message = "Le modèle Gemini a mis trop de temps à répondre. Réessayez.",
                cause = e
            )
        "app check" in lower || "appcheck" in lower || "attestation" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.APP_CHECK_ERROR.code,
                httpStatus = 403,
                message = "Vérification Firebase App Check refusée (HTTP 403). Vérifiez le jeton de débogage ou la clé reCAPTCHA Enterprise.",
                cause = e
            )
        e is QuotaExceededException || "429" in lower || "quota" in lower || "resource_exhausted" in lower || "rate limit" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = 429,
                message = "Quota temporaire Gemini atteint. Patientez quelques instants et réessayez.",
                cause = e
            )
        "403" in lower || "permission_denied" in lower || "forbidden" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.PERMISSION_DENIED.code,
                httpStatus = 403,
                message = "Accès refusé par Firebase AI Logic (HTTP 403). Vérifiez l'activation AI Logic et App Check sur ${GeminiDirectDefaults.FIREBASE_PROJECT_ID}.",
                cause = e
            )
        "404" in lower || "not found" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.MODEL_NOT_FOUND.code,
                httpStatus = 404,
                message = "Modèle Gemini indisponible via Firebase AI Logic : $raw",
                cause = e
            )
        "400" in lower || "invalid argument" in lower ->
            GeminiApiException(
                code = GeminiErrorCode.BAD_REQUEST.code,
                httpStatus = 400,
                message = raw.ifBlank { "Requête refusée par Firebase AI Logic (HTTP 400)." },
                cause = e
            )
        e is IOException ->
            GeminiApiException(
                code = GeminiErrorCode.NETWORK_ERROR.code,
                message = "Erreur réseau vers Firebase AI Logic : ${raw.ifBlank { "connexion interrompue" }}.",
                cause = e
            )
        else ->
            GeminiApiException(
                code = GeminiErrorCode.SERVER_ERROR.code,
                message = raw.ifBlank { "Erreur Firebase AI Logic inattendue." },
                cause = e
            )
    }
}

open class YaFatouAiService(
    private val primaryModelName: String = GeminiDirectDefaults.PRIMARY_MODEL,
    private val fallbackModelName: String = GeminiDirectDefaults.FALLBACK_MODEL,
    private val imageModelName: String = GeminiDirectDefaults.IMAGE_MODEL
) {
    private val systemContent: Content by lazy {
        content { text(DEFAULT_SYSTEM_INSTRUCTION) }
    }

    private fun createTextModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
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

    private val imageGenModel by lazy {
        Firebase.ai.generativeModel(
            modelName = imageModelName,
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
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
                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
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
        val attempts: List<Pair<() -> GenerativeModel, Pair<String, Long>>> =
            if (reasoningMode == ReasoningMode.FAST) {
                listOf(
                    { fallbackLiteModel } to (fallbackModelName to PRIMARY_TIMEOUT_MS),
                    { primaryLowModel } to (primaryModelName to FALLBACK_TIMEOUT_MS)
                )
            } else {
                val primaryGetter: () -> GenerativeModel =
                    if (reasoningMode == ReasoningMode.DEEP) ({ primaryMediumModel }) else ({ primaryLowModel })
                listOf(
                    primaryGetter to (primaryModelName to PRIMARY_TIMEOUT_MS),
                    { fallbackLiteModel } to (fallbackModelName to FALLBACK_TIMEOUT_MS)
                )
            }

        var lastError: Exception? = null
        for (index in attempts.indices) {
            val (modelGetter, meta) = attempts[index]
            val (modelName, timeoutMs) = meta
            try {
                val result = withTimeout(timeoutMs) {
                    block(modelGetter(), modelName)
                }
                if (result.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess(sourceLabel, modelName)
                    return result
                }
                throw GeminiApiException(
                    code = GeminiErrorCode.EMPTY_RESPONSE.code,
                    message = "Réponse vide reçue du modèle Gemini ($modelName)."
                )
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                Log.w(TAG, "Firebase AI model $modelName timed out after ${timeoutMs}ms", e)
                lastError = e
                if (index == attempts.lastIndex) {
                    throw mapFirebaseAiException(e)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Firebase AI model $modelName failed [${e::class.java.simpleName}]", e)
                if (index == attempts.lastIndex || !isTransientFirebaseAiFailure(e)) {
                    throw mapFirebaseAiException(e)
                }
                lastError = e
            }
        }
        throw mapFirebaseAiException(
            lastError ?: IllegalStateException("Aucune réponse générée par Firebase AI Logic.")
        )
    }

    open suspend fun checkConnection(): GeminiHealthResult {
        return try {
            val responseText = withTimeout(HEALTH_CHECK_TIMEOUT_MS) {
                fallbackLiteModel.generateContent("Réponds uniquement : OK").text.orEmpty().trim()
            }
            if (responseText.isBlank()) {
                val errMsg = "Réponse vide reçue lors du test Firebase AI Logic."
                GeminiRuntimeState.recordConnectionCheck(
                    reachable = false,
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName,
                    errorCode = GeminiErrorCode.EMPTY_RESPONSE.code,
                    errorMessage = errMsg
                )
                GeminiHealthResult.NotReady(GeminiErrorCode.EMPTY_RESPONSE.code, errMsg)
            } else {
                GeminiRuntimeState.recordConnectionCheck(
                    reachable = true,
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName
                )
                GeminiHealthResult.Ready(
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName
                )
            }
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                val mapped = mapFirebaseAiException(e)
                GeminiRuntimeState.recordConnectionCheck(
                    reachable = false,
                    primaryModel = primaryModelName,
                    fallbackModel = fallbackModelName,
                    imageModel = imageModelName,
                    errorCode = mapped.code,
                    errorMessage = mapped.message
                )
                return GeminiHealthResult.NotReady(mapped.code, mapped.message)
            }
            throw e
        } catch (e: Exception) {
            val mapped = mapFirebaseAiException(e)
            Log.e(TAG, "Firebase AI health check failed code=${mapped.code}", e)
            GeminiRuntimeState.recordConnectionCheck(
                reachable = false,
                primaryModel = primaryModelName,
                fallbackModel = fallbackModelName,
                imageModel = imageModelName,
                errorCode = mapped.code,
                errorMessage = mapped.message
            )
            GeminiHealthResult.NotReady(mapped.code, mapped.message)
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
                GeminiRuntimeState.recordSuccess("Image IA", imageModelName)
            }
            bitmap
        } catch (e: CancellationException) {
            if (e is TimeoutCancellationException) {
                throw mapFirebaseAiException(e)
            }
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Firebase AI image generation failed [${e::class.java.simpleName}]", e)
            throw mapFirebaseAiException(e)
        }
    }
}

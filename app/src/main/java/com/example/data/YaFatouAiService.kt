package com.example.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.model.AiSpace
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.google.firebase.Firebase
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.FinishReason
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

private const val TAG = "YaFatouAiService"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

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
    "deadline exceeded",
)

class YaFatouAiService {

    fun verifyFirebaseAiConfig() {
        val options = try {
            FirebaseApp.getInstance().options
        } catch (e: IllegalStateException) {
            throw IllegalStateException("Firebase n'est pas initialisé dans cette application.", e)
        }
        val projectId = options.projectId.orEmpty()
        val apiKey = options.apiKey
        if (projectId.isBlank() || projectId.contains("placeholder", ignoreCase = true) ||
            apiKey.isBlank() || apiKey.contains("Placeholder", ignoreCase = true)
        ) {
            Log.e(
                TAG,
                "Invalid Firebase config detected: projectId=$projectId, apiKeyLen=${apiKey.length}"
            )
            throw IllegalStateException(
                "Configuration Firebase absente ou invalide dans cet APK (projet=$projectId). " +
                    "Reconstruisez l'APK avec le vrai fichier app/google-services.json."
            )
        }
    }

    private fun buildSystemInstruction(): Content = content {
        text(
            "Tu es YA FATOU AI, un assistant d'intelligence artificielle avancé, précis, bienveillant et structuré. " +
                "Réponds dans la langue demandée par l'utilisateur (par défaut en français, sauf indication contraire dans le message). " +
                "Fournis des réponses claires, détaillées, avec raisonnement logique et mise en forme propre."
        )
    }

    private fun createGeneralModel(
        modelName: String,
        level: ThinkingLevel
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = buildSystemInstruction()
    )

    private val primaryBalancedModel by lazy {
        createGeneralModel("gemini-4-hydrogen", ThinkingLevel.LOW)
    }

    private val primaryDeepModel by lazy {
        createGeneralModel("gemini-4-hydrogen", ThinkingLevel.MEDIUM)
    }

    private val fallbackModel by lazy {
        createGeneralModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL)
    }

    private val imageGenModel by lazy {
        Firebase.ai.generativeModel(
            modelName = "gemini-nano-banana-2.1",
            generationConfig = generationConfig {
                responseModalities = listOf(ResponseModality.IMAGE)
            }
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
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

    private suspend fun runStreamingWithFallback(
        primary: NamedModel,
        fallback: NamedModel,
        block: suspend (NamedModel) -> String
    ): String {
        verifyFirebaseAiConfig()
        var primaryEmptyReason: String? = null
        try {
            Log.d(TAG, "Dispatching Gemini request to primary=${primary.name}")
            val result = withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
            if (result.isNotBlank()) {
                return result
            }
            primaryEmptyReason = "Primary model ${primary.name} completed with blank text."
            Log.w(TAG, "$primaryEmptyReason Failing over to ${fallback.name}.")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ${primary.name} timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back to ${fallback.name}", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                Log.e(TAG, "Non-transient Gemini error on ${primary.name} (${e::class.java.simpleName}): ${e.message}", e)
                throw e
            }
            Log.w(TAG, "Primary model ${primary.name} hit transient error (${e::class.java.simpleName}); falling back to ${fallback.name}", e)
        }

        Log.d(TAG, "Dispatching Gemini fallback request to ${fallback.name}" + (primaryEmptyReason?.let { " ($it)" } ?: ""))
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private data class NamedModel(val name: String, val model: GenerativeModel)

    private fun selectModels(reasoningMode: ReasoningMode): Pair<NamedModel, NamedModel> {
        val balanced = NamedModel("gemini-4-hydrogen(LOW)", primaryBalancedModel)
        val deep = NamedModel("gemini-4-hydrogen(MEDIUM)", primaryDeepModel)
        val fast = NamedModel("gemini-3.5-flash-lite(MINIMAL)", fallbackModel)
        return when (reasoningMode) {
            ReasoningMode.FAST -> fast to balanced
            ReasoningMode.BALANCED -> balanced to fast
            ReasoningMode.DEEP -> deep to fast
        }
    }

    suspend fun streamChatTurn(
        historyMessages: List<ChatMessage>,
        userText: String,
        attachment: MediaAttachment?,
        webContext: String?,
        space: AiSpace,
        language: String,
        reasoningMode: ReasoningMode,
        onStreamChunk: (String) -> Unit
    ): String {
        val (primary, fallback) = selectModels(reasoningMode)
        val sdkHistory = historyMessages.takeLast(14).map { msg ->
            content(role = if (msg.role == "model") "model" else "user") {
                text(msg.content)
            }
        }

        val promptContent = buildMultimodalContent(
            promptText = buildString {
                appendLine("[Espace actif: ${space.label} | Langue préférée: $language]")
                if (!webContext.isNullOrBlank()) {
                    appendLine(webContext)
                    appendLine("Synthétise la réponse en t'appuyant sur ces données Web récentes et cite les numéros de sources [1], [2]...")
                }
                append(userText)
            },
            attachment = attachment
        )

        Log.d(
            TAG,
            "streamChatTurn: space=${space.name}, lang=$language, mode=${reasoningMode.name}, " +
                "historyCount=${sdkHistory.size}, hasAttachment=${attachment != null}, hasWeb=${!webContext.isNullOrBlank()}"
        )

        return runStreamingWithFallback(primary, fallback) { named ->
            val startedAt = System.currentTimeMillis()
            val chat = named.model.startChat(history = sdkHistory)
            val accumulated = StringBuilder()
            var lastFinishReason: FinishReason? = null
            var chunkCount = 0

            chat.sendMessageStream(promptContent).collect { chunk ->
                chunkCount++
                lastFinishReason = chunk.candidates.firstOrNull()?.finishReason ?: lastFinishReason
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (accumulated.isEmpty()) {
                        Log.d(TAG, "${named.name} TTFT=${System.currentTimeMillis() - startedAt}ms")
                    }
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            val finalText = accumulated.toString()
            Log.d(
                TAG,
                "${named.name} completed: chunks=$chunkCount, chars=${finalText.length}, finishReason=$lastFinishReason, elapsed=${System.currentTimeMillis() - startedAt}ms"
            )
            if (finalText.isBlank() && lastFinishReason != null && lastFinishReason != FinishReason.STOP) {
                throw IllegalStateException("Réponse interrompue par Gemini (raison: $lastFinishReason).")
            }
            finalText
        }
    }

    suspend fun streamSinglePrompt(
        promptText: String,
        attachment: MediaAttachment? = null,
        reasoningMode: ReasoningMode = ReasoningMode.BALANCED,
        onStreamChunk: (String) -> Unit
    ): String {
        val (primary, fallback) = selectModels(reasoningMode)
        val inputContent = buildMultimodalContent(promptText, attachment)
        Log.d(TAG, "streamSinglePrompt: mode=${reasoningMode.name}, hasAttachment=${attachment != null}")

        return runStreamingWithFallback(primary, fallback) { named ->
            val startedAt = System.currentTimeMillis()
            val accumulated = StringBuilder()
            var lastFinishReason: FinishReason? = null
            var chunkCount = 0

            named.model.generateContentStream(inputContent).collect { chunk ->
                chunkCount++
                lastFinishReason = chunk.candidates.firstOrNull()?.finishReason ?: lastFinishReason
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    if (accumulated.isEmpty()) {
                        Log.d(TAG, "${named.name} TTFT=${System.currentTimeMillis() - startedAt}ms")
                    }
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            val finalText = accumulated.toString()
            Log.d(
                TAG,
                "${named.name} completed: chunks=$chunkCount, chars=${finalText.length}, finishReason=$lastFinishReason, elapsed=${System.currentTimeMillis() - startedAt}ms"
            )
            if (finalText.isBlank() && lastFinishReason != null && lastFinishReason != FinishReason.STOP) {
                throw IllegalStateException("Réponse interrompue par Gemini (raison: $lastFinishReason).")
            }
            finalText
        }
    }

    suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        verifyFirebaseAiConfig()
        Log.d(TAG, "generateImage: model=gemini-nano-banana-2.1, hasRef=${referenceBitmap != null}")
        return withTimeout(IMAGE_TIMEOUT_MS) {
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
                ?.firstOrNull()
                ?.image
        }
    }

    private fun buildMultimodalContent(
        promptText: String,
        attachment: MediaAttachment?
    ): Content = content {
        if (attachment != null) {
            when (attachment.kind) {
                AttachmentKind.IMAGE -> {
                    val bytes = attachment.inlineBytes
                    if (bytes != null) {
                        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (bmp != null) {
                            image(bmp)
                        } else {
                            inlineData(bytes, attachment.mimeType)
                        }
                    }
                }
                AttachmentKind.PDF, AttachmentKind.VIDEO -> {
                    attachment.inlineBytes?.let { bytes ->
                        inlineData(bytes, attachment.mimeType)
                    }
                }
                AttachmentKind.CODE_OR_TEXT -> {
                    val fileContent = attachment.extractedText.orEmpty()
                    text(
                        "=== FICHIER JOINT : ${attachment.displayName} (${attachment.mimeType}) ===\n" +
                            fileContent + "\n=== FIN DU FICHIER ===\n"
                    )
                }
            }
        }
        text(promptText)
    }
}

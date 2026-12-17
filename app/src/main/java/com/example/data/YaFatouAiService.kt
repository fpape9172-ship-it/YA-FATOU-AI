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

    private fun buildSystemInstruction(language: String): Content = content {
        text(
            "Tu es YA FATOU AI, un assistant d'intelligence artificielle avancé, précis, bienveillant et structuré. " +
                "Réponds principalement dans la langue configurée par l'utilisateur (code langue: $language), sauf si la question demande explicitement une autre langue. " +
                "Fournis des réponses claires, détaillées, avec raisonnement logique et mise en forme propre."
        )
    }

    private fun createGeneralModel(
        modelName: String,
        level: ThinkingLevel,
        language: String
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = buildSystemInstruction(language)
    )

    private val primaryBalancedModel by lazy {
        createGeneralModel("gemini-4-hydrogen", ThinkingLevel.LOW, "fr")
    }

    private val primaryDeepModel by lazy {
        createGeneralModel("gemini-4-hydrogen", ThinkingLevel.MEDIUM, "fr")
    }

    private val fallbackModel by lazy {
        createGeneralModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, "fr")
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

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    private fun selectModels(reasoningMode: ReasoningMode): Pair<GenerativeModel, GenerativeModel> {
        return when (reasoningMode) {
            ReasoningMode.FAST -> fallbackModel to primaryBalancedModel
            ReasoningMode.BALANCED -> primaryBalancedModel to fallbackModel
            ReasoningMode.DEEP -> primaryDeepModel to fallbackModel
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

        return runWithFallback(primary, fallback) { model ->
            val chat = model.startChat(history = sdkHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            accumulated.toString()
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
        return runWithFallback(primary, fallback) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(inputContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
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

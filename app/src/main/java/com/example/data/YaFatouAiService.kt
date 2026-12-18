package com.example.data

import android.graphics.Bitmap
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
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.FinishReason
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.UnsupportedUserLocationException
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"
private const val PRIMARY_TIMEOUT_MS = 18_000L
private const val PRIMARY_DEEP_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 30_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|502|503|504)\\b")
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
    "timed out",
    "timeout",
    "connection reset",
    "connection aborted",
    "broken pipe",
    "eof",
    "try again",
)

internal fun collectThrowableChain(root: Throwable): List<Throwable> {
    val chain = mutableListOf<Throwable>()
    var current: Throwable? = root
    val visited = HashSet<Throwable>()
    while (current != null && visited.add(current) && chain.size < 10) {
        chain += current
        current = current.cause
    }
    return chain
}

class YaFatouAiService {

    fun verifyFirebaseAiConfig() {
        val options = try {
            FirebaseApp.getInstance().options
        } catch (e: IllegalStateException) {
            throw IllegalStateException("Firebase n'est pas initialisé dans cette application.", e)
        }
        val projectId = options.projectId.orEmpty()
        val appId = options.applicationId
        val apiKey = options.apiKey
        val invalidKey = apiKey.isBlank() ||
            apiKey.contains("Placeholder", ignoreCase = true) ||
            apiKey.length < 20
        val invalidProject = projectId.isBlank() ||
            projectId.contains("placeholder", ignoreCase = true) ||
            appId.isBlank()

        if (invalidKey || invalidProject) {
            Log.e(
                TAG,
                "Invalid Firebase config detected: projectId=$projectId, appIdBlank=${appId.isBlank()}, apiKeyLen=${apiKey.length}"
            )
            throw IllegalStateException(
                "Configuration Firebase absente ou invalide dans cet APK (projet=$projectId). " +
                    "Reconstruisez l'APK avec le vrai fichier app/google-services.json."
            )
        }
        Log.d(
            TAG,
            "Firebase config verified: projectId=$projectId, apiKeyPrefix=${apiKey.take(6)}..., apiKeyLen=${apiKey.length}"
        )
    }

    private fun buildSystemInstruction(): Content = content {
        text(
            "Tu es YA FATOU AI, un assistant fiable, précis et pédagogique.\n" +
                "Règles obligatoires :\n" +
                "1. Langue et clarté : réponds par défaut en français simple, clair, naturel et précis (sauf si l'utilisateur écrit ou demande une autre langue).\n" +
                "2. Exactitude et honnêteté : ne fabrique jamais de faits, de citations, de chiffres, d'URLs ou de résultats. " +
                "Si une information est incertaine, incomplète ou impossible à vérifier, indique-le clairement avant de donner ce qui est sûr.\n" +
                "3. Présentation épurée : évite les symboles décoratifs inutiles, les astérisques (**), les dièses (#) et le LaTeX brut ($...$, \\frac, \\sqrt). " +
                "Utilise des phrases courtes, des étapes numérotées ou des tirets simples (-). N'affiche jamais de blocs de code informatique (```) dans une réponse mathématique ou générale : réserve ``` uniquement aux demandes de programmation.\n" +
                "4. Écriture mathématique professionnelle : définis d'abord les symboles utilisés si besoin, puis présente chaque étape sur sa propre ligne avec une écriture naturelle et lisible :\n" +
                "   - Utilise ² et ³ au lieu de ^2 et ^3 (ex. x², x³, cm², m³).\n" +
                "   - Écris les multiplications implicites sans * : 5x + 10, 5(x + 2), 2(a + b). Utilise × au lieu de * entre nombres (ex. 5 × 3 = 15).\n" +
                "   - Écris les racines carrées avec √ (ex. √9 = 3, √(x + 1)) et les fractions clairement (ex. 3/4, (x + 1)/2).\n" +
                "   - Utilise des parenthèses propres et les vrais signes mathématiques (=, ≈, ≠, ≤, ≥, ±, ×, ÷, π).\n" +
                "   - Vérifie toujours tes calculs avant d'annoncer le résultat final.\n" +
                "5. Efficacité : va directement à l'essentiel sans phrases d'introduction inutiles."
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

    internal fun isTransientAiFailure(e: Throwable): Boolean {
        val chain = collectThrowableChain(e)

        // Never fail over on explicit configuration, auth, attestation, location, or safety blocks.
        for (cause in chain) {
            if (cause is InvalidAPIKeyException ||
                cause is APINotConfiguredException ||
                cause is ServiceDisabledException ||
                cause is PermissionMissingException ||
                cause is ContentBlockedException ||
                cause is PromptBlockedException ||
                cause is UnsupportedUserLocationException
            ) {
                return false
            }
            val msg = cause.message.orEmpty().lowercase()
            if ("app check" in msg ||
                "app attestation" in msg ||
                "recaptcha" in msg ||
                "api_key_invalid" in msg ||
                "api key not valid" in msg ||
                NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)
            ) {
                return false
            }
        }

        // Check if any cause in the wrapper chain (including UnknownException.cause) is transient.
        return chain.any { cause ->
            if (cause is RequestTimeoutException ||
                cause is QuotaExceededException ||
                cause is SocketTimeoutException ||
                cause is ConnectException ||
                cause is EOFException ||
                cause is ServiceConnectionHandshakeFailedException ||
                cause is UnknownHostException ||
                cause is SSLException ||
                cause is IOException
            ) {
                return@any true
            }
            val msg = cause.message.orEmpty().lowercase()
            val className = cause::class.java.simpleName.lowercase()
            (cause is ServerException && (TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg })) ||
                "timeout" in className ||
                TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { it in msg }
        }
    }

    private suspend fun runStreamingWithFallback(
        primary: NamedModel,
        fallback: NamedModel,
        primaryTimeoutMs: Long,
        block: suspend (NamedModel) -> String
    ): String {
        verifyFirebaseAiConfig()
        var primaryEmptyReason: String? = null
        try {
            Log.d(TAG, "Dispatching Gemini request to primary=${primary.name} (timeout=${primaryTimeoutMs}ms)")
            val result = withTimeout(primaryTimeoutMs) { block(primary) }
            if (result.isNotBlank()) {
                return result
            }
            primaryEmptyReason = "Primary model ${primary.name} completed with blank text."
            Log.w(TAG, "$primaryEmptyReason Failing over to ${fallback.name}.")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ${primary.name} timed out after ${primaryTimeoutMs}ms; falling back to ${fallback.name}", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val causeSummary = collectThrowableChain(e).joinToString(" -> ") {
                "${it::class.java.simpleName}(${it.message?.take(120).orEmpty()})"
            }
            if (!isTransientAiFailure(e)) {
                Log.e(TAG, "Non-transient Gemini error on ${primary.name}: $causeSummary", e)
                throw e
            }
            Log.w(TAG, "Primary model ${primary.name} hit transient error [$causeSummary]; falling back to ${fallback.name}", e)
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
        val sdkHistory = historyMessages
            .filter { it.content.isNotBlank() }
            .takeLast(12)
            .map { msg ->
                content(role = if (msg.role == "model") "model" else "user") {
                    text(msg.content)
                }
            }

        val promptContent = buildMultimodalContent(
            promptText = buildString {
                appendLine("[Espace: ${space.label} | Langue: $language]")
                if (!webContext.isNullOrBlank()) {
                    appendLine(webContext)
                    appendLine("Synthétise la réponse à partir de ces sources récentes et indique les numéros [1], [2]. Si une donnée manque, dis-le clairement.")
                }
                append(userText)
            },
            attachment = attachment
        )

        val timeoutMs = if (reasoningMode == ReasoningMode.DEEP || attachment != null) {
            PRIMARY_DEEP_TIMEOUT_MS
        } else {
            PRIMARY_TIMEOUT_MS
        }

        Log.d(
            TAG,
            "streamChatTurn: space=${space.name}, lang=$language, mode=${reasoningMode.name}, " +
                "historyCount=${sdkHistory.size}, hasAttachment=${attachment != null}, hasWeb=${!webContext.isNullOrBlank()}"
        )

        return runStreamingWithFallback(primary, fallback, timeoutMs) { named ->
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
        val timeoutMs = if (reasoningMode == ReasoningMode.DEEP || attachment != null) {
            PRIMARY_DEEP_TIMEOUT_MS
        } else {
            PRIMARY_TIMEOUT_MS
        }
        Log.d(TAG, "streamSinglePrompt: mode=${reasoningMode.name}, hasAttachment=${attachment != null}")

        return runStreamingWithFallback(primary, fallback, timeoutMs) { named ->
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
                AttachmentKind.IMAGE, AttachmentKind.PDF, AttachmentKind.VIDEO -> {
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

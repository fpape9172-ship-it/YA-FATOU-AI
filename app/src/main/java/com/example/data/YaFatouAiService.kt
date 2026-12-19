package com.example.data

import android.graphics.Bitmap
import android.util.Log
import com.example.core.AppCheckRuntimeState
import com.example.core.isPlaceholderProjectId
import com.example.core.isValidFirebaseApiKeyFormat
import com.example.core.redactDiagnosticSecrets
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
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLException

private const val TAG = "YaFatouAiService"

// First-token (TTFT) + mid-stream inactivity timeouts prevent killing healthy long answers
// while failing over quickly if the primary model stalls before emitting text.
private const val PRIMARY_FIRST_TOKEN_TIMEOUT_MS = 20_000L
private const val PRIMARY_DEEP_FIRST_TOKEN_TIMEOUT_MS = 25_000L
private const val STREAM_IDLE_TIMEOUT_MS = 15_000L
private const val PRIMARY_HARD_CAP_MS = 35_000L
private const val FALLBACK_TIMEOUT_MS = 30_000L
private const val IMAGE_TIMEOUT_MS = 60_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:404|429|502|503|504)\\b")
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
    "model not found",
    "model_not_found",
    "model is not supported",
)

internal class StreamStalledException(message: String) : Exception(message)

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

/**
 * Guarantees Gemini chat history constraints:
 * 1. Non-blank messages only.
 * 2. Trailing "user" turn(s) are stripped (sendMessageStream appends the current user turn,
 *    preventing duplicate consecutive user messages after retries or Room/Firestore sync).
 * 3. Strictly alternates user -> model -> user -> model (merges consecutive same-role turns).
 * 4. Always starts with "user" and ends with "model" within [maxMessages].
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

open class YaFatouAiService {

    fun verifyFirebaseAiConfig() {
        val options = try {
            FirebaseApp.getInstance().options
        } catch (e: IllegalStateException) {
            throw IllegalStateException("Firebase n'est pas initialisé dans cette application.", e)
        }
        val projectId = options.projectId.orEmpty().trim()
        val appId = options.applicationId.trim()
        val apiKey = options.apiKey.trim()
        val invalidKey = !isValidFirebaseApiKeyFormat(apiKey)
        val invalidProject = isPlaceholderProjectId(projectId) || appId.isBlank()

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
        if (AppCheckRuntimeState.getSnapshot().requiresProcessRestart) {
            throw IllegalStateException(
                "App Check : le nouveau jeton debug est enregistré, mais un redémarrage complet est requis pour l'activer " +
                    "(Profil & Paramètres → Redémarrer pour activer)."
            )
        }
        Log.d(
            TAG,
            "Firebase config verified: projectId=$projectId, apiKeyFormatValid=true, apiKeyLen=${apiKey.length}"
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
                "app_check" in msg ||
                "recaptcha" in msg ||
                "api_key_invalid" in msg ||
                "api key not valid" in msg ||
                "api_key_android_app_blocked" in msg ||
                "api_key_http_referrer_blocked" in msg ||
                "requests from this android client application are blocked" in msg ||
                "unauthenticated" in msg ||
                NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(msg)
            ) {
                return false
            }
        }

        // Check if any cause in the wrapper chain (including UnknownException.cause or stalled stream) is transient.
        return chain.any { cause ->
            if (cause is StreamStalledException ||
                cause is RequestTimeoutException ||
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

    private suspend fun executeWithStreamWatchdog(
        firstTokenTimeoutMs: Long,
        idleTimeoutMs: Long,
        hardCapMs: Long,
        block: suspend (markActivity: () -> Unit) -> String
    ): String {
        val startedAt = System.currentTimeMillis()
        val lastActivityAt = AtomicLong(startedAt)
        val hasFirstToken = AtomicBoolean(false)
        val stalledReason = AtomicBoolean(false)
        var stallMessage = "Stream stalled"

        return withTimeout(hardCapMs) {
            coroutineScope {
                var result = ""
                val workJob = launch {
                    result = block {
                        hasFirstToken.set(true)
                        lastActivityAt.set(System.currentTimeMillis())
                    }
                }
                val watchdogJob = launch {
                    while (workJob.isActive) {
                        delay(400L)
                        val now = System.currentTimeMillis()
                        val elapsedSinceActivity = now - lastActivityAt.get()
                        val allowedMs = if (hasFirstToken.get()) idleTimeoutMs else firstTokenTimeoutMs
                        if (elapsedSinceActivity >= allowedMs) {
                            stallMessage = if (hasFirstToken.get()) {
                                "Stream idle for ${elapsedSinceActivity}ms"
                            } else {
                                "No first token within ${elapsedSinceActivity}ms"
                            }
                            stalledReason.set(true)
                            workJob.cancel(CancellationException(stallMessage))
                            break
                        }
                    }
                }
                try {
                    workJob.join()
                } finally {
                    watchdogJob.cancel()
                }
                currentCoroutineContext().ensureActive()
                if (stalledReason.get()) {
                    throw StreamStalledException(stallMessage)
                }
                result
            }
        }
    }

    private suspend fun runStreamingWithFallback(
        primary: NamedModel,
        fallback: NamedModel,
        firstTokenTimeoutMs: Long,
        block: suspend (NamedModel, markActivity: () -> Unit) -> String
    ): String {
        verifyFirebaseAiConfig()
        var primaryEmptyReason: String? = null
        try {
            val activeProvider = AppCheckRuntimeState.getSnapshot().providerInstalled
            Log.i(
                TAG,
                "Dispatching Gemini request to primary=${primary.name}, appCheckProvider=$activeProvider " +
                    "(ttftTimeout=${firstTokenTimeoutMs}ms, idle=${STREAM_IDLE_TIMEOUT_MS}ms, cap=${PRIMARY_HARD_CAP_MS}ms)"
            )
            val result = executeWithStreamWatchdog(
                firstTokenTimeoutMs = firstTokenTimeoutMs,
                idleTimeoutMs = STREAM_IDLE_TIMEOUT_MS,
                hardCapMs = PRIMARY_HARD_CAP_MS
            ) { markActivity ->
                block(primary, markActivity)
            }
            if (result.isNotBlank()) {
                return result
            }
            primaryEmptyReason = "Primary model ${primary.name} completed with blank text."
            Log.w(TAG, "$primaryEmptyReason Failing over to ${fallback.name}.")
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model ${primary.name} hit hard cap (${PRIMARY_HARD_CAP_MS}ms); falling back to ${fallback.name}", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val causeSummary = collectThrowableChain(e).joinToString(" -> ") {
                val safeMsg = redactDiagnosticSecrets(it.message?.take(350).orEmpty())
                "${it::class.java.simpleName}($safeMsg)"
            }
            if (!isTransientAiFailure(e)) {
                Log.e(
                    TAG,
                    "Non-transient Gemini error on ${primary.name} [appCheck=${AppCheckRuntimeState.getSnapshot().providerInstalled}]: $causeSummary",
                    e
                )
                throw e
            }
            Log.w(TAG, "Primary model ${primary.name} hit transient error [$causeSummary]; falling back to ${fallback.name}", e)
        }

        Log.i(TAG, "Dispatching Gemini fallback request to ${fallback.name}" + (primaryEmptyReason?.let { " ($it)" } ?: ""))
        val fallbackResult = withTimeout(FALLBACK_TIMEOUT_MS) {
            block(fallback) {}
        }
        if (fallbackResult.isBlank()) {
            throw IllegalStateException("Réponse vide reçue de Gemini. Vérifiez votre connexion et réessayez.")
        }
        return fallbackResult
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
        val (primary, fallback) = selectModels(reasoningMode)
        val sanitizedPairs = sanitizeChatHistoryPairs(historyMessages, maxMessages = 12)
        val sdkHistory = sanitizedPairs.map { (role, text) ->
            content(role = role) {
                text(text)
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

        val firstTokenTimeoutMs = if (reasoningMode == ReasoningMode.DEEP || attachment != null) {
            PRIMARY_DEEP_FIRST_TOKEN_TIMEOUT_MS
        } else {
            PRIMARY_FIRST_TOKEN_TIMEOUT_MS
        }

        Log.i(
            TAG,
            "streamChatTurn: space=${space.name}, lang=$language, mode=${reasoningMode.name}, " +
                "rawHistory=${historyMessages.size}, sanitizedHistory=${sdkHistory.size}, " +
                "hasAttachment=${attachment != null}, hasWeb=${!webContext.isNullOrBlank()}"
        )

        return runStreamingWithFallback(primary, fallback, firstTokenTimeoutMs) { named, markActivity ->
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
                    markActivity()
                    if (accumulated.isEmpty()) {
                        Log.i(TAG, "${named.name} TTFT=${System.currentTimeMillis() - startedAt}ms")
                    }
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            val finalText = accumulated.toString()
            Log.i(
                TAG,
                "${named.name} completed: chunks=$chunkCount, chars=${finalText.length}, " +
                    "finishReason=$lastFinishReason, elapsed=${System.currentTimeMillis() - startedAt}ms"
            )
            if (finalText.isBlank() && lastFinishReason != null && lastFinishReason != FinishReason.STOP) {
                throw IllegalStateException("Réponse interrompue par Gemini (raison: $lastFinishReason).")
            }
            finalText
        }
    }

    open suspend fun streamSinglePrompt(
        promptText: String,
        attachment: MediaAttachment? = null,
        reasoningMode: ReasoningMode = ReasoningMode.BALANCED,
        onStreamChunk: (String) -> Unit
    ): String {
        val (primary, fallback) = selectModels(reasoningMode)
        val inputContent = buildMultimodalContent(promptText, attachment)
        val firstTokenTimeoutMs = if (reasoningMode == ReasoningMode.DEEP || attachment != null) {
            PRIMARY_DEEP_FIRST_TOKEN_TIMEOUT_MS
        } else {
            PRIMARY_FIRST_TOKEN_TIMEOUT_MS
        }
        Log.i(TAG, "streamSinglePrompt: mode=${reasoningMode.name}, hasAttachment=${attachment != null}")

        return runStreamingWithFallback(primary, fallback, firstTokenTimeoutMs) { named, markActivity ->
            val startedAt = System.currentTimeMillis()
            val accumulated = StringBuilder()
            var lastFinishReason: FinishReason? = null
            var chunkCount = 0

            named.model.generateContentStream(inputContent).collect { chunk ->
                chunkCount++
                lastFinishReason = chunk.candidates.firstOrNull()?.finishReason ?: lastFinishReason
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    markActivity()
                    if (accumulated.isEmpty()) {
                        Log.i(TAG, "${named.name} TTFT=${System.currentTimeMillis() - startedAt}ms")
                    }
                    accumulated.append(delta)
                    onStreamChunk(accumulated.toString())
                }
            }
            val finalText = accumulated.toString()
            Log.i(
                TAG,
                "${named.name} completed: chunks=$chunkCount, chars=${finalText.length}, " +
                    "finishReason=$lastFinishReason, elapsed=${System.currentTimeMillis() - startedAt}ms"
            )
            if (finalText.isBlank() && lastFinishReason != null && lastFinishReason != FinishReason.STOP) {
                throw IllegalStateException("Réponse interrompue par Gemini (raison: $lastFinishReason).")
            }
            finalText
        }
    }

    open suspend fun generateImage(
        prompt: String,
        referenceBitmap: Bitmap? = null
    ): Bitmap? {
        verifyFirebaseAiConfig()
        Log.i(TAG, "generateImage: model=gemini-nano-banana-2.1, hasRef=${referenceBitmap != null}")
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

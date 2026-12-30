package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiRuntimeState
import com.example.core.NetworkMonitor
import com.example.data.CLOUDFLARE_FLUX_MODEL
import com.example.data.ImageErrorCategory
import com.example.data.ImageQuotaRetryPolicy
import com.example.data.SchematicIntentDetector
import com.example.data.SchematicIntentResult
import com.example.data.SchematicMessageCodec
import com.example.data.StudioImageClient
import com.example.data.CloudflareImageException
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.VocationalPromptBuilder
import com.example.data.WebSearchBundle
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.describeExceptionClassChain
import com.example.data.newAttemptId
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel
import com.example.model.ChatMessage
import com.example.model.CodeLanguage
import com.example.model.CodeTaskMode
import com.example.model.ImageGenUiState
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.StudyMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLException

private const val TAG = "AiWorkspaceVM"

private data class PendingChatTurn(
    val existingConversationId: String?,
    val history: List<ChatMessage>,
    val userInput: String,
    val attachment: MediaAttachment?,
    val useWebSearch: Boolean,
    val autoReadAloud: Boolean,
    val language: String,
    val reasoningMode: ReasoningMode,
    val onConversationCreated: (String) -> Unit,
    val onSuccess: () -> Unit = {}
)

class AiWorkspaceViewModel(
    private val aiService: YaFatouAiService,
    private val webSearchService: WebSearchService,
    private val userDataRepository: UserDataRepository,
    val voiceManager: VoiceAssistantManager,
    private val networkMonitor: NetworkMonitor,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val jitterProvider: () -> Double = { kotlin.random.Random.nextDouble() },
    private val imageGenerationClient: StudioImageClient? = null
) : ViewModel() {

    private val _chatStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val chatStreamState: StateFlow<AiStreamState> = _chatStreamState.asStateFlow()

    private val _webSearchState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val webSearchState: StateFlow<AiStreamState> = _webSearchState.asStateFlow()

    private val _webSearchBundle = MutableStateFlow<WebSearchBundle?>(null)
    val webSearchBundle: StateFlow<WebSearchBundle?> = _webSearchBundle.asStateFlow()

    private val _studyState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val studyState: StateFlow<AiStreamState> = _studyState.asStateFlow()

    private val _vocationalState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val vocationalState: StateFlow<AiStreamState> = _vocationalState.asStateFlow()

    private val _codeState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val codeState: StateFlow<AiStreamState> = _codeState.asStateFlow()

    private val _translateState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val translateState: StateFlow<AiStreamState> = _translateState.asStateFlow()

    private val _docAnalyzerState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val docAnalyzerState: StateFlow<AiStreamState> = _docAnalyzerState.asStateFlow()

    private val _voiceAssistantState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val voiceAssistantState: StateFlow<AiStreamState> = _voiceAssistantState.asStateFlow()

    private val _imageGenState = MutableStateFlow<ImageGenUiState>(ImageGenUiState.Idle)
    val imageGenState: StateFlow<ImageGenUiState> = _imageGenState.asStateFlow()

    private val _imageDraftReferenceBitmap = MutableStateFlow<Bitmap?>(null)
    val imageDraftReferenceBitmap: StateFlow<Bitmap?> = _imageDraftReferenceBitmap.asStateFlow()

    private val _imageDraftPrompt = MutableStateFlow("")
    val imageDraftPrompt: StateFlow<String> = _imageDraftPrompt.asStateFlow()

    private val _imageDraftStyle = MutableStateFlow("Futuriste Émeraude")
    val imageDraftStyle: StateFlow<String> = _imageDraftStyle.asStateFlow()

    val isImageServiceConfigured: Boolean
        get() = imageGenerationClient?.isConfigured ?: true

    private var lastFailedChatTurn: PendingChatTurn? = null
    private var activeChatJob: Job? = null
    private var activeImageJob: Job? = null
    private val imageRequestInFlight = AtomicBoolean(false)
    private var consecutiveTemporaryImageFailures: Int = 0
    private var imageCooldownUntilMs: Long = 0L

    fun retryLastChatTurn() {
        val pending = lastFailedChatTurn ?: return
        sendChatTurn(
            existingConversationId = pending.existingConversationId,
            history = pending.history,
            userInput = pending.userInput,
            attachment = pending.attachment,
            useWebSearch = pending.useWebSearch,
            autoReadAloud = pending.autoReadAloud,
            language = pending.language,
            reasoningMode = pending.reasoningMode,
            onConversationCreated = pending.onConversationCreated,
            onSuccess = pending.onSuccess
        )
    }

    fun sendChatTurn(
        existingConversationId: String?,
        history: List<ChatMessage>,
        userInput: String,
        attachment: MediaAttachment?,
        useWebSearch: Boolean,
        autoReadAloud: Boolean,
        language: String,
        reasoningMode: ReasoningMode,
        onConversationCreated: (String) -> Unit,
        onSuccess: () -> Unit = {}
    ) {
        val cleanText = userInput.trim().ifBlank {
            if (attachment != null) "Analyse ce fichier joint : ${attachment.displayName}" else ""
        }
        if (cleanText.isBlank()) return

        // Deterministic offline vector schematic dispatch for main chat requests (when no attachment is sent).
        if (attachment == null) {
            val schematicIntent = SchematicIntentDetector.detect(cleanText)
            if (schematicIntent !is SchematicIntentResult.None) {
                if (activeChatJob?.isActive == true) {
                    Log.w(TAG, "sendChatTurn schematic ignored: another chat turn is already in progress.")
                    return
                }
                val localReply = when (schematicIntent) {
                    is SchematicIntentResult.Matched -> {
                        Log.i(TAG, "Local schematic matched: ${schematicIntent.schematic.id} (${schematicIntent.reason})")
                        SchematicMessageCodec.encodeSchematicReply(schematicIntent.schematic)
                    }
                    is SchematicIntentResult.Ambiguous -> {
                        Log.i(TAG, "Ambiguous schematic request; rendering inline picker.")
                        SchematicMessageCodec.encodeClarificationReply()
                    }
                    SchematicIntentResult.None -> ""
                }
                activeChatJob = viewModelScope.launch {
                    val convId: String? = if (!existingConversationId.isNullOrBlank()) {
                        existingConversationId
                    } else {
                        val created = userDataRepository.createConversation(
                            title = cleanText.take(60),
                            space = AiSpace.CHAT,
                            lastPreview = cleanText,
                            webSearchEnabled = false
                        )
                        created.onFailure { err ->
                            Log.e(TAG, "createConversation failed for local schematic turn ${safeErrSummary(err)}")
                        }
                        val newId = created.getOrNull()
                        if (newId != null) {
                            onConversationCreated(newId)
                        }
                        newId
                    }

                    val alreadyRecordedAsLastTurn = history.lastOrNull()?.let {
                        it.role == "user" && it.content.trim() == cleanText
                    } == true

                    if (convId != null && !alreadyRecordedAsLastTurn) {
                        userDataRepository.appendMessage(
                            conversationId = convId,
                            role = "user",
                            content = cleanText,
                            space = AiSpace.CHAT,
                            newTitleIfFirst = if (history.isEmpty()) cleanText.take(60) else null
                        ).onFailure { err ->
                            Log.e(TAG, "Failed to persist user schematic prompt for convId=$convId ${safeErrSummary(err)}")
                        }
                    }

                    if (convId != null) {
                        userDataRepository.appendMessage(
                            conversationId = convId,
                            role = "model",
                            content = localReply,
                            space = AiSpace.CHAT
                        ).onFailure { err ->
                            Log.e(TAG, "Failed to persist local schematic reply for convId=$convId ${safeErrSummary(err)}")
                        }
                    }

                    lastFailedChatTurn = null
                    onSuccess()
                    _chatStreamState.value = AiStreamState.Success(localReply, null)
                    if (autoReadAloud) {
                        voiceManager.speak(SchematicMessageCodec.stripMarkers(localReply), language)
                    }
                }
                return
            }
        }

        lastFailedChatTurn = PendingChatTurn(
            existingConversationId = existingConversationId,
            history = history,
            userInput = cleanText,
            attachment = attachment,
            useWebSearch = useWebSearch,
            autoReadAloud = autoReadAloud,
            language = language,
            reasoningMode = reasoningMode,
            onConversationCreated = onConversationCreated,
            onSuccess = onSuccess
        )

        if (!networkMonitor.isCurrentlyOnline()) {
            Log.w(TAG, "sendChatTurn aborted: device offline.")
            _chatStreamState.value = AiStreamState.Error(
                "Vous êtes hors ligne. Vérifiez votre Wi-Fi ou vos données mobiles puis réessayez."
            )
            return
        }

        if (activeChatJob?.isActive == true) {
            Log.w(TAG, "sendChatTurn ignored: another chat turn is already in progress.")
            return
        }

        activeChatJob = viewModelScope.launch {
            _chatStreamState.value = AiStreamState.Loading
            var resolvedConversationId = existingConversationId
            try {
                // Overlap live web search with local conversation creation when both are needed.
                val webSearchStartNs = System.nanoTime()
                val (convId, webBundle) = coroutineScope {
                    val webDeferred = if (useWebSearch) {
                        async { webSearchService.searchLive(cleanText, language) }
                    } else {
                        null
                    }
                    val createdId: String? = if (!existingConversationId.isNullOrBlank()) {
                        existingConversationId
                    } else {
                        val created = userDataRepository.createConversation(
                            title = cleanText.take(60),
                            space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                            lastPreview = cleanText,
                            webSearchEnabled = useWebSearch
                        )
                        created.onFailure { err ->
                            // Never let a local history write failure abort the AI request.
                            Log.e(TAG, "createConversation failed; continuing Gemini call without persistence ${safeErrSummary(err)}")
                        }
                        val newId = created.getOrNull()
                        if (newId != null) {
                            resolvedConversationId = newId
                            lastFailedChatTurn = lastFailedChatTurn?.copy(existingConversationId = newId)
                            onConversationCreated(newId)
                        }
                        newId
                    }
                    val bundle = webDeferred?.await()
                    createdId to bundle
                }
                if (useWebSearch) {
                    val webSearchMs = (System.nanoTime() - webSearchStartNs) / 1_000_000L
                    GeminiRuntimeState.recordTiming(webSearchMs = webSearchMs)
                }

                val alreadyRecordedAsLastTurn = history.lastOrNull()?.let {
                    it.role == "user" && it.content.trim() == cleanText
                } == true

                // Persist user turn concurrently with direct Gemini call to avoid delaying TTFT.
                val persistUserJob = if (convId != null && !alreadyRecordedAsLastTurn) {
                    launch {
                        userDataRepository.appendMessage(
                            conversationId = convId,
                            role = "user",
                            content = cleanText,
                            space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                            attachmentLabel = attachment?.displayName,
                            attachmentMime = attachment?.mimeType,
                            webGrounded = useWebSearch,
                            newTitleIfFirst = if (history.isEmpty()) cleanText.take(60) else null
                        ).onFailure { err ->
                            Log.e(TAG, "Failed to persist user message for convId=$convId ${safeErrSummary(err)}")
                        }
                    }
                } else {
                    null
                }

                val reply = aiService.streamChatTurn(
                    historyMessages = history,
                    userText = cleanText,
                    attachment = attachment,
                    webContext = webBundle?.contextForAi,
                    space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                    language = language,
                    reasoningMode = reasoningMode
                ) { partial ->
                    _chatStreamState.value = AiStreamState.Streaming(
                        text = partial,
                        sourcesSummary = webBundle?.sourcesSummary
                    )
                }

                if (reply.isBlank()) {
                    persistUserJob?.join()
                    Log.w(TAG, "Gemini returned blank reply for convId=$convId")
                    _chatStreamState.value = AiStreamState.Error(
                        "L'IA n'a renvoyé aucun texte. Touchez Réessayer ou passez en mode Rapide."
                    )
                    return@launch
                }



                // Surface completed answer & start TTS immediately; flush local SQLite writes asynchronously
                // while waiting for persistUserJob first to preserve strict user->model ordering.
                lastFailedChatTurn = null
                GeminiRuntimeState.recordSuccess("Chat Gemini")
                onSuccess()
                _chatStreamState.value = AiStreamState.Success(reply, webBundle?.sourcesSummary)
                if (autoReadAloud) {
                    voiceManager.speak(reply, language)
                }

                launch {
                    persistUserJob?.join()
                    if (convId != null) {
                        userDataRepository.appendMessage(
                            conversationId = convId,
                            role = "model",
                            content = reply,
                            space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                            webGrounded = useWebSearch,
                            sourcesSummary = webBundle?.sourcesSummary
                        ).onFailure { err ->
                            Log.e(TAG, "Failed to persist model reply for convId=$convId ${safeErrSummary(err)}")
                        }
                    }
                    if (useWebSearch) {
                        userDataRepository.addSearchHistory(
                            query = cleanText,
                            summary = reply.take(1500),
                            space = AiSpace.WEB
                        ).onFailure { err ->
                            Log.w(TAG, "Failed to save chat web search history ${safeErrSummary(err)}")
                        }
                    }
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(
                    e = e,
                    message = "Le serveur Gemini met trop de temps à répondre.",
                    source = "Chat Gemini"
                )
                _chatStreamState.value = AiStreamState.Error(
                    "Le serveur Gemini met trop de temps à répondre. Réessayez ou activez le mode Rapide."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _chatStreamState.value = AiStreamState.Error(
                    recordAndFormatAiError(e, "Impossible d'obtenir une réponse de l'IA.", "Chat Gemini")
                )
            }
        }
    }

    fun onNewConversationStarted() {
        activeChatJob?.cancel()
        activeChatJob = null
        lastFailedChatTurn = null
        _chatStreamState.value = AiStreamState.Idle
    }

    fun resetChatStreamState() {
        _chatStreamState.value = AiStreamState.Idle
    }

    fun runWebSearch(query: String, language: String, autoReadAloud: Boolean) {
        val clean = query.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _webSearchState.value = AiStreamState.Error("Connexion Internet requise pour la recherche Web.")
            return
        }

        viewModelScope.launch {
            _webSearchState.value = AiStreamState.Loading
            _webSearchBundle.value = null
            try {
                val bundle = webSearchService.searchLive(clean, language)
                _webSearchBundle.value = bundle
                val prompt = buildString {
                    appendLine("Réponds en $language, en texte simple et clair (sans astérisques ** ni dièses #), sur : $clean")
                    appendLine(bundle.contextForAi)
                    appendLine("Appuie-toi uniquement sur ces sources [1], [2]... Si une information n'y figure pas ou reste incertaine, dis-le clairement.")
                }
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.BALANCED) { partial ->
                    _webSearchState.value = AiStreamState.Streaming(partial, bundle.sourcesSummary)
                }
                if (answer.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Recherche Web")
                    _webSearchState.value = AiStreamState.Success(answer, bundle.sourcesSummary)
                    userDataRepository.addSearchHistory(clean, answer.take(2000), AiSpace.WEB)
                        .onFailure { err -> Log.w(TAG, "Failed to save web search history ${safeErrSummary(err)}") }
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _webSearchState.value = AiStreamState.Error("Aucun résultat généré.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Recherche Web expirée.", "Recherche Web")
                _webSearchState.value = AiStreamState.Error("Recherche Web expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _webSearchState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur de recherche Web.", "Recherche Web"))
            }
        }
    }

    fun runStudyRequest(
        topic: String,
        subject: String,
        level: SchoolLevel,
        mode: StudyMode,
        language: String,
        autoReadAloud: Boolean
    ) {
        val clean = topic.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _studyState.value = AiStreamState.Error("Connexion Internet requise pour l'espace Études.")
            return
        }
        viewModelScope.launch {
            _studyState.value = AiStreamState.Loading
            try {
                val isQuantitative = subject in setOf("Mathématiques", "Physique-Chimie", "Économie", "Informatique")
                val reasoning = when (mode) {
                    StudyMode.SUMMARY, StudyMode.EXPLAIN -> ReasoningMode.FAST
                    StudyMode.COURSE, StudyMode.EXERCISES -> ReasoningMode.BALANCED
                }
                val prompt = buildString {
                    appendLine("Rôle : Professeur bienveillant de YA FATOU AI.")
                    appendLine("Niveau : ${level.label} (${level.subtitle})")
                    appendLine("Matière : $subject | Format : ${mode.label} | Langue : $language")
                    appendLine("Sujet ou exercice : $clean")
                    appendLine()
                    appendLine("Consignes pédagogiques :")
                    appendLine("- Utilise un français simple, naturel et facile à relire, sans symboles décoratifs inutiles (pas de **, pas de ###, pas de $ ou de code LaTeX brut).")
                    appendLine("- N'invente jamais de données ni de résultats : si l'énoncé est incomplet ou ambigu, signale-le clairement avant de résoudre le cas standard.")
                    if (isQuantitative) {
                        appendLine("- Définis d'abord clairement chaque symbole ou lettre utilisé (ex. x : inconnue, m : masse en kg).")
                        appendLine("- Présente les équations avec des étapes distinctes, une équation par ligne, en écriture mathématique naturelle : ² et ³ (jamais ^2 ni ^3), × (jamais *), multiplication implicite comme 5(x + 2), √ pour les racines carrées, fractions claires comme 3/4 ou (x + 1)/2.")
                        appendLine("- N'affiche aucun bloc de code informatique dans une réponse mathématique et vérifie chaque calcul avant le résultat final.")
                    }
                    if (mode == StudyMode.EXERCISES) {
                        appendLine("- Propose 2 à 3 exercices progressifs suivis chacun d'un corrigé complet étape par étape.")
                    } else if (mode == StudyMode.SUMMARY) {
                        appendLine("- Va droit à l'essentiel : définitions clés, règles à retenir, un exemple simple et un piège à éviter.")
                    }
                }
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = reasoning) { partial ->
                    _studyState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Études")
                    _studyState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${level.label} · $subject] $clean",
                        answer.take(2000),
                        AiSpace.STUDIES
                    ).onFailure { err -> Log.w(TAG, "Failed to save study history ${safeErrSummary(err)}") }
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _studyState.value = AiStreamState.Error("Réponse pédagogique vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Délai dépassé (Études).", "Études")
                _studyState.value = AiStreamState.Error("Délai dépassé pour l'espace Études. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _studyState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur dans l'espace Études.", "Études"))
            }
        }
    }

    fun runVocationalTraining(
        domain: VocationalDomain,
        level: VocationalLevel,
        activity: VocationalActivity,
        framework: VocationalFramework,
        topic: String,
        language: String,
        autoReadAloud: Boolean,
        onCompleted: () -> Unit = {}
    ) {
        val clean = topic.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _vocationalState.value = AiStreamState.Error("Connexion Internet requise pour la Formation Professionnelle.")
            return
        }
        viewModelScope.launch {
            _vocationalState.value = AiStreamState.Loading
            try {
                val prompt = VocationalPromptBuilder.buildPrompt(
                    domain = domain,
                    level = level,
                    activity = activity,
                    framework = framework,
                    topic = clean,
                    language = language
                )
                val answer = aiService.streamSinglePrompt(
                    promptText = prompt,
                    reasoningMode = activity.preferredReasoning
                ) { partial ->
                    _vocationalState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Formation Pro")
                    _vocationalState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${level.label} · ${domain.shortLabel} · ${activity.shortLabel}] $clean",
                        answer.take(2000),
                        AiSpace.PRO_TRAINING
                    ).onFailure { err -> Log.w(TAG, "Failed to save vocational training history ${safeErrSummary(err)}") }
                    onCompleted()
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _vocationalState.value = AiStreamState.Error("Réponse de formation vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Délai dépassé (Formation Pro).", "Formation Pro")
                _vocationalState.value = AiStreamState.Error("Délai dépassé pour la Formation Professionnelle. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _vocationalState.value = AiStreamState.Error(
                    recordAndFormatAiError(e, "Erreur dans le module Formation Professionnelle.", "Formation Pro")
                )
            }
        }
    }

    fun resetVocationalState() {
        _vocationalState.value = AiStreamState.Idle
    }

    fun runCodeAssistant(
        requestText: String,
        codeLanguage: CodeLanguage,
        taskMode: CodeTaskMode,
        userLanguage: String,
        deepReasoning: Boolean = false
    ) {
        val clean = requestText.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _codeState.value = AiStreamState.Error("Connexion Internet requise pour l'assistant code.")
            return
        }
        viewModelScope.launch {
            _codeState.value = AiStreamState.Loading
            try {
                val reasoning = if (deepReasoning) ReasoningMode.DEEP else ReasoningMode.BALANCED
                val prompt = """
                    Rôle : Ingénieur logiciel senior YA FATOU AI.
                    Langage / Framework : ${codeLanguage.label}
                    Action : ${taskMode.label}
                    Langue d'explication : $userLanguage

                    Demande :
                    $clean

                    Consignes :
                    - Réponds en français simple, clair et direct (sans décorations inutiles ni ** / ### hors des blocs de code).
                    - Fournis un code complet, moderne, propre et sûr dans un bloc ```${codeLanguage.label.lowercase()} adapté à la production, en évitant les API obsolètes.
                    - Ajoute ensuite une courte explication étape par étape, les cas limites vérifiés et comment tester le code.
                    - Si une version exacte de bibliothèque ou un détail externe ne peut pas être confirmé, indique-le honnêtement au lieu de deviner.
                """.trimIndent()
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = reasoning) { partial ->
                    _codeState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Code")
                    _codeState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${codeLanguage.label}] ${clean.take(120)}",
                        answer.take(2000),
                        AiSpace.CODE
                    ).onFailure { err -> Log.w(TAG, "Failed to save code history ${safeErrSummary(err)}") }
                } else {
                    _codeState.value = AiStreamState.Error("Réponse de code vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Délai dépassé (Code).", "Code")
                _codeState.value = AiStreamState.Error("Délai dépassé. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _codeState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur de l'assistant code.", "Code"))
            }
        }
    }

    fun translateText(
        sourceText: String,
        sourceLang: String,
        targetLang: String,
        autoReadAloud: Boolean
    ) {
        val clean = sourceText.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _translateState.value = AiStreamState.Error("Connexion Internet requise pour la traduction.")
            return
        }
        viewModelScope.launch {
            _translateState.value = AiStreamState.Loading
            try {
                val prompt = """
                    Traduis fidèlement le texte suivant de « $sourceLang » vers « $targetLang ».
                    Garde un style naturel et exact sans symboles superflus. Ajoute ensuite une courte note seulement si une nuance importante mérite d'être précisée.

                    Texte :
                    $clean
                """.trimIndent()
                val result = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.FAST) { partial ->
                    _translateState.value = AiStreamState.Streaming(partial)
                }
                if (result.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Traduction")
                    _translateState.value = AiStreamState.Success(result)
                    if (autoReadAloud) voiceManager.speak(result, targetLang)
                } else {
                    _translateState.value = AiStreamState.Error("Traduction vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Traduction expirée.", "Traduction")
                _translateState.value = AiStreamState.Error("Traduction expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _translateState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur de traduction.", "Traduction"))
            }
        }
    }

    fun analyzeDocument(
        attachment: MediaAttachment,
        instruction: String,
        language: String,
        autoReadAloud: Boolean,
        onSuccess: () -> Unit = {}
    ) {
        val cleanInstr = instruction.trim().ifBlank {
            "Analyse ce fichier (${attachment.displayName}) de façon claire et structurée : points essentiels, éléments chiffrés ou anomalies éventuelles. Si une partie est illisible ou manquante, indique-le clairement."
        }
        if (!networkMonitor.isCurrentlyOnline()) {
            _docAnalyzerState.value = AiStreamState.Error("Connexion Internet requise pour analyser ce document.")
            return
        }
        viewModelScope.launch {
            _docAnalyzerState.value = AiStreamState.Loading
            try {
                val result = aiService.streamSinglePrompt(
                    promptText = "Langue : $language\nInstruction : $cleanInstr",
                    attachment = attachment,
                    reasoningMode = ReasoningMode.BALANCED
                ) { partial ->
                    _docAnalyzerState.value = AiStreamState.Streaming(partial)
                }
                if (result.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Analyse Doc/Photo")
                    onSuccess()
                    _docAnalyzerState.value = AiStreamState.Success(result)
                    userDataRepository.addSearchHistory(
                        "[${attachment.kind.label}] ${attachment.displayName}",
                        result.take(2000),
                        AiSpace.DOCS
                    ).onFailure { err -> Log.w(TAG, "Failed to save docs history ${safeErrSummary(err)}") }
                    if (autoReadAloud) voiceManager.speak(result, language)
                } else {
                    _docAnalyzerState.value = AiStreamState.Error("Analyse vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Analyse expirée.", "Analyse Doc/Photo")
                _docAnalyzerState.value = AiStreamState.Error("L'analyse a expiré. Essayez un extrait plus court.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _docAnalyzerState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur lors de l'analyse.", "Analyse Doc/Photo"))
            }
        }
    }

    fun askVoiceAssistant(spokenQuery: String, language: String, readAloud: Boolean = true) {
        val clean = spokenQuery.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _voiceAssistantState.value = AiStreamState.Error("Connexion Internet requise pour l'assistant vocal.")
            return
        }
        viewModelScope.launch {
            _voiceAssistantState.value = AiStreamState.Loading
            try {
                val prompt = "Assistant vocal YA FATOU AI (langue: $language). " +
                    "Réponds en phrases courtes, simples et naturelles pour la lecture à voix haute, sans symboles spéciaux ni listes complexes :\n$clean"
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.FAST) { partial ->
                    _voiceAssistantState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    GeminiRuntimeState.recordSuccess("Assistant Vocal")
                    _voiceAssistantState.value = AiStreamState.Success(answer)
                    if (readAloud) {
                        voiceManager.speak(answer, language)
                    }
                } else {
                    _voiceAssistantState.value = AiStreamState.Error("Réponse vocale vide.")
                }
            } catch (e: TimeoutCancellationException) {
                recordTimeoutError(e, "Temps de réponse dépassé (Vocal).", "Assistant Vocal")
                _voiceAssistantState.value = AiStreamState.Error("Temps de réponse dépassé.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _voiceAssistantState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur de l'assistant vocal.", "Assistant Vocal"))
            }
        }
    }

    fun updateImageDraftReferenceBitmap(bitmap: Bitmap?) {
        _imageDraftReferenceBitmap.value = bitmap
    }

    fun updateImageDraftPrompt(prompt: String) {
        _imageDraftPrompt.value = prompt
    }

    fun updateImageDraftStyle(style: String) {
        _imageDraftStyle.value = style
    }

    fun generateAiImage(
        prompt: String,
        referenceBitmap: Bitmap? = null,
        onSuccess: () -> Unit = {}
    ) {
        val clean = prompt.trim()
        if (clean.isBlank()) return
        if (imageGenerationClient != null && !imageGenerationClient.isConfigured) {
            val alreadyShown = (_imageGenState.value as? ImageGenUiState.Error)?.errorCode == "SERVICE_NOT_CONFIGURED"
            if (!alreadyShown) {
                Log.w(
                    TAG,
                    "Studio Images unavailable: cloudflare_image_worker_url is empty or invalid (SERVICE_NOT_CONFIGURED)."
                )
            }
            _imageGenState.value = ImageGenUiState.Error(
                message = "Le service Studio Images (Cloudflare Workers AI) n’est pas encore configuré sur cette version.",
                errorCode = "SERVICE_NOT_CONFIGURED",
                httpStatus = 0,
                isQuotaError = false,
                isTemporary = false,
                retryAfterSeconds = 0,
                cooldownUntilMs = 0L,
                detailHint = "Déployez le Worker Cloudflare et renseignez son URL HTTPS publique dans cloudflare_image_worker_url.",
                canRetryImmediately = false
            )
            return
        }
        if (imageRequestInFlight.get() || activeImageJob?.isActive == true) {
            Log.w(TAG, "generateAiImage ignored: an image generation request is already active.")
            return
        }
        val nowMs = clockMs()
        if (nowMs < imageCooldownUntilMs) {
            val remainingMs = (imageCooldownUntilMs - nowMs).coerceAtLeast(1L)
            val remainingSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
            val currentError = _imageGenState.value as? ImageGenUiState.Error
            val attemptId = newAttemptId()
            GeminiRuntimeState.recordImageTelemetry(
                incrementCooldownBlocked = true,
                retryDelayMs = remainingMs,
                cooldownUntilMs = imageCooldownUntilMs
            )
            runCatching {
                Log.w(
                    TAG,
                    ImageQuotaRetryPolicy.formatSafeImageTelemetry(
                        attemptId = attemptId,
                        status = "blocked_cooldown",
                        category = currentError?.errorCode ?: GeminiErrorCode.QUOTA_EXCEEDED.code,
                        errorCode = currentError?.errorCode ?: GeminiErrorCode.QUOTA_EXCEEDED.code,
                        httpStatus = currentError?.httpStatus ?: 0,
                        retryDelayMs = remainingMs,
                        temporary = true,
                        cooldownBlocked = true
                    )
                )
            }
            _imageGenState.value = (currentError ?: ImageGenUiState.Error(
                message = com.example.data.IMAGE_QUOTA_EXCEEDED_USER_MESSAGE,
                errorCode = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = 429,
                isQuotaError = true,
                isTemporary = true
            )).copy(
                retryAfterSeconds = remainingSec,
                cooldownUntilMs = imageCooldownUntilMs,
                canRetryImmediately = false
            )
            return
        }
        if (!networkMonitor.isCurrentlyOnline()) {
            _imageGenState.value = ImageGenUiState.Error(
                message = "Connexion Internet requise pour générer une image.",
                errorCode = GeminiErrorCode.NETWORK_ERROR.code,
                isQuotaError = false,
                isTemporary = true,
                detailHint = "Vous pouvez relancer immédiatement dès le retour d’Internet.",
                canRetryImmediately = true
            )
            return
        }
        if (!imageRequestInFlight.compareAndSet(false, true)) {
            Log.w(TAG, "generateAiImage ignored: concurrent click suppressed.")
            return
        }
        val attemptId = newAttemptId()
        GeminiRuntimeState.recordImageTelemetry(incrementAttempt = true)
        _imageGenState.value = ImageGenUiState.Loading
        activeImageJob = viewModelScope.launch {
            val activeImageModel = if (imageGenerationClient != null) {
                CLOUDFLARE_FLUX_MODEL
            } else {
                GeminiDirectDefaults.IMAGE_MODEL
            }
            try {
                // Single controlled attempt per user action; never auto-retry image generation.
                // Production routes exclusively to Cloudflare Workers AI with no fallback to Gemini.
                val bitmap = if (imageGenerationClient != null) {
                    imageGenerationClient.generateImage(clean, referenceBitmap)
                } else {
                    aiService.generateImage(clean, referenceBitmap)
                }
                if (bitmap != null) {
                    consecutiveTemporaryImageFailures = 0
                    imageCooldownUntilMs = 0L
                    GeminiRuntimeState.recordImageTelemetry(
                        errorCategory = "SUCCESS",
                        retryDelayMs = 0L,
                        cooldownUntilMs = 0L
                    )
                    GeminiRuntimeState.recordSuccess(
                        source = "Image IA",
                        model = activeImageModel,
                        attemptId = attemptId,
                        attemptIndex = "1/1"
                    )
                    onSuccess()
                    _imageGenState.value = ImageGenUiState.Success(bitmap, clean)
                } else {
                    val emptyEx: Throwable = if (imageGenerationClient != null) {
                        CloudflareImageException(
                            code = "EMPTY_IMAGE",
                            httpStatus = 0,
                            message = "Aucune image retournée par le service Studio Images.",
                            scope = "upstream",
                            model = activeImageModel,
                            attemptId = attemptId
                        )
                    } else {
                        GeminiApiException(
                            code = GeminiErrorCode.EMPTY_IMAGE.code,
                            httpStatus = 0,
                            message = "Aucune image retournée par le serveur.",
                            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
                            model = activeImageModel,
                            attemptId = attemptId,
                            requestSource = "Image IA",
                            attemptIndex = "1/1"
                        )
                    }
                    handleImageGenerationFailure(emptyEx, attemptId)
                }
            } catch (e: TimeoutCancellationException) {
                handleImageGenerationFailure(e, attemptId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                handleImageGenerationFailure(e, attemptId)
            } finally {
                activeImageJob = null
                imageRequestInFlight.set(false)
            }
        }
    }

    private fun handleImageGenerationFailure(e: Throwable, fallbackAttemptId: String) {
        val cfEx = e as? CloudflareImageException
        val apiEx = e as? GeminiApiException
        val fallbackModel = if (imageGenerationClient != null) CLOUDFLARE_FLUX_MODEL else GeminiDirectDefaults.IMAGE_MODEL
        val resolvedModel = cfEx?.model?.takeIf { it.isNotBlank() }
            ?: apiEx?.model?.takeIf { it.isNotBlank() }
            ?: fallbackModel
        val attemptId = cfEx?.attemptId?.takeIf { it.isNotBlank() }
            ?: apiEx?.attemptId?.takeIf { it.isNotBlank() }
            ?: fallbackAttemptId
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val nowMs = clockMs()
        val decision = ImageQuotaRetryPolicy.classify(
            e = e,
            consecutiveTemporaryFailures = consecutiveTemporaryImageFailures,
            appCheckState = appCheckSnap,
            modelName = resolvedModel,
            jitterFactorProvider = jitterProvider,
            nowMs = nowMs
        )
        if (decision.retryDelayMs > 0L) {
            consecutiveTemporaryImageFailures = decision.nextTemporaryFailureCount
            imageCooldownUntilMs = nowMs + decision.retryDelayMs
        } else {
            consecutiveTemporaryImageFailures = 0
            imageCooldownUntilMs = 0L
        }
        val retryAfterSec = if (decision.retryDelayMs > 0L) {
            ((decision.retryDelayMs + 999L) / 1000L).toInt().coerceAtLeast(1)
        } else {
            0
        }
        val cooldownTargetMs = if (decision.retryDelayMs > 0L) imageCooldownUntilMs else 0L
        val endpoint = cfEx?.endpoint?.takeIf { it.isNotBlank() }
            ?: apiEx?.endpoint?.takeIf { it.isNotBlank() }
            ?: if (decision.category == ImageErrorCategory.APP_CHECK) {
                GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL
            } else if (imageGenerationClient != null) {
                "cloudflare-workers-ai"
            } else {
                GeminiDirectDefaults.AI_ENDPOINT_URL
            }
        val provider = cfEx?.attestationProvider?.takeIf { it.isNotBlank() }
            ?: apiEx?.attestationProvider?.takeIf { it.isNotBlank() }
            ?: appCheckSnap.providerName.takeIf { it.isNotBlank() }

        GeminiRuntimeState.recordImageTelemetry(
            incrementQuotaExceeded = decision.category == ImageErrorCategory.QUOTA_EXCEEDED,
            errorCategory = decision.category.name,
            retryDelayMs = decision.retryDelayMs,
            cooldownUntilMs = cooldownTargetMs
        )
        GeminiRuntimeState.recordError(
            code = decision.code,
            message = decision.userMessage,
            httpStatus = decision.httpStatus,
            model = resolvedModel,
            attestationProvider = provider,
            endpoint = endpoint,
            attemptId = attemptId,
            requestSource = "Image IA",
            attemptIndex = apiEx?.attemptIndex?.takeIf { it.isNotBlank() } ?: "1/1"
        )
        runCatching {
            val telemetry = ImageQuotaRetryPolicy.formatSafeImageTelemetry(
                attemptId = attemptId,
                status = "failed_final",
                category = decision.category.name,
                errorCode = decision.code,
                httpStatus = decision.httpStatus,
                retryDelayMs = decision.retryDelayMs,
                temporary = decision.isTemporary,
                cooldownBlocked = false,
                modelName = resolvedModel,
                endpoint = endpoint
            )
            if (decision.code == "SERVICE_NOT_CONFIGURED") {
                Log.w(TAG, telemetry)
            } else {
                Log.e(TAG, telemetry)
            }
        }
        _imageGenState.value = ImageGenUiState.Error(
            message = decision.userMessage,
            errorCode = decision.code,
            httpStatus = decision.httpStatus,
            isQuotaError = decision.category == ImageErrorCategory.QUOTA_EXCEEDED,
            isTemporary = decision.isTemporary,
            retryAfterSeconds = retryAfterSec,
            cooldownUntilMs = cooldownTargetMs,
            detailHint = decision.detailHint,
            canRetryImmediately = decision.canRetryImmediately
        )
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.release()
    }

    private fun safeErrSummary(err: Throwable): String {
        val redactedMsg = redactSecrets(err.message.orEmpty().replace(Regex("\\s+"), " ").trim()).take(200)
        return "exceptionClass=${err::class.java.name} causeChain=[${describeExceptionClassChain(err)}] msg=\"$redactedMsg\""
    }

    internal fun recordTimeoutError(e: Throwable, message: String, source: String) {
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val attemptId = (e as? GeminiApiException)?.attemptId?.takeIf { it.isNotBlank() } ?: newAttemptId()
        val requestSource = (e as? GeminiApiException)?.requestSource?.takeIf { it.isNotBlank() } ?: source
        val attemptIndex = (e as? GeminiApiException)?.attemptIndex?.takeIf { it.isNotBlank() } ?: "vm_timeout"
        val provider = (e as? GeminiApiException)?.attestationProvider?.takeIf { it.isNotBlank() }
            ?: appCheckSnap.providerName.takeIf { it.isNotBlank() }
        val model = (e as? GeminiApiException)?.model?.takeIf { it.isNotBlank() }
        val endpoint = (e as? GeminiApiException)?.endpoint?.takeIf { it.isNotBlank() }
        GeminiRuntimeState.recordError(
            code = GeminiErrorCode.UPSTREAM_TIMEOUT.code,
            message = message,
            httpStatus = 0,
            model = model,
            attestationProvider = provider,
            endpoint = endpoint,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = attemptIndex
        )
        runCatching {
            Log.e(
                TAG,
                "AI timeout attemptId=$attemptId requestSource=$requestSource attemptIndex=$attemptIndex " +
                    "code=${GeminiErrorCode.UPSTREAM_TIMEOUT.code} httpStatus=none " +
                    "model=${model ?: "none"} endpoint=${endpoint ?: "none"} provider=${provider ?: "unknown"} " +
                    safeErrSummary(e)
            )
        }
    }

    internal fun recordAndFormatAiError(e: Throwable, fallback: String, source: String): String {
        val code = when (e) {
            is GeminiApiException -> e.code
            is TimeoutCancellationException, is SocketTimeoutException -> GeminiErrorCode.UPSTREAM_TIMEOUT.code
            is UnknownHostException -> GeminiErrorCode.NETWORK_ERROR.code
            is SSLException -> GeminiErrorCode.SSL_ERROR.code
            is IOException -> GeminiErrorCode.NETWORK_ERROR.code
            else -> GeminiErrorCode.SERVER_ERROR.code
        }
        val apiEx = e as? GeminiApiException
        val appCheckSnap = AppCheckDiagnosticState.getSnapshot()
        val httpStatus = apiEx?.httpStatus ?: 0
        val model = apiEx?.model?.takeIf { it.isNotBlank() }
        val endpoint = apiEx?.endpoint?.takeIf { it.isNotBlank() }
        val attestationProvider = apiEx?.attestationProvider?.takeIf { it.isNotBlank() }
            ?: appCheckSnap.providerName.takeIf { it.isNotBlank() }
        val attemptId = apiEx?.attemptId?.takeIf { it.isNotBlank() }
        val requestSource = apiEx?.requestSource?.takeIf { it.isNotBlank() } ?: source
        val attemptIndex = apiEx?.attemptIndex?.takeIf { it.isNotBlank() }
        val formatted = formatAiError(e, fallback)
        GeminiRuntimeState.recordError(
            code = code,
            message = formatted,
            httpStatus = httpStatus,
            model = model,
            attestationProvider = attestationProvider,
            endpoint = endpoint,
            attemptId = attemptId,
            requestSource = requestSource,
            attemptIndex = attemptIndex
        )
        runCatching {
            Log.e(
                TAG,
                "AI failure attemptId=${attemptId ?: "none"} requestSource=$requestSource " +
                    "attemptIndex=${attemptIndex ?: "none"} code=$code " +
                    "httpStatus=${if (httpStatus > 0) httpStatus else "none"} " +
                    "model=${model ?: "none"} endpoint=${endpoint ?: "none"} " +
                    "provider=${attestationProvider ?: "unknown"} exceptionClass=${e::class.java.name} " +
                    "causeChain=[${describeExceptionClassChain(e)}] msg=\"${redactSecrets(formatted)}\""
            )
        }
        return formatted
    }

    companion object {
        internal fun redactSecrets(text: String): String =
            com.example.core.redactSecrets(text)

        internal fun formatAiError(e: Throwable, fallback: String): String {
            val message = redactSecrets(e.message.orEmpty().trim())
            val lower = message.lowercase()
            return when {
                e is GeminiApiException -> {
                    val statusSuffix = if (e.httpStatus > 0) " (HTTP ${e.httpStatus})" else ""
                    "${redactSecrets(e.message)} [${e.code}]$statusSuffix"
                }

                e is TimeoutCancellationException || e is SocketTimeoutException || "timeout" in lower || "timed out" in lower ->
                    "La connexion avec Google Gemini a expiré. Vérifiez votre réseau ou passez en mode Rapide."

                e is UnknownHostException || "unable to resolve host" in lower || "dns" in lower ->
                    "Serveur Google Gemini introuvable (DNS). Vérifiez votre connexion Internet."

                e is SSLException || "ssl" in lower ->
                    "Erreur de certificat sécurisé (SSL). Vérifiez la date et l'heure du téléphone."

                e is ConnectException || e is EOFException || e is IOException ->
                    "Connexion réseau interrompue vers Google Gemini. Touchez Réessayer."

                message.isNotBlank() -> message
                else -> fallback
            }
        }

        fun provideFactory(
            aiService: YaFatouAiService,
            webSearchService: WebSearchService,
            userDataRepository: UserDataRepository,
            voiceManager: VoiceAssistantManager,
            networkMonitor: NetworkMonitor,
            imageGenerationClient: StudioImageClient? = null
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                AiWorkspaceViewModel(
                    aiService = aiService,
                    webSearchService = webSearchService,
                    userDataRepository = userDataRepository,
                    voiceManager = voiceManager,
                    networkMonitor = networkMonitor,
                    imageGenerationClient = imageGenerationClient
                )
            }
        }
    }
}

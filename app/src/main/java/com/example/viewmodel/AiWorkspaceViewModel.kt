package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.AppCheckRuntimeState
import com.example.core.NetworkMonitor
import com.example.core.classifyFirebaseFailure
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchBundle
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.collectThrowableChain
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.ChatMessage
import com.example.model.CodeLanguage
import com.example.model.CodeTaskMode
import com.example.model.ImageGenUiState
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.StudyMode
import com.google.firebase.ai.type.APINotConfiguredException
import com.google.firebase.ai.type.ContentBlockedException
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.PermissionMissingException
import com.google.firebase.ai.type.PromptBlockedException
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ResponseStoppedException
import com.google.firebase.ai.type.ServiceConnectionHandshakeFailedException
import com.google.firebase.ai.type.ServiceDisabledException
import com.google.firebase.ai.type.UnknownException
import com.google.firebase.ai.type.UnsupportedUserLocationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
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
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    private val _chatStreamState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val chatStreamState: StateFlow<AiStreamState> = _chatStreamState.asStateFlow()

    private val _webSearchState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val webSearchState: StateFlow<AiStreamState> = _webSearchState.asStateFlow()

    private val _webSearchBundle = MutableStateFlow<WebSearchBundle?>(null)
    val webSearchBundle: StateFlow<WebSearchBundle?> = _webSearchBundle.asStateFlow()

    private val _studyState = MutableStateFlow<AiStreamState>(AiStreamState.Idle)
    val studyState: StateFlow<AiStreamState> = _studyState.asStateFlow()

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

    private var lastFailedChatTurn: PendingChatTurn? = null
    private var activeChatJob: Job? = null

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
                val convId: String? = if (!existingConversationId.isNullOrBlank()) {
                    existingConversationId
                } else {
                    val created = userDataRepository.createConversation(
                        title = cleanText.take(60),
                        space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                        lastPreview = cleanText,
                        webSearchEnabled = useWebSearch
                    )
                    created.onFailure { err ->
                        // Never let a Firestore/history write failure abort the Gemini call or masquerade as App Check 403.
                        Log.e(TAG, "createConversation failed; continuing Gemini call without persistence", err)
                    }
                    val newId = created.getOrNull()
                    if (newId != null) {
                        resolvedConversationId = newId
                        lastFailedChatTurn = lastFailedChatTurn?.copy(existingConversationId = newId)
                        onConversationCreated(newId)
                    }
                    newId
                }

                val alreadyRecordedAsLastTurn = history.lastOrNull()?.let {
                    it.role == "user" && it.content.trim() == cleanText
                } == true

                // Persist user turn concurrently with web search / Gemini call to avoid
                // adding an extra Firestore round-trip before Time-To-First-Token.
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
                            Log.e(TAG, "Failed to persist user message for convId=$convId", err)
                        }
                    }
                } else {
                    null
                }

                val webBundle = if (useWebSearch) {
                    webSearchService.searchLive(cleanText, language)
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

                persistUserJob?.join()
                lastFailedChatTurn = null
                if (convId != null) {
                    userDataRepository.appendMessage(
                        conversationId = convId,
                        role = "model",
                        content = reply,
                        space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                        webGrounded = useWebSearch,
                        sourcesSummary = webBundle?.sourcesSummary
                    ).onFailure { err ->
                        Log.e(TAG, "Failed to persist model reply for convId=$convId", err)
                    }
                }

                if (useWebSearch) {
                    userDataRepository.addSearchHistory(
                        query = cleanText,
                        summary = reply.take(1500),
                        space = AiSpace.WEB
                    ).onFailure { err ->
                        Log.w(TAG, "Failed to save chat web search history", err)
                    }
                }

                AppCheckRuntimeState.recordSuccess("Chat Gemini")
                onSuccess()
                _chatStreamState.value = AiStreamState.Success(reply, webBundle?.sourcesSummary)
                if (autoReadAloud) {
                    voiceManager.speak(reply, language)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat timed out (convId=$resolvedConversationId)", e)
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Chat Gemini"))
                _chatStreamState.value = AiStreamState.Error(
                    "Le serveur Gemini met trop de temps à répondre. Réessayez ou activez le mode Rapide."
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat failed [${e::class.java.simpleName}]", e)
                _chatStreamState.value = AiStreamState.Error(
                    recordAndFormatAiError(e, "Impossible d'obtenir une réponse de l'IA.", "Chat Gemini")
                )
            }
        }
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
                    AppCheckRuntimeState.recordSuccess("Recherche Web")
                    _webSearchState.value = AiStreamState.Success(answer, bundle.sourcesSummary)
                    userDataRepository.addSearchHistory(clean, answer.take(2000), AiSpace.WEB)
                        .onFailure { err -> Log.w(TAG, "Failed to save web search history", err) }
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _webSearchState.value = AiStreamState.Error("Aucun résultat généré.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Recherche Web"))
                _webSearchState.value = AiStreamState.Error("Recherche Web expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Web search failed [${e::class.java.simpleName}]", e)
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
                    AppCheckRuntimeState.recordSuccess("Études")
                    _studyState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${level.label} · $subject] $clean",
                        answer.take(2000),
                        AiSpace.STUDIES
                    ).onFailure { err -> Log.w(TAG, "Failed to save study history", err) }
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _studyState.value = AiStreamState.Error("Réponse pédagogique vide.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Études"))
                _studyState.value = AiStreamState.Error("Délai dépassé pour l'espace Études. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Study request failed [${e::class.java.simpleName}]", e)
                _studyState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur dans l'espace Études.", "Études"))
            }
        }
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
                    AppCheckRuntimeState.recordSuccess("Code")
                    _codeState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${codeLanguage.label}] ${clean.take(120)}",
                        answer.take(2000),
                        AiSpace.CODE
                    ).onFailure { err -> Log.w(TAG, "Failed to save code history", err) }
                } else {
                    _codeState.value = AiStreamState.Error("Réponse de code vide.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Code"))
                _codeState.value = AiStreamState.Error("Délai dépassé. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Code assistant failed [${e::class.java.simpleName}]", e)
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
                    AppCheckRuntimeState.recordSuccess("Traduction")
                    _translateState.value = AiStreamState.Success(result)
                    if (autoReadAloud) voiceManager.speak(result, targetLang)
                } else {
                    _translateState.value = AiStreamState.Error("Traduction vide.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Traduction"))
                _translateState.value = AiStreamState.Error("Traduction expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Translation failed [${e::class.java.simpleName}]", e)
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
                    AppCheckRuntimeState.recordSuccess("Analyse Doc/Photo")
                    onSuccess()
                    _docAnalyzerState.value = AiStreamState.Success(result)
                    userDataRepository.addSearchHistory(
                        "[${attachment.kind.label}] ${attachment.displayName}",
                        result.take(2000),
                        AiSpace.DOCS
                    ).onFailure { err -> Log.w(TAG, "Failed to save docs history", err) }
                    if (autoReadAloud) voiceManager.speak(result, language)
                } else {
                    _docAnalyzerState.value = AiStreamState.Error("Analyse vide.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Analyse Doc/Photo"))
                _docAnalyzerState.value = AiStreamState.Error("L'analyse a expiré. Essayez un extrait plus court.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Document analysis failed [${e::class.java.simpleName}]", e)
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
                    AppCheckRuntimeState.recordSuccess("Assistant Vocal")
                    _voiceAssistantState.value = AiStreamState.Success(answer)
                    if (readAloud) {
                        voiceManager.speak(answer, language)
                    }
                } else {
                    _voiceAssistantState.value = AiStreamState.Error("Réponse vocale vide.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Assistant Vocal"))
                _voiceAssistantState.value = AiStreamState.Error("Temps de réponse dépassé.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice assistant failed [${e::class.java.simpleName}]", e)
                _voiceAssistantState.value = AiStreamState.Error(recordAndFormatAiError(e, "Erreur de l'assistant vocal.", "Assistant Vocal"))
            }
        }
    }

    fun generateAiImage(
        prompt: String,
        referenceBitmap: Bitmap? = null,
        onSuccess: () -> Unit = {}
    ) {
        val clean = prompt.trim()
        if (clean.isBlank()) return
        if (!networkMonitor.isCurrentlyOnline()) {
            _imageGenState.value = ImageGenUiState.Error("Connexion Internet requise pour générer une image.")
            return
        }
        viewModelScope.launch {
            _imageGenState.value = ImageGenUiState.Loading
            try {
                val bitmap = aiService.generateImage(clean, referenceBitmap)
                if (bitmap != null) {
                    AppCheckRuntimeState.recordSuccess("Image IA")
                    onSuccess()
                    _imageGenState.value = ImageGenUiState.Success(bitmap, clean)
                } else {
                    _imageGenState.value = ImageGenUiState.Error("Aucune image n'a été retournée par le modèle.")
                }
            } catch (e: TimeoutCancellationException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Image IA"))
                _imageGenState.value = ImageGenUiState.Error("Génération d'image expirée après 60 secondes.")
            } catch (e: QuotaExceededException) {
                AppCheckRuntimeState.recordFailure(classifyFirebaseFailure(e, source = "Image IA"))
                _imageGenState.value = ImageGenUiState.Error("Quota dépassé (plan Firebase Blaze requis pour la génération d'images).")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed [${e::class.java.simpleName}]", e)
                _imageGenState.value = ImageGenUiState.Error(
                    recordAndFormatAiError(e, "Échec de la génération d'image.", "Image IA")
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.release()
    }

    internal fun recordAndFormatAiError(e: Throwable, fallback: String, source: String): String {
        val report = classifyFirebaseFailure(e, source = source)
        AppCheckRuntimeState.recordFailure(report)
        Log.e(
            TAG,
            "AI failure [$source] cause=${report.cause.code} summary=${report.technicalSummary}",
            e
        )
        return when (report.cause) {
            com.example.core.Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED,
            com.example.core.Http403Cause.APP_CHECK_PLAY_INTEGRITY_REJECTED,
            com.example.core.Http403Cause.APP_CHECK_RECAPTCHA_REJECTED,
            com.example.core.Http403Cause.SIGNATURE_MISMATCH,
            com.example.core.Http403Cause.PERMISSION_MISSING_IAM,
            com.example.core.Http403Cause.API_KEY_ANDROID_RESTRICTED,
            com.example.core.Http403Cause.API_KEY_INVALID,
            com.example.core.Http403Cause.AI_LOGIC_DISABLED,
            com.example.core.Http403Cause.PLAY_SERVICES_UNAVAILABLE,
            com.example.core.Http403Cause.AUTH_401 ->
                "${report.title} [${report.cause.code}].\n${report.explanation}\nAction : ${report.nextSteps}\nDétail : ${report.technicalSummary}"

            else -> formatAiError(e, fallback)
        }
    }

    companion object {
        private val SECRET_KEY_REDACTION_REGEX = Regex("AIza[0-9A-Za-z_-]{20,}")

        internal fun redactSecrets(text: String): String =
            SECRET_KEY_REDACTION_REGEX.replace(text, "[CLÉ_MASQUÉE]")

        internal fun formatAiError(e: Throwable, fallback: String): String {
            val chain = collectThrowableChain(e)
            val combinedLower = chain.joinToString(" | ") {
                "${it::class.java.simpleName} ${it.message.orEmpty()}"
            }.lowercase()

            // Skip generic Firebase UnknownException wrapper message when looking for a useful detail.
            val rootCause = chain.lastOrNull() ?: e
            val usefulCause = chain.reversed().firstOrNull { item ->
                val msg = item.message?.trim().orEmpty()
                msg.isNotBlank() && !msg.equals("Something unexpected happened.", ignoreCase = true)
            } ?: rootCause
            val detail = usefulCause.localizedMessage?.trim()
                ?.takeUnless { it.equals("Something unexpected happened.", ignoreCase = true) }
                ?.let { redactSecrets(it) }
                .orEmpty()

            return when {
                chain.any { it is InvalidAPIKeyException } ||
                    "api key not valid" in combinedLower ||
                    "api_key_invalid" in combinedLower ->
                    "Clé API Firebase invalide dans cet APK. Vérifiez app/google-services.json (projet gen-lang-client-0373461867) puis recompilez."

                "api_key_android_app_blocked" in combinedLower ||
                    "requests from this android client application are blocked" in combinedLower ||
                    "api_key_http_referrer_blocked" in combinedLower ->
                    "Clé API Firebase restreinte pour cet appareil (403). Dans Google Cloud Console, autorisez le package com.aistudio.yafatouai.x9k4mv et l'empreinte SHA-1 affichée dans Profil → Sécurité & Diagnostic IA."

                chain.any { it is APINotConfiguredException || it is ServiceDisabledException } ||
                    "has not been used in project" in combinedLower ||
                    "is disabled" in combinedLower ->
                    "L'API Firebase AI Logic n'est pas activée sur ce projet Firebase."

                "billing" in combinedLower || "blaze" in combinedLower ->
                    "Facturation Firebase requise (plan Blaze) pour ce modèle ou quota. Vérifiez la facturation du projet dans Firebase Console."

                chain.any { it is PermissionMissingException } ||
                    "app check" in combinedLower ||
                    "app_check" in combinedLower ||
                    "app attestation" in combinedLower ||
                    "recaptcha" in combinedLower ||
                    "403" in combinedLower ->
                    "Vérification App Check ou autorisation Firebase refusée (403). Vérifiez la signature de l'APK, la date/heure du téléphone et Google Play Services, puis testez dans Profil → Sécurité & Diagnostic IA."

                "401" in combinedLower || "unauthenticated" in combinedLower ->
                    "Authentification Firebase refusée (401). Vérifiez la configuration Firebase de l'APK et réessayez."

                chain.any { it is QuotaExceededException } ||
                    "429" in combinedLower ||
                    "quota" in combinedLower ||
                    "resource_exhausted" in combinedLower ->
                    "Limite de requêtes Gemini atteinte temporairement (429). Patientez quelques secondes puis réessayez."

                chain.any { it is UnknownHostException } ||
                    "unable to resolve host" in combinedLower ||
                    "unresolved" in combinedLower ->
                    "Serveur Gemini introuvable (DNS). Vérifiez votre connexion Wi-Fi/mobile ou désactivez un VPN."

                chain.any { it is SSLException } ->
                    "Erreur de certificat sécurisé (SSL). Vérifiez que l'heure et la date du téléphone sont exactes."

                "404" in combinedLower ||
                    "model not found" in combinedLower ||
                    "model_not_found" in combinedLower ||
                    "model is not supported" in combinedLower ->
                    "Le modèle Gemini demandé est temporairement indisponible pour ce projet ou cette région (404)."

                "503" in combinedLower ||
                    "502" in combinedLower ||
                    "overloaded" in combinedLower ||
                    "high demand" in combinedLower ||
                    "unavailable" in combinedLower ->
                    "Le service Gemini est temporairement surchargé ou indisponible (503). Réessayez dans un instant ou activez le mode Rapide."

                "400" in combinedLower || "invalid argument" in combinedLower ->
                    "La requête a été refusée par Gemini (400). Essayez de reformuler ou d'ouvrir une nouvelle conversation."

                chain.any { it is RequestTimeoutException || it is TimeoutCancellationException || it is SocketTimeoutException } ||
                    "timeout" in combinedLower ||
                    "timed out" in combinedLower ->
                    "La connexion avec Gemini a expiré. Vérifiez votre réseau ou passez en mode Rapide."

                chain.any { it is ContentBlockedException || it is PromptBlockedException } ->
                    "Votre demande ou la réponse a été bloquée par les filtres de sécurité Gemini. Reformulez plus simplement."

                chain.any { it is ResponseStoppedException } ->
                    "La réponse a été interrompue avant la fin. Essayez de diviser la question."

                chain.any { it is UnsupportedUserLocationException } ->
                    "Le service Gemini n'est pas disponible dans la région détectée."

                chain.any {
                    it is ServiceConnectionHandshakeFailedException ||
                        it is ConnectException ||
                        it is EOFException ||
                        it is IOException
                } ->
                    "Connexion réseau interrompue vers Firebase/Gemini. Touchez Réessayer."

                e is UnknownException -> {
                    val causeType = usefulCause::class.java.simpleName
                    if (detail.isNotBlank()) {
                        "Erreur inattendue ($causeType : $detail). Touchez Réessayer."
                    } else {
                        "$fallback ($causeType). Vérifiez votre connexion Internet et réessayez."
                    }
                }

                detail.isNotBlank() ->
                    "$detail [${usefulCause::class.java.simpleName}]"

                else ->
                    "$fallback [${e::class.java.simpleName}]"
            }
        }

        fun provideFactory(
            aiService: YaFatouAiService,
            webSearchService: WebSearchService,
            userDataRepository: UserDataRepository,
            voiceManager: VoiceAssistantManager,
            networkMonitor: NetworkMonitor
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                AiWorkspaceViewModel(
                    aiService = aiService,
                    webSearchService = webSearchService,
                    userDataRepository = userDataRepository,
                    voiceManager = voiceManager,
                    networkMonitor = networkMonitor
                )
            }
        }
    }
}

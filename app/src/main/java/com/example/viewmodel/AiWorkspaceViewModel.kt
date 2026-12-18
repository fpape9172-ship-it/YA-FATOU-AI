package com.example.viewmodel

import android.graphics.Bitmap
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.NetworkMonitor
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchBundle
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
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
import com.google.firebase.ai.type.UnsupportedUserLocationException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException

private const val TAG = "AiWorkspaceVM"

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

    fun sendChatTurn(
        existingConversationId: String?,
        history: List<ChatMessage>,
        userInput: String,
        attachment: MediaAttachment?,
        useWebSearch: Boolean,
        autoReadAloud: Boolean,
        language: String,
        reasoningMode: ReasoningMode,
        onConversationCreated: (String) -> Unit
    ) {
        val cleanText = userInput.trim().ifBlank {
            if (attachment != null) "Analyse ce fichier joint : ${attachment.displayName}" else ""
        }
        if (cleanText.isBlank()) return

        if (!networkMonitor.isCurrentlyOnline()) {
            Log.w(TAG, "sendChatTurn aborted: device offline.")
            _chatStreamState.value = AiStreamState.Error(
                "Hors ligne. Vérifiez votre connexion Internet puis réessayez."
            )
            return
        }

        viewModelScope.launch {
            _chatStreamState.value = AiStreamState.Loading
            try {
                val convId = if (!existingConversationId.isNullOrBlank()) {
                    existingConversationId
                } else {
                    val created = userDataRepository.createConversation(
                        title = cleanText.take(60),
                        space = if (useWebSearch) AiSpace.WEB else AiSpace.CHAT,
                        lastPreview = cleanText,
                        webSearchEnabled = useWebSearch
                    )
                    val newId = created.getOrThrow()
                    onConversationCreated(newId)
                    newId
                }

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
                    Log.w(TAG, "Gemini returned blank reply for convId=$convId")
                    _chatStreamState.value = AiStreamState.Error("Le modèle Gemini a renvoyé une réponse vide.")
                    return@launch
                }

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

                if (useWebSearch) {
                    userDataRepository.addSearchHistory(
                        query = cleanText,
                        summary = reply.take(1500),
                        space = AiSpace.WEB
                    )
                }

                _chatStreamState.value = AiStreamState.Success(reply, webBundle?.sourcesSummary)
                if (autoReadAloud) {
                    voiceManager.speak(reply, language)
                }
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Chat timed out", e)
                _chatStreamState.value = AiStreamState.Error("Délai dépassé. Réessayez dans un instant.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Chat failed [${e::class.java.simpleName}]", e)
                _chatStreamState.value = AiStreamState.Error(
                    formatAiError(e, "Erreur lors de la réponse IA.")
                )
            }
        }
    }

    private fun formatAiError(e: Exception, fallback: String): String {
        val raw = e.localizedMessage?.trim().orEmpty()
        val lower = raw.lowercase()
        val typeName = e::class.java.simpleName
        return when {
            e is InvalidAPIKeyException || "api key not valid" in lower || "api_key_invalid" in lower ->
                "Clé API Firebase/Gemini invalide dans cet APK ($raw). Vérifiez app/google-services.json."
            e is APINotConfiguredException || e is ServiceDisabledException ->
                "API Firebase AI Logic non activée sur ce projet ($raw)."
            e is PermissionMissingException || "app check" in lower || "app attestation" in lower ->
                "Échec d'attestation Firebase App Check ($raw). Vérifiez Google Play Services et la connexion."
            e is QuotaExceededException ->
                "Quota Gemini dépassé pour le moment. Réessayez dans quelques instants ($raw)."
            e is RequestTimeoutException ->
                "Délai d'attente Gemini dépassé ($raw). Réessayez."
            e is ContentBlockedException || e is PromptBlockedException ->
                "Contenu bloqué par les filtres de sécurité Gemini ($raw)."
            e is ResponseStoppedException ->
                "Réponse interrompue avant la fin ($raw)."
            e is UnsupportedUserLocationException ->
                "Service Gemini indisponible dans cette région ($raw)."
            e is ServiceConnectionHandshakeFailedException || e is IOException ->
                "Erreur de connexion réseau vers Firebase/Gemini ($raw)."
            raw.isNotBlank() ->
                "$raw [$typeName]"
            else ->
                "$fallback [$typeName]"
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
                    appendLine("Effectue une synthèse claire, vérifiée et structurée en $language sur : $clean")
                    appendLine(bundle.contextForAi)
                    appendLine("Cite les sources par [1], [2]... et mets en évidence les faits les plus récents.")
                }
                val answer = aiService.streamSinglePrompt(prompt) { partial ->
                    _webSearchState.value = AiStreamState.Streaming(partial, bundle.sourcesSummary)
                }
                if (answer.isNotBlank()) {
                    _webSearchState.value = AiStreamState.Success(answer, bundle.sourcesSummary)
                    userDataRepository.addSearchHistory(clean, answer.take(2000), AiSpace.WEB)
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _webSearchState.value = AiStreamState.Error("Aucun résultat généré.")
                }
            } catch (e: TimeoutCancellationException) {
                _webSearchState.value = AiStreamState.Error("Recherche Web expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Web search failed [${e::class.java.simpleName}]", e)
                _webSearchState.value = AiStreamState.Error(formatAiError(e, "Erreur de recherche Web."))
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
                val prompt = """
                    Tu es le tuteur pédagogique de YA FATOU AI.
                    Niveau scolaire : ${level.label} (${level.subtitle})
                    Matière : $subject
                    Format demandé : ${mode.label}
                    Langue : $language
                    Sujet / Question de l'élève : $clean

                    Adapte rigoureusement le vocabulaire, la profondeur et les exemples au niveau ${level.label}.
                    Si le format inclut des exercices, propose des énoncés progressifs suivis de corrigés détaillés.
                """.trimIndent()
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.BALANCED) { partial ->
                    _studyState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    _studyState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${level.label} · $subject] $clean",
                        answer.take(2000),
                        AiSpace.STUDIES
                    )
                    if (autoReadAloud) voiceManager.speak(answer, language)
                } else {
                    _studyState.value = AiStreamState.Error("Réponse pédagogique vide.")
                }
            } catch (e: TimeoutCancellationException) {
                _studyState.value = AiStreamState.Error("Délai dépassé pour l'espace Études.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Study request failed [${e::class.java.simpleName}]", e)
                _studyState.value = AiStreamState.Error(formatAiError(e, "Erreur dans l'espace Études."))
            }
        }
    }

    fun runCodeAssistant(
        requestText: String,
        codeLanguage: CodeLanguage,
        taskMode: CodeTaskMode,
        userLanguage: String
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
                val prompt = """
                    Tu es l'architecte logiciel senior de YA FATOU AI.
                    Technologie / Langage cible : ${codeLanguage.label}
                    Action demandée : ${taskMode.label}
                    Langue des explications : $userLanguage

                    Demande :
                    $clean

                    Fournis un code propre, moderne, sécurisé, prêt pour la production, suivi d'explications techniques claires.
                """.trimIndent()
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.DEEP) { partial ->
                    _codeState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    _codeState.value = AiStreamState.Success(answer)
                    userDataRepository.addSearchHistory(
                        "[${codeLanguage.label}] ${clean.take(120)}",
                        answer.take(2000),
                        AiSpace.CODE
                    )
                } else {
                    _codeState.value = AiStreamState.Error("Réponse de code vide.")
                }
            } catch (e: TimeoutCancellationException) {
                _codeState.value = AiStreamState.Error("Délai dépassé. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Code assistant failed [${e::class.java.simpleName}]", e)
                _codeState.value = AiStreamState.Error(formatAiError(e, "Erreur de l'assistant code."))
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
                    Préserve le ton, le sens et la mise en forme. Ajoute ensuite, si utile, une courte note sur les nuances ou expressions idiomatiques.

                    Texte :
                    $clean
                """.trimIndent()
                val result = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.FAST) { partial ->
                    _translateState.value = AiStreamState.Streaming(partial)
                }
                if (result.isNotBlank()) {
                    _translateState.value = AiStreamState.Success(result)
                    if (autoReadAloud) voiceManager.speak(result, targetLang)
                } else {
                    _translateState.value = AiStreamState.Error("Traduction vide.")
                }
            } catch (e: TimeoutCancellationException) {
                _translateState.value = AiStreamState.Error("Traduction expirée. Réessayez.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Translation failed [${e::class.java.simpleName}]", e)
                _translateState.value = AiStreamState.Error(formatAiError(e, "Erreur de traduction."))
            }
        }
    }

    fun analyzeDocument(
        attachment: MediaAttachment,
        instruction: String,
        language: String,
        autoReadAloud: Boolean
    ) {
        val cleanInstr = instruction.trim().ifBlank {
            "Analyse en détail ce fichier (${attachment.displayName}), résume les points clés et signale toute anomalie ou information importante."
        }
        if (!networkMonitor.isCurrentlyOnline()) {
            _docAnalyzerState.value = AiStreamState.Error("Connexion Internet requise pour analyser ce document.")
            return
        }
        viewModelScope.launch {
            _docAnalyzerState.value = AiStreamState.Loading
            try {
                val result = aiService.streamSinglePrompt(
                    promptText = "Langue de réponse : $language\nInstruction : $cleanInstr",
                    attachment = attachment,
                    reasoningMode = ReasoningMode.BALANCED
                ) { partial ->
                    _docAnalyzerState.value = AiStreamState.Streaming(partial)
                }
                if (result.isNotBlank()) {
                    _docAnalyzerState.value = AiStreamState.Success(result)
                    userDataRepository.addSearchHistory(
                        "[${attachment.kind.label}] ${attachment.displayName}",
                        result.take(2000),
                        AiSpace.DOCS
                    )
                    if (autoReadAloud) voiceManager.speak(result, language)
                } else {
                    _docAnalyzerState.value = AiStreamState.Error("Analyse vide.")
                }
            } catch (e: TimeoutCancellationException) {
                _docAnalyzerState.value = AiStreamState.Error("L'analyse a expiré. Essayez un extrait plus court.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Document analysis failed [${e::class.java.simpleName}]", e)
                _docAnalyzerState.value = AiStreamState.Error(formatAiError(e, "Erreur lors de l'analyse."))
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
                val prompt = "Mode assistant vocal YA FATOU AI (langue: $language). " +
                    "Réponds de façon claire, naturelle, concise et fluide pour une lecture orale :\n$clean"
                val answer = aiService.streamSinglePrompt(prompt, reasoningMode = ReasoningMode.FAST) { partial ->
                    _voiceAssistantState.value = AiStreamState.Streaming(partial)
                }
                if (answer.isNotBlank()) {
                    _voiceAssistantState.value = AiStreamState.Success(answer)
                    if (readAloud) {
                        voiceManager.speak(answer, language)
                    }
                } else {
                    _voiceAssistantState.value = AiStreamState.Error("Réponse vocale vide.")
                }
            } catch (e: TimeoutCancellationException) {
                _voiceAssistantState.value = AiStreamState.Error("Temps de réponse dépassé.")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice assistant failed [${e::class.java.simpleName}]", e)
                _voiceAssistantState.value = AiStreamState.Error(formatAiError(e, "Erreur de l'assistant vocal."))
            }
        }
    }

    fun generateAiImage(prompt: String, referenceBitmap: Bitmap? = null) {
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
                    _imageGenState.value = ImageGenUiState.Success(bitmap, clean)
                } else {
                    _imageGenState.value = ImageGenUiState.Error("Aucune image n'a été retournée par le modèle.")
                }
            } catch (e: TimeoutCancellationException) {
                _imageGenState.value = ImageGenUiState.Error("Génération d'image expirée après 60 secondes.")
            } catch (e: QuotaExceededException) {
                _imageGenState.value = ImageGenUiState.Error("Quota dépassé (plan Firebase Blaze requis pour la génération d'images).")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Image generation failed [${e::class.java.simpleName}]", e)
                _imageGenState.value = ImageGenUiState.Error(
                    formatAiError(e, "Échec de la génération d'image.")
                )
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        voiceManager.release()
    }

    companion object {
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

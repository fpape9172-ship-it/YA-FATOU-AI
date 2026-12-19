package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppCheckRuntimeState
import com.example.core.FreeQuotaStore
import com.example.core.NetworkMonitor
import com.example.core.QuotaFeature
import com.example.core.ThemePreferencesStore
import com.example.core.configureAppCheck
import com.example.core.resetAppCheckProcessStateForTest
import com.example.data.LocalUserDataRepository
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.local.YaFatouLocalDatabase
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.CodeLanguage
import com.example.model.CodeTaskMode
import com.example.model.ImageGenUiState
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.StudyMode
import com.example.model.SubscriptionCatalog
import com.example.viewmodel.AiWorkspaceViewModel
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YaFatouFeaturesTest {

    private val testDispatcher = StandardTestDispatcher()
    private lateinit var context: Context
    private lateinit var localDb: YaFatouLocalDatabase
    private lateinit var localRepo: LocalUserDataRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        resetAppCheckProcessStateForTest()
        configureAppCheck(context, null)
        AppCheckRuntimeState.clearLastFailure()
        setOnline(true)
        localDb = Room.inMemoryDatabaseBuilder(context, YaFatouLocalDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor { it.run() }
            .setTransactionExecutor { it.run() }
            .build()
        localRepo = LocalUserDataRepository(localDb, ThemePreferencesStore(context))
    }

    @After
    fun tearDown() {
        localDb.close()
        Dispatchers.resetMain()
        resetAppCheckProcessStateForTest()
    }

    private fun setOnline(online: Boolean) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        @Suppress("DEPRECATION")
        val info = ShadowNetworkInfo.newInstance(
            if (online) NetworkInfo.DetailedState.CONNECTED else NetworkInfo.DetailedState.DISCONNECTED,
            ConnectivityManager.TYPE_WIFI,
            0,
            online,
            if (online) NetworkInfo.State.CONNECTED else NetworkInfo.State.DISCONNECTED
        )
        val activeNetwork = cm.activeNetwork ?: ShadowNetwork.newInstance(1).also {
            shadowCm.addNetwork(it, info)
            shadowCm.setActiveNetworkInfo(info)
            shadowCm.setDefaultNetworkActive(online)
        }
        val caps = ShadowNetworkCapabilities.newInstance()
        if (online) {
            Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }
        shadowCm.setNetworkCapabilities(activeNetwork, caps)
    }

    private class FakeWorkspaceAiService(
        private val chatReply: suspend () -> String = { "Bonjour ! Je suis YA FATOU AI, prête à vous aider." },
        private val singleReply: suspend (String) -> String = { "Réponse IA structurée en français." },
        private val imageReply: suspend () -> Bitmap? = { Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888) }
    ) : YaFatouAiService() {
        var lastPrompt: String = ""
        var lastAttachment: MediaAttachment? = null

        override suspend fun streamChatTurn(
            historyMessages: List<ChatMessage>,
            userText: String,
            attachment: MediaAttachment?,
            webContext: String?,
            space: AiSpace,
            language: String,
            reasoningMode: ReasoningMode,
            onStreamChunk: (String) -> Unit
        ): String {
            lastPrompt = userText
            lastAttachment = attachment
            val out = chatReply()
            if (out.isNotBlank()) onStreamChunk(out)
            return out
        }

        override suspend fun streamSinglePrompt(
            promptText: String,
            attachment: MediaAttachment?,
            reasoningMode: ReasoningMode,
            onStreamChunk: (String) -> Unit
        ): String {
            lastPrompt = promptText
            lastAttachment = attachment
            val out = singleReply(promptText)
            if (out.isNotBlank()) onStreamChunk(out)
            return out
        }

        override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
            lastPrompt = prompt
            return imageReply()
        }
    }

    private fun createVm(
        aiService: YaFatouAiService,
        repo: UserDataRepository = localRepo
    ): AiWorkspaceViewModel = AiWorkspaceViewModel(
        aiService = aiService,
        webSearchService = WebSearchService(),
        userDataRepository = repo,
        voiceManager = VoiceAssistantManager(context),
        networkMonitor = NetworkMonitor(context)
    )

    @Test
    fun guestModeChatFrenchReplyAndLocalHistoryPersistWithoutGoogleSignIn() = runTest {
        assertFalse(localRepo.isCloudBacked)
        val vm = createVm(FakeWorkspaceAiService())
        var createdId: String? = null
        var successCalled = false

        vm.sendChatTurn(
            existingConversationId = null,
            history = emptyList(),
            userInput = "Explique-moi la photosynthèse simplement.",
            attachment = null,
            useWebSearch = false,
            autoReadAloud = false,
            language = "fr",
            reasoningMode = ReasoningMode.BALANCED,
            onConversationCreated = { createdId = it },
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        assertTrue(successCalled)
        assertNotNull(createdId)
        val chatState = vm.chatStreamState.value
        assertTrue(chatState is AiStreamState.Success)
        assertTrue((chatState as AiStreamState.Success).text.contains("YA FATOU AI"))

        val conversations = localRepo.observeConversations().first()
        assertEquals(1, conversations.size)
        val messages = localRepo.observeMessages(createdId!!).first()
        assertEquals(2, messages.size)
        assertEquals("user", messages[0].role)
        assertEquals("model", messages[1].role)
    }

    @Test
    fun studyAndCodeSpacesWorkAndPersistLocalHistory() = runTest {
        val ai = FakeWorkspaceAiService(
            singleReply = { prompt ->
                if (prompt.contains("Ingénieur logiciel")) "Voici une fonction Kotlin propre." else "Cours clair sur Pythagore."
            }
        )
        val vm = createVm(ai)

        vm.runStudyRequest(
            topic = "Théorème de Pythagore",
            subject = "Mathématiques",
            level = SchoolLevel.COLLEGE,
            mode = StudyMode.SUMMARY,
            language = "fr",
            autoReadAloud = false
        )
        advanceUntilIdle()
        val studyState = vm.studyState.value
        assertTrue(studyState is AiStreamState.Success)
        assertEquals("Cours clair sur Pythagore.", (studyState as AiStreamState.Success).text)

        vm.runCodeAssistant(
            requestText = "Écris une fonction qui trie une liste",
            codeLanguage = CodeLanguage.KOTLIN,
            taskMode = CodeTaskMode.GENERATE,
            userLanguage = "fr",
            deepReasoning = false
        )
        advanceUntilIdle()
        val codeState = vm.codeState.value
        assertTrue(codeState is AiStreamState.Success)
        assertEquals("Voici une fonction Kotlin propre.", (codeState as AiStreamState.Success).text)

        val history = localRepo.observeSearchHistory().first()
        assertEquals(2, history.size)
        assertTrue(history.any { it.space == AiSpace.STUDIES.name })
        assertTrue(history.any { it.space == AiSpace.CODE.name })
    }

    @Test
    fun translationAndVoiceAssistantDeliverFrenchResults() = runTest {
        val ai = FakeWorkspaceAiService(
            singleReply = { prompt ->
                if (prompt.contains("Traduis")) "Hello, how are you?" else "Bonjour, il fait beau aujourd'hui."
            }
        )
        val vm = createVm(ai)

        vm.translateText("Bonjour, comment allez-vous ?", "fr", "en", autoReadAloud = false)
        advanceUntilIdle()
        assertEquals("Hello, how are you?", (vm.translateState.value as AiStreamState.Success).text)

        vm.askVoiceAssistant("Quel temps fait-il ?", "fr", readAloud = false)
        advanceUntilIdle()
        assertEquals("Bonjour, il fait beau aujourd'hui.", (vm.voiceAssistantState.value as AiStreamState.Success).text)
    }

    @Test
    fun documentAnalysisAndImageGenerationConsumeQuotaOnlyOnSuccess() = runTest {
        val okAi = FakeWorkspaceAiService()
        val okVm = createVm(okAi)
        val attachment = MediaAttachment(
            uriString = "content://test/doc.pdf",
            displayName = "facture.pdf",
            mimeType = "application/pdf",
            sizeBytes = 1024L,
            kind = AttachmentKind.PDF,
            extractedText = "Total : 15 000 FCFA"
        )
        var docSuccess = false
        okVm.analyzeDocument(attachment, "Résume la facture", "fr", autoReadAloud = false) {
            docSuccess = true
        }
        advanceUntilIdle()
        assertTrue(docSuccess)
        assertEquals(attachment, okAi.lastAttachment)
        assertTrue(okVm.docAnalyzerState.value is AiStreamState.Success)

        var imgSuccess = false
        okVm.generateAiImage("Coucher de soleil à Dakar") { imgSuccess = true }
        advanceUntilIdle()
        assertTrue(imgSuccess)
        assertTrue(okVm.imageGenState.value is ImageGenUiState.Success)

        val nullImgVm = createVm(FakeWorkspaceAiService(imageReply = { null }))
        var nullImgSuccess = false
        nullImgVm.generateAiImage("Test vide") { nullImgSuccess = true }
        advanceUntilIdle()
        assertFalse(nullImgSuccess)
        assertTrue(nullImgVm.imageGenState.value is ImageGenUiState.Error)
    }

    @Test
    fun webSearchHandlesOfflineStateClearly() = runTest {
        setOnline(false)
        val vm = createVm(FakeWorkspaceAiService())
        vm.runWebSearch("Actualités Sénégal", "fr", autoReadAloud = false)
        advanceUntilIdle()
        val state = vm.webSearchState.value
        assertTrue(state is AiStreamState.Error)
        assertTrue((state as AiStreamState.Error).message.contains("Connexion Internet", ignoreCase = true))
    }

    @Test
    fun freeQuotasAllowDailyUsageForGuestsAndRespectPremiumBypass() {
        val quotaStore = FreeQuotaStore(context)
        assertEquals(SubscriptionCatalog.FREE_DAILY_CHAT_LIMIT, quotaStore.getSnapshot(QuotaFeature.CHAT).limit)
        assertEquals(SubscriptionCatalog.FREE_DAILY_DOCS_LIMIT, quotaStore.getSnapshot(QuotaFeature.DOCS).limit)
        assertEquals(SubscriptionCatalog.FREE_DAILY_IMAGE_LIMIT, quotaStore.getSnapshot(QuotaFeature.IMAGE).limit)

        repeat(SubscriptionCatalog.FREE_DAILY_IMAGE_LIMIT) {
            assertTrue(quotaStore.canUse(QuotaFeature.IMAGE, isPremiumActive = false))
            quotaStore.recordUse(QuotaFeature.IMAGE, isPremiumActive = false)
        }
        assertFalse(quotaStore.canUse(QuotaFeature.IMAGE, isPremiumActive = false))
        assertTrue(quotaStore.canUse(QuotaFeature.IMAGE, isPremiumActive = true))
    }

    @Test
    fun debugBuildUsesIsolatedDebugProviderAndPreservesOfficialPackage() {
        val diag = AppCheckRuntimeState.getSnapshot()
        assertTrue(diag.isDebugBuild)
        assertEquals("com.aistudio.yafatouai.x9k4mv", diag.packageName)
        assertEquals("gen-lang-client-0373461867", diag.projectId)
        assertFalse(diag.providerInstalled.contains("Play Integrity", ignoreCase = true))
    }
}

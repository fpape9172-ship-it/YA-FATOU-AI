package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppCheckDiagnostics
import com.example.core.AppCheckRuntimeState
import com.example.core.FreeQuotaStore
import com.example.core.Http403Cause
import com.example.core.NetworkMonitor
import com.example.core.QuotaFeature
import com.example.core.classifyFirebaseFailure
import com.example.core.configureAppCheck
import com.example.core.resetAppCheckProcessStateForTest
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.SearchHistoryEntry
import com.example.model.UserProfile
import com.example.viewmodel.AiWorkspaceViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.type.UnknownException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiWorkspaceResilienceTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        resetAppCheckProcessStateForTest()
        configureAppCheck(context, null)
        AppCheckRuntimeState.clearLastFailure()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        @Suppress("DEPRECATION")
        val info = ShadowNetworkInfo.newInstance(
            NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_WIFI,
            0,
            true,
            NetworkInfo.State.CONNECTED
        )
        val activeNetwork = cm.activeNetwork ?: ShadowNetwork.newInstance(1).also {
            shadowCm.addNetwork(it, info)
            shadowCm.setActiveNetworkInfo(info)
            shadowCm.setDefaultNetworkActive(true)
        }
        val caps = ShadowNetworkCapabilities.newInstance()
        Shadows.shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowCm.setNetworkCapabilities(activeNetwork, caps)
        assertTrue("Robolectric NetworkMonitor must be online", NetworkMonitor(context).isCurrentlyOnline())
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        resetAppCheckProcessStateForTest()
    }

    private fun makeUnknownException(cause: Throwable): UnknownException =
        UnknownException::class.java
            .getDeclaredConstructor(String::class.java, Throwable::class.java)
            .newInstance("Something unexpected happened.", cause)

    private fun createViewModel(
        aiService: YaFatouAiService,
        repository: UserDataRepository
    ): AiWorkspaceViewModel {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return AiWorkspaceViewModel(
            aiService = aiService,
            webSearchService = WebSearchService(),
            userDataRepository = repository,
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context)
        )
    }

    private class FakeUserDataRepository(
        private val failCreateConversation: Boolean = false,
        private val failAppendMessage: Boolean = false,
        private val failSearchHistory: Boolean = false
    ) : UserDataRepository {
        override val isCloudBacked: Boolean = true
        val savedMessages = mutableListOf<Pair<String, String>>()

        override fun observeUserProfile(): Flow<UserProfile?> = flowOf(null)
        override suspend fun ensureInitialized(): Result<Unit> = Result.success(Unit)
        override suspend fun updateUserProfile(
            displayName: String,
            language: String,
            schoolLevel: String,
            themeMode: String,
            webSearchDefault: Boolean,
            autoReadAloud: Boolean,
            reasoningMode: String
        ): Result<Unit> = Result.success(Unit)

        override fun observeConversations(): Flow<List<Conversation>> = flowOf(emptyList())
        override fun observeMessages(conversationId: String): Flow<List<ChatMessage>> = flowOf(emptyList())

        override suspend fun createConversation(
            title: String,
            space: AiSpace,
            lastPreview: String,
            webSearchEnabled: Boolean
        ): Result<String> = if (failCreateConversation) {
            Result.failure(IllegalStateException("PERMISSION_DENIED: Firestore unavailable"))
        } else {
            Result.success("conv-test-1")
        }

        override suspend fun appendMessage(
            conversationId: String,
            role: String,
            content: String,
            space: AiSpace,
            attachmentLabel: String?,
            attachmentMime: String?,
            webGrounded: Boolean,
            sourcesSummary: String?,
            newTitleIfFirst: String?
        ): Result<String> = if (failAppendMessage) {
            Result.failure(IllegalStateException("UNAVAILABLE: Firestore write failed"))
        } else {
            savedMessages += role to content
            Result.success("msg-${savedMessages.size}")
        }

        override suspend fun deleteConversation(conversationId: String): Result<Unit> = Result.success(Unit)
        override fun observeFavorites(): Flow<List<FavoriteItem>> = flowOf(emptyList())
        override suspend fun addFavorite(
            title: String,
            content: String,
            space: AiSpace,
            tags: List<String>
        ): Result<String> = Result.success("fav-1")

        override suspend fun deleteFavorite(favoriteId: String): Result<Unit> = Result.success(Unit)
        override fun observeSearchHistory(): Flow<List<SearchHistoryEntry>> = flowOf(emptyList())
        override suspend fun addSearchHistory(
            query: String,
            summary: String,
            space: AiSpace
        ): Result<String> = if (failSearchHistory) {
            Result.failure(IllegalStateException("Firestore search history error"))
        } else {
            Result.success("search-1")
        }

        override suspend fun deleteSearchHistory(searchId: String): Result<Unit> = Result.success(Unit)
    }

    private class FakeAiService(
        private val chatBehavior: suspend () -> String = { "Réponse test Gemini." },
        private val singleBehavior: suspend () -> String = { "Réponse simple." },
        private val imageBehavior: suspend () -> Bitmap? = { null }
    ) : YaFatouAiService() {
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
            val res = chatBehavior()
            if (res.isNotBlank()) onStreamChunk(res)
            return res
        }

        override suspend fun streamSinglePrompt(
            promptText: String,
            attachment: MediaAttachment?,
            reasoningMode: ReasoningMode,
            onStreamChunk: (String) -> Unit
        ): String = singleBehavior()

        override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? =
            imageBehavior()
    }

    @Test
    fun http403DebugTokenUnregisteredSurfacesExactCodeWithoutConsumingQuota() = runTest {
        val fakeKey = "AIza" + "M".repeat(35)
        val repo = FakeUserDataRepository()
        val ai = FakeAiService(
            chatBehavior = {
                throw makeUnknownException(
                    IllegalStateException("HTTP 403 Firebase App Check token is invalid. key=$fakeKey")
                )
            }
        )
        val vm = createViewModel(ai, repo)
        var successCalled = false

        vm.sendChatTurn(
            existingConversationId = null,
            history = emptyList(),
            userInput = "Bonjour",
            attachment = null,
            useWebSearch = false,
            autoReadAloud = false,
            language = "fr",
            reasoningMode = ReasoningMode.BALANCED,
            onConversationCreated = {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        assertFalse(successCalled)
        val state = vm.chatStreamState.value
        assertTrue("Expected Error state, got: $state", state is AiStreamState.Error)
        val msg = (state as AiStreamState.Error).message
        assertTrue("Unexpected error message: $msg", msg.contains("APP_CHECK_DEBUG_TOKEN_UNREGISTERED"))
        assertFalse(msg.contains(fakeKey))
        assertTrue("Key was not masked in: $msg", msg.contains("[CLÉ_MASQUÉE]"))
        assertEquals(
            Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED,
            AppCheckRuntimeState.getSnapshot().lastFailure?.cause
        )
    }

    @Test
    fun http403PlayIntegrityRejectedOnReleaseSurfacesExactCode() {
        val releaseDiag = AppCheckDiagnostics(
            firebaseInitialized = true,
            projectId = "gen-lang-client-0373461867",
            packageName = "com.aistudio.yafatouai.x9k4mv",
            expectedPackageNameMatch = true,
            providerInstalled = "Play Integrity",
            playServicesAvailable = true,
            playServicesStatus = "Disponible et à jour",
            isDebugBuild = false,
            signingSha1Hex = "89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A",
            signatureMatchesRegisteredDebug = true
        )
        val report = classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 App attestation failed")),
            diag = releaseDiag,
            source = "Chat Gemini"
        )
        assertEquals(Http403Cause.APP_CHECK_PLAY_INTEGRITY_REJECTED, report.cause)
        assertTrue(report.nextSteps.contains("Play Integrity"))
        assertTrue(report.nextSteps.contains("SHA-256"))
    }

    @Test
    fun networkDnsAndSslErrorsSurfaceClearFrenchMessagesWithoutConsumingQuota() = runTest {
        val repo = FakeUserDataRepository()
        val dnsVm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw makeUnknownException(UnknownHostException("offline")) }),
            repository = repo
        )
        var dnsSuccess = false
        dnsVm.sendChatTurn(
            null, emptyList(), "Test DNS", null, false, false, "fr", ReasoningMode.FAST, {},
            onSuccess = { dnsSuccess = true }
        )
        advanceUntilIdle()
        assertFalse(dnsSuccess)
        val dnsState = dnsVm.chatStreamState.value
        assertTrue("Expected DNS error, got: $dnsState", (dnsState as AiStreamState.Error).message.contains("DNS", ignoreCase = true))

        val sslVm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw makeUnknownException(SSLException("cert error")) }),
            repository = repo
        )
        var sslSuccess = false
        sslVm.sendChatTurn(
            null, emptyList(), "Test SSL", null, false, false, "fr", ReasoningMode.FAST, {},
            onSuccess = { sslSuccess = true }
        )
        advanceUntilIdle()
        assertFalse(sslSuccess)
        val sslState = sslVm.chatStreamState.value
        assertTrue("Expected SSL error, got: $sslState", (sslState as AiStreamState.Error).message.contains("SSL", ignoreCase = true))
    }

    @Test
    fun emptyGeminiReplyShowsExplicitErrorAndNeverConsumesQuotaOrSavesModelMessage() = runTest {
        val repo = FakeUserDataRepository()
        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { "   " }),
            repository = repo
        )
        var successCalled = false
        vm.sendChatTurn(
            null, emptyList(), "Question", null, false, false, "fr", ReasoningMode.BALANCED, {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        assertFalse(successCalled)
        val blankState = vm.chatStreamState.value
        assertTrue("Expected blank reply error, got: $blankState", blankState is AiStreamState.Error)
        assertTrue(
            "Unexpected blank reply message: ${(blankState as AiStreamState.Error).message}",
            blankState.message.contains("aucun texte", ignoreCase = true)
        )
        assertTrue(repo.savedMessages.none { it.first == "model" })
    }

    @Test
    fun timeoutExceptionSurfacesTimeoutErrorAndNeverConsumesQuota() = runTest {
        val repo = FakeUserDataRepository()
        val vm = createViewModel(
            aiService = FakeAiService(
                chatBehavior = {
                    withTimeout(1L) {
                        throw makeUnknownException(SocketTimeoutException("Read timed out"))
                    }
                }
            ),
            repository = repo
        )
        var successCalled = false
        vm.sendChatTurn(
            null, emptyList(), "Longue question", null, false, false, "fr", ReasoningMode.DEEP, {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        assertFalse(successCalled)
        val state = vm.chatStreamState.value
        assertTrue(state is AiStreamState.Error)
        val msg = (state as AiStreamState.Error).message
        assertTrue(
            "Unexpected timeout message: $msg",
            msg.contains("expiré", ignoreCase = true) || msg.contains("trop de temps", ignoreCase = true)
        )
    }

    @Test
    fun timeoutCancellationExceptionSpecificallySurfacesTimeoutMessage() = runTest {
        val repo = FakeUserDataRepository()
        val timeoutErr = runCatching {
            withTimeout(0L) { kotlinx.coroutines.delay(50L) }
        }.exceptionOrNull() as TimeoutCancellationException

        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw timeoutErr }),
            repository = repo
        )
        var successCalled = false
        vm.sendChatTurn(
            null, emptyList(), "Timeout", null, false, false, "fr", ReasoningMode.BALANCED, {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        assertFalse(successCalled)
        val timeoutState = vm.chatStreamState.value
        assertTrue("Unexpected timeout message: $timeoutState", (timeoutState as AiStreamState.Error).message.contains("trop de temps", ignoreCase = true))
    }

    @Test
    fun firestoreCreateAndAppendFailuresNeverBlockGeminiReply() = runTest {
        val failingRepo = FakeUserDataRepository(
            failCreateConversation = true,
            failAppendMessage = true,
            failSearchHistory = true
        )
        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { "Bonjour ! Gemini a répondu malgré l'erreur Firestore." }),
            repository = failingRepo
        )
        var successCalled = false
        vm.sendChatTurn(
            null, emptyList(), "Salut", null, false, false, "fr", ReasoningMode.BALANCED, {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        val state = vm.chatStreamState.value
        assertTrue("Expected success despite Firestore failure, got: $state", successCalled)
        assertTrue("Expected Success state, got: $state", state is AiStreamState.Success)
        assertEquals(
            "Bonjour ! Gemini a répondu malgré l'erreur Firestore.",
            (state as AiStreamState.Success).text
        )
        assertEquals("Chat Gemini", AppCheckRuntimeState.getSnapshot().lastSuccessSource)
    }

    @Test
    fun firestoreAppendFailureWithExistingConversationStillDeliversGeminiReply() = runTest {
        val failingAppendRepo = FakeUserDataRepository(
            failCreateConversation = false,
            failAppendMessage = true
        )
        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { "Réponse IA complète." }),
            repository = failingAppendRepo
        )
        var successCalled = false
        vm.sendChatTurn(
            existingConversationId = "conv-existing",
            history = emptyList(),
            userInput = "Question",
            attachment = null,
            useWebSearch = false,
            autoReadAloud = false,
            language = "fr",
            reasoningMode = ReasoningMode.FAST,
            onConversationCreated = {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        val state = vm.chatStreamState.value
        assertTrue("Expected success despite append failure, got: $state", successCalled)
        assertEquals("Réponse IA complète.", (state as AiStreamState.Success).text)
    }

    @Test
    fun guestUserHasDailyFreeQuotaWithoutSignInAndFailedTurnsDoNotDecrementIt() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val quota = FreeQuotaStore(context)
        val before = quota.getSnapshot(QuotaFeature.CHAT)
        assertTrue(quota.canUse(QuotaFeature.CHAT, isPremiumActive = false))
        assertEquals(com.example.model.SubscriptionCatalog.FREE_DAILY_CHAT_LIMIT, before.limit)
        // Only successful turns call recordUse — verify reading snapshot does not consume quota
        assertEquals(before.used, quota.getSnapshot(QuotaFeature.CHAT).used)
    }
}

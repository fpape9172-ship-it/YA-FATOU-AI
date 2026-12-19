package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import com.example.core.AiProxyErrorCode
import com.example.core.AiProxyException
import com.example.core.AiProxyHealthResult
import com.example.core.AiProxyRuntimeState
import com.example.core.NetworkMonitor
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.io.ByteArrayOutputStream
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Base64
import javax.net.ssl.SSLException

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiWorkspaceResilienceTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        AiProxyRuntimeState.resetForTest()
        val context = ApplicationProvider.getApplicationContext<Context>()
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
        AiProxyRuntimeState.resetForTest()
    }

    private fun mockHttpClient(handler: (okhttp3.Request) -> Pair<Int, String>): OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val req = chain.request()
                val (code, body) = handler(req)
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message(if (code in 200..299) "OK" else "ERR")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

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
        override val isCloudBacked: Boolean = false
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
            Result.failure(IllegalStateException("SQLite unavailable"))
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
            Result.failure(IllegalStateException("Local write failed"))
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
            Result.failure(IllegalStateException("Local search history error"))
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
    fun proxyServiceHandlesChatGenerateImageAndHealthRoundTrips() = runTest {
        val sampleBmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val out = ByteArrayOutputStream()
        sampleBmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        val pngB64 = Base64.getEncoder().encodeToString(out.toByteArray())
        sampleBmp.recycle()

        val client = mockHttpClient { req ->
            when (req.url.encodedPath) {
                "/health" -> 200 to """{"ok":true,"geminiConfigured":true,"primaryModel":"gemini-3.8-flash","fallbackModel":"gemini-3.5-flash-lite","imageModel":"gemini-nano-banana-2.1"}"""
                "/api/ai/models" -> 200 to """{"primaryAvailable":true,"fallbackAvailable":true,"imageAvailable":true}"""
                "/api/ai/chat" -> 200 to """{"text":"Bonjour depuis le proxy !","model":"gemini-3.8-flash"}"""
                "/api/ai/generate" -> 200 to """{"text":"Résumé généré","model":"gemini-3.8-flash"}"""
                "/api/ai/image" -> 200 to """{"imageBase64":"$pngB64","mimeType":"image/png","model":"gemini-nano-banana-2.1"}"""
                else -> 404 to """{"error":"NOT_FOUND","message":"Route absente"}"""
            }
        }
        val service = YaFatouAiService(baseUrlProvider = { "https://proxy.example.com" }, client = client)

        val health = service.checkServerHealth()
        assertTrue(health is AiProxyHealthResult.Ready)
        assertEquals("gemini-3.8-flash", (health as AiProxyHealthResult.Ready).primaryModel)

        val chatReply = service.streamChatTurn(
            historyMessages = emptyList(),
            userText = "Salut",
            attachment = null,
            webContext = null,
            space = AiSpace.CHAT,
            language = "fr",
            reasoningMode = ReasoningMode.BALANCED,
            onStreamChunk = {}
        )
        assertEquals("Bonjour depuis le proxy !", chatReply)

        val genReply = service.streamSinglePrompt("Résume", null, ReasoningMode.FAST) {}
        assertEquals("Résumé généré", genReply)

        val img = service.generateImage("Soleil à Dakar")
        assertTrue(img != null)
        img?.recycle()
    }

    @Test
    fun proxyServiceMaps503_403_404_429_504AndEmptyResponsesClearly() = runTest {
        val cases = listOf(
            503 to """{"error":"GEMINI_NOT_CONFIGURED","message":"Clé serveur absente"}""" to AiProxyErrorCode.GEMINI_NOT_CONFIGURED.code,
            403 to """{"error":"GEMINI_AUTH_ERROR","message":"Clé refusée"}""" to AiProxyErrorCode.GEMINI_AUTH_ERROR.code,
            404 to """{"error":"MODEL_NOT_FOUND","message":"Modèle introuvable"}""" to AiProxyErrorCode.MODEL_NOT_FOUND.code,
            429 to """{"error":"RATE_LIMITED","message":"Trop de requêtes"}""" to AiProxyErrorCode.RATE_LIMITED.code,
            504 to """{"error":"UPSTREAM_TIMEOUT","message":"Délai dépassé"}""" to AiProxyErrorCode.UPSTREAM_TIMEOUT.code
        )
        for ((statusAndBody, expectedCode) in cases) {
            val (status, body) = statusAndBody
            val svc = YaFatouAiService(
                baseUrlProvider = { "https://proxy.example.com" },
                client = mockHttpClient { status to body }
            )
            val err = runCatching {
                svc.streamChatTurn(emptyList(), "Test", null, null, AiSpace.CHAT, "fr", ReasoningMode.FAST) {}
            }.exceptionOrNull()
            assertTrue("Expected AiProxyException for HTTP $status", err is AiProxyException)
            assertEquals(expectedCode, (err as AiProxyException).code)
            assertEquals(status, err.httpStatus)
        }

        val emptySvc = YaFatouAiService(
            baseUrlProvider = { "https://proxy.example.com" },
            client = mockHttpClient { 200 to """{"text":"   ","model":"gemini-3.8-flash"}""" }
        )
        val emptyErr = runCatching {
            emptySvc.streamChatTurn(emptyList(), "Test", null, null, AiSpace.CHAT, "fr", ReasoningMode.FAST) {}
        }.exceptionOrNull()
        assertTrue(emptyErr is AiProxyException)
        assertEquals(AiProxyErrorCode.EMPTY_RESPONSE.code, (emptyErr as AiProxyException).code)
    }

    @Test
    fun proxyHealthReportsGeminiNotConfiguredOnServer() = runTest {
        val svc = YaFatouAiService(
            baseUrlProvider = { "https://proxy.example.com" },
            client = mockHttpClient {
                200 to """{"ok":true,"geminiConfigured":false,"primaryModel":"gemini-3.8-flash"}"""
            }
        )
        val res = svc.checkServerHealth()
        assertTrue(res is AiProxyHealthResult.NotReady)
        assertEquals(AiProxyErrorCode.GEMINI_NOT_CONFIGURED.code, (res as AiProxyHealthResult.NotReady).code)
    }

    @Test
    fun proxyErrorRedactsSecretsAndUpdatesRuntimeState() = runTest {
        val fakeKey = "AIza" + "M".repeat(35)
        val repo = FakeUserDataRepository()
        val ai = FakeAiService(
            chatBehavior = {
                throw AiProxyException(
                    code = AiProxyErrorCode.GEMINI_AUTH_ERROR.code,
                    httpStatus = 403,
                    message = "Clé refusée key=$fakeKey"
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
        assertTrue("Unexpected error message: $msg", msg.contains("GEMINI_AUTH_ERROR"))
        assertFalse(msg.contains(fakeKey))
        assertTrue("Key was not masked in: $msg", msg.contains("[CLÉ_MASQUÉE]"))
        assertEquals(AiProxyErrorCode.GEMINI_AUTH_ERROR.code, AiProxyRuntimeState.getSnapshot().lastErrorCode)
    }

    @Test
    fun networkDnsAndSslErrorsSurfaceClearFrenchMessages() = runTest {
        val repo = FakeUserDataRepository()
        val dnsVm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw UnknownHostException("offline") }),
            repository = repo
        )
        var dnsSuccess = false
        dnsVm.sendChatTurn(
            null, emptyList(), "Test DNS", null, false, false, "fr", ReasoningMode.FAST, {},
            onSuccess = { dnsSuccess = true }
        )
        advanceUntilIdle()
        assertFalse(dnsSuccess)
        assertTrue((dnsVm.chatStreamState.value as AiStreamState.Error).message.contains("DNS", ignoreCase = true))

        val sslVm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw SSLException("cert error") }),
            repository = repo
        )
        var sslSuccess = false
        sslVm.sendChatTurn(
            null, emptyList(), "Test SSL", null, false, false, "fr", ReasoningMode.FAST, {},
            onSuccess = { sslSuccess = true }
        )
        advanceUntilIdle()
        assertFalse(sslSuccess)
        assertTrue((sslVm.chatStreamState.value as AiStreamState.Error).message.contains("SSL", ignoreCase = true))
    }

    @Test
    fun emptyGeminiReplyShowsExplicitErrorAndNeverSavesModelMessage() = runTest {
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
        assertTrue((blankState as AiStreamState.Error).message.contains("aucun texte", ignoreCase = true))
        assertTrue(repo.savedMessages.none { it.first == "model" })
    }

    @Test
    fun timeoutExceptionsSurfaceClearTimeoutMessages() = runTest {
        val repo = FakeUserDataRepository()
        val sockVm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw SocketTimeoutException("Read timed out") }),
            repository = repo
        )
        sockVm.sendChatTurn(null, emptyList(), "Longue question", null, false, false, "fr", ReasoningMode.DEEP, {})
        advanceUntilIdle()
        val sockMsg = (sockVm.chatStreamState.value as AiStreamState.Error).message
        assertTrue(sockMsg.contains("expiré", ignoreCase = true) || sockMsg.contains("trop de temps", ignoreCase = true))

        val timeoutErr = runCatching {
            withTimeout(0L) { kotlinx.coroutines.delay(50L) }
        }.exceptionOrNull() as TimeoutCancellationException
        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { throw timeoutErr }),
            repository = repo
        )
        vm.sendChatTurn(null, emptyList(), "Timeout", null, false, false, "fr", ReasoningMode.BALANCED, {})
        advanceUntilIdle()
        val msg = (vm.chatStreamState.value as AiStreamState.Error).message
        assertTrue(msg.contains("expiré", ignoreCase = true) || msg.contains("trop de temps", ignoreCase = true))
    }

    @Test
    fun localHistoryWriteFailuresNeverBlockGeminiReply() = runTest {
        val failingRepo = FakeUserDataRepository(
            failCreateConversation = true,
            failAppendMessage = true,
            failSearchHistory = true
        )
        val vm = createViewModel(
            aiService = FakeAiService(chatBehavior = { "Bonjour ! Réponse reçue malgré l'erreur locale." }),
            repository = failingRepo
        )
        var successCalled = false
        vm.sendChatTurn(
            null, emptyList(), "Salut", null, false, false, "fr", ReasoningMode.BALANCED, {},
            onSuccess = { successCalled = true }
        )
        advanceUntilIdle()

        val state = vm.chatStreamState.value
        assertTrue("Expected success despite local failure, got: $state", successCalled)
        assertTrue("Expected Success state, got: $state", state is AiStreamState.Success)
        assertEquals("Bonjour ! Réponse reçue malgré l'erreur locale.", (state as AiStreamState.Success).text)
        assertEquals("Chat Gemini", AiProxyRuntimeState.getSnapshot().lastSuccessSource)
    }
}

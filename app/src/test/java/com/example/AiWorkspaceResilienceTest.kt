package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import android.content.ClipboardManager
import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiHealthResult
import com.example.core.GeminiRuntimeState
import com.example.core.NetworkMonitor
import com.example.core.copySensitiveTokenToClipboard
import com.example.core.maskDebugTokenForDisplay
import com.example.core.readLocalDebugAppCheckToken
import com.example.core.redactSecrets
import com.google.firebase.FirebaseApp
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.describeExceptionClassChain
import com.example.data.extractAppCheckHttpStatus
import com.example.data.formatSafeDiagnosticLogFields
import com.example.data.isAppCheckFailureChain
import com.example.data.isTransientFirebaseAiFailure
import com.example.data.isTruncatedOrMalformedJsonFailure
import com.example.data.mapAppCheckProbeFailure
import com.example.data.mapFirebaseAiException
import com.example.data.newAttemptId
import com.example.data.recordImageGenerationOutcome
import com.example.data.shouldTryNextFallbackModel
import com.example.data.validateLocalAppCheckConfig
import java.io.EOFException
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
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.IOException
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
        GeminiRuntimeState.resetForTest()
        AppCheckDiagnosticState.resetForTest()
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
        GeminiRuntimeState.resetForTest()
        AppCheckDiagnosticState.resetForTest()
    }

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
    fun firebaseAiLogicUsesSupportedModelsAndProjectId() {
        assertEquals("gen-lang-client-0373461867", GeminiDirectDefaults.FIREBASE_PROJECT_ID)
        assertEquals("gemini-4-hydrogen", GeminiDirectDefaults.PRIMARY_MODEL)
        assertEquals("gemini-3.5-flash-lite", GeminiDirectDefaults.FALLBACK_MODEL)
        assertEquals("gemini-nano-banana-2.1", GeminiDirectDefaults.IMAGE_MODEL)
    }

    private fun newRequestTimeout(message: String): RequestTimeoutException {
        val ctor = RequestTimeoutException::class.java.getDeclaredConstructor(
            String::class.java,
            Throwable::class.java,
            List::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(message, null, emptyList<Any>())
    }

    private fun newQuotaExceeded(message: String): QuotaExceededException {
        val ctor = QuotaExceededException::class.java.getDeclaredConstructor(
            String::class.java,
            Throwable::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(message, null)
    }

    private fun newServerException(message: String): ServerException {
        val ctor = ServerException::class.java.getDeclaredConstructor(
            String::class.java,
            Throwable::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(message, null)
    }

    @Test
    fun transientFailoverRulesNeverFailOverOnAppCheckOr403() {
        assertTrue(isTransientFirebaseAiFailure(newRequestTimeout("Timeout")))
        assertTrue(isTransientFirebaseAiFailure(newQuotaExceeded("Quota exceeded")))
        assertTrue(isTransientFirebaseAiFailure(newServerException("HTTP 503 overloaded")))
        assertTrue(isTransientFirebaseAiFailure(newServerException("HTTP 429 rate limit exceeded")))

        assertFalse(isTransientFirebaseAiFailure(newServerException("HTTP 403 App Check token invalid")))
        assertFalse(isTransientFirebaseAiFailure(newServerException("HTTP 400 invalid thinking level")))
        assertFalse(isTransientFirebaseAiFailure(newServerException("HTTP 401 unauthorized")))
        assertFalse(isTransientFirebaseAiFailure(IllegalArgumentException("bad input")))
    }

    @Test
    fun mapFirebaseAiExceptionDistinguishesAppCheckQuotaAndNetworkErrors() {
        val appCheck = mapFirebaseAiException(newServerException("App Check attestation failed (403)"))
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, appCheck.code)
        assertEquals(403, appCheck.httpStatus)

        val quota = mapFirebaseAiException(newQuotaExceeded("Resource exhausted"))
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, quota.code)
        assertEquals("Keyword-only quota error must not fabricate HTTP 429", 0, quota.httpStatus)

        val dns = mapFirebaseAiException(UnknownHostException("offline"))
        assertEquals(GeminiErrorCode.NETWORK_ERROR.code, dns.code)

        val ssl = mapFirebaseAiException(SSLException("cert invalid"))
        assertEquals(GeminiErrorCode.SSL_ERROR.code, ssl.code)

        val notFound = mapFirebaseAiException(newServerException("HTTP 404 model not found"))
        assertEquals(GeminiErrorCode.MODEL_NOT_FOUND.code, notFound.code)
        assertEquals(404, notFound.httpStatus)
    }

    @Test
    fun apiErrorRedactsSecretsAndUpdatesRuntimeState() = runTest {
        val fakeKey = "AIza" + "M".repeat(35)
        val repo = FakeUserDataRepository()
        val ai = FakeAiService(
            chatBehavior = {
                throw GeminiApiException(
                    code = GeminiErrorCode.PERMISSION_DENIED.code,
                    httpStatus = 403,
                    message = "Accès refusé key=$fakeKey"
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
        assertTrue("Unexpected error message: $msg", msg.contains("PERMISSION_DENIED"))
        assertFalse(msg.contains(fakeKey))
        assertTrue("Key was not masked in: $msg", msg.contains("[CLÉ_MASQUÉE]"))
        assertEquals(GeminiErrorCode.PERMISSION_DENIED.code, GeminiRuntimeState.getSnapshot().lastErrorCode)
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
            aiService = FakeAiService(chatBehavior = { "Bonjour ! Réponse reçue via Firebase AI Logic." }),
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
        assertEquals("Bonjour ! Réponse reçue via Firebase AI Logic.", (state as AiStreamState.Success).text)
        assertEquals("Chat Gemini", GeminiRuntimeState.getSnapshot().lastSuccessSource)
    }

    @Test
    fun appCheckErrorPreservesSanitizedDetailAndContextualDebugVsReleaseGuidance() {
        val fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signaturePart123"
        val debugNoIntent = AppCheckDiagnosticSnapshot(
            providerName = "DebugAppCheckProvider",
            isDebugBuild = true,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = false,
            initialized = true
        )
        val debugErr = mapFirebaseAiException(
            newServerException("App Check attestation rejected (403) token=$fakeJwt debug_token=secret-uuid-1234"),
            debugNoIntent
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, debugErr.code)
        assertEquals(403, debugErr.httpStatus)
        assertTrue("Expected DebugAppCheckProvider hint in: ${debugErr.message}", debugErr.message.contains("DebugAppCheckProvider"))
        assertTrue("Expected exception class in: ${debugErr.message}", debugErr.message.contains("[ServerException]"))
        assertFalse("JWT must be redacted", debugErr.message.contains(fakeJwt))
        assertFalse("Debug secret must be redacted", debugErr.message.contains("secret-uuid-1234"))
        assertTrue("Redaction placeholder missing", debugErr.message.contains("[JETON_MASQUÉ]"))

        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true
        )
        val releaseErr = mapFirebaseAiException(
            newServerException("App Check verification failed (403)"),
            releaseState
        )
        assertTrue("Expected reCAPTCHA Enterprise hint in: ${releaseErr.message}", releaseErr.message.contains("reCAPTCHA Enterprise"))
        assertTrue("Expected package name hint in: ${releaseErr.message}", releaseErr.message.contains("com.aistudio.yafatouai.x9k4mv"))
        assertTrue(redactSecrets("jwt=$fakeJwt").contains("[JETON_MASQUÉ]"))

        val gateway401 = mapFirebaseAiException(
            newServerException("HTTP 401 UNAUTHENTICATED: Firebase App Check token is invalid."),
            releaseState
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, gateway401.code)
        assertEquals(401, gateway401.httpStatus)
        assertTrue("Expected HTTP 401 in message: ${gateway401.message}", gateway401.message.contains("HTTP 401"))
        assertFalse("HTTP 401 App Check error must stop immediately", shouldTryNextFallbackModel(gateway401))
        assertFalse(
            "isTransientFirebaseAiFailure must stop on attestation/unauthenticated",
            isTransientFirebaseAiFailure(newServerException("503 App attestation failed"))
        )
        assertFalse(
            "isTransientFirebaseAiFailure must stop on unauthenticated",
            isTransientFirebaseAiFailure(newServerException("UNAUTHENTICATED"))
        )

        val probeIoErr = mapAppCheckProbeFailure(IOException("Connection reset by peer"), releaseState)
        assertEquals(GeminiErrorCode.NETWORK_ERROR.code, probeIoErr.code)
        assertEquals(0, probeIoErr.httpStatus)

        val probe401 = mapAppCheckProbeFailure(IllegalStateException("HTTP 401 UNAUTHENTICATED"), releaseState)
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, probe401.code)
        assertEquals(401, probe401.httpStatus)
    }

    @Test
    fun checkConnectionSeparatesAppCheckPreFlightFailureFromModelHealth() = runTest {
        AppCheckDiagnosticState.resetForTest(
            AppCheckDiagnosticSnapshot(
                providerName = "DebugAppCheckProvider",
                isDebugBuild = true,
                debugTokenFromIntent = false,
                recaptchaKeyPresent = false,
                initialized = true
            )
        )
        var modelPinged = false
        val failingProbeService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> =
                Result.failure(IllegalStateException("403 Too many attempts or invalid debug token"))

            override suspend fun pingHealthModel(): String {
                modelPinged = true
                return "OK"
            }
        }
        val failureRes = failingProbeService.checkConnection()
        assertFalse("Model must not be called when App Check probe fails", modelPinged)
        assertTrue(failureRes is GeminiHealthResult.NotReady)
        val notReady = failureRes as GeminiHealthResult.NotReady
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, notReady.code)
        assertTrue(notReady.message.contains("DebugAppCheckProvider"))
        assertTrue(notReady.message.contains("[IllegalStateException]"))
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, GeminiRuntimeState.getSnapshot().lastErrorCode)

        val healthyService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingHealthModel(): String = "OK"
        }
        val readyRes = healthyService.checkConnection()
        assertTrue(readyRes is GeminiHealthResult.Ready)
        assertEquals(true, GeminiRuntimeState.getSnapshot().apiReachable)
    }

    @Test
    fun checkConnectionReportsBackendPermissionDeniedSeparatelyAfterValidTokenProbe() = runTest {
        val backend403Service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingHealthModel(): String {
                throw newServerException("HTTP 403 PERMISSION_DENIED: Firebase AI Logic API disabled")
            }
        }
        val res = backend403Service.checkConnection()
        assertTrue(res is GeminiHealthResult.NotReady)
        val notReady = res as GeminiHealthResult.NotReady
        assertEquals(GeminiErrorCode.PERMISSION_DENIED.code, notReady.code)
        assertTrue(notReady.message.contains("[ServerException]"))
        assertTrue(notReady.message.contains("PERMISSION_DENIED"))
    }

    @Test
    fun debugAppCheckTokenHelpersMaskAndReadLocalSecretSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeToken = "11111111-2222-3333-4444-555555555555"
        val masked = maskDebugTokenForDisplay(fakeToken)
        assertFalse(masked.contains("11111111"))
        assertFalse(masked.contains("555555555555"))
        assertTrue(masked.contains("•"))
        assertEquals("", maskDebugTokenForDisplay("   "))

        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        prefs.edit().putString("com.google.firebase.appcheck.debug.DEBUG_SECRET", fakeToken).commit()
        try {
            assertEquals(fakeToken, readLocalDebugAppCheckToken(context))
            assertTrue(copySensitiveTokenToClipboard(context, fakeToken))
            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(fakeToken, cm.primaryClip?.getItemAt(0)?.text?.toString())
        } finally {
            prefs.edit().remove("com.google.firebase.appcheck.debug.DEBUG_SECRET").commit()
        }
    }

    @Test
    fun http404And500ErrorsAreAccuratelyClassifiedWithoutSilentFailoverLoops() = runTest {
        val genAi404 = mapFirebaseAiException(
            newServerException("HTTP 404 Firebase AI Logic genai config not found for project gen-lang-client-0373461867")
        )
        assertEquals(GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code, genAi404.code)
        assertEquals(404, genAi404.httpStatus)
        assertFalse("Project-level genai config 404 must stop immediately", shouldTryNextFallbackModel(genAi404))

        val model404 = mapFirebaseAiException(
            newServerException("HTTP 404 model models/gemini-3.5-flash-lite not found"),
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.MODEL_NOT_FOUND.code, model404.code)
        assertEquals(404, model404.httpStatus)
        assertTrue(model404.message.contains("gemini-3.5-flash-lite"))
        assertTrue("Model-only 404 may try next distinct supported model", shouldTryNextFallbackModel(model404))

        val server500 = mapFirebaseAiException(newServerException("HTTP 500 internal server error"))
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, server500.code)
        assertEquals(500, server500.httpStatus)

        val quota429 = mapFirebaseAiException(newServerException("HTTP 429 too many requests"))
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, quota429.code)
        assertEquals(429, quota429.httpStatus)

        val appCheck403 = mapFirebaseAiException(newServerException("HTTP 403 App Check token rejected"))
        assertFalse(shouldTryNextFallbackModel(appCheck403))

        assertEquals("gemini-3.8-flash", GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL)
        assertEquals("https://firebasevertexai.googleapis.com", GeminiDirectDefaults.AI_ENDPOINT_URL)
    }

    @Test
    fun checkConnectionFallsBackOnModelOnly404AndStopsOnProjectConfig404() = runTest {
        val triedOnModel404 = mutableListOf<String>()
        val fallbackOn404Service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                triedOnModel404 += modelName
                if (modelName == GeminiDirectDefaults.FALLBACK_MODEL) {
                    throw newServerException("HTTP 404 model $modelName not found")
                }
                return "OK"
            }
        }
        val ready = fallbackOn404Service.checkConnection()
        assertTrue("Expected Ready via fallback model, got $ready", ready is GeminiHealthResult.Ready)
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, (ready as GeminiHealthResult.Ready).activeModel)
        assertEquals(
            listOf(GeminiDirectDefaults.FALLBACK_MODEL, GeminiDirectDefaults.PRIMARY_MODEL),
            triedOnModel404
        )
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, GeminiRuntimeState.getSnapshot().activeModel)

        val triedOnProject404 = mutableListOf<String>()
        val projectConfig404Service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                triedOnProject404 += modelName
                throw newServerException("HTTP 404 Firebase AI Logic genai config not found")
            }
        }
        val notReadyProject = projectConfig404Service.checkConnection()
        assertTrue(notReadyProject is GeminiHealthResult.NotReady)
        val nr = notReadyProject as GeminiHealthResult.NotReady
        assertEquals(GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code, nr.code)
        assertEquals(404, nr.httpStatus)
        assertEquals("Must stop on first attempt for project-level 404", 1, triedOnProject404.size)

        val triedOn500 = mutableListOf<String>()
        val all500Service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                triedOn500 += modelName
                throw newServerException("HTTP 500 internal error on $modelName")
            }
        }
        val all500Res = all500Service.checkConnection()
        assertTrue(all500Res is GeminiHealthResult.NotReady)
        assertEquals(500, (all500Res as GeminiHealthResult.NotReady).httpStatus)
        assertEquals(1, triedOn500.size)
    }

    @Test
    fun streamSinglePromptStopsOnInvalidLocalAppCheckConfigWithoutRedundantProbe() = runTest {
        val fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiI5OTk5OTkifQ.secretSig"
        AppCheckDiagnosticState.resetForTest(
            AppCheckDiagnosticSnapshot(
                providerName = "reCAPTCHA Enterprise",
                isDebugBuild = false,
                debugTokenFromIntent = false,
                recaptchaKeyPresent = false,
                initialized = false,
                initError = "recaptcha_site_key vide token=$fakeJwt"
            )
        )
        var probeCalls = 0
        val service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> {
                probeCalls++
                throw AssertionError("probeAppCheckToken() must not run on normal text generation path")
            }
        }
        val thrown = try {
            service.streamSinglePrompt("Bonjour", reasoningMode = ReasoningMode.FAST) {}
            null
        } catch (e: GeminiApiException) {
            e
        }
        assertEquals("Normal text generation must not trigger a redundant App Check probe", 0, probeCalls)
        assertTrue("Expected GeminiApiException on invalid local App Check config", thrown != null)
        val err = thrown!!
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err.code)
        assertEquals(0, err.httpStatus)
        assertTrue(err.message.contains("reCAPTCHA Enterprise"))
        assertTrue(err.message.contains("Release"))
        assertTrue(err.message.contains(GeminiDirectDefaults.FALLBACK_MODEL))
        assertTrue(err.message.contains(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL))
        assertFalse("JWT must be redacted", err.message.contains(fakeJwt))
        assertTrue(err.message.contains("[JETON_MASQUÉ]"))

        val snap = GeminiRuntimeState.getSnapshot()
        assertEquals("reCAPTCHA Enterprise", snap.lastAttestationProvider)
        assertEquals(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL, snap.lastEndpoint)
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, snap.activeModel)
        assertEquals(0, snap.lastHttpStatus)
        assertEquals(false, snap.apiReachable)
    }

    @Test
    fun vertexAiHttp403IncludesProviderModelEndpointAndStatus() {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true
        )
        val err = mapFirebaseAiException(
            newServerException("HTTP 403 PERMISSION_DENIED: Requests from this Android client application are blocked."),
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.PERMISSION_DENIED.code, err.code)
        assertEquals(403, err.httpStatus)
        assertTrue(err.message.contains("reCAPTCHA Enterprise"))
        assertTrue(err.message.contains("gemini-3.5-flash-lite"))
        assertTrue(err.message.contains(GeminiDirectDefaults.AI_ENDPOINT_URL))
        assertTrue(err.message.contains("HTTP 403"))
    }

    @Test
    fun generateImageStopsOnInvalidLocalAppCheckConfigWithoutRedundantProbe() = runTest {
        AppCheckDiagnosticState.resetForTest(
            AppCheckDiagnosticSnapshot(
                providerName = "reCAPTCHA Enterprise",
                isDebugBuild = false,
                debugTokenFromIntent = false,
                recaptchaKeyPresent = false,
                initialized = true
            )
        )
        var probeCalls = 0
        val service = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> {
                probeCalls++
                throw AssertionError("probeAppCheckToken() must not run on normal image generation path")
            }
        }
        val thrown = try {
            service.generateImage("Un logo vert et noir minimaliste")
            null
        } catch (e: GeminiApiException) {
            e
        }
        assertEquals("Normal image generation must not trigger a redundant App Check probe", 0, probeCalls)
        assertTrue("Expected GeminiApiException on missing Release reCAPTCHA key", thrown != null)
        val err = thrown!!
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err.code)
        assertEquals(0, err.httpStatus)
        assertTrue(err.message.contains(GeminiDirectDefaults.IMAGE_MODEL))
        assertTrue(err.message.contains(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL))
        assertTrue(err.message.contains("reCAPTCHA Enterprise"))
        assertTrue(err.message.contains("Clé reCAPTCHA Enterprise absente"))

        val snap = GeminiRuntimeState.getSnapshot()
        assertEquals(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL, snap.lastEndpoint)
        assertEquals("reCAPTCHA Enterprise", snap.lastAttestationProvider)
        assertEquals(GeminiDirectDefaults.IMAGE_MODEL, snap.activeModel)
        assertEquals(false, snap.apiReachable)
    }

    @Test
    fun localAppCheckConfigGuardAndHttp401_403BlockingWorkWithoutFallback() = runTest {
        val validRelease = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true,
            firebaseProjectId = GeminiDirectDefaults.FIREBASE_PROJECT_ID
        )
        assertNull(validateLocalAppCheckConfig(validRelease, GeminiDirectDefaults.PRIMARY_MODEL))

        val wrongProject = validRelease.copy(firebaseProjectId = "other-firebase-project")
        val wrongProjectErr = validateLocalAppCheckConfig(wrongProject, GeminiDirectDefaults.PRIMARY_MODEL)
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, wrongProjectErr?.code)
        assertTrue(wrongProjectErr?.message.orEmpty().contains("other-firebase-project"))

        val missingKey = validRelease.copy(recaptchaKeyPresent = false)
        assertEquals(
            GeminiErrorCode.APP_CHECK_ERROR.code,
            validateLocalAppCheckConfig(missingKey, GeminiDirectDefaults.IMAGE_MODEL)?.code
        )

        val err401 = mapFirebaseAiException(
            newServerException("HTTP 401 UNAUTHENTICATED: Firebase App Check token is invalid."),
            validRelease,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err401.code)
        assertEquals(401, err401.httpStatus)
        assertFalse("HTTP 401 invalid App Check token must never fall over", shouldTryNextFallbackModel(err401))
        assertTrue(err401.message.contains("UNKNOWN_ERROR"))

        val err403 = mapFirebaseAiException(
            newServerException("HTTP 403 PERMISSION_DENIED: App Check rejected."),
            validRelease,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, err403.code)
        assertEquals(403, err403.httpStatus)
        assertFalse("HTTP 403 App Check error must never fall over", shouldTryNextFallbackModel(err403))

        // On-demand checkConnection() must still execute probeAppCheckToken() exactly once.
        AppCheckDiagnosticState.resetForTest(validRelease)
        var diagnosticProbeCalls = 0
        val diagnosticService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> {
                diagnosticProbeCalls++
                return Result.success(Unit)
            }

            override suspend fun pingHealthModel(): String = "OK"
        }
        val health = diagnosticService.checkConnection()
        assertEquals(1, diagnosticProbeCalls)
        assertTrue(health is GeminiHealthResult.Ready)
    }

    @Test
    fun appCheckDiagnosticsSeparateClientErrorsBackendErrorsAndDisabledApi() {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true
        )

        // 1. Client-side SDK error with NO HTTP status must NOT fabricate HTTP 403
        val rootCause = IllegalArgumentException("Recaptcha INVALID_KEYTYPE key=AIzaSy1234567890123456789012345")
        val midCause = RuntimeException("executeTask failed", rootCause)
        val sdkErr = mapAppCheckProbeFailure(
            IllegalStateException("Recaptcha initialization failed", midCause),
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, sdkErr.code)
        assertEquals(0, sdkErr.httpStatus)
        assertFalse("Must never fabricate HTTP 403 for non-HTTP SDK exception", sdkErr.message.contains("HTTP 403"))
        assertTrue(sdkErr.message.contains("Sans code HTTP"))
        assertTrue(sdkErr.message.contains("cause: [RuntimeException] executeTask failed"))
        assertTrue(sdkErr.message.contains("cause: [IllegalArgumentException]"))
        assertFalse("API key in cause chain must be redacted", sdkErr.message.contains("AIzaSy1234567890123456789012345"))
        assertTrue(sdkErr.message.contains("[CLÉ_MASQUÉE]"))

        // 2. Real NetworkClient backend error preserves HTTP 403, step, and backend body
        val exchangeErr = mapAppCheckProbeFailure(
            RuntimeException("Error returned from API. code: 403 body: App attestation failed."),
            releaseState,
            modelName = "gemini-4-hydrogen"
        )
        assertEquals(403, exchangeErr.httpStatus)
        assertTrue(exchangeErr.message.contains("Échange du jeton App Check (firebaseappcheck.googleapis.com)"))
        assertTrue(exchangeErr.message.contains("Cause backend : App attestation failed."))
        assertTrue(exchangeErr.message.contains("HTTP 403"))

        // 3. RetryManager throttle without HTTP status keeps httpStatus=0 (no fake HTTP 429)
        val throttleErr = mapAppCheckProbeFailure(
            RuntimeException("Too many attempts."),
            releaseState
        )
        assertEquals(0, throttleErr.httpStatus)
        assertTrue(throttleErr.message.contains("Limitation locale RetryManager"))

        // 4. Disabled Firebase AI Logic API with HTTP 403 classifies as GENAI_CONFIG_NOT_FOUND
        val disabledApiErr = mapFirebaseAiException(
            newServerException("HTTP 403 Firebase AI Logic API has not been used in project gen-lang-client-0373461867 before or it is disabled."),
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.GENAI_CONFIG_NOT_FOUND.code, disabledApiErr.code)
        assertEquals(403, disabledApiErr.httpStatus)
        assertTrue(disabledApiErr.message.contains("Configuration Firebase AI Logic"))
    }

    @Test
    fun replayAndInvalidTokenDiagnosticsAttributeCorrectEndpoint() {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true
        )

        // Invalid token returned by firebasevertexai.googleapis.com must NOT be misattributed to firebaseappcheck.googleapis.com
        val invalidTokenErr = mapFirebaseAiException(
            newServerException("HTTP 403 Firebase App Check token is invalid."),
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, invalidTokenErr.code)
        assertEquals(403, invalidTokenErr.httpStatus)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, invalidTokenErr.endpoint)
        assertTrue(invalidTokenErr.message.contains("Vérification du jeton App Check (firebasevertexai.googleapis.com)"))

        // Replay protection / consumed limited-use token error is distinctly labeled and never retried
        val replayErr = mapFirebaseAiException(
            newServerException("HTTP 403 App Check token has already been used (replay protection)."),
            releaseState,
            modelName = "gemini-4-hydrogen"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, replayErr.code)
        assertEquals(403, replayErr.httpStatus)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, replayErr.endpoint)
        assertTrue(replayErr.message.contains("Protection anti-rejeu App Check"))
        assertTrue(replayErr.message.contains("Replay Protection"))
        assertFalse(shouldTryNextFallbackModel(replayErr))

        // Exchange attestation failure still attributes to firebaseappcheck.googleapis.com
        val attestationErr = mapFirebaseAiException(
            newServerException("HTTP 403 PERMISSION_DENIED: App attestation failed."),
            releaseState,
            modelName = "gemini-4-hydrogen"
        )
        assertEquals(GeminiDirectDefaults.APP_CHECK_ENDPOINT_URL, attestationErr.endpoint)
        assertTrue(attestationErr.message.contains("Échange du jeton App Check (firebaseappcheck.googleapis.com)"))
    }

    @Test
    fun attestationPhaseAndIdentityDiagnosticFormatSafely() {
        val releaseStateWithMeta = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true,
            firebaseProjectId = "gen-lang-client-0373461867",
            firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
            recaptchaKeyLength = 40,
            recaptchaKeySha256Prefix = "dfafc1459574"
        )
        val exchangeErr = mapAppCheckProbeFailure(
            RuntimeException("Error returned from API. code: 403 body: App attestation failed."),
            releaseStateWithMeta,
            modelName = "gemini-4-hydrogen"
        )
        assertTrue(exchangeErr.message.contains("Pendant l'échange Firebase (POST :exchangeRecaptchaEnterpriseToken)"))
        assertTrue(exchangeErr.message.contains("projet=gen-lang-client-0373461867"))
        assertTrue(exchangeErr.message.contains("appId=1:37163148679:android:a07182ccbdf8f08fbbdf22"))
        assertTrue(exchangeErr.message.contains("keyLen=40"))
        assertTrue(exchangeErr.message.contains("keyHash=dfafc1459574"))
        assertEquals(403, exchangeErr.httpStatus)

        val throttleErr = mapAppCheckProbeFailure(
            RuntimeException("Too many attempts."),
            releaseStateWithMeta
        )
        assertTrue(throttleErr.message.contains("Avant l'échange Firebase (throttling client RetryManager)"))
        assertEquals(0, throttleErr.httpStatus)
    }

    @Test
    fun truncatedJsonStreamErrorsDoNotFabricateHttp500AndFailOverSafely() = runTest {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true
        )

        // 1. Simulated firebase-ai 18.1.0 UnknownException wrapping JsonDecodingException from truncated HTTP 200 SSE stream
        val jsonCause = RuntimeException("JsonDecodingException: Expected end of the object '}', but had EOF instead.")
        val wrappedSseError = IllegalStateException("Something unexpected happened.", jsonCause)
        assertTrue(isTruncatedOrMalformedJsonFailure(wrappedSseError))
        assertTrue(isTransientFirebaseAiFailure(wrappedSseError))
        assertTrue(shouldTryNextFallbackModel(wrappedSseError))

        val mappedSse = mapFirebaseAiException(
            wrappedSseError,
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, mappedSse.code)
        assertEquals("Must not fabricate HTTP 500 when no HTTP status was returned", 0, mappedSse.httpStatus)
        assertTrue(mappedSse.message.contains("JSON tronquée"))
        assertTrue(mappedSse.message.contains("sans code HTTP serveur"))
        assertTrue(mappedSse.message.contains("Réessayer"))
        assertFalse("Formatted UI error must not show fabricated HTTP 500", AiWorkspaceViewModel.formatAiError(mappedSse, "fallback").contains("HTTP 500"))

        // 2. Real EOFException in stream cause chain is also classified as truncated response
        val eofWrapped = RuntimeException("Something unexpected happened.", EOFException("Unexpected end of stream"))
        assertTrue(isTruncatedOrMalformedJsonFailure(eofWrapped))
        assertEquals(0, mapFirebaseAiException(eofWrapped, releaseState, modelName = "gemini-3.5-flash-lite").httpStatus)

        // 3. ServerException with non-200 HTTP 500 AND truncated JSON preserves real HTTP 500 and allows failover
        val server500Truncated = newServerException(
            "Unexpected Response:\n{\"error\":{\"code\":500,\"message\":\"cut\" JsonDecodingException: Expected end of the object '}'"
        )
        assertTrue(isTruncatedOrMalformedJsonFailure(server500Truncated))
        assertTrue(shouldTryNextFallbackModel(server500Truncated))
        val mapped500Truncated = mapFirebaseAiException(server500Truncated, releaseState, modelName = "gemini-3.5-flash-lite")
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, mapped500Truncated.code)
        assertEquals(500, mapped500Truncated.httpStatus)
        assertTrue(mapped500Truncated.message.contains("interrompue ou incomplète (HTTP 500)"))

        // 4. App Check / HTTP 403 error mentioning JsonDecodingException must NEVER be retried or fail over
        val appCheck403Json = newServerException(
            "HTTP 403 App Check token rejected: JsonDecodingException: Expected end of the object '}'"
        )
        assertFalse(isTruncatedOrMalformedJsonFailure(appCheck403Json))
        assertFalse(shouldTryNextFallbackModel(appCheck403Json))

        // 5. Generic unknown exception without HTTP status must NOT fabricate HTTP 500
        val genericUnknown = mapFirebaseAiException(IllegalStateException("boom"), releaseState, modelName = "gemini-3.5-flash-lite")
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, genericUnknown.code)
        assertEquals(0, genericUnknown.httpStatus)
        assertFalse(genericUnknown.message.contains("HTTP 500"))

        // 6. Plain HTTP 500 remains accurately classified as HTTP 500 without changing existing semantics
        val plain500 = mapFirebaseAiException(newServerException("HTTP 500 internal server error"), releaseState)
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, plain500.code)
        assertEquals(500, plain500.httpStatus)

        // 7. Bounded single-pass failover succeeds when gemini-3.5-flash-lite hits truncated JSON and gemini-4-hydrogen answers OK
        AppCheckDiagnosticState.resetForTest(releaseState)
        val tried = mutableListOf<String>()
        val failoverService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                tried += modelName
                if (modelName == GeminiDirectDefaults.FALLBACK_MODEL) {
                    throw IllegalStateException("Something unexpected happened.", EOFException("Truncated SSE chunk"))
                }
                return "OK"
            }
        }
        val res = failoverService.checkConnection()
        assertTrue("Expected Ready via fallback after truncated JSON, got $res", res is GeminiHealthResult.Ready)
        assertEquals(listOf(GeminiDirectDefaults.FALLBACK_MODEL, GeminiDirectDefaults.PRIMARY_MODEL), tried)
    }

    @Test
    fun appCheckChainAndInvalidTokenEnrichmentPreserveRealStatusWithoutFailover() = runTest {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true,
            firebaseProjectId = GeminiDirectDefaults.FIREBASE_PROJECT_ID,
            firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
            recaptchaKeyLength = 40,
            recaptchaKeySha256Prefix = "d0b6dcee555e"
        )

        // 1. Nested App Check cause inside a generic wrapper must map to APP_CHECK_ERROR with httpStatus=0 (no fake HTTP 500) and zero failover
        val wrappedAppCheck = IllegalStateException(
            "Something unexpected happened.",
            RuntimeException("Firebase App Check token is invalid.")
        )
        assertTrue(isAppCheckFailureChain(wrappedAppCheck))
        assertFalse(isTruncatedOrMalformedJsonFailure(wrappedAppCheck))
        assertFalse(isTransientFirebaseAiFailure(wrappedAppCheck))
        assertFalse(shouldTryNextFallbackModel(wrappedAppCheck))

        val mappedWrapped = mapFirebaseAiException(wrappedAppCheck, releaseState, modelName = "gemini-3.5-flash-lite")
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, mappedWrapped.code)
        assertEquals("App Check error without HTTP status must never become HTTP 500", 0, mappedWrapped.httpStatus)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, mappedWrapped.endpoint)
        assertFalse(mappedWrapped.message.contains("HTTP 500"))

        // 2. Quoted JSON error codes are accurately preserved
        assertEquals(400, extractAppCheckHttpStatus("""{"error":{"code":400,"message":"bad"}}"""))
        assertEquals(401, extractAppCheckHttpStatus("""{"error":{"code":401,"message":"unauth"}}"""))
        assertEquals(403, extractAppCheckHttpStatus("""{"error":{"code":403,"message":"forbidden"}}"""))
        assertEquals(500, extractAppCheckHttpStatus("""{"error":{"code":500,"message":"internal"}}"""))

        val json403Err = mapFirebaseAiException(
            newServerException("""Unexpected Response: {"error":{"code":403,"message":"Firebase App Check token is invalid."}}"""),
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, json403Err.code)
        assertEquals(403, json403Err.httpStatus)
        assertFalse(shouldTryNextFallbackModel(json403Err))

        // 3. Invalid App Check token + JsonDecodingException never fails over and stays APP_CHECK_ERROR
        val appCheckWithJsonCause = RuntimeException(
            "Firebase App Check token is invalid.",
            RuntimeException("JsonDecodingException: Expected end of the object '}'")
        )
        assertTrue(isAppCheckFailureChain(appCheckWithJsonCause))
        assertFalse(isTruncatedOrMalformedJsonFailure(appCheckWithJsonCause))
        assertFalse(shouldTryNextFallbackModel(appCheckWithJsonCause))
        val mappedJsonAppCheck = mapFirebaseAiException(appCheckWithJsonCause, releaseState, modelName = "gemini-3.5-flash-lite")
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, mappedJsonAppCheck.code)
        assertEquals(0, mappedJsonAppCheck.httpStatus)

        // 4. checkConnection stops on first model when invalid App Check token occurs (no model switch)
        AppCheckDiagnosticState.resetForTest(releaseState)
        val tried = mutableListOf<String>()
        val noFailoverService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                tried += modelName
                throw newServerException("Firebase App Check token is invalid.")
            }
        }
        val health = noFailoverService.checkConnection()
        assertTrue(health is GeminiHealthResult.NotReady)
        val notReady = health as GeminiHealthResult.NotReady
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, notReady.code)
        assertEquals(0, notReady.httpStatus)
        assertEquals("App Check rejection must never trigger fallback to another model", 1, tried.size)

        // 5. Enrich invalid-token diagnostic surfaces upstream getLimitedUseAppCheckToken() failure without hiding real HTTP status
        val upstreamFailingService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> =
                Result.failure(RuntimeException("Error returned from API. code: 403 body: App attestation failed."))
        }
        val enrichedFail = upstreamFailingService.enrichInvalidAppCheckErrorIfNeeded(
            json403Err,
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, enrichedFail.code)
        assertEquals(403, enrichedFail.httpStatus)
        assertTrue(enrichedFail.message.contains("Cause amont getLimitedUseAppCheckToken() (HTTP 403"))
        assertTrue(enrichedFail.message.contains("App attestation failed."))

        // 6. When local probe succeeds, diagnostic clarifies server-side rejection
        val upstreamOkService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
        }
        val enrichedOk = upstreamOkService.enrichInvalidAppCheckErrorIfNeeded(
            json403Err,
            releaseState,
            modelName = "gemini-3.5-flash-lite"
        )
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, enrichedOk.code)
        assertEquals(403, enrichedOk.httpStatus)
        assertTrue(enrichedOk.message.contains("Sonde getLimitedUseAppCheckToken() locale : OK"))
    }

    @Test
    fun safeDiagnosticLogsAndContextForwardingPreserveRealStatus() = runTest {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true,
            firebaseProjectId = GeminiDirectDefaults.FIREBASE_PROJECT_ID,
            firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
            recaptchaKeyLength = 40,
            recaptchaKeySha256Prefix = "d0b6dcee555e"
        )
        AppCheckDiagnosticState.resetForTest(releaseState)

        // 1. newAttemptId() produces non-blank 8-char correlation IDs
        val attemptId = newAttemptId()
        assertEquals(8, attemptId.length)
        assertTrue(attemptId.isNotBlank())

        // 2. describeExceptionClassChain() lists exact FQCNs and terminates on cycles
        val nested = IllegalStateException(
            "outer",
            RuntimeException("middle", EOFException("eof"))
        )
        assertEquals(
            "java.lang.IllegalStateException -> java.lang.RuntimeException -> java.io.EOFException",
            describeExceptionClassChain(nested)
        )
        val cyclicA = IllegalStateException("a")
        val cyclicB = RuntimeException("b", cyclicA)
        cyclicA.initCause(cyclicB)
        val cyclicChain = describeExceptionClassChain(cyclicA)
        assertEquals("java.lang.IllegalStateException -> java.lang.RuntimeException", cyclicChain)

        // 3. formatSafeDiagnosticLogFields() emits required fields, preserves real status vs none, and redacts secrets
        val fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.signature123"
        val fakeApiKey = "AIzaSyFAKEKEY1234567890ABCDEFGHIJKLMN"
        val fakeDebugToken = "12345678-90ab-cdef-1234-567890abcdef"
        val leakyErr = IllegalStateException(
            "key=$fakeApiKey token=$fakeJwt debug_token=$fakeDebugToken",
            RuntimeException("cause")
        )
        val formattedNoHttp = formatSafeDiagnosticLogFields(
            e = leakyErr,
            attemptId = attemptId,
            requestSource = "Chat IA",
            attemptIndex = "1/3",
            durationMs = 42L,
            modelName = GeminiDirectDefaults.FALLBACK_MODEL,
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            providerName = "reCAPTCHA Enterprise",
            httpStatus = 0,
            errorCode = GeminiErrorCode.SERVER_ERROR.code,
            status = "retrying_next_model"
        )
        assertTrue(formattedNoHttp.contains("attemptId=$attemptId"))
        assertTrue(formattedNoHttp.contains("requestSource=Chat IA"))
        assertTrue(formattedNoHttp.contains("attemptIndex=1/3"))
        assertTrue(formattedNoHttp.contains("status=retrying_next_model"))
        assertTrue(formattedNoHttp.contains("durationMs=42"))
        assertTrue(formattedNoHttp.contains("model=${GeminiDirectDefaults.FALLBACK_MODEL}"))
        assertTrue(formattedNoHttp.contains("endpoint=${GeminiDirectDefaults.AI_ENDPOINT_URL}"))
        assertTrue(formattedNoHttp.contains("provider=reCAPTCHA Enterprise"))
        assertTrue(formattedNoHttp.contains("errorCode=${GeminiErrorCode.SERVER_ERROR.code}"))
        assertTrue(formattedNoHttp.contains("httpStatus=none"))
        assertTrue(formattedNoHttp.contains("exceptionClass=java.lang.IllegalStateException"))
        assertTrue(formattedNoHttp.contains("causeChain=[java.lang.IllegalStateException -> java.lang.RuntimeException]"))
        assertTrue(formattedNoHttp.contains("messageLength=${leakyErr.message!!.length}"))
        assertFalse("JWT must be redacted", formattedNoHttp.contains(fakeJwt))
        assertFalse("API key must be redacted", formattedNoHttp.contains(fakeApiKey))
        assertFalse("Debug token must be redacted", formattedNoHttp.contains(fakeDebugToken))

        val formatted403 = formatSafeDiagnosticLogFields(
            e = RuntimeException("forbidden"),
            httpStatus = 403,
            errorCode = GeminiErrorCode.APP_CHECK_ERROR.code,
            status = "failed_final"
        )
        assertTrue(formatted403.contains("httpStatus=403"))
        assertTrue(formatted403.contains("status=failed_final"))

        // 4. mapFirebaseAiException() attaches model, endpoint, and attestationProvider across branches
        val elseMapped = mapFirebaseAiException(
            RuntimeException("boom without status"),
            releaseState,
            modelName = GeminiDirectDefaults.PRIMARY_MODEL
        )
        assertEquals(0, elseMapped.httpStatus)
        assertEquals(GeminiDirectDefaults.PRIMARY_MODEL, elseMapped.model)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, elseMapped.endpoint)
        assertEquals("reCAPTCHA Enterprise", elseMapped.attestationProvider)

        val appCheckMapped = mapFirebaseAiException(
            newServerException("""Unexpected Response: {"error":{"code":403,"message":"Firebase App Check token is invalid."}}"""),
            releaseState,
            modelName = GeminiDirectDefaults.FALLBACK_MODEL
        )
        assertEquals(403, appCheckMapped.httpStatus)
        assertEquals(GeminiDirectDefaults.FALLBACK_MODEL, appCheckMapped.model)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, appCheckMapped.endpoint)
        assertEquals("reCAPTCHA Enterprise", appCheckMapped.attestationProvider)

        val server500Mapped = mapFirebaseAiException(
            newServerException("HTTP 500 internal server error"),
            releaseState,
            modelName = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL
        )
        assertEquals(500, server500Mapped.httpStatus)
        assertEquals(GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL, server500Mapped.model)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, server500Mapped.endpoint)
        assertEquals("reCAPTCHA Enterprise", server500Mapped.attestationProvider)

        // 5. AiWorkspaceViewModel.recordAndFormatAiError() forwards model, endpoint, attestationProvider and never fabricates HTTP 500
        val vm = createViewModel(
            aiService = YaFatouAiService(),
            repository = FakeUserDataRepository()
        )
        val noStatusApiError = GeminiApiException(
            code = GeminiErrorCode.SERVER_ERROR.code,
            httpStatus = 0,
            message = "Erreur inattendue sans statut HTTP",
            endpoint = GeminiDirectDefaults.AI_ENDPOINT_URL,
            model = GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL,
            attestationProvider = "reCAPTCHA Enterprise"
        )
        vm.recordAndFormatAiError(noStatusApiError, "fallback", "Études")
        val snap = GeminiRuntimeState.getSnapshot()
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, snap.lastErrorCode)
        assertEquals("Must not fabricate HTTP 500", 0, snap.lastHttpStatus)
        assertEquals(GeminiDirectDefaults.SECONDARY_FALLBACK_MODEL, snap.activeModel)
        assertEquals(GeminiDirectDefaults.AI_ENDPOINT_URL, snap.lastEndpoint)
        assertEquals("reCAPTCHA Enterprise", snap.lastAttestationProvider)

        // 6. Health check EMPTY_RESPONSE must not fabricate HTTP 500
        val emptyProbeService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String = ""
        }
        val emptyHealth = emptyProbeService.checkConnection()
        assertTrue(emptyHealth is GeminiHealthResult.NotReady)
        val emptyNotReady = emptyHealth as GeminiHealthResult.NotReady
        assertEquals(GeminiErrorCode.EMPTY_RESPONSE.code, emptyNotReady.code)
        assertEquals("EMPTY_RESPONSE must not fabricate HTTP 500", 0, emptyNotReady.httpStatus)
    }

    @Test
    fun auditRemediationVerifiesNoThrowableLeaksNoFakeHttpAndFullCorrelation() = runTest {
        val releaseState = AppCheckDiagnosticSnapshot(
            providerName = "reCAPTCHA Enterprise",
            isDebugBuild = false,
            debugTokenFromIntent = false,
            recaptchaKeyPresent = true,
            initialized = true,
            firebaseProjectId = GeminiDirectDefaults.FIREBASE_PROJECT_ID,
            firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
            recaptchaKeyLength = 40,
            recaptchaKeySha256Prefix = "d0b6dcee555e"
        )
        AppCheckDiagnosticState.resetForTest(releaseState)
        ShadowLog.clear()

        // 1. No raw Throwable attached to Log.* and no secret leaks in Logcat messages
        val fakeJwt = "eyJhbGciOiJSUzI1NiIsInR5cCI6IkpXVCJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.secretSig999"
        val fakeApiKey = "AIzaSyAUDITSECRETKEY1234567890ABCDEF"
        val fakeDebugToken = "deadbeef-1234-5678-90ab-cdef12345678"
        val leakyException = IllegalStateException(
            "App Check token rejected key=$fakeApiKey token=$fakeJwt debug_token=$fakeDebugToken",
            RuntimeException("inner debug_token=$fakeDebugToken")
        )
        val mappedLeaky = mapFirebaseAiException(
            e = leakyException,
            appCheckState = releaseState,
            modelName = GeminiDirectDefaults.FALLBACK_MODEL,
            attemptId = "abcd1234",
            requestSource = "Chat Gemini",
            attemptIndex = "1/3",
            durationMs = 55L
        )
        assertEquals("abcd1234", mappedLeaky.attemptId)
        assertEquals("Chat Gemini", mappedLeaky.requestSource)
        assertEquals("1/3", mappedLeaky.attemptIndex)
        assertTrue(ShadowLog.getLogs().isNotEmpty())
        ShadowLog.getLogs().forEach { entry ->
            assertNull("Log entry must never attach raw Throwable (stack trace leak risk): ${entry.msg}", entry.throwable)
            assertFalse("JWT leaked in log: ${entry.msg}", entry.msg.contains(fakeJwt))
            assertFalse("API key leaked in log: ${entry.msg}", entry.msg.contains(fakeApiKey))
            assertFalse("Debug token leaked in log: ${entry.msg}", entry.msg.contains(fakeDebugToken))
        }

        // 2. Client timeouts and keyword-only errors MUST NEVER fabricate HTTP 500/504/4xx
        val timeoutCases = listOf(
            SocketTimeoutException("Read timed out"),
            newRequestTimeout("Request timed out locally")
        )
        timeoutCases.forEach { timeoutErr ->
            val mapped = mapFirebaseAiException(timeoutErr, releaseState, modelName = GeminiDirectDefaults.PRIMARY_MODEL)
            assertEquals(GeminiErrorCode.UPSTREAM_TIMEOUT.code, mapped.code)
            assertEquals("Timeout must never fabricate HTTP 504", 0, mapped.httpStatus)
            assertFalse(mapped.message.contains("HTTP 504"))
            assertTrue(mapped.message.contains("sans code HTTP confirmé"))

            val probeMapped = mapAppCheckProbeFailure(timeoutErr, releaseState)
            assertEquals("Probe timeout must never fabricate HTTP 504", 0, probeMapped.httpStatus)
            assertFalse(probeMapped.message.contains("HTTP 504"))
        }

        val keywordOnlyErrors = listOf(
            "internal server error" to GeminiErrorCode.SERVER_ERROR.code,
            "bad gateway" to GeminiErrorCode.SERVER_ERROR.code,
            "service unavailable" to GeminiErrorCode.SERVER_ERROR.code,
            "unauthenticated caller" to GeminiErrorCode.PERMISSION_DENIED.code,
            "permission_denied by backend" to GeminiErrorCode.PERMISSION_DENIED.code,
            "model not found" to GeminiErrorCode.MODEL_NOT_FOUND.code,
            "invalid argument supplied" to GeminiErrorCode.BAD_REQUEST.code,
            "rate limit reached" to GeminiErrorCode.QUOTA_EXCEEDED.code
        )
        keywordOnlyErrors.forEach { (msg, expectedCode) ->
            val mapped = mapFirebaseAiException(newServerException(msg), releaseState, modelName = GeminiDirectDefaults.FALLBACK_MODEL)
            assertEquals("Error type mismatch for '$msg'", expectedCode, mapped.code)
            assertEquals("Keyword-only '$msg' must never fabricate HTTP status", 0, mapped.httpStatus)
            assertTrue("Message must state unconfirmed status for '$msg': ${mapped.message}", mapped.message.contains("sans code HTTP confirmé"))
        }

        // Confirmed explicit HTTP statuses are preserved accurately
        assertEquals(500, mapFirebaseAiException(newServerException("HTTP 500 internal error"), releaseState).httpStatus)
        assertEquals(503, mapFirebaseAiException(newServerException("HTTP 503 service unavailable"), releaseState).httpStatus)
        assertEquals(403, mapFirebaseAiException(newServerException("""{"error":{"code":403,"message":"denied"}}"""), releaseState).httpStatus)
        assertEquals(401, mapFirebaseAiException(newServerException("Auth failed (401)"), releaseState).httpStatus)

        // 3. Full correlation between retrying_next_model and succeeded_after_retry via ShadowLog
        ShadowLog.clear()
        val retryService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String {
                if (modelName == GeminiDirectDefaults.FALLBACK_MODEL) {
                    throw IllegalStateException("Something unexpected happened.", EOFException("Truncated chunk"))
                }
                return "OK"
            }
        }
        val retryRes = retryService.checkConnection()
        assertTrue(retryRes is GeminiHealthResult.Ready)
        val logsAfterRetry = ShadowLog.getLogs()
        val retryLog = logsAfterRetry.firstOrNull { it.msg.contains("status=retrying_next_model") }
        val successLog = logsAfterRetry.firstOrNull { it.msg.contains("status=succeeded_after_retry") }
        assertTrue("Expected retrying_next_model log", retryLog != null)
        assertTrue("Expected succeeded_after_retry log", successLog != null)
        val attemptIdRegex = Regex("attemptId=([0-9a-f]{8})")
        val retryAttemptId = attemptIdRegex.find(retryLog!!.msg)?.groupValues?.get(1)
        val successAttemptId = attemptIdRegex.find(successLog!!.msg)?.groupValues?.get(1)
        assertTrue(!retryAttemptId.isNullOrBlank())
        assertEquals("retrying_next_model and succeeded_after_retry must share the exact same attemptId", retryAttemptId, successAttemptId)
        assertTrue(retryLog.msg.contains("attemptIndex=1/3"))
        assertTrue(successLog.msg.contains("attemptIndex=2/3"))
        assertTrue(retryLog.msg.contains("httpStatus=none"))
        logsAfterRetry.forEach { entry -> assertNull("No raw Throwable allowed: ${entry.msg}", entry.throwable) }

        // 4. EMPTY_RESPONSE in checkConnection logs failed_final, attemptId, httpStatus=none, throwable==null
        ShadowLog.clear()
        val emptyService = object : YaFatouAiService() {
            override suspend fun probeAppCheckToken(): Result<Unit> = Result.success(Unit)
            override suspend fun pingModel(modelName: String): String = ""
        }
        val emptyRes = emptyService.checkConnection()
        assertTrue(emptyRes is GeminiHealthResult.NotReady)
        assertEquals(0, (emptyRes as GeminiHealthResult.NotReady).httpStatus)
        val emptyLog = ShadowLog.getLogs().firstOrNull { it.msg.contains("errorCode=EMPTY_RESPONSE") }
        assertTrue("Expected EMPTY_RESPONSE structured log", emptyLog != null)
        assertTrue(emptyLog!!.msg.contains("status=failed_final"))
        assertTrue(emptyLog.msg.contains("httpStatus=none"))
        assertTrue(attemptIdRegex.containsMatchIn(emptyLog.msg))
        assertNull(emptyLog.throwable)

        // 5. bitmap == null in recordImageGenerationOutcome logs failed_final, EMPTY_IMAGE, httpStatus=none, throwable==null
        ShadowLog.clear()
        recordImageGenerationOutcome(
            bitmap = null,
            attemptId = "img01234",
            requestSource = "Image IA",
            durationMs = 123L,
            imageModelName = GeminiDirectDefaults.IMAGE_MODEL,
            providerName = "reCAPTCHA Enterprise"
        )
        val imgSnap = GeminiRuntimeState.getSnapshot()
        assertEquals(GeminiErrorCode.EMPTY_IMAGE.code, imgSnap.lastErrorCode)
        assertEquals(0, imgSnap.lastHttpStatus)
        assertEquals("img01234", imgSnap.lastAttemptId)
        assertEquals("Image IA", imgSnap.lastRequestSource)
        assertEquals("1/1", imgSnap.lastAttemptIndex)
        val imgLog = ShadowLog.getLogs().firstOrNull { it.msg.contains("errorCode=EMPTY_IMAGE") }
        assertTrue("Expected EMPTY_IMAGE structured log", imgLog != null)
        assertTrue(imgLog!!.msg.contains("attemptId=img01234"))
        assertTrue(imgLog.msg.contains("status=failed_final"))
        assertTrue(imgLog.msg.contains("httpStatus=none"))
        assertNull(imgLog.throwable)

        // 6. Direct ViewModel timeout & non-GeminiApiException never reuse stale context from previous request
        GeminiRuntimeState.recordSuccess(
            source = "Ancienne requête",
            model = "old-model-xyz",
            attestationProvider = "OldProvider",
            endpoint = "https://old.endpoint.example",
            attemptId = "old00001",
            attemptIndex = "1/1"
        )
        val vm = createViewModel(aiService = YaFatouAiService(), repository = FakeUserDataRepository())
        ShadowLog.clear()
        val timeoutEx = runCatching {
            withTimeout(1L) { kotlinx.coroutines.delay(500L) }
        }.exceptionOrNull()!!
        vm.recordTimeoutError(timeoutEx, "Délai dépassé (Études).", "Études")
        val timeoutSnap = GeminiRuntimeState.getSnapshot()
        assertEquals(GeminiErrorCode.UPSTREAM_TIMEOUT.code, timeoutSnap.lastErrorCode)
        assertEquals("Direct timeout must never fabricate HTTP 504", 0, timeoutSnap.lastHttpStatus)
        assertEquals("Études", timeoutSnap.lastRequestSource)
        assertEquals("vm_timeout", timeoutSnap.lastAttemptIndex)
        assertTrue(!timeoutSnap.lastAttemptId.isNullOrBlank() && timeoutSnap.lastAttemptId != "old00001")
        assertNull("Must not reuse stale model from previous request", timeoutSnap.activeModel)
        assertNull("Must not reuse stale endpoint from previous request", timeoutSnap.lastEndpoint)
        assertEquals("reCAPTCHA Enterprise", timeoutSnap.lastAttestationProvider)
        ShadowLog.getLogs().forEach { entry -> assertNull("No raw Throwable in VM timeout log", entry.throwable) }

        // Non-GeminiApiException in recordAndFormatAiError also never reuses stale context
        GeminiRuntimeState.recordSuccess(
            source = "Ancienne requête",
            model = "stale-model",
            attestationProvider = "OldProvider",
            endpoint = "https://stale.endpoint.example",
            attemptId = "old00002",
            attemptIndex = "1/1"
        )
        ShadowLog.clear()
        vm.recordAndFormatAiError(RuntimeException("boom token=$fakeJwt"), "fallback", "Code")
        val errSnap = GeminiRuntimeState.getSnapshot()
        assertEquals(0, errSnap.lastHttpStatus)
        assertEquals("Code", errSnap.lastRequestSource)
        assertNull("Must not reuse stale model", errSnap.activeModel)
        assertNull("Must not reuse stale endpoint", errSnap.lastEndpoint)
        assertNull("Must not reuse stale attemptId", errSnap.lastAttemptId)
        assertEquals("reCAPTCHA Enterprise", errSnap.lastAttestationProvider)
        ShadowLog.getLogs().forEach { entry ->
            assertNull("No raw Throwable in VM error log", entry.throwable)
            assertFalse("JWT leaked in VM error log", entry.msg.contains(fakeJwt))
        }
    }
}

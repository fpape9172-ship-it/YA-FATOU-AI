package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiRuntimeState
import com.example.core.NetworkMonitor
import com.example.data.IMAGE_QUOTA_EXCEEDED_USER_MESSAGE
import com.example.data.ImageErrorCategory
import com.example.data.ImageQuotaRetryPolicy
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.isAppCheckFailureChain
import com.example.data.mapFirebaseAiException
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.ImageGenUiState
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.SearchHistoryEntry
import com.example.model.StudyMode
import com.example.model.UserProfile
import com.example.ui.screens.ImageGeneratorScreen
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ServerException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ImageQuotaManagementTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    private val releaseAppCheck = AppCheckDiagnosticSnapshot(
        providerName = "reCAPTCHA Enterprise",
        isDebugBuild = false,
        debugTokenFromIntent = false,
        recaptchaKeyPresent = true,
        initialized = true,
        firebaseProjectId = GeminiDirectDefaults.FIREBASE_PROJECT_ID,
        firebaseAppId = "1:37163148679:android:a07182ccbdf8f08fbbdf22",
        recaptchaKeyLength = 40,
        recaptchaKeySha256Prefix = "dfafc1459574"
    )

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        GeminiRuntimeState.resetForTest()
        AppCheckDiagnosticState.resetForTest(releaseAppCheck)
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
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        GeminiRuntimeState.resetForTest()
        AppCheckDiagnosticState.resetForTest()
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

    private class NoOpUserDataRepository : UserDataRepository {
        override val isCloudBacked: Boolean = false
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
        ): Result<String> = Result.success("conv-img-test")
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
        ): Result<String> = Result.success("msg-1")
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
        override suspend fun addSearchHistory(query: String, summary: String, space: AiSpace): Result<String> =
            Result.success("search-1")
        override suspend fun deleteSearchHistory(searchId: String): Result<Unit> = Result.success(Unit)
    }

    @Test
    fun quotaExceededIsNeverClassifiedAsAppCheckAndShowsClearFrenchMessage() {
        val exactBillingQuotaError = newQuotaExceeded(
            "You exceeded your current quota, please check your plan and billing details."
        )
        assertFalse("QuotaExceededException must never trigger App Check chain", isAppCheckFailureChain(exactBillingQuotaError))

        val mapped = mapFirebaseAiException(
            exactBillingQuotaError,
            appCheckState = releaseAppCheck,
            modelName = GeminiDirectDefaults.IMAGE_MODEL
        )
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, mapped.code)

        val decision = ImageQuotaRetryPolicy.classify(
            e = exactBillingQuotaError,
            consecutiveTemporaryFailures = 0,
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.QUOTA_EXCEEDED, decision.category)
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, decision.code)
        assertTrue(decision.isTemporary)
        assertEquals(
            "Le service de génération d’images a atteint sa limite temporaire. Réessayez plus tard.",
            decision.userMessage
        )
        assertFalse(decision.userMessage.contains("App Check", ignoreCase = true))
        assertTrue(decision.retryDelayMs > 0L)

        // Wrapped QuotaExceededException inside a RuntimeException is also safely classified as quota
        val wrapped = RuntimeException("Unexpected wrapper", exactBillingQuotaError)
        assertFalse(isAppCheckFailureChain(wrapped))
        val wrappedDecision = ImageQuotaRetryPolicy.classify(wrapped, jitterFactorProvider = { 0.5 })
        assertEquals(ImageErrorCategory.QUOTA_EXCEEDED, wrappedDecision.category)
        assertEquals(IMAGE_QUOTA_EXCEEDED_USER_MESSAGE, wrappedDecision.userMessage)
    }

    @Test
    fun http429_403_401_500AndAppCheckErrorsAreDistinctlyClassified() {
        // HTTP 429 -> QUOTA_EXCEEDED (temporary, backoff > 0)
        val e429 = ImageQuotaRetryPolicy.classify(
            newServerException("HTTP 429 Too Many Requests"),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.QUOTA_EXCEEDED, e429.category)
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, e429.code)
        assertEquals(429, e429.httpStatus)
        assertTrue(e429.isTemporary)
        assertEquals(IMAGE_QUOTA_EXCEEDED_USER_MESSAGE, e429.userMessage)
        assertTrue(e429.retryDelayMs > 0L)

        // HTTP 403 -> FORBIDDEN_403 (non-temporary, 0ms backoff)
        val e403 = ImageQuotaRetryPolicy.classify(
            newServerException("HTTP 403 PERMISSION_DENIED: Caller does not have permission."),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.FORBIDDEN_403, e403.category)
        assertEquals(GeminiErrorCode.PERMISSION_DENIED.code, e403.code)
        assertEquals(403, e403.httpStatus)
        assertFalse(e403.isTemporary)
        assertEquals(0L, e403.retryDelayMs)
        assertTrue(e403.userMessage.contains("403"))
        assertFalse(e403.userMessage.contains("limite temporaire"))

        // HTTP 401 -> AUTH_401 (non-temporary, 0ms backoff)
        val e401 = ImageQuotaRetryPolicy.classify(
            newServerException("HTTP 401 UNAUTHENTICATED: Missing valid credentials."),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.AUTH_401, e401.category)
        assertEquals(GeminiErrorCode.PERMISSION_DENIED.code, e401.code)
        assertEquals(401, e401.httpStatus)
        assertFalse(e401.isTemporary)
        assertEquals(0L, e401.retryDelayMs)
        assertTrue(e401.userMessage.contains("401"))

        // HTTP 500 -> TRANSIENT_SERVER_OR_NETWORK (temporary, short backoff > 0)
        val e500 = ImageQuotaRetryPolicy.classify(
            newServerException("HTTP 500 Internal server error"),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.TRANSIENT_SERVER_OR_NETWORK, e500.category)
        assertEquals(GeminiErrorCode.SERVER_ERROR.code, e500.code)
        assertEquals(500, e500.httpStatus)
        assertTrue(e500.isTemporary)
        assertTrue(e500.retryDelayMs in 2_000L..5_000L)
        assertTrue(e500.userMessage.contains("500"))

        // Real App Check error -> APP_CHECK (non-temporary, 0ms backoff)
        val eAppCheck = ImageQuotaRetryPolicy.classify(
            newServerException("HTTP 403 Firebase App Check token is invalid."),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.APP_CHECK, eAppCheck.category)
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, eAppCheck.code)
        assertFalse(eAppCheck.isTemporary)
        assertEquals(0L, eAppCheck.retryDelayMs)
        assertTrue(eAppCheck.userMessage.contains("App Check"))
    }

    @Test
    fun exponentialBackoffWithJitterAppliesOnlyToTemporaryErrors() {
        // Attempt 1..3 for QUOTA_EXCEEDED with neutral jitter (0.5 -> 1.0x multiplier)
        val q1 = ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.QUOTA_EXCEEDED, 1) { 0.5 }
        val q2 = ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.QUOTA_EXCEEDED, 2) { 0.5 }
        val q3 = ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.QUOTA_EXCEEDED, 3) { 0.5 }
        assertEquals(15_000L, q1)
        assertEquals(30_000L, q2)
        assertEquals(60_000L, q3)

        // Jitter spreads around exponential base (0.85x .. 1.15x)
        val qMinJitter = ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.QUOTA_EXCEEDED, 1) { 0.0 }
        val qMaxJitter = ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.QUOTA_EXCEEDED, 1) { 0.99 }
        assertTrue("Expected min jitter < max jitter ($qMinJitter vs $qMaxJitter)", qMinJitter < qMaxJitter)

        // Non-temporary errors strictly return 0 ms backoff
        assertEquals(0L, ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.AUTH_401, 1) { 0.5 })
        assertEquals(0L, ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.FORBIDDEN_403, 2) { 0.5 })
        assertEquals(0L, ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.APP_CHECK, 3) { 0.5 })
        assertEquals(0L, ImageQuotaRetryPolicy.computeExponentialBackoffWithJitterMs(ImageErrorCategory.CLIENT_OR_MODEL_ERROR, 1) { 0.5 })
    }

    @Test
    fun imageGenerationNeverAutoRetriesAndEnforcesCooldownWithSafeTelemetry() = runTest {
        ShadowLog.clear()
        var nowMs = 1_000_000L
        var imageCallCount = 0
        var shouldFail = true
        val fakeKey = "AIzaSy" + "Z".repeat(33)
        val secretPrompt = "PROMPT_CONFIDENTIEL_UTILISATEUR_DAKAR_2026"
        val successBitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)

        val fakeService = object : YaFatouAiService() {
            override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
                imageCallCount++
                if (shouldFail) {
                    throw newQuotaExceeded("You exceeded your current quota key=$fakeKey")
                }
                return successBitmap
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = AiWorkspaceViewModel(
            aiService = fakeService,
            webSearchService = WebSearchService(),
            userDataRepository = NoOpUserDataRepository(),
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context),
            clockMs = { nowMs },
            jitterProvider = { 0.5 } // deterministic 15_000 ms cooldown
        )

        // 1. First attempt hits QuotaExceededException -> single call only (no auto-retry)
        vm.generateAiImage(secretPrompt, referenceBitmap = null)
        advanceUntilIdle()
        assertEquals("Billable image call must never auto-retry", 1, imageCallCount)

        val errState = vm.imageGenState.value as ImageGenUiState.Error
        assertEquals(IMAGE_QUOTA_EXCEEDED_USER_MESSAGE, errState.message)
        assertEquals(GeminiErrorCode.QUOTA_EXCEEDED.code, errState.errorCode)
        assertTrue(errState.isQuotaError)
        assertTrue(errState.isTemporary)
        assertEquals(15, errState.retryAfterSeconds)
        assertEquals(nowMs + 15_000L, errState.cooldownUntilMs)

        // 2. Repeated manual attempt within cooldown window is blocked without hitting Gemini
        nowMs += 3_000L
        vm.generateAiImage(secretPrompt, referenceBitmap = null)
        advanceUntilIdle()
        assertEquals("Repeated attempt during cooldown must be blocked locally", 1, imageCallCount)

        val snapDuringCooldown = GeminiRuntimeState.getSnapshot()
        assertEquals(1, snapDuringCooldown.imageAttemptCount)
        assertEquals(1, snapDuringCooldown.imageQuotaExceededCount)
        assertEquals(1, snapDuringCooldown.imageCooldownBlockedCount)
        assertEquals(ImageErrorCategory.QUOTA_EXCEEDED.name, snapDuringCooldown.lastImageErrorCategory)
        assertFalse(
            "Telemetry/error message must never contain user prompt",
            snapDuringCooldown.lastErrorMessage.orEmpty().contains(secretPrompt)
        )
        assertFalse(
            "Telemetry/error message must never contain API key",
            snapDuringCooldown.lastErrorMessage.orEmpty().contains(fakeKey)
        )

        ShadowLog.getLogs().forEach { entry ->
            assertNull("No raw Throwable attached to logs", entry.throwable)
            assertFalse("Prompt must never appear in Logcat", entry.msg.contains(secretPrompt))
            assertFalse("API key must never appear in Logcat", entry.msg.contains(fakeKey))
        }

        // 3. After cooldown expires, a manual retry is allowed and resets backoff on success
        nowMs += 13_000L
        shouldFail = false
        vm.generateAiImage(secretPrompt, referenceBitmap = null)
        advanceUntilIdle()
        assertEquals(2, imageCallCount)
        assertTrue(vm.imageGenState.value is ImageGenUiState.Success)
        assertEquals("SUCCESS", GeminiRuntimeState.getSnapshot().lastImageErrorCategory)
        assertEquals(0L, GeminiRuntimeState.getSnapshot().lastImageCooldownUntilMs)
    }

    @Test
    fun imageGeneratorScreenPreservesPromptAndReferenceImageOnQuotaFailure() {
        val nowMs = 5_000_000L
        val refBmp = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        var screenState by mutableStateOf<ImageGenUiState>(ImageGenUiState.Idle)
        var generateCalls = 0

        composeTestRule.setContent {
            YaFatouAiTheme {
                ImageGeneratorScreen(
                    imageState = screenState,
                    onGenerate = { _, _ -> generateCalls++ },
                    onBack = {},
                    initialReferenceBitmap = refBmp,
                    clockMs = { nowMs }
                )
            }
        }

        val typedPrompt = "Mosquée de Touba au crépuscule"
        composeTestRule.onNodeWithTag("image_prompt_input").performTextInput(typedPrompt)
        composeTestRule.waitForIdle()

        // Simulate loading then quota failure
        screenState = ImageGenUiState.Loading
        composeTestRule.waitForIdle()
        screenState = ImageGenUiState.Error(
            message = IMAGE_QUOTA_EXCEEDED_USER_MESSAGE,
            errorCode = GeminiErrorCode.QUOTA_EXCEEDED.code,
            httpStatus = 429,
            isQuotaError = true,
            isTemporary = true,
            retryAfterSeconds = 15,
            cooldownUntilMs = nowMs + 15_000L
        )
        composeTestRule.waitForIdle()

        // Prompt and selected reference image remain intact and visible
        composeTestRule.onNodeWithText(typedPrompt, substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_reference_preview").assertIsDisplayed()

        // Clear French quota message & cooldown indicator shown; generate button disabled during cooldown
        composeTestRule.onNodeWithTag("image_error_message")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithText(IMAGE_QUOTA_EXCEEDED_USER_MESSAGE).assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_cooldown_hint")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("generate_image_button").assertIsNotEnabled()
        assertEquals("No automatic generation call should occur on error", 0, generateCalls)
    }

    @Test
    fun chatAndStudiesAreUnaffectedWhenStudioImagesHitsQuotaCooldown() = runTest {
        val nowMs = 2_000_000L
        val fakeService = object : YaFatouAiService() {
            override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
                throw newQuotaExceeded("You exceeded your current quota, please check your plan and billing details.")
            }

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
                val reply = "Réponse Chat normale."
                onStreamChunk(reply)
                return reply
            }

            override suspend fun streamSinglePrompt(
                promptText: String,
                attachment: MediaAttachment?,
                reasoningMode: ReasoningMode,
                onStreamChunk: (String) -> Unit
            ): String {
                val reply = "Cours Études normal."
                onStreamChunk(reply)
                return reply
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = AiWorkspaceViewModel(
            aiService = fakeService,
            webSearchService = WebSearchService(),
            userDataRepository = NoOpUserDataRepository(),
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context),
            clockMs = { nowMs },
            jitterProvider = { 0.5 }
        )

        // Put Studio Images into quota cooldown
        vm.generateAiImage("Une voiture solaire")
        advanceUntilIdle()
        assertTrue(vm.imageGenState.value is ImageGenUiState.Error)
        assertTrue((vm.imageGenState.value as ImageGenUiState.Error).cooldownUntilMs > nowMs)

        // Chat & Études must remain completely unaffected
        vm.sendChatTurn(null, emptyList(), "Bonjour YA FATOU", null, false, false, "fr", ReasoningMode.FAST, {})
        vm.runStudyRequest("Théorème de Pythagore", "Mathématiques", SchoolLevel.COLLEGE, StudyMode.SUMMARY, "fr", false)
        advanceUntilIdle()

        assertTrue(vm.chatStreamState.value is AiStreamState.Success)
        assertEquals("Réponse Chat normale.", (vm.chatStreamState.value as AiStreamState.Success).text)
        assertTrue(vm.studyState.value is AiStreamState.Success)
        assertEquals("Cours Études normal.", (vm.studyState.value as AiStreamState.Success).text)
    }
}

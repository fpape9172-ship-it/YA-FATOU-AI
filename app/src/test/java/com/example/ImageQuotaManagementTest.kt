package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppCheckDiagnosticSnapshot
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiRuntimeState
import com.example.core.NetworkMonitor
import com.example.core.rememberCameraPhotoLauncher
import com.example.data.AttachmentProcessor
import com.example.data.IMAGE_QUOTA_EXCEEDED_USER_MESSAGE
import com.example.data.ImageErrorCategory
import com.example.data.ImageQuotaRetryPolicy
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.executeImageCallWithBoundedRetry
import com.example.data.extractImageGenerationResultFromParts
import com.example.data.isAppCheckFailureChain
import com.example.data.mapFirebaseAiException
import com.example.data.parseServerRetryAfterMs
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
import com.google.firebase.ai.type.ImagePart
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.TextPart
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Assert.assertNotNull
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
import java.io.ByteArrayOutputStream
import java.net.UnknownHostException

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

    @Test
    fun serverRetryAfterAndGoogleRetryDelayHeadersAreHonoredWhenPresent() {
        val decisionHeader = ImageQuotaRetryPolicy.classify(
            e = newServerException("HTTP 429 Too Many Requests. Retry-After: 45"),
            consecutiveTemporaryFailures = 0,
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(ImageErrorCategory.QUOTA_EXCEEDED, decisionHeader.category)
        assertEquals(45_000L, decisionHeader.serverRetryAfterMs)
        assertEquals(45_000L, decisionHeader.retryDelayMs)
        assertFalse(decisionHeader.canRetryImmediately)

        val decisionRpc = ImageQuotaRetryPolicy.classify(
            e = newQuotaExceeded("""Quota exceeded {"retryDelay": "38s"}"""),
            consecutiveTemporaryFailures = 1,
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertEquals(38_000L, decisionRpc.serverRetryAfterMs)
        assertEquals(38_000L, decisionRpc.retryDelayMs)

        val decisionFractional = parseServerRetryAfterMs("Please retry in 22.5s.")
        assertEquals(22_500L, decisionFractional)

        // Billing/plan quota message adds clear detailHint explaining Blaze/plan cause without exposing keys
        val billingDecision = ImageQuotaRetryPolicy.classify(
            e = newQuotaExceeded("You exceeded your current quota, please check your plan and billing details."),
            appCheckState = releaseAppCheck,
            jitterFactorProvider = { 0.5 }
        )
        assertTrue(billingDecision.detailHint.orEmpty().contains("Blaze", ignoreCase = true))
        assertFalse(billingDecision.canRetryImmediately)
    }

    @Test
    fun networkTimeoutAndEmptyImageErrorsDoNotLockOutGenerateButton() = runTest {
        var nowMs = 3_000_000L
        var calls = 0
        var mode = "network"
        val okBmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        val fakeService = object : YaFatouAiService() {
            override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
                calls++
                return when (mode) {
                    "network" -> throw UnknownHostException("Unable to resolve host")
                    "timeout" -> withTimeout(1L) { kotlinx.coroutines.delay(500L); okBmp }
                    "text_only" -> throw GeminiApiException(
                        code = GeminiErrorCode.EMPTY_IMAGE.code,
                        httpStatus = 0,
                        message = "Le modèle a répondu uniquement par du texte sans image : « Précisez la scène ». Précisez votre description visuelle."
                    )
                    else -> okBmp
                }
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

        // 1. Network drop -> 0 ms cooldown, user can retry immediately
        vm.generateAiImage("Paysage de Saint-Louis")
        advanceUntilIdle()
        val netErr = vm.imageGenState.value as ImageGenUiState.Error
        assertEquals(GeminiErrorCode.NETWORK_ERROR.code, netErr.errorCode)
        assertEquals(0L, netErr.cooldownUntilMs)
        assertEquals(0, netErr.retryAfterSeconds)
        assertTrue(netErr.canRetryImmediately)

        // 2. Timeout -> immediate retry allowed (nowMs unchanged)
        mode = "timeout"
        vm.generateAiImage("Paysage de Saint-Louis")
        advanceUntilIdle()
        assertEquals(2, calls)
        val timeoutErr = vm.imageGenState.value as ImageGenUiState.Error
        assertEquals(GeminiErrorCode.UPSTREAM_TIMEOUT.code, timeoutErr.errorCode)
        assertEquals(0L, timeoutErr.cooldownUntilMs)
        assertTrue(timeoutErr.canRetryImmediately)

        // 3. Text-only / empty image -> keeps clear message, 0 ms cooldown
        mode = "text_only"
        vm.generateAiImage("Paysage de Saint-Louis")
        advanceUntilIdle()
        assertEquals(3, calls)
        val emptyErr = vm.imageGenState.value as ImageGenUiState.Error
        assertEquals(GeminiErrorCode.EMPTY_IMAGE.code, emptyErr.errorCode)
        assertTrue(emptyErr.message.contains("sans image"))
        assertEquals(0L, emptyErr.cooldownUntilMs)
        assertTrue(emptyErr.canRetryImmediately)

        // 4. Immediate retry succeeds
        mode = "ok"
        vm.generateAiImage("Paysage de Saint-Louis")
        advanceUntilIdle()
        assertEquals(4, calls)
        assertTrue(vm.imageGenState.value is ImageGenUiState.Success)
    }

    @Test
    fun bounded5xxRetryRetriesOnceAndNeverAutoRetriesQuotaOrAuth() = runTest {
        var calls503 = 0
        val recordedDelays = mutableListOf<Long>()
        val recovered = executeImageCallWithBoundedRetry(
            maxRetries = 1,
            delayFn = { recordedDelays += it }
        ) {
            calls503++
            if (calls503 == 1) throw newServerException("HTTP 503 Service Unavailable")
            "image-ok"
        }
        assertEquals("image-ok", recovered)
        assertEquals(2, calls503)
        assertEquals(1, recordedDelays.size)
        assertTrue(recordedDelays.first() in 500L..5_000L)

        // Persistent 503 stops cleanly after maxRetries=1 (2 total calls, no infinite loop)
        var persistent503Calls = 0
        val err503 = runCatching {
            executeImageCallWithBoundedRetry(maxRetries = 1, delayFn = {}) {
                persistent503Calls++
                throw newServerException("HTTP 500 Internal Server Error")
            }
        }.exceptionOrNull()
        assertNotNull(err503)
        assertEquals(2, persistent503Calls)

        // QuotaExceededException, HTTP 429, HTTP 401, HTTP 403, App Check NEVER auto-retry
        listOf<Exception>(
            newQuotaExceeded("Quota exceeded"),
            newServerException("HTTP 429 Too Many Requests"),
            newServerException("HTTP 401 UNAUTHENTICATED"),
            newServerException("HTTP 403 PERMISSION_DENIED"),
            newServerException("HTTP 403 Firebase App Check token is invalid.")
        ).forEach { nonRetryable ->
            var attempts = 0
            runCatching {
                executeImageCallWithBoundedRetry(maxRetries = 1, delayFn = {}) {
                    attempts++
                    throw nonRetryable
                }
            }
            assertEquals("Must never auto-retry ${nonRetryable.message}", 1, attempts)
        }
    }

    @Test
    fun textToImageAndImageToImageTransmitReferenceAndHandleDoubleClicks() = runTest {
        val gate = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<String, Bitmap?>>()
        val outBmp = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        val fakeService = object : YaFatouAiService() {
            override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? {
                calls += prompt to referenceBitmap
                gate.await()
                return outBmp
            }
        }
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = AiWorkspaceViewModel(
            aiService = fakeService,
            webSearchService = WebSearchService(),
            userDataRepository = NoOpUserDataRepository(),
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context)
        )

        // Rapid double-click while in flight -> strictly 1 call dispatched
        val refBmp = Bitmap.createBitmap(6, 6, Bitmap.Config.ARGB_8888)
        vm.generateAiImage("Transformer en peinture nocturne", refBmp)
        vm.generateAiImage("Transformer en peinture nocturne", refBmp)
        assertEquals(ImageGenUiState.Loading, vm.imageGenState.value)
        testDispatcher.scheduler.runCurrent()
        assertEquals(ImageGenUiState.Loading, vm.imageGenState.value)

        gate.complete(Unit)
        advanceUntilIdle()

        assertEquals(1, calls.size)
        assertEquals(refBmp, calls.first().second)
        val success = vm.imageGenState.value as ImageGenUiState.Success
        assertEquals(outBmp, success.bitmap)
    }

    @Test
    fun studioScreenAutoReenablesButtonAfterCooldownAndPreservesDraftState() {
        var fakeNow = 10_000_000L
        var generatedCount = 0
        var screenState by mutableStateOf<ImageGenUiState>(
            ImageGenUiState.Error(
                message = IMAGE_QUOTA_EXCEEDED_USER_MESSAGE,
                errorCode = GeminiErrorCode.QUOTA_EXCEEDED.code,
                httpStatus = 429,
                isQuotaError = true,
                isTemporary = true,
                retryAfterSeconds = 2,
                cooldownUntilMs = fakeNow + 2_000L,
                canRetryImmediately = false
            )
        )

        composeTestRule.setContent {
            YaFatouAiTheme {
                ImageGeneratorScreen(
                    imageState = screenState,
                    onGenerate = { _, _ -> generatedCount++ },
                    onBack = {},
                    initialPrompt = "Architecture émeraude Dakar",
                    initialStyle = "Architecture Cyber",
                    clockMs = { fakeNow }
                )
            }
        }

        composeTestRule.onNodeWithText("Architecture émeraude Dakar", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithTag("generate_image_button").assertIsNotEnabled()

        // Advance time past cooldown expiration and trigger ticker wakeup
        fakeNow += 2_500L
        composeTestRule.mainClock.advanceTimeBy(1_500L)
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("generate_image_button")
            .performScrollTo()
            .assertIsEnabled()
            .performClick()
        assertEquals(1, generatedCount)
    }

    @Test
    fun galleryImportClearAndStatePersistenceInViewModelWorkCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val vm = AiWorkspaceViewModel(
            aiService = object : YaFatouAiService() {},
            webSearchService = WebSearchService(),
            userDataRepository = NoOpUserDataRepository(),
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context)
        )
        val refBmp = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        vm.updateImageDraftPrompt("Coucher de soleil sur Gorée")
        vm.updateImageDraftStyle("Photoréaliste 8K")
        vm.updateImageDraftReferenceBitmap(refBmp)

        var clearedInVm = false
        var activeBmp by mutableStateOf<Bitmap?>(vm.imageDraftReferenceBitmap.value)

        composeTestRule.setContent {
            YaFatouAiTheme {
                ImageGeneratorScreen(
                    imageState = ImageGenUiState.Idle,
                    onGenerate = { _, _ -> },
                    onBack = {},
                    initialReferenceBitmap = activeBmp,
                    onReferenceBitmapChanged = {
                        vm.updateImageDraftReferenceBitmap(it)
                        activeBmp = it
                        if (it == null) clearedInVm = true
                    },
                    initialPrompt = vm.imageDraftPrompt.value,
                    onPromptChanged = { vm.updateImageDraftPrompt(it) },
                    initialStyle = vm.imageDraftStyle.value,
                    onStyleChanged = { vm.updateImageDraftStyle(it) }
                )
            }
        }

        // Restored prompt & reference image displayed + "Changer" & "Retoucher avec YA FATOU AI"
        composeTestRule.onNodeWithText("Coucher de soleil sur Gorée").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_reference_preview").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Changer").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Retoucher avec YA FATOU AI").performScrollTo().assertIsDisplayed()

        // Clear reference image -> returns to "Galerie" and "Générer l'image"
        composeTestRule.onNodeWithTag("image_clear_reference_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(clearedInVm)
        assertNull(vm.imageDraftReferenceBitmap.value)
        composeTestRule.onNodeWithText("Galerie").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Générer l'image").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun inMemoryImageDecodingSupportsJpegPngWebpAndDownscalesLargeBitmaps() {
        // Test PNG, JPEG, WebP decoding via AttachmentProcessor without temp files
        val src = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.argb(200, 16, 185, 129))
        }
        val formats = buildList {
            add(Bitmap.CompressFormat.PNG)
            add(Bitmap.CompressFormat.JPEG)
            @Suppress("DEPRECATION")
            val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                Bitmap.CompressFormat.WEBP
            }
            add(webpFmt)
        }
        formats.forEach { fmt ->
            val baos = ByteArrayOutputStream()
            assertTrue(src.compress(fmt, 90, baos))
            val decoded = AttachmentProcessor.decodeSampledOrientedBitmap(baos.toByteArray(), maxEdgePx = 1600)
            assertNotNull("Expected format $fmt to decode cleanly", decoded)
            assertEquals(120, decoded!!.width)
            assertEquals(80, decoded.height)
        }

        // Oversized bitmap downscales cleanly in memory <= 1600 px while preserving aspect ratio
        val oversized = Bitmap.createBitmap(3200, 1600, Bitmap.Config.ARGB_8888)
        val downscaled = AttachmentProcessor.downscaleBitmapInMemory(oversized, maxEdgePx = 1600)
        assertEquals(1600, downscaled.width)
        assertEquals(800, downscaled.height)

        // Empty payload safely returns null without throwing
        assertNull(AttachmentProcessor.decodeSampledOrientedBitmap(byteArrayOf(), maxEdgePx = 1600))
    }

    @Test
    fun extractImageResultHandlesImagePartAndTextOnlyResponsesAndEnforcesImageModel() {
        val generatedBmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

        // ImagePart + TextPart
        val mixed = extractImageGenerationResultFromParts(
            listOf(TextPart("Image prête."), ImagePart(generatedBmp))
        )
        assertEquals(generatedBmp, mixed.bitmap)
        assertEquals("Image prête.", mixed.companionText)

        // Text-only without ImagePart -> bitmap null + clear companion text preserved
        val textOnly = extractImageGenerationResultFromParts(
            listOf(TextPart("Veuillez préciser le décor."))
        )
        assertNull(textOnly.bitmap)
        assertEquals("Veuillez préciser le décor.", textOnly.companionText)

        // Dedicated image model only (never silent text-model fallback)
        assertEquals("gemini-nano-banana-2.1", GeminiDirectDefaults.IMAGE_MODEL)
    }

    @Test
    fun cameraDenialAndAndroid7To16ManifestPermissionsAreCompliant() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val app = context as android.app.Application
        Shadows.shadowOf(app).denyPermissions(Manifest.permission.CAMERA)

        var cameraError: String? = null
        var launcher: (() -> Unit)? = null
        composeTestRule.setContent {
            launcher = rememberCameraPhotoLauncher(
                context = context,
                onPhotoCaptured = {},
                onError = { cameraError = it }
            )
        }
        // Triggering launcher with CAMERA denied safely requests permission without crashing
        composeTestRule.runOnIdle {
            launcher?.invoke()
        }
        assertNull("Permission launcher request does not throw", cameraError)

        // Android 7-16 manifest must NOT request legacy/broad external storage or media permissions
        @Suppress("DEPRECATION")
        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val declared = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertFalse(declared.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertFalse(declared.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
        assertFalse(declared.contains("android.permission.READ_MEDIA_IMAGES"))
        assertFalse(declared.contains("android.permission.READ_MEDIA_VIDEO"))
        assertFalse(declared.contains("android.permission.READ_MEDIA_AUDIO"))
        assertTrue(declared.contains(Manifest.permission.CAMERA))
        assertTrue(declared.contains(Manifest.permission.INTERNET))
    }
}

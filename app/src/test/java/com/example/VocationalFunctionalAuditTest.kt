package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.GeminiApiException
import com.example.core.GeminiErrorCode
import com.example.core.GeminiRuntimeState
import com.example.core.NetworkMonitor
import com.example.core.VocationalProgressStore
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
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import com.example.ui.screens.VocationalTrainingScreen
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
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
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class VocationalFunctionalAuditTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        GeminiRuntimeState.resetForTest()
        val context = ApplicationProvider.getApplicationContext<Context>()
        setNetworkOnline(context, online = true)
    }

    @After
    fun tearDown() {
        GeminiRuntimeState.resetForTest()
    }

    private fun setNetworkOnline(context: Context, online: Boolean) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        if (online) {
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
        } else {
            shadowCm.setActiveNetworkInfo(null)
            shadowCm.setDefaultNetworkActive(false)
            cm.activeNetwork?.let { shadowCm.setNetworkCapabilities(it, null) }
        }
    }

    private class RecordingRepository : UserDataRepository {
        override val isCloudBacked: Boolean = false
        val savedSearchHistory = mutableListOf<Triple<String, String, AiSpace>>()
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
        ): Result<String> = Result.success("c-1")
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
        ): Result<String> = Result.success("m-1")
        override suspend fun deleteConversation(conversationId: String): Result<Unit> = Result.success(Unit)
        override fun observeFavorites(): Flow<List<FavoriteItem>> = flowOf(emptyList())
        override suspend fun addFavorite(
            title: String,
            content: String,
            space: AiSpace,
            tags: List<String>
        ): Result<String> = Result.success("f-1")
        override suspend fun deleteFavorite(favoriteId: String): Result<Unit> = Result.success(Unit)
        override fun observeSearchHistory(): Flow<List<SearchHistoryEntry>> = flowOf(emptyList())
        override suspend fun addSearchHistory(query: String, summary: String, space: AiSpace): Result<String> {
            savedSearchHistory += Triple(query, summary, space)
            return Result.success("s-${savedSearchHistory.size}")
        }
        override suspend fun deleteSearchHistory(searchId: String): Result<Unit> = Result.success(Unit)
    }

    private class StubAiService(
        private val onPrompt: suspend (String, ReasoningMode, (String) -> Unit) -> String
    ) : YaFatouAiService() {
        val capturedPrompts = mutableListOf<Pair<String, ReasoningMode>>()
        override suspend fun streamSinglePrompt(
            promptText: String,
            attachment: MediaAttachment?,
            reasoningMode: ReasoningMode,
            onStreamChunk: (String) -> Unit
        ): String {
            capturedPrompts += promptText to reasoningMode
            return onPrompt(promptText, reasoningMode, onStreamChunk)
        }
        override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? = null
    }

    @Test
    fun endToEndNavigationFromToolsTabOpensFormationProfessionnelleWithBtDefault() {
        composeTestRule.setContent {
            YaFatouRootApp()
        }
        composeTestRule.waitForIdle()

        // Navigate to Studios tab -> Formation Professionnelle card
        composeTestRule.onNodeWithTag("nav_tools").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tool_card_pro_training").assertIsDisplayed()
        composeTestRule.onNodeWithText("Formation Professionnelle").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tool_card_pro_training").performClick()
        composeTestRule.waitForIdle()

        // Verify Formation Professionnelle screen opened with BT selected by default
        composeTestRule.onNodeWithTag("pro_level_bt").assertIsSelected()
        composeTestRule.onNodeWithText("BT (Brevet de Technicien) · 10 spécialités techniques officielles disponibles.")
            .assertIsDisplayed()

        // Verify all 10 BT specialty chips exist under BT
        val btTags = listOf(
            "pro_domain_electronique",
            "pro_domain_electrotechnique",
            "pro_domain_informatique_ia",
            "pro_domain_automatisme_robotique",
            "pro_domain_mecanique_auto",
            "pro_domain_genie_civil",
            "pro_domain_maintenance_industrielle",
            "pro_domain_reseaux_telecom",
            "pro_domain_froid_climatisation",
            "pro_domain_comptabilite_gestion"
        )
        btTags.forEach { tag ->
            composeTestRule.onNodeWithTag(tag).assertExists()
        }

        // Back button returns cleanly to Studios
        composeTestRule.onNodeWithTag("pro_back_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tool_card_pro_training").assertIsDisplayed()
    }

    @Test
    fun switchingFromNonBtDomainBackToBtSnapsToValidBtSpecialty() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                VocationalTrainingScreen(
                    vocationalState = AiStreamState.Idle,
                    progress = VocationalProgressSnapshot(),
                    isSpeaking = false,
                    onRunTraining = { _, _, _, _, _ -> },
                    onToggleCompleted = { _, _, _ -> },
                    onResetProgress = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Switch to BTS -> select Fibre optique (non-BT)
        composeTestRule.onNodeWithTag("pro_level_bts").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_domain_fibre_optique").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_domain_fibre_optique").assertIsSelected()

        // Switch back to BT -> Fibre optique disappears and Électronique (first BT specialty) is auto-selected
        composeTestRule.onNodeWithTag("pro_level_bt").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_domain_fibre_optique").assertDoesNotExist()
        composeTestRule.onNodeWithTag("pro_domain_electronique").assertIsSelected()
    }

    @Test
    fun viewModelRunsCoursExercicesSimulationsAndSurfacesAppCheckErrorsHonestly() = runTest(testDispatcher) {
        Dispatchers.setMain(testDispatcher)
        try {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val repo = RecordingRepository()
            var shouldFailAppCheck = false

            val aiService = StubAiService { prompt, _, onChunk ->
                if (shouldFailAppCheck) {
                    throw GeminiApiException(
                        code = GeminiErrorCode.APP_CHECK_ERROR.code,
                        httpStatus = 403,
                        message = "Vérification Firebase App Check refusée (HTTP 403)."
                    )
                }
                val chunk = "Contenu généré pour test (${prompt.lineSequence().firstOrNull().orEmpty()})"
                onChunk(chunk)
                chunk
            }

            val vm = AiWorkspaceViewModel(
                aiService = aiService,
                webSearchService = WebSearchService(),
                userDataRepository = repo,
                voiceManager = VoiceAssistantManager(context),
                networkMonitor = NetworkMonitor(context)
            )

            val completedCalls = mutableListOf<String>()

            // 1. Cours complet BT Électronique
            vm.runVocationalTraining(
                domain = VocationalDomain.ELECTRONIQUE,
                level = VocationalLevel.BT,
                activity = VocationalActivity.COURS,
                framework = VocationalFramework.SENEGAL,
                topic = "Pont redresseur",
                language = "Français",
                autoReadAloud = false,
                onCompleted = { completedCalls += "COURS" }
            )
            advanceUntilIdle()
            assertTrue(vm.vocationalState.value is AiStreamState.Success)
            assertTrue(aiService.capturedPrompts.last().first.contains("Brevet de Technicien"))
            assertTrue(aiService.capturedPrompts.last().first.contains("Cours complet"))
            assertEquals(AiSpace.PRO_TRAINING, repo.savedSearchHistory.last().third)

            // 2. Exercices corrigés BT Électrotechnique
            vm.runVocationalTraining(
                domain = VocationalDomain.ELECTROTECHNIQUE,
                level = VocationalLevel.BT,
                activity = VocationalActivity.EXERCICES_CORRIGES,
                framework = VocationalFramework.SENEGAL,
                topic = "Moteur asynchrone triphasé",
                language = "Français",
                autoReadAloud = false,
                onCompleted = { completedCalls += "EXERCICES" }
            )
            advanceUntilIdle()
            assertTrue(vm.vocationalState.value is AiStreamState.Success)
            assertTrue(aiService.capturedPrompts.last().first.contains("3 exercices progressifs"))

            // 3. TP virtuel & simulation BT Froid & climatisation
            vm.runVocationalTraining(
                domain = VocationalDomain.FROID_CLIMATISATION,
                level = VocationalLevel.BT,
                activity = VocationalActivity.TP_SIMULATION,
                framework = VocationalFramework.INTERNATIONAL,
                topic = "Cycle frigorifique",
                language = "Français",
                autoReadAloud = false,
                onCompleted = { completedCalls += "TP_SIMULATION" }
            )
            advanceUntilIdle()
            assertTrue(vm.vocationalState.value is AiStreamState.Success)
            assertTrue(aiService.capturedPrompts.last().first.contains("Consignes de sécurité et EPI"))
            assertEquals(listOf("COURS", "EXERCICES", "TP_SIMULATION"), completedCalls)
            assertEquals(3, repo.savedSearchHistory.size)

            // 4. App Check HTTP 403 error must NOT be hidden and must NOT mark activity completed
            shouldFailAppCheck = true
            vm.runVocationalTraining(
                domain = VocationalDomain.AUTOMATISME_ROBOTIQUE,
                level = VocationalLevel.BT,
                activity = VocationalActivity.COURS,
                framework = VocationalFramework.SENEGAL,
                topic = "Grafcet",
                language = "Français",
                autoReadAloud = false,
                onCompleted = { completedCalls += "SHOULD_NOT_RUN" }
            )
            advanceUntilIdle()
            val errState = vm.vocationalState.value
            assertTrue("Expected AiStreamState.Error on HTTP 403", errState is AiStreamState.Error)
            assertTrue((errState as AiStreamState.Error).message.contains("APP_CHECK_ERROR"))
            assertEquals(listOf("COURS", "EXERCICES", "TP_SIMULATION"), completedCalls)
            assertEquals(403, GeminiRuntimeState.getSnapshot().lastHttpStatus)
            assertEquals(false, GeminiRuntimeState.getSnapshot().apiReachable)

            // 5. Offline guard
            setNetworkOnline(context, online = false)
            vm.runVocationalTraining(
                domain = VocationalDomain.ELECTRONIQUE,
                level = VocationalLevel.BT,
                activity = VocationalActivity.COURS,
                framework = VocationalFramework.SENEGAL,
                topic = "Test hors ligne",
                language = "Français",
                autoReadAloud = false,
                onCompleted = { completedCalls += "OFFLINE_SHOULD_NOT_RUN" }
            )
            advanceUntilIdle()
            assertTrue((vm.vocationalState.value as AiStreamState.Error).message.contains("Internet"))
            assertEquals(3, completedCalls.size)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun localDataStoreProgressPersistsAcrossStoreInstancesAndResetsCleanly() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val writer = VocationalProgressStore(context)
        writer.resetProgress()

        writer.markActivityCompleted(
            VocationalDomain.ELECTRONIQUE,
            VocationalLevel.BT,
            VocationalActivity.COURS
        )
        writer.markActivityCompleted(
            VocationalDomain.FROID_CLIMATISATION,
            VocationalLevel.BT,
            VocationalActivity.TP_SIMULATION
        )

        // Read back through a brand-new store instance
        val reader = VocationalProgressStore(context)
        val snap = reader.progressFlow.first()
        assertEquals(2, snap.totalCompleted)
        assertTrue(snap.isCompleted(VocationalDomain.ELECTRONIQUE, VocationalLevel.BT, VocationalActivity.COURS))
        assertTrue(snap.isCompleted(VocationalDomain.FROID_CLIMATISATION, VocationalLevel.BT, VocationalActivity.TP_SIMULATION))
        assertEquals(VocationalDomain.FROID_CLIMATISATION.name, snap.lastDomainName)
        assertEquals(VocationalLevel.BT.name, snap.lastLevelName)
        assertTrue(snap.lastUpdatedAtMs > 0L)

        // Toggle removes completed item
        writer.toggleActivityCompleted(
            VocationalDomain.ELECTRONIQUE,
            VocationalLevel.BT,
            VocationalActivity.COURS
        )
        val afterToggle = reader.progressFlow.first()
        assertEquals(1, afterToggle.totalCompleted)
        assertFalse(afterToggle.isCompleted(VocationalDomain.ELECTRONIQUE, VocationalLevel.BT, VocationalActivity.COURS))

        // Reset wipes everything
        writer.resetProgress()
        val afterReset = reader.progressFlow.first()
        assertEquals(0, afterReset.totalCompleted)
        assertNull(afterReset.lastDomainName)
        assertNull(afterReset.lastLevelName)
    }

    @Test
    fun compactPhoneLayoutMeetsTouchTargetsAndDisplaysAppCheckErrorAndResetDialog() {
        var resetCalled = false
        composeTestRule.setContent {
            YaFatouAiTheme {
                VocationalTrainingScreen(
                    vocationalState = AiStreamState.Error("Vérification Firebase App Check refusée (HTTP 403) [APP_CHECK_ERROR]"),
                    progress = VocationalProgressSnapshot(
                        completedKeys = setOf(
                            VocationalProgressSnapshot.progressKey(
                                VocationalDomain.ELECTRONIQUE,
                                VocationalLevel.BT,
                                VocationalActivity.COURS
                            )
                        )
                    ),
                    isSpeaking = false,
                    onRunTraining = { _, _, _, _, _ -> },
                    onToggleCompleted = { _, _, _ -> },
                    onResetProgress = { resetCalled = true },
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // Touch target >= 48dp on key phone controls (M3 IconButton renders 40dp visual with 48dp touch bounds)
        val backTouchBounds = composeTestRule.onNodeWithTag("pro_back_button")
            .fetchSemanticsNode().touchBoundsInRoot
        with(composeTestRule.density) {
            assertTrue("Back button touch width should be >= 48dp (got ${backTouchBounds.width.toDp()})", backTouchBounds.width.toDp() >= 47.5.dp)
            assertTrue("Back button touch height should be >= 48dp (got ${backTouchBounds.height.toDp()})", backTouchBounds.height.toDp() >= 47.5.dp)
        }
        composeTestRule.onNodeWithTag("pro_submit_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .assertIsDisplayed()

        // App Check error banner is displayed visibly (never hidden)
        composeTestRule.onNodeWithText("APP_CHECK_ERROR", substring = true)
            .performScrollTo()
            .assertIsDisplayed()

        // Progress tab reset dialog works on compact phone
        composeTestRule.onNodeWithTag("tab_pro_progress").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_reset_progress_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Réinitialiser la progression ?").assertIsDisplayed()
        composeTestRule.onNodeWithText("Réinitialiser").performClick()
        composeTestRule.waitForIdle()
        assertTrue(resetCalled)
    }
}

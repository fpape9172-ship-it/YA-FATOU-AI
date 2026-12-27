package com.example

import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.NetworkMonitor
import com.example.data.SchematicIntentDetector
import com.example.data.SchematicIntentResult
import com.example.data.SchematicMessageCodec
import com.example.data.TechnicalSymbolCatalog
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
import com.example.model.SchematicType
import com.example.model.SearchHistoryEntry
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.ui.screens.ChatScreen
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class ChatSchematicIntegrationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private class FakeRepository : UserDataRepository {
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
        ): Result<String> = Result.success("conv-schematic-1")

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
        ): Result<String> {
            savedMessages += role to content
            return Result.success("msg-${savedMessages.size}")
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
        ): Result<String> = Result.success("search-1")

        override suspend fun deleteSearchHistory(searchId: String): Result<Unit> = Result.success(Unit)
    }

    private class FailIfCalledAiService : YaFatouAiService() {
        var chatCalls = 0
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
            chatCalls++
            throw AssertionError("Gemini ne doit pas être appelé pour un schéma local normalisé")
        }

        override suspend fun streamSinglePrompt(
            promptText: String,
            attachment: MediaAttachment?,
            reasoningMode: ReasoningMode,
            onStreamChunk: (String) -> Unit
        ): String {
            throw AssertionError("streamSinglePrompt ne doit pas être appelé")
        }

        override suspend fun generateImage(prompt: String, referenceBitmap: Bitmap?): Bitmap? = null
    }

    @Test
    fun intentDetectorMatchesExplicitTypesAndClarifiesOnlyWhenAmbiguous() {
        val expectedMatches = listOf(
            "schéma développé" to SchematicType.DEVELOPED_ELEC,
            "Montre un schéma électrique développé" to SchematicType.DEVELOPED_ELEC,
            "schéma électrique" to SchematicType.ARCHITECTURAL_ELEC,
            "schéma électrotechnique architectural" to SchematicType.ARCHITECTURAL_ELEC,
            "schéma architectural" to SchematicType.ARCHITECTURAL,
            "schéma électronique" to SchematicType.ELECTRONIC,
            "schéma de puissance et de commande" to SchematicType.POWER_AND_CONTROL,
            "schéma mécanique" to SchematicType.MECHANICAL_HYDRAULIC,
            "schéma hydraulique" to SchematicType.MECHANICAL_HYDRAULIC,
            "cycle frigorifique" to SchematicType.DETAILED_PLAN,
            "Montre un plan technique détaillé et annoté" to SchematicType.DETAILED_PLAN
        )

        expectedMatches.forEach { (query, expectedType) ->
            val result = SchematicIntentDetector.detect(query)
            assertTrue(
                "Attendu Matched($expectedType) pour '$query', reçu $result",
                result is SchematicIntentResult.Matched && result.schematic.type == expectedType
            )
        }

        val ambiguousQueries = listOf(
            "fais-moi un schéma",
            "dessine un schéma",
            "croquis"
        )
        ambiguousQueries.forEach { query ->
            val result = SchematicIntentDetector.detect(query)
            assertTrue(
                "Attendu Ambiguous pour '$query', reçu $result",
                result is SchematicIntentResult.Ambiguous && result.options.size == 7
            )
        }

        val nonSchematicQueries = listOf(
            "schéma sql de gestion d'école",
            "schéma json pour une api",
            "Bonjour YA FATOU AI",
            "Résous 2x² - 5x + 2 = 0"
        )
        nonSchematicQueries.forEach { query ->
            assertEquals(
                "Attendu None pour '$query'",
                SchematicIntentResult.None,
                SchematicIntentDetector.detect(query)
            )
        }
    }

    @Test
    fun schematicMessageCodecRoundTripsAndStripsInternalMarkers() {
        val schematic = TechnicalSymbolCatalog.schematicsForType(SchematicType.DEVELOPED_ELEC).first()
        val encoded = SchematicMessageCodec.encodeSchematicReply(schematic)

        assertEquals(schematic.id, SchematicMessageCodec.extractSchematic(encoded)?.id)
        assertFalse(SchematicMessageCodec.hasPicker(encoded))
        val stripped = SchematicMessageCodec.stripMarkers(encoded)
        assertFalse(stripped.contains("YF_SCHEMATIC"))
        assertTrue(stripped.contains("Fonctionnement général"))
        assertTrue(stripped.contains("Composants et légende"))
        assertTrue(stripped.contains("Explication étape par étape"))

        val pickerEncoded = SchematicMessageCodec.encodeClarificationReply()
        assertNull(SchematicMessageCodec.extractSchematic(pickerEncoded))
        assertTrue(SchematicMessageCodec.hasPicker(pickerEncoded))
        assertFalse(SchematicMessageCodec.stripMarkers(pickerEncoded).contains("YF_SCHEMATIC"))
    }

    @Test
    fun viewModelProducesLocalDevelopedSchematicOfflineWithoutCallingGemini() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val shadowCm = Shadows.shadowOf(cm)
        shadowCm.setActiveNetworkInfo(null)
        shadowCm.clearAllNetworks()
        assertFalse(NetworkMonitor(context).isCurrentlyOnline())

        val fakeRepo = FakeRepository()
        val fakeAi = FailIfCalledAiService()
        val vm = AiWorkspaceViewModel(
            aiService = fakeAi,
            webSearchService = WebSearchService(),
            userDataRepository = fakeRepo,
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context)
        )

        var createdConversationId: String? = null
        vm.sendChatTurn(
            existingConversationId = null,
            history = emptyList(),
            userInput = "schéma développé",
            attachment = null,
            useWebSearch = false,
            autoReadAloud = false,
            language = "Français",
            reasoningMode = ReasoningMode.BALANCED,
            onConversationCreated = { createdConversationId = it }
        )
        advanceUntilIdle()

        assertEquals(0, fakeAi.chatCalls)
        assertEquals("conv-schematic-1", createdConversationId)
        val state = vm.chatStreamState.value
        assertTrue("Attendu AiStreamState.Success, reçu $state", state is AiStreamState.Success)
        val reply = (state as AiStreamState.Success).text
        val extracted = SchematicMessageCodec.extractSchematic(reply)
        assertNotNull(extracted)
        assertEquals(SchematicType.DEVELOPED_ELEC, extracted!!.type)
        assertEquals(2, fakeRepo.savedMessages.size)
        assertEquals("user", fakeRepo.savedMessages[0].first)
        assertEquals("schéma développé", fakeRepo.savedMessages[0].second)
        assertEquals("model", fakeRepo.savedMessages[1].first)
        assertEquals(reply, fakeRepo.savedMessages[1].second)
    }

    @Test
    fun viewModelShowsClarificationPickerForAmbiguousRequest() = runTest(testDispatcher) {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val fakeRepo = FakeRepository()
        val fakeAi = FailIfCalledAiService()
        val vm = AiWorkspaceViewModel(
            aiService = fakeAi,
            webSearchService = WebSearchService(),
            userDataRepository = fakeRepo,
            voiceManager = VoiceAssistantManager(context),
            networkMonitor = NetworkMonitor(context)
        )

        vm.sendChatTurn(
            existingConversationId = "conv-existing",
            history = emptyList(),
            userInput = "fais-moi un schéma",
            attachment = null,
            useWebSearch = false,
            autoReadAloud = false,
            language = "Français",
            reasoningMode = ReasoningMode.BALANCED,
            onConversationCreated = {}
        )
        advanceUntilIdle()

        assertEquals(0, fakeAi.chatCalls)
        val state = vm.chatStreamState.value as AiStreamState.Success
        assertTrue(SchematicMessageCodec.hasPicker(state.text))
        assertNull(SchematicMessageCodec.extractSchematic(state.text))
    }

    @Test
    fun chatScreenRendersVisibleVectorSchematicPedagogyAndFullscreenZoomForSchemaDeveloppe() {
        val developed = TechnicalSymbolCatalog.schematicsForType(SchematicType.DEVELOPED_ELEC).first()
        val encoded = SchematicMessageCodec.encodeSchematicReply(developed)
        val messages = listOf(
            ChatMessage(id = "u1", role = "user", content = "schéma développé"),
            ChatMessage(id = "m1", role = "model", content = encoded)
        )

        var savedFavoriteContent: String? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(displayName = "Fatou"),
                    activeConversationId = "conv-1",
                    messagesState = UiState.Success(messages),
                    streamState = AiStreamState.Idle,
                    isListening = false,
                    isSpeaking = false,
                    onSendTurn = { _, _, _, _, _ -> },
                    onNewConversation = {},
                    onOpenSpace = {},
                    onStartVoiceDictation = {},
                    onStopVoiceDictation = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, content -> savedFavoriteContent = content },
                    onRetryReset = {}
                )
            }
        }

        composeTestRule.onNodeWithTag("chat_schematic_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_schematic_viewer").assertIsDisplayed()
        composeTestRule.onNodeWithTag("technical_schematic_canvas").assertIsDisplayed()
        composeTestRule.onNodeWithText("Fonctionnement général", substring = true).performScrollTo().assertIsDisplayed()
        assertTrue(
            "Aucun marqueur interne ne doit être visible dans le chat",
            composeTestRule.onAllNodesWithText("YF_SCHEMATIC", substring = true).fetchSemanticsNodes().isEmpty()
        )

        // Open fullscreen dialog and verify close control >= 48.dp
        composeTestRule.onNodeWithTag("chat_schematic_fullscreen_button")
            .performScrollTo()
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        composeTestRule.onNodeWithTag("chat_schematic_fullscreen_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_schematic_fullscreen_close")
            .assertHeightIsAtLeast(48.dp)
            .performClick()

        // Verify fallback rendering also displays vector drawing before Room emits
        composeTestRule.onNodeWithTag("chat_schematic_card").assertIsDisplayed()
        assertNull(savedFavoriteContent)
    }

    @Test
    fun chatScreenRendersClarificationPickerAndRoutesSelectedSchematic() {
        val pickerMsg = ChatMessage(
            id = "m-picker",
            role = "model",
            content = SchematicMessageCodec.encodeClarificationReply()
        )
        var pickedPrompt: String? = null

        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(displayName = "Fatou"),
                    activeConversationId = "conv-2",
                    messagesState = UiState.Success(listOf(pickerMsg)),
                    streamState = AiStreamState.Idle,
                    isListening = false,
                    isSpeaking = false,
                    onSendTurn = { prompt, _, _, _, _ -> pickedPrompt = prompt },
                    onNewConversation = {},
                    onOpenSpace = {},
                    onStartVoiceDictation = {},
                    onStopVoiceDictation = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _ -> },
                    onRetryReset = {}
                )
            }
        }

        // Clarification picker chip routes straight to the selected schematic type
        composeTestRule.onNodeWithTag("chat_schematic_picker").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_clarify_developed_elec")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals("Montre un schéma électrique développé", pickedPrompt)
    }

    @Test
    fun chatScreenRendersStreamFallbackVectorDrawingBeforeRoomEmits() {
        val developed = TechnicalSymbolCatalog.schematicsForType(SchematicType.DEVELOPED_ELEC).first()
        val encoded = SchematicMessageCodec.encodeSchematicReply(developed)

        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(displayName = "Fatou"),
                    activeConversationId = "conv-3",
                    messagesState = UiState.Success(
                        listOf(ChatMessage(id = "u-only", role = "user", content = "schéma développé"))
                    ),
                    streamState = AiStreamState.Success(encoded, null),
                    isListening = false,
                    isSpeaking = false,
                    onSendTurn = { _, _, _, _, _ -> },
                    onNewConversation = {},
                    onOpenSpace = {},
                    onStartVoiceDictation = {},
                    onStopVoiceDictation = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _ -> },
                    onRetryReset = {}
                )
            }
        }

        // Stream fallback auto-scrolls into view and renders live vector drawing directly
        composeTestRule.onNodeWithTag("chat_schematic_card").assertIsDisplayed()
        composeTestRule.onNodeWithTag("technical_schematic_canvas").assertIsDisplayed()
    }
}

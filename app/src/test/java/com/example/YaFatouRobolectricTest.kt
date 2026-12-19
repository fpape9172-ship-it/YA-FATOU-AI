package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ThemePreferencesStore
import com.example.core.createCameraPhotoUri
import com.example.data.AttachmentProcessor
import com.example.data.LocalUserDataRepository
import com.example.data.local.YaFatouLocalDatabase
import com.example.core.AppCheckRuntimeState
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.CodeLanguage
import com.example.model.ImageGenUiState
import com.example.model.SchoolLevel
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.DocumentAnalyzerScreen
import com.example.ui.screens.ImageGeneratorScreen
import com.example.ui.screens.ProfileAndSettingsScreen
import com.example.ui.screens.StudiesAndCodeScreen
import com.example.ui.screens.ToolsHubScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YaFatouAiTheme
import androidx.compose.ui.graphics.Color
import com.example.core.FreeQuotaStore
import com.example.core.QuotaFeature
import com.example.data.PaymentRepository
import com.example.data.StreamStalledException
import com.example.data.YaFatouAiService
import com.example.data.sanitizeChatHistoryPairs
import com.example.model.SubscriptionStatus
import com.example.model.UserSubscription
import com.example.ui.components.FormattedAiText
import com.example.ui.components.MathTypographyFormatter
import com.example.ui.components.buildCleanAiAnnotatedString
import com.example.ui.screens.PremiumSubscriptionScreen
import com.example.viewmodel.AiWorkspaceViewModel
import com.example.viewmodel.CheckoutUiState
import com.google.firebase.FirebaseApp
import com.google.firebase.ai.type.InvalidAPIKeyException
import com.google.firebase.ai.type.UnknownException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YaFatouRobolectricTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Before
    fun ensureFirebaseInitialized() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }
    }

    @Test
    fun verifyAppResourcesAndFirebaseConfigStrings() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("YA FATOU AI", context.getString(R.string.app_name))
        assertTrue(context.getString(R.string.firestore_database_id).isNotBlank())
        assertTrue(context.getString(R.string.recaptcha_site_key).isNotBlank())
    }

    @Test
    fun configureAppCheckPersistsIntentDebugTokenSynchronously() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = android.content.Intent().putExtra(
            "FIREBASE_APPCHECK_DEBUG_TOKEN",
            "test-debug-token-1234"
        )
        com.example.core.configureAppCheck(context, intent)
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        assertEquals(
            "test-debug-token-1234",
            prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
        )
    }

    @Test
    fun verifyDomainEnumsCoverAllRequiredCapabilities() {
        assertEquals(8, AiSpace.entries.size)
        assertEquals(4, SchoolLevel.entries.size)
        assertEquals(10, CodeLanguage.entries.size)
        assertTrue(
            CodeLanguage.entries.map { it.label }.containsAll(
                listOf("Android", "Kotlin", "Java", "Python", "JavaScript", "HTML", "CSS", "SQL", "React", "Flutter")
            )
        )
    }

    @Test
    fun guestRootLaunchesDirectlyIntoAiChatWithoutLoginGate() {
        composeTestRule.setContent {
            YaFatouRootApp()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("YA FATOU AI").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_message_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tools").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_studies").assertIsDisplayed()
    }

    @Test
    fun chatScreenDisplaysWelcomeShortcutsAndQuickControls() {
        var openedSpace: AiSpace? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    activeConversationId = null,
                    messagesState = UiState.Success(emptyList()),
                    streamState = AiStreamState.Idle,
                    isListening = false,
                    isSpeaking = false,
                    onSendTurn = { _, _, _, _, _ -> },
                    onNewConversation = {},
                    onOpenSpace = { openedSpace = it },
                    onStartVoiceDictation = {},
                    onStopVoiceDictation = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _ -> },
                    onRetryReset = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("toggle_web_search_chip").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_message_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_voice_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_send_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("home_quick_image").assertIsDisplayed().performClick()
        assertEquals(AiSpace.IMAGE, openedSpace)
    }

    @Test
    fun localRoomRepositoryPersistsConversationsMessagesFavoritesAndSearchHistory() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, YaFatouLocalDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = LocalUserDataRepository(db, ThemePreferencesStore(context))

            val convId = repo.createConversation(
                title = "Cours Kotlin",
                space = AiSpace.CHAT,
                lastPreview = "Explique les flows",
                webSearchEnabled = false
            ).getOrThrow()

            repo.appendMessage(convId, "user", "Explique les flows", AiSpace.CHAT).getOrThrow()
            repo.appendMessage(convId, "model", "Un Flow est un flux asynchrone.", AiSpace.CHAT).getOrThrow()

            val convs = repo.observeConversations().first()
            assertEquals(1, convs.size)
            assertEquals(2L, convs.first().messageCount)

            val msgs = repo.observeMessages(convId).first()
            assertEquals(2, msgs.size)
            assertEquals("model", msgs[1].role)

            val favId = repo.addFavorite("Flow Kotlin", "Un Flow est un flux asynchrone.", AiSpace.CHAT).getOrThrow()
            assertEquals(1, repo.observeFavorites().first().size)
            repo.deleteFavorite(favId).getOrThrow()
            assertTrue(repo.observeFavorites().first().isEmpty())

            val searchId = repo.addSearchHistory("Kotlin 2.0", "Résumé Kotlin", AiSpace.WEB).getOrThrow()
            assertEquals(1, repo.observeSearchHistory().first().size)
            repo.deleteSearchHistory(searchId).getOrThrow()
            assertTrue(repo.observeSearchHistory().first().isEmpty())

            repo.deleteConversation(convId).getOrThrow()
            assertTrue(repo.observeConversations().first().isEmpty())
            assertTrue(repo.observeMessages(convId).first().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun toolsHubDisplaysAllFiveStudios() {
        var clicked: AiSpace? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                ToolsHubScreen(
                    isWideScreen = false,
                    onSelectTool = { clicked = it }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tool_card_image").assertIsDisplayed().performClick()
        assertEquals(AiSpace.IMAGE, clicked)
    }

    @Test
    fun studiesAndCodeTabsSwitchCleanly() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                StudiesAndCodeScreen(
                    profile = UserProfile(userId = "local_guest"),
                    studyState = AiStreamState.Idle,
                    codeState = AiStreamState.Idle,
                    isSpeaking = false,
                    onRunStudy = { _, _, _, _ -> },
                    onRunCode = { _, _, _ -> },
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _, _ -> }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("study_topic_input").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("tab_code").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("code_prompt_input").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun profileScreenShowsOptionalGoogleSignInWhenGuestAndSavesPreferences() {
        var savedTheme: AppThemeMode? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    isSignedIn = false,
                    onSavePreferences = { _, _, _, theme, _, _, _ -> savedTheme = theme },
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("save_preferences_button").performScrollTo().performClick()
        assertEquals(AppThemeMode.OBSIDIAN_NEON, savedTheme)
        composeTestRule.onNodeWithTag("optional_google_sign_in_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun profileScreenShowsSignOutWhenSignedIn() {
        var signedOut = false
        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "u1", displayName = "Fatou", email = "fatou@example.com"),
                    isOnline = true,
                    isSignedIn = true,
                    onSavePreferences = { _, _, _, _, _, _, _ -> },
                    onSignOut = { signedOut = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("sign_out_button").performScrollTo().performClick()
        assertTrue(signedOut)
    }

    @Test
    fun verifyFirebaseAiConfigAcceptsRealConfig() {
        val options = FirebaseApp.getInstance().options
        assertEquals("gen-lang-client-0373461867", options.projectId)
        assertTrue(options.apiKey.isNotBlank())
        assertTrue(!options.apiKey.contains("Placeholder", ignoreCase = true))
        com.example.data.YaFatouAiService().verifyFirebaseAiConfig()
    }

    @Test
    fun chatScreenDisplaysExplicitErrorBannerAndSuccessFallback() {
        var retried = false
        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    activeConversationId = "conv-1",
                    messagesState = UiState.Success(emptyList()),
                    streamState = AiStreamState.Error("Clé API Firebase/Gemini invalide."),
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
                    onRetryReset = {},
                    onRetryLastTurn = { retried = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_error_banner").assertIsDisplayed()
        composeTestRule.onNodeWithText("Erreur YA FATOU AI").assertIsDisplayed()
        composeTestRule.onNodeWithText("Clé API Firebase/Gemini invalide.").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_retry_button").assertIsDisplayed().performClick()
        assertTrue(retried)
    }

    @Test
    fun chatScreenDisplaysStreamSuccessFallbackWhenMessagesNotYetEmitted() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    activeConversationId = "conv-1",
                    messagesState = UiState.Success(emptyList()),
                    streamState = AiStreamState.Success("Bonjour ! Voici une vraie réponse."),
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
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("YA FATOU AI").assertIsDisplayed()
        composeTestRule.onNodeWithText("Bonjour ! Voici une vraie réponse.").assertIsDisplayed()
    }

    @Test
    fun cameraFileProviderCreatesValidUriAndLoadsThroughAttachmentProcessor() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val uri = createCameraPhotoUri(context)
        assertEquals("content", uri.scheme)
        assertEquals("${context.packageName}.fileprovider", uri.authority)
        assertTrue(uri.toString().contains("camera_photos"))

        val pkgInfo = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = pkgInfo.requestedPermissions?.toSet().orEmpty()
        assertTrue(Manifest.permission.CAMERA in permissions)
        assertTrue(Manifest.permission.READ_EXTERNAL_STORAGE !in permissions)
        assertTrue("android.permission.READ_MEDIA_IMAGES" !in permissions)

        val sampleBmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        context.contentResolver.openOutputStream(uri)?.use { out ->
            sampleBmp.compress(Bitmap.CompressFormat.JPEG, 90, out)
        }
        sampleBmp.recycle()

        val loaded = AttachmentProcessor.loadAttachment(context, uri).getOrThrow()
        assertEquals(AttachmentKind.IMAGE, loaded.kind)
        assertEquals("image/jpeg", loaded.mimeType)
        assertTrue((loaded.inlineBytes?.size ?: 0) > 0)
        assertTrue(AttachmentProcessor.decodeBitmap(loaded) != null)
    }

    @Test
    fun chatScreenExposesCameraGalleryAndDocumentButtons() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                ChatScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    activeConversationId = null,
                    messagesState = UiState.Success(emptyList()),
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
                    onSaveFavorite = { _, _ -> },
                    onRetryReset = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("chat_camera_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_pick_media_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_pick_doc_button").assertIsDisplayed()
    }

    @Test
    fun documentAnalyzerExposesCameraGalleryAndFileButtons() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                DocumentAnalyzerScreen(
                    docState = AiStreamState.Idle,
                    isSpeaking = false,
                    onAnalyze = { _, _ -> },
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("docs_pick_file_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docs_pick_media_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("docs_camera_button").assertIsDisplayed()
    }

    @Test
    fun imageGeneratorExposesCameraAndGalleryButtons() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                ImageGeneratorScreen(
                    imageState = ImageGenUiState.Idle,
                    onGenerate = { _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("image_gallery_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("image_camera_button").assertIsDisplayed()
    }

    private fun makeUnknownException(cause: Throwable): UnknownException =
        UnknownException::class.java
            .getDeclaredConstructor(String::class.java, Throwable::class.java)
            .newInstance("Something unexpected happened.", cause)

    private fun makeInvalidApiKeyException(message: String): InvalidAPIKeyException =
        InvalidAPIKeyException::class.java
            .getDeclaredConstructor(String::class.java, Throwable::class.java)
            .newInstance(message, null)

    @Test
    fun unknownExceptionUnwrapsCauseForFailoverAndClearFrenchErrors() {
        val aiService = YaFatouAiService()

        val wrappedTimeout = makeUnknownException(
            SocketTimeoutException("Read timed out")
        )
        assertTrue(aiService.isTransientAiFailure(wrappedTimeout))
        val timeoutMsg = AiWorkspaceViewModel.formatAiError(wrappedTimeout, "Fallback")
        assertTrue(timeoutMsg.contains("expiré", ignoreCase = true))
        assertFalse(timeoutMsg.contains("Something unexpected happened"))

        val wrappedDns = makeUnknownException(
            UnknownHostException("firebasevertexai.googleapis.com")
        )
        assertTrue(aiService.isTransientAiFailure(wrappedDns))
        assertTrue(
            AiWorkspaceViewModel.formatAiError(wrappedDns, "Fallback")
                .contains("DNS", ignoreCase = true)
        )

        val wrappedSsl = makeUnknownException(
            SSLException("Trust anchor not found")
        )
        assertTrue(
            AiWorkspaceViewModel.formatAiError(wrappedSsl, "Fallback")
                .contains("SSL", ignoreCase = true)
        )

        val wrappedAppCheck = makeUnknownException(
            IllegalStateException("App Check token failed")
        )
        assertFalse(aiService.isTransientAiFailure(wrappedAppCheck))
        assertTrue(
            AiWorkspaceViewModel.formatAiError(wrappedAppCheck, "Fallback")
                .contains("App Check", ignoreCase = true)
        )

        val invalidKey = makeInvalidApiKeyException("API key not valid.")
        assertFalse(aiService.isTransientAiFailure(invalidKey))
        assertTrue(
            AiWorkspaceViewModel.formatAiError(invalidKey, "Fallback")
                .contains("Clé API", ignoreCase = true)
        )
    }

    @Test
    fun formattedAiTextRemovesRawMarkdownAndLatexClutterAndFormatsMathNaturally() {
        val input = """
            ### Résolution étape par étape
            ---
            **Définition** : x est l'inconnue.
            * Produit : 2 * 3 = 6
            * Fraction : ${'$'}\frac{6}{2} = 3${'$'}
        """.trimIndent()

        val rendered = buildCleanAiAnnotatedString(
            raw = input,
            headingColor = Color.Green,
            inlineCodeBg = Color.Black,
            inlineCodeColor = Color.White
        ).text

        assertFalse(rendered.contains("###"))
        assertFalse(rendered.contains("---"))
        assertFalse(rendered.contains("**"))
        assertFalse(rendered.contains("$"))
        assertFalse(rendered.contains("\\frac"))
        assertTrue(rendered.contains("Résolution étape par étape"))
        assertTrue(rendered.contains("Définition"))
        assertTrue(rendered.contains("2 × 3 = 6"))
        assertTrue(rendered.contains("6/2 = 3"))
    }

    @Test
    fun mathTypographyFormatterCoversAllRequiredRulesAndProtectsCodeBlocks() {
        val mathSample = """
            A = 5x + 10
            A = 5 * (x + 2)
            B = 2 * x^2 + 3 * x^3 + 2^20
            C = \sqrt{9} + sqrt(x + 1) + racine(16)
            D = \frac{a + b}{c + d} + \frac{\sqrt{x^2 + 1}}{2}
            E = 4 * 5
        """.trimIndent()

        val formatted = MathTypographyFormatter.formatMathText(mathSample)
        assertTrue(formatted.contains("A = 5x + 10"))
        assertTrue(formatted.contains("A = 5(x + 2)"))
        assertFalse(formatted.contains("5 * (x + 2)"))
        assertTrue(formatted.contains("B = 2x² + 3x³ + 2^20"))
        assertTrue(formatted.contains("C = √9 + √(x + 1) + √16"))
        assertTrue(formatted.contains("D = (a + b)/(c + d) + √(x² + 1)/2"))
        assertTrue(formatted.contains("E = 4 × 5"))

        val withMixedCode = """
            **Calcul** : A = 5 * (x + 2) et x^2
            ```kotlin
            val prod = 5 * (x + 2)
            ```
        """.trimIndent()
        val copied = MathTypographyFormatter.formatOutsideCodeFences(withMixedCode)
        assertTrue(copied.contains("**Calcul** : A = 5(x + 2) et x²"))
        assertTrue(copied.contains("val prod = 5 * (x + 2)"))

        assertTrue(MathTypographyFormatter.isMathOnlyFence("math", "A = 5 * (x + 2)"))
        assertTrue(MathTypographyFormatter.isMathOnlyFence("", "x^2 + 2x + 1 = 0"))
        assertFalse(MathTypographyFormatter.isMathOnlyFence("kotlin", "val x = 5 * 2"))
    }

    @Test
    fun formattedAiTextRendersMathFenceWithoutCodeBlockAndShowsCleanEquations() {
        val mathReply = """
            ```math
            A = 5x + 10
            A = 5 * (x + 2)
            ```
            Résultat : x^2 + x^3
        """.trimIndent()

        composeTestRule.setContent {
            YaFatouAiTheme {
                FormattedAiText(text = mathReply)
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("MATH", ignoreCase = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("A = 5x + 10", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("A = 5(x + 2)", substring = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("x² + x³", substring = true).assertIsDisplayed()
    }

    @Test
    fun sanitizeChatHistoryPairsPreventsInvalidGeminiRoleSequences() {
        val raw = listOf(
            ChatMessage(id = "0", role = "model", content = "Orphan model intro"),
            ChatMessage(id = "1", role = "user", content = "Salut"),
            ChatMessage(id = "2", role = "user", content = "Tu es là ?"),
            ChatMessage(id = "3", role = "model", content = "Oui, bonjour !"),
            ChatMessage(id = "4", role = "user", content = "   "),
            ChatMessage(id = "5", role = "user", content = "Explique 2x² = 8"),
            ChatMessage(id = "6", role = "model", content = "x² = 4 donc x = ±2."),
            ChatMessage(id = "7", role = "user", content = "Retry message trailing")
        )
        val sanitized = sanitizeChatHistoryPairs(raw, maxMessages = 12)
        assertEquals(4, sanitized.size)
        assertEquals("user", sanitized.first().first)
        assertEquals("model", sanitized.last().first)
        assertEquals("Salut\n\nTu es là ?", sanitized[0].second)
        assertEquals("Oui, bonjour !", sanitized[1].second)
        assertEquals("Explique 2x² = 8", sanitized[2].second)
        assertEquals("x² = 4 donc x = ±2.", sanitized[3].second)

        val capped = sanitizeChatHistoryPairs(
            historyMessages = (0 until 20).map { i ->
                ChatMessage(id = "$i", role = if (i % 2 == 0) "user" else "model", content = "msg $i")
            },
            maxMessages = 5
        )
        assertEquals("user", capped.first().first)
        assertEquals("model", capped.last().first)
        assertTrue(capped.size <= 5)
        assertTrue(capped.size % 2 == 0)
    }

    @Test
    fun errorClassifierHandles400_403_404_429_503AndStalledStream() {
        val aiService = YaFatouAiService()

        assertTrue(aiService.isTransientAiFailure(StreamStalledException("No first token within 12000ms")))

        val err404 = makeUnknownException(IllegalStateException("HTTP 404 model not found"))
        assertTrue(aiService.isTransientAiFailure(err404))
        assertTrue(AiWorkspaceViewModel.formatAiError(err404, "Fallback").contains("404"))

        val err503 = makeUnknownException(IllegalStateException("HTTP 503 service unavailable"))
        assertTrue(aiService.isTransientAiFailure(err503))
        assertTrue(AiWorkspaceViewModel.formatAiError(err503, "Fallback").contains("503"))

        val err429 = makeUnknownException(IllegalStateException("HTTP 429 resource_exhausted"))
        assertTrue(aiService.isTransientAiFailure(err429))
        assertTrue(AiWorkspaceViewModel.formatAiError(err429, "Fallback").contains("429"))

        val err403 = makeUnknownException(IllegalStateException("HTTP 403 recaptcha rejected"))
        assertFalse(aiService.isTransientAiFailure(err403))
        assertTrue(AiWorkspaceViewModel.formatAiError(err403, "Fallback").contains("403"))

        val err400 = makeUnknownException(IllegalStateException("HTTP 400 invalid argument"))
        assertFalse(aiService.isTransientAiFailure(err400))
        assertTrue(AiWorkspaceViewModel.formatAiError(err400, "Fallback").contains("400"))
    }

    @Test
    fun profileScreenShowsDiagnosticsAndNeverLeaksRawApiKey() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val rawApiKey = FirebaseApp.getInstance().options.apiKey
        com.example.core.configureAppCheck(context, null)
        val diag = AppCheckRuntimeState.getSnapshot()
        assertTrue(diag.firebaseInitialized)
        assertEquals("gen-lang-client-0373461867", diag.projectId)
        assertFalse(diag.apiKeyStatus.contains(rawApiKey))

        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    isSignedIn = false,
                    onSavePreferences = { _, _, _, _, _, _, _ -> },
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("verify_ai_connection_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("copy_diagnostics_button").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_premium_screen_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun userSubscriptionOnlyActiveWhenServerConfirmedAndNotExpired() {
        val now = 1_750_000_000_000L
        assertFalse(UserSubscription().isCurrentlyActive(now))
        assertFalse(UserSubscription(status = SubscriptionStatus.PENDING, expiresAtMs = now + 10_000L).isCurrentlyActive(now))
        assertFalse(UserSubscription(status = SubscriptionStatus.FAILED, expiresAtMs = now + 10_000L).isCurrentlyActive(now))
        assertFalse(UserSubscription(status = SubscriptionStatus.EXPIRED, expiresAtMs = now + 10_000L).isCurrentlyActive(now))
        assertFalse(UserSubscription(status = SubscriptionStatus.ACTIVE, expiresAtMs = now - 1L).isCurrentlyActive(now))
        assertTrue(UserSubscription(status = SubscriptionStatus.ACTIVE, expiresAtMs = now + 60_000L).isCurrentlyActive(now))
    }

    @Test
    fun paymentRepositoryValidatesHttpsBackendAndOfficialRedirectHosts() {
        assertEquals(null, PaymentRepository.validateHttpsBackendUrl(""))
        assertEquals(null, PaymentRepository.validateHttpsBackendUrl("http://payments.example.com"))
        assertEquals(null, PaymentRepository.validateHttpsBackendUrl("https://localhost:8080"))
        assertEquals(
            "https://ya-fatou-payments.run.app",
            PaymentRepository.validateHttpsBackendUrl("https://ya-fatou-payments.run.app/")
        )

        assertEquals(null, PaymentRepository.validateOfficialRedirectUrl("http://pay.wave.com/c/123"))
        assertEquals(null, PaymentRepository.validateOfficialRedirectUrl("https://evil.example/wave"))
        assertEquals(
            "https://pay.wave.com/c/cos_123",
            PaymentRepository.validateOfficialRedirectUrl("https://pay.wave.com/c/cos_123")
        )
        // Orange Money is temporarily disabled — only official Wave hosts are accepted
        assertEquals(
            null,
            PaymentRepository.validateOfficialRedirectUrl("https://webpayment.orange-money.com/pay/abc")
        )
    }

    @Test
    fun freeQuotaStoreEnforcesDailyCapsForFreeUsersAndBypassesForPremium() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        var fakeNow = 1_750_000_000_000L
        val quota = FreeQuotaStore(context, clockMs = { fakeNow })

        repeat(QuotaFeature.IMAGE.freeDailyLimit) {
            assertTrue(quota.canUse(QuotaFeature.IMAGE, isPremiumActive = false))
            quota.recordUse(QuotaFeature.IMAGE, isPremiumActive = false)
        }
        assertFalse(quota.canUse(QuotaFeature.IMAGE, isPremiumActive = false))
        assertTrue(quota.canUse(QuotaFeature.IMAGE, isPremiumActive = true))

        // Next UTC day resets automatically
        fakeNow += 24L * 60L * 60L * 1000L + 1000L
        assertTrue(quota.canUse(QuotaFeature.IMAGE, isPremiumActive = false))
    }

    @Test
    fun premiumSubscriptionScreenShowsPlansProvidersZeroPinAndNoFakeActivation() {
        composeTestRule.setContent {
            YaFatouAiTheme {
                PremiumSubscriptionScreen(
                    isSignedIn = false,
                    isBackendConfigured = false,
                    subscription = UserSubscription(),
                    checkoutState = CheckoutUiState.Idle,
                    lastPendingTxId = null,
                    onStartCheckout = { _, _ -> },
                    onBrowserOpened = {},
                    onVerifyPayment = {},
                    onClearMessage = {},
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("premium_backend_unconfigured_banner").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("beneficiary_info_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Bénéficiaire officiel : FALL BUSINESS").assertIsDisplayed()
        composeTestRule.onNodeWithTag("plan_card_monthly").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("plan_card_yearly").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("provider_option_wave").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("provider_option_orange_money").assertDoesNotExist()
        composeTestRule.onNodeWithTag("no_pin_security_notice").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("premium_google_sign_in_button").performScrollTo().assertIsDisplayed()
        // Never display an active Premium badge when subscription is unverified/free
        composeTestRule.onNodeWithText("Premium actif (vérifié serveur)").assertDoesNotExist()
    }

    @Test
    fun firebaseValidationRejectsMalformedKeysPlaceholdersAndRemixedProjectId() {
        assertFalse(com.example.core.isValidFirebaseApiKeyFormat(""))
        assertFalse(com.example.core.isValidFirebaseApiKeyFormat("PlaceholderApiKey1234567890"))
        assertFalse(com.example.core.isValidFirebaseApiKeyFormat("invalid-key-not-starting-with-aiza-123456"))
        assertTrue(com.example.core.isValidFirebaseApiKeyFormat("AIza" + "A".repeat(35)))

        assertFalse(com.example.core.isValidRecaptchaSiteKey(null))
        assertFalse(com.example.core.isValidRecaptchaSiteKey("YOUR_RECAPTCHA_ENTERPRISE_SITE_KEY"))
        assertFalse(com.example.core.isValidRecaptchaSiteKey("placeholder_site_key_12345678"))
        val realSiteKey = ApplicationProvider.getApplicationContext<Context>()
            .getString(R.string.recaptcha_site_key)
        assertTrue(com.example.core.isValidRecaptchaSiteKey(realSiteKey))

        assertTrue(com.example.core.isPlaceholderProjectId(""))
        assertTrue(com.example.core.isPlaceholderProjectId("remixed-project-id"))
        assertFalse(com.example.core.isPlaceholderProjectId("gen-lang-client-0373461867"))
    }

    @Test
    fun errorHandlerRedactsSecretsAndClassifiesBlockedKey401AndBilling() {
        val aiService = YaFatouAiService()
        val fakeKey = "AIza" + "x".repeat(35)

        val blocked = makeUnknownException(
            IllegalStateException("Requests from this Android client application are blocked (API_KEY_ANDROID_APP_BLOCKED) key=$fakeKey")
        )
        assertFalse(aiService.isTransientAiFailure(blocked))
        val blockedMsg = AiWorkspaceViewModel.formatAiError(blocked, "Fallback")
        assertTrue(blockedMsg.contains("com.aistudio.yafatouai.x9k4mv"))
        assertFalse(blockedMsg.contains(fakeKey))

        val err401 = makeUnknownException(IllegalStateException("HTTP 401 UNAUTHENTICATED key=$fakeKey"))
        assertFalse(aiService.isTransientAiFailure(err401))
        val msg401 = AiWorkspaceViewModel.formatAiError(err401, "Fallback")
        assertTrue(msg401.contains("401"))
        assertFalse(msg401.contains(fakeKey))

        val appCheckExpired = makeUnknownException(IllegalStateException("INVALID_APP_CHECK_TOKEN"))
        assertFalse(aiService.isTransientAiFailure(appCheckExpired))
        assertTrue(AiWorkspaceViewModel.formatAiError(appCheckExpired, "Fallback").contains("403"))

        val billingErr = makeUnknownException(IllegalStateException("Firebase Blaze billing required"))
        assertTrue(AiWorkspaceViewModel.formatAiError(billingErr, "Fallback").contains("Blaze"))

        val leakedUnknown = makeUnknownException(IllegalStateException("Unexpected failure near $fakeKey"))
        val leakedMsg = AiWorkspaceViewModel.formatAiError(leakedUnknown, "Fallback")
        assertFalse(leakedMsg.contains(fakeKey))
        assertTrue(leakedMsg.contains("[CLÉ_MASQUÉE]"))
    }

    @Test
    fun clearStoredDebugAppCheckTokenRecoversWithoutTouchingGuestData() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val intent = android.content.Intent().putExtra(
            "FIREBASE_APPCHECK_DEBUG_TOKEN",
            "stale-unregistered-debug-token"
        )
        com.example.core.configureAppCheck(context, intent)
        assertTrue(AppCheckRuntimeState.getSnapshot().hasStoredDebugToken)
        assertEquals("com.aistudio.yafatouai.x9k4mv", AppCheckRuntimeState.getSnapshot().packageName)

        assertTrue(com.example.core.clearStoredDebugAppCheckToken(context))
        assertFalse(AppCheckRuntimeState.getSnapshot().hasStoredDebugToken)

        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        assertEquals(null, prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null))
    }

    @Test
    fun classifyFirebaseFailurePinpointsExactHttp403CauseAndRedactsSecrets() {
        val fakeKey = "AIza" + "Z".repeat(35)
        val baseDiag = com.example.core.AppCheckDiagnostics(
            firebaseInitialized = true,
            projectId = "gen-lang-client-0373461867",
            packageName = "com.aistudio.yafatouai.x9k4mv",
            expectedPackageNameMatch = true,
            providerInstalled = "reCAPTCHA Enterprise",
            playServicesAvailable = true,
            playServicesStatus = "Disponible et à jour",
            signingSha1Hex = "89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A",
            signatureMatchesRegisteredDebug = true
        )

        val debugUnreg = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 App attestation failed")),
            diag = baseDiag.copy(providerInstalled = "Debug Token (Stocké)"),
            source = "Chat Gemini"
        )
        assertEquals(com.example.core.Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED, debugUnreg.cause)

        val sigMismatch = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 app check rejected")),
            diag = baseDiag.copy(signingSha1Hex = "AA:BB:CC:DD", signatureMatchesRegisteredDebug = false),
            source = "Chat Gemini"
        )
        assertEquals(com.example.core.Http403Cause.SIGNATURE_MISMATCH, sigMismatch.cause)
        assertTrue(sigMismatch.explanation.contains("AA:BB:CC:DD"))
        assertTrue(sigMismatch.explanation.contains("89:5E:FE:57:CB:F7:15:13:1B:D6:7B:CD:B8:75:48:DE:11:F1:6D:9A"))

        val recaptchaRejected = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 reCAPTCHA failed key=$fakeKey")),
            diag = baseDiag,
            source = "Test App Check"
        )
        assertEquals(com.example.core.Http403Cause.APP_CHECK_RECAPTCHA_REJECTED, recaptchaRejected.cause)
        assertFalse(recaptchaRejected.technicalSummary.contains(fakeKey))
        assertTrue(recaptchaRejected.technicalSummary.contains("[CLÉ_MASQUÉE]"))

        val apiKeyBlocked = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("API_KEY_ANDROID_APP_BLOCKED key=$fakeKey")),
            diag = baseDiag,
            source = "Chat Gemini"
        )
        assertEquals(com.example.core.Http403Cause.API_KEY_ANDROID_RESTRICTED, apiKeyBlocked.cause)
        assertFalse(apiKeyBlocked.technicalSummary.contains(fakeKey))

        val gmsMissing = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 recaptcha unavailable")),
            diag = baseDiag.copy(playServicesAvailable = false, playServicesStatus = "Absent sur l'appareil"),
            source = "Test App Check"
        )
        assertEquals(com.example.core.Http403Cause.PLAY_SERVICES_UNAVAILABLE, gmsMissing.cause)

        // Verify live StateFlow updates and visible diagnostic card + clearing on success
        AppCheckRuntimeState.recordFailure(recaptchaRejected)
        assertEquals(com.example.core.Http403Cause.APP_CHECK_RECAPTCHA_REJECTED, AppCheckRuntimeState.getSnapshot().lastFailure?.cause)

        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    isSignedIn = false,
                    onSavePreferences = { _, _, _, _, _, _, _ -> },
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("http_403_diagnostic_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("APP_CHECK_RECAPTCHA_REJECTED", substring = true).assertIsDisplayed()

        AppCheckRuntimeState.recordSuccess("Chat Gemini")
        assertEquals(null, AppCheckRuntimeState.getSnapshot().lastFailure)
    }

    @Test
    fun debugBuildInstallsDebugProviderAndSaveTokenIsMaskedAndPlayIntegrityClassified() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.core.clearStoredDebugAppCheckToken(context)
        com.example.core.configureAppCheck(context, null)

        val afterNullIntent = AppCheckRuntimeState.getSnapshot()
        assertTrue(afterNullIntent.providerInstalled.contains("Debug", ignoreCase = true))
        assertFalse(afterNullIntent.providerInstalled.contains("reCAPTCHA", ignoreCase = true))

        // Invalid tokens are rejected without modifying stored state
        assertFalse(com.example.core.saveDebugAppCheckToken(context, ""))
        assertFalse(com.example.core.saveDebugAppCheckToken(context, "short-token"))
        assertFalse(com.example.core.saveDebugAppCheckToken(context, "valid-length token-with-space"))
        assertFalse(AppCheckRuntimeState.getSnapshot().hasStoredDebugToken)

        // Valid token commits synchronously and is never exposed in runtime diagnostics state
        val secretSample = "00000000-1111-2222-3333-444444444444"
        assertTrue(com.example.core.saveDebugAppCheckToken(context, "  $secretSample  "))
        val afterSave = AppCheckRuntimeState.getSnapshot()
        assertTrue(afterSave.hasStoredDebugToken)
        assertTrue(afterSave.providerInstalled.contains("Debug Token", ignoreCase = true))
        assertFalse(afterSave.toString().contains(secretSample))

        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val prefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        assertEquals(secretSample, prefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null))

        // Play Integrity failure classification works cleanly for Release builds
        val releaseDiag = com.example.core.AppCheckDiagnostics(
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
        val piRejected = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 Play Integrity attestation failed")),
            diag = releaseDiag,
            source = "Test App Check"
        )
        assertEquals(com.example.core.Http403Cause.APP_CHECK_PLAY_INTEGRITY_REJECTED, piRejected.cause)
        assertTrue(piRejected.nextSteps.contains("SHA-256"))

        // Clean up stored test token
        assertTrue(com.example.core.clearStoredDebugAppCheckToken(context))
    }

    @Test
    fun profileDiagnosticsDisplaysSha256AndModelsAndHttp403CodeIsRedacted() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        com.example.core.configureAppCheck(context, null)
        val fakeKey = "AIza" + "Q".repeat(35)
        val report = com.example.core.classifyFirebaseFailure(
            error = makeUnknownException(IllegalStateException("HTTP 403 App attestation failed key=$fakeKey")),
            diag = AppCheckRuntimeState.getSnapshot(),
            source = "Chat Gemini"
        )
        assertEquals(com.example.core.Http403Cause.APP_CHECK_DEBUG_TOKEN_UNREGISTERED, report.cause)
        assertFalse(report.technicalSummary.contains(fakeKey))
        assertTrue(report.technicalSummary.contains("[CLÉ_MASQUÉE]"))

        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    isSignedIn = false,
                    onSavePreferences = { _, _, _, _, _, _, _ -> },
                    onSignOut = {}
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SHA-256 APK", substring = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("gemini-4-hydrogen", substring = true).performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Clé reCAPTCHA XML", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun debugTokenUiSavesPersistsAcrossRestartClearsCacheAndGuardsStaleProcess() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val debugPrefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        val tokenPrefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.store.$persistenceKey",
            Context.MODE_PRIVATE
        )

        // Start from a simulated fresh cold process with no pre-saved secret
        com.example.core.clearStoredDebugAppCheckToken(context)
        com.example.core.resetAppCheckProcessStateForTest()
        com.example.core.configureAppCheck(context, null)
        // Simulate a stale cached JWT from a prior failed/old session
        tokenPrefs.edit()
            .putString("com.google.firebase.appcheck.APP_CHECK_TOKEN", "stale-cached-jwt")
            .putString("com.google.firebase.appcheck.TOKEN_TYPE", "DEFAULT_APP_CHECK_TOKEN")
            .commit()

        assertEquals(
            com.example.core.DebugTokenSource.NONE,
            AppCheckRuntimeState.getSnapshot().debugTokenSource
        )
        assertFalse(AppCheckRuntimeState.getSnapshot().requiresProcessRestart)

        var restartTriggered = false
        val sampleRegisteredToken = "11112222-3333-4444-5555-666677778888"

        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    isSignedIn = false,
                    onSavePreferences = { _, _, _, _, _, _, _ -> },
                    onSignOut = {},
                    onRestartApp = { restartTriggered = true }
                )
            }
        }
        composeTestRule.waitForIdle()
        // Exact Firebase App Check 20.0.0 Logcat tag is displayed
        composeTestRule.onNodeWithText(
            com.example.core.DEBUG_PROVIDER_LOGCAT_TAG,
            substring = true
        ).performScrollTo().assertIsDisplayed()

        // Enter valid debug token in masked input and tap Save
        composeTestRule.onNodeWithTag("debug_appcheck_token_input")
            .performScrollTo()
            .assertIsDisplayed()
            .performTextInput(sampleRegisteredToken)
        composeTestRule.onNodeWithTag("save_debug_appcheck_token_button")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()

        // Token is saved synchronously, stale JWT cache is cleared, secret never appears in UI state
        assertEquals(
            sampleRegisteredToken,
            debugPrefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null)
        )
        assertEquals(null, tokenPrefs.getString("com.google.firebase.appcheck.APP_CHECK_TOKEN", null))
        assertEquals(null, tokenPrefs.getString("com.google.firebase.appcheck.TOKEN_TYPE", null))

        val afterSave = AppCheckRuntimeState.getSnapshot()
        assertEquals(com.example.core.DebugTokenSource.MANUAL, afterSave.debugTokenSource)
        assertTrue(afterSave.hasStoredDebugToken)
        assertTrue(afterSave.requiresProcessRestart)
        assertFalse(afterSave.toString().contains(sampleRegisteredToken))

        // Inline feedback banner and Restart button appear directly below Save button
        composeTestRule.onNodeWithTag("debug_token_feedback_banner").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("restart_app_for_debug_token_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()
        assertTrue(restartTriggered)

        // Before cold restart, both probeAppCheckToken and YaFatouAiService block stale in-memory token use
        val probeBeforeRestart = com.example.core.probeAppCheckToken(forceRefresh = true)
        assertTrue(probeBeforeRestart is com.example.core.AppCheckProbeResult.Failure)
        val probeReport = (probeBeforeRestart as com.example.core.AppCheckProbeResult.Failure).report
        assertEquals("DebugTokenRestartRequired", probeReport.technicalSummary)

        var serviceBlocked = false
        try {
            YaFatouAiService().verifyFirebaseAiConfig()
        } catch (e: IllegalStateException) {
            serviceBlocked = e.message?.contains("redémarrage", ignoreCase = true) == true
        }
        assertTrue(serviceBlocked)

        // Simulate real cold process restart: token persists and becomes active with requiresProcessRestart=false
        com.example.core.resetAppCheckProcessStateForTest()
        com.example.core.configureAppCheck(context, null)
        val afterRestart = AppCheckRuntimeState.getSnapshot()
        assertEquals(com.example.core.DebugTokenSource.MANUAL, afterRestart.debugTokenSource)
        assertTrue(afterRestart.hasStoredDebugToken)
        assertFalse(afterRestart.requiresProcessRestart)
        // Gemini config check now passes cleanly
        YaFatouAiService().verifyFirebaseAiConfig()

        // Clean up test token and state
        com.example.core.clearStoredDebugAppCheckToken(context)
        com.example.core.resetAppCheckProcessStateForTest()
    }

    @Test
    fun autoGeneratedDebugTokenIsNotReportedAsManualAndInvalidFormatsRejected() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val debugPrefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        val metaPrefs = context.getSharedPreferences("yafatou_appcheck_meta", Context.MODE_PRIVATE)

        // Simulate SDK auto-generating a random UUID without user/Intent metadata
        com.example.core.clearStoredDebugAppCheckToken(context)
        metaPrefs.edit().clear().commit()
        val autoUuid = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        debugPrefs.edit()
            .putString("com.google.firebase.appcheck.debug.DEBUG_SECRET", autoUuid)
            .commit()
        com.example.core.resetAppCheckProcessStateForTest()
        com.example.core.configureAppCheck(context, null)

        val autoDiag = AppCheckRuntimeState.getSnapshot()
        assertTrue(autoDiag.hasStoredDebugToken)
        assertEquals(com.example.core.DebugTokenSource.AUTO_GENERATED, autoDiag.debugTokenSource)
        assertTrue(autoDiag.debugTokenSource.label.contains("Auto-généré", ignoreCase = true))
        assertTrue(autoDiag.providerInstalled.contains("Debug", ignoreCase = true))

        // Invalid formats are rejected with explicit reasons without overwriting stored secret
        val emptyRes = com.example.core.saveDebugAppCheckTokenDetailed(context, "   ")
        assertTrue(emptyRes is com.example.core.DebugTokenSaveResult.Invalid)
        val prefixRes = com.example.core.saveDebugAppCheckTokenDetailed(
            context,
            "Firebase App Check debug token: $autoUuid"
        )
        assertTrue(prefixRes is com.example.core.DebugTokenSaveResult.Invalid)
        val quotesRes = com.example.core.saveDebugAppCheckTokenDetailed(context, "\"$autoUuid\"")
        assertTrue(quotesRes is com.example.core.DebugTokenSaveResult.Invalid)
        val spaceRes = com.example.core.saveDebugAppCheckTokenDetailed(context, "1111 2222 3333 4444")
        assertTrue(spaceRes is com.example.core.DebugTokenSaveResult.Invalid)
        val shortRes = com.example.core.saveDebugAppCheckTokenDetailed(context, "12345")
        assertTrue(shortRes is com.example.core.DebugTokenSaveResult.Invalid)

        assertEquals(autoUuid, debugPrefs.getString("com.google.firebase.appcheck.debug.DEBUG_SECRET", null))

        // Clean up
        com.example.core.clearStoredDebugAppCheckToken(context)
        com.example.core.resetAppCheckProcessStateForTest()
    }

    @Test
    fun rotationDuringFirstLaunchAdoptsAutoGeneratedTokenWithoutFalseRestart() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val persistenceKey = FirebaseApp.getInstance().persistenceKey
        val debugPrefs = context.getSharedPreferences(
            "com.google.firebase.appcheck.debug.store.$persistenceKey",
            Context.MODE_PRIVATE
        )
        val metaPrefs = context.getSharedPreferences("yafatou_appcheck_meta", Context.MODE_PRIVATE)

        // Launch #1 with no pre-saved secret
        com.example.core.clearStoredDebugAppCheckToken(context)
        metaPrefs.edit().clear().commit()
        com.example.core.resetAppCheckProcessStateForTest()
        com.example.core.configureAppCheck(context, null)
        assertFalse(AppCheckRuntimeState.getSnapshot().requiresProcessRestart)

        // SDK generates a random UUID on a background thread during launch #1
        val sdkUuid = "99998888-7777-6666-5555-444433332222"
        debugPrefs.edit()
            .putString("com.google.firebase.appcheck.debug.DEBUG_SECRET", sdkUuid)
            .commit()

        // Screen rotation calls configureAppCheck() again in the same process
        com.example.core.configureAppCheck(context, null)
        val rotated = AppCheckRuntimeState.getSnapshot()
        assertEquals(com.example.core.DebugTokenSource.AUTO_GENERATED, rotated.debugTokenSource)
        assertFalse(rotated.requiresProcessRestart)
        // Gemini config check must NOT be falsely blocked
        YaFatouAiService().verifyFirebaseAiConfig()

        // Clean up
        com.example.core.clearStoredDebugAppCheckToken(context)
        com.example.core.resetAppCheckProcessStateForTest()
    }
}

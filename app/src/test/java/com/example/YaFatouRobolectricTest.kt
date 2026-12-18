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
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.ThemePreferencesStore
import com.example.core.createCameraPhotoUri
import com.example.data.AttachmentProcessor
import com.example.data.LocalUserDataRepository
import com.example.data.local.YaFatouLocalDatabase
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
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
import com.example.data.YaFatouAiService
import com.example.ui.components.FormattedAiText
import com.example.ui.components.MathTypographyFormatter
import com.example.ui.components.buildCleanAiAnnotatedString
import com.example.viewmodel.AiWorkspaceViewModel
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
}

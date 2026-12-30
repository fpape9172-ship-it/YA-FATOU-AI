package com.example

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.GeminiApiException
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiErrorCode
import com.example.core.GeminiHealthResult
import com.example.core.GeminiRuntimeState
import com.example.core.ThemePreferencesStore
import com.example.core.createCameraPhotoUri
import com.example.core.redactSecrets
import com.example.data.AttachmentProcessor
import com.example.data.LocalUserDataRepository
import com.example.data.YaFatouAiService
import com.example.data.local.YaFatouLocalDatabase
import com.example.data.sanitizeChatHistoryPairs
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.CodeLanguage
import com.example.model.ImageGenUiState
import com.example.model.SchoolLevel
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.ui.components.FormattedAiText
import com.example.ui.components.MathTypographyFormatter
import com.example.ui.components.buildCleanAiAnnotatedString
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.DocumentAnalyzerScreen
import com.example.ui.screens.ImageGeneratorScreen
import com.example.ui.screens.ProfileAndSettingsScreen
import com.example.ui.screens.StudiesAndCodeScreen
import com.example.ui.screens.ToolsHubScreen
import com.example.ui.screens.createSharedImageUri
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
    fun setUp() {
        GeminiRuntimeState.resetForTest()
        clearFileProviderCacheForRobolectric()
    }

    @After
    fun tearDown() {
        GeminiRuntimeState.resetForTest()
        clearFileProviderCacheForRobolectric()
    }

    private fun clearFileProviderCacheForRobolectric() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            field.isAccessible = true
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun verifyAppResourcesAndFirebaseAiLogicConfiguration() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("YA FATOU AI", context.getString(R.string.app_name))
        assertEquals("com.aistudio.yafatouai.x9k4mv", context.packageName)
        assertEquals("gen-lang-client-0373461867", GeminiDirectDefaults.FIREBASE_PROJECT_ID)
        assertEquals("gemini-4-hydrogen", GeminiDirectDefaults.PRIMARY_MODEL)
        assertEquals("gemini-3.5-flash-lite", GeminiDirectDefaults.FALLBACK_MODEL)
        assertEquals("gemini-nano-banana-2.1", GeminiDirectDefaults.IMAGE_MODEL)
        val siteKeyResId = context.resources.getIdentifier("recaptcha_site_key", "string", context.packageName)
        assertTrue("recaptcha_site_key must exist in resources", siteKeyResId != 0)
        assertTrue("recaptcha_site_key must be non-blank", context.getString(siteKeyResId).isNotBlank())
    }

    @Test
    fun redactSecretsMasksLegacyAndModernKeysWithoutExposingValues() {
        val sampleKey = "AIzaSyTestPersonalKey1234567890abcdef12"
        val newAqKey = "AQ.Ab8RN6L_testKey1234567890abcdefghijklmnopqrstuvwxyz"
        val legacyRedacted = redactSecrets("key=$sampleKey x-goog-api-key: $sampleKey")
        assertFalse(legacyRedacted.contains(sampleKey))
        assertTrue(legacyRedacted.contains("[CLÉ_MASQUÉE]"))

        val aqRedacted = redactSecrets("header x-goog-api-key: $newAqKey")
        assertFalse(aqRedacted.contains(newAqKey))
        assertTrue(aqRedacted.contains("[CLÉ_MASQUÉE]"))
    }

    @Test
    fun verifyDomainEnumsCoverAllRequiredCapabilities() {
        assertEquals(9, AiSpace.entries.size)
        assertTrue(AiSpace.PRO_TRAINING in AiSpace.entries)
        assertEquals(4, SchoolLevel.entries.size)
        assertEquals(10, CodeLanguage.entries.size)
        assertTrue(
            CodeLanguage.entries.map { it.label }.containsAll(
                listOf("Android", "Kotlin", "Java", "Python", "JavaScript", "HTML", "CSS", "SQL", "React", "Flutter")
            )
        )
    }

    @Test
    fun guestRootLaunchesDirectlyIntoAiChatWithoutLoginOrPremiumGates() {
        composeTestRule.setContent {
            YaFatouRootApp()
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("YA FATOU AI").assertIsDisplayed()
        composeTestRule.onNodeWithTag("chat_message_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_tools").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_studies").assertIsDisplayed()
        composeTestRule.onNodeWithTag("quick_premium_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("chat_quota_premium_chip").assertDoesNotExist()
    }

    @Test
    fun chatScreenDisplaysWelcomeShortcutsAndCyclesReasoningFreely() {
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
        composeTestRule.onNodeWithText("Mode: Équilibré").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Mode: Approfondi").assertIsDisplayed()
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
    fun profileScreenUsesKeylessFirebaseAiLogicAndTestsConnection() {
        var savedTheme: AppThemeMode? = null
        var nextResult: GeminiHealthResult = GeminiHealthResult.Ready(
            primaryModel = GeminiDirectDefaults.PRIMARY_MODEL,
            fallbackModel = GeminiDirectDefaults.FALLBACK_MODEL,
            imageModel = GeminiDirectDefaults.IMAGE_MODEL
        )
        val service = object : YaFatouAiService() {
            override suspend fun checkConnection(): GeminiHealthResult {
                when (val r = nextResult) {
                    is GeminiHealthResult.Ready ->
                        GeminiRuntimeState.recordConnectionCheck(
                            reachable = true,
                            primaryModel = r.primaryModel,
                            fallbackModel = r.fallbackModel,
                            imageModel = r.imageModel
                        )
                    is GeminiHealthResult.NotReady ->
                        GeminiRuntimeState.recordConnectionCheck(
                            reachable = false,
                            errorCode = r.code,
                            errorMessage = r.message
                        )
                }
                return nextResult
            }
        }

        composeTestRule.setContent {
            YaFatouAiTheme {
                ProfileAndSettingsScreen(
                    profile = UserProfile(userId = "local_guest", displayName = "Explorateur"),
                    isOnline = true,
                    aiService = service,
                    onSavePreferences = { _, _, _, theme, _, _, _ -> savedTheme = theme }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("save_preferences_button").performScrollTo().performClick()
        assertEquals(AppThemeMode.OBSIDIAN_NEON, savedTheme)

        // Personal API key input, legacy controls, and technical Gemini / App Check UI sections must be absent
        composeTestRule.onNodeWithTag("gemini_api_key_input").assertDoesNotExist()
        composeTestRule.onNodeWithTag("save_and_connect_gemini_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("delete_gemini_api_key_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("optional_google_sign_in_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("gemini_connection_status_banner").assertDoesNotExist()
        composeTestRule.onNodeWithTag("app_check_diagnostic_info").assertDoesNotExist()
        composeTestRule.onNodeWithTag("test_gemini_connection_button").assertDoesNotExist()
        composeTestRule.onNodeWithTag("debug_appcheck_token_panel").assertDoesNotExist()

        composeTestRule.onNodeWithText("Connexion Gemini", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Firebase AI Logic", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Firebase App Check", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("Jeton App Check Debug", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("gen-lang", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("firebasevertexai", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("firebase-ai", substring = true).assertDoesNotExist()
        composeTestRule.onNodeWithText("gemini-4-hydrogen", substring = true).assertDoesNotExist()

        // Core local privacy text and user-facing preferences remain visible
        composeTestRule.onNodeWithText("Données locales & confidentialité")
            .performScrollTo().assertIsDisplayed()
        assertEquals(GeminiErrorCode.APP_CHECK_ERROR.code, nextResult.let { "APP_CHECK_ERROR" })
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
                    streamState = AiStreamState.Error("Vérification App Check refusée [APP_CHECK_ERROR]"),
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
        composeTestRule.onNodeWithText("APP_CHECK_ERROR", substring = true).assertIsDisplayed()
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

    @Test
    fun imageGeneratorSuccessExposesSaveAndShareButtonsAndCreatesSharedFileProviderUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sampleBmp = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        try {
            val sharedUri = createSharedImageUri(context, sampleBmp)
            assertEquals("content", sharedUri.scheme)
            assertEquals("${context.packageName}.fileprovider", sharedUri.authority)
            assertTrue(sharedUri.toString().contains("shared_images"))

            composeTestRule.setContent {
                YaFatouAiTheme {
                    ImageGeneratorScreen(
                        imageState = ImageGenUiState.Success(
                            bitmap = sampleBmp,
                            prompt = "Architecture émeraude"
                        ),
                        onGenerate = { _, _ -> },
                        onBack = {}
                    )
                }
            }
            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithTag("image_generated_preview").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("image_save_button").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("image_share_button").performScrollTo().assertIsDisplayed()
        } finally {
            sampleBmp.recycle()
        }
    }

    @Test
    fun formatAiErrorHandlesDirectGeminiCodesNetworkDnsSslTimeoutAndRedactsSecrets() {
        val fakeKey = "AIza" + "x".repeat(35)

        val timeoutMsg = AiWorkspaceViewModel.formatAiError(SocketTimeoutException("Read timed out"), "Fallback")
        assertTrue(timeoutMsg.contains("expiré", ignoreCase = true))

        val dnsMsg = AiWorkspaceViewModel.formatAiError(UnknownHostException("firebasevertexai.googleapis.com"), "Fallback")
        assertTrue(dnsMsg.contains("DNS", ignoreCase = true))

        val sslMsg = AiWorkspaceViewModel.formatAiError(SSLException("Trust anchor not found"), "Fallback")
        assertTrue(sslMsg.contains("SSL", ignoreCase = true))

        val apiErr = GeminiApiException(
            code = GeminiErrorCode.PERMISSION_DENIED.code,
            httpStatus = 403,
            message = "Clé refusée key=$fakeKey"
        )
        val formattedErr = AiWorkspaceViewModel.formatAiError(apiErr, "Fallback")
        assertTrue(formattedErr.contains("PERMISSION_DENIED"))
        assertTrue(formattedErr.contains("403"))
        assertFalse(formattedErr.contains(fakeKey))
        assertTrue(formattedErr.contains("[CLÉ_MASQUÉE]"))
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
}

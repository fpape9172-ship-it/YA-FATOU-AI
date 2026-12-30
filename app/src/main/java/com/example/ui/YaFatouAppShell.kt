package com.example.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.core.AdConsentUiState
import com.example.core.AdMobConfig
import com.example.core.AdMobDiagnosticState
import com.example.core.AdMobManager
import com.example.core.VocationalProgressStore
import com.example.data.YaFatouAiService
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.model.VocationalProgressSnapshot
import com.example.ui.components.AdMobAdaptiveBanner
import com.example.ui.components.ConnectionStatusBanner
import com.example.ui.components.YaFatouBrandBadge
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.DocumentAnalyzerScreen
import com.example.ui.screens.HistoryAndFavoritesScreen
import com.example.ui.screens.ImageGeneratorScreen
import com.example.ui.screens.ProfileAndSettingsScreen
import com.example.ui.screens.StudiesAndCodeScreen
import com.example.ui.screens.ToolsHubScreen
import com.example.ui.screens.TranslatorScreen
import com.example.ui.screens.VocationalTrainingScreen
import com.example.ui.screens.VoiceAssistantScreen
import com.example.ui.screens.WebSearchScreen
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalYaFatouGlow
import com.example.viewmodel.AiWorkspaceViewModel
import com.example.viewmodel.UserDataViewModel
import kotlinx.coroutines.launch

const val ROUTE_CHAT = "chat"
const val ROUTE_TOOLS = "tools"
const val ROUTE_STUDIES = "studies"
const val ROUTE_HISTORY = "history"
const val ROUTE_PROFILE = "profile"

const val ROUTE_TOOL_IMAGE = "tool_image"
const val ROUTE_TOOL_VOICE = "tool_voice"
const val ROUTE_TOOL_TRANSLATE = "tool_translate"
const val ROUTE_TOOL_WEB = "tool_web"
const val ROUTE_TOOL_DOCS = "tool_docs"
const val ROUTE_TOOL_PRO_TRAINING = "tool_pro_training"

private data class TopTabItem(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val topTabs = listOf(
    TopTabItem(ROUTE_CHAT, "Chat", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome, "nav_chat"),
    TopTabItem(ROUTE_TOOLS, "Studios", Icons.Filled.Build, Icons.Outlined.Build, "nav_tools"),
    TopTabItem(ROUTE_STUDIES, "Études", Icons.Filled.School, Icons.Outlined.School, "nav_studies"),
    TopTabItem(ROUTE_HISTORY, "Archives", Icons.Filled.Bookmarks, Icons.Outlined.Bookmarks, "nav_history"),
    TopTabItem(ROUTE_PROFILE, "Profil", Icons.Filled.Person, Icons.Outlined.Person, "nav_profile")
)

@Composable
fun YaFatouAppShell(
    sessionKey: String,
    userDataViewModel: UserDataViewModel,
    aiViewModel: AiWorkspaceViewModel,
    aiService: YaFatouAiService,
    adMobManager: AdMobManager? = null,
    onRetryAdConsent: (String?) -> Unit = {},
    onOpenAdPrivacyOptions: () -> Unit = {},
    onThemeChanged: (AppThemeMode) -> Unit
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val glow = LocalYaFatouGlow.current

    val isOnline by userDataViewModel.isOnline.collectAsStateWithLifecycle()
    val statusBanner by userDataViewModel.statusBanner.collectAsStateWithLifecycle()
    val profileUiState by userDataViewModel.userProfileState.collectAsStateWithLifecycle()
    val conversationsState by userDataViewModel.conversationsState.collectAsStateWithLifecycle()
    val activeConversationId by userDataViewModel.activeConversationId.collectAsStateWithLifecycle()
    val activeMessagesState by userDataViewModel.activeMessagesState.collectAsStateWithLifecycle()
    val favoritesState by userDataViewModel.favoritesState.collectAsStateWithLifecycle()
    val searchHistoryState by userDataViewModel.searchHistoryState.collectAsStateWithLifecycle()

    val context = LocalContext.current
    val appContext = context.applicationContext
    val shellScope = rememberCoroutineScope()
    val vocationalProgressStore = remember(appContext) { VocationalProgressStore(appContext) }
    val vocationalProgress by vocationalProgressStore.progressFlow.collectAsStateWithLifecycle(
        initialValue = VocationalProgressSnapshot()
    )

    val chatStreamState by aiViewModel.chatStreamState.collectAsStateWithLifecycle()
    val webSearchState by aiViewModel.webSearchState.collectAsStateWithLifecycle()
    val webSearchBundle by aiViewModel.webSearchBundle.collectAsStateWithLifecycle()
    val studyState by aiViewModel.studyState.collectAsStateWithLifecycle()
    val vocationalState by aiViewModel.vocationalState.collectAsStateWithLifecycle()
    val codeState by aiViewModel.codeState.collectAsStateWithLifecycle()
    val translateState by aiViewModel.translateState.collectAsStateWithLifecycle()
    val docAnalyzerState by aiViewModel.docAnalyzerState.collectAsStateWithLifecycle()
    val voiceAssistantState by aiViewModel.voiceAssistantState.collectAsStateWithLifecycle()
    val imageGenState by aiViewModel.imageGenState.collectAsStateWithLifecycle()
    val imageDraftReferenceBitmap by aiViewModel.imageDraftReferenceBitmap.collectAsStateWithLifecycle()
    val imageDraftPrompt by aiViewModel.imageDraftPrompt.collectAsStateWithLifecycle()
    val imageDraftStyle by aiViewModel.imageDraftStyle.collectAsStateWithLifecycle()

    val isListening by aiViewModel.voiceManager.isListening.collectAsStateWithLifecycle()
    val partialTranscript by aiViewModel.voiceManager.partialTranscript.collectAsStateWithLifecycle()
    val isSpeaking by aiViewModel.voiceManager.isSpeaking.collectAsStateWithLifecycle()
    val voiceError by aiViewModel.voiceManager.voiceError.collectAsStateWithLifecycle()

    val fallbackConsentFlow = remember { kotlinx.coroutines.flow.MutableStateFlow(AdConsentUiState()) }
    val adConsentState by (adMobManager?.state ?: fallbackConsentFlow).collectAsStateWithLifecycle()

    val profile = (profileUiState as? UiState.Success)?.data ?: UserProfile(userId = sessionKey)

    LaunchedEffect(profile.themeMode) {
        val mode = AppThemeMode.entries.firstOrNull { it.name == profile.themeMode }
        if (mode != null) onThemeChanged(mode)
    }

    LaunchedEffect(statusBanner) {
        val msg = statusBanner
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            userDataViewModel.clearBanner()
        }
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val currentRoute = currentDestination?.route ?: ROUTE_CHAT

    var wasOnlineForAdRetry by remember { mutableStateOf(isOnline) }
    LaunchedEffect(
        isOnline,
        currentRoute,
        adConsentState.canRequestAds,
        adConsentState.isMobileAdsInitialized
    ) {
        val recoveredOnline = !wasOnlineForAdRetry && isOnline
        wasOnlineForAdRetry = isOnline
        if (isOnline && profileUiState !is UiState.Loading) {
            val needsInitRetry = adConsentState.canRequestAds && !adConsentState.isMobileAdsInitialized
            val needsConsentRetry = !adConsentState.canRequestAds && (recoveredOnline || currentRoute == ROUTE_CHAT)
            if (needsInitRetry || needsConsentRetry) {
                onRetryAdConsent((profileUiState as? UiState.Success)?.data?.schoolLevel)
            }
        }
    }

    fun navigateTopTab(route: String) {
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openToolRoute(space: AiSpace) {
        val route = when (space) {
            AiSpace.IMAGE -> ROUTE_TOOL_IMAGE
            AiSpace.VOICE -> ROUTE_TOOL_VOICE
            AiSpace.TRANSLATE -> ROUTE_TOOL_TRANSLATE
            AiSpace.WEB -> ROUTE_TOOL_WEB
            AiSpace.DOCS -> ROUTE_TOOL_DOCS
            AiSpace.PRO_TRAINING -> ROUTE_TOOL_PRO_TRAINING
            AiSpace.STUDIES, AiSpace.CODE -> ROUTE_STUDIES
            AiSpace.CHAT -> ROUTE_CHAT
        }
        navController.navigate(route) { launchSingleTop = true }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWideScreen = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            contentWindowInsets = WindowInsets.navigationBars,
            bottomBar = {
                if (!isWideScreen) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 4.dp
                    ) {
                        topTabs.forEach { item ->
                            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true ||
                                (item.route == ROUTE_TOOLS && currentRoute.startsWith("tool_"))
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigateTopTab(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = glow.neonAccent,
                                    selectedTextColor = glow.neonAccent,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .displayCutoutPadding()
            ) {
                if (isWideScreen) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier
                            .fillMaxHeight()
                            .statusBarsPadding()
                    ) {
                        Spacer(modifier = Modifier.size(12.dp))
                        topTabs.forEach { item ->
                            val selected = currentDestination?.hierarchy?.any { it.route == item.route } == true ||
                                (item.route == ROUTE_TOOLS && currentRoute.startsWith("tool_"))
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigateTopTab(item.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = item.label
                                    )
                                },
                                label = { Text(item.label) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = glow.neonAccent,
                                    selectedTextColor = glow.neonAccent,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .statusBarsPadding(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Futuristic Brand Top Bar with Quick Navigation Shortcuts
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, glow.cardBorder)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            YaFatouBrandBadge(
                                subtitle = when (currentRoute) {
                                    ROUTE_TOOL_IMAGE -> "Studio Images"
                                    ROUTE_TOOL_VOICE -> "Assistant Vocal"
                                    ROUTE_TOOL_TRANSLATE -> "Traducteur"
                                    ROUTE_TOOL_WEB -> "Web Temps Réel"
                                    ROUTE_TOOL_DOCS -> "Docs & Médias"
                                    ROUTE_TOOL_PRO_TRAINING -> "Formation Professionnelle"
                                    ROUTE_STUDIES -> "Études & Code"
                                    ROUTE_HISTORY -> "Historique & Favoris"
                                    ROUTE_PROFILE -> "Profil & Paramètres"
                                    else -> if (isOnline) "En ligne · Gratuit" else "Hors ligne"
                                }
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { openToolRoute(AiSpace.WEB) },
                                    modifier = Modifier.testTag("quick_web_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Public,
                                        contentDescription = "Accès rapide Recherche Web",
                                        tint = glow.neonAccent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                IconButton(
                                    onClick = { openToolRoute(AiSpace.VOICE) },
                                    modifier = Modifier.testTag("quick_voice_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Mic,
                                        contentDescription = "Accès rapide Assistant Vocal",
                                        tint = glow.neonAccent,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                            }
                        }
                    }

                    // Anchored Adaptive AdMob Banner strictly below the YA FATOU AI header
                    val isProfileBusy = profileUiState is UiState.Loading || profileUiState is UiState.Error
                    val isMessagesBusy = activeMessagesState is UiState.Loading || activeMessagesState is UiState.Error
                    val isChatBusy = chatStreamState is AiStreamState.Loading ||
                        chatStreamState is AiStreamState.Streaming ||
                        chatStreamState is AiStreamState.Error
                    val isBannerVisible = AdMobConfig.shouldDisplayBannerAd(
                        currentRoute = currentRoute,
                        mainRoute = ROUTE_CHAT,
                        isOnline = isOnline,
                        canRequestAds = adConsentState.canRequestAds,
                        isProfileLoadingOrError = isProfileBusy,
                        isMessagesLoadingOrError = isMessagesBusy,
                        isChatBusyOrError = isChatBusy
                    )
                    val shouldMountAdView = currentRoute == ROUTE_CHAT &&
                        isOnline &&
                        adConsentState.canRequestAds &&
                        adConsentState.isMobileAdsInitialized
                    val hideStatusPair = AdMobConfig.resolveBannerHideStatus(
                        currentRoute = currentRoute,
                        mainRoute = ROUTE_CHAT,
                        isOnline = isOnline,
                        canRequestAds = adConsentState.canRequestAds,
                        isMobileAdsInitialized = adConsentState.isMobileAdsInitialized,
                        isProfileLoadingOrError = isProfileBusy,
                        isMessagesLoadingOrError = isMessagesBusy,
                        isChatBusyOrError = isChatBusy,
                        consentErrorMessage = adConsentState.lastErrorMessage
                    )
                    LaunchedEffect(
                        currentRoute,
                        shouldMountAdView,
                        isBannerVisible,
                        isOnline,
                        adConsentState.canRequestAds,
                        adConsentState.isMobileAdsInitialized,
                        adConsentState.lastErrorMessage,
                        hideStatusPair?.first,
                        hideStatusPair?.second
                    ) {
                        AdMobDiagnosticState.recordGatingState(
                            hideStatus = hideStatusPair?.first,
                            hideReason = hideStatusPair?.second,
                            isOnline = isOnline,
                            canRequestAds = adConsentState.canRequestAds,
                            isMobileAdsInitialized = adConsentState.isMobileAdsInitialized,
                            isBannerVisible = isBannerVisible,
                            shouldMountAdView = shouldMountAdView,
                            umpError = adConsentState.lastErrorMessage
                        )
                        if (currentRoute == ROUTE_CHAT && !shouldMountAdView) {
                            android.util.Log.i(
                                AdMobManager.TAG,
                                "Banner gated (${hideStatusPair?.first?.name}: ${hideStatusPair?.second ?: "unknown"})."
                            )
                        }
                    }
                    AdMobAdaptiveBanner(
                        shouldMountAdView = shouldMountAdView,
                        isBannerVisible = isBannerVisible,
                        isOnline = isOnline
                    )

                    ConnectionStatusBanner(
                        isOnline = isOnline,
                        useEmeraldPalette = currentRoute == ROUTE_TOOL_PRO_TRAINING
                    )

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .widthIn(max = 960.dp)
                            .fillMaxWidth()
                    ) {
                        NavHost(
                            navController = navController,
                            startDestination = ROUTE_CHAT,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            composable(ROUTE_CHAT) {
                                val history = (activeMessagesState as? UiState.Success)?.data.orEmpty()
                                ChatScreen(
                                    profile = profile,
                                    activeConversationId = activeConversationId,
                                    messagesState = activeMessagesState,
                                    streamState = chatStreamState,
                                    isListening = isListening,
                                    isSpeaking = isSpeaking,
                                    onSendTurn = { text, attachment, useWeb, autoRead, mode ->
                                        aiViewModel.sendChatTurn(
                                            existingConversationId = activeConversationId,
                                            history = history,
                                            userInput = text,
                                            attachment = attachment,
                                            useWebSearch = useWeb,
                                            autoReadAloud = autoRead,
                                            language = profile.language,
                                            reasoningMode = mode,
                                            onConversationCreated = { newId ->
                                                userDataViewModel.selectConversation(newId)
                                            }
                                        )
                                    },
                                    onNewConversation = {
                                        aiViewModel.onNewConversationStarted()
                                        userDataViewModel.selectConversation(null)
                                    },
                                    onOpenSpace = { space ->
                                        if (space == AiSpace.CHAT) {
                                            navigateTopTab(ROUTE_CHAT)
                                        } else {
                                            openToolRoute(space)
                                        }
                                    },
                                    onStartVoiceDictation = { onResult ->
                                        aiViewModel.voiceManager.startListening(
                                            languageTag = if (profile.language == "en") "en-US" else "fr-FR",
                                            onFinalResult = onResult
                                        )
                                    },
                                    onStopVoiceDictation = { aiViewModel.voiceManager.stopListening() },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content ->
                                        userDataViewModel.saveFavorite(title, content, AiSpace.CHAT)
                                    },
                                    onRetryReset = { aiViewModel.resetChatStreamState() },
                                    onRetryLastTurn = { aiViewModel.retryLastChatTurn() }
                                )
                            }

                            composable(ROUTE_TOOLS) {
                                ToolsHubScreen(
                                    isWideScreen = isWideScreen,
                                    onSelectTool = { space -> openToolRoute(space) }
                                )
                            }

                            composable(ROUTE_STUDIES) {
                                StudiesAndCodeScreen(
                                    profile = profile,
                                    studyState = studyState,
                                    codeState = codeState,
                                    isSpeaking = isSpeaking,
                                    onRunStudy = { topic, subject, level, mode ->
                                        aiViewModel.runStudyRequest(
                                            topic = topic,
                                            subject = subject,
                                            level = level,
                                            mode = mode,
                                            language = profile.language,
                                            autoReadAloud = profile.autoReadAloud
                                        )
                                    },
                                    onRunCode = { prompt, lang, taskMode ->
                                        aiViewModel.runCodeAssistant(
                                            requestText = prompt,
                                            codeLanguage = lang,
                                            taskMode = taskMode,
                                            userLanguage = profile.language
                                        )
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content, space ->
                                        userDataViewModel.saveFavorite(title, content, space)
                                    },
                                    onRunCodeWithDepth = { prompt, lang, taskMode, deep ->
                                        aiViewModel.runCodeAssistant(
                                            requestText = prompt,
                                            codeLanguage = lang,
                                            taskMode = taskMode,
                                            userLanguage = profile.language,
                                            deepReasoning = deep
                                        )
                                    }
                                )
                            }

                            composable(ROUTE_HISTORY) {
                                HistoryAndFavoritesScreen(
                                    conversationsState = conversationsState,
                                    searchesState = searchHistoryState,
                                    favoritesState = favoritesState,
                                    isSpeaking = isSpeaking,
                                    onOpenConversation = { convId ->
                                        userDataViewModel.selectConversation(convId)
                                        navigateTopTab(ROUTE_CHAT)
                                    },
                                    onDeleteConversation = { convId ->
                                        userDataViewModel.deleteConversation(convId)
                                    },
                                    onDeleteSearch = { searchId ->
                                        userDataViewModel.deleteSearchHistory(searchId)
                                    },
                                    onDeleteFavorite = { favId ->
                                        userDataViewModel.deleteFavorite(favId)
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() }
                                )
                            }

                            composable(ROUTE_PROFILE) {
                                ProfileAndSettingsScreen(
                                    profile = profile,
                                    isOnline = isOnline,
                                    aiService = aiService,
                                    isAdPrivacyOptionsRequired = adConsentState.isPrivacyOptionsRequired,
                                    onOpenAdPrivacyOptions = onOpenAdPrivacyOptions,
                                    onRetryAdDiagnostic = {
                                        onRetryAdConsent(profile.schoolLevel)
                                        AdMobDiagnosticState.requestBannerReload()
                                    },
                                    onSavePreferences = { name, lang, level, theme, webDef, autoTts, reasoning ->
                                        onThemeChanged(theme)
                                        userDataViewModel.updateUserPreferences(
                                            displayName = name,
                                            language = lang,
                                            schoolLevel = level,
                                            themeMode = theme,
                                            webSearchDefault = webDef,
                                            autoReadAloud = autoTts,
                                            reasoningMode = reasoning
                                        )
                                    }
                                )
                            }

                            composable(ROUTE_TOOL_IMAGE) {
                                ImageGeneratorScreen(
                                    imageState = imageGenState,
                                    onGenerate = { prompt, refBmp ->
                                        aiViewModel.generateAiImage(
                                            prompt = prompt,
                                            referenceBitmap = refBmp
                                        )
                                    },
                                    onBack = { navController.popBackStack() },
                                    initialReferenceBitmap = imageDraftReferenceBitmap,
                                    onReferenceBitmapChanged = { bmp ->
                                        aiViewModel.updateImageDraftReferenceBitmap(bmp)
                                    },
                                    initialPrompt = imageDraftPrompt,
                                    onPromptChanged = { p ->
                                        aiViewModel.updateImageDraftPrompt(p)
                                    },
                                    initialStyle = imageDraftStyle,
                                    onStyleChanged = { s ->
                                        aiViewModel.updateImageDraftStyle(s)
                                    }
                                )
                            }

                            composable(ROUTE_TOOL_VOICE) {
                                VoiceAssistantScreen(
                                    language = profile.language,
                                    isListening = isListening,
                                    partialTranscript = partialTranscript,
                                    isSpeaking = isSpeaking,
                                    voiceError = voiceError,
                                    voiceResponseState = voiceAssistantState,
                                    onStartListening = { onResult ->
                                        aiViewModel.voiceManager.startListening(
                                            languageTag = if (profile.language == "en") "en-US" else "fr-FR",
                                            onFinalResult = onResult
                                        )
                                    },
                                    onStopListening = { aiViewModel.voiceManager.stopListening() },
                                    onAskVoice = { query, autoSpeak ->
                                        aiViewModel.askVoiceAssistant(query, profile.language, autoSpeak)
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content ->
                                        userDataViewModel.saveFavorite(title, content, AiSpace.VOICE)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(ROUTE_TOOL_TRANSLATE) {
                                TranslatorScreen(
                                    translateState = translateState,
                                    isListening = isListening,
                                    isSpeaking = isSpeaking,
                                    onTranslate = { text, src, tgt ->
                                        aiViewModel.translateText(text, src, tgt, profile.autoReadAloud)
                                    },
                                    onStartDictation = { onResult ->
                                        aiViewModel.voiceManager.startListening(
                                            languageTag = if (profile.language == "en") "en-US" else "fr-FR",
                                            onFinalResult = onResult
                                        )
                                    },
                                    onStopDictation = { aiViewModel.voiceManager.stopListening() },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content ->
                                        userDataViewModel.saveFavorite(title, content, AiSpace.TRANSLATE)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(ROUTE_TOOL_WEB) {
                                WebSearchScreen(
                                    webSearchState = webSearchState,
                                    webBundle = webSearchBundle,
                                    isSpeaking = isSpeaking,
                                    onRunSearch = { q ->
                                        aiViewModel.runWebSearch(q, profile.language, profile.autoReadAloud)
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content ->
                                        userDataViewModel.saveFavorite(title, content, AiSpace.WEB)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(ROUTE_TOOL_DOCS) {
                                DocumentAnalyzerScreen(
                                    docState = docAnalyzerState,
                                    isSpeaking = isSpeaking,
                                    onAnalyze = { att, instr ->
                                        aiViewModel.analyzeDocument(
                                            attachment = att,
                                            instruction = instr,
                                            language = profile.language,
                                            autoReadAloud = profile.autoReadAloud
                                        )
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content ->
                                        userDataViewModel.saveFavorite(title, content, AiSpace.DOCS)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }

                            composable(ROUTE_TOOL_PRO_TRAINING) {
                                VocationalTrainingScreen(
                                    vocationalState = vocationalState,
                                    progress = vocationalProgress,
                                    isSpeaking = isSpeaking,
                                    onRunTraining = { domain, level, activity, framework, topic ->
                                        aiViewModel.runVocationalTraining(
                                            domain = domain,
                                            level = level,
                                            activity = activity,
                                            framework = framework,
                                            topic = topic,
                                            language = profile.language,
                                            autoReadAloud = profile.autoReadAloud,
                                            onCompleted = {
                                                shellScope.launch {
                                                    vocationalProgressStore.markActivityCompleted(domain, level, activity)
                                                }
                                            }
                                        )
                                    },
                                    onToggleCompleted = { domain, level, activity ->
                                        shellScope.launch {
                                            vocationalProgressStore.toggleActivityCompleted(domain, level, activity)
                                        }
                                    },
                                    onResetProgress = {
                                        shellScope.launch {
                                            vocationalProgressStore.resetProgress()
                                        }
                                    },
                                    onSpeak = { txt -> aiViewModel.voiceManager.speak(txt, profile.language) },
                                    onStopSpeak = { aiViewModel.voiceManager.stopSpeaking() },
                                    onSaveFavorite = { title, content, space ->
                                        userDataViewModel.saveFavorite(title, content, space)
                                    },
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

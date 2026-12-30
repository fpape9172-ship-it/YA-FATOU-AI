package com.example

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.AdMobManager
import com.example.core.NetworkMonitor
import com.example.core.ThemePreferencesStore
import com.example.core.configureAppCheck
import com.example.data.CloudflareImageClient
import com.example.data.LocalUserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.local.YaFatouLocalDatabase
import com.example.model.UiState
import com.example.ui.YaFatouAppShell
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import com.example.viewmodel.UserDataViewModel

private const val LOCAL_GUEST_SESSION_KEY = "local_guest"

class MainActivity : ComponentActivity() {
    private lateinit var adMobManager: AdMobManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure Firebase App Check with launch intent before any UI or Firebase calls.
        configureAppCheck(this, intent)

        adMobManager = AdMobManager(applicationContext)

        enableEdgeToEdge()

        setContent {
            YaFatouRootApp(
                adMobManager = adMobManager,
                onRequestAdConsent = { schoolLevelName ->
                    adMobManager.requestConsentAndInitialize(
                        activity = this@MainActivity,
                        schoolLevelName = schoolLevelName
                    )
                },
                onRetryAdConsent = { schoolLevelName ->
                    adMobManager.retryConsentIfNeeded(
                        activity = this@MainActivity,
                        schoolLevelName = schoolLevelName
                    )
                },
                onShowAdPrivacyOptions = { onDone ->
                    adMobManager.showPrivacyOptionsForm(
                        activity = this@MainActivity,
                        onCompleted = onDone
                    )
                }
            )
        }
    }
}

@Composable
fun YaFatouRootApp(
    adMobManager: AdMobManager? = null,
    onRequestAdConsent: (String?) -> Unit = {},
    onRetryAdConsent: (String?) -> Unit = {},
    onShowAdPrivacyOptions: ((String?) -> Unit) -> Unit = {}
) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val resolvedAdMobManager = adMobManager ?: remember(appContext) { AdMobManager(appContext) }
    val themeStore = remember(appContext) { ThemePreferencesStore(appContext) }
    val savedTheme by themeStore.themeModeFlow.collectAsStateWithLifecycle(
        initialValue = AppThemeMode.OBSIDIAN_NEON
    )
    var activeTheme by remember(savedTheme) { mutableStateOf(savedTheme) }

    YaFatouAiTheme(themeMode = activeTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            val networkMonitor = remember(appContext) { NetworkMonitor(appContext) }
            val repository = remember(appContext) {
                LocalUserDataRepository(
                    localDb = YaFatouLocalDatabase.getInstance(appContext),
                    localPrefs = themeStore
                )
            }
            val aiService = remember(appContext) {
                YaFatouAiService.getShared()
            }

            val userDataViewModel: UserDataViewModel = viewModel(
                key = "user_$LOCAL_GUEST_SESSION_KEY",
                factory = UserDataViewModel.provideFactory(
                    repository = repository,
                    themeStore = themeStore,
                    networkMonitor = networkMonitor,
                    sessionKey = LOCAL_GUEST_SESSION_KEY,
                    initialDisplayName = "Explorateur YA FATOU",
                    initialEmail = null
                )
            )

            val imageClient = remember(appContext) {
                CloudflareImageClient.fromContext(appContext)
            }

            val aiViewModel: AiWorkspaceViewModel = viewModel(
                key = "ai_$LOCAL_GUEST_SESSION_KEY",
                factory = AiWorkspaceViewModel.provideFactory(
                    aiService = aiService,
                    webSearchService = WebSearchService(),
                    userDataRepository = repository,
                    voiceManager = VoiceAssistantManager(appContext),
                    networkMonitor = networkMonitor,
                    imageGenerationClient = imageClient
                )
            )

            val profileState by userDataViewModel.userProfileState.collectAsStateWithLifecycle()
            val schoolLevelName = (profileState as? UiState.Success)?.data?.schoolLevel

            var consentRequested by remember { mutableStateOf(false) }
            LaunchedEffect(profileState) {
                if (!consentRequested && profileState !is UiState.Loading) {
                    consentRequested = true
                    onRequestAdConsent(schoolLevelName)
                }
            }

            LaunchedEffect(schoolLevelName) {
                if (consentRequested && schoolLevelName != null) {
                    resolvedAdMobManager.applyMinorSafeRequestConfiguration(schoolLevelName)
                }
            }

            YaFatouAppShell(
                sessionKey = LOCAL_GUEST_SESSION_KEY,
                userDataViewModel = userDataViewModel,
                aiViewModel = aiViewModel,
                aiService = aiService,
                adMobManager = resolvedAdMobManager,
                onRetryAdConsent = onRetryAdConsent,
                onOpenAdPrivacyOptions = {
                    onShowAdPrivacyOptions { errMsg ->
                        if (!errMsg.isNullOrBlank()) {
                            Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onThemeChanged = { activeTheme = it }
            )
        }
    }
}

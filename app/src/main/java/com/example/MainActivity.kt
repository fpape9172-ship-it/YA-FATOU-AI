package com.example

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.NetworkMonitor
import com.example.core.ThemePreferencesStore
import com.example.core.GeminiKeyStore
import com.example.data.LocalUserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.local.YaFatouLocalDatabase
import com.example.ui.YaFatouAppShell
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import com.example.viewmodel.UserDataViewModel

private const val LOCAL_GUEST_SESSION_KEY = "local_guest"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Refresh non-secret presence/mask of the user's encrypted local Gemini API key.
        GeminiKeyStore.refreshRuntimeState(applicationContext)

        enableEdgeToEdge()

        setContent {
            YaFatouRootApp()
        }
    }
}

@Composable
fun YaFatouRootApp() {
    val context = LocalContext.current
    val appContext = context.applicationContext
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
                YaFatouAiService(
                    apiKeyProvider = { GeminiKeyStore.loadPersonalApiKey(appContext) }
                )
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

            val aiViewModel: AiWorkspaceViewModel = viewModel(
                key = "ai_$LOCAL_GUEST_SESSION_KEY",
                factory = AiWorkspaceViewModel.provideFactory(
                    aiService = aiService,
                    webSearchService = WebSearchService(),
                    userDataRepository = repository,
                    voiceManager = VoiceAssistantManager(appContext),
                    networkMonitor = networkMonitor
                )
            )

            YaFatouAppShell(
                sessionKey = LOCAL_GUEST_SESSION_KEY,
                userDataViewModel = userDataViewModel,
                aiViewModel = aiViewModel,
                aiService = aiService,
                onThemeChanged = { activeTheme = it }
            )
        }
    }
}

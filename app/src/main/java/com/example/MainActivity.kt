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
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.core.FreeQuotaStore
import com.example.core.NetworkMonitor
import com.example.core.ThemePreferencesStore
import com.example.core.configureAppCheck
import com.example.data.CloudUserDataRepository
import com.example.data.FirestoreRepository
import com.example.data.LocalUserDataRepository
import com.example.data.PaymentRepository
import com.example.data.UserDataRepository
import com.example.data.VoiceAssistantManager
import com.example.data.WebSearchService
import com.example.data.YaFatouAiService
import com.example.data.authStateFlow
import com.example.data.local.YaFatouLocalDatabase
import com.example.ui.YaFatouAppShell
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.YaFatouAiTheme
import com.example.viewmodel.AiWorkspaceViewModel
import com.example.viewmodel.SubscriptionViewModel
import com.example.viewmodel.UserDataViewModel
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.FirebaseFirestore

private const val LOCAL_GUEST_SESSION_KEY = "local_guest"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Step 1: Configure Firebase App Check with launch intent before any UI, ViewModel, or Firebase calls
        configureAppCheck(this, intent)

        // Step 2: Enable edge-to-edge rendering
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

    val auth = remember {
        runCatching { Firebase.auth }.getOrNull()
    }
    val currentUser by (auth?.authStateFlow() ?: kotlinx.coroutines.flow.flowOf(null))
        .collectAsStateWithLifecycle(initialValue = auth?.currentUser)

    YaFatouAiTheme(themeMode = activeTheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            val user = currentUser
            val sessionKey = user?.uid ?: LOCAL_GUEST_SESSION_KEY

            key(sessionKey) {
                val networkMonitor = remember(appContext) {
                    NetworkMonitor(appContext)
                }

                val repository: UserDataRepository = remember(sessionKey) {
                    if (user == null) {
                        LocalUserDataRepository(
                            localDb = YaFatouLocalDatabase.getInstance(appContext),
                            localPrefs = themeStore
                        )
                    } else {
                        val databaseId = appContext.getString(R.string.firestore_database_id)
                        val firestoreDb = FirebaseFirestore.getInstance(databaseId)
                        CloudUserDataRepository(
                            firestoreRepository = FirestoreRepository(firestoreDb),
                            userId = user.uid,
                            initialDisplayName = user.displayName,
                            initialEmail = user.email
                        )
                    }
                }

                val userDataViewModel: UserDataViewModel = viewModel(
                    key = "user_$sessionKey",
                    factory = UserDataViewModel.provideFactory(
                        repository = repository,
                        themeStore = themeStore,
                        networkMonitor = networkMonitor,
                        sessionKey = sessionKey,
                        initialDisplayName = user?.displayName,
                        initialEmail = user?.email
                    )
                )

                val aiViewModel: AiWorkspaceViewModel = viewModel(
                    key = "ai_$sessionKey",
                    factory = AiWorkspaceViewModel.provideFactory(
                        aiService = YaFatouAiService(),
                        webSearchService = WebSearchService(),
                        userDataRepository = repository,
                        voiceManager = VoiceAssistantManager(appContext),
                        networkMonitor = networkMonitor
                    )
                )

                val firestoreDbForBilling = remember(sessionKey) {
                    if (user != null) {
                        runCatching {
                            FirebaseFirestore.getInstance(appContext.getString(R.string.firestore_database_id))
                        }.getOrNull()
                    } else null
                }

                val quotaStore = remember(appContext) { FreeQuotaStore(appContext) }

                val subscriptionViewModel: SubscriptionViewModel = viewModel(
                    key = "sub_$sessionKey",
                    factory = SubscriptionViewModel.provideFactory(
                        userId = sessionKey,
                        isSignedIn = user != null,
                        paymentGateway = PaymentRepository(firestoreDb = firestoreDbForBilling),
                        quotaStore = quotaStore
                    )
                )

                YaFatouAppShell(
                    sessionKey = sessionKey,
                    isSignedIn = user != null,
                    userDataViewModel = userDataViewModel,
                    aiViewModel = aiViewModel,
                    subscriptionViewModel = subscriptionViewModel,
                    onThemeChanged = { activeTheme = it }
                )
            }
        }
    }
}

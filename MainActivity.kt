package com.example

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.security.configureAppCheck
import com.example.ui.NovaChatScreen
import com.example.ui.NovaViewModel
import com.example.ui.components.NovaSplashOverlay
import com.example.ui.theme.NovaAiTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        configureAppCheck(this, intent)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            NovaAiTheme {
                val viewModel: NovaViewModel = viewModel(
                    factory = NovaViewModel.Factory(application)
                )
                val uiState by viewModel.uiState.collectAsStateWithLifecycle()
                var showSplash by rememberSaveable { mutableStateOf(true) }

                Box(modifier = Modifier.fillMaxSize()) {
                    NovaChatScreen(
                        uiState = uiState,
                        onInputChange = viewModel::onInputChange,
                        onSendMessage = viewModel::sendMessage,
                        onToggleWebSearch = viewModel::onToggleWebSearch,
                        onSelectSuggestion = viewModel::sendSuggestedPrompt,
                        onSelectConversation = viewModel::selectConversation,
                        onNewConversation = viewModel::startNewConversation,
                        onDeleteConversation = viewModel::deleteConversation,
                        onRequestClearChat = viewModel::requestClearChatDialog,
                        onConfirmClearChat = viewModel::confirmClearChat,
                        onRequestClearAllHistory = viewModel::requestClearAllHistoryDialog,
                        onConfirmClearAllHistory = viewModel::confirmClearAllHistory,
                        onReopenSearchHistory = viewModel::reopenSearchHistory,
                        onDeleteSearchHistory = viewModel::deleteSearchHistoryItem,
                        onRequestClearSearchHistory = viewModel::requestClearSearchHistoryDialog,
                        onConfirmClearSearchHistory = viewModel::confirmClearAllSearchHistory,
                        onToggleFavorite = viewModel::toggleFavorite,
                        onReopenFavorite = viewModel::reopenFavoriteConversation,
                        onDeleteFavorite = viewModel::deleteFavorite,
                        onCreateTempPhotoUri = { viewModel.createTempPhotoUri(this@MainActivity) },
                        onCreateTempVideoUri = { viewModel.createTempVideoUri(this@MainActivity) },
                        onImageSelected = { uri -> viewModel.attachImageUri(this@MainActivity, uri) },
                        onVideoSelected = { uri -> viewModel.attachVideoUri(this@MainActivity, uri) },
                        onClearPendingMedia = viewModel::clearPendingMedia,
                        onRetryLastMessage = viewModel::retryLastMessage,
                        onDismissBanner = viewModel::dismissBanner
                    )

                    NovaSplashOverlay(
                        visible = showSplash,
                        onFinished = { showSplash = false }
                    )
                }
            }
        }
    }
}

package com.example.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.core.NetworkMonitor
import com.example.core.ThemePreferencesStore
import com.example.data.UserDataRepository
import com.example.model.AiSpace
import com.example.model.ChatMessage
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.SearchHistoryEntry
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.ui.theme.AppThemeMode
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val TAG = "UserDataVM"
private const val STOP_TIMEOUT_MS = 5000L

@OptIn(ExperimentalCoroutinesApi::class)
class UserDataViewModel(
    private val repository: UserDataRepository,
    private val themeStore: ThemePreferencesStore,
    networkMonitor: NetworkMonitor,
    private val sessionKey: String,
    initialDisplayName: String?,
    initialEmail: String?
) : ViewModel() {

    val isCloudSynced: Boolean = repository.isCloudBacked

    val isOnline: StateFlow<Boolean> = networkMonitor.isOnlineFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), true)

    private val _activeConversationId = MutableStateFlow<String?>(null)
    val activeConversationId: StateFlow<String?> = _activeConversationId.asStateFlow()

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    val userProfileState: StateFlow<UiState<UserProfile>> = repository.observeUserProfile()
        .map<UserProfile?, UiState<UserProfile>> { profile ->
            val resolved = profile ?: UserProfile(
                userId = sessionKey,
                displayName = initialDisplayName ?: "Explorateur YA FATOU",
                email = initialEmail
            )
            val theme = AppThemeMode.entries.firstOrNull { it.name == resolved.themeMode }
            if (theme != null) {
                viewModelScope.launch { themeStore.saveThemeMode(theme) }
            }
            UiState.Success(resolved)
        }
        .catchRepositoryErrors("observeUserProfile")
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Loading
        )

    val conversationsState: StateFlow<UiState<List<Conversation>>> =
        repository.observeConversations()
            .map<List<Conversation>, UiState<List<Conversation>>> { UiState.Success(it) }
            .catchRepositoryErrors("observeConversations")
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    val activeMessagesState: StateFlow<UiState<List<ChatMessage>>> = _activeConversationId
        .flatMapLatest { convId ->
            if (convId.isNullOrBlank()) {
                flowOf(UiState.Success(emptyList()))
            } else {
                repository.observeMessages(convId)
                    .map<List<ChatMessage>, UiState<List<ChatMessage>>> { UiState.Success(it) }
                    .catchRepositoryErrors("observeMessages")
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
            initialValue = UiState.Success(emptyList())
        )

    val favoritesState: StateFlow<UiState<List<FavoriteItem>>> =
        repository.observeFavorites()
            .map<List<FavoriteItem>, UiState<List<FavoriteItem>>> { UiState.Success(it) }
            .catchRepositoryErrors("observeFavorites")
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    val searchHistoryState: StateFlow<UiState<List<SearchHistoryEntry>>> =
        repository.observeSearchHistory()
            .map<List<SearchHistoryEntry>, UiState<List<SearchHistoryEntry>>> { UiState.Success(it) }
            .catchRepositoryErrors("observeSearchHistory")
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS),
                initialValue = UiState.Loading
            )

    init {
        viewModelScope.launch {
            repository.ensureInitialized()
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Profil en attente de synchronisation."
                }
        }
    }

    fun clearBanner() {
        _statusBanner.value = null
    }

    fun selectConversation(conversationId: String?) {
        _activeConversationId.value = conversationId
    }

    fun updateUserPreferences(
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: AppThemeMode,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ) {
        viewModelScope.launch {
            themeStore.saveThemeMode(themeMode)
            repository.updateUserProfile(
                displayName = displayName,
                language = language,
                schoolLevel = schoolLevel,
                themeMode = themeMode.name,
                webSearchDefault = webSearchDefault,
                autoReadAloud = autoReadAloud,
                reasoningMode = reasoningMode
            ).onSuccess {
                _statusBanner.value = if (isCloudSynced) {
                    "Préférences enregistrées et synchronisées."
                } else {
                    "Préférences enregistrées localement sur l'appareil."
                }
            }.onFailure { err ->
                _statusBanner.value = err.localizedMessage ?: "Erreur lors de la sauvegarde du profil."
            }
        }
    }

    fun saveFavorite(
        title: String,
        content: String,
        space: AiSpace,
        tags: List<String> = emptyList()
    ) {
        viewModelScope.launch {
            repository.addFavorite(title, content, space, tags)
                .onSuccess { _statusBanner.value = "Ajouté aux favoris." }
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Impossible d'ajouter aux favoris."
                }
        }
    }

    fun deleteFavorite(favoriteId: String) {
        viewModelScope.launch {
            repository.deleteFavorite(favoriteId)
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Erreur lors de la suppression."
                }
        }
    }

    fun deleteConversation(conversationId: String) {
        viewModelScope.launch {
            if (_activeConversationId.value == conversationId) {
                _activeConversationId.value = null
            }
            repository.deleteConversation(conversationId)
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Impossible de supprimer la conversation."
                }
        }
    }

    fun deleteSearchHistory(searchId: String) {
        viewModelScope.launch {
            repository.deleteSearchHistory(searchId)
                .onFailure { err ->
                    _statusBanner.value = err.localizedMessage ?: "Impossible de supprimer la recherche."
                }
        }
    }

    private fun <T> Flow<UiState<T>>.catchRepositoryErrors(label: String): Flow<UiState<T>> =
        catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error in $label", rootError)
            emit(UiState.Error(rootError.message ?: "Erreur de chargement des données"))
        }

    companion object {
        fun provideFactory(
            repository: UserDataRepository,
            themeStore: ThemePreferencesStore,
            networkMonitor: NetworkMonitor,
            sessionKey: String,
            initialDisplayName: String?,
            initialEmail: String?
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                UserDataViewModel(
                    repository = repository,
                    themeStore = themeStore,
                    networkMonitor = networkMonitor,
                    sessionKey = sessionKey,
                    initialDisplayName = initialDisplayName,
                    initialEmail = initialEmail
                )
            }
        }
    }
}

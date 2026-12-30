package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.Conversation
import com.example.model.FavoriteItem
import com.example.model.SearchHistoryEntry
import com.example.model.UiState
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.LocalYaFatouGlow

@Composable
fun HistoryAndFavoritesScreen(
    conversationsState: UiState<List<Conversation>>,
    searchesState: UiState<List<SearchHistoryEntry>>,
    favoritesState: UiState<List<FavoriteItem>>,
    isSpeaking: Boolean,
    onOpenConversation: (String) -> Unit,
    onDeleteConversation: (String) -> Unit,
    onDeleteSearch: (String) -> Unit,
    onDeleteFavorite: (String) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit
) {
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Rechercher dans l'historique et les favoris...") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = glow.neonAccent) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
                .testTag("history_search_input")
        )

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = glow.neonAccent
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Conversations") },
                icon = { Icon(Icons.Default.ChatBubbleOutline, contentDescription = null) }
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Recherches") },
                icon = { Icon(Icons.Default.History, contentDescription = null) }
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Favoris") },
                icon = { Icon(Icons.Default.Bookmark, contentDescription = null) }
            )
        }

        val q = searchQuery.trim().lowercase()

        when (selectedTab) {
            0 -> {
                when (conversationsState) {
                    UiState.Loading -> CenteredLoader()
                    is UiState.Error -> ErrorMessageBox(conversationsState.message)
                    is UiState.Success -> {
                        val filtered = conversationsState.data.filter {
                            q.isBlank() || it.title.lowercase().contains(q) || it.lastPreview.lowercase().contains(q)
                        }
                        if (filtered.isEmpty()) {
                            EmptyArchiveState("Aucune conversation sauvegardée pour le moment.")
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(filtered, key = { it.id }) { conv ->
                                    Surface(
                                        onClick = { onOpenConversation(conv.id) },
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, glow.cardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = conv.title,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Spacer(modifier = Modifier.height(4.dp))
                                                Text(
                                                    text = conv.lastPreview,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2
                                                )
                                                Spacer(modifier = Modifier.height(4.dp))
                                                Text(
                                                    text = "${conv.space} · ${conv.messageCount} messages",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = glow.neonAccent
                                                )
                                            }
                                            IconButton(onClick = { onDeleteConversation(conv.id) }) {
                                                Icon(
                                                    imageVector = Icons.Default.DeleteOutline,
                                                    contentDescription = "Supprimer la conversation",
                                                    tint = MaterialTheme.colorScheme.error
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            1 -> {
                when (searchesState) {
                    UiState.Loading -> CenteredLoader()
                    is UiState.Error -> ErrorMessageBox(searchesState.message)
                    is UiState.Success -> {
                        val filtered = searchesState.data.filter {
                            q.isBlank() || it.query.lowercase().contains(q) || it.summary.lowercase().contains(q)
                        }
                        if (filtered.isEmpty()) {
                            EmptyArchiveState("Aucune recherche enregistrée.")
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(filtered, key = { it.id }) { entry ->
                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, glow.cardBorder),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Text(
                                                    text = entry.query,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = glow.neonAccent,
                                                    modifier = Modifier.weight(1f)
                                                )
                                                IconButton(onClick = { copyTextToClipboard(context, entry.query, entry.summary) }) {
                                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copier", modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(onClick = { onDeleteSearch(entry.id) }) {
                                                    Icon(
                                                        Icons.Default.DeleteOutline,
                                                        contentDescription = "Supprimer",
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(4.dp))
                                            Text(
                                                text = entry.summary,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 4
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            2 -> {
                when (favoritesState) {
                    UiState.Loading -> CenteredLoader()
                    is UiState.Error -> ErrorMessageBox(favoritesState.message)
                    is UiState.Success -> {
                        val filtered = favoritesState.data.filter {
                            q.isBlank() || it.title.lowercase().contains(q) || it.content.lowercase().contains(q)
                        }
                        if (filtered.isEmpty()) {
                            EmptyArchiveState("Aucun favori enregistré. Touchez l'icône signet sur n'importe quelle réponse IA.")
                        } else {
                            LazyColumn(
                                contentPadding = PaddingValues(16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                items(filtered, key = { it.id }) { fav ->
                                    Surface(
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, glow.neonAccent.copy(alpha = 0.45f)),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(modifier = Modifier.padding(14.dp)) {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = fav.title,
                                                        style = MaterialTheme.typography.titleMedium,
                                                        color = glow.neonAccent
                                                    )
                                                    Text(
                                                        text = fav.space,
                                                        style = MaterialTheme.typography.labelSmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                                IconButton(onClick = {
                                                    if (isSpeaking) onStopSpeak() else onSpeak(fav.content)
                                                }) {
                                                    Icon(
                                                        imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                                        contentDescription = "Écouter",
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                                IconButton(onClick = { copyTextToClipboard(context, fav.title, fav.content) }) {
                                                    Icon(Icons.Default.ContentCopy, contentDescription = "Copier", modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(onClick = { onDeleteFavorite(fav.id) }) {
                                                    Icon(
                                                        Icons.Default.DeleteOutline,
                                                        contentDescription = "Supprimer le favori",
                                                        tint = MaterialTheme.colorScheme.error
                                                    )
                                                }
                                            }
                                            Spacer(modifier = Modifier.height(6.dp))
                                            Text(
                                                text = fav.content,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 6
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CenteredLoader() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(color = LocalYaFatouGlow.current.neonAccent)
    }
}

@Composable
private fun ErrorMessageBox(message: String) {
    Box(modifier = Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(text = message, color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun EmptyArchiveState(text: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

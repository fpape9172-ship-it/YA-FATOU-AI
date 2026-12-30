package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.R
import com.example.core.rememberCameraPhotoLauncher
import com.example.data.AttachmentProcessor
import com.example.data.SchematicMessageCodec
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
import com.example.model.ChatMessage
import com.example.model.MediaAttachment
import com.example.model.ReasoningMode
import com.example.model.TechnicalSchematicSpec
import com.example.model.UiState
import com.example.model.UserProfile
import com.example.ui.components.ChatSchematicCard
import com.example.ui.components.ChatSchematicPicker
import com.example.ui.components.FormattedAiText
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.LocalYaFatouGlow
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    profile: UserProfile,
    activeConversationId: String?,
    messagesState: UiState<List<ChatMessage>>,
    streamState: AiStreamState,
    isListening: Boolean,
    isSpeaking: Boolean,
    onSendTurn: (String, MediaAttachment?, Boolean, Boolean, ReasoningMode) -> Unit,
    onNewConversation: () -> Unit,
    onOpenSpace: (AiSpace) -> Unit,
    onStartVoiceDictation: ((String) -> Unit) -> Unit,
    onStopVoiceDictation: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit,
    onRetryReset: () -> Unit,
    onRetryLastTurn: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current
    val listState = rememberLazyListState()

    var inputText by rememberSaveable { mutableStateOf("") }
    var pendingAttachment by remember { mutableStateOf<MediaAttachment?>(null) }
    var isLoadingAttachment by remember { mutableStateOf(false) }

    var webSearchOn by rememberSaveable(profile.webSearchDefault) { mutableStateOf(profile.webSearchDefault) }
    var autoReadOn by rememberSaveable(profile.autoReadAloud) { mutableStateOf(profile.autoReadAloud) }
    var reasoningMode by rememberSaveable(profile.reasoningMode) {
        mutableStateOf(
            ReasoningMode.entries.firstOrNull { it.name == profile.reasoningMode }
                ?: ReasoningMode.BALANCED
        )
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            isLoadingAttachment = true
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { pendingAttachment = it }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Fichier non supporté", Toast.LENGTH_LONG).show()
                    }
                isLoadingAttachment = false
            }
        }
    }

    val documentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            isLoadingAttachment = true
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { pendingAttachment = it }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Impossible de lire le document", Toast.LENGTH_LONG).show()
                    }
                isLoadingAttachment = false
            }
        }
    }

    val launchCamera = rememberCameraPhotoLauncher(
        context = context,
        onPhotoCaptured = { uri ->
            isLoadingAttachment = true
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { pendingAttachment = it }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Photo caméra illisible", Toast.LENGTH_LONG).show()
                    }
                isLoadingAttachment = false
            }
        },
        onError = { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    )

    val audioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartVoiceDictation { transcript ->
                inputText = if (inputText.isBlank()) transcript else "$inputText $transcript"
            }
        } else {
            Toast.makeText(context, "Permission microphone refusée.", Toast.LENGTH_SHORT).show()
        }
    }

    val messages = (messagesState as? UiState.Success)?.data.orEmpty()
    val streamKey = when (streamState) {
        AiStreamState.Idle -> 0
        AiStreamState.Loading -> 1
        is AiStreamState.Streaming -> 2
        is AiStreamState.Success -> 3
        is AiStreamState.Error -> 4
    }
    val streamedLength = (streamState as? AiStreamState.Streaming)?.text?.length ?: 0

    LaunchedEffect(messages.size, streamKey) {
        val hasExtraItem = streamState !is AiStreamState.Idle
        val total = messages.size + if (hasExtraItem) 1 else 0
        if (total > 0) {
            listState.animateScrollToItem(total - 1)
        }
    }

    LaunchedEffect(streamedLength / 160) {
        if (streamState is AiStreamState.Streaming && streamedLength > 0) {
            val total = messages.size + 1
            if (total > 0) {
                listState.scrollToItem(total - 1)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Quick Controls Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(
                selected = webSearchOn,
                onClick = { webSearchOn = !webSearchOn },
                label = { Text("Web Temps Réel") },
                leadingIcon = {
                    Icon(Icons.Default.Public, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = glow.neonAccent
                ),
                modifier = Modifier.testTag("toggle_web_search_chip")
            )
            FilterChip(
                selected = autoReadOn,
                onClick = { autoReadOn = !autoReadOn },
                label = { Text("Lecture Auto") },
                leadingIcon = {
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, modifier = Modifier.size(16.dp))
                },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                    selectedLabelColor = glow.neonAccent
                )
            )
            FilterChip(
                selected = reasoningMode == ReasoningMode.DEEP,
                onClick = {
                    reasoningMode = when (reasoningMode) {
                        ReasoningMode.BALANCED -> ReasoningMode.DEEP
                        ReasoningMode.DEEP -> ReasoningMode.FAST
                        ReasoningMode.FAST -> ReasoningMode.BALANCED
                    }
                },
                label = {
                    Text("Mode: ${reasoningMode.label}")
                },
                leadingIcon = {
                    Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            )
            if (activeConversationId != null) {
                TextButton(
                    onClick = {
                        onRetryReset()
                        onNewConversation()
                    },
                    modifier = Modifier.testTag("new_conversation_button")
                ) {
                    Icon(Icons.Default.AddComment, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Nouvelle")
                }
            }
        }

        // Message Feed or Immediate Home Welcome
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            if (messages.isEmpty() && streamState is AiStreamState.Idle) {
                EmptyChatWelcome(
                    displayName = profile.displayName,
                    onPickSuggestion = { suggestion -> inputText = suggestion },
                    onOpenSpace = onOpenSpace
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(messages, key = { it.id.ifBlank { it.hashCode().toString() } }) { message ->
                        val cleanFavoriteText = if (message.role == "user") {
                            message.content
                        } else {
                            SchematicMessageCodec.stripMarkers(message.content)
                        }
                        ChatBubble(
                            message = message,
                            isSpeaking = isSpeaking,
                            onSpeak = onSpeak,
                            onStopSpeak = onStopSpeak,
                            onSaveFavorite = {
                                onSaveFavorite(
                                    cleanFavoriteText.take(48).replace('\n', ' '),
                                    cleanFavoriteText
                                )
                            },
                            onPickSchematic = { spec ->
                                onSendTurn(
                                    "Montre un ${spec.type.label.lowercase()}",
                                    null,
                                    false,
                                    false,
                                    reasoningMode
                                )
                            }
                        )
                    }

                    if (streamState is AiStreamState.Loading) {
                        item(key = "streaming_loading") {
                            var elapsedSeconds by remember { mutableStateOf(0) }
                            LaunchedEffect(Unit) {
                                while (true) {
                                    kotlinx.coroutines.delay(1_000L)
                                    elapsedSeconds++
                                }
                            }
                            val statusText = when {
                                webSearchOn && elapsedSeconds < 3 -> "Recherche Web & vérification App Check..."
                                elapsedSeconds < 2 -> "Vérification App Check & connexion..."
                                elapsedSeconds < 6 -> "Génération Gemini en cours..."
                                else -> "Connexion lente — réponse en attente..."
                            }
                            NeonGlowCard(highlighted = true) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = glow.neonAccent,
                                        strokeWidth = 2.dp
                                    )
                                    Text(
                                        text = statusText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = glow.neonAccent,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = "${elapsedSeconds}s",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    if (streamState is AiStreamState.Streaming) {
                        item(key = "streaming_active") {
                            NeonGlowCard(highlighted = true) {
                                Text(
                                    text = "YA FATOU AI · En direct",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = glow.neonAccent
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                FormattedAiText(text = streamState.text)
                            }
                        }
                    }

                    if (streamState is AiStreamState.Success &&
                        messages.lastOrNull()?.let { it.role == "model" && it.content == streamState.text } != true
                    ) {
                        item(key = "stream_success_fallback") {
                            val fallbackSchematic = remember(streamState.text) {
                                SchematicMessageCodec.extractSchematic(streamState.text)
                            }
                            val fallbackPicker = remember(streamState.text) {
                                SchematicMessageCodec.hasPicker(streamState.text)
                            }
                            val fallbackText = remember(streamState.text) {
                                SchematicMessageCodec.stripMarkers(streamState.text)
                            }
                            NeonGlowCard(highlighted = true) {
                                Text(
                                    text = "YA FATOU AI",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = glow.neonAccent
                                )
                                if (fallbackSchematic != null) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    ChatSchematicCard(schematic = fallbackSchematic)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                FormattedAiText(text = fallbackText)
                                if (fallbackPicker) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    ChatSchematicPicker(
                                        onPickSchematic = { spec ->
                                            onSendTurn(
                                                "Montre un ${spec.type.label.lowercase()}",
                                                null,
                                                false,
                                                false,
                                                reasoningMode
                                            )
                                        }
                                    )
                                }
                            }
                        }
                    }

                    if (streamState is AiStreamState.Error) {
                        item(key = "stream_error") {
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.errorContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                                modifier = Modifier.testTag("chat_error_banner")
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp)
                                ) {
                                    Text(
                                        text = "Erreur YA FATOU AI",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.error
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = streamState.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.End
                                    ) {
                                        if (onRetryLastTurn != null) {
                                            TextButton(
                                                onClick = onRetryLastTurn,
                                                modifier = Modifier.testTag("chat_retry_button")
                                            ) {
                                                Text("Réessayer")
                                            }
                                        }
                                        TextButton(onClick = onRetryReset) {
                                            Text("OK")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Pending Attachment Pill
        if (pendingAttachment != null || isLoadingAttachment) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, glow.neonAccent.copy(alpha = 0.5f))
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (isLoadingAttachment) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Préparation du fichier...", style = MaterialTheme.typography.bodySmall)
                    } else {
                        val att = pendingAttachment!!
                        val previewBmp = remember(att.uriString, att.sizeBytes) {
                            if (att.kind == AttachmentKind.IMAGE) AttachmentProcessor.decodeBitmap(att) else null
                        }
                        if (previewBmp != null) {
                            Image(
                                bitmap = previewBmp.asImageBitmap(),
                                contentDescription = "Aperçu de la photo jointe",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(44.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .testTag("chat_pending_image_preview")
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AttachFile,
                                contentDescription = null,
                                tint = glow.neonAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${att.kind.label} : ${att.displayName}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { pendingAttachment = null }) {
                            Icon(Icons.Default.Close, contentDescription = "Retirer le fichier", modifier = Modifier.size(18.dp))
                        }
                    }
                }
            }
        }

        // Multimodal Composer Bar
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 3.dp,
            border = BorderStroke(1.dp, glow.cardBorder)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    OutlinedTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        placeholder = {
                            Text(
                                text = if (isListening) "Écoute vocale en cours..." else "Posez votre question à YA FATOU AI...",
                                style = MaterialTheme.typography.bodyMedium
                            )
                        },
                        maxLines = 4,
                        shape = MaterialTheme.shapes.medium,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = glow.neonAccent,
                            unfocusedBorderColor = glow.cardBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("chat_message_input")
                    )
                    IconButton(
                        onClick = {
                            if (isListening) {
                                onStopVoiceDictation()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onStartVoiceDictation { transcript ->
                                        inputText = if (inputText.isBlank()) transcript else "$inputText $transcript"
                                    }
                                } else {
                                    audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.testTag("chat_voice_button")
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "Dictée vocale",
                            tint = if (isListening) glow.neonAccent else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                    val isBusy = streamState is AiStreamState.Loading || streamState is AiStreamState.Streaming
                    IconButton(
                        enabled = !isBusy && (inputText.isNotBlank() || pendingAttachment != null),
                        onClick = {
                            val currentText = inputText
                            val currentAttachment = pendingAttachment
                            inputText = ""
                            pendingAttachment = null
                            onSendTurn(currentText, currentAttachment, webSearchOn, autoReadOn, reasoningMode)
                        },
                        modifier = Modifier.testTag("chat_send_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Envoyer le message",
                            tint = if (!isBusy && (inputText.isNotBlank() || pendingAttachment != null)) {
                                glow.neonAccent
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                            },
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(
                        onClick = { launchCamera() },
                        modifier = Modifier.testTag("chat_camera_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PhotoCamera,
                            contentDescription = "Prendre une photo",
                            tint = glow.neonAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Caméra", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            mediaPicker.launch(
                                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                            )
                        },
                        modifier = Modifier.testTag("chat_pick_media_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.PermMedia,
                            contentDescription = "Joindre une photo ou vidéo depuis la galerie",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Galerie", style = MaterialTheme.typography.labelMedium)
                    }
                    TextButton(
                        onClick = {
                            documentPicker.launch(
                                arrayOf(
                                    "application/pdf",
                                    "text/*",
                                    "application/json",
                                    "application/xml",
                                    "application/octet-stream"
                                )
                            )
                        },
                        modifier = Modifier.testTag("chat_pick_doc_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.AttachFile,
                            contentDescription = "Joindre un document ou fichier de code",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Document", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}

private data class QuickStudioShortcut(
    val space: AiSpace,
    val label: String,
    val icon: ImageVector
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyChatWelcome(
    displayName: String,
    onPickSuggestion: (String) -> Unit,
    onOpenSpace: (AiSpace) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    val shortcuts = listOf(
        QuickStudioShortcut(AiSpace.IMAGE, "Images IA", Icons.Default.Image),
        QuickStudioShortcut(AiSpace.VOICE, "Assistant Vocal", Icons.Default.Mic),
        QuickStudioShortcut(AiSpace.TRANSLATE, "Traducteur", Icons.Default.Translate),
        QuickStudioShortcut(AiSpace.WEB, "Web Temps Réel", Icons.Default.Public),
        QuickStudioShortcut(AiSpace.STUDIES, "Études", Icons.Default.School),
        QuickStudioShortcut(AiSpace.CODE, "Code IA", Icons.Default.Code),
        QuickStudioShortcut(AiSpace.PRO_TRAINING, "Formation Pro", Icons.Default.Engineering),
        QuickStudioShortcut(AiSpace.DOCS, "Docs & Médias", Icons.Default.Description)
    )
    val suggestions = listOf(
        "Explique étape par étape comment résoudre 2x² - 5x + 2 = 0",
        "Montre un exemple simple de StateFlow dans un ViewModel Kotlin",
        "Prépare-moi un plan de révision clair et efficace pour le Baccalauréat",
        "Résume les points importants d'un document ou d'une photo que je vais joindre"
    )
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Image(
            painter = painterResource(id = R.drawable.img_yafatou_logo),
            contentDescription = "Logo YA FATOU AI",
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .border(2.dp, glow.neonAccent, CircleShape)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Bienvenue, $displayName",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "Posez votre question, prenez une photo ou ouvrez un espace spécialisé.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(16.dp))
        FlowRow(
            modifier = Modifier.widthIn(max = 560.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            shortcuts.forEach { item ->
                Surface(
                    onClick = { onOpenSpace(item.space) },
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, glow.cardBorder),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("home_quick_${item.space.name.lowercase()}")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = glow.neonAccent,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(20.dp))
        Column(
            modifier = Modifier.widthIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            suggestions.forEach { prompt ->
                Surface(
                    onClick = { onPickSuggestion(prompt) },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, glow.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                ) {
                    Text(
                        text = prompt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ChatBubble(
    message: ChatMessage,
    isSpeaking: Boolean,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: () -> Unit,
    onPickSchematic: (TechnicalSchematicSpec) -> Unit
) {
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current
    val isUser = message.role == "user"
    val schematic = remember(message.content, isUser) {
        if (isUser) null else SchematicMessageCodec.extractSchematic(message.content)
    }
    val showPicker = remember(message.content, isUser) {
        !isUser && SchematicMessageCodec.hasPicker(message.content)
    }
    val displayContent = remember(message.content, isUser) {
        if (isUser) message.content else SchematicMessageCodec.stripMarkers(message.content)
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 540.dp),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = if (isUser) 18.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 18.dp
            ),
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            },
            border = BorderStroke(
                1.dp,
                if (isUser) glow.neonAccent.copy(alpha = 0.5f) else glow.cardBorder
            )
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isUser) "Vous" else "YA FATOU AI",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (isUser) glow.neonAccent else MaterialTheme.colorScheme.primary
                    )
                    if (!isUser) {
                        Row {
                            IconButton(
                                onClick = { copyTextToClipboard(context, "YA FATOU AI", displayContent) }
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copier",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = { if (isSpeaking) onStopSpeak() else onSpeak(displayContent) }
                            ) {
                                Icon(
                                    imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = "Écouter",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(onClick = onSaveFavorite) {
                                Icon(
                                    imageVector = Icons.Default.BookmarkAdd,
                                    contentDescription = "Ajouter aux favoris",
                                    modifier = Modifier.size(18.dp),
                                    tint = glow.neonAccent
                                )
                            }
                        }
                    }
                }

                if (!message.attachmentLabel.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        shape = MaterialTheme.shapes.extraSmall,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        Text(
                            text = "Pièce jointe : ${message.attachmentLabel}",
                            style = MaterialTheme.typography.labelSmall,
                            color = glow.neonAccent,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))
                if (isUser) {
                    Text(
                        text = displayContent,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                } else {
                    if (schematic != null) {
                        ChatSchematicCard(schematic = schematic)
                        Spacer(modifier = Modifier.height(10.dp))
                    }
                    FormattedAiText(text = displayContent)
                    if (showPicker) {
                        Spacer(modifier = Modifier.height(10.dp))
                        ChatSchematicPicker(onPickSchematic = onPickSchematic)
                    }
                }

                if (!message.sourcesSummary.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Sources Web :\n${message.sourcesSummary}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

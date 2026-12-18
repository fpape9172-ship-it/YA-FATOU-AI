package com.example.ui.screens

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.provider.MediaStore
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.core.rememberCameraPhotoLauncher
import com.example.data.AttachmentProcessor
import com.example.model.AiStreamState
import com.example.model.ImageGenUiState
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.StreamingAiOutputCard
import com.example.ui.theme.LocalYaFatouGlow
import kotlinx.coroutines.launch

@Composable
fun ImageGeneratorScreen(
    imageState: ImageGenUiState,
    onGenerate: (String, Bitmap?) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current

    var prompt by remember { mutableStateOf("") }
    var selectedStyle by remember { mutableStateOf("Futuriste Émeraude") }
    var referenceBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val styles = listOf(
        "Futuriste Émeraude",
        "Photoréaliste 8K",
        "Illustration 3D",
        "Logo Minimaliste",
        "Architecture Cyber"
    )

    val refImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { att ->
                        val bytes = att.inlineBytes
                        if (bytes != null) {
                            referenceBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Image invalide", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    val launchCamera = rememberCameraPhotoLauncher(
        context = context,
        onPhotoCaptured = { uri ->
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { att ->
                        val bytes = att.inlineBytes
                        if (bytes != null) {
                            referenceBitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        }
                    }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Photo caméra illisible", Toast.LENGTH_LONG).show()
                    }
            }
        },
        onError = { message ->
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
        }
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("image_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Studio Génération d'Images IA", style = MaterialTheme.typography.headlineSmall)
        }

        NeonGlowCard(highlighted = true) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Décrivez l'image à créer ou modifier") },
                placeholder = { Text("Ex : Une ville africaine futuriste éclairée par des tours vert émeraude la nuit") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("image_prompt_input")
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text("Style visuel", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                styles.forEach { style ->
                    FilterChip(
                        selected = selectedStyle == style,
                        onClick = { selectedStyle = style },
                        label = { Text(style) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        refImagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.testTag("image_gallery_button")
                ) {
                    Icon(Icons.Default.Image, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (referenceBitmap == null) "Galerie" else "Changer")
                }
                OutlinedButton(
                    onClick = { launchCamera() },
                    modifier = Modifier.testTag("image_camera_button")
                ) {
                    Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Caméra")
                }
                if (referenceBitmap != null) {
                    IconButton(onClick = { referenceBitmap = null }) {
                        Icon(Icons.Default.Close, contentDescription = "Retirer l'image de référence")
                    }
                }
            }

            if (referenceBitmap != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Image(
                    bitmap = referenceBitmap!!.asImageBitmap(),
                    contentDescription = "Image de référence sélectionnée",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(MaterialTheme.shapes.small)
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            Button(
                onClick = {
                    val fullPrompt = "$prompt. Style: $selectedStyle"
                    onGenerate(fullPrompt, referenceBitmap)
                },
                enabled = prompt.isNotBlank() && imageState !is ImageGenUiState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("generate_image_button")
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (referenceBitmap != null) "Retoucher avec YA FATOU AI" else "Générer l'image")
            }
        }

        when (imageState) {
            ImageGenUiState.Idle -> Unit
            ImageGenUiState.Loading -> {
                NeonGlowCard(highlighted = true) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = glow.neonAccent)
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Synthèse de l'image en cours (30 à 60 secondes)...",
                            style = MaterialTheme.typography.titleMedium,
                            color = glow.neonAccent
                        )
                    }
                }
            }

            is ImageGenUiState.Success -> {
                NeonGlowCard(highlighted = true) {
                    Image(
                        bitmap = imageState.bitmap.asImageBitmap(),
                        contentDescription = "Image générée par YA FATOU AI",
                        contentScale = ContentScale.FillWidth,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = { saveBitmapToGallery(context, imageState.bitmap) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Enregistrer dans la galerie")
                    }
                }
            }

            is ImageGenUiState.Error -> {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = imageState.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun VoiceAssistantScreen(
    language: String,
    isListening: Boolean,
    partialTranscript: String,
    isSpeaking: Boolean,
    voiceError: String?,
    voiceResponseState: AiStreamState,
    onStartListening: ((String) -> Unit) -> Unit,
    onStopListening: () -> Unit,
    onAskVoice: (String, Boolean) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current

    var manualTranscript by remember { mutableStateOf("") }
    var autoSpeakReply by remember { mutableStateOf(true) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartListening { spoken ->
                manualTranscript = spoken
                onAskVoice(spoken, autoSpeakReply)
            }
        } else {
            Toast.makeText(context, "Permission microphone requise pour l'assistant vocal.", Toast.LENGTH_SHORT).show()
        }
    }

    val pulseTransition = rememberInfiniteTransition(label = "voiceOrb")
    val orbScale by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isListening || isSpeaking) 1.15f else 1.03f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "orbScale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("voice_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Assistant Vocal YA FATOU", style = MaterialTheme.typography.headlineSmall)
        }

        NeonGlowCard(highlighted = true) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(120.dp)
                        .scale(orbScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    glow.neonAccent.copy(alpha = if (isListening) 0.55f else 0.25f),
                                    MaterialTheme.colorScheme.primaryContainer,
                                    Color.Transparent
                                )
                            )
                        )
                        .border(2.dp, glow.neonAccent, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    IconButton(
                        onClick = {
                            if (isListening) {
                                onStopListening()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onStartListening { spoken ->
                                        manualTranscript = spoken
                                        onAskVoice(spoken, autoSpeakReply)
                                    }
                                } else {
                                    permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        },
                        modifier = Modifier.testTag("voice_orb_button")
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = if (isListening) "Arrêter l'écoute" else "Parler à YA FATOU AI",
                            tint = glow.neonAccent,
                            modifier = Modifier.size(42.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = when {
                        isListening -> "Je vous écoute..."
                        isSpeaking -> "Lecture vocale en cours..."
                        else -> "Touchez l'orbe émeraude pour dicter votre question"
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = glow.neonAccent
                )
                if (partialTranscript.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "« $partialTranscript »",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (!voiceError.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = voiceError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        NeonGlowCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.VolumeUp, contentDescription = null, tint = glow.neonAccent)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Lire automatiquement la réponse", style = MaterialTheme.typography.bodyMedium)
                }
                Switch(
                    checked = autoSpeakReply,
                    onCheckedChange = { autoSpeakReply = it }
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = manualTranscript,
                    onValueChange = { manualTranscript = it },
                    label = { Text("Ou saisissez / éditez la dictée") },
                    modifier = Modifier.weight(1f)
                )
                IconButton(
                    enabled = manualTranscript.isNotBlank(),
                    onClick = { onAskVoice(manualTranscript, autoSpeakReply) },
                    modifier = Modifier.testTag("voice_send_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Envoyer", tint = glow.neonAccent)
                }
            }
        }

        StreamingAiOutputCard(
            state = voiceResponseState,
            title = "Réponse Vocale ($language)",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text ->
                onSaveFavorite(manualTranscript.take(48).ifBlank { "Note vocale" }, text)
            }
        )
    }
}

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap) {
    runCatching {
        val filename = "yafatou_ai_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/YaFatouAI")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossible d'accéder à la galerie.")
        context.contentResolver.openOutputStream(uri)?.use { out ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            context.contentResolver.update(uri, values, null, null)
        }
        Toast.makeText(context, "Image enregistrée dans Pictures/YaFatouAI", Toast.LENGTH_LONG).show()
    }.onFailure {
        Toast.makeText(context, it.localizedMessage ?: "Échec de l'enregistrement", Toast.LENGTH_LONG).show()
    }
}

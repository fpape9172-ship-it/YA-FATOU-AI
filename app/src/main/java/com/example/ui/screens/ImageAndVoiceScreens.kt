package com.example.ui.screens

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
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
import androidx.core.content.FileProvider
import com.example.core.rememberCameraPhotoLauncher
import com.example.data.AttachmentProcessor
import com.example.data.buildStudioImagePrompt
import com.example.data.formatSafeCooldownDurationFr
import com.example.data.maxStudioUserPromptLength
import com.example.model.AiStreamState
import com.example.model.ImageGenUiState
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.StreamingAiOutputCard
import com.example.ui.theme.LocalYaFatouGlow
import java.io.File
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ImageGeneratorScreen(
    imageState: ImageGenUiState,
    onGenerate: (String, Bitmap?) -> Unit,
    onBack: () -> Unit,
    initialReferenceBitmap: Bitmap? = null,
    onReferenceBitmapChanged: (Bitmap?) -> Unit = {},
    initialPrompt: String = "",
    onPromptChanged: (String) -> Unit = {},
    initialStyle: String = "Futuriste Émeraude",
    onStyleChanged: (String) -> Unit = {},
    isServiceConfigured: Boolean = true,
    clockMs: () -> Long = { System.currentTimeMillis() }
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current

    var prompt by rememberSaveable { mutableStateOf(initialPrompt) }
    var selectedStyle by rememberSaveable { mutableStateOf(initialStyle) }
    var referenceBitmap by remember(initialReferenceBitmap) { mutableStateOf<Bitmap?>(initialReferenceBitmap) }
    var isDecodingReference by remember { mutableStateOf(false) }
    var pendingSaveBitmap by remember { mutableStateOf<Bitmap?>(null) }

    val saveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("image/png")
    ) { uri ->
        val bmp = pendingSaveBitmap
        pendingSaveBitmap = null
        if (uri != null && bmp != null) {
            if (bmp.isRecycled) {
                Toast.makeText(context, "Image expirée en mémoire. Relancez la génération.", Toast.LENGTH_LONG).show()
                return@rememberLauncherForActivityResult
            }
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    check(bmp.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                        "Compression PNG impossible."
                    }
                } ?: throw IllegalStateException("Flux de destination indisponible.")
                Toast.makeText(context, "Image enregistrée avec succès.", Toast.LENGTH_LONG).show()
            }.onFailure { err ->
                Toast.makeText(
                    context,
                    err.localizedMessage ?: "Échec de l'enregistrement",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    var remainingCooldownSec by remember(imageState) {
        mutableIntStateOf(
            if (imageState is ImageGenUiState.Error && imageState.cooldownUntilMs > 0L) {
                ((imageState.cooldownUntilMs - clockMs() + 999L) / 1000L).toInt().coerceAtLeast(0)
            } else {
                0
            }
        )
    }

    LaunchedEffect(imageState) {
        val cooldownUntil = (imageState as? ImageGenUiState.Error)?.cooldownUntilMs ?: 0L
        if (cooldownUntil > 0L) {
            while (true) {
                val leftMs = cooldownUntil - clockMs()
                val left = ((leftMs + 999L) / 1000L).toInt().coerceAtLeast(0)
                remainingCooldownSec = left
                if (left <= 0) break
                delay(minOf(1000L, leftMs.coerceAtLeast(50L)))
            }
        } else {
            remainingCooldownSec = 0
        }
    }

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
                isDecodingReference = true
                AttachmentProcessor.loadStudioReferenceBitmap(context, uri)
                    .onSuccess { decoded ->
                        referenceBitmap = decoded
                        onReferenceBitmapChanged(decoded)
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            it.localizedMessage ?: "Format d'image invalide (JPEG, PNG ou WebP requis).",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                isDecodingReference = false
            }
        }
    }

    val launchCamera = rememberCameraPhotoLauncher(
        context = context,
        onPhotoCaptured = { uri ->
            scope.launch {
                isDecodingReference = true
                AttachmentProcessor.loadStudioReferenceBitmap(context, uri)
                    .onSuccess { decoded ->
                        referenceBitmap = decoded
                        onReferenceBitmapChanged(decoded)
                    }
                    .onFailure {
                        Toast.makeText(
                            context,
                            it.localizedMessage ?: "Photo caméra illisible.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                isDecodingReference = false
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

        val maxUserPromptLength = maxStudioUserPromptLength(selectedStyle)
        NeonGlowCard(highlighted = true) {
            OutlinedTextField(
                value = prompt,
                onValueChange = { incoming ->
                    val bounded = incoming.take(maxUserPromptLength)
                    prompt = bounded
                    onPromptChanged(bounded)
                },
                label = { Text("Décrivez l'image à créer ou modifier") },
                placeholder = { Text("Ex : Une ville africaine futuriste éclairée par des tours vert émeraude la nuit") },
                supportingText = if (prompt.length >= maxUserPromptLength - 200) {
                    { Text("${prompt.length} / $maxUserPromptLength caractères") }
                } else {
                    null
                },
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
                        onClick = {
                            selectedStyle = style
                            onStyleChanged(style)
                        },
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
                    IconButton(
                        onClick = {
                            referenceBitmap = null
                            onReferenceBitmapChanged(null)
                        },
                        modifier = Modifier.testTag("image_clear_reference_button")
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Retirer l'image de référence")
                    }
                }
            }

            val activeRefBitmap = referenceBitmap?.takeUnless { it.isRecycled }
            if (activeRefBitmap != null) {
                Spacer(modifier = Modifier.height(8.dp))
                Image(
                    bitmap = activeRefBitmap.asImageBitmap(),
                    contentDescription = "Image de référence sélectionnée",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(96.dp)
                        .clip(MaterialTheme.shapes.small)
                        .testTag("image_reference_preview")
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            val isServiceNotConfigured = !isServiceConfigured ||
                (imageState is ImageGenUiState.Error && imageState.errorCode == "SERVICE_NOT_CONFIGURED")
            Button(
                onClick = {
                    val fullPrompt = buildStudioImagePrompt(prompt, selectedStyle)
                    if (fullPrompt.isNotBlank()) {
                        onGenerate(fullPrompt, activeRefBitmap)
                    }
                },
                enabled = !isServiceNotConfigured &&
                    prompt.isNotBlank() &&
                    imageState !is ImageGenUiState.Loading &&
                    remainingCooldownSec <= 0 &&
                    !isDecodingReference,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("generate_image_button")
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    when {
                        isServiceNotConfigured -> "Service non configuré"
                        isDecodingReference -> "Préparation de l'image..."
                        remainingCooldownSec > 0 -> "Patientez ${formatSafeCooldownDurationFr(remainingCooldownSec)}"
                        referenceBitmap != null -> "Retoucher avec YA FATOU AI"
                        else -> "Générer l'image"
                    }
                )
            }
        }

        when (imageState) {
            ImageGenUiState.Idle -> {
                if (!isServiceConfigured) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("image_error_card")
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Le service Studio Images (Cloudflare Workers AI) n’est pas encore configuré sur cette version.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag("image_error_message")
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Déployez le Worker Cloudflare et renseignez son URL HTTPS publique dans cloudflare_image_worker_url.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag("image_error_detail_hint")
                            )
                        }
                    }
                }
            }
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
                val resultBmp = imageState.bitmap
                NeonGlowCard(highlighted = true) {
                    if (!resultBmp.isRecycled) {
                        Image(
                            bitmap = resultBmp.asImageBitmap(),
                            contentDescription = "Image générée par YA FATOU AI",
                            contentScale = ContentScale.FillWidth,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .testTag("image_generated_preview")
                        )
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Button(
                            onClick = {
                                val savedToGallery = saveBitmapToGallery(context, imageState.bitmap)
                                if (!savedToGallery) {
                                    pendingSaveBitmap = imageState.bitmap
                                    saveDocumentLauncher.launch("yafatou_ai_${System.currentTimeMillis()}.png")
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("image_save_button")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Enregistrer")
                        }
                        OutlinedButton(
                            onClick = { shareGeneratedBitmap(context, imageState.bitmap) },
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("image_share_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Partager")
                        }
                    }
                }
            }

            is ImageGenUiState.Error -> {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_error_card")
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = imageState.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.testTag("image_error_message")
                        )
                        if (!imageState.detailHint.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = imageState.detailHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag("image_error_detail_hint")
                            )
                        }
                        if (remainingCooldownSec > 0) {
                            Spacer(modifier = Modifier.height(6.dp))
                            val formattedWait = formatSafeCooldownDurationFr(remainingCooldownSec)
                            val resetNote = if (remainingCooldownSec >= 120) " (00h00 UTC)" else ""
                            Text(
                                text = "Nouvelle tentative manuelle possible dans $formattedWait$resetNote.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag("image_cooldown_hint")
                            )
                        } else if (imageState.canRetryImmediately) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Vous pouvez réessayer dès maintenant.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.testTag("image_retry_ready_hint")
                            )
                        }
                    }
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

    var manualTranscript by rememberSaveable { mutableStateOf("") }
    var autoSpeakReply by rememberSaveable { mutableStateOf(true) }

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
                    Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = null, tint = glow.neonAccent)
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

private fun saveBitmapToGallery(context: Context, bitmap: Bitmap): Boolean {
    if (bitmap.isRecycled || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        // Android 7–9 uses zero-permission SAF CreateDocument picker rather than requesting WRITE_EXTERNAL_STORAGE.
        return false
    }
    return runCatching {
        val filename = "yafatou_ai_${System.currentTimeMillis()}.png"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, filename)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/YaFatouAI")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("Impossible d'accéder à la galerie.")
        context.contentResolver.openOutputStream(uri)?.use { out ->
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                "Compression PNG impossible."
            }
        } ?: throw IllegalStateException("Flux galerie indisponible.")
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
        Toast.makeText(context, "Image enregistrée dans Pictures/YaFatouAI", Toast.LENGTH_LONG).show()
        true
    }.getOrElse { false }
}

internal fun createSharedImageUri(context: Context, bitmap: Bitmap): Uri {
    val shareDir = File(context.cacheDir, "shared_images").apply {
        if (!exists()) mkdirs()
        runCatching {
            val cutoff = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
            listFiles()?.forEach { file ->
                if (file.isFile && file.lastModified() in 1 until cutoff) {
                    file.delete()
                }
            }
        }
    }
    val outFile = File(shareDir, "yafatou_share_${System.currentTimeMillis()}.png")
    outFile.outputStream().use { out ->
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
            "Compression PNG impossible."
        }
    }
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
}

private fun shareGeneratedBitmap(context: Context, bitmap: Bitmap) {
    if (bitmap.isRecycled) {
        Toast.makeText(context, "Image expirée en mémoire. Relancez la génération.", Toast.LENGTH_LONG).show()
        return
    }
    runCatching {
        val uri = createSharedImageUri(context, bitmap)
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(shareIntent, "Partager l'image YA FATOU AI"))
    }.onFailure { err ->
        Toast.makeText(
            context,
            err.localizedMessage ?: "Impossible de partager l'image.",
            Toast.LENGTH_LONG
        ).show()
    }
}

package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.PermMedia
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.core.rememberCameraPhotoLauncher
import com.example.data.AttachmentProcessor
import com.example.data.WebSearchBundle
import com.example.model.AiStreamState
import com.example.model.AttachmentKind
import com.example.model.MediaAttachment
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.StreamingAiOutputCard
import com.example.ui.theme.LocalYaFatouGlow
import kotlinx.coroutines.launch

@Composable
fun WebSearchScreen(
    webSearchState: AiStreamState,
    webBundle: WebSearchBundle?,
    isSpeaking: Boolean,
    onRunSearch: (String) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current
    var query by rememberSaveable { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("web_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Recherche Web Temps Réel", style = MaterialTheme.typography.headlineSmall)
        }

        NeonGlowCard(highlighted = true) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Rechercher une information récente") },
                placeholder = { Text("Ex : Nouveautés Android 16, cours du Bitcoin, actualités IA...") },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Public, contentDescription = null, tint = glow.neonAccent) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("web_search_input")
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onRunSearch(query) },
                enabled = query.isNotBlank() && webSearchState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("web_search_button")
            ) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Rechercher & Synthétiser")
            }
        }

        StreamingAiOutputCard(
            state = webSearchState,
            title = "Synthèse Web YA FATOU AI",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text -> onSaveFavorite(query.take(48), text) },
            onRetry = { onRunSearch(query) }
        )

        if (webBundle != null && webBundle.snippets.isNotEmpty()) {
            Text(
                text = "Sources Web en direct (${webBundle.snippets.size})",
                style = MaterialTheme.typography.titleMedium,
                color = glow.neonAccent
            )
            webBundle.snippets.forEachIndexed { idx, snippet ->
                Surface(
                    onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, snippet.url.toUri()))
                        }
                    },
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
                                text = "[${idx + 1}] ${snippet.title}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (snippet.snippet.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = snippet.snippet,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = snippet.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = glow.neonAccent
                            )
                        }
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Ouvrir le lien",
                            tint = glow.neonAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TranslatorScreen(
    translateState: AiStreamState,
    isListening: Boolean,
    isSpeaking: Boolean,
    onTranslate: (String, String, String) -> Unit,
    onStartDictation: ((String) -> Unit) -> Unit,
    onStopDictation: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current

    val languages = listOf(
        "Français", "Anglais", "Espagnol", "Arabe", "Wolof",
        "Allemand", "Portugais", "Italien", "Chinois", "Japonais"
    )
    var sourceLang by rememberSaveable { mutableStateOf("Français") }
    var targetLang by rememberSaveable { mutableStateOf("Anglais") }
    var inputText by rememberSaveable { mutableStateOf("") }

    val audioPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onStartDictation { spoken -> inputText = spoken }
        } else {
            Toast.makeText(context, "Permission microphone refusée.", Toast.LENGTH_SHORT).show()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("translate_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Traducteur Multilingue", style = MaterialTheme.typography.headlineSmall)
        }

        NeonGlowCard(highlighted = true) {
            Text("Langue source", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                languages.forEach { lang ->
                    FilterChip(
                        selected = sourceLang == lang,
                        onClick = { sourceLang = lang },
                        label = { Text(lang) }
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                IconButton(
                    onClick = {
                        val tmp = sourceLang
                        sourceLang = targetLang
                        targetLang = tmp
                    }
                ) {
                    Icon(
                        imageVector = Icons.Default.SwapHoriz,
                        contentDescription = "Inverser les langues",
                        tint = glow.neonAccent
                    )
                }
            }

            Text("Langue cible", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                languages.forEach { lang ->
                    FilterChip(
                        selected = targetLang == lang,
                        onClick = { targetLang = lang },
                        label = { Text(lang) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                label = { Text("Texte à traduire") },
                minLines = 3,
                maxLines = 6,
                trailingIcon = {
                    IconButton(
                        onClick = {
                            if (isListening) {
                                onStopDictation()
                            } else {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    onStartDictation { spoken -> inputText = spoken }
                                } else {
                                    audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                    ) {
                        Icon(
                            imageVector = if (isListening) Icons.Default.Stop else Icons.Default.Mic,
                            contentDescription = "Dicter le texte",
                            tint = glow.neonAccent
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("translate_input")
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onTranslate(inputText, sourceLang, targetLang) },
                enabled = inputText.isNotBlank() && translateState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("translate_button")
            ) {
                Icon(Icons.Default.Translate, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Traduire ($sourceLang → $targetLang)")
            }
        }

        StreamingAiOutputCard(
            state = translateState,
            title = "Traduction ($targetLang)",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text -> onSaveFavorite("$sourceLang → $targetLang", text) },
            onRetry = { onTranslate(inputText, sourceLang, targetLang) }
        )
    }
}

@Composable
fun DocumentAnalyzerScreen(
    docState: AiStreamState,
    isSpeaking: Boolean,
    onAnalyze: (MediaAttachment, String) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current

    var selectedAttachment by remember { mutableStateOf<MediaAttachment?>(null) }
    var instruction by rememberSaveable { mutableStateOf("Résume les points clés et analyse la structure en détail.") }

    val quickPresets = listOf(
        "Résume les points clés et conclusions",
        "Extrais les données structurées (tableau / JSON)",
        "Audite la qualité, les bugs et la sécurité du code",
        "Décris le contenu visuel / vidéo scène par scène"
    )

    val docPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { selectedAttachment = it }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Fichier invalide", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    val mediaPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { selectedAttachment = it }
                    .onFailure {
                        Toast.makeText(context, it.localizedMessage ?: "Média invalide", Toast.LENGTH_LONG).show()
                    }
            }
        }
    }

    val launchCamera = rememberCameraPhotoLauncher(
        context = context,
        onPhotoCaptured = { uri ->
            scope.launch {
                AttachmentProcessor.loadAttachment(context, uri)
                    .onSuccess { selectedAttachment = it }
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
            IconButton(onClick = onBack, modifier = Modifier.testTag("docs_back_button")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour")
            }
            Spacer(modifier = Modifier.width(6.dp))
            Text("Analyse Documents & Médias", style = MaterialTheme.typography.headlineSmall)
        }

        NeonGlowCard(highlighted = true) {
            Text(
                text = "Formats pris en charge : PDF, TXT, MD, CSV, JSON, XML, HTML, Kotlin, Python, Java, SQL, Images, Photos caméra et Vidéos.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        docPicker.launch(
                            arrayOf(
                                "application/pdf",
                                "text/*",
                                "application/json",
                                "application/xml",
                                "application/octet-stream"
                            )
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("docs_pick_file_button")
                ) {
                    Icon(Icons.Default.AttachFile, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Fichier / Code")
                }
                OutlinedButton(
                    onClick = {
                        mediaPicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("docs_pick_media_button")
                ) {
                    Icon(Icons.Default.PermMedia, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Galerie")
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = { launchCamera() },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("docs_camera_button")
            ) {
                Icon(Icons.Default.PhotoCamera, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Prendre une photo (Caméra)")
            }

            if (selectedAttachment != null) {
                val att = selectedAttachment!!
                val previewBmp = remember(att.uriString, att.sizeBytes) {
                    if (att.kind == AttachmentKind.IMAGE) AttachmentProcessor.decodeBitmap(att) else null
                }
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    border = BorderStroke(1.dp, glow.neonAccent),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        if (previewBmp != null) {
                            Image(
                                bitmap = previewBmp.asImageBitmap(),
                                contentDescription = "Aperçu de l'image sélectionnée",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(56.dp)
                                    .clip(MaterialTheme.shapes.small)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${att.kind.label} : ${att.displayName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = glow.neonAccent
                            )
                            Text(
                                text = "${att.mimeType} · ${(att.sizeBytes / 1024).coerceAtLeast(1)} Ko",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickPresets.forEach { preset ->
                    FilterChip(
                        selected = instruction == preset,
                        onClick = { instruction = preset },
                        label = { Text(preset) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = instruction,
                onValueChange = { instruction = it },
                label = { Text("Instruction d'analyse") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = {
                    val att = selectedAttachment
                    if (att != null) {
                        onAnalyze(att, instruction)
                    }
                },
                enabled = selectedAttachment != null && docState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("analyze_document_button")
            ) {
                Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Lancer l'analyse IA")
            }
        }

        StreamingAiOutputCard(
            state = docState,
            title = "Rapport d'analyse (${selectedAttachment?.displayName ?: "Fichier"})",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text ->
                onSaveFavorite("Analyse : ${selectedAttachment?.displayName ?: "Document"}", text)
            }
        )
    }
}

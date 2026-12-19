package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.AiProxyHealthResult
import com.example.core.AiProxyRuntimeState
import com.example.core.saveAiProxyUrl
import com.example.data.YaFatouAiService
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalYaFatouGlow
import kotlinx.coroutines.launch

@Composable
fun ProfileAndSettingsScreen(
    profile: UserProfile,
    isOnline: Boolean,
    aiService: YaFatouAiService,
    onSavePreferences: (
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: AppThemeMode,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val glow = LocalYaFatouGlow.current

    var displayName by remember(profile.displayName) { mutableStateOf(profile.displayName) }
    var language by remember(profile.language) { mutableStateOf(profile.language) }
    var schoolLevel by remember(profile.schoolLevel) { mutableStateOf(profile.schoolLevel) }
    var themeMode by remember(profile.themeMode) {
        mutableStateOf(
            AppThemeMode.entries.firstOrNull { it.name == profile.themeMode }
                ?: AppThemeMode.OBSIDIAN_NEON
        )
    }
    var webSearchDefault by remember(profile.webSearchDefault) { mutableStateOf(profile.webSearchDefault) }
    var autoReadAloud by remember(profile.autoReadAloud) { mutableStateOf(profile.autoReadAloud) }
    var reasoningMode by remember(profile.reasoningMode) { mutableStateOf(profile.reasoningMode) }

    val proxySnapshot by AiProxyRuntimeState.stateFlow.collectAsStateWithLifecycle()
    var proxyUrlInput by remember(proxySnapshot.serverUrl) { mutableStateOf(proxySnapshot.serverUrl) }
    var proxyUrlFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var isTestingServer by remember { mutableStateOf(false) }
    var healthTestStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    val languageOptions = listOf(
        "fr" to "Français",
        "en" to "English",
        "es" to "Español",
        "ar" to "العربية",
        "wo" to "Wolof"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeonGlowCard(highlighted = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Person,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(34.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = profile.displayName,
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = "Mode local sans compte · 100% gratuit",
                        style = MaterialTheme.typography.bodySmall,
                        color = glow.neonAccent
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = displayName,
                onValueChange = { displayName = it },
                label = { Text("Nom affiché") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }

        NeonGlowCard {
            Text("Langue principale", style = MaterialTheme.typography.titleMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                languageOptions.forEach { (code, label) ->
                    FilterChip(
                        selected = language == code,
                        onClick = { language = code },
                        label = { Text(label) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Niveau scolaire par défaut", style = MaterialTheme.typography.titleMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SchoolLevel.entries.forEach { lvl ->
                    FilterChip(
                        selected = schoolLevel == lvl.name,
                        onClick = { schoolLevel = lvl.name },
                        label = { Text(lvl.label) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Thème YA FATOU AI", style = MaterialTheme.typography.titleMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AppThemeMode.entries.forEach { mode ->
                    FilterChip(
                        selected = themeMode == mode,
                        onClick = { themeMode = mode },
                        label = { Text(mode.label) }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Text("Mode de raisonnement par défaut", style = MaterialTheme.typography.titleMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReasoningMode.entries.forEach { mode ->
                    FilterChip(
                        selected = reasoningMode == mode.name,
                        onClick = { reasoningMode = mode.name },
                        label = { Text(mode.label) }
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
                Column(modifier = Modifier.weight(1f)) {
                    Text("Recherche Web par défaut", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Active l'accès Web en temps réel automatiquement dans chaque nouvelle discussion.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = webSearchDefault,
                    onCheckedChange = { webSearchDefault = it },
                    modifier = Modifier.testTag("switch_web_default")
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Lecture vocale automatique", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Lit à voix haute les réponses générées par YA FATOU AI.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = autoReadAloud,
                    onCheckedChange = { autoReadAloud = it },
                    modifier = Modifier.testTag("switch_auto_tts")
                )
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    onSavePreferences(
                        displayName,
                        language,
                        schoolLevel,
                        themeMode,
                        webSearchDefault,
                        autoReadAloud,
                        reasoningMode
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_preferences_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Enregistrer les préférences")
            }
        }

        NeonGlowCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Smartphone,
                    contentDescription = null,
                    tint = glow.neonAccent
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Données locales & confidentialité",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Vos conversations, favoris et recherches sont stockés directement sur cet appareil. Aucun compte ni paiement n'est requis, et aucune clé API Gemini n'est enregistrée dans l'application.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        NeonGlowCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Cloud, contentDescription = null, tint = glow.neonAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Serveur IA & Diagnostic", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isOnline && proxySnapshot.isConfigured) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (isOnline && proxySnapshot.isConfigured) glow.neonAccent else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        !isOnline -> "Hors ligne · Vérifiez votre connexion Internet"
                        proxySnapshot.isConfigured -> "Réseau connecté · Serveur intermédiaire configuré"
                        else -> "Réseau connecté · URL du serveur IA non configurée"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = proxyUrlInput,
                onValueChange = {
                    proxyUrlInput = it
                    if (proxyUrlFeedback != null) proxyUrlFeedback = null
                },
                label = { Text("URL publique du serveur IA") },
                placeholder = { Text("https://votre-serveur-yafatou.run.app") },
                singleLine = true,
                supportingText = {
                    Text(
                        if (BuildConfig.DEBUG) {
                            "Adresse publique du serveur intermédiaire (pas une clé API). HTTPS requis (HTTP autorisé uniquement pour 10.0.2.2 / localhost en Debug)."
                        } else {
                            "Adresse HTTPS publique du serveur intermédiaire (pas une clé API secrète)."
                        }
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_proxy_url_input")
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = {
                    saveAiProxyUrl(context, proxyUrlInput)
                        .onSuccess { savedUrl ->
                            proxyUrlInput = savedUrl
                            val msg = if (savedUrl.isNotEmpty()) {
                                "URL du serveur IA enregistrée : $savedUrl"
                            } else {
                                "URL personnalisée effacée."
                            }
                            proxyUrlFeedback = true to msg
                            healthTestStatus = null
                        }
                        .onFailure { err ->
                            proxyUrlFeedback = false to (err.message ?: "URL du serveur IA invalide.")
                        }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_ai_proxy_url_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Enregistrer l'URL du serveur")
            }

            proxyUrlFeedback?.let { (ok, msg) ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, if (ok) glow.neonAccent else MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_proxy_url_feedback")
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            val diagSummary = buildString {
                appendLine("Mode : Local sans compte · 100% gratuit")
                appendLine("Package APK : ${context.packageName}")
                appendLine("Build : ${if (BuildConfig.DEBUG) "Debug" else "Release"}")
                appendLine("Serveur IA : ${if (proxySnapshot.isConfigured) "Configuré" else "Non configuré"}")
                if (proxySnapshot.serverUrl.isNotBlank()) {
                    appendLine("URL serveur : ${proxySnapshot.serverUrl}")
                }
                appendLine(
                    "Joignabilité : " + when (proxySnapshot.serverReachable) {
                        true -> "Serveur joint"
                        false -> "Injoignable"
                        null -> "Non testé"
                    }
                )
                appendLine(
                    "Clé Gemini (serveur) : " + when (proxySnapshot.geminiConfiguredOnServer) {
                        true -> "Configurée côté serveur"
                        false -> "Absente côté serveur"
                        null -> "Inconnue"
                    }
                )
                if (proxySnapshot.primaryModel.isNotBlank()) {
                    appendLine("Modèle principal : ${proxySnapshot.primaryModel}")
                }
                if (proxySnapshot.fallbackModel.isNotBlank()) {
                    appendLine("Modèle secours : ${proxySnapshot.fallbackModel}")
                }
                if (proxySnapshot.imageModel.isNotBlank()) {
                    appendLine("Modèle image : ${proxySnapshot.imageModel}")
                }
                if (!proxySnapshot.lastErrorCode.isNullOrBlank()) {
                    append("Dernière erreur : ${proxySnapshot.lastErrorCode}")
                } else {
                    append("Dernière erreur : Aucune")
                }
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, glow.cardBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_proxy_diagnostic_card")
            ) {
                Text(
                    text = diagSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }

            proxySnapshot.lastErrorMessage?.takeIf { it.isNotBlank() }?.let { errMsg ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errMsg,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            healthTestStatus?.let { (ok, message) ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, if (ok) glow.neonAccent else MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_proxy_health_banner")
                ) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        isTestingServer = true
                        healthTestStatus = null
                        scope.launch {
                            healthTestStatus = when (val res = aiService.checkServerHealth()) {
                                is AiProxyHealthResult.Ready -> {
                                    val modelInfo = buildList {
                                        if (res.primaryModel.isNotBlank()) {
                                            val st = when (res.primaryAvailable) {
                                                true -> "OK"
                                                false -> "indisponible"
                                                null -> "non vérifié"
                                            }
                                            add("${res.primaryModel} ($st)")
                                        }
                                        if (res.fallbackModel.isNotBlank()) {
                                            val st = when (res.fallbackAvailable) {
                                                true -> "OK"
                                                false -> "indisponible"
                                                null -> "non vérifié"
                                            }
                                            add("${res.fallbackModel} ($st)")
                                        }
                                        if (res.imageModel.isNotBlank()) {
                                            val st = when (res.imageAvailable) {
                                                true -> "OK"
                                                false -> "indisponible"
                                                null -> "non vérifié"
                                            }
                                            add("${res.imageModel} ($st)")
                                        }
                                    }.joinToString(", ")
                                    true to "Serveur IA prêt. Modèles : ${modelInfo.ifBlank { "configurés" }}."
                                }
                                is AiProxyHealthResult.NotReady ->
                                    false to "${res.code} : ${res.message}"
                            }
                            isTestingServer = false
                        }
                    },
                    enabled = !isTestingServer,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("verify_ai_connection_button")
                ) {
                    if (isTestingServer) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Tester le serveur IA")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val fullReport = buildString {
                            appendLine(diagSummary)
                            proxySnapshot.lastErrorMessage?.let { appendLine("Détail : $it") }
                            healthTestStatus?.let { appendLine("Test serveur : ${it.second}") }
                        }
                        copyTextToClipboard(context, "Diagnostic YA FATOU AI", fullReport)
                    },
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("copy_diagnostics_button")
                ) {
                    Text("Copier")
                }
            }
        }
    }
}

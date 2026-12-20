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
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Key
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.GeminiHealthResult
import com.example.core.GeminiKeyStore
import com.example.core.GeminiRuntimeState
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

    val geminiSnapshot by GeminiRuntimeState.stateFlow.collectAsStateWithLifecycle()
    var apiKeyInput by remember { mutableStateOf("") }
    var keyFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var isTestingGemini by remember { mutableStateOf(false) }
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

        NeonGlowCard(highlighted = geminiSnapshot.hasApiKey) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Key, contentDescription = null, tint = glow.neonAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clé Gemini personnelle & Diagnostic", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (isOnline && geminiSnapshot.hasApiKey) Icons.Default.CheckCircle else Icons.Default.Warning,
                    contentDescription = null,
                    tint = if (isOnline && geminiSnapshot.hasApiKey) glow.neonAccent else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = when {
                        !isOnline -> "Hors ligne · Vérifiez votre connexion Internet"
                        geminiSnapshot.hasApiKey -> "Réseau connecté · Clé enregistrée (${geminiSnapshot.maskedKeyHint})"
                        else -> "Aucune clé Gemini enregistrée sur cet appareil"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Créez gratuitement votre clé personnelle sur Google AI Studio (aistudio.google.com/apikey) et collez-la ci-dessous. Elle est chiffrée localement via Android Keystore, exclue des sauvegardes et envoyée uniquement en HTTPS à l'API officielle Google Gemini (sans Firebase ni serveur intermédiaire).",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = {
                    apiKeyInput = it
                    if (keyFeedback != null) keyFeedback = null
                },
                label = { Text("Clé API Gemini personnelle (masquée)") },
                placeholder = { Text("AIza...") },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                supportingText = {
                    Text("Stockée chiffrée sur cet appareil uniquement (jamais affichée ni journalisée).")
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gemini_api_key_input")
            )
            Spacer(modifier = Modifier.height(6.dp))
            Button(
                onClick = {
                    GeminiKeyStore.savePersonalApiKey(context, apiKeyInput)
                        .onSuccess { maskedHint ->
                            apiKeyInput = ""
                            keyFeedback = true to "Clé Gemini enregistrée et chiffrée localement ($maskedHint). Appuyez sur « Tester Gemini » pour vérifier la connexion."
                            healthTestStatus = null
                        }
                        .onFailure { err ->
                            keyFeedback = false to (err.message ?: "Impossible d'enregistrer la clé Gemini.")
                        }
                },
                enabled = apiKeyInput.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("save_gemini_api_key_button")
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Enregistrer ma clé Gemini")
            }

            if (geminiSnapshot.hasApiKey) {
                Spacer(modifier = Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        val cleared = GeminiKeyStore.clearPersonalApiKey(context)
                        apiKeyInput = ""
                        healthTestStatus = null
                        keyFeedback = if (cleared) {
                            true to "Clé Gemini supprimée de cet appareil."
                        } else {
                            false to "Impossible de supprimer la clé locale."
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("delete_gemini_api_key_button")
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Supprimer ma clé")
                }
            }

            keyFeedback?.let { (ok, msg) ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, if (ok) glow.neonAccent else MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gemini_key_feedback")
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
                appendLine("Mode : Direct API Gemini (BYOK) · Sans Firebase")
                appendLine("Package APK : ${context.packageName}")
                appendLine("Build : ${if (BuildConfig.DEBUG) "Debug" else "Release"}")
                appendLine(
                    "Clé personnelle : " + if (geminiSnapshot.hasApiKey) {
                        "Enregistrée chiffrée (${geminiSnapshot.maskedKeyHint})"
                    } else {
                        "Non configurée"
                    }
                )
                appendLine(
                    "Connexion Gemini : " + when (geminiSnapshot.apiReachable) {
                        true -> "Validée"
                        false -> "Échec"
                        null -> "Non testée"
                    }
                )
                appendLine("Modèle principal : ${geminiSnapshot.primaryModel}")
                appendLine("Modèle secours : ${geminiSnapshot.fallbackModel}")
                appendLine("Modèle image : ${geminiSnapshot.imageModel}")
                if (!geminiSnapshot.lastErrorCode.isNullOrBlank()) {
                    append("Dernière erreur : ${geminiSnapshot.lastErrorCode}")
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
                    .testTag("gemini_diagnostic_card")
            ) {
                Text(
                    text = diagSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }

            geminiSnapshot.lastErrorMessage?.takeIf { it.isNotBlank() }?.let { errMsg ->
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
                        .testTag("gemini_health_banner")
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
                        isTestingGemini = true
                        healthTestStatus = null
                        scope.launch {
                            healthTestStatus = when (val res = aiService.checkConnection()) {
                                is GeminiHealthResult.Ready -> {
                                    val models = listOf(
                                        "${res.primaryModel} (${if (res.primaryAvailable) "OK" else "indisponible"})",
                                        "${res.fallbackModel} (${if (res.fallbackAvailable) "OK" else "indisponible"})",
                                        "${res.imageModel} (${if (res.imageAvailable) "OK" else "indisponible"})"
                                    ).joinToString(", ")
                                    true to "Connexion Gemini validée. Modèles : $models."
                                }
                                is GeminiHealthResult.NotReady ->
                                    false to "${res.code} : ${res.message}"
                            }
                            isTestingGemini = false
                        }
                    },
                    enabled = !isTestingGemini,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("verify_ai_connection_button")
                ) {
                    if (isTestingGemini) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Tester Gemini")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val fullReport = buildString {
                            appendLine(diagSummary)
                            geminiSnapshot.lastErrorMessage?.let { appendLine("Détail : $it") }
                            healthTestStatus?.let { appendLine("Test Gemini : ${it.second}") }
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
                text = "Vos conversations, favoris et recherches sont stockés directement sur cet appareil. Aucune clé développeur n'est intégrée dans l'APK : seule votre clé personnelle chiffrée via Android Keystore est utilisée.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

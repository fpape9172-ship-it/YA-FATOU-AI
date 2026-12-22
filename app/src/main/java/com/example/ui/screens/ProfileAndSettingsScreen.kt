package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import android.widget.Toast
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.core.AppCheckDiagnosticState
import com.example.core.GeminiDirectDefaults
import com.example.core.GeminiHealthResult
import com.example.core.GeminiRuntimeState
import com.example.core.copySensitiveTokenToClipboard
import com.example.core.maskDebugTokenForDisplay
import com.example.core.readLocalDebugAppCheckToken
import com.example.data.YaFatouAiService
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.ui.components.NeonGlowCard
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
    val appCheckSnapshot by AppCheckDiagnosticState.stateFlow.collectAsStateWithLifecycle()
    var isTestingConnection by remember { mutableStateOf(false) }
    var connectionFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
    var localDebugToken by remember {
        mutableStateOf(if (BuildConfig.DEBUG) readLocalDebugAppCheckToken(context) else null)
    }
    var revealDebugToken by remember { mutableStateOf(false) }
    var isReadingDebugToken by remember { mutableStateOf(false) }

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

        NeonGlowCard(highlighted = geminiSnapshot.apiReachable == true) {
            fun notifyConnection(ok: Boolean, message: String) {
                connectionFeedback = ok to message
                runCatching {
                    Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.CloudDone, contentDescription = null, tint = glow.neonAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Connexion Gemini", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = "Firebase AI Logic · Aucune clé personnelle requise",
                        style = MaterialTheme.typography.bodySmall,
                        color = glow.neonAccent
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))

            val isConnected = geminiSnapshot.apiReachable == true
            val isFailed = connectionFeedback?.first == false ||
                geminiSnapshot.apiReachable == false ||
                !geminiSnapshot.lastErrorCode.isNullOrBlank()
            val statusHeadline = when {
                isTestingConnection -> "Test de connexion en cours…"
                !isOnline -> "Hors ligne"
                isConnected -> "Gemini connecté"
                isFailed -> "Échec de connexion"
                else -> "Prêt · Protégé par Firebase App Check"
            }

            Surface(
                shape = MaterialTheme.shapes.small,
                color = when {
                    isConnected && isOnline -> MaterialTheme.colorScheme.primaryContainer
                    isFailed || !isOnline -> MaterialTheme.colorScheme.errorContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerHigh
                },
                border = BorderStroke(
                    1.dp,
                    when {
                        isConnected && isOnline -> glow.neonAccent
                        isFailed || !isOnline -> MaterialTheme.colorScheme.error
                        else -> glow.cardBorder
                    }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gemini_connection_status_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(10.dp)
                ) {
                    Icon(
                        imageVector = when {
                            isConnected && isOnline -> Icons.Default.CheckCircle
                            isFailed || !isOnline -> Icons.Default.Warning
                            else -> Icons.Default.Shield
                        },
                        contentDescription = null,
                        tint = when {
                            isConnected && isOnline -> glow.neonAccent
                            isFailed || !isOnline -> MaterialTheme.colorScheme.error
                            else -> glow.neonAccent
                        },
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = statusHeadline,
                        style = MaterialTheme.typography.bodyMedium,
                        color = when {
                            isConnected && isOnline -> MaterialTheme.colorScheme.onPrimaryContainer
                            isFailed || !isOnline -> MaterialTheme.colorScheme.onErrorContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            val detailMessage = connectionFeedback?.second
                ?.takeIf { it != statusHeadline }
                ?: if (isFailed && !geminiSnapshot.lastErrorMessage.isNullOrBlank()) {
                    geminiSnapshot.lastErrorMessage
                } else {
                    null
                }
            detailMessage?.let { msg ->
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = msg,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (connectionFeedback?.first == true) {
                        glow.neonAccent
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("gemini_connection_feedback")
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "Projet : ${GeminiDirectDefaults.FIREBASE_PROJECT_ID}\n" +
                    "Backend : ${GeminiDirectDefaults.AI_PROVIDER_LABEL}\n" +
                    "Endpoint : ${GeminiDirectDefaults.AI_ENDPOINT_URL} · ${GeminiDirectDefaults.AI_SDK_VERSION}\n" +
                    "Modèles : ${geminiSnapshot.primaryModel} → ${geminiSnapshot.fallbackModel} → ${geminiSnapshot.secondaryFallbackModel} (images : ${geminiSnapshot.imageModel})\n" +
                    "Modèle actif : ${geminiSnapshot.activeModel ?: "non testé"}\n" +
                    "App Check : ${appCheckSnapshot.summaryLabel()}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("app_check_diagnostic_info")
            )

            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = {
                    if (isTestingConnection) return@Button
                    if (!isOnline) {
                        notifyConnection(false, "Hors ligne · Vérifiez votre connexion Internet.")
                        return@Button
                    }
                    isTestingConnection = true
                    connectionFeedback = null
                    scope.launch {
                        when (val res = aiService.checkConnection()) {
                            is GeminiHealthResult.Ready ->
                                notifyConnection(true, "Gemini connecté (${res.activeModel})")
                            is GeminiHealthResult.NotReady -> {
                                val statusTag = if (res.httpStatus > 0) " · HTTP ${res.httpStatus}" else ""
                                notifyConnection(false, "${res.message} [${res.code}$statusTag]")
                            }
                        }
                        if (BuildConfig.DEBUG) {
                            localDebugToken = readLocalDebugAppCheckToken(context)
                        }
                        isTestingConnection = false
                    }
                },
                enabled = !isTestingConnection,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("test_gemini_connection_button")
            ) {
                if (isTestingConnection) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Test en cours…")
                } else {
                    Text("Tester la connexion Gemini")
                }
            }

            if (BuildConfig.DEBUG) {
                Spacer(modifier = Modifier.height(14.dp))
                HorizontalDivider(color = glow.cardBorder)
                Spacer(modifier = Modifier.height(12.dp))

                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = BorderStroke(1.dp, glow.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_appcheck_token_panel")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Shield,
                                contentDescription = null,
                                tint = glow.neonAccent,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Jeton App Check Debug (sans ADB)",
                                style = MaterialTheme.typography.titleSmall,
                                color = glow.neonAccent
                            )
                        }
                        Text(
                            text = if (localDebugToken.isNullOrBlank()) {
                                "Attestation Firebase uniquement (aucune clé API Gemini requise). Appuyez sur « Générer / Lire » pour créer le jeton Debug de cet appareil."
                            } else {
                                "Attestation appareil (pas une clé API Gemini) · Build Debug uniquement · Ne partagez jamais ce jeton publiquement."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        localDebugToken?.let { token ->
                            Surface(
                                shape = MaterialTheme.shapes.extraSmall,
                                color = MaterialTheme.colorScheme.surface,
                                border = BorderStroke(1.dp, glow.cardBorder),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (revealDebugToken) token else maskDebugTokenForDisplay(token),
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier
                                        .padding(10.dp)
                                        .testTag("debug_appcheck_token_value")
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    if (isReadingDebugToken) return@OutlinedButton
                                    isReadingDebugToken = true
                                    scope.launch {
                                        var found = readLocalDebugAppCheckToken(context)
                                        if (found.isNullOrBlank()) {
                                            // Trigger Firebase's own DebugAppCheckProviderFactory to generate & store its local UUID.
                                            runCatching { aiService.probeAppCheckToken() }
                                            found = readLocalDebugAppCheckToken(context)
                                        }
                                        localDebugToken = found
                                        isReadingDebugToken = false
                                        val toastText = if (!found.isNullOrBlank()) {
                                            "Jeton Debug prêt (masqué par sécurité)."
                                        } else {
                                            "Jeton introuvable. Lancez d'abord « Tester la connexion Gemini »."
                                        }
                                        runCatching {
                                            Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                enabled = !isReadingDebugToken,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp)
                                    .testTag("read_debug_appcheck_token_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isReadingDebugToken) "Lecture…" else "Générer / Lire")
                            }

                            if (!localDebugToken.isNullOrBlank()) {
                                OutlinedButton(
                                    onClick = { revealDebugToken = !revealDebugToken },
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("toggle_reveal_debug_token_button")
                                ) {
                                    Icon(
                                        imageVector = if (revealDebugToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (revealDebugToken) "Masquer le jeton Debug" else "Afficher le jeton Debug",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        if (!localDebugToken.isNullOrBlank()) {
                            Button(
                                onClick = {
                                    val token = localDebugToken ?: return@Button
                                    val ok = copySensitiveTokenToClipboard(context, token)
                                    val msg = if (ok) {
                                        "Jeton Debug copié (sensible — ne pas partager)."
                                    } else {
                                        "Impossible de copier le jeton."
                                    }
                                    runCatching {
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .testTag("copy_debug_appcheck_token_button")
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Copier le jeton Debug")
                            }
                        }

                        OutlinedButton(
                            onClick = {
                                val url = "https://console.firebase.google.com/project/${GeminiDirectDefaults.FIREBASE_PROJECT_ID}/appcheck/apps"
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                    )
                                }.onFailure {
                                    runCatching {
                                        Toast.makeText(
                                            context,
                                            "Ouvrez console.firebase.google.com dans votre navigateur.",
                                            Toast.LENGTH_LONG
                                        ).show()
                                    }
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("open_firebase_appcheck_console_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Ouvrir Firebase Console (App Check)")
                        }
                    }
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
                text = "Vos conversations, favoris et recherches sont stockés directement sur cet appareil. Les requêtes Gemini passent par Firebase AI Logic protégé par Firebase App Check, sans clé personnelle à saisir.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

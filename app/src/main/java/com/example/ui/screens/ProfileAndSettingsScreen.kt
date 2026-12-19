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
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material.icons.filled.WorkspacePremium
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
import androidx.credentials.CredentialManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.AppCheckProbeResult
import com.example.core.AppCheckRuntimeState
import com.example.core.DEBUG_PROVIDER_LOGCAT_TAG
import com.example.core.DebugTokenSaveResult
import com.example.core.DebugTokenSource
import com.example.core.clearStoredDebugAppCheckToken
import com.example.core.probeAppCheckToken
import com.example.core.restartAppProcessForAppCheck
import com.example.core.saveDebugAppCheckTokenDetailed
import com.example.data.onGoogleSignInClicked
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.model.UserSubscription
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.copyTextToClipboard
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalYaFatouGlow
import kotlinx.coroutines.launch

@Composable
fun ProfileAndSettingsScreen(
    profile: UserProfile,
    isOnline: Boolean,
    isSignedIn: Boolean,
    subscription: UserSubscription = UserSubscription(),
    onOpenPremium: () -> Unit = {},
    onSavePreferences: (
        displayName: String,
        language: String,
        schoolLevel: String,
        themeMode: AppThemeMode,
        webSearchDefault: Boolean,
        autoReadAloud: Boolean,
        reasoningMode: String
    ) -> Unit,
    onSignOut: () -> Unit,
    onRestartApp: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val credentialManager = remember(context) { CredentialManager.create(context) }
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

    var isSigningIn by remember { mutableStateOf(false) }
    var authError by remember { mutableStateOf<String?>(null) }
    val diagnostics by AppCheckRuntimeState.stateFlow.collectAsStateWithLifecycle()
    var isProbingAppCheck by remember { mutableStateOf(false) }
    var probeStatus by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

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
                        text = if (isSignedIn) {
                            profile.email ?: "Compte Google connecté"
                        } else {
                            "Mode Local · Aucun compte requis"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (isSignedIn) glow.neonAccent else MaterialTheme.colorScheme.onSurfaceVariant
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

        NeonGlowCard(highlighted = subscription.isCurrentlyActive()) {
            val isPremium = subscription.isCurrentlyActive()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.WorkspacePremium,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isPremium) "YA FATOU AI Premium actif" else "Version Gratuite · Passer à Premium",
                        style = MaterialTheme.typography.titleMedium,
                        color = if (isPremium) glow.neonAccent else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (isPremium) {
                            "Abonnement confirmé par le serveur (${subscription.provider ?: "Premium"})."
                        } else {
                            "Mensuel 2 500 FCFA ou Annuel 24 000 FCFA via Wave Business · FALL BUSINESS (sans PIN)."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Button(
                onClick = onOpenPremium,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("open_premium_screen_button")
            ) {
                Icon(Icons.Default.WorkspacePremium, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isPremium) "Gérer mon abonnement" else "Voir les offres Premium")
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
                    imageVector = if (isSignedIn) Icons.Default.CloudDone else Icons.Default.Smartphone,
                    contentDescription = null,
                    tint = glow.neonAccent
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Sauvegarde & Compte (Optionnel)",
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (isSignedIn) {
                    "Synchronisation Cloud Google activée via Firebase Firestore."
                } else {
                    "Vos conversations, favoris et recherches sont sauvegardés localement sur cet appareil sans compte. Vous pouvez connecter Google à tout moment pour sauvegarder dans le Cloud."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (authError != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = authError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            if (!isSignedIn) {
                OutlinedButton(
                    onClick = {
                        isSigningIn = true
                        authError = null
                        onGoogleSignInClicked(
                            context = context,
                            credentialManager = credentialManager,
                            onAuthSuccess = { isSigningIn = false },
                            onAuthError = { msg ->
                                isSigningIn = false
                                authError = msg
                            },
                            scope = scope,
                            onAuthCancelled = { isSigningIn = false }
                        )
                    },
                    enabled = !isSigningIn,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("optional_google_sign_in_button")
                ) {
                    if (isSigningIn) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Login,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Connecter Google (Optionnel)")
                    }
                }
            } else {
                OutlinedButton(
                    onClick = onSignOut,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("sign_out_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Logout,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Se déconnecter (Revenir en mode local)")
                }
            }
        }

        NeonGlowCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Security, contentDescription = null, tint = glow.neonAccent)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Sécurité & Diagnostic IA", style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (isOnline && diagnostics.firebaseInitialized && !diagnostics.isConfigPlaceholder) {
                        glow.neonAccent
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isOnline) {
                        if (isSignedIn) {
                            "Réseau connecté · Cloud Firestore actif · Mode compte"
                        } else {
                            "Réseau connecté · Mode local sans inscription actif"
                        }
                    } else {
                        "Hors ligne · En attente de reconnexion"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            val shortSha1 = diagnostics.signingSha1Hex.ifBlank { "Indisponible" }
            val shortSha256 = diagnostics.signingSha256Hex.ifBlank { "Indisponible" }
            val sigCompatLabel = when {
                diagnostics.signingSha1Hex.isBlank() -> "Indisponible"
                diagnostics.signatureMatchesRegisteredDebug -> "Compatible (Debug enregistré)"
                diagnostics.isDebugBuild -> "SHA-1 différent du Debug enregistré"
                else -> "Clé Release distincte (à enregistrer)"
            }
            val pkgStatus = if (diagnostics.expectedPackageNameMatch) "OK" else "Écart détecté"
            val diagSummary = buildString {
                appendLine("Projet Firebase : ${diagnostics.projectId.ifBlank { "Non défini" }}")
                appendLine("Package APK : ${diagnostics.packageName.ifBlank { context.packageName }} ($pkgStatus)")
                appendLine("Build : ${if (diagnostics.isDebugBuild) "Debug" else "Release"}")
                appendLine("Clé Firebase : ${diagnostics.apiKeyStatus}")
                appendLine("Fournisseur App Check : ${diagnostics.providerInstalled}")
                appendLine("Stratégie : ${diagnostics.appCheckStrategyNote}")
                appendLine("Modèles Gemini : gemini-4-hydrogen / gemini-3.5-flash-lite")
                appendLine("Clé reCAPTCHA XML : ${if (diagnostics.recaptchaKeyPresent) "Présente (format valide)" else "Absente/Invalide"}")
                if (diagnostics.isDebugBuild) {
                    val tokenLabel = buildString {
                        append(diagnostics.debugTokenSource.label)
                        if (diagnostics.requiresProcessRestart) {
                            append(" · redémarrage requis")
                        }
                    }
                    appendLine("Jeton debug : $tokenLabel")
                    if (diagnostics.debugTokenSource == DebugTokenSource.NONE ||
                        diagnostics.debugTokenSource == DebugTokenSource.AUTO_GENERATED
                    ) {
                        appendLine("Tag Logcat debug : $DEBUG_PROVIDER_LOGCAT_TAG")
                    }
                } else {
                    appendLine("Attestation Release : Play Integrity (natif Android)")
                }
                appendLine("Google Play Services : ${diagnostics.playServicesStatus}")
                appendLine("Signature Firebase : $sigCompatLabel")
                appendLine("SHA-1 APK : $shortSha1")
                append("SHA-256 APK : $shortSha256")
            }
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, glow.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = diagSummary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(10.dp)
                )
            }
            diagnostics.lastInitError?.takeIf { it.isNotBlank() }?.let { initErrorText ->
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = initErrorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
            diagnostics.lastFailure?.let { failure ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("http_403_diagnostic_card")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "${failure.title} (${failure.source})",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Code : ${failure.cause.code}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = failure.explanation,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Action : ${failure.nextSteps}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                        Text(
                            text = "Détail technique : ${failure.technicalSummary}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                }
            }
            probeStatus?.let { (ok, message) ->
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, if (ok) glow.neonAccent else MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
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
                        isProbingAppCheck = true
                        probeStatus = null
                        scope.launch {
                            probeStatus = when (val res = probeAppCheckToken(forceRefresh = true)) {
                                is AppCheckProbeResult.Success ->
                                    true to "Jeton App Check validé (${res.provider})."
                                is AppCheckProbeResult.Failure ->
                                    false to "${res.report.title} (${res.report.cause.code}). Consultez le bloc diagnostic ci-dessus."
                            }
                            isProbingAppCheck = false
                        }
                    },
                    enabled = !isProbingAppCheck,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("verify_ai_connection_button")
                ) {
                    if (isProbingAppCheck) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Tester App Check")
                    }
                }
                OutlinedButton(
                    onClick = {
                        val fullReport = buildString {
                            appendLine(diagSummary)
                            diagnostics.lastInitError?.let { appendLine("Erreur init : $it") }
                            diagnostics.lastFailure?.let { f ->
                                appendLine("Dernière erreur (${f.source}) : ${f.title} [${f.cause.code}]")
                                appendLine("Explication : ${f.explanation}")
                                appendLine("Action : ${f.nextSteps}")
                                appendLine("Détail : ${f.technicalSummary}")
                            }
                            probeStatus?.let { appendLine("Test App Check : ${it.second}") }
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
            if (diagnostics.isDebugBuild) {
                var debugTokenInput by remember { mutableStateOf("") }
                var debugTokenFeedback by remember { mutableStateOf<Pair<Boolean, String>?>(null) }
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = debugTokenInput,
                    onValueChange = {
                        debugTokenInput = it
                        if (debugTokenFeedback != null) {
                            debugTokenFeedback = null
                        }
                    },
                    label = { Text("Jeton debug App Check (masqué)") },
                    placeholder = { Text("Jeton enregistré dans Firebase Console") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    supportingText = {
                        Text("Visible uniquement en build Debug. Collez l'UUID exact (ni affiché, ni journalisé).")
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("debug_appcheck_token_input")
                )
                Spacer(modifier = Modifier.height(6.dp))
                OutlinedButton(
                    onClick = {
                        when (val result = saveDebugAppCheckTokenDetailed(context, debugTokenInput)) {
                            is DebugTokenSaveResult.Success -> {
                                debugTokenInput = ""
                                val msg = if (result.requiresRestart) {
                                    "Jeton debug App Check enregistré et vérifié sur l'appareil (masqué). Appuyez sur « Redémarrer pour activer » pour que Firebase AI Logic l'utilise."
                                } else {
                                    "Jeton debug App Check enregistré et vérifié sur l'appareil (masqué)."
                                }
                                debugTokenFeedback = true to msg
                                probeStatus = true to msg
                            }
                            is DebugTokenSaveResult.Invalid -> {
                                debugTokenFeedback = false to result.reason
                                probeStatus = false to result.reason
                            }
                            is DebugTokenSaveResult.Failure -> {
                                debugTokenFeedback = false to result.reason
                                probeStatus = false to result.reason
                            }
                        }
                    },
                    enabled = debugTokenInput.isNotBlank(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_debug_appcheck_token_button")
                ) {
                    Text("Enregistrer jeton debug")
                }
                debugTokenFeedback?.let { (ok, message) ->
                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (ok) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, if (ok) glow.neonAccent else MaterialTheme.colorScheme.error),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("debug_token_feedback_banner")
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (ok) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
                if (diagnostics.requiresProcessRestart) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (onRestartApp != null) {
                                onRestartApp()
                            } else {
                                restartAppProcessForAppCheck(context)
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("restart_app_for_debug_token_button")
                    ) {
                        Text("Redémarrer pour activer")
                    }
                }
                if (diagnostics.hasStoredDebugToken) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            val cleared = clearStoredDebugAppCheckToken(context)
                            val msg = if (cleared) {
                                "Jeton debug App Check et cache effacés. Redémarrez YA FATOU AI pour régénérer un jeton (tag Logcat : $DEBUG_PROVIDER_LOGCAT_TAG) ou saisissez un jeton enregistré."
                            } else {
                                "Impossible d'effacer le jeton debug App Check."
                            }
                            debugTokenFeedback = cleared to msg
                            probeStatus = cleared to msg
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("reset_debug_appcheck_button")
                    ) {
                        Text("Réinitialiser jeton debug App Check")
                    }
                }
            }
        }
    }
}

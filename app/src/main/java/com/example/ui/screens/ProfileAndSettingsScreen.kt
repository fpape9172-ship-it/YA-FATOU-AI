package com.example.ui.screens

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
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Policy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.AdBannerDiagnosticStatus
import com.example.core.AdMobDiagnosticState
import com.example.data.YaFatouAiService
import com.example.model.ReasoningMode
import com.example.model.SchoolLevel
import com.example.model.UserProfile
import com.example.ui.components.NeonGlowCard
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.LocalYaFatouGlow

@Suppress("UNUSED_PARAMETER")
@Composable
fun ProfileAndSettingsScreen(
    profile: UserProfile,
    isOnline: Boolean,
    aiService: YaFatouAiService,
    isAdPrivacyOptionsRequired: Boolean = false,
    onOpenAdPrivacyOptions: () -> Unit = {},
    onRetryAdDiagnostic: () -> Unit = {},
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
    var showPrivacyPolicyDialog by remember { mutableStateOf(false) }
    val adDiagnostic by AdMobDiagnosticState.state.collectAsStateWithLifecycle()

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
                text = "Vos conversations, favoris et recherches sont stockés directement sur cet appareil. Aucun compte ni clé personnelle ne sont requis.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showPrivacyPolicyDialog = true },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("privacy_policy_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Policy,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Consulter la politique de confidentialité")
            }
            if (isAdPrivacyOptionsRequired) {
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedButton(
                    onClick = onOpenAdPrivacyOptions,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("ad_privacy_options_button")
                ) {
                    Text("Gérer le consentement publicitaire")
                }
            }
        }

        NeonGlowCard {
            Text(
                text = "Diagnostic bannière AdMob",
                style = MaterialTheme.typography.titleMedium,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(6.dp))
            val diagnosticKindLabel = when {
                adDiagnostic.status == AdBannerDiagnosticStatus.AD_RECEIVED ->
                    "État : Annonce reçue et affichée sur l'écran Chat"
                adDiagnostic.status == AdBannerDiagnosticStatus.AD_FAILED ->
                    "État : Annonce non reçue (échec AdMob)"
                adDiagnostic.status == AdBannerDiagnosticStatus.LOADING_AD ->
                    "État : Demande envoyée (loadAd en attente)"
                adDiagnostic.isMaskedByAppRule ->
                    "État : Bannière masquée par l'application/consentement"
                else -> "État : ${adDiagnostic.status.label}"
            }
            Text(
                text = diagnosticKindLabel,
                style = MaterialTheme.typography.bodyMedium,
                color = when (adDiagnostic.status) {
                    AdBannerDiagnosticStatus.AD_RECEIVED -> glow.neonAccent
                    AdBannerDiagnosticStatus.AD_FAILED,
                    AdBannerDiagnosticStatus.HIDDEN_CONSENT_ERROR -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.testTag("ad_diagnostic_status_text")
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Mode bloc : ${if (adDiagnostic.isTestUnit) "Test Debug" else "Production Release"} · Bloc : ${adDiagnostic.adUnitId}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = "UMP : ${adDiagnostic.umpStatus} · canRequestAds=${adDiagnostic.canRequestAds} · SDK init=${adDiagnostic.isMobileAdsInitialized} · Classification=${adDiagnostic.maxAdContentRating}/${adDiagnostic.ageTreatment}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (adDiagnostic.measuredWidthPx > 0 || adDiagnostic.requestedSizeLabel.isNotBlank()) {
                Text(
                    text = "Dimensions : ${adDiagnostic.measuredWidthPx}x${adDiagnostic.measuredHeightPx}px (${adDiagnostic.requestedSizeLabel.ifBlank { "en attente" }}) · Tentatives : ${adDiagnostic.loadAttemptCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (!adDiagnostic.hideReason.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Raison du masquage : ${adDiagnostic.hideReason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            if (adDiagnostic.lastErrorCode != null || !adDiagnostic.lastErrorMessage.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                HorizontalDivider(color = glow.cardBorder)
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = buildString {
                        if (adDiagnostic.lastErrorCode != null) {
                            append("Erreur AdMob code=${adDiagnostic.lastErrorCode}")
                            adDiagnostic.lastErrorLabel?.let { append(" ($it)") }
                        }
                        adDiagnostic.lastErrorDomain?.takeIf { it.isNotBlank() }?.let {
                            if (isNotEmpty()) append(" · ")
                            append("domaine=$it")
                        }
                        adDiagnostic.lastErrorMessage?.takeIf { it.isNotBlank() }?.let {
                            if (isNotEmpty()) append(" · ")
                            append("message=$it")
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("ad_diagnostic_error_text")
                )
            }
            if (!adDiagnostic.lastResponseInfo.isNullOrBlank()) {
                Text(
                    text = "Réponse SDK : ${adDiagnostic.lastResponseInfo}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (adDiagnostic.adapterSummary.isNotBlank()) {
                Text(
                    text = "Adaptateurs : ${adDiagnostic.adapterSummary}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = onRetryAdDiagnostic,
                enabled = isOnline,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("ad_diagnostic_retry_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Refresh,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Relancer le diagnostic / chargement pub")
            }
        }
    }

    if (showPrivacyPolicyDialog) {
        PrivacyPolicyDialog(onDismiss = { showPrivacyPolicyDialog = false })
    }
}

@Composable
private fun PrivacyPolicyDialog(onDismiss: () -> Unit) {
    val glow = LocalYaFatouGlow.current
    val sections = listOf(
        "1. Mode invité & principe général" to
            "YA FATOU AI fonctionne sans compte obligatoire, sans clé API Gemini personnelle et sans vente de données personnelles. L'accès gratuit peut être financé par une bannière publicitaire Google AdMob sur l'écran principal.",
        "2. Intelligence artificielle (Firebase AI Logic & Cloudflare Workers AI)" to
            "Pour le Chat, les Études, le Code, la Traduction, la Recherche Web, l'Analyse de documents, la Voix et la Formation Pro, vos messages et pièces jointes sont transmis en HTTPS chiffré vers Google / Firebase (Firebase AI Logic, plan Spark). Pour le Studio Génération d'Images IA uniquement, votre description et l'image de référence éventuelle sont envoyées en HTTPS chiffré vers notre proxy sécurisé Cloudflare Workers AI (modèle flux-2-klein-4b) sans clé API personnelle et sans création de compte.",
        "3. Caméra, galerie & documents" to
            "La caméra sert uniquement quand vous prenez une photo (stockée temporairement dans le cache privé camera_photos/). La galerie et les documents passent par les sélecteurs système Android sans accès global au stockage (limite 20 Mo pour les documents, 1,5 Mo après optimisation pour Studio Images).",
        "4. Microphone & voix" to
            "Le microphone est activé uniquement pendant votre dictée vocale. La lecture à voix haute utilise la synthèse vocale de votre appareil.",
        "5. Recherche Web optionnelle" to
            "Si vous l'activez, votre requête est envoyée en HTTPS à DuckDuckGo et/ou Wikipédia pour fournir des sources citées.",
        "6. Sécurité & données techniques" to
            "Toutes les connexions réseau sont strictement limitées à HTTPS (trafic HTTP en clair bloqué dès Android 7). Firebase App Check avec reCAPTCHA Enterprise (Fraud Defense) échange des jetons techniques d'intégrité à usage unique pour bloquer les abus sur Firebase et sur le proxy Cloudflare Workers AI. Un identifiant d'installation aléatoire non nominatif et une empreinte IP quotidienne (SHA-256) appliquent la limite gratuite de 5 images par jour (réinitialisation à 00h00 UTC). Les jetons sont masqués dans les journaux.",
        "7. Stockage local & sauvegarde Android" to
            "Vos conversations et préférences sont enregistrées sur cet appareil (Room / DataStore). Les caches photo et les préférences techniques App Check / Firebase sont exclus des sauvegardes Android.",
        "8. Suppression & droits" to
            "Vous pouvez supprimer vos conversations, favoris et historiques dans l'application, ou effacer toutes les données locales en désinstallant l'application. Pour les traitements Google / Firebase : policies.google.com/privacy.",
        "9. Publicité & consentement (Google AdMob)" to
            "Une bannière adaptative Google AdMob peut être affichée sous l'en-tête de l'écran principal uniquement hors chargement critique et hors erreur. Le SDK Google UMP gère votre consentement lorsque la réglementation l'exige (et le bouton « Gérer le consentement publicitaire » apparaît ici si requis). Les annonces sont filtrées en classification tout public (G) ; les profils scolaires Collège activent le mode mineur afin de limiter la personnalisation publicitaire."
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("privacy_policy_dialog"),
        title = {
            Text(
                text = "Politique de confidentialité",
                style = MaterialTheme.typography.titleLarge,
                color = glow.neonAccent
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "YA FATOU AI · Mise à jour : 30 décembre 2026",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                sections.forEach { (heading, body) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = heading,
                            style = MaterialTheme.typography.labelLarge,
                            color = glow.neonAccent
                        )
                        Text(
                            text = body,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("privacy_policy_close_button")
            ) {
                Text("Fermer", color = glow.neonAccent)
            }
        }
    )
}

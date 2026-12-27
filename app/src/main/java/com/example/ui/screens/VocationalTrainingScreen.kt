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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.StreamingAiOutputCard
import com.example.ui.theme.LocalYaFatouGlow

@Composable
fun VocationalTrainingScreen(
    vocationalState: AiStreamState,
    progress: VocationalProgressSnapshot,
    isSpeaking: Boolean,
    onRunTraining: (
        domain: VocationalDomain,
        level: VocationalLevel,
        activity: VocationalActivity,
        framework: VocationalFramework,
        topic: String
    ) -> Unit,
    onToggleCompleted: (VocationalDomain, VocationalLevel, VocationalActivity) -> Unit,
    onResetProgress: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String, AiSpace) -> Unit,
    onBack: () -> Unit
) {
    val glow = LocalYaFatouGlow.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedLevel by remember {
        mutableStateOf(
            VocationalLevel.entries.firstOrNull { it.name == progress.lastLevelName }
                ?: VocationalLevel.BT
        )
    }
    var selectedDomain by remember {
        val initial = VocationalDomain.entries.firstOrNull { it.name == progress.lastDomainName }
            ?: VocationalDomain.ELECTRONIQUE
        mutableStateOf(
            if (selectedLevel == VocationalLevel.BT && !initial.supportsBt) {
                VocationalDomain.btSpecialties.first()
            } else {
                initial
            }
        )
    }
    var selectedActivity by remember { mutableStateOf(VocationalActivity.COURS) }
    var selectedFramework by remember { mutableStateOf(VocationalFramework.SENEGAL) }
    var topic by remember { mutableStateOf("") }

    val availableDomains = remember(selectedLevel) {
        VocationalDomain.domainsForLevel(selectedLevel)
    }

    LaunchedEffect(selectedLevel) {
        if (selectedDomain !in availableDomains) {
            selectedDomain = availableDomains.first()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag("pro_back_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Retour aux Studios",
                    tint = glow.neonAccent
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Formation Professionnelle",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${selectedLevel.label} · ${selectedDomain.shortLabel} · ${progress.totalCompleted} validée(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = glow.neonAccent
                )
            }
            Icon(
                imageVector = Icons.Default.Engineering,
                contentDescription = null,
                tint = glow.neonAccent,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(22.dp)
            )
        }

        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = glow.neonAccent
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Cours", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = { Icon(Icons.AutoMirrored.Filled.MenuBook, contentDescription = null) },
                modifier = Modifier.testTag("tab_pro_courses")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Schémas", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = { Icon(Icons.Default.Architecture, contentDescription = null) },
                modifier = Modifier.testTag("tab_pro_schematics")
            )
            Tab(
                selected = selectedTab == 2,
                onClick = { selectedTab = 2 },
                text = { Text("Progrès (${progress.totalCompleted})", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                icon = { Icon(Icons.AutoMirrored.Filled.TrendingUp, contentDescription = null) },
                modifier = Modifier.testTag("tab_pro_progress")
            )
        }

        when (selectedTab) {
            0 -> VocationalCoursesTab(
                selectedLevel = selectedLevel,
                onSelectLevel = { selectedLevel = it },
                availableDomains = availableDomains,
                selectedDomain = selectedDomain,
                onSelectDomain = { selectedDomain = it },
                selectedActivity = selectedActivity,
                onSelectActivity = { selectedActivity = it },
                selectedFramework = selectedFramework,
                onSelectFramework = { selectedFramework = it },
                topic = topic,
                onTopicChange = { topic = it },
                vocationalState = vocationalState,
                progress = progress,
                isSpeaking = isSpeaking,
                onRunTraining = {
                    val effectiveTopic = topic.trim().ifBlank { selectedDomain.sampleTopics.first() }
                    if (topic.isBlank()) topic = effectiveTopic
                    onRunTraining(selectedDomain, selectedLevel, selectedActivity, selectedFramework, effectiveTopic)
                },
                onToggleCompleted = { onToggleCompleted(selectedDomain, selectedLevel, selectedActivity) },
                onSpeak = onSpeak,
                onStopSpeak = onStopSpeak,
                onSaveFavorite = { content ->
                    onSaveFavorite(
                        "${selectedLevel.label} · ${selectedDomain.shortLabel} (${selectedActivity.shortLabel})",
                        content,
                        AiSpace.PRO_TRAINING
                    )
                }
            )
            1 -> TechnicalDrawingPanel(
                selectedDomain = selectedDomain,
                onAskAiDeepExplanation = { schematicTopic ->
                    selectedActivity = VocationalActivity.SCHEMA_TECHNIQUE
                    topic = schematicTopic
                    selectedTab = 0
                    onRunTraining(
                        selectedDomain,
                        selectedLevel,
                        VocationalActivity.SCHEMA_TECHNIQUE,
                        selectedFramework,
                        schematicTopic
                    )
                },
                onSaveFavorite = { title, content ->
                    onSaveFavorite(title, content, AiSpace.PRO_TRAINING)
                }
            )
            else -> VocationalProgressTab(
                progress = progress,
                selectedDomain = selectedDomain,
                selectedLevel = selectedLevel,
                onSelectDomainAndLevel = { domain, level ->
                    selectedLevel = level
                    selectedDomain = domain
                    selectedTab = 0
                },
                onResetProgress = onResetProgress
            )
        }
    }
}

@Composable
private fun VocationalCoursesTab(
    selectedLevel: VocationalLevel,
    onSelectLevel: (VocationalLevel) -> Unit,
    availableDomains: List<VocationalDomain>,
    selectedDomain: VocationalDomain,
    onSelectDomain: (VocationalDomain) -> Unit,
    selectedActivity: VocationalActivity,
    onSelectActivity: (VocationalActivity) -> Unit,
    selectedFramework: VocationalFramework,
    onSelectFramework: (VocationalFramework) -> Unit,
    topic: String,
    onTopicChange: (String) -> Unit,
    vocationalState: AiStreamState,
    progress: VocationalProgressSnapshot,
    isSpeaking: Boolean,
    onRunTraining: () -> Unit,
    onToggleCompleted: () -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    val isCurrentDone = progress.isCompleted(selectedDomain, selectedLevel, selectedActivity)
    val doneInDomainLevel = progress.completedCountFor(selectedDomain, selectedLevel)
    val totalActivities = VocationalActivity.entries.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        NeonGlowCard(highlighted = true) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Niveau (${selectedLevel.label})",
                    style = MaterialTheme.typography.labelMedium,
                    color = glow.neonAccent
                )
                Text(
                    text = "$doneInDomainLevel/$totalActivities validé(s)",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { (doneInDomainLevel.toFloat() / totalActivities).coerceIn(0f, 1f) },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp),
                color = glow.neonAccent,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VocationalLevel.orderedLevels.forEach { lvl ->
                    FilterChip(
                        selected = selectedLevel == lvl,
                        onClick = { onSelectLevel(lvl) },
                        label = {
                            Text(
                                text = lvl.label,
                                fontWeight = if (lvl == VocationalLevel.BT) FontWeight.Bold else FontWeight.Normal
                            )
                        },
                        modifier = Modifier.testTag("pro_level_${lvl.name.lowercase()}")
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (selectedLevel == VocationalLevel.BT) {
                    "BT (Brevet de Technicien) · 10 spécialités techniques officielles disponibles."
                } else {
                    "${selectedLevel.fullTitle} · ${availableDomains.size} domaines disponibles."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (selectedLevel == VocationalLevel.BT) {
                    "Spécialité BT (${availableDomains.size})"
                } else {
                    "Domaine professionnel (${availableDomains.size})"
                },
                style = MaterialTheme.typography.labelMedium,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                availableDomains.forEach { domain ->
                    FilterChip(
                        selected = selectedDomain == domain,
                        onClick = { onSelectDomain(domain) },
                        label = { Text(domain.shortLabel) },
                        modifier = Modifier.testTag("pro_domain_${domain.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Activité pédagogique",
                style = MaterialTheme.typography.labelMedium,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                VocationalActivity.entries.forEach { activity ->
                    val done = progress.isCompleted(selectedDomain, selectedLevel, activity)
                    FilterChip(
                        selected = selectedActivity == activity,
                        onClick = { onSelectActivity(activity) },
                        label = { Text(activity.shortLabel) },
                        leadingIcon = if (done) {
                            {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Activité validée",
                                    tint = glow.neonAccent,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.testTag("pro_activity_${activity.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Référentiel",
                style = MaterialTheme.typography.labelMedium,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VocationalFramework.entries.forEach { fw ->
                    FilterChip(
                        selected = selectedFramework == fw,
                        onClick = { onSelectFramework(fw) },
                        label = { Text(fw.label) },
                        modifier = Modifier.testTag("pro_framework_${fw.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = topic,
                onValueChange = onTopicChange,
                label = { Text("Sujet, chapitre, TP ou projet") },
                placeholder = { Text(selectedDomain.sampleTopics.first()) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pro_topic_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                selectedDomain.sampleTopics.forEach { sample ->
                    AssistChip(
                        onClick = { onTopicChange(sample) },
                        label = { Text(sample.take(30) + if (sample.length > 30) "…" else "") }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = onRunTraining,
                enabled = vocationalState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pro_submit_button")
            ) {
                Icon(Icons.Default.Engineering, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Générer · ${selectedActivity.shortLabel}")
            }
        }

        if (selectedDomain.requiresSafetyWarning || selectedActivity.isSimulationOrLab) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(1.dp, glow.neonAccent),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pro_safety_banner")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Warning,
                        contentDescription = "Consigne de sécurité",
                        tint = glow.neonAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Sécurité : privilégiez la simulation virtuelle, la théorie et les EPI. Toute manipulation réelle (électricité, machines, produits chimiques ou équipements industriels) doit être encadrée par un professionnel qualifié.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }

        StreamingAiOutputCard(
            state = vocationalState,
            title = "${selectedLevel.label} · ${selectedDomain.shortLabel} · ${selectedActivity.shortLabel}",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = onSaveFavorite,
            modifier = Modifier.fillMaxWidth(),
            monochromeEmeraldErrors = true
        )

        if (vocationalState is AiStreamState.Success) {
            OutlinedButton(
                onClick = onToggleCompleted,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pro_mark_completed_button")
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = if (isCurrentDone) glow.neonAccent else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(if (isCurrentDone) "Activité validée (retirer)" else "Marquer comme validée")
            }
        }
    }
}

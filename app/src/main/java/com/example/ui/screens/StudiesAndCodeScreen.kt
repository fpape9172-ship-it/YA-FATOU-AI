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
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.School
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.CodeLanguage
import com.example.model.CodeTaskMode
import com.example.model.SchoolLevel
import com.example.model.StudyMode
import com.example.model.UserProfile
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.StreamingAiOutputCard
import com.example.ui.theme.LocalYaFatouGlow

@Composable
fun StudiesAndCodeScreen(
    profile: UserProfile,
    studyState: AiStreamState,
    codeState: AiStreamState,
    isSpeaking: Boolean,
    onRunStudy: (topic: String, subject: String, level: SchoolLevel, mode: StudyMode) -> Unit,
    onRunCode: (prompt: String, lang: CodeLanguage, taskMode: CodeTaskMode) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String, AiSpace) -> Unit,
    onRunCodeWithDepth: ((prompt: String, lang: CodeLanguage, taskMode: CodeTaskMode, deepReasoning: Boolean) -> Unit)? = null
) {
    val glow = LocalYaFatouGlow.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = glow.neonAccent
        ) {
            Tab(
                selected = selectedTab == 0,
                onClick = { selectedTab = 0 },
                text = { Text("Espace Études") },
                icon = { Icon(Icons.Default.School, contentDescription = null) },
                modifier = Modifier.testTag("tab_studies")
            )
            Tab(
                selected = selectedTab == 1,
                onClick = { selectedTab = 1 },
                text = { Text("Programmation") },
                icon = { Icon(Icons.Default.Code, contentDescription = null) },
                modifier = Modifier.testTag("tab_code")
            )
        }

        if (selectedTab == 0) {
            StudiesTabContent(
                defaultLevel = SchoolLevel.entries.firstOrNull { it.name == profile.schoolLevel }
                    ?: SchoolLevel.LYCEE,
                studyState = studyState,
                isSpeaking = isSpeaking,
                onRunStudy = onRunStudy,
                onSpeak = onSpeak,
                onStopSpeak = onStopSpeak,
                onSaveFavorite = { title, content -> onSaveFavorite(title, content, AiSpace.STUDIES) }
            )
        } else {
            CodeAssistantTabContent(
                codeState = codeState,
                isSpeaking = isSpeaking,
                onRunCode = { prompt, lang, taskMode, deep ->
                    if (onRunCodeWithDepth != null) {
                        onRunCodeWithDepth(prompt, lang, taskMode, deep)
                    } else {
                        onRunCode(prompt, lang, taskMode)
                    }
                },
                onSpeak = onSpeak,
                onStopSpeak = onStopSpeak,
                onSaveFavorite = { title, content -> onSaveFavorite(title, content, AiSpace.CODE) }
            )
        }
    }
}

@Composable
private fun StudiesTabContent(
    defaultLevel: SchoolLevel,
    studyState: AiStreamState,
    isSpeaking: Boolean,
    onRunStudy: (String, String, SchoolLevel, StudyMode) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    var level by rememberSaveable(defaultLevel) { mutableStateOf(defaultLevel) }
    var subject by rememberSaveable { mutableStateOf("Mathématiques") }
    var studyMode by rememberSaveable { mutableStateOf(StudyMode.COURSE) }
    var topic by rememberSaveable { mutableStateOf("") }

    val subjects = listOf(
        "Mathématiques", "Physique-Chimie", "SVT", "Histoire-Géo",
        "Philosophie", "Français", "Anglais", "Économie", "Informatique"
    )

    val quickTopics = listOf(
        "Résoudre 3x² - 7x + 2 = 0 étape par étape",
        "Calculer la dérivée de f(x) = (2x + 1)/(x - 3)",
        "Expliquer les lois de Newton simplement",
        "Méthode claire pour une dissertation"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeonGlowCard(highlighted = true) {
            Text("Niveau scolaire", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SchoolLevel.entries.forEach { lvl ->
                    FilterChip(
                        selected = level == lvl,
                        onClick = { level = lvl },
                        label = { Text(lvl.label) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text("Matière", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                subjects.forEach { s ->
                    FilterChip(
                        selected = subject == s,
                        onClick = { subject = s },
                        label = { Text(s) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text("Format pédagogique", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                StudyMode.entries.forEach { m ->
                    FilterChip(
                        selected = studyMode == m,
                        onClick = { studyMode = m },
                        label = { Text(m.label) }
                    )
                }
            }
            if (subject in setOf("Mathématiques", "Physique-Chimie")) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Les symboles sont définis au début et chaque calcul est détaillé étape par étape.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = topic,
                onValueChange = { topic = it },
                label = { Text("Chapitre, notion ou exercice") },
                placeholder = { Text("Ex : Résoudre 2x + 5 = 13, les fonctions exponentielles, la mitose...") },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("study_topic_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickTopics.forEach { sample ->
                    AssistChip(
                        onClick = { topic = sample },
                        label = { Text(sample.take(28) + if (sample.length > 28) "..." else "") }
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onRunStudy(topic, subject, level, studyMode) },
                enabled = topic.isNotBlank() && studyState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("study_submit_button")
            ) {
                Icon(Icons.Default.School, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Générer (${studyMode.label})")
            }
        }

        StreamingAiOutputCard(
            state = studyState,
            title = "${level.label} · $subject",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text -> onSaveFavorite("$subject — ${topic.take(40)}", text) },
            onRetry = { onRunStudy(topic, subject, level, studyMode) }
        )
    }
}

@Composable
private fun CodeAssistantTabContent(
    codeState: AiStreamState,
    isSpeaking: Boolean,
    onRunCode: (String, CodeLanguage, CodeTaskMode, Boolean) -> Unit,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String, String) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    var codeLang by rememberSaveable { mutableStateOf(CodeLanguage.KOTLIN) }
    var taskMode by rememberSaveable { mutableStateOf(CodeTaskMode.GENERATE) }
    var prompt by rememberSaveable { mutableStateOf("") }
    var deepReasoning by rememberSaveable { mutableStateOf(false) }

    val quickCodePrompts = listOf(
        "Crée un ViewModel Android avec StateFlow et gestion d'erreurs",
        "Corrige une fuite mémoire ou un crash NullPointer dans ce code",
        "Écris une requête SQL rapide avec index et jointure propre",
        "Ajoute des tests unitaires JUnit pour vérifier les cas limites"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        NeonGlowCard(highlighted = true) {
            Text("Langage / Framework", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeLanguage.entries.forEach { lang ->
                    FilterChip(
                        selected = codeLang == lang,
                        onClick = { codeLang = lang },
                        label = { Text(lang.label) }
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text("Action", style = MaterialTheme.typography.labelMedium, color = glow.neonAccent)
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CodeTaskMode.entries.forEach { mode ->
                    FilterChip(
                        selected = taskMode == mode,
                        onClick = { taskMode = mode },
                        label = { Text(mode.label) }
                    )
                }
                FilterChip(
                    selected = deepReasoning,
                    onClick = { deepReasoning = !deepReasoning },
                    label = { Text("Analyse approfondie") },
                    leadingIcon = {
                        Icon(Icons.Default.Psychology, contentDescription = null, modifier = Modifier.size(16.dp))
                    }
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = prompt,
                onValueChange = { prompt = it },
                label = { Text("Besoin technique ou code à analyser") },
                placeholder = { Text("Ex : Crée un ViewModel Android avec StateFlow, ou corrige cette requête SQL...") },
                minLines = 3,
                maxLines = 6,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("code_prompt_input")
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickCodePrompts.forEach { sample ->
                    AssistChip(
                        onClick = { prompt = sample },
                        label = { Text(sample.take(26) + if (sample.length > 26) "..." else "") }
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            Button(
                onClick = { onRunCode(prompt, codeLang, taskMode, deepReasoning) },
                enabled = prompt.isNotBlank() && codeState !is AiStreamState.Loading,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("code_submit_button")
            ) {
                Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("${taskMode.label} en ${codeLang.label}")
            }
        }

        StreamingAiOutputCard(
            state = codeState,
            title = "Code ${codeLang.label} · ${taskMode.label}",
            isSpeaking = isSpeaking,
            onSpeak = onSpeak,
            onStopSpeak = onStopSpeak,
            onSaveFavorite = { text -> onSaveFavorite("${codeLang.label} : ${prompt.take(36)}", text) },
            onRetry = { onRunCode(prompt, codeLang, taskMode, deepReasoning) }
        )
    }
}

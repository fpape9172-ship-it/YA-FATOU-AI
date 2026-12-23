package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.model.AiSpace
import com.example.ui.components.NeonGlowCard
import com.example.ui.theme.LocalYaFatouGlow

data class ToolStudioItem(
    val space: AiSpace,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val tag: String
)

@Composable
fun ToolsHubScreen(
    isWideScreen: Boolean,
    onSelectTool: (AiSpace) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    val studios = listOf(
        ToolStudioItem(
            space = AiSpace.PRO_TRAINING,
            title = "Formation Professionnelle",
            description = "20 métiers & techniques · Initiation, CAP, BEP, BT, Bac pro, BTS, Licence pro & Master.",
            icon = Icons.Default.Engineering,
            tag = "tool_card_pro_training"
        ),
        ToolStudioItem(
            space = AiSpace.IMAGE,
            title = "Studio Images IA",
            description = "Générez ou retouchez des visuels haute définition par intelligence artificielle.",
            icon = Icons.Default.Image,
            tag = "tool_card_image"
        ),
        ToolStudioItem(
            space = AiSpace.VOICE,
            title = "Assistant Vocal",
            description = "Parlez naturellement à YA FATOU AI avec dictée temps réel et réponse orale.",
            icon = Icons.Default.Mic,
            tag = "tool_card_voice"
        ),
        ToolStudioItem(
            space = AiSpace.TRANSLATE,
            title = "Traducteur Multilingue",
            description = "Traduction rapide et nuancée entre français, anglais, espagnol, arabe, wolof et plus.",
            icon = Icons.Default.Translate,
            tag = "tool_card_translate"
        ),
        ToolStudioItem(
            space = AiSpace.WEB,
            title = "Recherche Web Temps Réel",
            description = "Interrogez le Web en direct avec synthèse IA et sources vérifiées.",
            icon = Icons.Default.Public,
            tag = "tool_card_web"
        ),
        ToolStudioItem(
            space = AiSpace.DOCS,
            title = "Analyse Docs & Médias",
            description = "Analysez PDF, TXT, MD, CSV, JSON, XML, HTML, Kotlin, Python, Java, SQL, images et vidéos.",
            icon = Icons.Default.Description,
            tag = "tool_card_docs"
        )
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp)
    ) {
        Spacer(modifier = Modifier.height(12.dp))
        NeonGlowCard(highlighted = true) {
            Text(
                text = "Studios Spécialisés YA FATOU AI",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Toutes les capacités avancées réunies dans des espaces dédiés, fluides et synchronisés.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(14.dp))

        LazyVerticalGrid(
            columns = GridCells.Fixed(if (isWideScreen) 2 else 1),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(studios, key = { it.space.name }) { studio ->
                Surface(
                    onClick = { onSelectTool(studio.space) },
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, glow.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag(studio.tag)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = studio.icon,
                                contentDescription = studio.title,
                                tint = glow.neonAccent,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = studio.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = studio.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                            contentDescription = null,
                            tint = glow.neonAccent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }
}

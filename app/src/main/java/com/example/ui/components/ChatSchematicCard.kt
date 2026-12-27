package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Architecture
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.TechnicalSymbolCatalog
import com.example.model.TechnicalSchematicSpec
import com.example.ui.theme.LocalYaFatouGlow

/**
 * Inline vector schematic rendered directly inside a YA FATOU AI chat bubble,
 * complete with standardized references, compact legend strip, and full-screen zoom modal.
 */
@Composable
fun ChatSchematicCard(
    schematic: TechnicalSchematicSpec,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    var showFullscreen by remember(schematic.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_schematic_card"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Default.Architecture,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Column {
                    Text(
                        text = schematic.type.label,
                        style = MaterialTheme.typography.labelLarge,
                        color = glow.neonAccent,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = schematic.standardRef,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            TextButton(
                onClick = { showFullscreen = true },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("chat_schematic_fullscreen_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Fullscreen,
                    contentDescription = "Afficher en plein écran",
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(4.dp))
                Text("Plein écran")
            }
        }

        // Actual live interactive vector drawing
        InteractiveTechnicalSchematicView(
            schematic = schematic,
            modifier = Modifier.testTag("chat_schematic_viewer")
        )

        // Compact visual legend row with miniature vector symbols
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, glow.cardBorder.copy(alpha = 0.6f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = "Légende rapide (${schematic.legend.size} éléments)",
                    style = MaterialTheme.typography.labelSmall,
                    color = glow.neonAccent,
                    fontWeight = FontWeight.SemiBold
                )
                schematic.legend.forEach { entry ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        TechnicalSymbolPreviewCanvas(
                            symbolId = entry.symbolId,
                            modifier = Modifier.size(28.dp),
                            contentDescriptionText = "Symbole ${entry.name}"
                        )
                        Text(
                            text = "${entry.designator} · ${entry.name}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    if (showFullscreen) {
        Dialog(
            onDismissRequest = { showFullscreen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("chat_schematic_fullscreen_dialog")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = schematic.title,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = schematic.standardRef,
                                style = MaterialTheme.typography.labelSmall,
                                color = glow.neonAccent
                            )
                        }
                        IconButton(
                            onClick = { showFullscreen = false },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("chat_schematic_fullscreen_close")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Fermer le plein écran",
                                tint = glow.neonAccent
                            )
                        }
                    }

                    InteractiveTechnicalSchematicView(schematic = schematic)

                    Text(
                        text = "Pincez pour zoomer ou utilisez les boutons +, − et recentrer.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, glow.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Légende & signification",
                                style = MaterialTheme.typography.titleSmall,
                                color = glow.neonAccent
                            )
                            schematic.legend.forEach { entry ->
                                val sym = TechnicalSymbolCatalog.getSymbol(entry.symbolId)
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    TechnicalSymbolPreviewCanvas(
                                        symbolId = entry.symbolId,
                                        modifier = Modifier.size(36.dp)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${entry.designator} · ${entry.name}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${sym.standardRef} — ${entry.role}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Clarification picker rendered inside a chat bubble ONLY when a schematic request is genuinely ambiguous.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChatSchematicPicker(
    onPickSchematic: (TechnicalSchematicSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    FlowRow(
        modifier = modifier
            .fillMaxWidth()
            .testTag("chat_schematic_picker"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        TechnicalSymbolCatalog.schematics.forEach { spec ->
            AssistChip(
                onClick = { onPickSchematic(spec) },
                label = { Text(spec.type.shortLabel) },
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("chat_clarify_${spec.type.name.lowercase()}")
            )
        }
    }
}

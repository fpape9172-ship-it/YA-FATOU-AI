package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import com.example.data.TechnicalSymbolCatalog
import com.example.model.SchematicType
import com.example.model.SymbolFamily
import com.example.model.TechnicalSchematicSpec
import com.example.model.TechnicalSymbolSpec
import com.example.model.VocationalDomain
import com.example.ui.components.InteractiveTechnicalSchematicView
import com.example.ui.components.NeonGlowCard
import com.example.ui.components.TechnicalSchematicThumbnailCanvas
import com.example.ui.components.TechnicalSymbolPreviewCanvas
import com.example.ui.theme.LocalYaFatouGlow

@Composable
fun TechnicalDrawingPanel(
    selectedDomain: VocationalDomain,
    onAskAiDeepExplanation: (topic: String) -> Unit,
    onSaveFavorite: (title: String, content: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    var subView by remember { mutableIntStateOf(0) } // 0=Schémas, 1=Symboles, 2=Reconnaître
    var selectedType by remember { mutableStateOf(TechnicalSymbolCatalog.schematicForDomain(selectedDomain).type) }
    var selectedFamily by remember { mutableStateOf<SymbolFamily?>(null) }
    var inspectedSymbol by remember { mutableStateOf<TechnicalSymbolSpec?>(null) }
    var recognizeQuery by remember { mutableStateOf("") }

    LaunchedEffect(selectedDomain) {
        selectedType = TechnicalSymbolCatalog.schematicForDomain(selectedDomain).type
    }

    val activeSchematic = remember(selectedType) {
        TechnicalSymbolCatalog.schematicsForType(selectedType).firstOrNull()
            ?: TechnicalSymbolCatalog.schematics.first()
    }

    val filteredSymbols = remember(selectedFamily) {
        selectedFamily?.let { TechnicalSymbolCatalog.symbolsForFamily(it) }
            ?: TechnicalSymbolCatalog.symbols
    }

    val recognizedSymbols = remember(recognizeQuery) {
        TechnicalSymbolCatalog.recognizeSymbols(recognizeQuery)
    }
    val matchedSchematic = remember(recognizeQuery) {
        TechnicalSymbolCatalog.findBestSchematic(recognizeQuery)
    }

    val contentScrollState = rememberScrollState()
    LaunchedEffect(subView) {
        contentScrollState.scrollTo(0)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Pinned sub-navigation chips (always visible without scrolling back up)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = subView == 0,
                onClick = { subView = 0 },
                label = { Text("Schémas (${TechnicalSymbolCatalog.schematics.size})") },
                modifier = Modifier.testTag("tech_subview_schematics")
            )
            FilterChip(
                selected = subView == 1,
                onClick = { subView = 1 },
                label = { Text("Symboles (${TechnicalSymbolCatalog.symbols.size})") },
                modifier = Modifier.testTag("tech_subview_symbols")
            )
            FilterChip(
                selected = subView == 2,
                onClick = { subView = 2 },
                label = { Text("Reconnaître") },
                modifier = Modifier.testTag("tech_subview_recognize")
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(contentScrollState),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        when (subView) {
            0 -> SchematicViewerSection(
                selectedType = selectedType,
                activeSchematic = activeSchematic,
                onSelectType = { selectedType = it },
                onInspectSymbol = { inspectedSymbol = TechnicalSymbolCatalog.getSymbol(it) },
                onAskAi = {
                    onAskAiDeepExplanation("${activeSchematic.title} (${activeSchematic.standardRef})")
                },
                onSaveFavorite = {
                    val summary = buildString {
                        appendLine(activeSchematic.title)
                        appendLine("Norme(s) : ${activeSchematic.standardRef}")
                        appendLine()
                        appendLine("Fonctionnement : ${activeSchematic.operationSummary}")
                        appendLine()
                        appendLine("Légende :")
                        activeSchematic.legend.forEach {
                            appendLine("• ${it.designator} — ${it.name} : ${it.role}")
                        }
                        appendLine()
                        appendLine("Étapes :")
                        activeSchematic.stepByStep.forEachIndexed { idx, step ->
                            appendLine("${idx + 1}. $step")
                        }
                    }
                    onSaveFavorite(activeSchematic.title, summary)
                }
            )

            1 -> SymbolCatalogSection(
                selectedFamily = selectedFamily,
                symbols = filteredSymbols,
                onSelectFamily = { selectedFamily = it },
                onInspectSymbol = { inspectedSymbol = it }
            )

            else -> SymbolRecognitionSection(
                query = recognizeQuery,
                onQueryChange = { recognizeQuery = it },
                recognizedSymbols = recognizedSymbols,
                matchedSchematic = matchedSchematic,
                onInspectSymbol = { inspectedSymbol = it },
                onOpenSchematic = { spec ->
                    selectedType = spec.type
                    subView = 0
                }
            )
        }

        // Compact integrity footer
        Text(
            text = "Moteur vectoriel hors-ligne · Symboles conformes IEC 60617, ISO 128, ISO 1219, ISO 7519, ISO 14617 et NF C 15-100.",
            style = MaterialTheme.typography.bodySmall,
            color = glow.neonAccent.copy(alpha = 0.78f),
            modifier = Modifier.padding(top = 4.dp, bottom = 8.dp)
        )
        }
    }

    inspectedSymbol?.let { spec ->
        SymbolDetailDialog(
            symbol = spec,
            onDismiss = { inspectedSymbol = null },
            onAskAi = {
                inspectedSymbol = null
                onAskAiDeepExplanation("Symbole normalisé ${spec.name} (${spec.standardRef})")
            }
        )
    }
}

@Composable
private fun SchematicViewerSection(
    selectedType: SchematicType,
    activeSchematic: TechnicalSchematicSpec,
    onSelectType: (SchematicType) -> Unit,
    onInspectSymbol: (com.example.model.TechnicalSymbolId) -> Unit,
    onAskAi: () -> Unit,
    onSaveFavorite: () -> Unit
) {
    val glow = LocalYaFatouGlow.current
    var showFullGallery by remember { mutableStateOf(false) }

    // Visual strip gallery of all 7 real vector schematics + quick selector
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "Galerie vectorielle (${TechnicalSymbolCatalog.schematics.size} schémas)",
            style = MaterialTheme.typography.labelMedium,
            color = glow.neonAccent,
            fontWeight = FontWeight.SemiBold
        )
        TextButton(
            onClick = { showFullGallery = !showFullGallery },
            modifier = Modifier.testTag("tech_gallery_toggle")
        ) {
            Text(if (showFullGallery) "Réduire" else "Tout voir")
        }
    }

    if (showFullGallery) {
        TechnicalSymbolCatalog.schematics.chunked(2).forEach { pair ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                pair.forEach { spec ->
                    SchematicGalleryCard(
                        spec = spec,
                        selected = spec.type == selectedType,
                        onClick = {
                            onSelectType(spec.type)
                            showFullGallery = false
                        },
                        modifier = Modifier.weight(1f)
                    )
                }
                if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
            }
        }
    } else {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            TechnicalSymbolCatalog.schematics.forEach { spec ->
                SchematicGalleryCard(
                    spec = spec,
                    selected = spec.type == selectedType,
                    onClick = { onSelectType(spec.type) },
                    modifier = Modifier.width(152.dp)
                )
            }
        }
    }

    // Quick type chips for instant navigation & accessibility
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        SchematicType.entries.forEach { type ->
            FilterChip(
                selected = selectedType == type,
                onClick = { onSelectType(type) },
                label = { Text(type.shortLabel, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                modifier = Modifier.testTag("tech_type_${type.name.lowercase()}")
            )
        }
    }

    NeonGlowCard(highlighted = true) {
        Text(
            text = activeSchematic.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.testTag("tech_schematic_title")
        )
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Surface(
                shape = MaterialTheme.shapes.extraSmall,
                color = glow.neonGlowSoft,
                border = BorderStroke(1.dp, glow.neonAccent.copy(alpha = 0.6f))
            ) {
                Text(
                    text = activeSchematic.standardRef,
                    style = MaterialTheme.typography.labelSmall,
                    color = glow.neonAccent,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }
            Text(
                text = "${activeSchematic.legend.size} composants",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = activeSchematic.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    InteractiveTechnicalSchematicView(schematic = activeSchematic)

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Button(
            onClick = onAskAi,
            modifier = Modifier
                .weight(1f)
                .height(48.dp)
                .testTag("tech_ask_ai_button")
        ) {
            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Expliquer avec l'IA", maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OutlinedButton(
            onClick = onSaveFavorite,
            modifier = Modifier
                .height(48.dp)
                .testTag("tech_save_favorite_button")
        ) {
            Icon(Icons.Default.BookmarkBorder, contentDescription = "Enregistrer en favori", modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Favori")
        }
    }

    activeSchematic.safetyNote?.let { note ->
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, glow.neonAccent),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Warning,
                    contentDescription = "Consigne de sécurité",
                    tint = glow.neonAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }

    // Pedagogical breakdown card
    NeonGlowCard(highlighted = false) {
        Text(
            text = "Fonctionnement général",
            style = MaterialTheme.typography.titleSmall,
            color = glow.neonAccent,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = activeSchematic.operationSummary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Légende & signification des symboles",
            style = MaterialTheme.typography.titleSmall,
            color = glow.neonAccent,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        activeSchematic.legend.forEach { item ->
            val spec = TechnicalSymbolCatalog.getSymbol(item.symbolId)
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, glow.cardBorder.copy(alpha = 0.5f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clickable { onInspectSymbol(item.symbolId) }
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TechnicalSymbolPreviewCanvas(
                        symbolId = item.symbolId,
                        modifier = Modifier.size(44.dp),
                        contentDescriptionText = "Symbole ${item.name}"
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${item.designator} · ${item.name}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${spec.standardRef} — ${item.meaning}",
                            style = MaterialTheme.typography.bodySmall,
                            color = glow.neonAccent
                        )
                        Text(
                            text = item.role,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "Explication étape par étape",
            style = MaterialTheme.typography.titleSmall,
            color = glow.neonAccent,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        activeSchematic.stepByStep.forEachIndexed { idx, step ->
            Row(
                modifier = Modifier.padding(vertical = 3.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "${idx + 1}.",
                    style = MaterialTheme.typography.labelMedium,
                    color = glow.neonAccent,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.width(22.dp)
                )
                Text(
                    text = step,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SymbolCatalogSection(
    selectedFamily: SymbolFamily?,
    symbols: List<TechnicalSymbolSpec>,
    onSelectFamily: (SymbolFamily?) -> Unit,
    onInspectSymbol: (TechnicalSymbolSpec) -> Unit
) {
    val glow = LocalYaFatouGlow.current

    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        FilterChip(
            selected = selectedFamily == null,
            onClick = { onSelectFamily(null) },
            label = { Text("Tous (${TechnicalSymbolCatalog.symbols.size})") },
            modifier = Modifier.testTag("tech_family_all")
        )
        SymbolFamily.entries.forEach { family ->
            FilterChip(
                selected = selectedFamily == family,
                onClick = { onSelectFamily(family) },
                label = { Text(family.shortLabel) },
                modifier = Modifier.testTag("tech_family_${family.name.lowercase()}")
            )
        }
    }

    symbols.chunked(2).forEach { pair ->
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            pair.forEach { spec ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, glow.cardBorder.copy(alpha = 0.7f)),
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onInspectSymbol(spec) }
                        .testTag("tech_symbol_card_${spec.id.name.lowercase()}")
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        TechnicalSymbolPreviewCanvas(
                            symbolId = spec.id,
                            modifier = Modifier.size(64.dp)
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "${spec.designatorPrefix} · ${spec.name}",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = spec.standardRef,
                            style = MaterialTheme.typography.labelSmall,
                            color = glow.neonAccent,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            if (pair.size == 1) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun SymbolRecognitionSection(
    query: String,
    onQueryChange: (String) -> Unit,
    recognizedSymbols: List<TechnicalSymbolSpec>,
    matchedSchematic: TechnicalSchematicSpec?,
    onInspectSymbol: (TechnicalSymbolSpec) -> Unit,
    onOpenSchematic: (TechnicalSchematicSpec) -> Unit
) {
    val glow = LocalYaFatouGlow.current
    val samples = listOf(
        "moteur contacteur disjoncteur",
        "résistance diode transistor led",
        "porte fenêtre escalier",
        "compresseur condenseur évaporateur",
        "pompe vanne robinet",
        "engrenage roulement ressort"
    )

    NeonGlowCard(highlighted = true) {
        Text(
            text = "Reconnaissance hors-ligne des symboles",
            style = MaterialTheme.typography.titleSmall,
            color = glow.neonAccent,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(modifier = Modifier.height(6.dp))
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            label = { Text("Décrivez un circuit ou des composants") },
            placeholder = { Text("Ex. : disjoncteur, contacteur, moteur triphasé") },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(Icons.Default.Close, contentDescription = "Effacer la recherche")
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tech_recognize_input")
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            samples.forEach { sample ->
                AssistChip(
                    onClick = { onQueryChange(sample) },
                    label = { Text(sample) }
                )
            }
        }
    }

    if (query.isNotBlank()) {
        matchedSchematic?.let { spec ->
            Surface(
                shape = MaterialTheme.shapes.small,
                color = glow.neonGlowSoft,
                border = BorderStroke(1.dp, glow.neonAccent),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Schéma complet correspondant",
                            style = MaterialTheme.typography.labelSmall,
                            color = glow.neonAccent
                        )
                        Text(
                            text = spec.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Button(
                        onClick = { onOpenSchematic(spec) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("tech_open_matched_schematic")
                    ) {
                        Text("Ouvrir")
                    }
                }
            }
        }

        if (recognizedSymbols.isEmpty()) {
            Text(
                text = "Aucun symbole normalisé exact trouvé pour « $query ». Aucun symbole n'a été inventé.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = "${recognizedSymbols.size} symbole(s) normalisé(s) reconnu(s)",
                style = MaterialTheme.typography.labelMedium,
                color = glow.neonAccent,
                modifier = Modifier.testTag("tech_recognize_count")
            )
            recognizedSymbols.forEach { spec ->
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, glow.cardBorder.copy(alpha = 0.6f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onInspectSymbol(spec) }
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TechnicalSymbolPreviewCanvas(
                            symbolId = spec.id,
                            modifier = Modifier.size(48.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${spec.designatorPrefix} · ${spec.name}",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${spec.family.label} · ${spec.standardRef}",
                                style = MaterialTheme.typography.bodySmall,
                                color = glow.neonAccent
                            )
                            Text(
                                text = spec.role,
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

@Composable
private fun SymbolDetailDialog(
    symbol: TechnicalSymbolSpec,
    onDismiss: () -> Unit,
    onAskAi: () -> Unit
) {
    val glow = LocalYaFatouGlow.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "${symbol.designatorPrefix} — ${symbol.name}",
                style = MaterialTheme.typography.titleMedium
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, glow.cardBorder)
                ) {
                    TechnicalSymbolPreviewCanvas(
                        symbolId = symbol.id,
                        modifier = Modifier
                            .padding(12.dp)
                            .size(110.dp)
                    )
                }
                Text(
                    text = "${symbol.family.label} · ${symbol.standardRef}",
                    style = MaterialTheme.typography.labelMedium,
                    color = glow.neonAccent
                )
                Text(
                    text = "Signification graphique : ${symbol.meaning}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Rôle : ${symbol.role}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Bornes / connexions : ${symbol.pins.joinToString(", ") { it.name }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = glow.neonAccent,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onAskAi,
                modifier = Modifier.testTag("tech_symbol_dialog_ask_ai")
            ) {
                Text("Expliquer avec l'IA")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("tech_symbol_dialog_close")
            ) {
                Text("Fermer")
            }
        },
        modifier = Modifier.testTag("tech_symbol_detail_dialog")
    )
}

@Composable
private fun SchematicGalleryCard(
    spec: TechnicalSchematicSpec,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (selected) glow.neonGlowSoft else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) glow.neonAccent else glow.cardBorder.copy(alpha = 0.65f)
        ),
        modifier = modifier
            .clickable(onClick = onClick)
            .testTag("tech_gallery_card_${spec.type.name.lowercase()}")
    ) {
        Column(modifier = Modifier.padding(8.dp)) {
            TechnicalSchematicThumbnailCanvas(
                schematic = spec,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.22f)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = spec.type.shortLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold,
                color = if (selected) glow.neonAccent else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${spec.legend.size} éléments · ${spec.standardRef.substringBefore(" /")}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}


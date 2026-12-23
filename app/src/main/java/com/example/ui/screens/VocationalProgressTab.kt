package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.unit.dp
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import com.example.ui.components.NeonGlowCard
import com.example.ui.theme.LocalYaFatouGlow

@Composable
internal fun VocationalProgressTab(
    progress: VocationalProgressSnapshot,
    selectedDomain: VocationalDomain,
    selectedLevel: VocationalLevel,
    onSelectDomainAndLevel: (VocationalDomain, VocationalLevel) -> Unit,
    onResetProgress: () -> Unit
) {
    val glow = LocalYaFatouGlow.current
    var showResetDialog by remember { mutableStateOf(false) }

    val totalActivitiesPerLevel = VocationalActivity.entries.size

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
                    imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                    contentDescription = null,
                    tint = glow.neonAccent,
                    modifier = Modifier.size(28.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Mon parcours de progression",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${progress.totalCompleted} activité(s) validée(s) · Enregistré localement sur cet appareil",
                        style = MaterialTheme.typography.bodySmall,
                        color = glow.neonAccent,
                        modifier = Modifier.testTag("pro_progress_total_label")
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "Filière active : ${selectedLevel.label} · ${selectedDomain.label} " +
                    "(${progress.completedCountFor(selectedDomain, selectedLevel)} / $totalActivitiesPerLevel)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = {
                    (progress.completedCountFor(selectedDomain, selectedLevel).toFloat() / totalActivitiesPerLevel)
                        .coerceIn(0f, 1f)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp),
                color = glow.neonAccent,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
            )
        }

        NeonGlowCard {
            Text(
                text = "Progression par niveau",
                style = MaterialTheme.typography.titleSmall,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Initiation → CAP → BEP → BT → Bac professionnel → BTS → Licence professionnelle → Master",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(12.dp))
            VocationalLevel.orderedLevels.forEach { lvl ->
                val count = progress.completedCountForLevel(lvl)
                val targetDomainCount = VocationalDomain.domainsForLevel(lvl).size
                val ratio = (count.toFloat() / (targetDomainCount * totalActivitiesPerLevel)).coerceIn(0f, 1f)
                val isCurrent = lvl == selectedLevel
                Surface(
                    onClick = {
                        val nextDomain = if (lvl == VocationalLevel.BT && !selectedDomain.supportsBt) {
                            VocationalDomain.btSpecialties.first()
                        } else {
                            selectedDomain
                        }
                        onSelectDomainAndLevel(nextDomain, lvl)
                    },
                    shape = MaterialTheme.shapes.small,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(1.dp, if (isCurrent) glow.neonAccent else glow.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .testTag("pro_progress_level_${lvl.name.lowercase()}")
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (count > 0) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Activités validées",
                                        tint = glow.neonAccent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                }
                                Text(
                                    text = lvl.label + if (lvl == VocationalLevel.BT) " · Brevet de Technicien" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (lvl == VocationalLevel.BT || isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = "$count validée(s)",
                                style = MaterialTheme.typography.labelSmall,
                                color = glow.neonAccent
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        LinearProgressIndicator(
                            progress = { ratio },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            color = glow.neonAccent,
                            trackColor = MaterialTheme.colorScheme.surface
                        )
                    }
                }
            }
        }

        NeonGlowCard {
            Text(
                text = "Domaines & spécialités (${VocationalDomain.entries.size})",
                style = MaterialTheme.typography.titleSmall,
                color = glow.neonAccent
            )
            Spacer(modifier = Modifier.height(8.dp))
            VocationalDomain.entries.forEach { domain ->
                val domainCount = progress.completedCountForDomain(domain)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = domain.label,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = if (domainCount > 0) FontWeight.SemiBold else FontWeight.Normal,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (domain.supportsBt) {
                            Text(
                                text = "Disponible en BT (Brevet de Technicien)",
                                style = MaterialTheme.typography.labelSmall,
                                color = glow.neonAccent
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "$domainCount",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (domainCount > 0) glow.neonAccent else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showResetDialog = true },
                enabled = progress.totalCompleted > 0,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("pro_reset_progress_button")
            ) {
                Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Réinitialiser ma progression")
            }
        }
    }

    if (showResetDialog) {
        AlertDialog(
            onDismissRequest = { showResetDialog = false },
            title = { Text("Réinitialiser la progression ?") },
            text = {
                Text("Toutes les activités validées dans le module Formation Professionnelle seront effacées de cet appareil.")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showResetDialog = false
                        onResetProgress()
                    }
                ) {
                    Text("Réinitialiser", color = glow.neonAccent)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) {
                    Text("Annuler")
                }
            }
        )
    }
}

package com.example.data

import com.example.model.SchematicType
import com.example.model.TechnicalSchematicSpec
import java.text.Normalizer

sealed class SchematicIntentResult {
    data object None : SchematicIntentResult()
    data class Matched(
        val schematic: TechnicalSchematicSpec,
        val reason: String
    ) : SchematicIntentResult()
    data class Ambiguous(
        val options: List<TechnicalSchematicSpec>
    ) : SchematicIntentResult()
}

/**
 * Deterministic, offline intent detector for technical schematic requests in the main chat.
 * Routes explicit schematic phrases (e.g. "schéma développé", "schéma électrique",
 * "schéma architectural", "schéma électronique") straight to the matching vector blueprint,
 * and returns [SchematicIntentResult.Ambiguous] ONLY when the user asks generically
 * without specifying a domain, type, or standardized symbol.
 */
object SchematicIntentDetector {

    private val genericSchematicTriggerRegex = Regex(
        "\\b(schema|schemas|dessine|dessin technique|croquis|plan technique|circuit)\\b"
    )

    private fun normalize(input: String): String =
        Normalizer.normalize(input, Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .lowercase()
            .replace(Regex("['’]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun detect(rawQuery: String): SchematicIntentResult {
        val norm = normalize(rawQuery)
        if (norm.isBlank()) return SchematicIntentResult.None

        // Ignore pure programming / math / database terms ("schéma sql", "schéma json", "schéma bdd")
        if (Regex("\\b(sql|json|xml|bdd|base de donnees|database|relationnel|uml|mermaid|kotlin)\\b").containsMatchIn(norm)) {
            return SchematicIntentResult.None
        }

        // 1. Explicit high-confidence schematic phrases
        fun byType(type: SchematicType) = TechnicalSymbolCatalog.schematicsForType(type).first()

        val explicitRules: List<Pair<Regex, () -> Pair<TechnicalSchematicSpec, String>>> = listOf(
            Regex("\\b(schema|plan)?\\s*developpe\\b|\\belectrique\\s+developpe\\b") to {
                byType(SchematicType.DEVELOPED_ELEC) to "demande explicite de schéma développé"
            },
            Regex("\\bpuissance\\s*(et|/|&|-)\\s*commande\\b|\\bschema\\s+de\\s+puissance\\b|\\bschema\\s+de\\s+commande\\b|\\bdemarrage\\s+direct\\b|\\bmoteur\\s+(3~|triphase|asynchrone)\\b") to {
                byType(SchematicType.POWER_AND_CONTROL) to "demande de schéma de puissance et de commande"
            },
            Regex("\\belectrotechnique\\s+architectural\\b|\\beclairage\\s*(et|/|&)?\\s*prise\\b|\\bsimple\\s+allumage\\b|\\bva[\\s-]et[\\s-]vient\\b") to {
                byType(SchematicType.ARCHITECTURAL_ELEC) to "demande de schéma électrotechnique architectural"
            },
            Regex("\\b(schema|plan)\\s+architectural\\b|\\barchitecture\\b|\\bplan\\s+(de\\s+)?(maison|studio|batiment|appartement|piece|etage)\\b") to {
                byType(SchematicType.ARCHITECTURAL) to "demande de schéma architectural"
            },
            Regex("\\b(schema|circuit)\\s+electronique\\b|\\bampli[\\s-]?op\\b|\\bamplificateur\\s+operationnel\\b") to {
                byType(SchematicType.ELECTRONIC) to "demande de schéma électronique"
            },
            Regex("\\b(schema|circuit)\\s+(mecanique|hydraulique|plomberie)\\b|\\btransmission\\s+mecanique\\b|\\bcircuit\\s+de\\s+pompage\\b") to {
                byType(SchematicType.MECHANICAL_HYDRAULIC) to "demande de schéma mécanique ou hydraulique"
            },
            Regex("\\b(cycle|schema|circuit)\\s+(frigorifique|froid|clim|climatisation)\\b|\\bplan\\s+(technique\\s+)?(detaille|annote)\\b") to {
                byType(SchematicType.DETAILED_PLAN) to "demande de plan technique détaillé frigorifique"
            },
            // Clear "schéma électrique" maps directly to the residential architectural electrical diagram
            Regex("\\b(schema|circuit|installation)\\s+electrique\\b|\\belectrotechnique\\b") to {
                byType(SchematicType.ARCHITECTURAL_ELEC) to "demande de schéma électrique"
            }
        )

        for ((pattern, provider) in explicitRules) {
            if (pattern.containsMatchIn(norm)) {
                val (spec, reason) = provider()
                return SchematicIntentResult.Matched(spec, reason)
            }
        }

        // 2. If query mentions schematic intent AND recognizes standardized symbols, pick best match
        val hasIntent = genericSchematicTriggerRegex.containsMatchIn(norm)
        if (!hasIntent) return SchematicIntentResult.None

        val recognized = TechnicalSymbolCatalog.recognizeSymbols(rawQuery)
        if (recognized.isNotEmpty()) {
            val best = TechnicalSymbolCatalog.findBestSchematic(rawQuery)
            if (best != null) {
                return SchematicIntentResult.Matched(
                    schematic = best,
                    reason = "symboles normalisés reconnus : ${recognized.take(3).joinToString(", ") { it.name }}"
                )
            }
        }

        // 3. Generic schematic request without domain/type/symbol -> ask concise clarification
        return SchematicIntentResult.Ambiguous(TechnicalSymbolCatalog.schematics)
    }
}

/**
 * Encodes/decodes inline schematic directives in assistant chat messages
 * without requiring a Room database migration.
 */
object SchematicMessageCodec {
    private const val SCHEMATIC_PREFIX = "[[YF_SCHEMATIC:"
    private const val SCHEMATIC_SUFFIX = "]]"
    const val PICKER_TAG = "[[YF_SCHEMATIC_PICKER]]"

    private val schematicTagRegex = Regex("\\[\\[YF_SCHEMATIC:([a-zA-Z0-9_\\-]+)]]")

    fun encodeSchematicReply(schematic: TechnicalSchematicSpec): String = buildString {
        appendLine("$SCHEMATIC_PREFIX${schematic.id}$SCHEMATIC_SUFFIX")
        appendLine()
        appendLine("${schematic.title}")
        appendLine("Norme(s) : ${schematic.standardRef}")
        appendLine()
        appendLine("Fonctionnement général :")
        appendLine(schematic.operationSummary)
        appendLine()
        appendLine("Composants et légende :")
        schematic.legend.forEach { entry ->
            val sym = TechnicalSymbolCatalog.getSymbol(entry.symbolId)
            appendLine("• ${entry.designator} — ${entry.name} (${sym.standardRef}) : ${entry.meaning} Rôle : ${entry.role}")
        }
        appendLine()
        appendLine("Explication étape par étape :")
        schematic.stepByStep.forEachIndexed { idx, step ->
            appendLine("${idx + 1}. $step")
        }
        schematic.safetyNote?.let {
            appendLine()
            appendLine("Consigne de sécurité : $it")
        }
    }.trim()

    fun encodeClarificationReply(): String = buildString {
        appendLine(PICKER_TAG)
        appendLine()
        appendLine("Quel type de schéma technique souhaitez-vous afficher ?")
        appendLine("Sélectionnez un modèle ci-dessous pour générer immédiatement le dessin vectoriel normalisé et sa légende complète.")
    }.trim()

    fun extractSchematic(content: String): TechnicalSchematicSpec? {
        val id = schematicTagRegex.find(content)?.groupValues?.getOrNull(1) ?: return null
        return TechnicalSymbolCatalog.schematics.firstOrNull { it.id == id }
    }

    fun hasPicker(content: String): Boolean = PICKER_TAG in content

    fun stripMarkers(content: String): String =
        content
            .replace(schematicTagRegex, "")
            .replace(PICKER_TAG, "")
            .trim()
}

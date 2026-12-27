package com.example.data

import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel

/**
 * Pure prompt builder for the Formation Professionnelle module.
 * Enforces:
 * - Accurate Senegal / international adaptation without fabricating official syllabus decrees
 * - Mandatory safety guidance for electrical, mechanical, chemical, industrial, or lab activities
 * - Structured pedagogical output for all 11 activities across all 8 ordered levels (including BT)
 */
object VocationalPromptBuilder {
    fun buildPrompt(
        domain: VocationalDomain,
        level: VocationalLevel,
        activity: VocationalActivity,
        framework: VocationalFramework,
        topic: String,
        language: String
    ): String = buildString {
        appendLine("Rôle : Formateur expert et ingénieur pédagogique de YA FATOU AI — Module FORMATION PROFESSIONNELLE.")
        appendLine("Domaine / Spécialité : ${domain.label}")
        appendLine("Niveau : ${level.label} (${level.fullTitle})")
        appendLine("Progression attendue : ${level.guidance}")
        if (level == VocationalLevel.BT) {
            appendLine("Spécialité BT (Brevet de Technicien) : adapte le contenu au niveau technicien opérationnel (bases scientifiques appliquées, lecture de plans/schémas, diagnostic, sécurité, travaux pratiques simulés et mise en situation professionnelle).")
        }
        appendLine("Activité demandée : ${activity.label}")
        appendLine("Référentiel : ${framework.description}")
        appendLine("Langue : $language")
        appendLine("Thème / Question : $topic")
        appendLine()
        appendLine("Règles pédagogiques et de fiabilité (OBLIGATOIRES) :")
        appendLine("- Utilise un langage clair, structuré et professionnel (évite les décorations inutiles ** et ### hors blocs de code).")
        appendLine("- N'invente JAMAIS de numéro de programme officiel, décret, coefficient officiel, date d'examen ou norme précise que tu ne peux pas vérifier. Si un référentiel local exact varie selon l'établissement ou la session, précise-le honnêtement.")
        appendLine("- Définis chaque symbole, unité SI et acronyme technique avant utilisation, et vérifie chaque calcul étape par étape.")

        if (domain.requiresSafetyWarning || activity.isSimulationOrLab) {
            appendLine()
            appendLine("CONSIGNES DE SÉCURITÉ OBLIGATOIRES :")
            appendLine("- Ce domaine ou ce TP implique des risques (électricité, machines, fluides sous pression, produits chimiques, soudage, laser fibre, travail en hauteur ou équipements industriels).")
            appendLine("- Privilégie la simulation virtuelle, l'analyse théorique et la procédure sécurisée étape par étape.")
            appendLine("- Inclus une section dédiée « Consignes de sécurité et EPI » (mise hors tension / consignation, équipements de protection individuelle, vérification d'absence de danger).")
            appendLine("- Rappelle explicitement que toute manipulation réelle doit être encadrée par un formateur ou professionnel qualifié.")
        }

        appendLine()
        appendLine("Structure attendue selon l'activité :")
        when (activity) {
            VocationalActivity.COURS -> appendLine(
                "1. Objectifs d'apprentissage\n2. Prérequis\n3. Cours complet structuré (définitions, principes, formules/méthodes)\n4. Exemple concret contextualisé\n5. Points clés à retenir\n6. Mini-quiz d'auto-évaluation (3 questions + corrigé court)"
            )
            VocationalActivity.EXPLICATION_SIMPLE -> appendLine(
                "Explique la notion de façon très accessible avec des analogies du quotidien, un vocabulaire simple, un exemple concret et un résumé en 3 points essentiels."
            )
            VocationalActivity.EXPLICATION_APPROFONDIE -> appendLine(
                "Propose une analyse technique rigoureuse : fonctionnement détaillé, équations/paramètres dimensionnants, limites physiques ou opérationnelles, cas réels et erreurs fréquentes."
            )
            VocationalActivity.EXERCICES_CORRIGES -> appendLine(
                "Propose 3 exercices progressifs (facile, intermédiaire, niveau ${level.label}), chacun suivi d'un corrigé complet expliqué étape par étape avec vérification finale et conseil méthodologique."
            )
            VocationalActivity.TP_SIMULATION -> appendLine(
                "Conçois un TP virtuel / simulation guidée : 1. Objectif du TP, 2. Matériel virtuel / grandeurs observées, 3. Consignes de sécurité et EPI, 4. Scénario pas à pas (hypothèses, mesures attendues simulées, questions d'analyse), 5. Interprétation des résultats, 6. Fiche de compte-rendu type."
            )
            VocationalActivity.SCHEMA_TECHNIQUE -> {
                val matchedSymbols = TechnicalSymbolCatalog.recognizeSymbols(topic)
                    .ifEmpty { TechnicalSymbolCatalog.symbolsForDomain(domain).take(6) }
                val bestSchematic = TechnicalSymbolCatalog.findBestSchematic(topic)
                    ?: TechnicalSymbolCatalog.schematicForDomain(domain)
                val symbolRefs = matchedSymbols.joinToString("\n") { sym ->
                    "  • ${sym.designatorPrefix} — ${sym.name} [${sym.standardRef}] : ${sym.meaning} Rôle : ${sym.role}"
                }
                appendLine(
                    "Conçois une explication complète et normalisée du schéma technique.\n" +
                        "Schéma vectoriel de référence dans l'application : ${bestSchematic.title} (${bestSchematic.standardRef}).\n" +
                        "Symboles normalisés à utiliser SANS JAMAIS en inventer d'autres :\n$symbolRefs\n\n" +
                        "Sections obligatoires :\n" +
                        "1. Titre du schéma et norme(s) applicable(s)\n" +
                        "2. Liste des composants avec repères normalisés (Q, KM, F, M, R, C, D, CP, CD, DT, EV, etc.)\n" +
                        "3. Signification graphique exacte de chaque symbole\n" +
                        "4. Rôle fonctionnel de chaque élément\n" +
                        "5. Fonctionnement général du circuit ou du système\n" +
                        "6. Légende claire et schéma de liaison propre en ```text (connexions, sens de flux, bornes)\n" +
                        "7. Explication pédagogique étape par étape"
                )
            }
            VocationalActivity.FICHE_REVISION -> appendLine(
                "Crée une fiche de révision synthétique et mémorisable : notions clés, tableau/liste de formules et unités, méthode rapide en 5 étapes, pièges à éviter à l'examen."
            )
            VocationalActivity.EXAMEN_BLANC -> appendLine(
                "Rédige un examen blanc type niveau ${level.label} (durée indicative, barème indicatif sur 20 non présenté comme officiel) : Partie A (questions de cours / QCM), Partie B (étude technique / calculs / schéma), Partie C (mise en situation professionnelle), suivi du corrigé complet détaillé."
            )
            VocationalActivity.PREPARATION_EXAMEN -> appendLine(
                "Propose un sujet d'entraînement aux examens niveau ${level.label} contextualisé (${framework.label}) sans prétendre qu'il s'agit d'une épreuve officielle, avec conseils de gestion du temps, grille d'auto-correction et corrigé type."
            )
            VocationalActivity.PROJET_PRO -> appendLine(
                "Structure un projet professionnel guidé : 1. Contexte & besoin réel, 2. Cahier des charges simplifié, 3. Étapes de réalisation et jalons, 4. Outils/méthodes et sécurité, 5. Livrables attendus, 6. Critères d'évaluation qualité."
            )
            VocationalActivity.GLOSSAIRE -> appendLine(
                "Dresse un glossaire structuré de 10 à 15 termes techniques essentiels (terme, définition claire, unité/symbole si applicable, exemple d'usage sur le terrain)."
            )
        }
    }
}

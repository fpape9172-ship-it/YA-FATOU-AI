package com.example.model

/**
 * Official ordered progression of vocational training levels in YA FATOU AI:
 * Initiation -> CAP -> BEP -> BT -> Bac professionnel -> BTS -> Licence professionnelle -> Master
 */
enum class VocationalLevel(
    val label: String,
    val fullTitle: String,
    val guidance: String
) {
    INITIATION(
        label = "Initiation",
        fullTitle = "Initiation & découverte métier",
        guidance = "Vocabulaire accessible, concepts fondamentaux illustrés et premiers réflexes sécurité."
    ),
    CAP(
        label = "CAP",
        fullTitle = "Certificat d'Aptitude Professionnelle",
        guidance = "Gestes techniques essentiels, lecture simple de schémas et pratique professionnelle guidée."
    ),
    BEP(
        label = "BEP",
        fullTitle = "Brevet d'Études Professionnelles",
        guidance = "Bases techniques solides, méthodes d'atelier, contrôle qualité et préparation aux examens."
    ),
    BT(
        label = "BT",
        fullTitle = "Brevet de Technicien",
        guidance = "Maîtrise technique intermédiaire, diagnostic, dimensionnement, TP simulés et projets métiers."
    ),
    BAC_PRO(
        label = "Bac professionnel",
        fullTitle = "Baccalauréat professionnel",
        guidance = "Rigueur d'analyse, résolution de pannes, schémas normalisés et mise en situation professionnelle."
    ),
    BTS(
        label = "BTS",
        fullTitle = "Brevet de Technicien Supérieur",
        guidance = "Conception, maintenance avancée, études de cas techniques et conduite de projets."
    ),
    LICENCE_PRO(
        label = "Licence professionnelle",
        fullTitle = "Licence professionnelle",
        guidance = "Spécialisation opérationnelle, normes qualité, gestion technique et autonomie terrain."
    ),
    MASTER(
        label = "Master",
        fullTitle = "Master et formation continue",
        guidance = "Expertise approfondie, architecture de systèmes, optimisation, veille et pilotage."
    );

    companion object {
        val orderedLevels: List<VocationalLevel> = entries
    }
}

enum class VocationalDomain(
    val label: String,
    val shortLabel: String,
    val supportsBt: Boolean,
    val requiresSafetyWarning: Boolean,
    val sampleTopics: List<String>
) {
    ELECTRONIQUE(
        label = "Électronique et technologie",
        shortLabel = "Électronique",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Montage pont redresseur et filtrage",
            "Amplificateur opérationnel en mode inverseur",
            "Lecture d'un schéma électronique et choix de composants"
        )
    ),
    ELECTROTECHNIQUE(
        label = "Électrotechnique et électricité",
        shortLabel = "Électrotechnique",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Démarrage direct d'un moteur asynchrone triphasé",
            "Dimensionnement d'un tableau électrique domestique",
            "Calcul de puissance active, réactive et facteur de puissance"
        )
    ),
    INFORMATIQUE_IA(
        label = "Informatique et intelligence artificielle",
        shortLabel = "Informatique & IA",
        supportsBt = true,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Algorithmique, boucles et structures de données",
            "Bases de données relationnelles et requêtes SQL",
            "Initiation au Machine Learning et bonnes pratiques IA"
        )
    ),
    AUTOMATISME_ROBOTIQUE(
        label = "Automatisme industriel et robotique",
        shortLabel = "Automatisme",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Grafcet d'une ligne de tri automatisée",
            "Programmation API (ladder) et capteurs industriels",
            "Chaîne d'énergie et sécurité machine"
        )
    ),
    MECANIQUE_AUTO(
        label = "Mécanique générale et automobile",
        shortLabel = "Mécanique",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Fonctionnement d'un moteur thermique 4 temps",
            "Diagnostic d'un circuit de freinage hydraulique",
            "Lecture de plan mécanique, tolérances et ajustements"
        )
    ),
    GENIE_CIVIL(
        label = "Génie civil et bâtiment",
        shortLabel = "Génie civil",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Calcul des dosages de béton et granulats",
            "Descente de charges simple sur une poutre",
            "Lecture de plan d'exécution bâtiment et fondations"
        )
    ),
    MAINTENANCE_INDUSTRIELLE(
        label = "Maintenance industrielle",
        shortLabel = "Maintenance",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Différence entre maintenance préventive et corrective",
            "Méthode AMDEC et analyse de défaillance",
            "Procédure de consignation avant intervention"
        )
    ),
    RESEAUX_TELECOM(
        label = "Réseaux informatiques et télécommunications",
        shortLabel = "Réseaux & Télécom",
        supportsBt = true,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Découpage en sous-réseaux IPv4 (CIDR)",
            "Modèle OSI et diagnostic avec ping/traceroute",
            "Configuration VLAN et sécurité de base d'un commutateur"
        )
    ),
    FROID_CLIMATISATION(
        label = "Froid et climatisation",
        shortLabel = "Froid & Clim",
        supportsBt = true,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Cycle frigorifique et rôle des 4 organes principaux",
            "Estimation d'un bilan thermique de pièce",
            "Bonnes pratiques sur les fluides frigorigènes"
        )
    ),
    COMPTABILITE_GESTION(
        label = "Comptabilité et gestion",
        shortLabel = "Comptabilité",
        supportsBt = true,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Enregistrement des écritures d'achat et de vente",
            "Élaboration d'un bilan et compte de résultat simple",
            "Calcul du seuil de rentabilité et trésorerie"
        )
    ),
    FIBRE_OPTIQUE(
        label = "Fibre optique",
        shortLabel = "Fibre optique",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Architecture FTTH (OLT, répartiteur, ONT)",
            "Bilan optique et sources d'atténuation",
            "Précautions de sécurité laser et éclats de fibre"
        )
    ),
    ARCHITECTURE_DESSIN(
        label = "Architecture et dessin technique",
        shortLabel = "Architecture",
        supportsBt = false,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Échelles, cotations et vues normalisées",
            "Conception d'un plan d'étage ventilé naturellement",
            "Perspective cavalière et coupe verticale"
        )
    ),
    COMMERCE_MARKETING(
        label = "Commerce et marketing",
        shortLabel = "Commerce",
        supportsBt = false,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Plan de marchéage (4P) pour un produit local",
            "Techniques de vente et gestion de la relation client",
            "Calcul de marge commerciale et prix de vente"
        )
    ),
    ENTREPRENEURIAT(
        label = "Entrepreneuriat",
        shortLabel = "Entrepreneuriat",
        supportsBt = false,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Construire un Business Model Canvas clair",
            "Étude de marché terrain et validation client",
            "Plan de financement et suivi de trésorerie"
        )
    ),
    AGRICULTURE_AGRO(
        label = "Agriculture et agroalimentaire",
        shortLabel = "Agriculture",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Irrigation goutte-à-goutte et gestion de l'eau",
            "Chaîne du froid et hygiène agroalimentaire",
            "Conservation et transformation des produits locaux"
        )
    ),
    TRANSPORT_LOGISTIQUE(
        label = "Transport et logistique",
        shortLabel = "Logistique",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Gestion des stocks (FIFO, stock de sécurité)",
            "Optimisation de tournées et coûts de transport",
            "Incoterms essentiels et chaîne documentaire"
        )
    ),
    INFOGRAPHIE_DESIGN(
        label = "Infographie et design",
        shortLabel = "Design",
        supportsBt = false,
        requiresSafetyWarning = false,
        sampleTopics = listOf(
            "Règles de typographie, contraste et hiérarchie visuelle",
            "Préparation de fichiers print (CMJN) et web (RVB)",
            "Identité visuelle complète d'une marque"
        )
    ),
    ENERGIES_RENOUVELABLES(
        label = "Énergies renouvelables",
        shortLabel = "Énergies renouv.",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Dimensionnement d'un kit solaire photovoltaïque autonome",
            "Rôle du régulateur MPPT, batterie et onduleur",
            "Maintenance préventive d'un champ solaire"
        )
    ),
    PLOMBERIE_SANITAIRE(
        label = "Plomberie et installations sanitaires",
        shortLabel = "Plomberie",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Calcul de débit et diamètre d'une canalisation",
            "Schéma d'évacuation eaux usées et ventilation",
            "Détection de fuites et sécurité d'intervention"
        )
    ),
    METIERS_LABORATOIRE(
        label = "Métiers de laboratoire",
        shortLabel = "Laboratoire",
        supportsBt = false,
        requiresSafetyWarning = true,
        sampleTopics = listOf(
            "Dilution d'une solution (C1V1 = C2V2)",
            "Lecture des pictogrammes de danger chimique",
            "Protocole d'étalonnage et gestion des déchets"
        )
    );

    companion object {
        val btSpecialties: List<VocationalDomain> = entries.filter { it.supportsBt }

        fun domainsForLevel(level: VocationalLevel): List<VocationalDomain> =
            if (level == VocationalLevel.BT) btSpecialties else entries
    }
}

enum class VocationalActivity(
    val label: String,
    val shortLabel: String,
    val preferredReasoning: ReasoningMode,
    val isSimulationOrLab: Boolean = false
) {
    COURS("Cours complet", "Cours", ReasoningMode.BALANCED),
    EXPLICATION_SIMPLE("Explication simple", "Simple", ReasoningMode.FAST),
    EXPLICATION_APPROFONDIE("Explication approfondie", "Approfondi", ReasoningMode.DEEP),
    EXERCICES_CORRIGES("Exercices corrigés", "Exercices", ReasoningMode.BALANCED),
    TP_SIMULATION("TP virtuel & simulation", "TP & Simul.", ReasoningMode.BALANCED, isSimulationOrLab = true),
    SCHEMA_TECHNIQUE("Schéma technique", "Schéma", ReasoningMode.BALANCED),
    FICHE_REVISION("Fiche de révision", "Révision", ReasoningMode.FAST),
    EXAMEN_BLANC("Examen blanc", "Exam. blanc", ReasoningMode.DEEP),
    PREPARATION_EXAMEN("Sujet de préparation", "Sujet exam.", ReasoningMode.BALANCED),
    PROJET_PRO("Projet professionnel", "Projet pro", ReasoningMode.DEEP),
    GLOSSAIRE("Glossaire technique", "Glossaire", ReasoningMode.FAST);

    companion object {
        val btCoreActivities: List<VocationalActivity> = listOf(
            COURS,
            EXERCICES_CORRIGES,
            TP_SIMULATION,
            SCHEMA_TECHNIQUE,
            EXAMEN_BLANC,
            PREPARATION_EXAMEN,
            PROJET_PRO
        )
    }
}

enum class VocationalFramework(val label: String, val description: String) {
    SENEGAL(
        label = "Sénégal",
        description = "Adapté au contexte technique et professionnel du Sénégal (sans inventer de programme officiel)."
    ),
    INTERNATIONAL(
        label = "International",
        description = "Aligné sur les bonnes pratiques techniques et normes professionnelles internationales."
    )
}

data class VocationalProgressSnapshot(
    val completedKeys: Set<String> = emptySet(),
    val lastDomainName: String? = null,
    val lastLevelName: String? = null,
    val lastUpdatedAtMs: Long = 0L
) {
    fun isCompleted(domain: VocationalDomain, level: VocationalLevel, activity: VocationalActivity): Boolean =
        progressKey(domain, level, activity) in completedKeys

    fun completedCountFor(domain: VocationalDomain, level: VocationalLevel): Int {
        val prefix = "${domain.name}|${level.name}|"
        return completedKeys.count { it.startsWith(prefix) }
    }

    fun completedCountForLevel(level: VocationalLevel): Int {
        val segment = "|${level.name}|"
        return completedKeys.count { segment in it }
    }

    fun completedCountForDomain(domain: VocationalDomain): Int {
        val prefix = "${domain.name}|"
        return completedKeys.count { it.startsWith(prefix) }
    }

    val totalCompleted: Int
        get() = completedKeys.size

    companion object {
        fun progressKey(
            domain: VocationalDomain,
            level: VocationalLevel,
            activity: VocationalActivity
        ): String = "${domain.name}|${level.name}|${activity.name}"
    }
}

package com.example.data

import com.example.model.AnnotationStyle
import com.example.model.SchematicAnnotation
import com.example.model.SchematicComponentEntry
import com.example.model.SchematicNode
import com.example.model.SchematicType
import com.example.model.SchematicWire
import com.example.model.SymbolFamily
import com.example.model.SymbolPin
import com.example.model.TechnicalSchematicSpec
import com.example.model.TechnicalSymbolId
import com.example.model.TechnicalSymbolSpec
import com.example.model.VocationalDomain
import com.example.model.WireStyle
import java.text.Normalizer

private fun normalizeSearchText(input: String): String =
    Normalizer.normalize(input, Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        .lowercase()
        .trim()

/**
 * Authoritative catalog of 37 standardized technical symbols (IEC 60617, ISO 128,
 * ISO 1219, ISO 7519, ISO 14617, NF C 15-100) plus 7 orthogonally wired schematics
 * with full pedagogical explanations.
 */
object TechnicalSymbolCatalog {

    val symbols: List<TechnicalSymbolSpec> = listOf(
        // ==================== ÉLECTROTECHNIQUE (11) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.LAMP,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00856",
            designatorPrefix = "H",
            name = "Lampe / point lumineux",
            meaning = "Cercle traversé d'une croix à 45°.",
            role = "Convertit l'énergie électrique en éclairage ou signalisation visuelle.",
            keywords = listOf("lampe", "ampoule", "eclairage", "lumiere", "voyant", "point lumineux"),
            pins = listOf(SymbolPin("A", 0f, -1f), SymbolPin("B", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SWITCH_SPST,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00227",
            designatorPrefix = "S",
            name = "Interrupteur simple (unipolaire)",
            meaning = "Cercle de base avec bras oblique ouvert vers le contact.",
            role = "Ouvre ou ferme volontairement le circuit phase d'un point lumineux.",
            keywords = listOf("interrupteur", "simple allumage", "commutateur", "contact no", "bouton"),
            pins = listOf(SymbolPin("1", 0f, -1f), SymbolPin("2", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SWITCH_TWO_WAY,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00237",
            designatorPrefix = "S",
            name = "Interrupteur va-et-vient",
            meaning = "Symbole unipolaire à deux branches directionnelles opposées.",
            role = "Permet de commander un même éclairage depuis deux endroits distincts.",
            keywords = listOf("va-et-vient", "va et vient", "deux directions", "escalier", "couloir"),
            pins = listOf(SymbolPin("L", 0f, -1f), SymbolPin("1", -0.8f, 1f), SymbolPin("2", 0.8f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SOCKET_OUTLET,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "NF C 15-100 / IEC 60617",
            designatorPrefix = "X",
            name = "Prise de courant avec terre",
            meaning = "Demi-cercle ouvert relié au trait de broche de terre (PE).",
            role = "Permet le branchement sécurisé des appareils amovibles au réseau.",
            keywords = listOf("prise", "socle", "2p+t", "courant", "terre"),
            pins = listOf(SymbolPin("L", -0.5f, 1f), SymbolPin("N", 0.5f, 1f), SymbolPin("PE", 0f, -1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.CIRCUIT_BREAKER,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00253",
            designatorPrefix = "Q",
            name = "Disjoncteur magnétothermique",
            meaning = "Contact mobile oblique muni d'une croix d'ouverture sous charge.",
            role = "Protège les conducteurs contre les surcharges et les courts-circuits.",
            keywords = listOf("disjoncteur", "protection", "court-circuit", "magnetothermique", "tableau"),
            pins = listOf(SymbolPin("1", 0f, -1f), SymbolPin("2", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.CONTACTOR_COIL,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00531",
            designatorPrefix = "KM",
            name = "Contacteur (bobine / pôle)",
            meaning = "Rectangle normalisé A1–A2 représentant la bobine électromagnétique.",
            role = "Commande à distance la fermeture ou l'ouverture d'un circuit de puissance.",
            keywords = listOf("contacteur", "bobine", "km1", "commande", "puissance"),
            pins = listOf(SymbolPin("A1", 0f, -1f), SymbolPin("A2", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.THERMAL_RELAY,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00547",
            designatorPrefix = "F",
            name = "Relais thermique",
            meaning = "Élément bilame en créneau rectangulaire inséré sur le circuit.",
            role = "Protège un moteur électrique contre les échauffements et surcharges prolongées.",
            keywords = listOf("relais", "thermique", "bilame", "surcharge", "f2"),
            pins = listOf(SymbolPin("1", 0f, -1f), SymbolPin("2", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.MOTOR_3PH,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00805",
            designatorPrefix = "M",
            name = "Moteur asynchrone triphasé",
            meaning = "Cercle normalisé contenant le repère « M » et « 3~ ».",
            role = "Transforme l'énergie électrique triphasée en énergie mécanique de rotation.",
            keywords = listOf("moteur", "triphase", "asynchrone", "machine tournante", "m1"),
            pins = listOf(SymbolPin("U1", -0.6f, -1f), SymbolPin("V1", 0f, -1f), SymbolPin("W1", 0.6f, -1f), SymbolPin("PE", 0.95f, 0.3f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.TRANSFORMER,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00825",
            designatorPrefix = "T",
            name = "Transformateur monophasé",
            meaning = "Deux enroulements circulaires sécants (ou bobines couplées sur noyau).",
            role = "Abaisse ou élève une tension alternative tout en assurant l'isolement galvanique.",
            keywords = listOf("transformateur", "transfo", "enroulement", "primaire", "secondaire"),
            pins = listOf(SymbolPin("P1", -1f, -0.4f), SymbolPin("P2", -1f, 0.4f), SymbolPin("S1", 1f, -0.4f), SymbolPin("S2", 1f, 0.4f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.FUSE,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00605",
            designatorPrefix = "F",
            name = "Fusible",
            meaning = "Rectangle traversé axialement par le conducteur continu.",
            role = "Coupe définitivement le circuit par fusion calibrée en cas de surintensité.",
            keywords = listOf("fusible", "cartouche", "f1", "surintensite", "protection"),
            pins = listOf(SymbolPin("1", 0f, -1f), SymbolPin("2", 0f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.EARTH_GROUND,
            family = SymbolFamily.ELECTROTECHNIQUE,
            standardRef = "IEC 60617 S00018",
            designatorPrefix = "PE",
            name = "Mise à la terre (PE)",
            meaning = "Trait vertical terminé par trois barres horizontales décroissantes.",
            role = "Évacue les courants de défaut vers la terre pour protéger les personnes.",
            keywords = listOf("terre", "mise a la terre", "pe", "masse", "equipotentiel"),
            pins = listOf(SymbolPin("PE", 0f, -1f))
        ),

        // ==================== ÉLECTRONIQUE (6) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.RESISTOR,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S00555",
            designatorPrefix = "R",
            name = "Résistance fixe (IEC)",
            meaning = "Rectangle normalisé proportionné 3:1 encadré par ses deux bornes.",
            role = "Limite le courant, divise une tension ou polarise un composant actif.",
            keywords = listOf("resistance", "resistor", "ohm", "r1", "pont diviseur"),
            pins = listOf(SymbolPin("1", -1f, 0f), SymbolPin("2", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.CAPACITOR,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S00567",
            designatorPrefix = "C",
            name = "Condensateur non polarisé",
            meaning = "Deux armatures parallèles égales séparées par un espace diélectrique.",
            role = "Stocke l'énergie électrostatique, filtre les signaux ou assure le découplage.",
            keywords = listOf("condensateur", "capacite", "filtrage", "farad", "c1"),
            pins = listOf(SymbolPin("1", -1f, 0f), SymbolPin("2", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.DIODE,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S00637",
            designatorPrefix = "D",
            name = "Diode de redressement",
            meaning = "Triangle orienté anode → cathode heurtant une barre transversale.",
            role = "Laisse passer le courant dans un seul sens (redressement, protection).",
            keywords = listOf("diode", "redressement", "anode", "cathode", "d1", "pont"),
            pins = listOf(SymbolPin("A", -1f, 0f), SymbolPin("K", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.LED,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S00656",
            designatorPrefix = "LD",
            name = "Diode électroluminescente (DEL/LED)",
            meaning = "Symbole de diode surmonté de deux flèches parallèles sortantes.",
            role = "Émet une lumière visible lorsqu'elle est polarisée en direct avec résistance.",
            keywords = listOf("led", "del", "lumineuse", "temoin", "voyant"),
            pins = listOf(SymbolPin("A", -1f, 0f), SymbolPin("K", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.NPN_TRANSISTOR,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S00718",
            designatorPrefix = "Q",
            name = "Transistor bipolaire NPN",
            meaning = "Cercle enveloppant base verticale, collecteur et émetteur fléché sortant.",
            role = "Amplifie un signal faible ou fonctionne en interrupteur électronique commandé.",
            keywords = listOf("transistor", "npn", "bipolaire", "amplificateur", "commutation"),
            pins = listOf(SymbolPin("B", -1f, 0f), SymbolPin("C", 0.35f, -1f), SymbolPin("E", 0.35f, 1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.IC_OPAMP,
            family = SymbolFamily.ELECTRONIQUE,
            standardRef = "IEC 60617 S01001",
            designatorPrefix = "U",
            name = "Circuit intégré / amplificateur opérationnel",
            meaning = "Triangle amplificateur avec entrées inverseuse (−) et non-inverseuse (+).",
            role = "Assure le traitement analogique du signal (amplification, comparaison, filtrage).",
            keywords = listOf("circuit integre", "aop", "ampli op", "amplificateur operationnel", "puce", "ic"),
            pins = listOf(SymbolPin("IN-", -1f, -0.45f), SymbolPin("IN+", -1f, 0.45f), SymbolPin("OUT", 1f, 0f))
        ),

        // ==================== ARCHITECTURE ET BÂTIMENT (6) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.WALL_SECTION,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 128-23 / ISO 7519",
            designatorPrefix = "MR",
            name = "Mur porteur coupé (hachuré)",
            meaning = "Double trait fort rempli de hachures inclinées à 45°.",
            role = "Indique un élément porteur vertical représenté en coupe horizontale.",
            keywords = listOf("mur", "cloison", "porteur", "coupe", "batiment", "plan"),
            pins = listOf(SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.DOOR_SWING,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 7519 / NF P 02-001",
            designatorPrefix = "P",
            name = "Porte battante (sens d'ouverture)",
            meaning = "Vantail perpendiculaire à la baie prolongé d'un arc de cercle à 90°.",
            role = "Représente la largeur de passage et la zone de débattement de la porte.",
            keywords = listOf("porte", "battante", "ouverture", "menuiserie", "baie"),
            pins = listOf(SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.WINDOW_PLAN,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 7519 / NF P 02-001",
            designatorPrefix = "FEN",
            name = "Fenêtre en plan",
            meaning = "Allège en double trait fin encadrant la ligne centrale du vitrage.",
            role = "Identifie une ouverture vitrée destinée à l'éclairage et la ventilation naturels.",
            keywords = listOf("fenetre", "vitrage", "menuiserie", "baie vitree", "ventilation"),
            pins = listOf(SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.STAIRCASE,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 7519",
            designatorPrefix = "ESC",
            name = "Escalier en plan (sens de montée)",
            meaning = "Marches parallèles barrées d'une ligne de foulée fléchée vers le haut.",
            role = "Indique la circulation verticale, le nombre de marches et le sens de montée.",
            keywords = listOf("escalier", "marche", "montee", "circulation", "palier"),
            pins = listOf(SymbolPin("BAS", 0f, 1f), SymbolPin("HAUT", 0f, -1f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.DIMENSION_LINE,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 129-1",
            designatorPrefix = "COT",
            name = "Ligne de cotation normalisée",
            meaning = "Trait fin entre lignes d'attache, terminé par barres obliques/flèches.",
            role = "Indique une dimension réelle (longueur, épaisseur, entraxe) indépendante de l'échelle.",
            keywords = listOf("cotation", "cote", "mesure", "dimension", "echelle", "longueur"),
            pins = listOf(SymbolPin("1", -1f, 0f), SymbolPin("2", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SANITARY_FIXTURE,
            family = SymbolFamily.ARCHITECTURE,
            standardRef = "ISO 7519 / EN 806",
            designatorPrefix = "SAN",
            name = "Équipement sanitaire (lavabo / vasque)",
            meaning = "Contour arrondi normalisé avec orifice de vidage centré et mitigeur.",
            role = "Matérialise l'implantation et l'encombrement d'un équipement d'eau potable.",
            keywords = listOf("lavabo", "sanitaire", "equipement", "vasque", "evier", "salle de bain"),
            pins = listOf(SymbolPin("ALIM", 0f, -1f), SymbolPin("EVAC", 0f, 1f))
        ),

        // ==================== MÉCANIQUE (5) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.GEAR_SPUR,
            family = SymbolFamily.MECANIQUE,
            standardRef = "ISO 2203 / ISO 128",
            designatorPrefix = "Z",
            name = "Engrenage cylindrique à denture droite",
            meaning = "Couronne dentée schématisée avec cercle primitif en trait mixte fin.",
            role = "Transmet la rotation et adapte le couple/vitesse entre deux arbres parallèles.",
            keywords = listOf("engrenage", "pignon", "roue dentee", "denture", "transmission"),
            pins = listOf(SymbolPin("AXE", 0f, 0f), SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.BEARING,
            family = SymbolFamily.MECANIQUE,
            standardRef = "ISO 128 / ISO 8826",
            designatorPrefix = "RL",
            name = "Roulement à billes",
            meaning = "Bagues intérieure/extérieure encadrant des billes circulaires symétriques.",
            role = "Guide un arbre en rotation tout en réduisant fortement les frottements.",
            keywords = listOf("roulement", "billes", "palier", "guidage", "rotation"),
            pins = listOf(SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SHAFT,
            family = SymbolFamily.MECANIQUE,
            standardRef = "ISO 128",
            designatorPrefix = "ARB",
            name = "Arbre mécanique",
            meaning = "Profil cylindrique en traits forts parcouru par son axe en trait mixte fin.",
            role = "Transmet la puissance mécanique (couple et vitesse angulaire) aux organes.",
            keywords = listOf("arbre", "axe", "transmission", "rotation", "mecanique"),
            pins = listOf(SymbolPin("G", -1f, 0f), SymbolPin("D", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.SPRING_COIL,
            family = SymbolFamily.MECANIQUE,
            standardRef = "ISO 2162",
            designatorPrefix = "RES",
            name = "Ressort hélicoïdal de compression",
            meaning = "Série régulière de spires en zigzag entre deux extrémités d'appui.",
            role = "Stocke de l'énergie élastique, amortit les chocs ou exerce un rappel mécanique.",
            keywords = listOf("ressort", "helicoidal", "compression", "rappel", "amortisseur"),
            pins = listOf(SymbolPin("1", -1f, 0f), SymbolPin("2", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.BOLT_FASTENER,
            family = SymbolFamily.MECANIQUE,
            standardRef = "ISO 6410",
            designatorPrefix = "VS",
            name = "Vis / assemblage boulonné",
            meaning = "Tête hexagonale prolongée d'une tige filetée avec trait d'axe central.",
            role = "Assure une liaison démontable résistante entre deux pièces mécaniques.",
            keywords = listOf("vis", "boulon", "ecrou", "fixation", "filetage", "assemblage"),
            pins = listOf(SymbolPin("TETE", -1f, 0f), SymbolPin("FIN", 1f, 0f))
        ),

        // ==================== PLOMBERIE (5) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.PIPE_LINE,
            family = SymbolFamily.PLOMBERIE,
            standardRef = "ISO 1219 / NF EN 806",
            designatorPrefix = "CAN",
            name = "Canalisation / conduite droite",
            meaning = "Trait continu calibré accompagné de la flèche du sens d'écoulement.",
            role = "Achemine l'eau potable, l'eau chaude ou les fluides hydrauliques sous pression.",
            keywords = listOf("canalisation", "tuyau", "conduite", "plomberie", "ecoulement"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.VALVE_GATE,
            family = SymbolFamily.PLOMBERIE,
            standardRef = "ISO 1219 / ISO 14617",
            designatorPrefix = "V",
            name = "Vanne d'arrêt / isolement",
            meaning = "Deux triangles opposés pointe contre pointe avec tige et volant supérieur.",
            role = "Permet d'ouvrir ou d'interrompre totalement la circulation dans une conduite.",
            keywords = listOf("vanne", "arret", "isolement", "boisseau", "hydraulique"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.FAUCET_TAP,
            family = SymbolFamily.PLOMBERIE,
            standardRef = "ISO 14617 / NF EN 806",
            designatorPrefix = "ROB",
            name = "Robinet de puisage",
            meaning = "Conduite coudée vers le bas munie d'un croisillon de commande supérieur.",
            role = "Assure la distribution finale et le réglage du débit d'eau au point d'usage.",
            keywords = listOf("robinet", "mitigeur", "puisage", "eau", "distribution"),
            pins = listOf(SymbolPin("E", -1f, -0.15f), SymbolPin("S", 0.65f, 0.9f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.PUMP_CENTRIFUGAL,
            family = SymbolFamily.PLOMBERIE,
            standardRef = "ISO 1219-1",
            designatorPrefix = "P",
            name = "Pompe centrifuge hydraulique",
            meaning = "Cercle renfermant un triangle plein orienté dans le sens du refoulement.",
            role = "Augmente la pression et le débit d'un fluide dans un circuit hydraulique.",
            keywords = listOf("pompe", "centrifuge", "refoulement", "aspiration", "surpresseur"),
            pins = listOf(SymbolPin("ASP", -1f, 0f), SymbolPin("REF", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.ELBOW_FITTING,
            family = SymbolFamily.PLOMBERIE,
            standardRef = "ISO 1219 / ISO 4067",
            designatorPrefix = "RCD",
            name = "Raccord coudé à 90°",
            meaning = "Changement de direction à angle droit terminé par deux collets de raccord.",
            role = "Assure l'étanchéité d'un changement de direction dans le réseau de tuyauterie.",
            keywords = listOf("raccord", "coude", "90", "fitting", "manchon", "etancheite"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 0f, 1f))
        ),

        // ==================== FROID ET CLIMATISATION (4) ====================
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.COMPRESSOR,
            family = SymbolFamily.FROID_CLIMATISATION,
            standardRef = "ISO 14617 / ISO 1219",
            designatorPrefix = "CP",
            name = "Compresseur frigorifique",
            meaning = "Cercle comportant deux lignes obliques convergentes vers le refoulement.",
            role = "Aspire la vapeur basse pression et la comprime en vapeur haute pression/température.",
            keywords = listOf("compresseur", "cp1", "compression", "frigorifique", "clim", "froid"),
            pins = listOf(SymbolPin("ASP", -1f, 0f), SymbolPin("REF", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.CONDENSER,
            family = SymbolFamily.FROID_CLIMATISATION,
            standardRef = "ISO 14617",
            designatorPrefix = "CD",
            name = "Condenseur",
            meaning = "Échangeur en serpentin à ailettes avec évacuation thermique vers l'extérieur.",
            role = "Refroidit et liquéfie le fluide frigorigène haute pression en rejetant la chaleur.",
            keywords = listOf("condenseur", "cd1", "echangeur", "condensation", "liquefaction"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.EXPANSION_VALVE,
            family = SymbolFamily.FROID_CLIMATISATION,
            standardRef = "ISO 14617",
            designatorPrefix = "DT",
            name = "Détendeur thermostatique",
            meaning = "Deux triangles opposés avec bulbe/membrane de régulation thermostatique.",
            role = "Abaisse brutalement la pression et la température du liquide avant l'évaporateur.",
            keywords = listOf("detendeur", "capillaire", "detente", "thermostatique", "dt1"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 1f, 0f))
        ),
        TechnicalSymbolSpec(
            id = TechnicalSymbolId.EVAPORATOR,
            family = SymbolFamily.FROID_CLIMATISATION,
            standardRef = "ISO 14617",
            designatorPrefix = "EV",
            name = "Évaporateur",
            meaning = "Serpentin tubulaire d'échangeur recevant l'air chaud à refroidir.",
            role = "Absorbe la chaleur du local en vaporisant le fluide frigorigène basse pression.",
            keywords = listOf("evaporateur", "ev1", "vaporisation", "refroidissement", "froid"),
            pins = listOf(SymbolPin("E", -1f, 0f), SymbolPin("S", 1f, 0f))
        )
    )

    private val symbolsById: Map<TechnicalSymbolId, TechnicalSymbolSpec> = symbols.associateBy { it.id }

    fun getSymbol(id: TechnicalSymbolId): TechnicalSymbolSpec =
        symbolsById.getValue(id)

    fun symbolsForFamily(family: SymbolFamily): List<TechnicalSymbolSpec> =
        symbols.filter { it.family == family }

    fun symbolsForDomain(domain: VocationalDomain): List<TechnicalSymbolSpec> = when (domain) {
        VocationalDomain.ELECTROTECHNIQUE,
        VocationalDomain.AUTOMATISME_ROBOTIQUE,
        VocationalDomain.ENERGIES_RENOUVELABLES -> symbolsForFamily(SymbolFamily.ELECTROTECHNIQUE)
        VocationalDomain.ELECTRONIQUE -> symbolsForFamily(SymbolFamily.ELECTRONIQUE)
        VocationalDomain.ARCHITECTURE_DESSIN,
        VocationalDomain.GENIE_CIVIL -> symbolsForFamily(SymbolFamily.ARCHITECTURE)
        VocationalDomain.MECANIQUE_AUTO,
        VocationalDomain.MAINTENANCE_INDUSTRIELLE -> symbolsForFamily(SymbolFamily.MECANIQUE)
        VocationalDomain.PLOMBERIE_SANITAIRE -> symbolsForFamily(SymbolFamily.PLOMBERIE)
        VocationalDomain.FROID_CLIMATISATION -> symbolsForFamily(SymbolFamily.FROID_CLIMATISATION)
        else -> symbols
    }

    private fun entry(designator: String, symbolId: TechnicalSymbolId): SchematicComponentEntry {
        val spec = getSymbol(symbolId)
        return SchematicComponentEntry(
            designator = designator,
            symbolId = symbolId,
            name = spec.name,
            meaning = spec.meaning,
            role = spec.role
        )
    }

    // ==================== 7 COMPLETE STANDARDIZED SCHEMATICS ====================
    // Blueprint aspectRatio = 1.22 => baseR = min(w, h) * 0.068 => baseRx ≈ 0.05574, baseRy = 0.068
    val schematics: List<TechnicalSchematicSpec> = listOf(
        // 1. ARCHITECTURAL
        TechnicalSchematicSpec(
            id = "arch_studio_plan",
            type = SchematicType.ARCHITECTURAL,
            title = "Plan architectural — Studio ventilé (6,00 m × 4,50 m)",
            standardRef = "ISO 7519 / ISO 128-23 / ISO 129-1",
            subtitle = "Représentation normalisée en coupe horizontale à +1,00 m",
            nodes = listOf(
                // North wall flush from corner x=0.14 to window left edge x=0.43, window right x=0.57 to corner x=0.86
                SchematicNode("w_top_l", TechnicalSymbolId.WALL_SECTION, "MR1", "", 0.285f, 0.22f, scale = 2.60f),
                SchematicNode("win_n", TechnicalSymbolId.WINDOW_PLAN, "FEN1", "Fenêtre 1,20 m", 0.50f, 0.22f, scale = 1.26f),
                SchematicNode("w_top_r", TechnicalSymbolId.WALL_SECTION, "MR2", "", 0.715f, 0.22f, scale = 2.60f),
                // South wall flush from corner x=0.14 to door left edge x=0.42, door right x=0.56 to corner x=0.86
                SchematicNode("w_bot_l", TechnicalSymbolId.WALL_SECTION, "MR3", "", 0.28f, 0.72f, scale = 2.52f),
                SchematicNode("door_s", TechnicalSymbolId.DOOR_SWING, "P1", "Porte 0,90 m", 0.49f, 0.72f, scale = 1.26f),
                SchematicNode("w_bot_r", TechnicalSymbolId.WALL_SECTION, "MR4", "", 0.71f, 0.72f, scale = 2.69f),
                // West & East vertical walls spanning continuously between y=0.205 and y=0.735
                SchematicNode("w_left", TechnicalSymbolId.WALL_SECTION, "MR5", "", 0.14f, 0.47f, scale = 4.65f, rotationDeg = 90f),
                SchematicNode("w_right", TechnicalSymbolId.WALL_SECTION, "MR6", "", 0.86f, 0.47f, scale = 4.65f, rotationDeg = 90f),
                // Interior equipment
                SchematicNode("san_1", TechnicalSymbolId.SANITARY_FIXTURE, "SAN1", "Lavabo", 0.29f, 0.36f, scale = 0.96f),
                SchematicNode("esc_1", TechnicalSymbolId.STAIRCASE, "ESC1", "Escalier", 0.70f, 0.47f, scale = 1.25f),
                // Exterior dimension lines aligned strictly to wall centerlines (0.14..0.86 and 0.22..0.72)
                SchematicNode("dim_h", TechnicalSymbolId.DIMENSION_LINE, "COT1", "6,00 m", 0.50f, 0.88f, scale = 6.46f),
                SchematicNode("dim_v", TechnicalSymbolId.DIMENSION_LINE, "COT2", "4,50 m", 0.06f, 0.47f, scale = 4.48f, rotationDeg = 90f)
            ),
            wires = listOf(
                // Cold water supply stub rising straight from sanitary fixture to north exterior wall
                SchematicWire("san_1", 0, "w_top_l", 0, WireStyle.PIPE_COLD, label = "Eau", waypoints = listOf(0.29f to 0.25f, 0.14f to 0.25f))
            ),
            annotations = listOf(
                SchematicAnnotation("SÉJOUR / ZONE D'ÉTUDE", 0.49f, 0.48f, AnnotationStyle.ZONE),
                SchematicAnnotation("Échelle indicative : 1/50", 0.50f, 0.10f, AnnotationStyle.HEADER)
            ),
            legend = listOf(
                entry("MR1–MR6", TechnicalSymbolId.WALL_SECTION),
                entry("P1", TechnicalSymbolId.DOOR_SWING),
                entry("FEN1", TechnicalSymbolId.WINDOW_PLAN),
                entry("ESC1", TechnicalSymbolId.STAIRCASE),
                entry("SAN1", TechnicalSymbolId.SANITARY_FIXTURE),
                entry("COT1–COT2", TechnicalSymbolId.DIMENSION_LINE)
            ),
            operationSummary = "Ce plan en coupe horizontale respecte les conventions ISO 7519 : murs porteurs hachurés joints aux angles, baies vitrées en double trait fin, sens de battement des portes à 90°, circulation verticale fléchée et cotations indépendantes de l'échelle.",
            stepByStep = listOf(
                "Lire d'abord les cotations extérieures (6,00 m × 4,50 m) pour connaître l'emprise réelle.",
                "Identifier l'enveloppe porteuse représentée par les murs hachurés à 45° (MR1–MR6).",
                "Vérifier l'accès principal via le débattement de la porte P1 (arc de cercle à 90°).",
                "Repérer l'apport de lumière et ventilation naturelle par la fenêtre FEN1 en façade nord.",
                "Localiser l'équipement sanitaire SAN1 (alimenté depuis le mur nord) et le sens de montée de l'escalier ESC1."
            ),
            keywords = listOf("plan", "architectural", "studio", "maison", "mur", "porte", "fenetre", "escalier", "cotation", "batiment")
        ),

        // 2. ARCHITECTURAL ELECTRICAL
        TechnicalSchematicSpec(
            id = "elec_archi_lighting",
            type = SchematicType.ARCHITECTURAL_ELEC,
            title = "Schéma électrotechnique architectural — Éclairage & prise 2P+T",
            standardRef = "NF C 15-100 / IEC 60617",
            subtitle = "Implantation d'un circuit simple allumage et d'une prise de courant avec terre",
            nodes = listOf(
                SchematicNode("q1", TechnicalSymbolId.CIRCUIT_BREAKER, "Q1", "16 A / 10 A", 0.16f, 0.28f, scale = 0.95f),
                SchematicNode("s1", TechnicalSymbolId.SWITCH_SPST, "S1", "SA", 0.34f, 0.68f, scale = 0.95f),
                SchematicNode("h1", TechnicalSymbolId.LAMP, "H1", "Plafonnier", 0.54f, 0.37f, scale = 1.05f),
                SchematicNode("x1", TechnicalSymbolId.SOCKET_OUTLET, "X1", "Prise 2P+T", 0.78f, 0.66f, scale = 0.95f),
                SchematicNode("pe1", TechnicalSymbolId.EARTH_GROUND, "PE", "Terre", 0.78f, 0.28f, scale = 0.85f)
            ),
            wires = listOf(
                // Phase L from Q1 bottom to S1 top
                SchematicWire("q1", 1, "s1", 0, WireStyle.POWER_LINE, label = "Phase L", waypoints = listOf(0.16f to 0.52f, 0.34f to 0.52f), junctionStart = true),
                // Switched return from S1 bottom to H1 bottom
                SchematicWire("s1", 1, "h1", 1, WireStyle.CONTROL_LINE, label = "Retour", waypoints = listOf(0.34f to 0.81f, 0.54f to 0.81f)),
                // Neutral N bus from Q1 top to H1 top
                SchematicWire("q1", 0, "h1", 0, WireStyle.NEUTRAL_LINE, label = "Neutre N", waypoints = listOf(0.16f to 0.15f, 0.54f to 0.15f), junctionEnd = true),
                // Phase L branch to X1 left pin (L) orthogonally along y=0.52 then y=0.79
                SchematicWire("q1", 1, "x1", 0, WireStyle.POWER_LINE, label = "L (2,5 mm²)", waypoints = listOf(0.16f to 0.52f, 0.69f to 0.52f, 0.69f to 0.79f, 0.753f to 0.79f)),
                // Neutral N branch to X1 right pin (N) orthogonally along y=0.15 -> x=0.89 -> y=0.79
                SchematicWire("h1", 0, "x1", 1, WireStyle.NEUTRAL_LINE, label = "N (2,5 mm²)", waypoints = listOf(0.54f to 0.15f, 0.89f to 0.15f, 0.89f to 0.79f, 0.807f to 0.79f)),
                // Protective Earth PE directly down into X1 earth pin
                SchematicWire("pe1", 0, "x1", 2, WireStyle.PE_LINE, label = "PE (J/V)")
            ),
            annotations = listOf(
                SchematicAnnotation("Tableau électrique", 0.16f, 0.09f, AnnotationStyle.ZONE),
                SchematicAnnotation("PIÈCE DE VIE — L (orange) · N (bleu) · PE (vert)", 0.50f, 0.92f, AnnotationStyle.FLOW_LABEL)
            ),
            legend = listOf(
                entry("Q1", TechnicalSymbolId.CIRCUIT_BREAKER),
                entry("S1", TechnicalSymbolId.SWITCH_SPST),
                entry("H1", TechnicalSymbolId.LAMP),
                entry("X1", TechnicalSymbolId.SOCKET_OUTLET),
                entry("PE", TechnicalSymbolId.EARTH_GROUND)
            ),
            operationSummary = "Le disjoncteur Q1 protège le départ au tableau. L'interrupteur S1 coupe exclusivement la phase vers la lampe H1. La prise X1 est intégralement raccordée en phase (L), neutre (N) et conducteur de protection terre (PE).",
            stepByStep = listOf(
                "Consigner et couper l'alimentation générale avant toute intervention réelle.",
                "Depuis le disjoncteur Q1, distribuer la phase (L) vers S1 et vers la borne L de X1.",
                "Relier le retour de lampe entre la sortie de S1 et la borne phase de H1.",
                "Distribuer le neutre (N) à H1 et à la borne N de X1 sans jamais le couper par l'interrupteur.",
                "Raccorder impérativement le conducteur de terre (PE) à la broche terre de X1."
            ),
            safetyNote = "Intervention électrique réservée aux personnes habilitées après consignation et vérification d'absence de tension (VAT).",
            keywords = listOf("electrotechnique architectural", "eclairage", "simple allumage", "prise", "lampe", "interrupteur", "maison", "nf c 15-100")
        ),

        // 3. DEVELOPED ELECTRICAL
        TechnicalSchematicSpec(
            id = "elec_developed_relay",
            type = SchematicType.DEVELOPED_ELEC,
            title = "Schéma électrique développé — Commande par contacteur",
            standardRef = "IEC 60617 / IEC 61082",
            subtitle = "Disposition verticale entre barres Phase (L) et Neutre (N)",
            nodes = listOf(
                SchematicNode("f1", TechnicalSymbolId.FUSE, "F1", "2 A", 0.20f, 0.28f, scale = 0.90f),
                SchematicNode("q1", TechnicalSymbolId.CIRCUIT_BREAKER, "Q1", "10 A", 0.20f, 0.50f, scale = 0.92f),
                SchematicNode("s1", TechnicalSymbolId.SWITCH_SPST, "S1", "Marche", 0.48f, 0.42f, scale = 0.95f),
                SchematicNode("km1", TechnicalSymbolId.CONTACTOR_COIL, "KM1", "230 V~", 0.48f, 0.68f, scale = 0.95f),
                SchematicNode("h1", TechnicalSymbolId.LAMP, "H1", "Voyant", 0.76f, 0.68f, scale = 0.95f),
                SchematicNode("pe", TechnicalSymbolId.EARTH_GROUND, "PE", "Masse", 0.76f, 0.89f, scale = 0.68f)
            ),
            wires = listOf(
                // Fuse F1 bottom feeds breaker Q1 top
                SchematicWire("f1", 1, "q1", 0, WireStyle.POWER_LINE, junctionEnd = true),
                // Q1 bottom feeds horizontal control rail straight to S1 top
                SchematicWire("q1", 1, "s1", 0, WireStyle.CONTROL_LINE, label = "L protégée", waypoints = listOf(0.20f to 0.62f, 0.34f to 0.62f, 0.34f to 0.22f, 0.48f to 0.22f), junctionStart = true),
                // S1 bottom feeds KM1 coil A1 directly
                SchematicWire("s1", 1, "km1", 0, WireStyle.CONTROL_LINE),
                // Parallel tap from S1 bottom to indicator lamp H1 top
                SchematicWire("s1", 1, "h1", 0, WireStyle.CONTROL_LINE, label = "13–14", waypoints = listOf(0.48f to 0.55f, 0.76f to 0.55f), junctionStart = true),
                // Neutral N bus linking KM1 A2 and H1 X2
                SchematicWire("km1", 1, "h1", 1, WireStyle.NEUTRAL_LINE, label = "N (bleu)", waypoints = listOf(0.48f to 0.80f, 0.76f to 0.80f))
            ),
            annotations = listOf(
                SchematicAnnotation("L — Phase 230 V~ (entrée F1)", 0.26f, 0.11f, AnnotationStyle.HEADER),
                SchematicAnnotation("N — Neutre", 0.22f, 0.81f, AnnotationStyle.FLOW_LABEL)
            ),
            legend = listOf(
                entry("F1", TechnicalSymbolId.FUSE),
                entry("Q1", TechnicalSymbolId.CIRCUIT_BREAKER),
                entry("S1", TechnicalSymbolId.SWITCH_SPST),
                entry("KM1", TechnicalSymbolId.CONTACTOR_COIL),
                entry("H1", TechnicalSymbolId.LAMP),
                entry("PE", TechnicalSymbolId.EARTH_GROUND)
            ),
            operationSummary = "En schéma développé, chaque branche est disposée verticalement entre le potentiel haut (L protégée par F1 et Q1) et le potentiel bas (N) afin de faciliter la lecture fonctionnelle et le diagnostic de panne.",
            stepByStep = listOf(
                "Vérifier la protection amont en série : fusible F1 puis disjoncteur Q1.",
                "La phase protégée alimente le contact de commande S1 (bornes 13–14).",
                "Actionner S1 pour alimenter en parallèle la bobine KM1 (A1–A2) et le voyant H1.",
                "Contrôler la continuité du retour neutre (N) depuis KM1 et H1.",
                "Vérifier le raccordement des masses métalliques au conducteur de terre PE."
            ),
            safetyNote = "Ne jamais effectuer de test de continuité sous tension.",
            keywords = listOf("developpe", "electrique", "fusible", "contacteur", "relais", "voyant", "barre", "commande")
        ),

        // 4. POWER AND CONTROL
        TechnicalSchematicSpec(
            id = "power_control_motor_3ph",
            type = SchematicType.POWER_AND_CONTROL,
            title = "Puissance & commande — Démarrage direct moteur 3~",
            standardRef = "IEC 60617 / IEC 60947-4-1",
            subtitle = "Circuit de puissance triphasé (à gauche) et circuit de commande (à droite)",
            nodes = listOf(
                SchematicNode("q1", TechnicalSymbolId.CIRCUIT_BREAKER, "Q1", "Disj. 3P", 0.24f, 0.22f, scale = 0.92f),
                SchematicNode("f2", TechnicalSymbolId.THERMAL_RELAY, "F2", "Relais th.", 0.24f, 0.46f, scale = 0.92f),
                SchematicNode("m1", TechnicalSymbolId.MOTOR_3PH, "M1", "Moteur 3~", 0.24f, 0.74f, scale = 1.12f),
                SchematicNode("pe_m", TechnicalSymbolId.EARTH_GROUND, "PE", "", 0.43f, 0.80f, scale = 0.70f),
                SchematicNode("t1", TechnicalSymbolId.TRANSFORMER, "T1", "230/24 V", 0.68f, 0.22f, scale = 0.92f),
                SchematicNode("s1", TechnicalSymbolId.SWITCH_SPST, "S1", "Marche", 0.68f, 0.48f, scale = 0.90f),
                SchematicNode("km1", TechnicalSymbolId.CONTACTOR_COIL, "KM1", "Bobine", 0.68f, 0.74f, scale = 0.92f)
            ),
            wires = listOf(
                // Power vertical chain (clean label clearance)
                SchematicWire("q1", 1, "f2", 0, WireStyle.POWER_LINE, label = "L1–L3"),
                SchematicWire("f2", 1, "m1", 1, WireStyle.POWER_LINE, label = "U–W"),
                SchematicWire("m1", 3, "pe_m", 0, WireStyle.PE_LINE, label = "PE", waypoints = listOf(0.43f to 0.763f)),
                // Control secondary S1 (pin 2, top-right, 24V~) -> S1 top orthogonally
                SchematicWire("t1", 2, "s1", 0, WireStyle.CONTROL_LINE, label = "24 V~", waypoints = listOf(0.80f to 0.195f, 0.80f to 0.35f, 0.68f to 0.35f)),
                SchematicWire("s1", 1, "km1", 0, WireStyle.CONTROL_LINE, label = "A1"),
                // Return from KM1 A2 -> T1 secondary S2 (pin 3, bottom-right, 0V) orthogonally
                SchematicWire("km1", 1, "t1", 3, WireStyle.NEUTRAL_LINE, label = "A2 / 0V", waypoints = listOf(0.68f to 0.87f, 0.88f to 0.87f, 0.88f to 0.245f))
            ),
            annotations = listOf(
                SchematicAnnotation("PUISSANCE (400 V~)", 0.24f, 0.08f, AnnotationStyle.HEADER),
                SchematicAnnotation("COMMANDE (24 V~)", 0.70f, 0.08f, AnnotationStyle.HEADER),
                SchematicAnnotation("┆", 0.51f, 0.48f, AnnotationStyle.ZONE)
            ),
            legend = listOf(
                entry("Q1", TechnicalSymbolId.CIRCUIT_BREAKER),
                entry("F2", TechnicalSymbolId.THERMAL_RELAY),
                entry("M1", TechnicalSymbolId.MOTOR_3PH),
                entry("T1", TechnicalSymbolId.TRANSFORMER),
                entry("S1", TechnicalSymbolId.SWITCH_SPST),
                entry("KM1", TechnicalSymbolId.CONTACTOR_COIL),
                entry("PE", TechnicalSymbolId.EARTH_GROUND)
            ),
            operationSummary = "La séparation puissance (400 V~) / commande TBTS (24 V~ via T1) garantit la sécurité de l'opérateur. Q1 protège contre les courts-circuits, F2 contre les surcharges thermiques du moteur M1, et KM1 assure la commutation à distance.",
            stepByStep = listOf(
                "Fermer le disjoncteur Q1 pour mettre sous tension la puissance et le transformateur T1.",
                "Appuyer sur S1 : la bobine KM1 est excitée en 24 V~ sécurisé entre S1 (24 V) et S2 (0 V).",
                "Les pôles de puissance de KM1 (schéma unifilaire simplifié) alimentent M1 via F2.",
                "En cas de surcharge prolongée, le bilame F2 déclenche et coupe la bobine KM1.",
                "La mise à la terre PE protège la carcasse du moteur M1 contre les défauts d'isolement."
            ),
            safetyNote = "Consignation obligatoire et port des EPI électricien (gants isolants, écran facial) avant toute mesure ou intervention sur 400 V~.",
            keywords = listOf("puissance", "commande", "moteur", "triphase", "demarrage direct", "contacteur", "relais thermique", "transformateur", "disjoncteur")
        ),

        // 5. ELECTRONIC
        TechnicalSchematicSpec(
            id = "elec_opamp_led_stage",
            type = SchematicType.ELECTRONIC,
            title = "Schéma électronique — Étage ampli-op, redressement & LED",
            standardRef = "IEC 60617",
            subtitle = "Conditionnement de signal, commutation transistor NPN et témoin LED",
            nodes = listOf(
                // R1 aligned dead-flat horizontally with U1 IN- (y = 0.38 - 0.45*1.1*0.068 = 0.3463)
                SchematicNode("r1", TechnicalSymbolId.RESISTOR, "R1", "10 kΩ", 0.16f, 0.346f, scale = 0.95f),
                SchematicNode("c1", TechnicalSymbolId.CAPACITOR, "C1", "100 nF", 0.16f, 0.62f, scale = 0.95f),
                SchematicNode("u1", TechnicalSymbolId.IC_OPAMP, "U1", "AOP", 0.40f, 0.38f, scale = 1.1f),
                SchematicNode("d1", TechnicalSymbolId.DIODE, "D1", "1N4148", 0.61f, 0.38f, scale = 0.88f),
                SchematicNode("q1", TechnicalSymbolId.NPN_TRANSISTOR, "Q1", "NPN", 0.77f, 0.56f, scale = 0.95f),
                SchematicNode("ld1", TechnicalSymbolId.LED, "LD1", "LED", 0.79f, 0.25f, scale = 0.88f),
                SchematicNode("gnd", TechnicalSymbolId.EARTH_GROUND, "0V", "Masse", 0.52f, 0.82f, scale = 0.72f)
            ),
            wires = listOf(
                SchematicWire("r1", 1, "u1", 0, WireStyle.SIGNAL_LINE, label = "Ve"),
                // C1 left -> U1 IN+ (y = 0.38 + 0.45*1.1*0.068 = 0.4137)
                SchematicWire("c1", 0, "u1", 1, WireStyle.SIGNAL_LINE, waypoints = listOf(0.08f to 0.62f, 0.08f to 0.414f)),
                SchematicWire("u1", 2, "d1", 0, WireStyle.SIGNAL_LINE, label = "Vs"),
                SchematicWire("d1", 1, "q1", 0, WireStyle.SIGNAL_LINE, waypoints = listOf(0.695f to 0.38f, 0.695f to 0.56f)),
                // LD1 cathode -> Q1 collector (exact pin x = 0.77 + 0.35*0.95*0.05574 = 0.7885)
                SchematicWire("ld1", 1, "q1", 1, WireStyle.POWER_LINE, waypoints = listOf(0.88f to 0.25f, 0.88f to 0.44f, 0.789f to 0.44f)),
                // Q1 emitter (exact pin x = 0.7885) -> ground 0V
                SchematicWire("q1", 2, "gnd", 0, WireStyle.PE_LINE, waypoints = listOf(0.789f to 0.70f, 0.52f to 0.70f), junctionEnd = true),
                SchematicWire("c1", 1, "gnd", 0, WireStyle.PE_LINE, waypoints = listOf(0.28f to 0.62f, 0.28f to 0.70f, 0.52f to 0.70f))
            ),
            annotations = listOf(
                SchematicAnnotation("+Vcc → LD1", 0.68f, 0.16f, AnnotationStyle.HEADER),
                SchematicAnnotation("Étage analogique → commutation", 0.40f, 0.11f, AnnotationStyle.HEADER)
            ),
            legend = listOf(
                entry("R1", TechnicalSymbolId.RESISTOR),
                entry("C1", TechnicalSymbolId.CAPACITOR),
                entry("U1", TechnicalSymbolId.IC_OPAMP),
                entry("D1", TechnicalSymbolId.DIODE),
                entry("Q1", TechnicalSymbolId.NPN_TRANSISTOR),
                entry("LD1", TechnicalSymbolId.LED),
                entry("0V", TechnicalSymbolId.EARTH_GROUND)
            ),
            operationSummary = "Le réseau R1/C1 filtre et adapte le signal d'entrée transmis à l'amplificateur opérationnel U1. La diode D1 bloque toute alternance négative avant la base du transistor NPN Q1, qui commande l'allumage du témoin LED LD1.",
            stepByStep = listOf(
                "Le signal d'entrée traverse R1 tandis que C1 découple les parasites vers la masse 0 V.",
                "L'amplificateur opérationnel U1 met en forme et amplifie le signal (sortie Vs).",
                "La diode D1 ne laisse passer que la polarité positive vers la base de Q1.",
                "Lorsque Q1 est saturé, le courant traverse LD1 depuis +Vcc vers la masse 0 V.",
                "Pour un montage réel, ajouter systématiquement une résistance série de limitation devant LD1."
            ),
            keywords = listOf("electronique", "resistance", "condensateur", "diode", "transistor", "npn", "led", "ampli op", "circuit integre", "aop")
        ),

        // 6. MECHANICAL & HYDRAULIC
        TechnicalSchematicSpec(
            id = "mech_hydraulic_pump",
            type = SchematicType.MECHANICAL_HYDRAULIC,
            title = "Schéma mécanique & hydraulique — Transmission & pompage",
            standardRef = "ISO 128 / ISO 1219 / ISO 2203",
            subtitle = "Chaîne mécanique (en haut) et circuit de pompage sanitaire (en bas)",
            nodes = listOf(
                SchematicNode("arb1", TechnicalSymbolId.SHAFT, "ARB1", "Arbre", 0.16f, 0.28f, scale = 0.95f),
                SchematicNode("rl1", TechnicalSymbolId.BEARING, "RL1", "Roulement", 0.36f, 0.28f, scale = 0.95f),
                SchematicNode("z1", TechnicalSymbolId.GEAR_SPUR, "Z1", "Engrenage", 0.57f, 0.28f, scale = 1.08f),
                SchematicNode("res1", TechnicalSymbolId.SPRING_COIL, "RES1", "Ressort", 0.80f, 0.28f, scale = 0.95f),
                SchematicNode("pipe1", TechnicalSymbolId.PIPE_LINE, "CAN1", "Aspiration", 0.15f, 0.68f, scale = 0.95f),
                SchematicNode("v1", TechnicalSymbolId.VALVE_GATE, "V1", "Vanne", 0.36f, 0.68f, scale = 0.95f),
                SchematicNode("p1", TechnicalSymbolId.PUMP_CENTRIFUGAL, "P1", "Pompe", 0.56f, 0.68f, scale = 1.05f),
                SchematicNode("el1", TechnicalSymbolId.ELBOW_FITTING, "RCD1", "Coude 90°", 0.74f, 0.68f, scale = 0.85f),
                SchematicNode("rob1", TechnicalSymbolId.FAUCET_TAP, "ROB1", "Robinet", 0.86f, 0.84f, scale = 0.90f)
            ),
            wires = listOf(
                SchematicWire("arb1", 1, "rl1", 0, WireStyle.MECHANICAL_AXIS),
                SchematicWire("rl1", 1, "z1", 1, WireStyle.MECHANICAL_AXIS),
                SchematicWire("z1", 2, "res1", 0, WireStyle.MECHANICAL_AXIS),
                SchematicWire("pipe1", 1, "v1", 0, WireStyle.PIPE_COLD, drawArrowEnd = true),
                SchematicWire("v1", 1, "p1", 0, WireStyle.PIPE_COLD, drawArrowEnd = true),
                SchematicWire("p1", 1, "el1", 0, WireStyle.PIPE_HOT, label = "P↑", drawArrowEnd = true),
                // Exact orthogonal elbow exit down to faucet inlet height y = 0.84 - 0.15*0.90*0.068 = 0.8308
                SchematicWire("el1", 1, "rob1", 0, WireStyle.PIPE_HOT, waypoints = listOf(0.74f to 0.831f), drawArrowEnd = true)
            ),
            annotations = listOf(
                SchematicAnnotation("TRANSMISSION MÉCANIQUE", 0.50f, 0.11f, AnnotationStyle.HEADER),
                SchematicAnnotation("CIRCUIT HYDRAULIQUE / PLOMBERIE", 0.50f, 0.51f, AnnotationStyle.HEADER)
            ),
            legend = listOf(
                entry("ARB1", TechnicalSymbolId.SHAFT),
                entry("RL1", TechnicalSymbolId.BEARING),
                entry("Z1", TechnicalSymbolId.GEAR_SPUR),
                entry("RES1", TechnicalSymbolId.SPRING_COIL),
                entry("CAN1", TechnicalSymbolId.PIPE_LINE),
                entry("V1", TechnicalSymbolId.VALVE_GATE),
                entry("P1", TechnicalSymbolId.PUMP_CENTRIFUGAL),
                entry("RCD1", TechnicalSymbolId.ELBOW_FITTING),
                entry("ROB1", TechnicalSymbolId.FAUCET_TAP)
            ),
            operationSummary = "La chaîne mécanique associe l'arbre ARB1, le roulement RL1, l'engrenage Z1 et le ressort de rappel RES1. Le circuit hydraulique aspire l'eau par CAN1, passe par la vanne d'arrêt V1, est mis en pression par la pompe centrifuge P1 et distribué au robinet ROB1.",
            stepByStep = listOf(
                "L'arbre ARB1 transmet le couple de rotation guidé avec faible frottement par RL1.",
                "L'engrenage Z1 adapte vitesse et couple tandis que RES1 assure le rappel élastique.",
                "Vérifier que la vanne d'isolement V1 est ouverte avant tout démarrage de la pompe P1.",
                "La pompe centrifuge P1 élève la pression et refoule le fluide via le raccord coudé RCD1.",
                "Le robinet ROB1 règle le débit délivré au point d'utilisation."
            ),
            safetyNote = "Ne jamais démonter une vanne ou un raccord sous pression ; verrouiller l'énergie mécanique avant intervention.",
            keywords = listOf("mecanique", "hydraulique", "plomberie", "engrenage", "roulement", "arbre", "ressort", "vanne", "pompe", "robinet", "canalisation", "raccord")
        ),

        // 7. DETAILED ANNOTATED PLAN — REFRIGERATION CYCLE
        TechnicalSchematicSpec(
            id = "hvac_refrigeration_cycle",
            type = SchematicType.DETAILED_PLAN,
            title = "Plan technique annoté — Cycle frigorifique complet",
            standardRef = "ISO 14617 / ISO 1219 / EN 378",
            subtitle = "Circuit thermodynamique fermé haute pression (HP) et basse pression (BP)",
            nodes = listOf(
                SchematicNode("cp1", TechnicalSymbolId.COMPRESSOR, "CP1", "Compresseur", 0.22f, 0.50f, scale = 1.15f),
                SchematicNode("cd1", TechnicalSymbolId.CONDENSER, "CD1", "Condenseur", 0.52f, 0.22f, scale = 1.15f),
                SchematicNode("dt1", TechnicalSymbolId.EXPANSION_VALVE, "DT1", "Détendeur", 0.80f, 0.50f, scale = 1.05f),
                SchematicNode("ev1", TechnicalSymbolId.EVAPORATOR, "EV1", "Évaporateur", 0.52f, 0.78f, scale = 1.15f)
            ),
            wires = listOf(
                // Exact 90° orthogonal corners anchored to symbol pins:
                // cp1.pin1.x = 0.22 + 1.15*0.05574 = 0.2841
                SchematicWire("cp1", 1, "cd1", 0, WireStyle.PIPE_REFRIG_HP, label = "Vapeur HP", waypoints = listOf(0.284f to 0.22f), drawArrowEnd = true),
                // cd1.pin1.x -> dt1.pin0.x = 0.80 - 1.05*0.05574 = 0.7415
                SchematicWire("cd1", 1, "dt1", 0, WireStyle.PIPE_REFRIG_HP, label = "Liquide HP", waypoints = listOf(0.742f to 0.22f, 0.742f to 0.50f), drawArrowEnd = true),
                // dt1.pin1.x = 0.80 + 1.05*0.05574 = 0.8585 -> ev1.pin1.y = 0.78
                SchematicWire("dt1", 1, "ev1", 1, WireStyle.PIPE_REFRIG_LP, label = "Mélange BP", waypoints = listOf(0.859f to 0.78f), drawArrowEnd = true),
                // ev1.pin0.y = 0.78 -> cp1.pin0.x = 0.22 - 1.15*0.05574 = 0.1559
                SchematicWire("ev1", 0, "cp1", 0, WireStyle.PIPE_REFRIG_LP, label = "Vapeur BP", waypoints = listOf(0.11f to 0.78f, 0.11f to 0.50f), drawArrowEnd = true)
            ),
            annotations = listOf(
                SchematicAnnotation("REJET DE CHALEUR (EXTÉRIEUR) · HP", 0.52f, 0.08f, AnnotationStyle.HEADER),
                SchematicAnnotation("ABSORPTION DE CHALEUR (LOCAL) · BP", 0.52f, 0.92f, AnnotationStyle.FLOW_LABEL),
                SchematicAnnotation("Sens de circulation du fluide →", 0.52f, 0.50f, AnnotationStyle.ZONE)
            ),
            legend = listOf(
                entry("CP1", TechnicalSymbolId.COMPRESSOR),
                entry("CD1", TechnicalSymbolId.CONDENSER),
                entry("DT1", TechnicalSymbolId.EXPANSION_VALVE),
                entry("EV1", TechnicalSymbolId.EVAPORATOR)
            ),
            operationSummary = "Le fluide frigorigène décrit un cycle fermé entre haute pression (HP, orange) et basse pression (BP, émeraude). La chaleur captée dans le local à l'évaporateur EV1 est rejetée à l'extérieur au condenseur CD1.",
            stepByStep = listOf(
                "Compression (EV1 → CP1 → CD1) : le compresseur aspire la vapeur BP froide et la refoule en vapeur HP chaude.",
                "Condensation (CD1) : la vapeur HP cède sa chaleur à l'extérieur et devient liquide HP.",
                "Détente (DT1) : le détendeur abaisse brusquement pression et température (mélange liquide + vapeur BP).",
                "Évaporation (EV1) : le fluide BP absorbe la chaleur ambiante du local et se vaporise complètement.",
                "La vapeur BP retourne au compresseur CP1 pour recommencer le cycle."
            ),
            safetyNote = "Fluides frigorigènes sous pression : récupération obligatoire, lunettes et gants anti-brûlure cryogénique (EN 378).",
            keywords = listOf("froid", "climatisation", "cycle frigorifique", "compresseur", "condenseur", "detendeur", "evaporateur", "hp", "bp", "fluide")
        )
    )

    fun schematicsForType(type: SchematicType): List<TechnicalSchematicSpec> =
        schematics.filter { it.type == type }

    fun schematicForDomain(domain: VocationalDomain): TechnicalSchematicSpec = when (domain) {
        VocationalDomain.ARCHITECTURE_DESSIN,
        VocationalDomain.GENIE_CIVIL -> schematics.first { it.id == "arch_studio_plan" }
        VocationalDomain.ELECTROTECHNIQUE -> schematics.first { it.id == "power_control_motor_3ph" }
        VocationalDomain.AUTOMATISME_ROBOTIQUE -> schematics.first { it.id == "elec_developed_relay" }
        VocationalDomain.ELECTRONIQUE -> schematics.first { it.id == "elec_opamp_led_stage" }
        VocationalDomain.MECANIQUE_AUTO,
        VocationalDomain.MAINTENANCE_INDUSTRIELLE,
        VocationalDomain.PLOMBERIE_SANITAIRE -> schematics.first { it.id == "mech_hydraulic_pump" }
        VocationalDomain.FROID_CLIMATISATION -> schematics.first { it.id == "hvac_refrigeration_cycle" }
        else -> schematics.first { it.id == "elec_archi_lighting" }
    }

    /**
     * Deterministic offline recognizer: identifies exact standardized symbols referenced
     * in a French technical query or description (never invents non-standard symbols).
     */
    fun recognizeSymbols(query: String): List<TechnicalSymbolSpec> {
        val norm = normalizeSearchText(query)
        if (norm.isBlank()) return emptyList()
        return symbols
            .mapNotNull { spec ->
                val nameNorm = normalizeSearchText(spec.name)
                val prefixNorm = normalizeSearchText(spec.designatorPrefix)
                var score = 0
                if (nameNorm in norm) score += 10
                spec.keywords.forEach { kw ->
                    val kwNorm = normalizeSearchText(kw)
                    if (kwNorm.length >= 2 && Regex("\\b${Regex.escape(kwNorm)}").containsMatchIn(norm)) {
                        score += if (kwNorm.contains(' ')) 6 else 4
                    }
                }
                if (prefixNorm.length >= 2 && Regex("\\b${Regex.escape(prefixNorm)}\\d*\\b").containsMatchIn(norm)) {
                    score += 2
                }
                if (score > 0) spec to score else null
            }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /**
     * Finds the closest standardized complete schematic for a technical prompt.
     */
    fun findBestSchematic(query: String): TechnicalSchematicSpec? {
        val norm = normalizeSearchText(query)
        if (norm.isBlank()) return null
        val matchedSymbolIds = recognizeSymbols(query).map { it.id }.toSet()
        return schematics
            .mapNotNull { spec ->
                var score = 0
                if (normalizeSearchText(spec.type.label) in norm) score += 12
                spec.keywords.forEach { kw ->
                    val kwNorm = normalizeSearchText(kw)
                    if (kwNorm in norm) score += 5
                }
                score += spec.nodes.count { it.symbolId in matchedSymbolIds } * 3
                if (score > 0) spec to score else null
            }
            .maxByOrNull { it.second }
            ?.first
    }
}

package com.example.model

/**
 * Standardized engineering & architectural symbol families supported by YA FATOU AI's
 * offline vector drafting engine.
 */
enum class SymbolFamily(
    val label: String,
    val shortLabel: String,
    val primaryStandard: String
) {
    ELECTROTECHNIQUE(
        label = "Électrotechnique",
        shortLabel = "Électrotech.",
        primaryStandard = "IEC 60617 / NF C 15-100"
    ),
    ELECTRONIQUE(
        label = "Électronique",
        shortLabel = "Électronique",
        primaryStandard = "IEC 60617"
    ),
    ARCHITECTURE(
        label = "Architecture et bâtiment",
        shortLabel = "Architecture",
        primaryStandard = "ISO 7519 / ISO 128"
    ),
    MECANIQUE(
        label = "Mécanique",
        shortLabel = "Mécanique",
        primaryStandard = "ISO 128 / ISO 2203"
    ),
    PLOMBERIE(
        label = "Plomberie",
        shortLabel = "Plomberie",
        primaryStandard = "ISO 1219 / NF EN 806"
    ),
    FROID_CLIMATISATION(
        label = "Froid et climatisation",
        shortLabel = "Froid & Clim",
        primaryStandard = "ISO 14617 / ISO 1219 / EN 378"
    )
}

/**
 * All 7 standardized technical diagram categories required in YA FATOU AI.
 */
enum class SchematicType(
    val label: String,
    val shortLabel: String,
    val standardRef: String
) {
    ARCHITECTURAL(
        label = "Schéma architectural",
        shortLabel = "Architectural",
        standardRef = "ISO 7519 / ISO 128"
    ),
    ARCHITECTURAL_ELEC(
        label = "Schéma électrotechnique architectural",
        shortLabel = "Élec. archi.",
        standardRef = "NF C 15-100 / IEC 60617"
    ),
    DEVELOPED_ELEC(
        label = "Schéma électrique développé",
        shortLabel = "Développé",
        standardRef = "IEC 60617 / IEC 61082"
    ),
    POWER_AND_CONTROL(
        label = "Schéma de puissance et de commande",
        shortLabel = "Puiss./Cmd.",
        standardRef = "IEC 60617 / IEC 60947"
    ),
    ELECTRONIC(
        label = "Schéma électronique",
        shortLabel = "Électronique",
        standardRef = "IEC 60617"
    ),
    MECHANICAL_HYDRAULIC(
        label = "Schéma mécanique et hydraulique",
        shortLabel = "Méc./Hydraul.",
        standardRef = "ISO 128 / ISO 1219"
    ),
    DETAILED_PLAN(
        label = "Plan technique détaillé et annoté",
        shortLabel = "Plan annoté",
        standardRef = "ISO 14617 / EN 378"
    )
}

/**
 * Normalized connection pin offset relative to a symbol's center (in units of half-size `r`).
 */
data class SymbolPin(
    val name: String,
    val dx: Float,
    val dy: Float
)

/**
 * Exact catalog of 37 standardized technical symbols across the 6 families.
 */
enum class TechnicalSymbolId {
    // Électrotechnique (11)
    LAMP,
    SWITCH_SPST,
    SWITCH_TWO_WAY,
    SOCKET_OUTLET,
    CIRCUIT_BREAKER,
    CONTACTOR_COIL,
    THERMAL_RELAY,
    MOTOR_3PH,
    TRANSFORMER,
    FUSE,
    EARTH_GROUND,

    // Électronique (6)
    RESISTOR,
    CAPACITOR,
    DIODE,
    LED,
    NPN_TRANSISTOR,
    IC_OPAMP,

    // Architecture et bâtiment (6)
    WALL_SECTION,
    DOOR_SWING,
    WINDOW_PLAN,
    STAIRCASE,
    DIMENSION_LINE,
    SANITARY_FIXTURE,

    // Mécanique (5)
    GEAR_SPUR,
    BEARING,
    SHAFT,
    SPRING_COIL,
    BOLT_FASTENER,

    // Plomberie (5)
    PIPE_LINE,
    VALVE_GATE,
    FAUCET_TAP,
    PUMP_CENTRIFUGAL,
    ELBOW_FITTING,

    // Froid et climatisation (4)
    COMPRESSOR,
    EVAPORATOR,
    CONDENSER,
    EXPANSION_VALVE
}

data class TechnicalSymbolSpec(
    val id: TechnicalSymbolId,
    val family: SymbolFamily,
    val standardRef: String,
    val designatorPrefix: String,
    val name: String,
    val meaning: String,
    val role: String,
    val keywords: List<String>,
    val pins: List<SymbolPin>
)

enum class WireStyle {
    POWER_LINE,
    CONTROL_LINE,
    NEUTRAL_LINE,
    PE_LINE,
    SIGNAL_LINE,
    PIPE_COLD,
    PIPE_HOT,
    PIPE_REFRIG_HP,
    PIPE_REFRIG_LP,
    MECHANICAL_AXIS,
    DIMENSION
}

data class SchematicNode(
    val instanceId: String,
    val symbolId: TechnicalSymbolId,
    val designator: String,
    val label: String,
    val x: Float,
    val y: Float,
    val scale: Float = 1f,
    val rotationDeg: Float = 0f
)

data class SchematicWire(
    val fromNodeId: String,
    val fromPinIndex: Int,
    val toNodeId: String,
    val toPinIndex: Int,
    val style: WireStyle,
    val label: String = "",
    val waypoints: List<Pair<Float, Float>> = emptyList(),
    val drawArrowEnd: Boolean = false,
    val junctionStart: Boolean = false,
    val junctionEnd: Boolean = false
)

enum class AnnotationStyle {
    HEADER,
    DIMENSION,
    ZONE,
    FLOW_LABEL
}

data class SchematicAnnotation(
    val text: String,
    val x: Float,
    val y: Float,
    val style: AnnotationStyle = AnnotationStyle.ZONE
)

data class SchematicComponentEntry(
    val designator: String,
    val symbolId: TechnicalSymbolId,
    val name: String,
    val meaning: String,
    val role: String
)

data class TechnicalSchematicSpec(
    val id: String,
    val type: SchematicType,
    val title: String,
    val standardRef: String,
    val subtitle: String,
    val nodes: List<SchematicNode>,
    val wires: List<SchematicWire>,
    val annotations: List<SchematicAnnotation>,
    val legend: List<SchematicComponentEntry>,
    val operationSummary: String,
    val stepByStep: List<String>,
    val safetyNote: String? = null,
    val keywords: List<String> = emptyList()
)

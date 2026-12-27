package com.example

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import com.example.data.TechnicalSymbolCatalog
import com.example.data.VocationalPromptBuilder
import com.example.model.AiStreamState
import com.example.model.SchematicType
import com.example.model.SymbolFamily
import com.example.model.SymbolPin
import com.example.model.TechnicalSymbolId
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import com.example.ui.components.computeRotatedPin
import com.example.ui.screens.VocationalTrainingScreen
import com.example.ui.theme.YaFatouAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class TechnicalDrawingEngineTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun allSixFamiliesAndAllThirtySevenStandardSymbolsAreValid() {
        assertEquals(37, TechnicalSymbolId.entries.size)
        assertEquals(37, TechnicalSymbolCatalog.symbols.size)

        val ids = TechnicalSymbolCatalog.symbols.map { it.id }.toSet()
        assertEquals(TechnicalSymbolId.entries.toSet(), ids)

        SymbolFamily.entries.forEach { family ->
            val familySymbols = TechnicalSymbolCatalog.symbolsForFamily(family)
            assertTrue("Family $family must be populated", familySymbols.isNotEmpty())
        }

        TechnicalSymbolCatalog.symbols.forEach { spec ->
            assertTrue("Missing standardRef on ${spec.id}", spec.standardRef.isNotBlank())
            assertTrue("Missing designatorPrefix on ${spec.id}", spec.designatorPrefix.isNotBlank())
            assertTrue("Missing name on ${spec.id}", spec.name.isNotBlank())
            assertTrue("Missing meaning on ${spec.id}", spec.meaning.isNotBlank())
            assertTrue("Missing role on ${spec.id}", spec.role.isNotBlank())
            assertTrue("Missing keywords on ${spec.id}", spec.keywords.isNotEmpty())
            assertTrue("Missing pins on ${spec.id}", spec.pins.isNotEmpty())
        }
    }

    @Test
    fun allSevenSchematicTypesHaveValidWiresAndCompletePedagogy() {
        assertEquals(7, SchematicType.entries.size)
        assertEquals(7, TechnicalSymbolCatalog.schematics.size)

        SchematicType.entries.forEach { type ->
            val list = TechnicalSymbolCatalog.schematicsForType(type)
            assertTrue("Missing schematic for type $type", list.isNotEmpty())
        }

        TechnicalSymbolCatalog.schematics.forEach { schematic ->
            assertTrue("Missing title on ${schematic.id}", schematic.title.isNotBlank())
            assertTrue("Missing standardRef on ${schematic.id}", schematic.standardRef.isNotBlank())
            assertTrue("Missing operationSummary on ${schematic.id}", schematic.operationSummary.isNotBlank())
            assertTrue("Missing legend on ${schematic.id}", schematic.legend.isNotEmpty())
            assertTrue("Need >= 3 stepByStep on ${schematic.id}", schematic.stepByStep.size >= 3)

            val nodeMap = schematic.nodes.associateBy { it.instanceId }
            assertEquals("Duplicate node instanceIds in ${schematic.id}", schematic.nodes.size, nodeMap.size)

            schematic.nodes.forEach { node ->
                assertTrue("Node x out of [0,1] in ${schematic.id}:${node.instanceId}", node.x in 0f..1f)
                assertTrue("Node y out of [0,1] in ${schematic.id}:${node.instanceId}", node.y in 0f..1f)
            }

            schematic.wires.forEachIndexed { idx, wire ->
                val fromNode = nodeMap[wire.fromNodeId]
                val toNode = nodeMap[wire.toNodeId]
                assertNotNull("Wire #$idx invalid fromNodeId=${wire.fromNodeId} in ${schematic.id}", fromNode)
                assertNotNull("Wire #$idx invalid toNodeId=${wire.toNodeId} in ${schematic.id}", toNode)

                val fromPins = TechnicalSymbolCatalog.getSymbol(fromNode!!.symbolId).pins
                val toPins = TechnicalSymbolCatalog.getSymbol(toNode!!.symbolId).pins
                assertTrue(
                    "Wire #$idx fromPinIndex=${wire.fromPinIndex} out of bounds for ${fromNode.symbolId} in ${schematic.id}",
                    wire.fromPinIndex in fromPins.indices
                )
                assertTrue(
                    "Wire #$idx toPinIndex=${wire.toPinIndex} out of bounds for ${toNode.symbolId} in ${schematic.id}",
                    wire.toPinIndex in toPins.indices
                )
            }
        }
    }

    @Test
    fun offlineRecognitionCoversAllSixFamiliesAndRefusesInvention() {
        val queries = listOf(
            "disjoncteur contacteur moteur triphase" to SymbolFamily.ELECTROTECHNIQUE,
            "resistance condensateur diode led transistor" to SymbolFamily.ELECTRONIQUE,
            "mur porte fenetre escalier cotation" to SymbolFamily.ARCHITECTURE,
            "engrenage roulement arbre ressort vis" to SymbolFamily.MECANIQUE,
            "canalisation vanne robinet pompe coude" to SymbolFamily.PLOMBERIE,
            "compresseur condenseur detendeur evaporateur" to SymbolFamily.FROID_CLIMATISATION
        )
        queries.forEach { (query, expectedFamily) ->
            val results = TechnicalSymbolCatalog.recognizeSymbols(query)
            assertTrue("Expected matches for '$query'", results.isNotEmpty())
            assertTrue(
                "Expected family $expectedFamily in results for '$query'",
                results.any { it.family == expectedFamily }
            )
            val best = TechnicalSymbolCatalog.findBestSchematic(query)
            assertNotNull("Expected matching schematic for '$query'", best)
        }

        // Accented French query matches identically
        val accented = TechnicalSymbolCatalog.recognizeSymbols("résistance évaporateur fenêtre")
        assertTrue(accented.any { it.id == TechnicalSymbolId.RESISTOR })
        assertTrue(accented.any { it.id == TechnicalSymbolId.EVAPORATOR })
        assertTrue(accented.any { it.id == TechnicalSymbolId.WINDOW_PLAN })

        // Unknown nonsense string produces empty list (never invents symbols)
        assertTrue(TechnicalSymbolCatalog.recognizeSymbols("zzzzqwertyxyz12345").isEmpty())
    }

    @Test
    fun computeRotatedPinMatchesExactTrigonometry() {
        val pin = SymbolPin("TOP", 0f, -1f)
        val p0 = computeRotatedPin(100f, 100f, 20f, pin, 0f)
        assertEquals(100f, p0.x, 0.01f)
        assertEquals(80f, p0.y, 0.01f)

        val p90 = computeRotatedPin(100f, 100f, 20f, pin, 90f)
        assertEquals(120f, p90.x, 0.01f)
        assertEquals(100f, p90.y, 0.01f)

        val p180 = computeRotatedPin(100f, 100f, 20f, pin, 180f)
        assertEquals(100f, p180.x, 0.01f)
        assertEquals(120f, p180.y, 0.01f)

        val p270 = computeRotatedPin(100f, 100f, 20f, pin, 270f)
        assertEquals(80f, p270.x, 0.01f)
        assertEquals(100f, p270.y, 0.01f)
    }

    @Test
    fun vocationalPromptBuilderInjectsStandardizedReferencesForSchemaTechnique() {
        val prompt = VocationalPromptBuilder.buildPrompt(
            domain = VocationalDomain.ELECTROTECHNIQUE,
            level = VocationalLevel.BT,
            activity = VocationalActivity.SCHEMA_TECHNIQUE,
            framework = VocationalFramework.SENEGAL,
            topic = "Démarrage direct moteur triphasé avec disjoncteur et contacteur",
            language = "Français"
        )
        assertTrue(prompt.contains("IEC 60617"))
        assertTrue(prompt.contains("SANS JAMAIS en inventer"))
        assertTrue(prompt.contains("Signification graphique"))
        assertTrue(prompt.contains("Explication pédagogique étape par étape"))
        assertTrue(prompt.contains("Consignes de sécurité et EPI"))
    }

    @Test
    fun schematicsTabRendersVectorViewerCatalogAndLiveRecognition() {
        var requestedTopic: String? = null
        var savedFavoriteTitle: String? = null

        composeTestRule.setContent {
            YaFatouAiTheme {
                VocationalTrainingScreen(
                    vocationalState = AiStreamState.Idle,
                    progress = VocationalProgressSnapshot(),
                    isSpeaking = false,
                    onRunTraining = { _, _, _, _, t -> requestedTopic = t },
                    onToggleCompleted = { _, _, _ -> },
                    onResetProgress = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { title, _, _ -> savedFavoriteTitle = title },
                    onBack = {}
                )
            }
        }

        // Open new Schémas tab and verify visual gallery toggle + live thumbnail selection
        composeTestRule.onNodeWithTag("tab_pro_schematics").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("tech_gallery_toggle").assertIsDisplayed().performClick()
        composeTestRule.onNodeWithTag("tech_gallery_card_electronic").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("tech_schematic_title").assertTextContains("ampli-op", substring = true)
        composeTestRule.onNodeWithTag("technical_schematic_canvas").assertIsDisplayed()

        // Zoom controls respect >= 48.dp touch target and work interactively
        composeTestRule.onNodeWithTag("schematic_zoom_in").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        composeTestRule.onNodeWithText("125%").assertIsDisplayed()
        composeTestRule.onNodeWithTag("schematic_zoom_reset").performClick()
        composeTestRule.onNodeWithText("100%").assertIsDisplayed()

        // Switch schematic type to Refrigeration Detailed Plan
        composeTestRule.onNodeWithTag("tech_type_detailed_plan").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("tech_schematic_title").assertTextContains("Cycle frigorifique", substring = true)

        // Save favorite from schematic viewer
        composeTestRule.onNodeWithTag("tech_save_favorite_button").performScrollTo().performClick()
        assertNotNull(savedFavoriteTitle)
        assertTrue(savedFavoriteTitle!!.contains("Cycle frigorifique"))

        // Switch to Symboles (37) catalog and filter by Architecture
        composeTestRule.onNodeWithTag("tech_subview_symbols").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tech_family_architecture").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("tech_symbol_card_door_swing").performScrollTo().performClick()
        composeTestRule.onNodeWithTag("tech_symbol_detail_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tech_symbol_dialog_close").performClick()

        // Switch to Reconnaître and verify live offline recognition
        composeTestRule.onNodeWithTag("tech_subview_recognize").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tech_recognize_input").performScrollTo().performTextInput("pompe vanne robinet")
        composeTestRule.onNodeWithTag("tech_recognize_count").assertIsDisplayed()
        composeTestRule.onNodeWithTag("tech_open_matched_schematic").assertIsDisplayed().performClick()

        // Returned to schematic viewer and trigger AI deep explanation
        composeTestRule.onNodeWithTag("tech_ask_ai_button").performScrollTo().performClick()
        assertNotNull(requestedTopic)
        assertTrue(requestedTopic!!.contains("ISO"))
    }
}

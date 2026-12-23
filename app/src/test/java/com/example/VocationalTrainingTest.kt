package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.example.data.VocationalPromptBuilder
import com.example.model.AiSpace
import com.example.model.AiStreamState
import com.example.model.VocationalActivity
import com.example.model.VocationalDomain
import com.example.model.VocationalFramework
import com.example.model.VocationalLevel
import com.example.model.VocationalProgressSnapshot
import com.example.ui.screens.ToolsHubScreen
import com.example.ui.screens.VocationalTrainingScreen
import com.example.ui.theme.YaFatouAiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xhdpi")
class VocationalTrainingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun levelsFollowExactOfficialOrderIncludingBt() {
        val expectedLabels = listOf(
            "Initiation",
            "CAP",
            "BEP",
            "BT",
            "Bac professionnel",
            "BTS",
            "Licence professionnelle",
            "Master"
        )
        assertEquals(expectedLabels, VocationalLevel.orderedLevels.map { it.label })
        assertEquals("Brevet de Technicien", VocationalLevel.BT.fullTitle)
    }

    @Test
    fun domainsAndBtSpecialtiesAndActivitiesMatchFullSpecification() {
        assertEquals(20, VocationalDomain.entries.size)
        assertEquals(10, VocationalDomain.btSpecialties.size)
        val expectedBtDomains = setOf(
            VocationalDomain.ELECTRONIQUE,
            VocationalDomain.ELECTROTECHNIQUE,
            VocationalDomain.INFORMATIQUE_IA,
            VocationalDomain.AUTOMATISME_ROBOTIQUE,
            VocationalDomain.MECANIQUE_AUTO,
            VocationalDomain.GENIE_CIVIL,
            VocationalDomain.MAINTENANCE_INDUSTRIELLE,
            VocationalDomain.RESEAUX_TELECOM,
            VocationalDomain.FROID_CLIMATISATION,
            VocationalDomain.COMPTABILITE_GESTION
        )
        assertEquals(expectedBtDomains, VocationalDomain.btSpecialties.toSet())
        assertEquals(expectedBtDomains, VocationalDomain.domainsForLevel(VocationalLevel.BT).toSet())
        assertEquals(20, VocationalDomain.domainsForLevel(VocationalLevel.BTS).size)
        assertEquals(20, VocationalDomain.domainsForLevel(VocationalLevel.CAP).size)

        assertEquals(11, VocationalActivity.entries.size)
        assertEquals(7, VocationalActivity.btCoreActivities.size)
        assertEquals(
            setOf(
                VocationalActivity.COURS,
                VocationalActivity.EXERCICES_CORRIGES,
                VocationalActivity.TP_SIMULATION,
                VocationalActivity.SCHEMA_TECHNIQUE,
                VocationalActivity.EXAMEN_BLANC,
                VocationalActivity.PREPARATION_EXAMEN,
                VocationalActivity.PROJET_PRO
            ),
            VocationalActivity.btCoreActivities.toSet()
        )
    }

    @Test
    fun promptBuilderEnforcesBtGuidanceSafetyDiagramsAndNonFabrication() {
        val btElecLab = VocationalPromptBuilder.buildPrompt(
            domain = VocationalDomain.ELECTROTECHNIQUE,
            level = VocationalLevel.BT,
            activity = VocationalActivity.TP_SIMULATION,
            framework = VocationalFramework.SENEGAL,
            topic = "Démarrage étoile-triangle",
            language = "Français"
        )
        assertTrue(btElecLab.contains("Brevet de Technicien"))
        assertTrue(btElecLab.contains("Consignes de sécurité et EPI"))
        assertTrue(btElecLab.contains("professionnel qualifié"))
        assertTrue(btElecLab.contains("N'invente JAMAIS"))
        assertTrue(btElecLab.contains("Sénégal"))

        val diagramPrompt = VocationalPromptBuilder.buildPrompt(
            domain = VocationalDomain.FIBRE_OPTIQUE,
            level = VocationalLevel.BTS,
            activity = VocationalActivity.SCHEMA_TECHNIQUE,
            framework = VocationalFramework.INTERNATIONAL,
            topic = "Architecture FTTH",
            language = "Français"
        )
        assertTrue(diagramPrompt.contains("```text"))
        assertTrue(diagramPrompt.contains("Consignes de sécurité et EPI"))
        assertTrue(diagramPrompt.contains("N'invente JAMAIS"))
        assertTrue(diagramPrompt.contains("internationales"))

        val accountingCourse = VocationalPromptBuilder.buildPrompt(
            domain = VocationalDomain.COMPTABILITE_GESTION,
            level = VocationalLevel.BT,
            activity = VocationalActivity.COURS,
            framework = VocationalFramework.SENEGAL,
            topic = "Bilan comptable",
            language = "Français"
        )
        assertFalse(accountingCourse.contains("CONSIGNES DE SÉCURITÉ OBLIGATOIRES"))
        assertTrue(accountingCourse.contains("N'invente JAMAIS"))
    }

    @Test
    fun progressSnapshotCountsLevelsDomainsAndKeysAccurately() {
        val keys = setOf(
            VocationalProgressSnapshot.progressKey(
                VocationalDomain.ELECTRONIQUE,
                VocationalLevel.BT,
                VocationalActivity.COURS
            ),
            VocationalProgressSnapshot.progressKey(
                VocationalDomain.ELECTRONIQUE,
                VocationalLevel.BT,
                VocationalActivity.EXERCICES_CORRIGES
            ),
            VocationalProgressSnapshot.progressKey(
                VocationalDomain.COMPTABILITE_GESTION,
                VocationalLevel.BTS,
                VocationalActivity.EXAMEN_BLANC
            )
        )
        val snapshot = VocationalProgressSnapshot(completedKeys = keys)
        assertEquals(3, snapshot.totalCompleted)
        assertTrue(snapshot.isCompleted(VocationalDomain.ELECTRONIQUE, VocationalLevel.BT, VocationalActivity.COURS))
        assertFalse(snapshot.isCompleted(VocationalDomain.ELECTRONIQUE, VocationalLevel.BT, VocationalActivity.PROJET_PRO))
        assertEquals(2, snapshot.completedCountFor(VocationalDomain.ELECTRONIQUE, VocationalLevel.BT))
        assertEquals(2, snapshot.completedCountForLevel(VocationalLevel.BT))
        assertEquals(1, snapshot.completedCountForLevel(VocationalLevel.BTS))
        assertEquals(2, snapshot.completedCountForDomain(VocationalDomain.ELECTRONIQUE))
        assertEquals(1, snapshot.completedCountForDomain(VocationalDomain.COMPTABILITE_GESTION))
    }

    @Test
    fun vocationalScreenDefaultsToBtScopesSpecialtiesAndShowsSafetyBannerConditionally() {
        var capturedArgs: List<Any>? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                VocationalTrainingScreen(
                    vocationalState = AiStreamState.Idle,
                    progress = VocationalProgressSnapshot(),
                    isSpeaking = false,
                    onRunTraining = { domain, level, activity, framework, topic ->
                        capturedArgs = listOf(domain, level, activity, framework, topic)
                    },
                    onToggleCompleted = { _, _, _ -> },
                    onResetProgress = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        // BT is selected by default
        composeTestRule.onNodeWithTag("pro_level_bt").assertIsSelected()

        // All 8 ordered level chips exist
        VocationalLevel.orderedLevels.forEach { lvl ->
            composeTestRule.onNodeWithTag("pro_level_${lvl.name.lowercase()}").assertExists()
        }

        // BT shows the 10 BT specialties and hides non-BT domains like Fibre optique
        composeTestRule.onNodeWithTag("pro_domain_electronique").assertExists()
        composeTestRule.onNodeWithTag("pro_domain_comptabilite_gestion").assertExists()
        composeTestRule.onNodeWithTag("pro_domain_fibre_optique").assertDoesNotExist()

        // Electronique requires safety warning
        composeTestRule.onNodeWithTag("pro_safety_banner").assertExists()

        // Switching to Comptabilité & gestion + Cours hides the safety banner
        composeTestRule.onNodeWithTag("pro_domain_comptabilite_gestion").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_domain_comptabilite_gestion").assertIsSelected()
        composeTestRule.onNodeWithTag("pro_safety_banner").assertDoesNotExist()

        // Selecting TP & simulation forces the safety banner even for Comptabilité
        composeTestRule.onNodeWithTag("pro_activity_tp_simulation").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_activity_tp_simulation").assertIsSelected()
        composeTestRule.onNodeWithTag("pro_safety_banner").assertExists()

        // Enter topic and submit
        composeTestRule.onNodeWithTag("pro_topic_input").performScrollTo().performTextInput("Bilan fonctionnel")
        composeTestRule.onNodeWithTag("pro_submit_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(
            listOf(
                VocationalDomain.COMPTABILITE_GESTION,
                VocationalLevel.BT,
                VocationalActivity.TP_SIMULATION,
                VocationalFramework.SENEGAL,
                "Bilan fonctionnel"
            ),
            capturedArgs
        )

        // Switching to BTS reveals Fibre optique (all 20 domains available)
        composeTestRule.onNodeWithTag("pro_level_bts").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("pro_domain_fibre_optique").assertExists()

        // Banner is actually displayed when scrolled to
        composeTestRule.onNodeWithTag("pro_safety_banner").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun vocationalProgressTabShowsFullRoadmapAndCompletedCounts() {
        val snapshot = VocationalProgressSnapshot(
            completedKeys = setOf(
                VocationalProgressSnapshot.progressKey(
                    VocationalDomain.ELECTRONIQUE,
                    VocationalLevel.BT,
                    VocationalActivity.COURS
                )
            ),
            lastDomainName = VocationalDomain.ELECTRONIQUE.name,
            lastLevelName = VocationalLevel.BT.name
        )
        composeTestRule.setContent {
            YaFatouAiTheme {
                VocationalTrainingScreen(
                    vocationalState = AiStreamState.Idle,
                    progress = snapshot,
                    isSpeaking = false,
                    onRunTraining = { _, _, _, _, _ -> },
                    onToggleCompleted = { _, _, _ -> },
                    onResetProgress = {},
                    onSpeak = {},
                    onStopSpeak = {},
                    onSaveFavorite = { _, _, _ -> },
                    onBack = {}
                )
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithTag("tab_pro_progress").performClick()
        composeTestRule.waitForIdle()

        composeTestRule
            .onNodeWithText("Initiation → CAP → BEP → BT → Bac professionnel → BTS → Licence professionnelle → Master")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onNodeWithTag("pro_progress_level_bt").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("pro_progress_total_label").assertExists()
        composeTestRule.onNodeWithTag("pro_reset_progress_button").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun toolsHubExposesFormationProfessionnelleCard() {
        var selected: AiSpace? = null
        composeTestRule.setContent {
            YaFatouAiTheme {
                ToolsHubScreen(
                    isWideScreen = false,
                    onSelectTool = { selected = it }
                )
            }
        }
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("tool_card_pro_training").assertIsDisplayed().performClick()
        assertEquals(AiSpace.PRO_TRAINING, selected)
    }
}

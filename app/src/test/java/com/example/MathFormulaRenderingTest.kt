package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import com.example.ui.components.FormattedAiText
import com.example.ui.components.MathFormulaParser
import com.example.ui.components.MathNode
import com.example.ui.components.MathTypographyFormatter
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
@Config(sdk = [36])
class MathFormulaRenderingTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun deltaWordAndLatexConvertToGreekDeltaWithoutCorruptingProseWords() {
        val formatted = MathTypographyFormatter.formatMathText(
            "Calculons Delta = b^2 - 4ac, puis \\Delta = 9 et delta > 0. Le deltaplane et le delta-plane restent intacts."
        )
        assertTrue(formatted.contains("Δ = b² − 4ac"))
        assertTrue(formatted.contains("Δ = 9"))
        assertTrue(formatted.contains("Δ > 0"))
        assertFalse(Regex("\\b[Dd]elta\\b").containsMatchIn(formatted.replace("deltaplane", "").replace("delta-plane", "")))
        assertTrue(formatted.contains("deltaplane"))
        assertTrue(formatted.contains("delta-plane"))
    }

    @Test
    fun operatorsExponentsAndSubscriptsFormatCorrectly() {
        val formatted = MathTypographyFormatter.formatMathText(
            "x_1 = (-b - \\sqrt{\\Delta}) / (2 * a), x^2 + b^2 = 5^2, 6 \\div 2 = 3, 4 \\times 2 = 8"
        )
        assertTrue("Expected quadratic fragment in: $formatted", formatted.contains("x₁ = (−b − √Δ) / (2a)"))
        assertTrue("Expected powers in: $formatted", formatted.contains("x² + b² = 5²"))
        assertTrue("Expected division in: $formatted", formatted.contains("6 ÷ 2 = 3"))
        assertTrue("Expected multiplication in: $formatted", formatted.contains("4 × 2 = 8"))
    }

    @Test
    fun parserBuildsVerticalFractionAndSqrtAstForQuadraticFormula() {
        val ast = MathFormulaParser.parse("x_1 = \\frac{-b - \\sqrt{\\Delta}}{2a}")
        assertTrue(ast is MathNode.Row)
        val nodes = (ast as MathNode.Row).children
        val fraction = nodes.filterIsInstance<MathNode.Fraction>().single()

        val numeratorText = MathFormulaParser.nodeToPlainText(fraction.numerator)
        assertTrue(numeratorText.contains("−b"))
        assertTrue(numeratorText.contains("√(Δ)"))
        assertEquals("2a", MathFormulaParser.nodeToPlainText(fraction.denominator))

        // Verify Sqrt AST node exists inside numerator
        val numChildren = (fraction.numerator as MathNode.Row).children
        assertTrue(numChildren.any { it is MathNode.Sqrt })
    }

    @Test
    fun parserHandlesNestedFractionsSlashFractionsScriptsAndWordRoots() {
        val nested = MathFormulaParser.parse("\\dfrac{a + \\frac{1}{b}}{c}")
        val outerFrac = nested as MathNode.Fraction
        val innerNodes = (outerFrac.numerator as MathNode.Row).children
        assertTrue(innerNodes.any { it is MathNode.Fraction })
        assertEquals("c", MathFormulaParser.nodeToPlainText(outerFrac.denominator))

        val slashFrac = MathFormulaParser.parse("x_2 = (-b + √Δ) / (2a)")
        assertTrue((slashFrac as MathNode.Row).children.any { it is MathNode.Fraction })

        val wordRoot = MathFormulaParser.parse("racine(b^2 - 4ac) + sqrt(16)")
        val rootChildren = (wordRoot as MathNode.Row).children
        assertEquals(2, rootChildren.count { it is MathNode.Sqrt })

        val supSub = MathFormulaParser.parse("x^{n+1} + u_{k+1}")
        val scriptChildren = (supSub as MathNode.Row).children
        assertTrue(scriptChildren.any { it is MathNode.Superscript })
        assertTrue(scriptChildren.any { it is MathNode.Subscript })
    }

    @Test
    fun parserAndTriggerIgnoreDatesUrlsAndUnitsAndSurviveIncompleteStreaming() {
        assertFalse(MathFormulaParser.containsRichVisualMath("Rendez-vous le 29/12/2026 à 14h"))
        assertFalse(MathFormulaParser.containsRichVisualMath("Voir https://exemple.com/cours"))
        assertFalse(MathFormulaParser.containsRichVisualMath("Vitesse moyenne : 90 km/h"))

        // Streaming incomplete LaTeX must never crash
        val incomplete = MathFormulaParser.parse("x = \\frac{-b - \\sqrt{\\Delta")
        val plain = MathFormulaParser.nodeToPlainText(incomplete)
        assertTrue(plain.contains("x ="))
        assertTrue(plain.contains("Δ"))
    }

    @Test
    fun formattedAiTextRendersQuadraticResolutionWithDeltaAndFrenchHeadings() {
        val response = """
            Résolvons l'équation :
            2x^2 - 5x + 2 = 0

            Étape 1 : Calcul du discriminant
            Delta = b^2 - 4*a*c = (-5)^2 - 4*2*2 = 25 - 16 = 9

            Étape 2 : Calcul des racines
            ${'$'}${'$'}x_1 = \frac{-b - \sqrt{\Delta}}{2a} = \frac{5 - 3}{4} = \frac{1}{2}${'$'}${'$'}
            ${'$'}${'$'}x_2 = \frac{-b + \sqrt{\Delta}}{2a} = \frac{5 + 3}{4} = 2${'$'}${'$'}

            Résultat final : S = {1/2 ; 2}
        """.trimIndent()

        composeTestRule.setContent {
            YaFatouAiTheme {
                FormattedAiText(text = response)
            }
        }

        composeTestRule.onNodeWithText("Étape 1 : Calcul du discriminant", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Δ = b² − 4 × a × c", substring = true)
            .assertIsDisplayed()
        composeTestRule.onNodeWithText("Résultat final :", substring = true)
            .assertIsDisplayed()

        // Verify TalkBack contentDescription on the visual formula card contains Δ and vertical fraction semantics
        val deltaAccessibleNodes = composeTestRule
            .onAllNodesWithContentDescription("Δ", substring = true)
            .fetchSemanticsNodes()
        assertTrue("Expected at least one visual formula node exposing Δ in contentDescription", deltaAccessibleNodes.isNotEmpty())
    }
}

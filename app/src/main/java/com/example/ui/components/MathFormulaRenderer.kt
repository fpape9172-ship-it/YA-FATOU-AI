package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.example.ui.theme.LocalYaFatouGlow

/**
 * Typed AST for visual textbook rendering of mathematical expressions inside Jetpack Compose
 * without WebView overhead or external rendering dependencies.
 */
sealed interface MathNode {
    data class Text(val value: String) : MathNode
    data class Row(val children: List<MathNode>) : MathNode
    data class Fraction(val numerator: MathNode, val denominator: MathNode) : MathNode
    data class Sqrt(val radicand: MathNode) : MathNode
    data class Superscript(val base: MathNode, val exponent: MathNode) : MathNode
    data class Subscript(val base: MathNode, val subscript: MathNode) : MathNode
}

/**
 * Parses LaTeX-like and textbook algebraic expressions into a [MathNode] AST supporting:
 * - True Greek Δ (never raw "Delta" in equations)
 * - Nested vertical fractions: \frac{a}{b}, \dfrac{a}{b}, \tfrac{a}{b}, (a)/(b), a/b
 * - Square roots with radical bar: \sqrt{expr}, sqrt(expr), racine(expr), √(expr), √Δ, √9
 * - Superscripts: x^2, b^2, x^{n}
 * - Subscripts: x_1, x_2, x_{n+1}
 * - Clean operators: ×, ÷, −, +, ±, =, ≈, ≠, ≤, ≥
 */
object MathFormulaParser {

    private val DISPLAY_FRAC_COMMANDS = listOf("\\dfrac", "\\tfrac", "\\frac")
    private val LATEX_SQRT_COMMAND = "\\sqrt"
    private val INLINE_SLASH_DATE = Regex("^\\d{1,2}/\\d{1,2}/\\d{2,4}$")
    private val NON_MATH_UNIT_SLASH = setOf(
        "km/h", "m/s", "cm/s", "tr/min", "g/l", "mol/l", "kg/m", "j/s", "ko/s", "mo/s",
        "et/ou", "h/j", "d/d"
    )
    private val SIMPLE_FRAC_PATTERN = Regex(
        "^(?:[\\p{L}0-9Δπ√²³₀₁₂₃₄₅₆₇₈₉.,]+)$"
    )

    private val MATH_RICH_TRIGGER = Regex(
        """\\(?:d?t?frac|sqrt|Delta|delta|alpha|beta|gamma|theta|lambda|mu|sigma|omega|times|div|cdot|pm|approx|neq|leq|geq|pi|infty)|""" +
            """\bsqrt\s*\(|\bracine\s*\(|√|""" +
            """\([^()\n]+\)\s*/\s*\([^()\n]+\)|\([^()\n]+\)\s*/\s*[0-9A-Za-zΔπ]+|[0-9A-Za-zΔπ²³√]+\s*/\s*\([^()\n]+\)|""" +
            """\^[0-9A-Za-z{]|_\{"""
    )

    private val SIMPLE_NUMERIC_OR_VAR_FRAC = Regex(
        """(?<![:/A-Za-zÀ-ÿ0-9])([0-9A-Za-zΔπ√²³₀₁₂₃₄₅₆₇₈₉]+)\s*/\s*([0-9A-Za-zΔπ√²³₀₁₂₃₄₅₆₇₈₉]+)(?![:/A-Za-zÀ-ÿ0-9])"""
    )

    fun containsRichVisualMath(text: String): Boolean {
        if (MATH_RICH_TRIGGER.containsMatchIn(text)) return true
        val matches = SIMPLE_NUMERIC_OR_VAR_FRAC.findAll(text)
        for (m in matches) {
            if (isLikelyMathSlashFraction(text, m.range, m.groupValues[1], m.groupValues[2])) {
                return true
            }
        }
        return false
    }

    /**
     * Parses a complete expression string into a normalized [MathNode] AST.
     * Safe for incomplete streaming fragments (unclosed braces/parentheses fall back cleanly).
     */
    fun parse(raw: String): MathNode {
        val normalized = MathTypographyFormatter.normalizeSymbolsPreservingStructure(
            raw.trim()
                .removePrefix("$$")
                .removeSuffix("$$")
                .trim()
        )
        val nodes = parseSequence(normalized, stopChars = emptySet()).nodes
        return when (nodes.size) {
            0 -> MathNode.Text("")
            1 -> nodes.first()
            else -> MathNode.Row(mergeAdjacentText(nodes))
        }
    }

    private data class ParseResult(val nodes: List<MathNode>, val nextIndex: Int)

    private fun parseSequence(
        s: String,
        startIndex: Int = 0,
        stopChars: Set<Char>
    ): ParseResult {
        val out = mutableListOf<MathNode>()
        var i = startIndex

        while (i < s.length) {
            val ch = s[i]
            if (ch in stopChars) break

            // 1. LaTeX fractions: \frac{num}{den}, \dfrac{num}{den}, \tfrac{num}{den}
            val fracCmd = DISPLAY_FRAC_COMMANDS.firstOrNull { s.startsWith(it, i) && !isLetterAfter(s, i + it.length) }
            if (fracCmd != null) {
                var j = skipSpaces(s, i + fracCmd.length)
                if (j < s.length && s[j] == '{') {
                    val numRes = parseBraceGroup(s, j)
                    if (numRes != null) {
                        val k = skipSpaces(s, numRes.second)
                        if (k < s.length && s[k] == '{') {
                            val denRes = parseBraceGroup(s, k)
                            if (denRes != null) {
                                out += MathNode.Fraction(numRes.first, denRes.first)
                                i = denRes.second
                                continue
                            }
                        }
                    }
                }
            }

            // 2. LaTeX square root: \sqrt{...}
            if (s.startsWith(LATEX_SQRT_COMMAND, i) && !isLetterAfter(s, i + LATEX_SQRT_COMMAND.length)) {
                var j = skipSpaces(s, i + LATEX_SQRT_COMMAND.length)
                // Optional [n] root index ignored gracefully or rendered prefix if non-2
                if (j < s.length && s[j] == '{') {
                    val radRes = parseBraceGroup(s, j)
                    if (radRes != null) {
                        out += MathNode.Sqrt(radRes.first)
                        i = radRes.second
                        continue
                    }
                }
            }

            // 3. Word square roots: sqrt(...) or racine(...)
            val wordRootMatch = Regex("^(?i)(?:racine|sqrt)\\s*\\(").find(s.substring(i))
            if (wordRootMatch != null) {
                val parenStart = i + wordRootMatch.value.length - 1
                val parenEnd = findMatchingDelim(s, parenStart, '(', ')')
                if (parenEnd != null) {
                    val innerNode = parseSingleOrRow(s.substring(parenStart + 1, parenEnd))
                    out += MathNode.Sqrt(innerNode)
                    i = parenEnd + 1
                    continue
                }
            }

            // 4. Unicode radical symbol √(...) or √Δ / √9 / √x²
            if (ch == '√') {
                val next = i + 1
                if (next < s.length && s[next] == '(') {
                    val parenEnd = findMatchingDelim(s, next, '(', ')')
                    if (parenEnd != null) {
                        val innerNode = parseSingleOrRow(s.substring(next + 1, parenEnd))
                        out += MathNode.Sqrt(innerNode)
                        i = parenEnd + 1
                        continue
                    }
                } else if (next < s.length && (s[next].isLetterOrDigit() || s[next] in "Δδπ²³")) {
                    var end = next
                    while (end < s.length && (s[end].isLetterOrDigit() || s[end] in "Δδπ²³₀₁₂₃₄₅₆₇₈₉.")) {
                        end++
                    }
                    val token = s.substring(next, end)
                    out += MathNode.Sqrt(MathNode.Text(token))
                    i = end
                    continue
                }
            }

            // 5. Superscript ^2 / ^3 / ^{...} / ^x
            if (ch == '^' && out.isNotEmpty()) {
                val next = i + 1
                if (next < s.length) {
                    val (expNode, afterExp) = readScriptOperand(s, next)
                    if (expNode != null) {
                        val lastText = out.lastOrNull() as? MathNode.Text
                        if (lastText != null && lastText.value.isNotEmpty() && !lastText.value.last().isWhitespace()) {
                            val splitIdx = findLastAtomStart(lastText.value)
                            val expStr = (expNode as? MathNode.Text)?.value
                            val prefix = lastText.value.substring(0, splitIdx)
                            val atom = lastText.value.substring(splitIdx)
                            out.removeAt(out.lastIndex)
                            if (prefix.isNotEmpty()) out += MathNode.Text(prefix)
                            if (expStr == "2") {
                                out += MathNode.Text("${atom}²")
                            } else if (expStr == "3") {
                                out += MathNode.Text("${atom}³")
                            } else {
                                out += MathNode.Superscript(MathNode.Text(atom), expNode)
                            }
                        } else {
                            val base = out.removeAt(out.lastIndex)
                            out += MathNode.Superscript(base, expNode)
                        }
                        i = afterExp
                        continue
                    }
                }
            }

            // 6. Subscript _{...} or _x (single digits are already mapped to ₁, ₂ by normalizer)
            if (ch == '_' && out.isNotEmpty()) {
                val next = i + 1
                if (next < s.length) {
                    val (subNode, afterSub) = readScriptOperand(s, next)
                    if (subNode != null) {
                        val lastText = out.lastOrNull() as? MathNode.Text
                        if (lastText != null && lastText.value.isNotEmpty() && !lastText.value.last().isWhitespace()) {
                            val splitIdx = findLastAtomStart(lastText.value)
                            val prefix = lastText.value.substring(0, splitIdx)
                            val atom = lastText.value.substring(splitIdx)
                            out.removeAt(out.lastIndex)
                            if (prefix.isNotEmpty()) out += MathNode.Text(prefix)
                            out += MathNode.Subscript(MathNode.Text(atom), subNode)
                        } else {
                            val base = out.removeAt(out.lastIndex)
                            out += MathNode.Subscript(base, subNode)
                        }
                        i = afterSub
                        continue
                    }
                }
            }

            // 7. Parenthesized fraction numerator: (num)/(den) or (num)/den
            if (ch == '(') {
                val parenEnd = findMatchingDelim(s, i, '(', ')')
                if (parenEnd != null) {
                    val afterParen = skipSpaces(s, parenEnd + 1)
                    if (afterParen < s.length && s[afterParen] == '/') {
                        val denStart = skipSpaces(s, afterParen + 1)
                        val denPair = readSlashDenominator(s, denStart)
                        if (denPair != null) {
                            val numContent = s.substring(i + 1, parenEnd).trim()
                            out += MathNode.Fraction(
                                numerator = parseSingleOrRow(numContent),
                                denominator = denPair.first
                            )
                            i = denPair.second
                            continue
                        }
                    }
                }
            }

            // 8. Inline slash fraction: a/b, 3/4, Δ/4, √(x²+1)/2, b/(2a)
            if (ch == '/' && !isUrlSlash(s, i)) {
                val prevNode = out.lastOrNull()
                val denStart = skipSpaces(s, i + 1)
                val denPair = readSlashDenominator(s, denStart)
                if (prevNode != null && denPair != null) {
                    val numExtracted = extractSlashNumerator(out, s, i)
                    if (numExtracted != null) {
                        val denPlain = nodeToPlainText(denPair.first)
                        val numPlain = nodeToPlainText(numExtracted)
                        val combined = "$numPlain/$denPlain".lowercase()
                        if (combined !in NON_MATH_UNIT_SLASH && !INLINE_SLASH_DATE.matches(combined)) {
                            out += MathNode.Fraction(numExtracted, denPair.first)
                            i = denPair.second
                            continue
                        } else {
                            // Restore extracted numerator untouched
                            out += numExtracted
                        }
                    }
                }
            }

            // Default: accumulate text character
            val last = out.lastOrNull()
            if (last is MathNode.Text) {
                out[out.lastIndex] = MathNode.Text(last.value + ch)
            } else {
                out += MathNode.Text(ch.toString())
            }
            i++
        }

        return ParseResult(mergeAdjacentText(out), i)
    }

    private fun parseSingleOrRow(content: String): MathNode {
        val nodes = parseSequence(content.trim(), stopChars = emptySet()).nodes
        return when (nodes.size) {
            0 -> MathNode.Text("")
            1 -> nodes.first()
            else -> MathNode.Row(mergeAdjacentText(nodes))
        }
    }

    private fun parseBraceGroup(s: String, openIndex: Int): Pair<MathNode, Int>? {
        val closeIndex = findMatchingDelim(s, openIndex, '{', '}') ?: return null
        val content = s.substring(openIndex + 1, closeIndex)
        return parseSingleOrRow(content) to (closeIndex + 1)
    }

    private fun readScriptOperand(s: String, index: Int): Pair<MathNode?, Int> {
        if (s[index] == '{') {
            val brace = parseBraceGroup(s, index) ?: return null to index
            return brace.first to brace.second
        }
        val end = if (s[index] == '−' || s[index] == '-') {
            var k = index + 1
            while (k < s.length && s[k].isLetterOrDigit()) k++
            k
        } else {
            index + 1
        }
        val token = s.substring(index, end)
        return MathNode.Text(token) to end
    }

    private fun readSlashDenominator(s: String, start: Int): Pair<MathNode, Int>? {
        if (start >= s.length) return null
        if (s[start] == '(') {
            val end = findMatchingDelim(s, start, '(', ')') ?: return null
            val inner = s.substring(start + 1, end).trim()
            if (inner.isEmpty()) return null
            return parseSingleOrRow(inner) to (end + 1)
        }
        // Check √(...) or √Δ denominator
        if (s[start] == '√') {
            val next = start + 1
            if (next < s.length && s[next] == '(') {
                val end = findMatchingDelim(s, next, '(', ')') ?: return null
                return MathNode.Sqrt(parseSingleOrRow(s.substring(next + 1, end))) to (end + 1)
            }
            var end = next
            while (end < s.length && (s[end].isLetterOrDigit() || s[end] in "Δδπ²³₀₁₂₃₄₅₆₇₈₉.")) end++
            if (end > next) {
                return MathNode.Sqrt(MathNode.Text(s.substring(next, end))) to end
            }
        }
        var end = start
        while (end < s.length && (s[end].isLetterOrDigit() || s[end] in "Δδπ²³₀₁₂₃₄₅₆₇₈₉.")) {
            end++
        }
        if (end == start) return null
        val token = s.substring(start, end)
        // Guard against date-like dd/mm/yyyy
        if (end < s.length && s[end] == '/') return null
        return MathNode.Text(token) to end
    }

    private fun extractSlashNumerator(out: MutableList<MathNode>, full: String, slashIndex: Int): MathNode? {
        val last = out.lastOrNull() ?: return null
        if (last is MathNode.Sqrt || last is MathNode.Superscript || last is MathNode.Subscript) {
            return out.removeAt(out.lastIndex)
        }
        if (last is MathNode.Text) {
            // Trim trailing spaces immediately before '/'
            val trimmed = last.value.trimEnd()
            if (trimmed.isEmpty()) return null
            // Check date prefix like 29/12/2026
            val atomStart = findLastAtomStart(trimmed)
            val atom = trimmed.substring(atomStart)
            if (atom.isEmpty() || !SIMPLE_FRAC_PATTERN.matches(atom)) return null
            val prefix = trimmed.substring(0, atomStart)
            // Guard against URLs like http:// or file://
            if (prefix.endsWith(":")) return null
            // Guard against plain slash inside prose word when not numeric or variable math
            val isProseWordPair = atom.length >= 3 && atom.all { it.isLetter() && it !in "Δπ" } &&
                !full.contains('=') && !full.contains('Δ') && !full.contains('√')
            if (isProseWordPair) return null
            out.removeAt(out.lastIndex)
            if (prefix.isNotEmpty()) out += MathNode.Text(prefix)
            return MathNode.Text(atom)
        }
        return null
    }

    private fun findLastAtomStart(text: String): Int {
        var idx = text.length
        while (idx > 0 && (text[idx - 1].isLetterOrDigit() || text[idx - 1] in "Δδπ²³₀₁₂₃₄₅₆₇₈₉.")) {
            idx--
        }
        return idx
    }

    private fun isLikelyMathSlashFraction(
        full: String,
        range: IntRange,
        num: String,
        den: String
    ): Boolean {
        val pair = "$num/$den".lowercase()
        if (pair in NON_MATH_UNIT_SLASH) return false
        if (INLINE_SLASH_DATE.matches(pair)) return false
        if (range.first > 0 && full[range.first - 1] == ':') return false
        if (range.last + 1 < full.length && full[range.last + 1] == '/') return false
        val hasNumeric = num.any { it.isDigit() } || den.any { it.isDigit() }
        val hasMathSymbol = full.contains('=') || full.contains('Δ') || full.contains('√') ||
            full.contains('±') || full.contains('²') || full.contains('³') ||
            full.contains('×') || full.contains('÷') || full.contains('−') ||
            num.contains('Δ') || den.contains('Δ')
        return hasMathSymbol && (hasNumeric || num.length <= 3 || den.length <= 3)
    }

    private fun isUrlSlash(s: String, slashIndex: Int): Boolean {
        if (slashIndex > 0 && s[slashIndex - 1] == ':') return true
        if (slashIndex > 0 && s[slashIndex - 1] == '/') return true
        if (slashIndex + 1 < s.length && s[slashIndex + 1] == '/') return true
        return false
    }

    private fun findMatchingDelim(s: String, openIdx: Int, open: Char, close: Char): Int? {
        if (openIdx !in s.indices || s[openIdx] != open) return null
        var depth = 0
        for (k in openIdx until s.length) {
            when (s[k]) {
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return k
                }
            }
        }
        return null
    }

    private fun skipSpaces(s: String, start: Int): Int {
        var i = start
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    private fun isLetterAfter(s: String, idx: Int): Boolean =
        idx < s.length && s[idx].isLetter()

    private fun mergeAdjacentText(nodes: List<MathNode>): List<MathNode> {
        val merged = mutableListOf<MathNode>()
        for (node in nodes) {
            val last = merged.lastOrNull()
            if (node is MathNode.Text && last is MathNode.Text) {
                merged[merged.lastIndex] = MathNode.Text(last.value + node.value)
            } else if (!(node is MathNode.Text && node.value.isEmpty())) {
                merged += node
            }
        }
        return merged
    }

    internal fun nodeToPlainText(node: MathNode): String = when (node) {
        is MathNode.Text -> node.value
        is MathNode.Row -> node.children.joinToString("") { nodeToPlainText(it) }
        is MathNode.Fraction -> "(${nodeToPlainText(node.numerator)})/(${nodeToPlainText(node.denominator)})"
        is MathNode.Sqrt -> "√(${nodeToPlainText(node.radicand)})"
        is MathNode.Superscript -> "${nodeToPlainText(node.base)}^${nodeToPlainText(node.exponent)}"
        is MathNode.Subscript -> "${nodeToPlainText(node.base)}_${nodeToPlainText(node.subscript)}"
    }
}

/**
 * Renders a mathematical equation or mixed French+math line using real visual typography:
 * vertical fractions, radical √ with dynamic horizontal overbar, superscripts, subscripts,
 * true Greek Δ, and proper operators (×, ÷, −, +).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MathFormulaView(
    expression: String,
    textStyle: TextStyle = MaterialTheme.typography.bodyLarge,
    textColor: Color = MaterialTheme.colorScheme.onSurface,
    accentColor: Color = LocalYaFatouGlow.current.neonAccent,
    isDisplayBlock: Boolean = false,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    val ast = remember(expression) { MathFormulaParser.parse(expression) }
    val hasVerticalStructure = remember(ast) { containsVerticalNode(ast) }
    val accessibleText = remember(expression) { MathTypographyFormatter.formatMathText(expression) }

    val content: @Composable () -> Unit = {
        if (!hasVerticalStructure && ast is MathNode.Text) {
            Text(
                text = ast.value,
                style = if (isDisplayBlock) textStyle.copy(fontWeight = FontWeight.SemiBold) else textStyle,
                color = textColor
            )
        } else {
            val rowModifier = Modifier.semantics(mergeDescendants = true) {
                contentDescription = accessibleText
            }
            if (isDisplayBlock) {
                Row(
                    modifier = rowModifier.horizontalScroll(rememberScrollState()),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RenderMathNode(
                        node = ast,
                        textStyle = textStyle.copy(fontWeight = FontWeight.SemiBold),
                        textColor = textColor,
                        barColor = accentColor
                    )
                }
            } else {
                FlowRow(
                    modifier = rowModifier,
                    horizontalArrangement = Arrangement.Start,
                    verticalArrangement = Arrangement.Center
                ) {
                    RenderMathFlowNode(
                        node = ast,
                        textStyle = textStyle,
                        textColor = textColor,
                        barColor = accentColor
                    )
                }
            }
        }
    }

    if (isDisplayBlock) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(10.dp),
            color = glow.codeBackground,
            border = BorderStroke(1.dp, glow.neonAccent.copy(alpha = 0.28f))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                content()
            }
        }
    } else {
        Box(modifier = modifier) {
            content()
        }
    }
}

@Composable
private fun RenderMathFlowNode(
    node: MathNode,
    textStyle: TextStyle,
    textColor: Color,
    barColor: Color
) {
    when (node) {
        is MathNode.Row -> {
            node.children.forEach { child ->
                RenderMathNode(
                    node = child,
                    textStyle = textStyle,
                    textColor = textColor,
                    barColor = barColor
                )
            }
        }
        else -> {
            RenderMathNode(
                node = node,
                textStyle = textStyle,
                textColor = textColor,
                barColor = barColor
            )
        }
    }
}

@Composable
private fun RenderMathNode(
    node: MathNode,
    textStyle: TextStyle,
    textColor: Color,
    barColor: Color
) {
    when (node) {
        is MathNode.Text -> {
            if (node.value.isNotEmpty()) {
                Text(
                    text = node.value,
                    style = textStyle,
                    color = textColor,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        is MathNode.Row -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                node.children.forEach { child ->
                    RenderMathNode(
                        node = child,
                        textStyle = textStyle,
                        textColor = textColor,
                        barColor = barColor
                    )
                }
            }
        }

        is MathNode.Fraction -> {
            val childStyle = textStyle.copy(
                fontSize = if (textStyle.fontSize.isSpecified) textStyle.fontSize * 0.88f else textStyle.fontSize,
                lineHeight = if (textStyle.lineHeight.isSpecified) textStyle.lineHeight * 0.85f else textStyle.lineHeight
            )
            Column(
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .width(IntrinsicSize.Max)
                    .widthIn(min = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RenderMathNode(
                        node = node.numerator,
                        textStyle = childStyle,
                        textColor = textColor,
                        barColor = barColor
                    )
                }
                HorizontalDivider(
                    modifier = Modifier.fillMaxWidth(),
                    thickness = 1.5.dp,
                    color = barColor
                )
                Box(
                    modifier = Modifier
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center
                ) {
                    RenderMathNode(
                        node = node.denominator,
                        textStyle = childStyle,
                        textColor = textColor,
                        barColor = barColor
                    )
                }
            }
        }

        is MathNode.Sqrt -> {
            val density = LocalDensity.current
            val strokePx = with(density) { 1.4.dp.toPx() }
            val minRadicalHeight = with(density) { (textStyle.fontSize.toPx() * 1.3f).toDp().coerceAtLeast(22.dp) }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .padding(horizontal = 2.dp, vertical = 1.dp)
                    .height(IntrinsicSize.Min)
            ) {
                // Crisp scalable radical symbol (√) connecting seamlessly to the top vinculum bar
                Canvas(
                    modifier = Modifier
                        .width(12.dp)
                        .heightIn(min = minRadicalHeight)
                        .fillMaxHeight()
                ) {
                    val w = size.width
                    val h = size.height
                    val path = Path().apply {
                        moveTo(w * 0.08f, h * 0.56f)
                        lineTo(w * 0.28f, h * 0.52f)
                        lineTo(w * 0.52f, h * 0.92f)
                        lineTo(w * 0.98f, strokePx)
                    }
                    drawPath(
                        path = path,
                        color = barColor,
                        style = Stroke(
                            width = strokePx,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round
                        )
                    )
                }
                Column(
                    modifier = Modifier.width(IntrinsicSize.Max)
                ) {
                    HorizontalDivider(
                        modifier = Modifier.fillMaxWidth(),
                        thickness = 1.4.dp,
                        color = barColor
                    )
                    Box(
                        modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        RenderMathNode(
                            node = node.radicand,
                            textStyle = textStyle,
                            textColor = textColor,
                            barColor = barColor
                        )
                    }
                }
            }
        }

        is MathNode.Superscript -> {
            val expStyle = textStyle.copy(
                fontSize = if (textStyle.fontSize.isSpecified) textStyle.fontSize * 0.7f else textStyle.fontSize
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                RenderMathNode(node.base, textStyle, textColor, barColor)
                Box(modifier = Modifier.padding(start = 1.dp).offset(y = (-5).dp)) {
                    RenderMathNode(node.exponent, expStyle, textColor, barColor)
                }
            }
        }

        is MathNode.Subscript -> {
            val subStyle = textStyle.copy(
                fontSize = if (textStyle.fontSize.isSpecified) textStyle.fontSize * 0.7f else textStyle.fontSize
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                RenderMathNode(node.base, textStyle, textColor, barColor)
                Spacer(modifier = Modifier.width(1.dp))
                Box(modifier = Modifier.offset(y = 5.dp)) {
                    RenderMathNode(node.subscript, subStyle, textColor, barColor)
                }
            }
        }
    }
}

private fun containsVerticalNode(node: MathNode): Boolean = when (node) {
    is MathNode.Text -> false
    is MathNode.Row -> node.children.any { containsVerticalNode(it) }
    is MathNode.Fraction, is MathNode.Sqrt, is MathNode.Superscript, is MathNode.Subscript -> true
}

/**
 * Checks if a single line is a standalone mathematical equation suitable for display-card rendering.
 */
internal fun isDisplayEquationLine(rawLine: String): Boolean {
    val trimmed = rawLine.trim()
    if (trimmed.isEmpty() || trimmed.length > 140) return false
    if (trimmed.startsWith("#") || trimmed.startsWith("•") || trimmed.startsWith("- ")) return false
    if (trimmed.startsWith("Étape ", ignoreCase = true) ||
        trimmed.startsWith("Vérification", ignoreCase = true) ||
        trimmed.startsWith("Résultat", ignoreCase = true) ||
        trimmed.startsWith("Conclusion", ignoreCase = true)
    ) return false
    if (trimmed.startsWith("$$") && trimmed.endsWith("$$")) return true
    if (trimmed.contains("\\frac") || trimmed.contains("\\dfrac") || trimmed.contains("\\sqrt")) {
        // Standalone only when not a long French prose sentence containing many words
        val wordCount = Regex("[A-Za-zÀ-ÿ]{4,}").findAll(trimmed.replace(Regex("\\\\[a-zA-Z]+"), "")).count()
        return wordCount <= 2
    }
    if (!trimmed.contains('=')) return false
    val wordCount = Regex("[A-Za-zÀ-ÿ]{4,}").findAll(trimmed).count()
    return wordCount <= 2
}

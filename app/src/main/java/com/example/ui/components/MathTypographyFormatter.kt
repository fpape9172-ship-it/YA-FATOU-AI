package com.example.ui.components

/**
 * Formats mathematical expressions into clean, natural French textbook typography
 * without adding latency to AI inference.
 */
object MathTypographyFormatter {

    private val LATEX_DISPLAY_MATH = Regex("\\$\\$([^$]+?)\\$\\$")
    private val LATEX_INLINE_MATH = Regex("(?<!\\d)\\$([^\\n$]*[\\\\=+\\-−^_a-zA-Z²³√×÷≈≠≤≥±πΔ][^\\n$]*)\\$(?!\\d)")
    private val POWER_TWO = Regex("\\^\\{?2\\}?(?![0-9])")
    private val POWER_THREE = Regex("\\^\\{?3\\}?(?![0-9])")
    private val SUBSCRIPT_DIGITS = Regex("_\\{?([0-9])\\}?(?![0-9A-Za-z])")
    private val PLAIN_DELTA_WORD = Regex("(?<![A-Za-zÀ-ÿ0-9_])[Dd]elta(?![A-Za-zÀ-ÿ0-9_-])")
    private val SQRT_WORD_CALL = Regex("(?i)\\b(?:racine|sqrt)\\s*\\(([^()\\n]+)\\)")
    private val IMPLICIT_PAREN_MULT = Regex("([0-9A-Za-z²³πΔ₁₂₃₀)])\\s*(?<!\\*)\\*(?!\\*)\\s*\\(")
    private val IMPLICIT_COEFF_VAR_MULT = Regex("(\\b[0-9]+(?:[.,][0-9]+)?)\\s*(?<!\\*)\\*(?!\\*)\\s*([a-zπΔ](?![A-Za-zÀ-ÿ0-9]|\\s*\\*))")
    private val IMPLICIT_COEFF_SQRT_MULT = Regex("(\\b[0-9]+(?:[.,][0-9]+)?)\\s*(?<!\\*)\\*(?!\\*)\\s*√")
    private val EXPLICIT_MATH_MULT = Regex("([0-9A-Za-z²³πΔ₁₂₃₀)\\]])\\s*(?<!\\*)\\*(?!\\*)\\s*([0-9A-Za-zπΔ√(\\[])")
    private val BINARY_MATH_MINUS = Regex("""([0-9A-Za-z²³πΔ₁₂₃₀)\]])\s+-\s+([0-9A-Za-zπΔ√(\[\\])""")
    private val UNARY_MATH_MINUS = Regex("([=(+×÷±,:\\[{\\s]|^)-(?=[0-9A-Za-zπΔ√(\\\\])")
    private val LATEX_TEXT_CMD = Regex("\\\\text\\{([^}]*)\\}")
    private val INLINE_CODE_SPLIT = Regex("(`[^`\\n]+`)")

    private val SUBSCRIPT_MAP = mapOf(
        '0' to '₀', '1' to '₁', '2' to '₂', '3' to '₃', '4' to '₄',
        '5' to '₅', '6' to '₆', '7' to '₇', '8' to '₈', '9' to '₉'
    )

    private val CODE_LANGUAGE_HINT_SET = setOf(
        "kotlin", "kt", "java", "python", "py", "javascript", "js", "typescript", "ts",
        "html", "css", "sql", "xml", "json", "yaml", "yml", "bash", "sh", "c", "cpp",
        "csharp", "cs", "dart", "swift", "go", "rust", "php", "ruby", "gradle", "groovy"
    )
    private val MATH_FENCE_TAG_SET = setOf("", "math", "latex", "tex", "equation", "equations", "plaintext", "text")
    private val CODE_INDICATOR_REGEX = Regex(
        "\\b(?:fun|val|var|class|interface|object|def|import|package|return|SELECT|FROM|WHERE|CREATE|const|let|function|public|private|void|println|print)\\b|[;{}]"
    )

    fun isMathOnlyFence(fenceTag: String, body: String): Boolean {
        val tag = fenceTag.trim().lowercase()
        if (tag in CODE_LANGUAGE_HINT_SET) return false
        if (tag in setOf("math", "latex", "tex", "equation", "equations")) return true
        if (tag !in MATH_FENCE_TAG_SET) return false
        if (CODE_INDICATOR_REGEX.containsMatchIn(body)) return false
        // Untagged fence: treat as math if it contains '=' or math symbols without code structure.
        return body.contains('=') || body.contains("\\frac") || body.contains("\\sqrt") ||
            body.contains("\\Delta") || body.contains("Δ") ||
            body.contains("√") || body.contains("^2") || body.contains("^3")
    }

    fun formatOutsideCodeFences(raw: String): String {
        val segments = raw.split("```")
        if (segments.size == 1) return formatMathText(raw)
        return buildString(raw.length) {
            segments.forEachIndexed { index, segment ->
                if (index % 2 == 1) {
                    val trimmed = segment.trim()
                    val firstLine = trimmed.substringBefore('\n')
                    val hasTag = trimmed.contains('\n') && firstLine.length <= 20 && !firstLine.contains(' ')
                    val body = if (hasTag) trimmed.substringAfter('\n') else trimmed
                    val tag = if (hasTag) firstLine else ""
                    if (isMathOnlyFence(tag, body)) {
                        append(formatMathText(body))
                    } else {
                        append("```").append(segment).append("```")
                    }
                } else {
                    append(formatMathText(segment))
                }
            }
        }
    }

    fun formatMathText(raw: String): String {
        if (raw.isEmpty()) return raw

        // Preserve any inline `code` spans untouched.
        val parts = INLINE_CODE_SPLIT.splitToSequenceWithDelimiters(raw)
        val out = StringBuilder(raw.length)
        for ((isInlineCode, segment) in parts) {
            if (isInlineCode) {
                out.append(segment)
            } else {
                out.append(formatMathOutsideCode(segment))
            }
        }
        return out.toString()
    }

    /**
     * Converts LaTeX Greek symbols, operators, superscripts, subscripts, and standalone "Delta"
     * tokens into crisp mathematical Unicode without flattening \frac / \sqrt structures so the
     * visual AST renderer can lay out true vertical fractions and radical bars.
     */
    internal fun normalizeSymbolsPreservingStructure(input: String): String {
        var text = input
            .replace("\\left(", "(")
            .replace("\\right)", ")")
            .replace("\\left[", "[")
            .replace("\\right]", "]")
            .replace("\\left\\{", "{")
            .replace("\\right\\}", "}")
            .replace("\\Delta", "Δ")
            .replace("\\delta", "δ")
            .replace("\\alpha", "α")
            .replace("\\beta", "β")
            .replace("\\gamma", "γ")
            .replace("\\theta", "θ")
            .replace("\\lambda", "λ")
            .replace("\\mu", "μ")
            .replace("\\sigma", "σ")
            .replace("\\omega", "ω")
            .replace("\\infty", "∞")
            .replace("\\in", "∈")
            .replace("\\notin", "∉")
            .replace("\\forall", "∀")
            .replace("\\exists", "∃")
            .replace("\\times", "×")
            .replace("\\div", "÷")
            .replace("\\cdot", "×")
            .replace("\\approx", "≈")
            .replace("\\neq", "≠")
            .replace("\\ne", "≠")
            .replace("\\leq", "≤")
            .replace("\\le", "≤")
            .replace("\\geq", "≥")
            .replace("\\ge", "≥")
            .replace("\\pm", "±")
            .replace("\\pi", "π")
            .replace("\\rightarrow", "→")
            .replace("\\to", "→")
            .replace("\\Rightarrow", "⇒")
            .replace("\\Leftrightarrow", "⇔")
            .replace("\\,", " ")
            .replace("\\;", " ")
            .replace("\\!", "")
            .replace("\\quad", " ")
        text = LATEX_TEXT_CMD.replace(text, "$1")

        // Convert standalone "Delta" / "delta" in math explanations/equations to real Greek Δ.
        text = PLAIN_DELTA_WORD.replace(text, "Δ")

        // Convert common numeric subscripts (x_1 -> x₁, x_2 -> x₂) while preserving other _{...}.
        text = SUBSCRIPT_DIGITS.replace(text) { m ->
            val digit = m.groupValues[1][0]
            SUBSCRIPT_MAP[digit]?.toString() ?: m.value
        }

        // Convert implicit & explicit multiplication '*' to proper × without touching markdown **bold**.
        text = IMPLICIT_PAREN_MULT.replace(text) { m -> "${m.groupValues[1]}(" }
        text = IMPLICIT_COEFF_VAR_MULT.replace(text) { m -> "${m.groupValues[1]}${m.groupValues[2]}" }
        text = IMPLICIT_COEFF_SQRT_MULT.replace(text) { m -> "${m.groupValues[1]}√" }
        repeat(2) {
            text = EXPLICIT_MATH_MULT.replace(text) { m ->
                "${m.groupValues[1]} × ${m.groupValues[2]}"
            }
        }

        // Convert binary and unary math hyphen-minus to real Unicode minus (−) on math lines.
        text = text.lines().joinToString("\n") { line ->
            val isListBullet = line.trimStart().startsWith("- ")
            if (isListBullet) {
                val leadIdx = line.indexOf("- ")
                val prefix = line.substring(0, leadIdx + 2)
                prefix + convertMathMinus(line.substring(leadIdx + 2))
            } else {
                convertMathMinus(line)
            }
        }
        return text
    }

    private fun convertMathMinus(segment: String): String {
        val looksLikeMath = segment.contains('=') ||
            segment.contains('Δ') ||
            segment.contains('√') ||
            segment.contains('²') ||
            segment.contains('³') ||
            segment.contains('^') ||
            segment.contains("\\frac") ||
            segment.contains("\\sqrt") ||
            segment.contains('±') ||
            segment.contains('×') ||
            segment.contains('÷')
        if (!looksLikeMath) return segment
        var out = BINARY_MATH_MINUS.replace(segment) { m ->
            "${m.groupValues[1]} − ${m.groupValues[2]}"
        }
        out = UNARY_MATH_MINUS.replace(out) { m ->
            "${m.groupValues[1]}−"
        }
        return out
    }

    private fun formatMathOutsideCode(input: String): String {
        var text = input
            .replace(LATEX_DISPLAY_MATH, "$1")
            .replace(LATEX_INLINE_MATH, "$1")
        text = normalizeSymbolsPreservingStructure(text)

        // Exponents & square roots first so fraction wrapping sees clean √(x² + 1) tokens.
        text = text
            .replace(POWER_TWO, "²")
            .replace(POWER_THREE, "³")
        text = replaceLatexSqrts(text)
        text = SQRT_WORD_CALL.replace(text) { m ->
            val inner = m.groupValues[1].trim()
            formatSquareRootArg(inner)
        }

        // Expand nested \frac / \dfrac / \tfrac cleanly for plain-text copy & accessibility.
        text = replaceLatexFractions(text)

        return text
    }

    private fun replaceLatexFractions(input: String): String {
        var result = input
        val commands = listOf("\\dfrac{", "\\tfrac{", "\\frac{")
        var searchFrom = 0
        while (searchFrom < result.length) {
            val found = commands
                .map { cmd -> cmd to result.indexOf(cmd, searchFrom) }
                .filter { it.second >= 0 }
                .minByOrNull { it.second } ?: break

            val (cmd, idx) = found
            val numStart = idx + cmd.length - 1
            val numEnd = findMatchingBrace(result, numStart) ?: run {
                searchFrom = idx + cmd.length
                continue
            }
            val denStart = skipWhitespace(result, numEnd + 1)
            if (denStart >= result.length || result[denStart] != '{') {
                searchFrom = numEnd + 1
                continue
            }
            val denEnd = findMatchingBrace(result, denStart) ?: run {
                searchFrom = denStart + 1
                continue
            }

            val rawNum = replaceLatexFractions(result.substring(numStart + 1, numEnd).trim())
            val rawDen = replaceLatexFractions(result.substring(denStart + 1, denEnd).trim())
            val formatted = "${wrapFractionPartIfCompound(rawNum)}/${wrapFractionPartIfCompound(rawDen)}"
            result = result.substring(0, idx) + formatted + result.substring(denEnd + 1)
            searchFrom = idx + formatted.length
        }
        return result
    }

    private fun replaceLatexSqrts(input: String): String {
        var result = input
        val cmd = "\\sqrt{"
        var searchFrom = 0
        while (searchFrom < result.length) {
            val idx = result.indexOf(cmd, searchFrom)
            if (idx < 0) break
            val argStart = idx + cmd.length - 1
            val argEnd = findMatchingBrace(result, argStart) ?: run {
                searchFrom = idx + cmd.length
                continue
            }
            val rawInner = replaceLatexSqrts(result.substring(argStart + 1, argEnd).trim())
            val formatted = formatSquareRootArg(rawInner)
            result = result.substring(0, idx) + formatted + result.substring(argEnd + 1)
            searchFrom = idx + formatted.length
        }
        return result
    }

    private fun formatSquareRootArg(inner: String): String {
        val clean = inner.trim()
        val isAtomic = clean.matches(Regex("^[0-9A-Za-zΔδπ²³]+$")) ||
            (clean.startsWith("(") && clean.endsWith(")"))
        return if (isAtomic) "√$clean" else "√($clean)"
    }

    private fun wrapFractionPartIfCompound(part: String): String {
        val clean = part.trim()
        val isSingleRoot = clean.startsWith("√(") && clean.endsWith(")") && isBalancedParens(clean.substring(1))
        val isSimple = clean.matches(Regex("^-?[0-9A-Za-zΔδπ√²³.]+$")) ||
            isSingleRoot ||
            (clean.startsWith("(") && clean.endsWith(")") && isBalancedParens(clean))
        return if (isSimple) clean else "($clean)"
    }

    private fun isBalancedParens(text: String): Boolean {
        var depth = 0
        for (i in text.indices) {
            when (text[i]) {
                '(' -> depth++
                ')' -> {
                    depth--
                    if (depth == 0 && i < text.lastIndex) return false
                }
            }
        }
        return depth == 0
    }

    private fun findMatchingBrace(text: String, openIndex: Int): Int? {
        if (openIndex !in text.indices || text[openIndex] != '{') return null
        var depth = 0
        for (i in openIndex until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun skipWhitespace(text: String, start: Int): Int {
        var i = start
        while (i < text.length && text[i].isWhitespace()) i++
        return i
    }

    private fun Regex.splitToSequenceWithDelimiters(input: String): List<Pair<Boolean, String>> {
        val list = mutableListOf<Pair<Boolean, String>>()
        var cursor = 0
        for (match in findAll(input)) {
            if (match.range.first > cursor) {
                list += false to input.substring(cursor, match.range.first)
            }
            list += true to match.value
            cursor = match.range.last + 1
        }
        if (cursor < input.length) {
            list += false to input.substring(cursor)
        }
        return list
    }
}

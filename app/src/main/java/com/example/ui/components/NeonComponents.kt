package com.example.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.WifiOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AiStreamState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalYaFatouGlow

private val MARKDOWN_RULE_LINE = Regex("^\\s*[-*_]{3,}\\s*$")
private val MARKDOWN_HEADING_LINE = Regex("^\\s{0,3}#{1,6}\\s+(.+)$")
private val MARKDOWN_BULLET_LINE = Regex("^\\s*[\\*\\+\\-]\\s+(.+)$")
private val MATH_STEP_PREFIX_LINE = Regex("^((?:Étape\\s+\\d+|Vérification|Résultat(?:\\s+final)?|Conclusion|Définition(?:s)?(?:\\s+des\\s+symboles)?)\\s*:)(.*)$")
private val STANDALONE_EQUATION_LINE = Regex("^\\s*[A-Za-z0-9(√\\[].*[=≈≤≥≠].*$")
private val INLINE_TOKEN_REGEX = Regex("(\\*\\*[^*\\n]+?\\*\\*|__[^_\\n]+?__|`[^`\\n]+?`|(?<!\\S)\\*[^*\\s\\n](?:[^*\\n]*?[^*\\s\\n])?\\*(?!\\S))")

internal fun normalizeAiProseLines(raw: String): List<Pair<Boolean, String>> {
    val mathFormatted = MathTypographyFormatter.formatMathText(raw)
        .replace(Regex("\n{3,}"), "\n\n")

    val out = mutableListOf<Pair<Boolean, String>>()
    for (line in mathFormatted.lines()) {
        if (MARKDOWN_RULE_LINE.matches(line)) continue
        val heading = MARKDOWN_HEADING_LINE.matchEntire(line)
        if (heading != null) {
            out += true to heading.groupValues[1].trim()
            continue
        }
        val bullet = MARKDOWN_BULLET_LINE.matchEntire(line)
        if (bullet != null) {
            out += false to "• ${bullet.groupValues[1].trim()}"
            continue
        }
        out += false to line
    }
    return out
}

internal fun buildCleanAiAnnotatedString(
    raw: String,
    headingColor: Color,
    inlineCodeBg: Color,
    inlineCodeColor: Color
): AnnotatedString {
    val lines = normalizeAiProseLines(raw)
    return buildAnnotatedString {
        lines.forEachIndexed { idx, (isHeading, lineText) ->
            if (isHeading) {
                val strippedHeading = lineText.replace("**", "").replace("__", "")
                withStyle(
                    SpanStyle(
                        fontWeight = FontWeight.Bold,
                        color = headingColor
                    )
                ) {
                    append(strippedHeading)
                }
            } else {
                val stepMatch = MATH_STEP_PREFIX_LINE.matchEntire(lineText)
                val isEquationLine = stepMatch == null &&
                    !lineText.contains("**") &&
                    !lineText.contains('`') &&
                    lineText.length <= 72 &&
                    STANDALONE_EQUATION_LINE.matches(lineText)

                if (stepMatch != null) {
                    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = headingColor)) {
                        append(stepMatch.groupValues[1])
                    }
                    appendStyledInlineTokens(
                        lineText = stepMatch.groupValues[2],
                        inlineCodeBg = inlineCodeBg,
                        inlineCodeColor = inlineCodeColor
                    )
                } else if (isEquationLine) {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) {
                        append(lineText)
                    }
                } else {
                    appendStyledInlineTokens(
                        lineText = lineText,
                        inlineCodeBg = inlineCodeBg,
                        inlineCodeColor = inlineCodeColor
                    )
                }
            }
            if (idx < lines.lastIndex) {
                append('\n')
            }
        }
    }
}

private fun AnnotatedString.Builder.appendStyledInlineTokens(
    lineText: String,
    inlineCodeBg: Color,
    inlineCodeColor: Color
) {
    var cursor = 0
    for (match in INLINE_TOKEN_REGEX.findAll(lineText)) {
        if (match.range.first > cursor) {
            append(lineText.substring(cursor, match.range.first))
        }
        val token = match.value
        when {
            token.startsWith("**") && token.endsWith("**") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("__") && token.endsWith("__") -> {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("`") && token.endsWith("`") -> {
                withStyle(
                    SpanStyle(
                        fontFamily = JetBrainsMonoFontFamily,
                        background = inlineCodeBg,
                        color = inlineCodeColor
                    )
                ) {
                    append(token.substring(1, token.length - 1))
                }
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                    append(token.substring(1, token.length - 1))
                }
            }
            else -> append(token)
        }
        cursor = match.range.last + 1
    }
    if (cursor < lineText.length) {
        append(lineText.substring(cursor))
    }
}

@Composable
fun NeonGlowCard(
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val glow = LocalYaFatouGlow.current
    val borderColor = if (highlighted) glow.neonAccent.copy(alpha = 0.72f) else glow.cardBorder
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        tonalElevation = 2.dp,
        border = BorderStroke(if (highlighted) 1.5.dp else 1.dp, borderColor)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(
                            glow.neonGlowSoft.copy(alpha = if (highlighted) 0.18f else 0.06f),
                            Color.Transparent
                        )
                    )
                )
                .padding(16.dp),
            content = content
        )
    }
}

@Composable
fun YaFatouBrandBadge(
    modifier: Modifier = Modifier,
    subtitle: String? = null
) {
    val glow = LocalYaFatouGlow.current
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .border(1.5.dp, glow.neonAccent, CircleShape)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_yafatou_logo),
                contentDescription = "Logo YA FATOU AI",
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(40.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Column {
            Text(
                text = "YA FATOU AI",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                fontWeight = FontWeight.Bold
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = glow.neonAccent
                )
            }
        }
    }
}

@Composable
fun ConnectionStatusBanner(
    isOnline: Boolean,
    modifier: Modifier = Modifier,
    useEmeraldPalette: Boolean = false
) {
    val glow = LocalYaFatouGlow.current
    val containerColor = if (useEmeraldPalette) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.errorContainer
    val borderColor = if (useEmeraldPalette) glow.neonAccent else MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
    val contentColor = if (useEmeraldPalette) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer
    val iconTint = if (useEmeraldPalette) glow.neonAccent else MaterialTheme.colorScheme.onErrorContainer

    AnimatedVisibility(visible = !isOnline, modifier = modifier) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            shape = MaterialTheme.shapes.small,
            color = containerColor,
            border = BorderStroke(1.dp, borderColor)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.WifiOff,
                    contentDescription = "Hors ligne",
                    tint = iconTint,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Mode hors ligne détecté. Reconnexion automatique dès le retour du réseau.",
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
            }
        }
    }
}

@Composable
fun FormattedAiText(
    text: String,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    val segments = text.split("```")
    SelectionContainer(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            segments.forEachIndexed { index, raw ->
                val trimmed = raw.trim()
                if (trimmed.isNotEmpty()) {
                    if (index % 2 == 1) {
                        val firstLine = trimmed.substringBefore('\n')
                        val hasLangTag = trimmed.contains('\n') && firstLine.length <= 20 && !firstLine.contains(' ')
                        val fenceTag = if (hasLangTag) firstLine else ""
                        val fenceBody = if (hasLangTag) trimmed.substringAfter('\n') else trimmed
                        if (MathTypographyFormatter.isMathOnlyFence(fenceTag, fenceBody)) {
                            RenderMathRichBlock(
                                blockText = fenceBody,
                                headingColor = glow.neonAccent,
                                inlineCodeBg = glow.codeBackground,
                                inlineCodeColor = Color(0xFFD1FAE5),
                                forceDisplayLines = true
                            )
                        } else {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = glow.codeBackground,
                                border = BorderStroke(1.dp, glow.neonAccent.copy(alpha = 0.3f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    if (hasLangTag) {
                                        Text(
                                            text = firstLine.uppercase(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = glow.neonAccent
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                    }
                                    Text(
                                        text = fenceBody,
                                        fontFamily = JetBrainsMonoFontFamily,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(0xFFD1FAE5)
                                    )
                                }
                            }
                        }
                    } else {
                        RenderMathRichBlock(
                            blockText = trimmed,
                            headingColor = glow.neonAccent,
                            inlineCodeBg = glow.codeBackground,
                            inlineCodeColor = Color(0xFFD1FAE5),
                            forceDisplayLines = false
                        )
                    }
                }
            }
        }
    }
}

private val DISPLAY_DOLLAR_BLOCK = Regex("\\$\\$([\\s\\S]+?)\\$\\$")

@Composable
private fun RenderMathRichBlock(
    blockText: String,
    headingColor: Color,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
    forceDisplayLines: Boolean
) {
    // Split out multi-line $$...$$ display math blocks first
    var cursor = 0
    val matches = DISPLAY_DOLLAR_BLOCK.findAll(blockText).toList()
    if (matches.isEmpty()) {
        RenderMathLines(
            text = blockText,
            headingColor = headingColor,
            inlineCodeBg = inlineCodeBg,
            inlineCodeColor = inlineCodeColor,
            forceDisplayLines = forceDisplayLines
        )
        return
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (match in matches) {
            if (match.range.first > cursor) {
                val before = blockText.substring(cursor, match.range.first).trim()
                if (before.isNotEmpty()) {
                    RenderMathLines(
                        text = before,
                        headingColor = headingColor,
                        inlineCodeBg = inlineCodeBg,
                        inlineCodeColor = inlineCodeColor,
                        forceDisplayLines = forceDisplayLines
                    )
                }
            }
            val innerFormula = match.groupValues[1].trim()
            if (innerFormula.isNotEmpty()) {
                MathFormulaView(
                    expression = innerFormula,
                    textStyle = MaterialTheme.typography.bodyLarge,
                    textColor = MaterialTheme.colorScheme.onSurface,
                    accentColor = headingColor,
                    isDisplayBlock = true
                )
            }
            cursor = match.range.last + 1
        }
        if (cursor < blockText.length) {
            val after = blockText.substring(cursor).trim()
            if (after.isNotEmpty()) {
                RenderMathLines(
                    text = after,
                    headingColor = headingColor,
                    inlineCodeBg = inlineCodeBg,
                    inlineCodeColor = inlineCodeColor,
                    forceDisplayLines = forceDisplayLines
                )
            }
        }
    }
}

private sealed interface MathBlockItem {
    data class Prose(val text: String) : MathBlockItem
    data class DisplayFormula(val expression: String) : MathBlockItem
    data class InlineFormula(val expression: String) : MathBlockItem
    data class StepWithFormula(val stepLabel: String, val expression: String, val isDisplay: Boolean) : MathBlockItem
}

private fun requiresVerticalMathAst(line: String): Boolean =
    MathFormulaParser.containsRichVisualMath(line) &&
        (line.contains("\\frac") ||
            line.contains("\\dfrac") ||
            line.contains("\\tfrac") ||
            line.contains("\\sqrt") ||
            line.contains("sqrt(") ||
            line.contains("racine(") ||
            line.contains('√') ||
            line.contains('/'))

private fun buildMathBlockItems(
    lines: List<String>,
    forceDisplayLines: Boolean
): List<MathBlockItem> {
    val items = mutableListOf<MathBlockItem>()
    val proseBuffer = mutableListOf<String>()

    fun flushProse() {
        if (proseBuffer.isNotEmpty()) {
            items += MathBlockItem.Prose(proseBuffer.joinToString("\n"))
            proseBuffer.clear()
        }
    }

    for (rawLine in lines) {
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty()) {
            flushProse()
            continue
        }
        if (MARKDOWN_RULE_LINE.matches(trimmed)) {
            continue
        }

        val unwrappedDollar = if (trimmed.startsWith("$") && trimmed.endsWith("$") && trimmed.length > 2 && !trimmed.startsWith("$$")) {
            trimmed.substring(1, trimmed.length - 1).trim()
        } else {
            trimmed
        }

        val isMathBlockLine = !trimmed.contains('`') &&
            !MARKDOWN_HEADING_LINE.matches(trimmed) &&
            (forceDisplayLines || isDisplayEquationLine(unwrappedDollar))

        when {
            isMathBlockLine && requiresVerticalMathAst(unwrappedDollar) -> {
                flushProse()
                items += MathBlockItem.DisplayFormula(unwrappedDollar)
            }
            isMathBlockLine -> {
                // Keep plain algebraic lines inside ```math``` as a single Text node
                flushProse()
                items += MathBlockItem.Prose(unwrappedDollar)
            }
            !trimmed.contains('`') &&
                !MARKDOWN_HEADING_LINE.matches(trimmed) &&
                requiresVerticalMathAst(trimmed) -> {
                flushProse()
                val cleanedInline = trimmed
                    .replace(Regex("^[-*+]\\s+"), "• ")
                    .replace("**", "")
                    .replace("$", "")
                val stepMatch = MATH_STEP_PREFIX_LINE.matchEntire(cleanedInline)
                if (stepMatch != null) {
                    val remainder = stepMatch.groupValues[2].trim()
                    if (remainder.isNotEmpty()) {
                        items += MathBlockItem.StepWithFormula(
                            stepLabel = stepMatch.groupValues[1],
                            expression = remainder,
                            isDisplay = isDisplayEquationLine(remainder)
                        )
                    } else {
                        items += MathBlockItem.Prose(rawLine)
                    }
                } else {
                    items += MathBlockItem.InlineFormula(cleanedInline)
                }
            }
            else -> {
                proseBuffer += rawLine
            }
        }
    }
    flushProse()
    return items
}

@Composable
private fun ProseTextBlock(
    rawText: String,
    headingColor: Color,
    inlineCodeBg: Color,
    inlineCodeColor: Color
) {
    val formatted = buildCleanAiAnnotatedString(
        raw = rawText,
        headingColor = headingColor,
        inlineCodeBg = inlineCodeBg,
        inlineCodeColor = inlineCodeColor
    )
    if (formatted.isNotBlank()) {
        Text(
            text = formatted,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun RenderMathLines(
    text: String,
    headingColor: Color,
    inlineCodeBg: Color,
    inlineCodeColor: Color,
    forceDisplayLines: Boolean
) {
    val lines = text.lines()
    val hasVisualLine = forceDisplayLines || lines.any { line ->
        val t = line.trim()
        !t.contains('`') &&
            (isDisplayEquationLine(t) || MathFormulaParser.containsRichVisualMath(t))
    }

    if (!hasVisualLine) {
        ProseTextBlock(
            rawText = text,
            headingColor = headingColor,
            inlineCodeBg = inlineCodeBg,
            inlineCodeColor = inlineCodeColor
        )
        return
    }

    val items = buildMathBlockItems(lines, forceDisplayLines)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (item in items) {
            when (item) {
                is MathBlockItem.Prose -> {
                    ProseTextBlock(
                        rawText = item.text,
                        headingColor = headingColor,
                        inlineCodeBg = inlineCodeBg,
                        inlineCodeColor = inlineCodeColor
                    )
                }
                is MathBlockItem.DisplayFormula -> {
                    MathFormulaView(
                        expression = item.expression,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        accentColor = headingColor,
                        isDisplayBlock = true
                    )
                }
                is MathBlockItem.InlineFormula -> {
                    MathFormulaView(
                        expression = item.expression,
                        textStyle = MaterialTheme.typography.bodyLarge,
                        textColor = MaterialTheme.colorScheme.onSurface,
                        accentColor = headingColor,
                        isDisplayBlock = false
                    )
                }
                is MathBlockItem.StepWithFormula -> {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = item.stepLabel,
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = headingColor
                        )
                        MathFormulaView(
                            expression = item.expression,
                            textStyle = MaterialTheme.typography.bodyLarge,
                            textColor = MaterialTheme.colorScheme.onSurface,
                            accentColor = headingColor,
                            isDisplayBlock = item.isDisplay
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun StreamingAiOutputCard(
    state: AiStreamState,
    title: String,
    isSpeaking: Boolean,
    onSpeak: (String) -> Unit,
    onStopSpeak: () -> Unit,
    onSaveFavorite: (String) -> Unit,
    onRetry: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    monochromeEmeraldErrors: Boolean = false
) {
    val context = LocalContext.current
    val glow = LocalYaFatouGlow.current
    val transition = rememberInfiniteTransition(label = "neonPulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    when (state) {
        AiStreamState.Idle -> Unit
        AiStreamState.Loading -> {
            NeonGlowCard(modifier = modifier.fillMaxWidth(), highlighted = true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        color = glow.neonAccent,
                        strokeWidth = 2.5.dp
                    )
                    Text(
                        text = "$title — Réflexion YA FATOU AI...",
                        style = MaterialTheme.typography.titleMedium,
                        color = glow.neonAccent.copy(alpha = pulseAlpha)
                    )
                }
            }
        }

        is AiStreamState.Streaming -> {
            NeonGlowCard(modifier = modifier.fillMaxWidth(), highlighted = true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = glow.neonAccent,
                        strokeWidth = 2.dp
                    )
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        color = glow.neonAccent
                    )
                }
                Spacer(modifier = Modifier.height(10.dp))
                FormattedAiText(text = state.text)
            }
        }

        is AiStreamState.Success -> {
            NeonGlowCard(modifier = modifier.fillMaxWidth(), highlighted = true) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.labelLarge,
                        color = glow.neonAccent,
                        modifier = Modifier.weight(1f)
                    )
                    Row {
                        IconButton(
                            onClick = {
                                copyTextToClipboard(context, title, state.text)
                            },
                            modifier = Modifier.testTag("copy_ai_output")
                        ) {
                            Icon(
                                imageVector = Icons.Default.ContentCopy,
                                contentDescription = "Copier la réponse",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = {
                                if (isSpeaking) onStopSpeak() else onSpeak(state.text)
                            },
                            modifier = Modifier.testTag("speak_ai_output")
                        ) {
                            Icon(
                                imageVector = if (isSpeaking) Icons.Default.Stop else Icons.AutoMirrored.Filled.VolumeUp,
                                contentDescription = if (isSpeaking) "Arrêter la lecture" else "Lire à voix haute",
                                modifier = Modifier.size(20.dp),
                                tint = if (isSpeaking) glow.neonAccent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        IconButton(
                            onClick = { onSaveFavorite(state.text) },
                            modifier = Modifier.testTag("favorite_ai_output")
                        ) {
                            Icon(
                                imageVector = Icons.Default.BookmarkAdd,
                                contentDescription = "Enregistrer dans les favoris",
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }
                Spacer(modifier = Modifier.height(8.dp))
                FormattedAiText(text = state.text)
                if (!state.sourcesSummary.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(1.dp, glow.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Text(
                                text = "Sources Web vérifiées",
                                style = MaterialTheme.typography.labelMedium,
                                color = glow.neonAccent
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = state.sourcesSummary,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        is AiStreamState.Error -> {
            val containerColor = if (monochromeEmeraldErrors) {
                MaterialTheme.colorScheme.surfaceContainerHigh
            } else {
                MaterialTheme.colorScheme.errorContainer
            }
            val borderColor = if (monochromeEmeraldErrors) {
                glow.neonAccent
            } else {
                MaterialTheme.colorScheme.error
            }
            val textColor = if (monochromeEmeraldErrors) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            }
            Surface(
                modifier = modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = containerColor,
                border = BorderStroke(1.dp, borderColor)
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = textColor
                    )
                    if (onRetry != null) {
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(onClick = onRetry) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Réessayer")
                        }
                    }
                }
            }
        }
    }
}

fun copyTextToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val cleanText = MathTypographyFormatter.formatOutsideCodeFences(text)
    clipboard.setPrimaryClip(ClipData.newPlainText(label, cleanText))
    Toast.makeText(context, "Texte copié", Toast.LENGTH_SHORT).show()
}

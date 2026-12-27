package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.data.TechnicalSymbolCatalog
import com.example.model.AnnotationStyle
import com.example.model.TechnicalSchematicSpec
import com.example.model.TechnicalSymbolId
import com.example.model.WireStyle
import com.example.ui.theme.LocalYaFatouGlow
import kotlin.math.min

/**
 * Vector preview canvas for a single standardized symbol (used in catalog cards & legends).
 */
@Composable
fun TechnicalSymbolPreviewCanvas(
    symbolId: TechnicalSymbolId,
    modifier: Modifier = Modifier,
    contentDescriptionText: String = TechnicalSymbolCatalog.getSymbol(symbolId).name
) {
    val glow = LocalYaFatouGlow.current
    val strokeColor = MaterialTheme.colorScheme.onSurface
    val fillColor = MaterialTheme.colorScheme.surfaceContainerLowest
    val accentColor = glow.neonAccent
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Canvas(
        modifier = modifier.semantics {
            contentDescription = contentDescriptionText
        }
    ) {
        val r = min(size.width, size.height) * 0.42f
        val strokeWidth = (r * 0.085f).coerceIn(1.6f, 3.8f)
        drawStandardSymbol(
            symbolId = symbolId,
            cx = size.width / 2f,
            cy = size.height / 2f,
            r = r,
            strokeColor = strokeColor,
            accentColor = accentColor,
            fillColor = fillColor,
            labelColor = labelColor,
            strokeWidth = strokeWidth
        )
    }
}

/**
 * Compact live vector thumbnail of a complete [TechnicalSchematicSpec] for the gallery cards.
 */
@Composable
fun TechnicalSchematicThumbnailCanvas(
    schematic: TechnicalSchematicSpec,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    val bgColor = if (glow.isDark) Color(0xFF060E0A) else MaterialTheme.colorScheme.surfaceContainerLowest
    val gridMinor = glow.neonAccent.copy(alpha = if (glow.isDark) 0.06f else 0.08f)
    val gridMajor = glow.neonAccent.copy(alpha = if (glow.isDark) 0.14f else 0.16f)
    val strokeColor = MaterialTheme.colorScheme.onSurface
    val accentColor = glow.neonAccent
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Canvas(
        modifier = modifier
            .clip(MaterialTheme.shapes.extraSmall)
            .clipToBounds()
            .background(bgColor)
            .semantics {
                contentDescription = "Aperçu vectoriel : ${schematic.title}"
            }
    ) {
        drawTechnicalSchematic(
            schematic = schematic,
            bgColor = bgColor,
            gridMinor = gridMinor,
            gridMajor = gridMajor,
            strokeColor = strokeColor,
            accentColor = accentColor,
            labelColor = labelColor,
            compact = true
        )
    }
}

/**
 * Interactive blueprint viewer rendering a complete orthogonally wired [TechnicalSchematicSpec]
 * with pinch-to-zoom, drag pan, and accessible zoom/reset controls (all >= 48.dp touch targets).
 */
@Composable
fun InteractiveTechnicalSchematicView(
    schematic: TechnicalSchematicSpec,
    modifier: Modifier = Modifier
) {
    val glow = LocalYaFatouGlow.current
    var zoom by remember(schematic.id) { mutableFloatStateOf(1f) }
    var pan by remember(schematic.id) { mutableStateOf(Offset.Zero) }

    val bgColor = if (glow.isDark) Color(0xFF060E0A) else MaterialTheme.colorScheme.surfaceContainerLowest
    val gridMinor = glow.neonAccent.copy(alpha = if (glow.isDark) 0.08f else 0.10f)
    val gridMajor = glow.neonAccent.copy(alpha = if (glow.isDark) 0.16f else 0.18f)
    val strokeColor = MaterialTheme.colorScheme.onSurface
    val accentColor = glow.neonAccent
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = bgColor,
        border = BorderStroke(1.dp, glow.cardBorder),
        modifier = modifier.fillMaxWidth()
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1.22f)
                    .clip(MaterialTheme.shapes.medium)
                    .clipToBounds()
                    .background(bgColor)
                    .pointerInput(schematic.id) {
                        detectTransformGestures { _, panChange, zoomChange, _ ->
                            val newZoom = (zoom * zoomChange).coerceIn(0.85f, 3.0f)
                            zoom = newZoom
                            val maxOffset = 220f * newZoom
                            pan = Offset(
                                x = (pan.x + panChange.x).coerceIn(-maxOffset, maxOffset),
                                y = (pan.y + panChange.y).coerceIn(-maxOffset, maxOffset)
                            )
                        }
                    }
                    .semantics {
                        contentDescription = "Schéma vectoriel normalisé : ${schematic.title}"
                    }
                    .testTag("technical_schematic_canvas")
            ) {
                val w = size.width
                val h = size.height
                withTransform({
                    translate(left = pan.x, top = pan.y)
                    scale(scaleX = zoom, scaleY = zoom, pivot = Offset(w / 2f, h / 2f))
                }) {
                    drawTechnicalSchematic(
                        schematic = schematic,
                        bgColor = bgColor,
                        gridMinor = gridMinor,
                        gridMajor = gridMajor,
                        strokeColor = strokeColor,
                        accentColor = accentColor,
                        labelColor = labelColor,
                        compact = false
                    )
                }
            }

            // Accessible zoom controls (48.dp minimum touch targets)
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(6.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                    border = BorderStroke(1.dp, glow.cardBorder.copy(alpha = 0.7f))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { zoom = (zoom - 0.25f).coerceAtLeast(0.85f) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("schematic_zoom_out")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Remove,
                                contentDescription = "Réduire le zoom",
                                tint = glow.neonAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Text(
                            text = "${(zoom * 100).toInt()}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        IconButton(
                            onClick = { zoom = (zoom + 0.25f).coerceAtMost(3.0f) },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("schematic_zoom_in")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Add,
                                contentDescription = "Agrandir le zoom",
                                tint = glow.neonAccent,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = {
                                zoom = 1f
                                pan = Offset.Zero
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("schematic_zoom_reset")
                        ) {
                            Icon(
                                imageVector = Icons.Default.CenterFocusStrong,
                                contentDescription = "Réinitialiser la vue",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Shared pure vector renderer used by the interactive viewer, gallery thumbnails,
 * and automated visual preview rendering tests.
 */
internal fun DrawScope.drawTechnicalSchematic(
    schematic: TechnicalSchematicSpec,
    bgColor: Color,
    gridMinor: Color,
    gridMajor: Color,
    strokeColor: Color,
    accentColor: Color,
    labelColor: Color,
    compact: Boolean = false
) {
    val w = size.width
    val h = size.height
    val baseR = min(w, h) * 0.068f
    val strokeWidth = if (compact) (baseR * 0.14f).coerceIn(1.2f, 2.4f) else (baseR * 0.095f).coerceIn(2f, 4.2f)
    val fillColor = bgColor

    // 1. Blueprint background & drafting grid
    drawRect(color = bgColor, topLeft = Offset.Zero, size = Size(w, h))
    drawBlueprintGrid(w, h, gridMinor, gridMajor, compact)

    // 2. Crisp drafting border frame
    drawRect(
        color = gridMajor.copy(alpha = 0.55f),
        topLeft = Offset(if (compact) 3f else 8f, if (compact) 3f else 8f),
        size = Size(w - if (compact) 6f else 16f, h - if (compact) 6f else 16f),
        style = Stroke(width = if (compact) 1f else 1.5f)
    )

    // Precompute node pixel centers
    val nodeMap = schematic.nodes.associateBy { it.instanceId }
    val nodeCenters = schematic.nodes.associate { node ->
        node.instanceId to Offset(node.x * w, node.y * h)
    }

    // 3. Orthogonal conductors / pipes / mechanical axes
    schematic.wires.forEach { wire ->
        val fromNode = nodeMap[wire.fromNodeId] ?: return@forEach
        val toNode = nodeMap[wire.toNodeId] ?: return@forEach
        val fromSpec = TechnicalSymbolCatalog.getSymbol(fromNode.symbolId)
        val toSpec = TechnicalSymbolCatalog.getSymbol(toNode.symbolId)
        val fromPin = fromSpec.pins.getOrNull(wire.fromPinIndex) ?: return@forEach
        val toPin = toSpec.pins.getOrNull(wire.toPinIndex) ?: return@forEach

        val fromCenter = nodeCenters.getValue(fromNode.instanceId)
        val toCenter = nodeCenters.getValue(toNode.instanceId)
        val startPt = computeRotatedPin(fromCenter.x, fromCenter.y, baseR * fromNode.scale, fromPin, fromNode.rotationDeg)
        val endPt = computeRotatedPin(toCenter.x, toCenter.y, baseR * toNode.scale, toPin, toNode.rotationDeg)

        val points = buildList {
            add(startPt)
            wire.waypoints.forEach { (wx, wy) -> add(Offset(wx * w, wy * h)) }
            add(endPt)
        }

        val (wireColor, dashEffect, widthMult) = wireStyleProps(wire.style, accentColor, strokeColor, compact)
        val path = Path().apply {
            moveTo(points.first().x, points.first().y)
            for (i in 1 until points.size) {
                lineTo(points[i].x, points[i].y)
            }
        }
        drawPath(
            path = path,
            color = wireColor,
            style = Stroke(
                width = (strokeWidth * widthMult).coerceAtLeast(if (compact) 1.1f else 1.8f),
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
                pathEffect = dashEffect
            )
        )

        if (!compact && wire.drawArrowEnd && points.size >= 2) {
            val prev = points[points.size - 2]
            val tip = points.last()
            val mid = Offset(
                x = prev.x + (tip.x - prev.x) * 0.62f,
                y = prev.y + (tip.y - prev.y) * 0.62f
            )
            drawMiniArrow(prev, mid, wireColor, strokeWidth * 0.92f)
        }
        if (wire.junctionStart) {
            drawCircle(wireColor, strokeWidth * 1.8f, startPt)
        }
        if (wire.junctionEnd) {
            drawCircle(wireColor, strokeWidth * 1.8f, endPt)
        }
        if (!compact && wire.label.isNotBlank() && points.size >= 2) {
            val midIdx = points.size / 2
            val pA = points[midIdx - 1]
            val pB = points[midIdx]
            val isVertical = kotlin.math.abs(pA.x - pB.x) < 12f
            val lx = if (isVertical) (pA.x + pB.x) / 2f + baseR * 0.92f else (pA.x + pB.x) / 2f
            val ly = if (isVertical) (pA.y + pB.y) / 2f else (pA.y + pB.y) / 2f - baseR * 0.36f
            drawPillText(
                text = wire.label,
                x = lx,
                y = ly,
                textSizePx = baseR * 0.32f,
                color = wireColor,
                bgColor = bgColor.copy(alpha = 0.90f),
                bold = true
            )
        }
    }

    // 4. Standardized vector symbols + designators
    schematic.nodes.forEach { node ->
        val center = nodeCenters.getValue(node.instanceId)
        val r = baseR * node.scale
        drawStandardSymbol(
            symbolId = node.symbolId,
            cx = center.x,
            cy = center.y,
            r = r,
            strokeColor = strokeColor,
            accentColor = accentColor,
            fillColor = fillColor,
            labelColor = labelColor,
            strokeWidth = strokeWidth,
            rotationDeg = node.rotationDeg
        )

        if (!compact) {
            val showDesignator = node.symbolId != TechnicalSymbolId.WALL_SECTION &&
                node.symbolId != TechnicalSymbolId.DIMENSION_LINE
            if (showDesignator && node.designator.isNotBlank()) {
                val dx = when (node.symbolId) {
                    TechnicalSymbolId.LED -> -r * 0.98f
                    TechnicalSymbolId.COMPRESSOR -> -r * 0.88f
                    else -> r * 0.92f
                }
                val dy = when (node.symbolId) {
                    TechnicalSymbolId.LED -> -r * 0.78f
                    TechnicalSymbolId.COMPRESSOR -> -r * 0.78f
                    else -> -r * 0.74f
                }
                drawCenteredText(
                    text = node.designator,
                    x = center.x + dx,
                    y = center.y + dy,
                    textSizePx = baseR * 0.36f,
                    color = accentColor,
                    bold = true
                )
            }
            if (node.label.isNotBlank()) {
                val labelY = when (node.symbolId) {
                    TechnicalSymbolId.DIMENSION_LINE -> center.y - baseR * 0.42f
                    TechnicalSymbolId.WALL_SECTION -> center.y - r * 0.42f
                    else -> center.y + r * 1.24f
                }
                if (node.symbolId != TechnicalSymbolId.WALL_SECTION) {
                    drawPillText(
                        text = node.label,
                        x = center.x,
                        y = labelY,
                        textSizePx = baseR * 0.31f,
                        color = labelColor,
                        bgColor = bgColor.copy(alpha = 0.86f),
                        bold = node.symbolId == TechnicalSymbolId.DIMENSION_LINE
                    )
                }
            }
        }
    }

    // 5. Schematic annotations
    if (!compact) {
        schematic.annotations.forEach { ann ->
            val (textColor, sizeMult, isBold) = when (ann.style) {
                AnnotationStyle.HEADER -> Triple(accentColor, 0.40f, true)
                AnnotationStyle.DIMENSION -> Triple(strokeColor, 0.36f, true)
                AnnotationStyle.ZONE -> Triple(labelColor.copy(alpha = 0.90f), 0.34f, true)
                AnnotationStyle.FLOW_LABEL -> Triple(labelColor, 0.31f, false)
            }
            drawCenteredText(
                text = ann.text,
                x = ann.x * w,
                y = ann.y * h,
                textSizePx = baseR * sizeMult,
                color = textColor,
                bold = isBold
            )
        }
    }
}

private fun DrawScope.drawBlueprintGrid(
    w: Float,
    h: Float,
    minorColor: Color,
    majorColor: Color,
    compact: Boolean
) {
    val step = min(w, h) / (if (compact) 8f else 14f)
    var x = 0f
    var idx = 0
    while (x <= w) {
        val isMajor = idx % 4 == 0
        drawLine(if (isMajor) majorColor else minorColor, Offset(x, 0f), Offset(x, h), if (isMajor) 1.2f else 0.7f)
        x += step
        idx++
    }
    var y = 0f
    idx = 0
    while (y <= h) {
        val isMajor = idx % 4 == 0
        drawLine(if (isMajor) majorColor else minorColor, Offset(0f, y), Offset(w, y), if (isMajor) 1.2f else 0.7f)
        y += step
        idx++
    }
}

private fun wireStyleProps(
    style: WireStyle,
    accentColor: Color,
    strokeColor: Color,
    compact: Boolean
): Triple<Color, PathEffect?, Float> {
    val scale = if (compact) 0.55f else 1f
    return when (style) {
        WireStyle.POWER_LINE -> Triple(Color(0xFFFFA726), null, 1.15f)
        WireStyle.CONTROL_LINE -> Triple(accentColor, null, 0.95f)
        WireStyle.NEUTRAL_LINE -> Triple(
            Color(0xFF4FC3F7),
            PathEffect.dashPathEffect(floatArrayOf(12f * scale, 7f * scale)),
            0.95f
        )
        WireStyle.PE_LINE -> Triple(
            Color(0xFF81C784),
            PathEffect.dashPathEffect(floatArrayOf(14f * scale, 6f * scale, 4f * scale, 6f * scale)),
            1.0f
        )
        WireStyle.SIGNAL_LINE -> Triple(accentColor, null, 0.9f)
        WireStyle.PIPE_COLD -> Triple(Color(0xFF4FC3F7), null, 1.25f)
        WireStyle.PIPE_HOT -> Triple(Color(0xFFFF8A65), null, 1.25f)
        WireStyle.PIPE_REFRIG_HP -> Triple(Color(0xFFFF7043), null, 1.25f)
        WireStyle.PIPE_REFRIG_LP -> Triple(accentColor, null, 1.25f)
        WireStyle.MECHANICAL_AXIS -> Triple(
            strokeColor.copy(alpha = 0.85f),
            PathEffect.dashPathEffect(floatArrayOf(16f * scale, 6f * scale, 4f * scale, 6f * scale)),
            0.95f
        )
        WireStyle.DIMENSION -> Triple(strokeColor.copy(alpha = 0.7f), null, 0.75f)
    }
}

package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import com.example.model.SymbolPin
import com.example.model.TechnicalSymbolId
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Computes the exact pixel coordinate of a normalized pin after node scaling and rotation.
 */
internal fun computeRotatedPin(
    cx: Float,
    cy: Float,
    r: Float,
    pin: SymbolPin,
    rotationDeg: Float
): Offset {
    if (rotationDeg == 0f) {
        return Offset(cx + pin.dx * r, cy + pin.dy * r)
    }
    val rad = rotationDeg * (PI / 180.0)
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    val rx = pin.dx * c - pin.dy * s
    val ry = pin.dx * s + pin.dy * c
    return Offset(cx + rx * r, cy + ry * r)
}

/**
 * Draws the exact standardized vector geometry (IEC 60617 / ISO 128 / ISO 1219 /
 * ISO 7519 / ISO 14617 / NF C 15-100) for all 37 symbols in [TechnicalSymbolId].
 * All coordinates are expressed relative to center `(cx, cy)` and half-size `r`.
 */
internal fun DrawScope.drawStandardSymbol(
    symbolId: TechnicalSymbolId,
    cx: Float,
    cy: Float,
    r: Float,
    strokeColor: Color,
    accentColor: Color,
    fillColor: Color,
    labelColor: Color,
    strokeWidth: Float,
    rotationDeg: Float = 0f
) {
    fun strokeOf(mult: Float = 1f) = Stroke(
        width = (strokeWidth * mult).coerceAtLeast(1f),
        cap = StrokeCap.Round,
        join = StrokeJoin.Round
    )

    val stroke = strokeOf(1f)
    val thinStroke = strokeOf(0.65f)
    val dashStroke = Stroke(
        width = (strokeWidth * 0.6f).coerceAtLeast(1f),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * 0.22f, r * 0.14f, r * 0.05f, r * 0.14f))
    )

    rotate(degrees = rotationDeg, pivot = Offset(cx, cy)) {
        when (symbolId) {
            // ==================== ÉLECTROTECHNIQUE (11) ====================
            TechnicalSymbolId.LAMP -> {
                val rad = r * 0.64f
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - rad), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx, cy + rad), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, rad, Offset(cx, cy))
                drawCircle(strokeColor, rad, Offset(cx, cy), style = stroke)
                val d = rad * 0.7071f
                drawLine(accentColor, Offset(cx - d, cy - d), Offset(cx + d, cy + d), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - d, cy + d), Offset(cx + d, cy - d), strokeWidth, StrokeCap.Round)
            }

            TechnicalSymbolId.SWITCH_SPST -> {
                val contactR = r * 0.14f
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - r * 0.42f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx, cy + r * 0.42f), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, contactR, Offset(cx, cy - r * 0.42f))
                drawCircle(strokeColor, contactR, Offset(cx, cy - r * 0.42f), style = stroke)
                drawCircle(fillColor, contactR, Offset(cx, cy + r * 0.42f))
                drawCircle(strokeColor, contactR, Offset(cx, cy + r * 0.42f), style = stroke)
                drawLine(accentColor, Offset(cx, cy + r * 0.42f), Offset(cx + r * 0.46f, cy - r * 0.34f), strokeWidth * 1.15f, StrokeCap.Round)
            }

            TechnicalSymbolId.SWITCH_TWO_WAY -> {
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - r * 0.36f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r * 0.8f, cy + r), Offset(cx - r * 0.55f, cy + r * 0.34f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.8f, cy + r), Offset(cx + r * 0.55f, cy + r * 0.34f), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, r * 0.24f, Offset(cx, cy - r * 0.28f))
                drawCircle(strokeColor, r * 0.24f, Offset(cx, cy - r * 0.28f), style = stroke)
                drawLine(accentColor, Offset(cx - r * 0.16f, cy - r * 0.08f), Offset(cx - r * 0.55f, cy + r * 0.34f), strokeWidth * 1.1f, StrokeCap.Round)
                drawLine(accentColor, Offset(cx + r * 0.16f, cy - r * 0.08f), Offset(cx + r * 0.55f, cy + r * 0.34f), strokeWidth * 1.1f, StrokeCap.Round)
            }

            TechnicalSymbolId.SOCKET_OUTLET -> {
                // NF C 15-100: Semi-circle with earth pin line pointing up and dual phase/neutral tails
                val arcR = r * 0.52f
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - r * 0.34f), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.22f, cy - r * 0.34f), Offset(cx + r * 0.22f, cy - r * 0.34f), strokeWidth, StrokeCap.Round)
                drawArc(
                    color = strokeColor,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = false,
                    topLeft = Offset(cx - arcR, cy - r * 0.16f),
                    size = Size(arcR * 2f, arcR * 1.9f),
                    style = stroke
                )
                drawLine(strokeColor, Offset(cx - r * 0.5f, cy + r * 0.42f), Offset(cx - r * 0.5f, cy + r), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.5f, cy + r * 0.42f), Offset(cx + r * 0.5f, cy + r), strokeWidth, StrokeCap.Round)
            }

            TechnicalSymbolId.CIRCUIT_BREAKER -> {
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - r * 0.44f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx, cy + r * 0.44f), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
                // Cross at upper fixed contact (IEC 60617 breaker marker)
                val xSize = r * 0.19f
                val xCy = cy - r * 0.44f
                drawLine(accentColor, Offset(cx - xSize, xCy - xSize), Offset(cx + xSize, xCy + xSize), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - xSize, xCy + xSize), Offset(cx + xSize, xCy - xSize), strokeWidth, StrokeCap.Round)
                // Mobile oblique arm
                drawLine(strokeColor, Offset(cx, cy + r * 0.44f), Offset(cx - r * 0.38f, cy - r * 0.36f), strokeWidth * 1.15f, StrokeCap.Round)
                drawCircle(fillColor, r * 0.11f, Offset(cx, cy + r * 0.44f))
                drawCircle(strokeColor, r * 0.11f, Offset(cx, cy + r * 0.44f), style = thinStroke)
            }

            TechnicalSymbolId.CONTACTOR_COIL -> {
                val boxW = r * 1.24f
                val boxH = r * 0.88f
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - boxH / 2f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx, cy + boxH / 2f), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
                drawRect(fillColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH))
                drawRect(strokeColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH), style = stroke)
                drawCenteredText("KM", cx, cy, r * 0.46f, accentColor, bold = true)
            }

            TechnicalSymbolId.THERMAL_RELAY -> {
                val path = Path().apply {
                    moveTo(cx, cy - r)
                    lineTo(cx, cy - r * 0.46f)
                    lineTo(cx + r * 0.34f, cy - r * 0.46f)
                    lineTo(cx + r * 0.34f, cy + r * 0.04f)
                    lineTo(cx - r * 0.34f, cy + r * 0.04f)
                    lineTo(cx - r * 0.34f, cy + r * 0.46f)
                    lineTo(cx, cy + r * 0.46f)
                    lineTo(cx, cy + r)
                }
                drawPath(path, accentColor, style = stroke)
                drawRect(
                    color = strokeColor,
                    topLeft = Offset(cx - r * 0.56f, cy - r * 0.60f),
                    size = Size(r * 1.12f, r * 1.20f),
                    style = Stroke(
                        width = (strokeWidth * 0.65f).coerceAtLeast(1f),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * 0.14f, r * 0.10f))
                    )
                )
            }

            TechnicalSymbolId.MOTOR_3PH -> {
                val rad = r * 0.72f
                drawLine(strokeColor, Offset(cx - r * 0.6f, cy - r), Offset(cx - r * 0.42f, cy - rad * 0.78f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - rad), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.6f, cy - r), Offset(cx + r * 0.42f, cy - rad * 0.78f), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx + rad * 0.90f, cy + r * 0.30f), Offset(cx + r * 0.95f, cy + r * 0.30f), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, rad, Offset(cx, cy))
                drawCircle(strokeColor, rad, Offset(cx, cy), style = strokeOf(1.15f))
                drawCenteredText("M", cx, cy - r * 0.12f, r * 0.62f, accentColor, bold = true)
                drawCenteredText("3~", cx, cy + r * 0.36f, r * 0.32f, labelColor, bold = false)
            }

            TechnicalSymbolId.TRANSFORMER -> {
                val rad = r * 0.44f
                val sep = r * 0.28f
                drawLine(strokeColor, Offset(cx - r, cy - r * 0.4f), Offset(cx - sep - rad * 0.92f, cy - r * 0.4f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r, cy + r * 0.4f), Offset(cx - sep - rad * 0.92f, cy + r * 0.4f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + sep + rad * 0.92f, cy - r * 0.4f), Offset(cx + r, cy - r * 0.4f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + sep + rad * 0.92f, cy + r * 0.4f), Offset(cx + r, cy + r * 0.4f), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor.copy(alpha = 0.7f), rad, Offset(cx - sep, cy))
                drawCircle(strokeColor, rad, Offset(cx - sep, cy), style = stroke)
                drawCircle(fillColor.copy(alpha = 0.5f), rad, Offset(cx + sep, cy))
                drawCircle(accentColor, rad, Offset(cx + sep, cy), style = stroke)
            }

            TechnicalSymbolId.FUSE -> {
                val boxW = r * 0.68f
                val boxH = r * 1.16f
                drawRect(fillColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH))
                drawRect(strokeColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH), style = stroke)
                // Continuous axial conductor through the fuse cartridge (IEC 60617 S00605)
                drawLine(accentColor, Offset(cx, cy - r), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
            }

            TechnicalSymbolId.EARTH_GROUND -> {
                drawLine(accentColor, Offset(cx, cy - r), Offset(cx, cy + r * 0.08f), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.72f, cy + r * 0.08f), Offset(cx + r * 0.72f, cy + r * 0.08f), strokeWidth * 1.15f, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.46f, cy + r * 0.40f), Offset(cx + r * 0.46f, cy + r * 0.40f), strokeWidth * 1.05f, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.22f, cy + r * 0.72f), Offset(cx + r * 0.22f, cy + r * 0.72f), strokeWidth, StrokeCap.Round)
            }

            // ==================== ÉLECTRONIQUE (6) ====================
            TechnicalSymbolId.RESISTOR -> {
                val boxW = r * 1.24f
                val boxH = r * 0.48f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - boxW / 2f, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + boxW / 2f, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawRect(fillColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH))
                drawRect(accentColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH), style = stroke)
            }

            TechnicalSymbolId.CAPACITOR -> {
                val gap = r * 0.16f
                val halfH = r * 0.56f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - gap, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + gap, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - gap, cy - halfH), Offset(cx - gap, cy + halfH), strokeWidth * 1.35f, StrokeCap.Round)
                drawLine(accentColor, Offset(cx + gap, cy - halfH), Offset(cx + gap, cy + halfH), strokeWidth * 1.35f, StrokeCap.Round)
            }

            TechnicalSymbolId.DIODE -> {
                drawDiodeCore(cx, cy, r, strokeColor, accentColor, strokeWidth, stroke)
            }

            TechnicalSymbolId.LED -> {
                drawDiodeCore(cx, cy, r, strokeColor, accentColor, strokeWidth, stroke)
                drawMiniArrow(Offset(cx - r * 0.10f, cy - r * 0.48f), Offset(cx + r * 0.28f, cy - r * 0.90f), accentColor, strokeWidth * 0.85f)
                drawMiniArrow(Offset(cx + r * 0.18f, cy - r * 0.34f), Offset(cx + r * 0.56f, cy - r * 0.76f), accentColor, strokeWidth * 0.85f)
            }

            TechnicalSymbolId.NPN_TRANSISTOR -> {
                val envR = r * 0.72f
                drawCircle(fillColor, envR, Offset(cx, cy))
                drawCircle(strokeColor, envR, Offset(cx, cy), style = thinStroke)
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - r * 0.24f, cy), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.24f, cy - r * 0.46f), Offset(cx - r * 0.24f, cy + r * 0.46f), strokeWidth * 1.3f, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r * 0.24f, cy - r * 0.20f), Offset(cx + r * 0.35f, cy - r * 0.58f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.35f, cy - r * 0.58f), Offset(cx + r * 0.35f, cy - r), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r * 0.24f, cy + r * 0.20f), Offset(cx + r * 0.35f, cy + r * 0.58f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.35f, cy + r * 0.58f), Offset(cx + r * 0.35f, cy + r), strokeWidth, StrokeCap.Round)
                drawMiniArrow(Offset(cx + r * 0.04f, cy + r * 0.38f), Offset(cx + r * 0.35f, cy + r * 0.58f), accentColor, strokeWidth * 0.9f)
            }

            TechnicalSymbolId.IC_OPAMP -> {
                val tri = Path().apply {
                    moveTo(cx - r * 0.70f, cy - r * 0.78f)
                    lineTo(cx - r * 0.70f, cy + r * 0.78f)
                    lineTo(cx + r * 0.72f, cy)
                    close()
                }
                drawLine(strokeColor, Offset(cx - r, cy - r * 0.45f), Offset(cx - r * 0.70f, cy - r * 0.45f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r, cy + r * 0.45f), Offset(cx - r * 0.70f, cy + r * 0.45f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.72f, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawPath(tri, fillColor)
                drawPath(tri, accentColor, style = stroke)
                drawCenteredText("−", cx - r * 0.44f, cy - r * 0.34f, r * 0.44f, labelColor, bold = true)
                drawCenteredText("+", cx - r * 0.44f, cy + r * 0.36f, r * 0.44f, accentColor, bold = true)
            }

            // ==================== ARCHITECTURE ET BÂTIMENT (6) ====================
            TechnicalSymbolId.WALL_SECTION -> {
                val left = cx - r
                val right = cx + r
                val top = cy - r * 0.24f
                val bottom = cy + r * 0.24f
                drawRect(fillColor, Offset(left, top), Size(right - left, bottom - top))
                drawRect(strokeColor, Offset(left, top), Size(right - left, bottom - top), style = strokeOf(1.15f))
                val h = bottom - top
                val step = r * 0.28f
                var hx = left - h
                while (hx < right) {
                    val x1 = hx.coerceAtLeast(left)
                    val y1 = if (hx < left) bottom - (left - hx) else bottom
                    val x2 = (hx + h).coerceAtMost(right)
                    val y2 = top + ((hx + h) - x2)
                    if (x2 > x1) {
                        drawLine(accentColor.copy(alpha = 0.72f), Offset(x1, y1), Offset(x2, y2), strokeWidth * 0.6f)
                    }
                    hx += step
                }
            }

            TechnicalSymbolId.DOOR_SWING -> {
                val left = cx - r * 0.68f
                val right = cx + r * 0.68f
                val leafLen = right - left
                val arcR = leafLen * 0.68f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(left, cy), strokeWidth * 1.25f, StrokeCap.Round)
                drawLine(strokeColor, Offset(right, cy), Offset(cx + r, cy), strokeWidth * 1.25f, StrokeCap.Round)
                drawLine(accentColor, Offset(left, cy), Offset(left, cy - arcR), strokeWidth * 1.15f, StrokeCap.Round)
                drawArc(
                    color = accentColor.copy(alpha = 0.85f),
                    startAngle = -90f,
                    sweepAngle = 90f,
                    useCenter = false,
                    topLeft = Offset(left - arcR, cy - arcR),
                    size = Size(arcR * 2f, arcR * 2f),
                    style = thinStroke
                )
            }

            TechnicalSymbolId.WINDOW_PLAN -> {
                val left = cx - r * 0.76f
                val right = cx + r * 0.76f
                val halfH = r * 0.24f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(left, cy), strokeWidth * 1.25f, StrokeCap.Round)
                drawLine(strokeColor, Offset(right, cy), Offset(cx + r, cy), strokeWidth * 1.25f, StrokeCap.Round)
                drawRect(fillColor, Offset(left, cy - halfH), Size(right - left, halfH * 2f))
                drawRect(strokeColor, Offset(left, cy - halfH), Size(right - left, halfH * 2f), style = thinStroke)
                drawLine(accentColor, Offset(left, cy - r * 0.06f), Offset(right, cy - r * 0.06f), strokeWidth * 0.7f)
                drawLine(accentColor, Offset(left, cy + r * 0.06f), Offset(right, cy + r * 0.06f), strokeWidth * 0.7f)
            }

            TechnicalSymbolId.STAIRCASE -> {
                val left = cx - r * 0.56f
                val top = cy - r * 0.82f
                val w = r * 1.12f
                val h = r * 1.64f
                drawRect(fillColor, Offset(left, top), Size(w, h))
                drawRect(strokeColor, Offset(left, top), Size(w, h), style = stroke)
                val treads = 6
                for (i in 1 until treads) {
                    val ty = top + h * i / treads
                    drawLine(strokeColor, Offset(left, ty), Offset(left + w, ty), strokeWidth * 0.65f)
                }
                drawLine(accentColor, Offset(cx, top + h - r * 0.14f), Offset(cx, top + r * 0.20f), strokeWidth, StrokeCap.Round)
                drawMiniArrow(Offset(cx, top + r * 0.48f), Offset(cx, top + r * 0.16f), accentColor, strokeWidth)
                drawCircle(accentColor, r * 0.09f, Offset(cx, top + h - r * 0.14f))
            }

            TechnicalSymbolId.DIMENSION_LINE -> {
                val left = cx - r
                val right = cx + r
                val tick = r * 0.22f
                drawLine(strokeColor, Offset(left, cy - r * 0.42f), Offset(left, cy + r * 0.42f), strokeWidth * 0.75f)
                drawLine(strokeColor, Offset(right, cy - r * 0.42f), Offset(right, cy + r * 0.42f), strokeWidth * 0.75f)
                drawLine(accentColor, Offset(left, cy), Offset(right, cy), strokeWidth * 0.9f)
                drawLine(accentColor, Offset(left - tick * 0.6f, cy + tick * 0.7f), Offset(left + tick * 0.6f, cy - tick * 0.7f), strokeWidth * 1.1f)
                drawLine(accentColor, Offset(right - tick * 0.6f, cy + tick * 0.7f), Offset(right + tick * 0.6f, cy - tick * 0.7f), strokeWidth * 1.1f)
            }

            TechnicalSymbolId.SANITARY_FIXTURE -> {
                drawLine(strokeColor, Offset(cx, cy - r), Offset(cx, cy - r * 0.56f), strokeWidth * 0.9f)
                drawLine(strokeColor, Offset(cx, cy + r * 0.56f), Offset(cx, cy + r), strokeWidth * 0.9f)
                drawRoundRect(
                    color = fillColor,
                    topLeft = Offset(cx - r * 0.62f, cy - r * 0.56f),
                    size = Size(r * 1.24f, r * 1.12f),
                    cornerRadius = CornerRadius(r * 0.34f, r * 0.34f)
                )
                drawRoundRect(
                    color = strokeColor,
                    topLeft = Offset(cx - r * 0.62f, cy - r * 0.56f),
                    size = Size(r * 1.24f, r * 1.12f),
                    cornerRadius = CornerRadius(r * 0.34f, r * 0.34f),
                    style = stroke
                )
                drawCircle(accentColor, r * 0.14f, Offset(cx, cy + r * 0.08f), style = thinStroke)
                drawLine(accentColor, Offset(cx, cy - r * 0.56f), Offset(cx, cy - r * 0.22f), strokeWidth * 1.1f, StrokeCap.Round)
            }

            // ==================== MÉCANIQUE (5) ====================
            TechnicalSymbolId.GEAR_SPUR -> {
                val outerR = r * 0.78f
                val pitchR = r * 0.63f
                val innerR = r * 0.24f
                val teeth = 10
                val toothPath = Path()
                for (i in 0 until teeth * 4) {
                    val angle = i * (2.0 * PI / (teeth * 4))
                    val rad = if (i % 4 == 1 || i % 4 == 2) outerR else r * 0.53f
                    val px = cx + (cos(angle) * rad).toFloat()
                    val py = cy + (sin(angle) * rad).toFloat()
                    if (i == 0) toothPath.moveTo(px, py) else toothPath.lineTo(px, py)
                }
                toothPath.close()
                drawPath(toothPath, fillColor)
                drawPath(toothPath, strokeColor, style = strokeOf(0.9f))
                drawCircle(accentColor, pitchR, Offset(cx, cy), style = dashStroke)
                drawCircle(strokeColor, innerR, Offset(cx, cy), style = strokeOf(0.9f))
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx + r, cy), strokeWidth * 0.55f)
            }

            TechnicalSymbolId.BEARING -> {
                val left = cx - r * 0.72f
                val top = cy - r * 0.58f
                val w = r * 1.44f
                val h = r * 1.16f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(left, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(left + w, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawRect(fillColor, Offset(left, top), Size(w, h))
                drawRect(strokeColor, Offset(left, top), Size(w, h), style = stroke)
                drawLine(strokeColor, Offset(left, cy - r * 0.22f), Offset(left + w, cy - r * 0.22f), strokeWidth * 0.75f)
                drawLine(strokeColor, Offset(left, cy + r * 0.22f), Offset(left + w, cy + r * 0.22f), strokeWidth * 0.75f)
                drawCircle(accentColor, r * 0.16f, Offset(cx, cy - r * 0.40f), style = thinStroke)
                drawCircle(accentColor, r * 0.16f, Offset(cx, cy + r * 0.40f), style = thinStroke)
            }

            TechnicalSymbolId.SHAFT -> {
                val h = r * 0.52f
                drawRect(fillColor, Offset(cx - r * 0.85f, cy - h / 2f), Size(r * 1.7f, h))
                drawRect(strokeColor, Offset(cx - r * 0.85f, cy - h / 2f), Size(r * 1.7f, h), style = stroke)
                drawLine(
                    color = accentColor,
                    start = Offset(cx - r, cy),
                    end = Offset(cx + r, cy),
                    strokeWidth = (strokeWidth * 0.7f).coerceAtLeast(1f),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(r * 0.28f, r * 0.12f, r * 0.06f, r * 0.12f))
                )
            }

            TechnicalSymbolId.SPRING_COIL -> {
                val path = Path().apply {
                    moveTo(cx - r, cy)
                    lineTo(cx - r * 0.72f, cy)
                    lineTo(cx - r * 0.54f, cy - r * 0.46f)
                    lineTo(cx - r * 0.30f, cy + r * 0.46f)
                    lineTo(cx - r * 0.06f, cy - r * 0.46f)
                    lineTo(cx + r * 0.18f, cy + r * 0.46f)
                    lineTo(cx + r * 0.42f, cy - r * 0.46f)
                    lineTo(cx + r * 0.64f, cy + r * 0.46f)
                    lineTo(cx + r * 0.76f, cy)
                    lineTo(cx + r, cy)
                }
                drawLine(strokeColor, Offset(cx - r * 0.74f, cy - r * 0.56f), Offset(cx - r * 0.74f, cy + r * 0.56f), strokeWidth * 1.15f)
                drawLine(strokeColor, Offset(cx + r * 0.76f, cy - r * 0.56f), Offset(cx + r * 0.76f, cy + r * 0.56f), strokeWidth * 1.15f)
                drawPath(path, accentColor, style = stroke)
            }

            TechnicalSymbolId.BOLT_FASTENER -> {
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - r * 0.68f, cy), strokeWidth * 0.75f)
                drawRect(fillColor, Offset(cx - r * 0.68f, cy - r * 0.48f), Size(r * 0.42f, r * 0.96f))
                drawRect(strokeColor, Offset(cx - r * 0.68f, cy - r * 0.48f), Size(r * 0.42f, r * 0.96f), style = stroke)
                drawLine(strokeColor, Offset(cx - r * 0.68f, cy - r * 0.22f), Offset(cx - r * 0.26f, cy - r * 0.22f), strokeWidth * 0.65f)
                drawLine(strokeColor, Offset(cx - r * 0.68f, cy + r * 0.22f), Offset(cx - r * 0.26f, cy + r * 0.22f), strokeWidth * 0.65f)
                drawRect(fillColor, Offset(cx - r * 0.26f, cy - r * 0.24f), Size(r * 1.08f, r * 0.48f))
                drawRect(strokeColor, Offset(cx - r * 0.26f, cy - r * 0.24f), Size(r * 1.08f, r * 0.48f), style = stroke)
                drawLine(accentColor, Offset(cx + r * 0.14f, cy - r * 0.16f), Offset(cx + r * 0.82f, cy - r * 0.16f), strokeWidth * 0.65f)
                drawLine(accentColor, Offset(cx + r * 0.14f, cy + r * 0.16f), Offset(cx + r * 0.82f, cy + r * 0.16f), strokeWidth * 0.65f)
                drawLine(accentColor, Offset(cx + r * 0.82f, cy), Offset(cx + r, cy), strokeWidth * 0.65f)
            }

            // ==================== PLOMBERIE (5) ====================
            TechnicalSymbolId.PIPE_LINE -> {
                val h = r * 0.34f
                drawLine(strokeColor, Offset(cx - r, cy - h / 2f), Offset(cx + r, cy - h / 2f), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx - r, cy + h / 2f), Offset(cx + r, cy + h / 2f), strokeWidth, StrokeCap.Round)
                drawMiniArrow(Offset(cx - r * 0.42f, cy), Offset(cx + r * 0.44f, cy), accentColor, strokeWidth)
            }

            TechnicalSymbolId.VALVE_GATE -> {
                val leftTri = Path().apply {
                    moveTo(cx - r * 0.56f, cy - r * 0.40f)
                    lineTo(cx - r * 0.56f, cy + r * 0.40f)
                    lineTo(cx, cy)
                    close()
                }
                val rightTri = Path().apply {
                    moveTo(cx + r * 0.56f, cy - r * 0.40f)
                    lineTo(cx + r * 0.56f, cy + r * 0.40f)
                    lineTo(cx, cy)
                    close()
                }
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - r * 0.56f, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.56f, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawPath(leftTri, fillColor)
                drawPath(rightTri, fillColor)
                drawPath(leftTri, strokeColor, style = stroke)
                drawPath(rightTri, strokeColor, style = stroke)
                drawLine(accentColor, Offset(cx, cy), Offset(cx, cy - r * 0.66f), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.40f, cy - r * 0.66f), Offset(cx + r * 0.40f, cy - r * 0.66f), strokeWidth * 1.3f, StrokeCap.Round)
            }

            TechnicalSymbolId.FAUCET_TAP -> {
                val spout = Path().apply {
                    moveTo(cx - r, cy - r * 0.15f)
                    lineTo(cx + r * 0.36f, cy - r * 0.15f)
                    quadraticTo(cx + r * 0.65f, cy - r * 0.15f, cx + r * 0.65f, cy + r * 0.25f)
                    lineTo(cx + r * 0.65f, cy + r * 0.62f)
                }
                drawPath(spout, strokeColor, style = strokeOf(1.25f))
                drawLine(accentColor, Offset(cx - r * 0.10f, cy - r * 0.15f), Offset(cx - r * 0.10f, cy - r * 0.68f), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.48f, cy - r * 0.68f), Offset(cx + r * 0.28f, cy - r * 0.68f), strokeWidth * 1.25f, StrokeCap.Round)
                drawCircle(accentColor, r * 0.10f, Offset(cx + r * 0.65f, cy + r * 0.84f))
            }

            TechnicalSymbolId.PUMP_CENTRIFUGAL -> {
                val rad = r * 0.68f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - rad, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + rad, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, rad, Offset(cx, cy))
                drawCircle(strokeColor, rad, Offset(cx, cy), style = strokeOf(1.1f))
                val tri = Path().apply {
                    moveTo(cx + rad * 0.82f, cy)
                    lineTo(cx - rad * 0.46f, cy - rad * 0.56f)
                    lineTo(cx - rad * 0.46f, cy + rad * 0.56f)
                    close()
                }
                drawPath(tri, accentColor)
            }

            TechnicalSymbolId.ELBOW_FITTING -> {
                val elbow = Path().apply {
                    moveTo(cx - r * 0.72f, cy)
                    lineTo(cx - r * 0.22f, cy)
                    quadraticTo(cx, cy, cx, cy + r * 0.22f)
                    lineTo(cx, cy + r * 0.72f)
                }
                drawPath(elbow, strokeColor, style = strokeOf(1.4f))
                drawLine(accentColor, Offset(cx - r, cy), Offset(cx - r * 0.72f, cy), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx, cy + r * 0.72f), Offset(cx, cy + r), strokeWidth, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - r * 0.72f, cy - r * 0.28f), Offset(cx - r * 0.72f, cy + r * 0.28f), strokeWidth * 1.1f)
                drawLine(accentColor, Offset(cx - r * 0.28f, cy + r * 0.72f), Offset(cx + r * 0.28f, cy + r * 0.72f), strokeWidth * 1.1f)
            }

            // ==================== FROID ET CLIMATISATION (4) ====================
            TechnicalSymbolId.COMPRESSOR -> {
                val rad = r * 0.68f
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - rad, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + rad, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawCircle(fillColor, rad, Offset(cx, cy))
                drawCircle(strokeColor, rad, Offset(cx, cy), style = strokeOf(1.1f))
                drawLine(accentColor, Offset(cx - rad * 0.56f, cy - rad * 0.80f), Offset(cx + rad * 0.90f, cy - rad * 0.24f), strokeWidth * 1.1f, StrokeCap.Round)
                drawLine(accentColor, Offset(cx - rad * 0.56f, cy + rad * 0.80f), Offset(cx + rad * 0.90f, cy + rad * 0.24f), strokeWidth * 1.1f, StrokeCap.Round)
            }

            TechnicalSymbolId.CONDENSER, TechnicalSymbolId.EVAPORATOR -> {
                val isCondenser = symbolId == TechnicalSymbolId.CONDENSER
                val coilColor = if (isCondenser) Color(0xFFFF8A65) else accentColor
                val boxW = r * 1.24f
                val boxH = r * 0.92f
                drawRect(fillColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH))
                drawRect(strokeColor, Offset(cx - boxW / 2f, cy - boxH / 2f), Size(boxW, boxH), style = stroke)
                val coil = Path().apply {
                    moveTo(cx - r, cy)
                    lineTo(cx - boxW / 2f, cy)
                    lineTo(cx - r * 0.34f, cy - r * 0.28f)
                    lineTo(cx - r * 0.08f, cy + r * 0.28f)
                    lineTo(cx + r * 0.18f, cy - r * 0.28f)
                    lineTo(cx + r * 0.44f, cy + r * 0.28f)
                    lineTo(cx + boxW / 2f, cy)
                    lineTo(cx + r, cy)
                }
                drawPath(coil, coilColor, style = strokeOf(1.05f))
                if (isCondenser) {
                    drawMiniArrow(Offset(cx, cy - boxH / 2f), Offset(cx, cy - r * 0.94f), coilColor, strokeWidth * 0.85f)
                } else {
                    drawMiniArrow(Offset(cx, cy - r * 0.94f), Offset(cx, cy - boxH / 2f), coilColor, strokeWidth * 0.85f)
                }
            }

            TechnicalSymbolId.EXPANSION_VALVE -> {
                val leftTri = Path().apply {
                    moveTo(cx - r * 0.58f, cy - r * 0.42f)
                    lineTo(cx - r * 0.58f, cy + r * 0.42f)
                    lineTo(cx, cy)
                    close()
                }
                val rightTri = Path().apply {
                    moveTo(cx + r * 0.58f, cy - r * 0.42f)
                    lineTo(cx + r * 0.58f, cy + r * 0.42f)
                    lineTo(cx, cy)
                    close()
                }
                drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - r * 0.58f, cy), strokeWidth, StrokeCap.Round)
                drawLine(strokeColor, Offset(cx + r * 0.58f, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
                drawPath(leftTri, fillColor)
                drawPath(rightTri, fillColor)
                drawPath(leftTri, strokeColor, style = stroke)
                drawPath(rightTri, strokeColor, style = stroke)
                drawLine(accentColor, Offset(cx, cy), Offset(cx, cy - r * 0.42f), strokeWidth * 0.85f)
                drawArc(
                    color = accentColor,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(cx - r * 0.30f, cy - r * 0.72f),
                    size = Size(r * 0.60f, r * 0.52f)
                )
                drawArc(
                    color = strokeColor,
                    startAngle = 180f,
                    sweepAngle = 180f,
                    useCenter = true,
                    topLeft = Offset(cx - r * 0.30f, cy - r * 0.72f),
                    size = Size(r * 0.60f, r * 0.52f),
                    style = thinStroke
                )
            }
        }
    }
}

private fun DrawScope.drawDiodeCore(
    cx: Float,
    cy: Float,
    r: Float,
    strokeColor: Color,
    accentColor: Color,
    strokeWidth: Float,
    stroke: Stroke
) {
    drawLine(strokeColor, Offset(cx - r, cy), Offset(cx - r * 0.36f, cy), strokeWidth, StrokeCap.Round)
    drawLine(strokeColor, Offset(cx + r * 0.36f, cy), Offset(cx + r, cy), strokeWidth, StrokeCap.Round)
    val tri = Path().apply {
        moveTo(cx - r * 0.36f, cy - r * 0.44f)
        lineTo(cx - r * 0.36f, cy + r * 0.44f)
        lineTo(cx + r * 0.36f, cy)
        close()
    }
    drawPath(tri, accentColor.copy(alpha = 0.25f))
    drawPath(tri, strokeColor, style = stroke)
    drawLine(accentColor, Offset(cx + r * 0.36f, cy - r * 0.46f), Offset(cx + r * 0.36f, cy + r * 0.46f), strokeWidth * 1.25f, StrokeCap.Round)
}

internal fun DrawScope.drawMiniArrow(
    start: Offset,
    end: Offset,
    color: Color,
    strokeWidth: Float,
    headLen: Float = strokeWidth * 3.4f
) {
    drawLine(color, start, end, strokeWidth, StrokeCap.Round)
    val dx = end.x - start.x
    val dy = end.y - start.y
    val len = hypot(dx, dy).coerceAtLeast(0.001f)
    val ux = dx / len
    val uy = dy / len
    val angle = 0.52f
    val c = cos(angle.toDouble()).toFloat()
    val s = sin(angle.toDouble()).toFloat()
    val left = Offset(end.x - (ux * c - uy * s) * headLen, end.y - (ux * s + uy * c) * headLen)
    val right = Offset(end.x - (ux * c + uy * s) * headLen, end.y - (-ux * s + uy * c) * headLen)
    drawLine(color, end, left, strokeWidth, StrokeCap.Round)
    drawLine(color, end, right, strokeWidth, StrokeCap.Round)
}

internal fun DrawScope.drawCenteredText(
    text: String,
    x: Float,
    y: Float,
    textSizePx: Float,
    color: Color,
    bold: Boolean = false
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        textSize = textSizePx.coerceAtLeast(7f)
        textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    val baseline = y - (paint.descent() + paint.ascent()) / 2f
    drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
}

internal fun DrawScope.drawPillText(
    text: String,
    x: Float,
    y: Float,
    textSizePx: Float,
    color: Color,
    bgColor: Color,
    bold: Boolean = false
) {
    val size = textSizePx.coerceAtLeast(8f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color.toArgb()
        textSize = size
        textAlign = Paint.Align.CENTER
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
    val textW = paint.measureText(text)
    val padX = size * 0.36f
    val padY = size * 0.22f
    val top = y - size * 0.55f - padY
    val bottom = y + size * 0.55f + padY
    drawRoundRect(
        color = bgColor,
        topLeft = Offset(x - textW / 2f - padX, top),
        size = Size(textW + padX * 2f, bottom - top),
        cornerRadius = CornerRadius(size * 0.30f, size * 0.30f)
    )
    val baseline = y - (paint.descent() + paint.ascent()) / 2f
    drawContext.canvas.nativeCanvas.drawText(text, x, baseline, paint)
}


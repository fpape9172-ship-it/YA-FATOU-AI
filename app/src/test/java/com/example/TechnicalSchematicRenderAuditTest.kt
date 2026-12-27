package com.example

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.example.data.TechnicalSymbolCatalog
import com.example.ui.components.drawTechnicalSchematic
import com.example.ui.theme.MintSecondary
import com.example.ui.theme.MintWhite
import com.example.ui.theme.NeonEmerald
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

/**
 * Renders all 7 standardized schematics through the exact same DrawScope vector engine
 * used in production Compose UI into real PNG previews under `build/schematic_previews/`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w360dp-h640dp-xhdpi")
class TechnicalSchematicRenderAuditTest {

    @Test
    fun renderAllSevenSchematicsAndVerifyNonEmptyBitmaps() {
        val outDir = File("build/schematic_previews").apply { mkdirs() }
        val width = 976
        val height = 800
        val density = Density(2f)
        val bgColor = Color(0xFF060E0A)
        val gridMinor = NeonEmerald.copy(alpha = 0.08f)
        val gridMajor = NeonEmerald.copy(alpha = 0.16f)

        TechnicalSymbolCatalog.schematics.forEachIndexed { idx, spec ->
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val androidCanvas = AndroidCanvas(bitmap)
            val composeCanvas = Canvas(androidCanvas)
            val drawScope = CanvasDrawScope()

            drawScope.draw(
                density = density,
                layoutDirection = LayoutDirection.Ltr,
                canvas = composeCanvas,
                size = Size(width.toFloat(), height.toFloat())
            ) {
                drawTechnicalSchematic(
                    schematic = spec,
                    bgColor = bgColor,
                    gridMinor = gridMinor,
                    gridMajor = gridMajor,
                    strokeColor = MintWhite,
                    accentColor = NeonEmerald,
                    labelColor = MintSecondary,
                    compact = false
                )
            }

            // Sample pixels to guarantee non-blank vector drawing
            val bgPixel = bitmap.getPixel(4, 4)
            var nonBgCount = 0
            for (y in 0 until height step 8) {
                for (x in 0 until width step 8) {
                    if (bitmap.getPixel(x, y) != bgPixel) nonBgCount++
                }
            }
            assertTrue("Rendered schematic ${spec.id} appears blank (nonBg=$nonBgCount)", nonBgCount > 200)

            val file = File(outDir, "0${idx + 1}_${spec.id}.png")
            FileOutputStream(file).use { out ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
            }
            assertTrue("PNG not written: ${file.absolutePath}", file.exists() && file.length() > 5000L)
            bitmap.recycle()
        }
    }
}

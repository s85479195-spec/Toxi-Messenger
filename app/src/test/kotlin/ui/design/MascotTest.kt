// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1700dp-xxhdpi")
class MascotTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `every piece is a cutout on real transparency`() {
        val options = BitmapFactory.Options().apply { inScaled = false }
        for (art in MascotArt.entries) {
            val bitmap = checkNotNull(BitmapFactory.decodeResource(rule.activity.resources, art.drawable, options)) {
                "$art does not load"
            }
            assertEquals(art.widthPx, bitmap.width, "$art width")
            assertEquals(art.heightPx, bitmap.height, "$art height")
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            fun alpha(x: Int, y: Int) = AndroidColor.alpha(pixels[y * bitmap.width + x])

            // No tile, box or halo: nothing at all reaches the border of the file.
            for (x in 0 until bitmap.width) {
                assertEquals(0, alpha(x, 0), "$art top border at $x")
                assertEquals(0, alpha(x, bitmap.height - 1), "$art bottom border at $x")
            }
            for (y in 0 until bitmap.height) {
                assertEquals(0, alpha(0, y), "$art left border at $y")
                assertEquals(0, alpha(bitmap.width - 1, y), "$art right border at $y")
            }
            val clear = pixels.count { AndroidColor.alpha(it) == 0 }.toDouble() / pixels.size
            val solid = pixels.count { AndroidColor.alpha(it) == 255 }.toDouble() / pixels.size
            assertTrue(clear >= 0.15, "$art: only ${(clear * 100).toInt()} % of the pixels are transparent")
            assertTrue(solid >= 0.25, "$art: only ${(solid * 100).toInt()} % of the pixels are opaque")
        }
    }

    @Test
    fun `a piece is never drawn above the size at which it stays sharp`() {
        for (art in MascotArt.entries) {
            // 1.5 times the pixels on a screen with 3 pixels per dp is half the pixel count in dp.
            assertEquals(maxOf(art.widthPx, art.heightPx) / 2f, art.maxSize.value, 0.01f, "$art")
            val huge = art.sizeFor(1000.dp)
            assertEquals(art.maxSize, maxOf(huge.width, huge.height), "$art")
            assertEquals(art.widthPx.toFloat() / art.heightPx, huge.width / huge.height, 0.001f, "$art proportions")
            assertEquals(24.dp, art.sizeFor(24.dp).let { maxOf(it.width, it.height) }, "$art small")
        }
        rule.setContent {
            ToxiTheme {
                Column {
                    Mascot(MascotArt.Box, size = 1000.dp, contentDescription = "too large")
                    Mascot(MascotArt.StickerHappy, size = 32.dp, contentDescription = "small")
                    Mascot(MascotArt.Search)
                }
            }
        }
        // Box is 122 x 166 px: at most 83 dp high.
        rule.onNodeWithContentDescription("too large").assertHeightIsEqualTo(83.dp).assertWidthIsEqualTo(61.dp)
        rule.onNodeWithContentDescription("small").assertWidthIsEqualTo(32.dp)
        // Without a description the picture is decoration and says nothing.
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .assertCountEquals(2)
    }

    @Test
    fun `the baghead draws a different face for every expression`() {
        val cell = 100
        rule.setContent {
            ToxiTheme {
                Surface(color = MaterialTheme.colorScheme.background) {
                    Column {
                        Row { BagheadExpression.entries.take(3).forEach { Baghead(it, size = cell.dp) } }
                        Row { BagheadExpression.entries.drop(3).forEach { Baghead(it, size = cell.dp) } }
                    }
                }
            }
        }
        rule.waitForIdle()
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        val px = (cell * rule.activity.resources.displayMetrics.density).toInt()
        // The content starts below the status bar; find it through the first node's position.
        val top = rule.onRoot().fetchSemanticsNode().positionInWindow.y.toInt()
        val background = bitmap.getPixel(bitmap.width - 1, top + 2 * px + 10)
        val faces = BagheadExpression.entries.mapIndexed { index, _ ->
            IntArray(px * px).also {
                bitmap.getPixels(it, 0, px, (index % 3) * px, top + (index / 3) * px, px, px)
            }
        }
        faces.forEachIndexed { index, face ->
            val drawn = face.count { it != background }.toDouble() / face.size
            assertTrue(drawn > 0.25, "${BagheadExpression.entries[index]} covers only ${(drawn * 100).toInt()} %")
        }
        for (a in faces.indices) {
            for (b in a + 1 until faces.size) {
                val differing = faces[a].indices.count { faces[a][it] != faces[b][it] }
                assertTrue(
                    differing > px * px / 400,
                    "${BagheadExpression.entries[a]} and ${BagheadExpression.entries[b]} look the same",
                )
            }
        }
        assertNotEquals(0, faces.size)
    }

    @Test
    fun `the baghead is decoration unless it is given a description`() {
        rule.setContent {
            ToxiTheme {
                Column {
                    Baghead(BagheadExpression.Sleeping, size = 48.dp, contentDescription = "Offline")
                    Baghead(BagheadExpression.Happy, size = 48.dp)
                }
            }
        }
        rule.onNodeWithContentDescription("Offline")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Image))
            .assertWidthIsEqualTo(48.dp)
        rule.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ContentDescription))
            .assertCountEquals(1)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `raster catalog in the dark theme`() = render("mascot-raster-dark") { RasterCatalog() }

    @Test
    fun `raster catalog in the light theme`() = render("mascot-raster-light") { RasterCatalog() }

    @Test
    @Config(qualifiers = "+night")
    fun `baghead catalog in the dark theme`() = render("mascot-baghead-dark") { BagheadCatalog() }

    @Test
    fun `baghead catalog in the light theme`() = render("mascot-baghead-light") { BagheadCatalog() }

    @Test
    @Config(qualifiers = "+night")
    fun `baghead catalog with another accent`() =
        render("mascot-baghead-dark-yellow", ToxiVariant.Yellow) { BagheadCatalog() }

    private fun render(name: String, variant: ToxiVariant = ToxiVariant.CyanMagenta, content: @Composable () -> Unit) {
        rule.setContent {
            ToxiTheme(variant) {
                // Screens put their content on a Surface, which sets the text colour.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Mascot").assertExists()
        saveScreenshot(rule.activity.window.decorView, name)
    }
}

@Composable
private fun RasterCatalog() {
    Column(Modifier.padding(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text("Mascot", style = MaterialTheme.typography.titleMedium)
        val logos = MascotArt.entries.filter { it.name.startsWith("Logo") }
        val stickers = MascotArt.entries.filter { it.name.startsWith("Sticker") }
        val pieces = MascotArt.entries - logos.toSet() - stickers.toSet()
        for (row in logos.chunked(2) + pieces.chunked(4) + stickers.chunked(4)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.Bottom) {
                for (art in row) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Mascot(art)
                        Text(
                            "${art.name.removePrefix("Sticker")} ${art.maxSize.value.toInt()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BagheadCatalog() {
    Column {
        Text("Mascot", style = MaterialTheme.typography.titleMedium)
        for (expression in BagheadExpression.entries) {
            Row {
                Baghead(expression, size = 240.dp)
                Column {
                    Baghead(expression, size = 160.dp)
                    Row(verticalAlignment = Alignment.Bottom) {
                        Baghead(expression, size = 96.dp)
                        Baghead(expression, size = 48.dp)
                        Text(expression.name, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

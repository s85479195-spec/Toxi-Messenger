// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.R
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.ToxiTheme
import java.io.File
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.xmlpull.v1.XmlPullParser

/** One icon of the family: the name of its drawable (`ic_tx_<name>`), its accessor and its mirroring. */
private class IconCase(val name: String, val mirrored: Boolean = false, val painter: @Composable () -> Painter)

// Mirrored icons point in the reading direction or show text or a speech bubble: see make_ui_icons.py.
private val icons = listOf(
    IconCase("alert") { ToxiIcons.Alert },
    IconCase("back", mirrored = true) { ToxiIcons.Back },
    IconCase("ban") { ToxiIcons.Ban },
    IconCase("bell") { ToxiIcons.Bell },
    IconCase("bell_off") { ToxiIcons.BellOff },
    IconCase("bookmark") { ToxiIcons.Bookmark },
    IconCase("camera") { ToxiIcons.Camera },
    IconCase("chat", mirrored = true) { ToxiIcons.Chat },
    IconCase("check") { ToxiIcons.Check },
    IconCase("check_double") { ToxiIcons.CheckDouble },
    IconCase("chevron_down") { ToxiIcons.ChevronDown },
    IconCase("chevron_right", mirrored = true) { ToxiIcons.ChevronRight },
    IconCase("chevron_up") { ToxiIcons.ChevronUp },
    IconCase("circle_check") { ToxiIcons.CircleCheck },
    IconCase("circle_minus") { ToxiIcons.CircleMinus },
    IconCase("circle_x") { ToxiIcons.CircleX },
    IconCase("clock") { ToxiIcons.Clock },
    IconCase("close") { ToxiIcons.Close },
    IconCase("copy") { ToxiIcons.Copy },
    IconCase("download") { ToxiIcons.Download },
    IconCase("edit") { ToxiIcons.Edit },
    IconCase("eye") { ToxiIcons.Eye },
    IconCase("eye_off") { ToxiIcons.EyeOff },
    IconCase("file", mirrored = true) { ToxiIcons.File },
    IconCase("folder") { ToxiIcons.Folder },
    IconCase("forward", mirrored = true) { ToxiIcons.Forward },
    IconCase("globe") { ToxiIcons.Globe },
    IconCase("home") { ToxiIcons.Home },
    IconCase("image") { ToxiIcons.Image },
    IconCase("info") { ToxiIcons.Info },
    IconCase("key") { ToxiIcons.Key },
    IconCase("link") { ToxiIcons.Link },
    IconCase("lock") { ToxiIcons.Lock },
    IconCase("log_out", mirrored = true) { ToxiIcons.LogOut },
    IconCase("menu") { ToxiIcons.Menu },
    IconCase("mic") { ToxiIcons.Mic },
    IconCase("mic_off") { ToxiIcons.MicOff },
    IconCase("moon") { ToxiIcons.Moon },
    IconCase("more_vertical") { ToxiIcons.MoreVertical },
    IconCase("music") { ToxiIcons.Music },
    IconCase("palette") { ToxiIcons.Palette },
    IconCase("paperclip") { ToxiIcons.Paperclip },
    IconCase("pause") { ToxiIcons.Pause },
    IconCase("phone") { ToxiIcons.Phone },
    IconCase("phone_off") { ToxiIcons.PhoneOff },
    IconCase("pin") { ToxiIcons.Pin },
    IconCase("play") { ToxiIcons.Play },
    IconCase("plus") { ToxiIcons.Plus },
    IconCase("qr_code") { ToxiIcons.QrCode },
    IconCase("qr_scan") { ToxiIcons.QrScan },
    IconCase("refresh") { ToxiIcons.Refresh },
    IconCase("reply", mirrored = true) { ToxiIcons.Reply },
    IconCase("search") { ToxiIcons.Search },
    IconCase("send", mirrored = true) { ToxiIcons.Send },
    IconCase("server") { ToxiIcons.Server },
    IconCase("settings") { ToxiIcons.Settings },
    IconCase("share") { ToxiIcons.Share },
    IconCase("shield_check") { ToxiIcons.ShieldCheck },
    IconCase("speaker", mirrored = true) { ToxiIcons.Speaker },
    IconCase("speaker_off", mirrored = true) { ToxiIcons.SpeakerOff },
    IconCase("star") { ToxiIcons.Star },
    IconCase("trash") { ToxiIcons.Trash },
    IconCase("upload") { ToxiIcons.Upload },
    IconCase("user") { ToxiIcons.User },
    IconCase("user_plus") { ToxiIcons.UserPlus },
    IconCase("users") { ToxiIcons.Users },
    IconCase("video") { ToxiIcons.Video },
    IconCase("video_off") { ToxiIcons.VideoOff },
    IconCase("wifi") { ToxiIcons.Wifi },
    IconCase("wifi_off") { ToxiIcons.WifiOff },
)

private const val PREFIX = "ic_tx_"

// Icons are rendered at 8 px per unit of the 24-unit grid for the pixel checks.
private const val UNIT = 8
private const val PX = 24 * UNIT

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1500dp-xxhdpi")
class IconsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun id(icon: IconCase) = R.drawable::class.java.getField(PREFIX + icon.name).getInt(null)

    private fun drawable(icon: IconCase) = checkNotNull(ContextCompat.getDrawable(rule.activity, id(icon)))

    private fun painters(): Map<String, Painter> {
        val painters = mutableMapOf<String, Painter>()
        rule.setContent { icons.forEach { painters[it.name] = it.painter() } }
        rule.waitForIdle()
        return painters
    }

    @Test
    fun `every drawable of the family has exactly one accessor`() {
        val drawables = R.drawable::class.java.fields.map { it.name }.filter { it.startsWith(PREFIX) }
        assertEquals(drawables.sorted(), icons.map { PREFIX + it.name }.sorted())
    }

    @Test
    fun `every accessor loads the drawable of its name`() {
        val painters = painters()
        rule.runOnIdle {
            for (icon in icons) {
                val painter = painters.getValue(icon.name)
                // 24 dp at xxhdpi.
                assertEquals(Size(72f, 72f), painter.intrinsicSize, icon.name)
                val composed = painter.render(LayoutDirection.Ltr)
                val framework = drawable(icon).toBitmap(PX, PX)
                assertTrue(composed.differingShare(framework) < 0.002, "${icon.name} draws another icon")
            }
        }
    }

    @Test
    fun `every drawable is a 24 dp line drawing in the family's stroke without fill`() {
        for (icon in icons) {
            val parser = rule.activity.resources.getXml(id(icon))
            var paths = 0
            var event = parser.next()
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG) {
                    val attributes = (0 until parser.attributeCount).associate {
                        parser.getAttributeName(it) to parser.getAttributeValue(it)
                    }
                    when (parser.name) {
                        "vector" -> {
                            assertEquals("24.0dip", attributes["width"], icon.name)
                            assertEquals("24.0dip", attributes["height"], icon.name)
                            assertEquals(24f, attributes.getValue("viewportWidth").toFloat(), icon.name)
                            assertEquals(24f, attributes.getValue("viewportHeight").toFloat(), icon.name)
                            assertEquals(icon.mirrored, attributes["autoMirrored"] == "true", icon.name)
                            // No tint, alpha or anything else on the drawable itself.
                            assertEquals(if (icon.mirrored) 5 else 4, attributes.size, icon.name)
                        }
                        "path" -> {
                            paths++
                            // A path has exactly these attributes: in particular no fillColor.
                            assertEquals(
                                setOf("pathData", "strokeColor", "strokeWidth", "strokeLineCap", "strokeLineJoin"),
                                attributes.keys,
                                icon.name,
                            )
                            assertEquals("#ffffffff", attributes["strokeColor"], icon.name)
                            assertEquals(1.8f, attributes.getValue("strokeWidth").toFloat(), icon.name)
                            // 1 is "round" for both enums.
                            assertEquals("1", attributes["strokeLineCap"], icon.name)
                            assertEquals("1", attributes["strokeLineJoin"], icon.name)
                        }
                        else -> fail("${icon.name}: unexpected <${parser.name}>")
                    }
                }
                event = parser.next()
            }
            assertTrue(paths > 0, icon.name)
        }
    }

    @Test
    fun `every drawable is drawn on transparency and covers little of its box`() {
        for (icon in icons) {
            val drawable = drawable(icon)
            assertEquals(72, drawable.intrinsicWidth, icon.name)
            assertEquals(72, drawable.intrinsicHeight, icon.name)
            val bitmap = drawable.toBitmap(PX, PX)
            save(bitmap, "icons/$PREFIX${icon.name}")
            val alpha = bitmap.alphas()
            fun at(x: Int, y: Int) = alpha[y * PX + x]

            // A tile or a box would fill the corners: one grid unit in each corner stays empty.
            for (x in 0 until UNIT) {
                for (y in 0 until UNIT) {
                    val corners = listOf(at(x, y), at(PX - 1 - x, y), at(x, PX - 1 - y), at(PX - 1 - x, PX - 1 - y))
                    assertEquals(listOf(0, 0, 0, 0), corners, "${icon.name}: ink in a corner")
                }
            }
            // Nothing touches the edge of the box, so nothing is cut off there.
            for (i in 0 until PX) {
                val edge = listOf(at(i, 0), at(i, PX - 1), at(0, i), at(PX - 1, i))
                assertEquals(listOf(0, 0, 0, 0), edge, "${icon.name}: ink on the edge")
            }
            // Lines only: a small share of the box has ink, and all ink is white.
            val inked = alpha.count { it > 0 }.toFloat() / alpha.size
            assertTrue(inked in 0.02f..0.40f, "${icon.name}: $inked of the box is inked")
            val opaque = (0 until PX * PX).filter { alpha[it] == 255 }.map { bitmap.getPixel(it % PX, it / PX) }
            assertTrue(opaque.isNotEmpty() && opaque.all { it == AndroidColor.WHITE }, "${icon.name} is not white")
        }
    }

    @Test
    fun `only icons that point in the reading direction are mirrored`() {
        assertEquals(
            listOf(
                "back", "chat", "chevron_right", "file", "forward", "log_out", "reply", "send", "speaker",
                "speaker_off",
            ),
            icons.filter { it.mirrored }.map { it.name },
        )
        val painters = painters()
        rule.runOnIdle {
            for (icon in icons) {
                assertEquals(icon.mirrored, drawable(icon).isAutoMirrored, icon.name)
                val painter = painters.getValue(icon.name)
                val ltr = painter.render(LayoutDirection.Ltr)
                val rtl = painter.render(LayoutDirection.Rtl)
                if (icon.mirrored) {
                    assertTrue(rtl.differingShare(ltr.flipped()) < 0.002, "${icon.name} is not mirrored")
                    assertTrue(rtl.differingShare(ltr) > 0.01, "${icon.name} looks the same mirrored")
                } else {
                    assertFalse(rtl.differingShare(ltr) > 0f, "${icon.name} is mirrored")
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "+night")
    fun `sheet in the dark theme`() = renderSheet("icons-dark", LayoutDirection.Ltr)

    @Test
    fun `sheet in the light theme`() = renderSheet("icons-light", LayoutDirection.Ltr)

    @Test
    @Config(qualifiers = "+night")
    fun `sheet in a right-to-left layout`() = renderSheet("icons-dark-rtl", LayoutDirection.Rtl)

    private fun renderSheet(name: String, direction: LayoutDirection) {
        rule.setContent {
            ToxiTheme {
                CompositionLocalProvider(LocalLayoutDirection provides direction) { Sheet() }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("wifi_off").assertExists()
        saveScreenshot(rule.activity.window.decorView, name)
    }
}

/** Draws the painter the way an `Icon` does, at [PX] pixels, without a tint. */
private fun Painter.render(direction: LayoutDirection): Bitmap {
    val image = ImageBitmap(PX, PX)
    val size = Size(PX.toFloat(), PX.toFloat())
    CanvasDrawScope().draw(Density(PX / 24f), direction, Canvas(image), size) {
        with(this@render) { draw(size) }
    }
    return image.asAndroidBitmap()
}

private fun Bitmap.alphas(): IntArray =
    IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.also { pixels ->
        for (i in pixels.indices) pixels[i] = AndroidColor.alpha(pixels[i])
    }

/** The share of pixels whose coverage clearly differs; anti-aliasing differences stay below the threshold. */
private fun Bitmap.differingShare(other: Bitmap): Float {
    val mine = alphas()
    val theirs = other.alphas()
    assertEquals(mine.size, theirs.size)
    return mine.indices.count { abs(mine[it] - theirs[it]) > 96 }.toFloat() / mine.size
}

private fun Bitmap.flipped(): Bitmap {
    val matrix = android.graphics.Matrix().apply { setScale(-1f, 1f) }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, false)
}

private fun save(bitmap: Bitmap, name: String) {
    val dir = System.getProperty("toxi.screenshotDir") ?: return
    val file = File(dir, "$name.png")
    file.parentFile?.mkdirs()
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

@Composable
private fun Sheet() {
    // Screens put their content on a Surface, which sets the content colour the icons are tinted with.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(Spacing.m)) {
            Text("Toxi icons", style = MaterialTheme.typography.headlineSmall)
            Text(
                "All ${icons.size} line icons at 24 dp and 48 dp, in the content colour",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // As in a navigation bar: the selected entry takes the accent colour and has a label.
            Row(
                Modifier.fillMaxWidth().padding(vertical = Spacing.m),
                horizontalArrangement = Arrangement.SpaceAround,
            ) {
                NavigationEntry("Chats", ToxiIcons.Chat, selected = true)
                NavigationEntry("Contacts", ToxiIcons.Users, selected = false)
                NavigationEntry("Settings", ToxiIcons.Settings, selected = false)
            }
            icons.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth()) {
                    row.forEach { Cell(it, Modifier.weight(1f)) }
                    repeat(4 - row.size) { Column(Modifier.weight(1f)) {} }
                }
            }
        }
    }
}

@Composable
private fun NavigationEntry(label: String, icon: Painter, selected: Boolean) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, contentDescription = null, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

@Composable
private fun Cell(icon: IconCase, modifier: Modifier) {
    Column(modifier.padding(vertical = Spacing.s), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Icon(icon.painter(), contentDescription = null)
            Icon(icon.painter(), contentDescription = null, modifier = Modifier.size(48.dp))
        }
        Text(
            icon.name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

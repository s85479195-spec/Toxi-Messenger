// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Looper
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.color.MaterialColors
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.settings.VariantAdapter
import im.toxi.app.ui.theme.LocalToxiVariant
import im.toxi.app.ui.theme.ToxiTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The brand mark inside the app is a cutout on real transparency; only the
 * launcher icons carry a background, because launchers require one. The
 * renders go to build/outputs/screenshots for review.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class BrandTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @After
    fun resetNightMode() = AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    @Test
    fun `every variant has its own brand mark, cut out on transparency`() {
        val marks = ToxiVariant.entries.associateWith { decode(brandMarkOf(it)) }
        assertEquals(ToxiVariant.entries.size, ToxiVariant.entries.map(::brandMarkOf).toSet().size)
        for ((variant, mark) in marks) {
            assertEquals(
                ctx.resources.getResourceEntryName(brandMarkOf(variant)),
                "brand_${variant.key}",
            )
            assertCutout(mark, "brand mark of $variant")
        }
        // One canvas for all, so that they can be swapped without a jump.
        assertEquals(1, marks.values.map { it.width to it.height }.toSet().size)
        assertEquals(marks.values.first().width, marks.values.first().height)
    }

    @Test
    fun `the brand marks hold the artwork on the same spot`() {
        // The eyes of the bag are opaque black in every variant: where the default
        // variant has them, the others have them too.
        val reference = decode(brandMarkOf(ToxiVariant.Default))
        val eyes = (0 until reference.height).flatMap { y -> (0 until reference.width).map { x -> x to y } }
            .filter { (x, y) -> reference.getPixel(x, y) == AndroidColor.BLACK }
        assertTrue(eyes.size > 1000, "found only ${eyes.size} black pixels")
        for (variant in ToxiVariant.entries) {
            val mark = decode(brandMarkOf(variant))
            val same = eyes.count { (x, y) ->
                val pixel = mark.getPixel(x, y)
                AndroidColor.alpha(pixel) == 255 && AndroidColor.red(pixel) < 40 && AndroidColor.green(pixel) < 40
            }
            assertTrue(same > eyes.size * 0.8, "$variant shares only $same of ${eyes.size} dark pixels")
        }
    }

    @Test
    fun `every launcher icon is an adaptive icon with a cutout on an opaque background`() {
        for (variant in ToxiVariant.entries) {
            for (suffix in listOf("", "_round")) {
                val name = "ic_launcher_${variant.key}$suffix"
                val icon = assertIs<AdaptiveIconDrawable>(ContextCompat.getDrawable(ctx, mipmap(name)), name)
                val foreground = icon.foreground.toBitmap(LAYER_PX, LAYER_PX)
                assertCutout(foreground, "foreground of $name")
                assertSafeZone(foreground, "foreground of $name")
                val background = icon.background.toBitmap(LAYER_PX, LAYER_PX)
                assertTrue(pixels(background).all { AndroidColor.alpha(it) == 255 }, "background of $name")
                val monochrome = checkNotNull(icon.monochrome) { "monochrome layer of $name" }
                    .toBitmap(LAYER_PX, LAYER_PX)
                assertCutout(monochrome, "monochrome layer of $name")
                assertSafeZone(monochrome, "monochrome layer of $name")
                // One flat colour: only the alpha channel carries the shape.
                assertEquals(
                    setOf(0xFFFFFF),
                    pixels(monochrome).filter { AndroidColor.alpha(it) > 0 }.map { it and 0xFFFFFF }.toSet(),
                    "monochrome layer of $name",
                )
            }
        }
    }

    @Test
    fun `the launcher icon background keeps the artwork readable`() {
        // The glow must stay a dark backdrop where the artwork is (the safe zone): white streaks
        // and the white wordmark keep 3:1 against its brightest spot there.
        for (variant in ToxiVariant.entries) {
            val icon = ContextCompat.getDrawable(ctx, mipmap("ic_launcher_${variant.key}")) as AdaptiveIconDrawable
            val background = icon.background.toBitmap(LAYER_PX, LAYER_PX)
            val centre = (LAYER_PX - 1) / 2.0
            var brightest = 0.0
            for (y in 0 until LAYER_PX) {
                for (x in 0 until LAYER_PX) {
                    if (Math.hypot(x - centre, y - centre) <= LAYER_PX * 33.0 / 108) {
                        brightest = maxOf(brightest, luminance(background.getPixel(x, y)))
                    }
                }
            }
            val contrast = (1.0 + 0.05) / (brightest + 0.05)
            assertTrue(contrast >= 3.0, "white on the background of $variant: $contrast")
        }
    }

    @Test
    fun `launcher icons behind the masks of a launcher`() {
        val cell = VIEWPORT_PX + 24
        val masks = listOf<(Path, Float) -> Unit>(
            { path, size -> path.addOval(0f, 0f, size, size, Path.Direction.CW) },
            { path, size -> path.addRoundRect(0f, 0f, size, size, size * 0.3f, size * 0.3f, Path.Direction.CW) },
            { path, size -> path.addRoundRect(0f, 0f, size, size, size * 0.12f, size * 0.12f, Path.Direction.CW) },
        )
        for ((name, backdrop) in listOf("dark" to 0xFF08090D.toInt(), "light" to AndroidColor.WHITE)) {
            val sheet = Bitmap.createBitmap(cell * 5, cell * 2 * masks.size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(sheet)
            canvas.drawColor(backdrop)
            ToxiVariant.entries.forEachIndexed { index, variant ->
                val icon = ContextCompat.getDrawable(ctx, mipmap("ic_launcher_${variant.key}")) as AdaptiveIconDrawable
                masks.forEachIndexed { row, mask ->
                    canvas.save()
                    canvas.translate(
                        12f + cell * (index % 5),
                        12f + cell * (row * 2 + index / 5),
                    )
                    canvas.clipPath(Path().also { mask(it, VIEWPORT_PX.toFloat()) })
                    // A launcher shows the centre 72 dp of the 108 dp layers.
                    val inset = (LAYER_PX - VIEWPORT_PX) / 2f
                    canvas.translate(-inset, -inset)
                    for (layer in listOf(icon.background, icon.foreground)) {
                        layer.setBounds(0, 0, LAYER_PX, LAYER_PX)
                        layer.draw(canvas)
                    }
                    canvas.restore()
                }
            }
            save(sheet, "brand-launcher-masks-$name")
        }

        val themed = Bitmap.createBitmap(LAYER_PX * 2, LAYER_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(themed)
        val icon = ContextCompat.getDrawable(ctx, mipmap("ic_launcher_cyanmagenta")) as AdaptiveIconDrawable
        val monochrome = checkNotNull(icon.monochrome)
        listOf(0xFF1F3A5F.toInt() to 0xFFD6E3FF.toInt(), 0xFFD6E3FF.toInt() to 0xFF1F3A5F.toInt())
            .forEachIndexed { index, (back, tint) ->
                canvas.drawRect(
                    LAYER_PX * index.toFloat(),
                    0f,
                    LAYER_PX * (index + 1f),
                    LAYER_PX.toFloat(),
                    Paint().apply { color = back },
                )
                monochrome.mutate().setTint(tint)
                monochrome.setBounds(LAYER_PX * index, 0, LAYER_PX * (index + 1), LAYER_PX)
                monochrome.draw(canvas)
            }
        save(themed, "brand-launcher-monochrome")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `the brand mark renders for every variant at night`() = renderMarks("brand-marks-dark")

    @Test
    fun `the brand mark renders for every variant by day`() = renderMarks("brand-marks-light")

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxxhdpi")
    fun `the brand mark renders at its largest size on the densest screens`() =
        renderMarks("brand-marks-dark-xxxhdpi", sizes = listOf(BrandMarkMaxSize))

    @Test
    fun `the pickers in the settings show the marks without a tile`() {
        for ((name, mode) in listOf(
            "dark" to AppCompatDelegate.MODE_NIGHT_YES,
            "light" to AppCompatDelegate.MODE_NIGHT_NO,
        )) {
            Settings(ctx).theme = mode
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                idle()
                scenario.onActivity { activity ->
                    val host = activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment)
                    (host as NavHostFragment).navController.navigate(R.id.settingsFragment)
                }
                idle()
                scenario.onActivity { activity -> saveScreenshot(activity.window.decorView, "brand-settings-$name") }

                // The open pickers: every row, on top of the screen. Attached to the
                // window, as the start-aligned drawables only resolve there.
                lateinit var list: LinearLayout
                scenario.onActivity { activity ->
                    val adapter = VariantAdapter(activity)
                    list = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setBackgroundColor(
                            MaterialColors.getColor(activity, android.R.attr.colorBackground, "background"),
                        )
                    }
                    for (position in 0 until adapter.count) {
                        val row = adapter.getDropDownView(position, null, list)
                        assertTrue(row.minimumHeight >= 48 * 3, "row of ${adapter.getItem(position)}")
                        // The mark itself, not a launcher icon with its background.
                        val mark = assertIs<BitmapDrawable>((row as TextView).compoundDrawablesRelative[0])
                        assertCutout(mark.bitmap, "picker mark of ${adapter.getItem(position)}")
                        list.addView(row)
                    }
                    activity.addContentView(
                        list,
                        ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ),
                    )
                }
                idle()
                scenario.onActivity { saveScreenshot(list, "brand-picker-rows-$name") }
            }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun renderMarks(name: String, sizes: List<Dp> = listOf(96.dp, BrandMarkMaxSize)) {
        rule.setContent {
            ToxiTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (size in sizes) {
                            for (row in ToxiVariant.entries.chunked(3)) {
                                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    for (variant in row) {
                                        CompositionLocalProvider(LocalToxiVariant provides variant) {
                                            BrandMark(Modifier.testTag("${variant.key}-$size"), size = size)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        for (size in sizes) {
            for (variant in ToxiVariant.entries) {
                rule.onNodeWithTag("${variant.key}-$size").assertWidthIsEqualTo(size).assertHeightIsEqualTo(size)
            }
        }
        val view = rule.activity.window.decorView
        val render = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(render))
        assertTrue(pixels(render).any { isBagTan(it) }, "no paper bag in the render")
        saveScreenshot(view, name)
    }

    private fun decode(id: Int): Bitmap = BitmapFactory.decodeResource(
        ctx.resources,
        id,
        BitmapFactory.Options().apply { inScaled = false },
    )

    private fun mipmap(name: String): Int = ctx.resources.getIdentifier(name, "mipmap", ctx.packageName).also {
        assertTrue(it != 0, "no mipmap $name")
    }

    private fun save(bitmap: Bitmap, name: String) {
        val dir = System.getProperty("toxi.screenshotDir") ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun Drawable.toBitmap(width: Int, height: Int): Bitmap = toBitmap(width, height, Bitmap.Config.ARGB_8888)

    private companion object {
        // The adaptive icon layers are 108 dp, launchers show 72 dp of them; at xxhdpi.
        const val LAYER_PX = 108 * 3
        const val VIEWPORT_PX = 72 * 3

        fun pixels(bitmap: Bitmap): IntArray = IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }

        /** Transparent corners, nothing opaque on the outer border, plenty of transparency, and artwork. */
        fun assertCutout(bitmap: Bitmap, what: String) {
            assertTrue(bitmap.hasAlpha(), "$what has no alpha channel")
            val w = bitmap.width
            val h = bitmap.height
            for ((x, y) in listOf(0 to 0, w - 1 to 0, 0 to h - 1, w - 1 to h - 1)) {
                assertEquals(0, AndroidColor.alpha(bitmap.getPixel(x, y)), "$what: corner $x,$y")
            }
            val border = (0 until w).flatMap { listOf(it to 0, it to h - 1) } +
                (0 until h).flatMap { listOf(0 to it, w - 1 to it) }
            assertEquals(0, border.maxOf { (x, y) -> AndroidColor.alpha(bitmap.getPixel(x, y)) }, "$what: border")
            val all = pixels(bitmap)
            val clear = all.count { AndroidColor.alpha(it) == 0 }.toDouble() / all.size
            val solid = all.count { AndroidColor.alpha(it) == 255 }.toDouble() / all.size
            assertTrue(clear >= 0.25, "$what: only ${clear * 100} % transparent")
            assertTrue(solid >= 0.05, "$what: only ${solid * 100} % opaque")
        }

        /** Nothing of the layer lies outside the circle of 66 dp that no launcher mask cuts. */
        fun assertSafeZone(layer: Bitmap, what: String) {
            val centre = (layer.width - 1) / 2.0
            val radius = layer.width * 33.0 / 108 + 1.5
            for (y in 0 until layer.height) {
                for (x in 0 until layer.width) {
                    if (AndroidColor.alpha(layer.getPixel(x, y)) > 16) {
                        val distance = Math.hypot(x - centre, y - centre)
                        assertTrue(distance <= radius, "$what: pixel $x,$y is outside the safe zone")
                    }
                }
            }
        }

        fun luminance(color: Int): Double = ColorUtils.calculateLuminance(color or (0xFF shl 24))

        fun isBagTan(color: Int): Boolean {
            val r = AndroidColor.red(color)
            val g = AndroidColor.green(color)
            val b = AndroidColor.blue(color)
            return r in 200..255 && g in 130..190 && b in 80..140
        }
    }
}

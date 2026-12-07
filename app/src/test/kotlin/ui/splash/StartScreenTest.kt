// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.splash

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.util.TypedValue
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.content.res.use
import androidx.core.splashscreen.R as SplashR
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.R
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.database.DatabaseStartupState
import im.toxi.app.ui.database.OPENING_NOTICE_DELAY_MS
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The start screen: when it stays, which theme the system gets for it, what its themes resolve to on
 * either side of Android 12, and that it leaves nothing behind in the app's theme. The pictures under
 * build/outputs/screenshots show the start screen as the library draws it below Android 12, and the
 * launcher icons of the variants on its background as Android 12+ takes them (an approximation: the
 * system draws that one itself).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class StartScreenTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the start screen stays only while the database decision is pending`() {
        val deciding = DatabaseStartupState.Working(migrating = false)
        assertTrue(keepStartScreen(deciding, sinceShownMs = 0))
        assertTrue(keepStartScreen(deciding, sinceShownMs = OPENING_NOTICE_DELAY_MS - 1))
        // By then the activity says that it is opening the database.
        assertFalse(keepStartScreen(deciding, sinceShownMs = OPENING_NOTICE_DELAY_MS))
        // A conversion is explained on the activity's own screen, from the start.
        assertFalse(keepStartScreen(DatabaseStartupState.Working(migrating = true), sinceShownMs = 0))
        // Decided: the database was ready, or the screen says why it cannot be opened.
        assertFalse(keepStartScreen(null, sinceShownMs = 0))
        assertFalse(keepStartScreen(DatabaseStartupState.Unreadable("KeyRejected"), sinceShownMs = 0))
        assertFalse(keepStartScreen(DatabaseStartupState.NotEncrypted("ExportFailed"), sinceShownMs = 0))
    }

    @Test
    fun `each light or dark setting has its start screen`() {
        assertEquals(R.style.Theme_Toxi_Starting_Light, startScreenTheme(AppCompatDelegate.MODE_NIGHT_NO))
        assertEquals(R.style.Theme_Toxi_Starting_DayNight, startScreenTheme(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM))
        // Dark is the manifest's theme: the system is told to use that one.
        assertEquals(ResourcesCompat.ID_NULL, startScreenTheme(AppCompatDelegate.MODE_NIGHT_YES))
        assertEquals(ResourcesCompat.ID_NULL, startScreenTheme(AppCompatDelegate.MODE_NIGHT_UNSPECIFIED))
    }

    @Test
    fun `the start screen theme is handed to the system only when it changes`() {
        val preferences = ctx.getSharedPreferences("start_screen_test", Context.MODE_PRIVATE)
        val handedOver = mutableListOf<Int>()
        val names = mapOf(
            R.style.Theme_Toxi_Starting_Light to "light",
            R.style.Theme_Toxi_Starting_DayNight to "daynight",
        )
        val theme = StartScreenTheme(preferences, names::getValue) { handedOver += it }

        // Nothing is known at first, not even that the system has the manifest's theme.
        theme.update(AppCompatDelegate.MODE_NIGHT_YES)
        theme.update(AppCompatDelegate.MODE_NIGHT_YES)
        assertEquals(listOf(ResourcesCompat.ID_NULL), handedOver)

        theme.update(AppCompatDelegate.MODE_NIGHT_NO)
        theme.update(AppCompatDelegate.MODE_NIGHT_NO)
        theme.update(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        theme.update(AppCompatDelegate.MODE_NIGHT_YES)
        assertEquals(
            listOf(
                ResourcesCompat.ID_NULL,
                R.style.Theme_Toxi_Starting_Light,
                R.style.Theme_Toxi_Starting_DayNight,
                ResourcesCompat.ID_NULL,
            ),
            handedOver,
        )

        // Cleared app data: handed over once more.
        preferences.edit().clear().commit()
        theme.update(AppCompatDelegate.MODE_NIGHT_YES)
        assertEquals(5, handedOver.size)
    }

    @Test
    fun `the start backgrounds are the app's backgrounds`() {
        assertEquals(ctx.getColor(R.color.toxiBackground), ctx.getColor(R.color.toxiStartBackgroundLight))
        assertEquals(night(ctx).getColor(R.color.toxiBackground), ctx.getColor(R.color.toxiStartBackground))
        assertEquals(0xFF08090D.toInt(), ctx.getColor(R.color.toxiStartBackground))
    }

    @Test
    fun `Android 12 and later get the dark background and no icon of the theme`() {
        val starting = ContextThemeWrapper(ctx, R.style.Theme_Toxi_Starting)
        assertEquals(0xFF08090D.toInt(), color(starting, SplashR.attr.windowSplashScreenBackground))
        assertEquals(0xFF08090D.toInt(), color(starting, android.R.attr.windowSplashScreenBackground))
        // Without one, the system takes the icon of the launcher entry that was started.
        assertNull(value(starting, android.R.attr.windowSplashScreenAnimatedIcon))
        // After the start screen: the app's theme.
        assertEquals(R.style.AppTheme, value(starting, SplashR.attr.postSplashScreenTheme)?.resourceId)
    }

    @Test
    fun `the start screens for Android 13 have the backgrounds of the light and the dark app`() {
        for (context in listOf(ctx, night(ctx))) {
            val light = ContextThemeWrapper(context, R.style.Theme_Toxi_Starting_Light)
            assertEquals(0xFFFAFAFD.toInt(), color(light, android.R.attr.windowSplashScreenBackground))
            assertNull(value(light, android.R.attr.windowSplashScreenAnimatedIcon))
            assertEquals(R.style.AppTheme, value(light, SplashR.attr.postSplashScreenTheme)?.resourceId)
        }
        val day = ContextThemeWrapper(ctx, R.style.Theme_Toxi_Starting_DayNight)
        assertEquals(0xFFFAFAFD.toInt(), color(day, android.R.attr.windowSplashScreenBackground))
        val night = ContextThemeWrapper(night(ctx), R.style.Theme_Toxi_Starting_DayNight)
        assertEquals(0xFF08090D.toInt(), color(night, android.R.attr.windowSplashScreenBackground))
        assertNull(value(night, android.R.attr.windowSplashScreenAnimatedIcon))
    }

    @Test
    @Config(sdk = [30])
    fun `below Android 12 the library draws the one-colour mark on the dark background`() {
        val starting = ContextThemeWrapper(ctx, R.style.Theme_Toxi_Starting)
        assertEquals(0xFF08090D.toInt(), color(starting, SplashR.attr.windowSplashScreenBackground))
        assertEquals(
            R.mipmap.ic_launcher_monochrome,
            value(starting, SplashR.attr.windowSplashScreenAnimatedIcon)?.resourceId,
        )
        assertEquals(R.style.AppTheme, value(starting, SplashR.attr.postSplashScreenTheme)?.resourceId)
        // What the system shows before the app runs: the window background of the theme.
        assertEquals(
            SplashR.drawable.compat_splash_screen_no_icon_background,
            value(starting, android.R.attr.windowBackground)?.resourceId,
        )

        val metrics = ctx.resources.displayMetrics
        val screen = Bitmap.createBitmap(metrics.widthPixels, metrics.heightPixels, Bitmap.Config.ARGB_8888)
        val background =
            checkNotNull(
                starting.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground)).use {
                    it.getDrawable(0)
                },
            )
        background.setBounds(0, 0, screen.width, screen.height)
        background.draw(Canvas(screen))
        save(screen, "start-screen-before-android-12")

        assertEquals(0xFF08090D.toInt(), screen.getPixel(0, 0))
        assertEquals(0xFF08090D.toInt(), screen.getPixel(screen.width - 1, screen.height - 1))
        // The mark: white, within the circle of 192 dp that the library leaves visible.
        val radius = 96 * metrics.density
        var white = 0
        var whiteOutside = 0
        for (y in 0 until screen.height step 2) {
            for (x in 0 until screen.width step 2) {
                val pixel = screen.getPixel(x, y)
                if (Color.red(pixel) < 0xF0 || Color.green(pixel) < 0xF0 || Color.blue(pixel) < 0xF0) continue
                // Two pixels for the soft edge of the mask.
                if (Math.hypot(x - screen.width / 2.0, y - screen.height / 2.0) <=
                    radius + 2
                ) {
                    white++
                } else {
                    whiteOutside++
                }
            }
        }
        assertTrue(white > 1000, "white pixels of the mark: $white")
        assertEquals(0, whiteOutside)
    }

    @Test
    fun `Android 12 and later show the launcher icon of the chosen variant (approximation)`() {
        // The system draws this itself; here every variant's launcher icon sits in a circle on the start
        // screen's background, as on a phone with round icons.
        val size = (160 * ctx.resources.displayMetrics.density).toInt()
        val cell = size + size / 4
        val sheet = Bitmap.createBitmap(cell * 3, cell * 3, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(ctx.getColor(R.color.toxiStartBackground))
        ToxiVariant.entries.forEachIndexed { index, variant ->
            val icon = assertNotNull(ContextCompat.getDrawable(ctx, mipmap("ic_launcher_${variant.key}")))
            val left = cell * (index % 3) + (cell - size) / 2f
            val top = cell * (index / 3) + (cell - size) / 2f
            canvas.save()
            canvas.clipPath(Path().apply { addOval(left, top, left + size, top + size, Path.Direction.CW) })
            // The launcher shows the middle 72 dp of the 108 dp layers.
            val inset = size * 18f / 72f
            icon.setBounds(
                (left - inset).toInt(),
                (top - inset).toInt(),
                (left + size + inset).toInt(),
                (
                    top + size +
                        inset
                    ).toInt(),
            )
            icon.draw(canvas)
            canvas.restore()
        }
        save(sheet, "start-screen-android-12-variants")
    }

    @Test
    @Config(sdk = [28, 30, 31, 36])
    fun `the start screen's theme leaves nothing behind in the app's theme`() = assertNothingLeftBehind()

    @Test
    @Config(sdk = [30, 36], qualifiers = "+night")
    fun `the start screen's theme leaves nothing behind in the app's theme at night`() = assertNothingLeftBehind()

    /**
     * MainActivity starts in the start screen's theme and applies AppTheme over it. Every attribute, as
     * windows, views and drawables read it, must then be what AppTheme alone gives.
     */
    private fun assertNothingLeftBehind() {
        val app = ctx.resources.newTheme().apply { applyStyle(R.style.AppTheme, true) }
        val afterStart = ctx.resources.newTheme().apply {
            applyStyle(R.style.Theme_Toxi_Starting, true)
            applyStyle(R.style.AppTheme, true)
        }
        val attributes = (attributesOf(android.R.attr::class.java) + attributesOf(SplashR.attr::class.java))
            .filterNot { it in SPLASH_ONLY }
        assertTrue(attributes.size > 1000, "${attributes.size} attributes")
        val differences = attributes.filter { attr ->
            val expected = app.obtainStyledAttributes(intArrayOf(attr)).use { it.peekValue(0)?.let(::describe) }
            val actual = afterStart.obtainStyledAttributes(intArrayOf(attr)).use { it.peekValue(0)?.let(::describe) }
            expected != actual
        }
        assertEquals(emptyList(), differences.map(ctx.resources::getResourceName))
    }

    private fun attributesOf(type: Class<*>): List<Int> = type.fields
        .filter { Modifier.isStatic(it.modifiers) && it.type == Int::class.javaPrimitiveType }
        .map { it.getInt(null) }

    private fun describe(value: TypedValue) = "${value.type}/${value.data}/${value.resourceId}/${value.string}"

    private fun night(context: Context): Context = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or Configuration.UI_MODE_NIGHT_YES
        },
    )

    private fun value(context: Context, attr: Int): TypedValue? =
        context.obtainStyledAttributes(intArrayOf(attr)).use { array ->
            array.peekValue(0)?.let { TypedValue().apply { setTo(it) } }
        }

    private fun color(context: Context, attr: Int): Int =
        context.obtainStyledAttributes(intArrayOf(attr)).use { it.getColor(0, Color.MAGENTA) }

    private fun mipmap(name: String) = ctx.resources.getIdentifier(name, "mipmap", ctx.packageName)

    private fun save(bitmap: Bitmap, name: String) {
        val dir = System.getProperty("toxi.screenshotDir") ?: return
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private companion object {
        /** Read for the start screen alone; MainActivity's own window and views never look at them. */
        val SPLASH_ONLY = setOf(
            android.R.attr.windowSplashScreenAnimatedIcon,
            android.R.attr.windowSplashScreenAnimationDuration,
            android.R.attr.windowSplashScreenBackground,
            android.R.attr.windowSplashScreenIconBackgroundColor,
            SplashR.attr.postSplashScreenTheme,
            SplashR.attr.splashScreenIconSize,
            SplashR.attr.windowSplashScreenAnimatedIcon,
            SplashR.attr.windowSplashScreenAnimationDuration,
            SplashR.attr.windowSplashScreenBackground,
            SplashR.attr.windowSplashScreenIconBackgroundColor,
        )
    }
}

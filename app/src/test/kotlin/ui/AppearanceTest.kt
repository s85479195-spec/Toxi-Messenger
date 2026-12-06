// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.widget.Spinner
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.color.MaterialColors
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.settings.ToxiVariant
import java.io.File
import kotlin.test.assertEquals
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Starts the real MainActivity on a fresh install (no profile) and checks
 * the appearance settings end to end. With native graphics the screens are
 * also rendered to PNG files under build/outputs/screenshots for review.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppearanceTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @After
    fun resetNightMode() = AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    @Test
    fun `a fresh install starts dark and cyan-magenta on the profile creation screen`() = launch { activity ->
        assertEquals(R.id.profileFragment, nav(activity).currentDestination?.id)
        assertEquals(
            Configuration.UI_MODE_NIGHT_YES,
            activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
        )
        assertEquals(0xFF0FF1FB.toInt(), accentOf(activity))
        screenshot(activity, "profile-dark-cyanmagenta")
    }

    @Test
    fun `the light theme uses the darkened accent`() {
        Settings(ctx).theme = AppCompatDelegate.MODE_NIGHT_NO
        launch { activity ->
            assertEquals(
                Configuration.UI_MODE_NIGHT_NO,
                activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK,
            )
            assertEquals(0xFF088288.toInt(), accentOf(activity))
            screenshot(activity, "profile-light-cyanmagenta")
        }
    }

    @Test
    fun `choosing an accent in the settings recolours the app`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            idle()
            it.onActivity { activity -> nav(activity).navigate(R.id.settingsFragment) }
            idle()
            it.onActivity { activity -> screenshot(activity, "settings-dark-cyanmagenta") }

            it.onActivity { activity ->
                activity.findViewById<Spinner>(R.id.accent).setSelection(ToxiVariant.Yellow.ordinal)
            }
            idle()

            // The activity was recreated with the new overlay and is still on the settings screen.
            it.onActivity { activity ->
                assertEquals(ToxiVariant.Yellow, Settings(ctx).accent)
                assertEquals(R.id.settingsFragment, nav(activity).currentDestination?.id)
                assertEquals(0xFFFADD07.toInt(), accentOf(activity))
                assertEquals(
                    ToxiVariant.Yellow.ordinal,
                    activity.findViewById<Spinner>(R.id.accent).selectedItemPosition,
                )
                screenshot(activity, "settings-dark-yellow")
            }
        }
    }

    @Test
    fun `choosing an app icon in the settings switches the launcher entry`() {
        ActivityScenario.launch(MainActivity::class.java).use {
            idle()
            it.onActivity { activity -> nav(activity).navigate(R.id.settingsFragment) }
            idle()
            it.onActivity { activity ->
                activity.findViewById<Spinner>(R.id.app_icon).setSelection(ToxiVariant.Violet.ordinal)
            }
            idle()

            assertEquals(ToxiVariant.Violet, Settings(ctx).appIcon)
            // Debug builds also have a launcher entry from LeakCanary; only Toxi's own count.
            val launchers = ctx.packageManager.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName),
                0,
            ).filter { info -> info.activityInfo.targetActivity == MainActivity::class.java.name }
            assertEquals(
                listOf("LauncherViolet"),
                launchers.map { info ->
                    info.activityInfo.name.substringAfterLast('.')
                },
            )
            // The accent is a separate setting.
            assertEquals(ToxiVariant.CyanMagenta, Settings(ctx).accent)
        }
    }

    @Test
    fun `every accent can be applied to the running app`() {
        for (variant in ToxiVariant.entries) {
            Settings(ctx).accent = variant
            launch { activity ->
                assertEquals(activity.getColor(variant.accentColor), accentOf(activity))
                if (variant == ToxiVariant.Violet) screenshot(activity, "profile-dark-violet")
            }
        }
    }

    private fun launch(block: (AppCompatActivity) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            scenario.onActivity(block)
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun nav(activity: AppCompatActivity): NavController =
        (activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment).navController

    private fun accentOf(activity: Activity) =
        MaterialColors.getColor(activity, androidx.appcompat.R.attr.colorAccent, "accent")

    private fun screenshot(activity: Activity, name: String) {
        val dir = System.getProperty("toxi.screenshotDir") ?: return
        val view = activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.splash

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import android.util.TypedValue
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.core.splashscreen.R as SplashR
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.App
import im.toxi.app.FakeDatabaseStartup
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.settings.Settings
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.database.OPENING_NOTICE_DELAY_MS
import java.time.Duration
import java.util.concurrent.CountDownLatch
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * MainActivity with its start screen, on Android 11 (the library's replica) and Android 16 (the
 * system's). Whether the start screen stays is what the activity answers before each frame: a
 * cancelled draw (`ViewTreeObserver.dispatchOnPreDraw`) keeps it on the screen.
 */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class StartScreenLaunchTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: App = ApplicationProvider.getApplicationContext()
    private val startup = FakeDatabaseStartup()

    @Before
    fun setUp() {
        app.databaseStartupOverride = startup
    }

    @After
    fun resetNightMode() = AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Lets the decision made on the IO dispatcher arrive on the main thread. */
    private fun settle() {
        repeat(50) {
            idle()
            rule.waitForIdle()
            Thread.sleep(10)
        }
        idle()
    }

    /** Whether the start screen is kept: the activity's next frame is cancelled. */
    private fun keptOnScreen(scenario: ActivityScenario<MainActivity>): Boolean {
        var kept = false
        scenario.onActivity { kept = it.window.decorView.viewTreeObserver.dispatchOnPreDraw() }
        return kept
    }

    private fun hasNavHost(scenario: ActivityScenario<MainActivity>): Boolean {
        var found = false
        scenario.onActivity { found = it.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) != null }
        return found
    }

    @Test
    fun `MainActivity and every launcher entry start in the start screen's theme`() {
        val pm = app.packageManager
        assertEquals(
            R.style.Theme_Toxi_Starting,
            pm.getActivityInfo(ComponentName(app, MainActivity::class.java), 0).theme,
        )
        for (variant in ToxiVariant.entries) {
            val alias = ComponentName(app.packageName, "im.toxi.app.${variant.launcherAlias}")
            val info = pm.getActivityInfo(alias, PackageManager.MATCH_DISABLED_COMPONENTS)
            // An alias has no theme of its own: it is MainActivity's.
            assertEquals(R.style.Theme_Toxi_Starting, info.themeResource, variant.name)
            // The icon that Android 12+ shows, as the theme names none.
            assertEquals(
                app.resources.getIdentifier("ic_launcher_${variant.key}", "mipmap", app.packageName),
                info.iconResource,
                variant.name,
            )
        }
        // Started otherwise (a tox: link, a share, a notification), MainActivity has the application's
        // icon: the one of the default variant.
        assertEquals(R.mipmap.ic_launcher_cyanmagenta, app.applicationInfo.icon)
    }

    @Test
    @Config(sdk = [30, 36])
    fun `with the database ready the start screen gives way to the app at once`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            assertTrue(hasNavHost(scenario))
            assertFalse(keptOnScreen(scenario))
            scenario.onActivity { activity ->
                // The app's theme over the start screen's: the app's background, ...
                val background = TypedValue()
                assertTrue(activity.theme.resolveAttribute(android.R.attr.windowBackground, background, true))
                assertEquals(R.color.toxiBackground, background.resourceId)
                // ... and it did start in the start screen's theme.
                val start = TypedValue()
                assertTrue(activity.theme.resolveAttribute(SplashR.attr.postSplashScreenTheme, start, true))
                assertEquals(R.style.AppTheme, start.resourceId)
            }
        }
    }

    @Test
    @Config(sdk = [30, 36])
    fun `while the database is being decided the start screen stays, and the decision ends it`() {
        startup.undecided = true
        val deciding = CountDownLatch(1)
        startup.hold = deciding

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            assertTrue(keptOnScreen(scenario))
            assertFalse(hasNavHost(scenario))

            deciding.countDown()
            settle()
            assertTrue(hasNavHost(scenario))
            assertFalse(keptOnScreen(scenario))
        }
    }

    @Test
    @Config(sdk = [30, 36])
    fun `a decision that takes long gives way to the notice that the database is being opened`() {
        startup.undecided = true
        val deciding = CountDownLatch(1)
        startup.hold = deciding

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            assertTrue(keptOnScreen(scenario))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(OPENING_NOTICE_DELAY_MS))
            assertFalse(keptOnScreen(scenario))
            rule.waitUntil(5_000) {
                idle()
                rule.onAllNodes(hasText("Opening the message database…")).fetchSemanticsNodes().isNotEmpty()
            }

            deciding.countDown()
            settle()
            assertTrue(hasNavHost(scenario))
        }
    }

    @Test
    fun `a conversion is shown at once, not hidden behind the start screen`() {
        startup.migrationPending = true
        val converting = CountDownLatch(1)
        startup.hold = converting

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            assertFalse(keptOnScreen(scenario))
            rule.onNodeWithText("Encrypting your message history").assertExists()
            converting.countDown()
            settle()
        }
    }

    @Test
    fun `a database that cannot be opened is shown at once`() {
        startup.current = DatabaseStatus.Unreadable("KeyRejected")

        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            assertFalse(keptOnScreen(scenario))
            rule.onNodeWithText("Toxi cannot read your message history").assertExists()
        }
    }

    @Test
    fun `leaving the app tells Android 13+ the start screen for the light or dark setting`() {
        val preferences = app.getSharedPreferences("start_screen", Context.MODE_PRIVATE)
        for ((mode, theme) in listOf(
            AppCompatDelegate.MODE_NIGHT_NO to R.style.Theme_Toxi_Starting_Light,
            AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM to R.style.Theme_Toxi_Starting_DayNight,
            AppCompatDelegate.MODE_NIGHT_YES to null,
        )) {
            Settings(app).theme = mode
            ActivityScenario.launch(MainActivity::class.java).use { idle() }
            assertEquals(theme?.let(app.resources::getResourceName) ?: "", preferences.getString("theme", null))
        }
    }
}

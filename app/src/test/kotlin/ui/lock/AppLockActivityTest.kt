// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.lock

import android.os.Build
import android.os.Looper
import android.view.WindowManager
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.App
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.AppLockTimeout
import im.toxi.app.lock.AuthOutcome
import im.toxi.app.lock.FakeClock
import im.toxi.app.lock.FakeDeviceAuthentication
import im.toxi.app.lock.LockAvailability
import im.toxi.app.lock.MemoryAppLockStore
import im.toxi.app.ui.saveScreenshot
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
import org.robolectric.annotation.GraphicsMode

/**
 * MainActivity with the app lock on: the lock screen in front, Android's prompt played by
 * [FakeDeviceAuthentication], and a clock the test moves. "The screens" are the fragments of the
 * navigation host; while locked they must have no view, so nothing of their content is composed.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppLockActivityTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app: App = ApplicationProvider.getApplicationContext()
    private val clock = FakeClock()
    private val store = MemoryAppLockStore(appLockEnabled = true, appLockTimeout = AppLockTimeout.OneMinute)
    private val device = FakeDeviceAuthentication()

    @Before
    fun setUp() {
        app.appLockOverride = AppLock(store) { clock.now }
        app.deviceAuthenticationOverride = device
    }

    @After
    fun resetNightMode() = AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

    private fun settle() {
        shadowOf(Looper.getMainLooper()).idle()
        rule.waitForIdle()
    }

    /** Whether the navigation host and a screen in it have a view (and so composed content). */
    private fun ActivityScenario<MainActivity>.screensShown(): Boolean {
        var shown = false
        onActivity { activity ->
            val host = checkNotNull(activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment))
            shown = host.view != null && host.childFragmentManager.fragments.any { it.view != null }
        }
        return shown
    }

    private fun ActivityScenario<MainActivity>.secureWindow(): Boolean {
        var secure = false
        onActivity { secure = it.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0 }
        return secure
    }

    private fun ActivityScenario<MainActivity>.screenshot(name: String) =
        onActivity { saveScreenshot(it.window.decorView, name) }

    private fun assertLocked(scenario: ActivityScenario<MainActivity>) {
        rule.onNodeWithTag(APP_LOCK_SCREEN_TAG).assertIsDisplayed()
        rule.onNodeWithText("Toxi is locked").assertIsDisplayed()
        assertFalse(scenario.screensShown())
    }

    private fun assertUnlocked(scenario: ActivityScenario<MainActivity>) {
        rule.onNodeWithTag(APP_LOCK_SCREEN_TAG).assertDoesNotExist()
        assertTrue(scenario.screensShown())
    }

    @Test
    @Config(sdk = [30, 36])
    fun `at the start nothing of Toxi exists until Android confirms the screen lock`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            assertLocked(scenario)
            // The prompt comes up by itself, once.
            assertEquals(listOf("Unlock Toxi" to "Use your screen lock or biometrics"), device.shown)
            // No picture for the recent apps: Android 13 and later are told so, older ones need FLAG_SECURE.
            assertEquals(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU, scenario.secureWindow())
            scenario.screenshot("app-lock-locked-sdk${Build.VERSION.SDK_INT}")

            // Cancelled: still locked, and the prompt does not come back by itself.
            device.answer(AuthOutcome.Canceled)
            settle()
            assertLocked(scenario)
            assertEquals(1, device.shown.size)

            rule.onNodeWithText("Unlock").performClick()
            assertEquals(2, device.shown.size)
            device.answer(AuthOutcome.Succeeded)
            settle()
            assertUnlocked(scenario)
            // Still no picture for the recent apps: Toxi may leave the screen unlocked.
            assertEquals(Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU, scenario.secureWindow())
        }
    }

    @Test
    fun `it locks again once Toxi was away for the chosen time, by the clock`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            device.answer(AuthOutcome.Succeeded)
            settle()
            assertUnlocked(scenario)

            // A minute less a millisecond away: still open.
            scenario.moveToState(Lifecycle.State.CREATED)
            clock.advance(59_999)
            scenario.moveToState(Lifecycle.State.RESUMED)
            settle()
            assertUnlocked(scenario)
            assertEquals(1, device.shown.size)

            // A minute away: locked, the screens are gone, and the prompt comes up again.
            scenario.moveToState(Lifecycle.State.CREATED)
            clock.advance(60_000)
            scenario.moveToState(Lifecycle.State.RESUMED)
            settle()
            assertLocked(scenario)
            assertEquals(2, device.shown.size)

            device.answer(AuthOutcome.Succeeded)
            settle()
            assertUnlocked(scenario)
        }
    }

    @Test
    fun `a rotation neither opens it nor asks twice, and the prompt still answers`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            scenario.recreate()
            settle()
            assertLocked(scenario)
            assertEquals(1, device.shown.size)
            device.answer(AuthOutcome.Succeeded)
            settle()
            assertUnlocked(scenario)
        }
    }

    @Test
    fun `back on the lock screen does not reach the screens behind it`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            settle()
            scenario.onActivity { assertFalse(it.isFinishing) }
            assertLocked(scenario)
        }
    }

    @Test
    fun `Android's reason for a failed prompt is shown, and the lock stays`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            device.answer(AuthOutcome.Failed(7, "Too many attempts. Try again later."))
            settle()
            rule.onNodeWithText("Too many attempts. Try again later.").assertIsDisplayed()
            assertLocked(scenario)
            rule.onNodeWithText("Unlock").performClick()
            assertEquals(2, device.shown.size)
        }
    }

    @Test
    fun `without a screen lock on the device it can be turned off, so nobody is locked out`() {
        device.availability = LockAvailability.NoScreenLock
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            assertLocked(scenario)
            // Nothing to ask for.
            assertEquals(emptyList(), device.shown)
            rule.onNodeWithText("This device no longer has a screen lock", substring = true).assertIsDisplayed()
            scenario.screenshot("app-lock-no-screen-lock")

            rule.onNodeWithText("Turn off app lock and open Toxi").performClick()
            settle()
            assertUnlocked(scenario)
            assertFalse(store.appLockEnabled)
        }
    }

    @Test
    fun `turning it off on the lock screen only works while Android says there is no screen lock`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            // The prompt says the screen lock is gone, but the device has one again.
            device.answer(AuthOutcome.NoScreenLock)
            settle()
            rule.onNodeWithText("Turn off app lock and open Toxi").performClick()
            settle()
            assertLocked(scenario)
            assertTrue(store.appLockEnabled)
            rule.onNodeWithText("Unlock").assertIsDisplayed()
        }
    }

    @Test
    fun `with the app lock off nothing changes`() {
        store.appLockEnabled = false
        app.appLockOverride = AppLock(store) { clock.now }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            assertUnlocked(scenario)
            assertEquals(emptyList(), device.shown)
            assertFalse(scenario.secureWindow())
        }
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the lock screen in German at night`() {
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            settle()
            rule.onNodeWithText("Toxi ist gesperrt").assertIsDisplayed()
            rule.onNodeWithText("Entsperren").assertIsDisplayed()
            rule.onNodeWithText("Die Sperre verbirgt nur, was Toxi zeigt", substring = true).assertIsDisplayed()
            assertEquals(listOf("Toxi entsperren" to "Mit Displaysperre oder biometrischen Daten"), device.shown)
            assertFalse(scenario.screensShown())
            scenario.screenshot("app-lock-locked-de-dark")
        }
    }
}

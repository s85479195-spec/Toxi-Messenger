// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.lock.AppLockTimeout
import im.toxi.app.lock.LockAvailability
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The app lock in Privacy and security: what it says, when it can be turned on, and the time. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AppLockSettingsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SettingsActions(
        onAppLock = { calls += "lock=$it" },
        onAppLockTimeout = { calls += "timeout=$it" },
        onDisableScreenshots = { calls += "screenshots=$it" },
    )
    private val off = SettingsState(nospam = 0x12AB34CD)

    private var state by mutableStateOf(off)

    private fun show(initial: SettingsState) {
        state = initial
        rule.setContent { ToxiTheme { SettingsScreen(state, actions) } }
        rule.waitForIdle()
    }

    private fun lockRow() = rule.onNodeWithTag(APP_LOCK_TAG).performScrollTo()

    @Test
    fun `off, it says what it does and does not do, and switching it on is asked for`() {
        show(off)
        lockRow().assertIsOff().assertIsEnabled()
        for (part in listOf(
            "App lock",
            "Before Toxi shows anything, it asks for your screen lock or biometrics",
            "This hides Toxi on an unlocked phone; it does not encrypt anything.",
            "Tox keeps running in the background, and notifications show what is set under “Notifications show”.",
        )) {
            lockRow().assertTextContains(part, substring = true)
        }
        // It claims nothing more than that.
        val said = lockRow().fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ")
        for (claim in listOf("secur", "protects", "encrypts your", "safe")) {
            assertFalse(said.contains(claim, ignoreCase = true), claim)
        }
        // The time is only offered while it is on.
        rule.onNodeWithText("Lock again after").assertDoesNotExist()
        saveScreenshot(rule.activity.window.decorView, "settings-app-lock-off-light")

        lockRow().performClick()
        assertEquals(listOf("lock=true"), calls)
    }

    @Test
    fun `without a screen lock it cannot be turned on and says why`() {
        show(off.copy(appLock = AppLockSettings(availability = LockAvailability.NoScreenLock)))
        lockRow().assertIsOff().assertIsNotEnabled()
            .assertTextContains("This device has no screen lock.", substring = true)
            .assertTextContains("Toxi has no PIN of its own", substring = true)
            .performClick()
        assertEquals(emptyList(), calls)
        saveScreenshot(rule.activity.window.decorView, "settings-app-lock-no-screen-lock")

        state = off.copy(appLock = AppLockSettings(availability = LockAvailability.Unavailable(12)))
        rule.waitForIdle()
        lockRow().assertIsNotEnabled()
            .assertTextContains(
                "Android does not let Toxi ask for the screen lock on this device (code 12).",
                substring = true,
            )
    }

    @Test
    fun `once on, it can always be turned off, even after the screen lock was removed`() {
        show(off.copy(appLock = AppLockSettings(enabled = true, availability = LockAvailability.NoScreenLock)))
        lockRow().assertIsOn().assertIsEnabled().performClick()
        assertEquals(listOf("lock=false"), calls)
    }

    @Test
    fun `the time is picked in a sheet and each choice says what it means`() {
        show(off.copy(appLock = AppLockSettings(enabled = true, timeout = AppLockTimeout.FiveMinutes)))
        lockRow().assertIsOn()
        rule.onNodeWithText("Lock again after").performScrollTo().assertTextContains("After 5 minutes").performClick()
        rule.onNodeWithText("also while the screen is off. Toxi always locks when it starts.", substring = true)
            .assertIsDisplayed()
        for (option in listOf("Immediately", "After 1 minute", "After 15 minutes")) {
            rule.onNodeWithText(option).assertIsDisplayed()
        }
        val fiveMinutes = rule.onNode(hasText("After 5 minutes") and isSelectable())
        fiveMinutes.assertIsSelected()
        rule.onNodeWithText("Also when you come back from the file picker, the camera or the QR scanner.")
            .assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-app-lock-time")

        // The one that is set only closes the sheet.
        fiveMinutes.performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("Lock again after").performScrollTo().performClick()
        rule.onNodeWithText("Immediately").performClick()
        assertEquals(listOf("timeout=Immediately"), calls)
    }

    @Test
    fun `where the lock also blocks screenshots, both rows say so`() {
        show(off.copy(appLock = AppLockSettings(enabled = true, blocksScreenshots = true)))
        lockRow().assertTextContains(
            "On this Android version the app lock also blocks screenshots of Toxi, so that the list of recent " +
                "apps shows no content.",
            substring = true,
        )
        rule.onNodeWithText("Block screenshots of Toxi").performScrollTo().assertTextContains(
            "While the app lock is on, screenshots are blocked on this Android version anyway.",
            substring = true,
        )

        // Android 13 and later: not a word about it.
        state = state.copy(appLock = state.appLock.copy(blocksScreenshots = false))
        rule.waitForIdle()
        rule.onNodeWithText("also blocks screenshots", substring = true).assertDoesNotExist()
        rule.onNodeWithText("blocked on this Android version anyway", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `in German`() {
        show(off.copy(appLock = AppLockSettings(enabled = true, timeout = AppLockTimeout.Immediately)))
        lockRow().assertTextContains("App-Sperre").assertTextContains(
            "Das verbirgt Toxi auf einem entsperrten Telefon; es verschlüsselt nichts.",
            substring = true,
        )
        rule.onNodeWithText("Wieder sperren nach").performScrollTo().assertTextContains("Sofort")
        saveScreenshot(rule.activity.window.decorView, "settings-app-lock-de-dark")
    }
}

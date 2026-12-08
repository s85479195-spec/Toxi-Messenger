// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.domain.tox.DeviceKeyProblem
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ProfileKeyLostScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(problem: DeviceKeyProblem?, setAsideFailed: Boolean = false) {
        rule.setContent {
            ToxiTheme {
                ProfileKeyLostScreen(
                    problem,
                    setAsideFailed,
                    onRetry = { calls += "retry" },
                    onSetAside = { calls += "set aside" },
                    onQuit = { calls += "quit" },
                    onEnterPassword = { calls += "password" },
                )
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun `a lost keystore key is explained as such, not as a password, and nothing is said to be deleted`() {
        show(DeviceKeyProblem.WrappingKeyMissing)

        rule.onNodeWithTag(PROFILE_KEY_LOST_TITLE_TAG).assertExists()
        rule.onNodeWithText("This profile cannot be opened on this device").assertExists()
        rule.onNodeWithText("That key is no longer available or no longer fits", substring = true).assertExists()
        rule.onNodeWithText("This is not about a password: your profile has none.", substring = true).assertExists()
        rule.onNodeWithText("Toxi has not changed or deleted the profile file.").assertExists()
        // The way back: an export, imported after this profile is set aside.
        rule.onNodeWithText("If you exported your profile earlier", substring = true).assertExists()
        rule.onNodeWithText("Details for a bug report: WrappingKeyMissing").assertExists()
        // Nothing asks for a password here.
        rule.onNodeWithText("Password").assertDoesNotExist()
        rule.onNodeWithText("Enter password").assertDoesNotExist()
        rule.onNodeWithText("could not be set aside", substring = true).assertDoesNotExist()
        saveScreenshot(rule.activity.window.decorView, "profile-key-lost")

        rule.onNodeWithText("Try again").performScrollTo().assertHasClickAction().performClick()
        rule.onNodeWithText("Quit").performScrollTo().assertHasClickAction().performClick()
        assertEquals(listOf("retry", "quit"), calls)
    }

    @Test
    fun `setting the profile aside takes a second confirmation that says nothing is deleted`() {
        show(DeviceKeyProblem.KeyRejected)

        rule.onNodeWithText("Set aside and restore…").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Set this profile aside?").assertExists()
        rule.onNodeWithText("Nothing is deleted", substring = true).assertExists()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-key-lost-set-aside")

        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Set this profile aside?").assertDoesNotExist()

        rule.onNodeWithText("Set aside and restore…").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Set aside").performClick()
        rule.waitForIdle()
        assertEquals(listOf("set aside"), calls)
    }

    @Test
    fun `a failed attempt to set it aside is reported`() {
        show(DeviceKeyProblem.WrappingKeyMissing, setAsideFailed = true)
        rule.onNodeWithText(
            "The profile could not be set aside. Nothing was changed; you can try again.",
        ).performScrollTo().assertExists()
    }

    @Test
    fun `a keystore that fails this time is not called a lost key`() {
        show(DeviceKeyProblem.KeystoreError)
        rule.onNodeWithText("This time the keystore did not hand out the key", substring = true).assertExists()
        rule.onNodeWithText("no longer available", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Details for a bug report: KeystoreError").assertExists()
    }

    @Test
    fun `an unreadable key file does not say the profile has no password, and offers the password`() {
        show(DeviceKeyProblem.KeyFileUnreadable)
        rule.onNodeWithText("Toxi cannot read the key file of your Tox profile", substring = true).assertExists()
        rule.onNodeWithText("If you set a password for this profile, enter it instead.", substring = true)
            .assertExists()
        rule.onNodeWithText("your profile has none", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Details for a bug report: KeyFileUnreadable").assertExists()

        rule.onNodeWithText("Enter password").performScrollTo().assertHasClickAction().performClick()
        assertEquals(listOf("password"), calls)
    }

    @Test
    fun `a damaged file is not called a lost key`() {
        show(DeviceKeyProblem.ProfileRejected)
        rule.onNodeWithText("The key is there, but the profile file does not decrypt with it", substring = true)
            .assertExists()
        rule.onNodeWithText("no longer available", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the German texts say the same`() {
        show(DeviceKeyProblem.WrappingKeyMissing)
        rule.onNodeWithText("Dieses Profil lässt sich auf diesem Gerät nicht öffnen").assertExists()
        rule.onNodeWithText("Mit einem Passwort hat das nichts zu tun", substring = true).assertExists()
        rule.onNodeWithText("Toxi hat die Profildatei weder verändert noch gelöscht.").assertExists()
        rule.onNodeWithText("Beiseitelegen und wiederherstellen …").performScrollTo().assertHasClickAction()
        saveScreenshot(rule.activity.window.decorView, "profile-key-lost-de-dark")
    }
}

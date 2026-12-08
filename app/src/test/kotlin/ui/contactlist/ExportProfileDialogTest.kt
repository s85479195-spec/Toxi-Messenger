// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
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
class ExportProfileDialogTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** "password=<it>", "unencrypted" or "dismiss". */
    private val calls = mutableListOf<String>()

    private fun show() {
        rule.setContent {
            ToxiTheme {
                ExportProfileDialog(
                    onExport = { calls += if (it == null) "unencrypted" else "password=$it" },
                    onDismiss = { calls += "dismiss" },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun screenshot(name: String) =
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, name)

    @Test
    fun `the export asks for a password typed twice and says what the file holds`() {
        show()
        rule.onNodeWithText("Export profile").assertExists()
        rule.onNodeWithText("your Tox identity with its secret key", substring = true).assertExists()
        rule.onNodeWithText("other Tox clients, such as qTox, open the file with this password", substring = true)
            .assertExists()
        rule.onNodeWithText("Export").assertIsNotEnabled()

        rule.onNodeWithText("Password for the file").performTextInput("backup")
        rule.onNodeWithText("Export").assertIsNotEnabled()
        rule.onNodeWithText("Repeat the password").performTextInput("back")
        rule.onNodeWithText("The passwords must match").assertIsDisplayed()
        rule.onNodeWithText("Export").assertIsNotEnabled()
        screenshot("profile-export")

        rule.onNodeWithText("Repeat the password").performTextReplacement("backup")
        rule.onNodeWithText("The passwords must match").assertDoesNotExist()
        rule.onNodeWithText("Export").assertIsEnabled().performClick()
        assertEquals(listOf("password=backup"), calls)
    }

    @Test
    fun `an export without a password takes a second, explicit warning`() {
        show()
        rule.onNodeWithText("Export without a password…").performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Export without a password?").assertExists()
        rule.onNodeWithText("Anyone who gets the file", substring = true).assertExists()
        rule.onNodeWithText("can use your identity and see your contact list", substring = true).assertExists()
        screenshot("profile-export-unencrypted")

        // Back to the choice of a password, not out of the export.
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Password for the file").assertExists()

        rule.onNodeWithText("Export without a password…").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Export unencrypted").performClick()
        assertEquals(listOf("unencrypted"), calls)
    }

    @Test
    fun `cancelling exports nothing`() {
        show()
        rule.onNodeWithText("Password for the file").performTextInput("backup")
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss"), calls)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the German texts say the same`() {
        show()
        rule.onNodeWithText("Profil exportieren").assertExists()
        rule.onNodeWithText("Passwort für die Datei").assertExists()
        rule.onNodeWithText("Ohne Passwort exportieren …").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Wer die Datei bekommt", substring = true).assertExists()
        rule.onNodeWithText("Unverschlüsselt exportieren").assertExists()
        screenshot("profile-export-unencrypted-de-dark")
    }
}

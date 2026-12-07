// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.database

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
class DatabaseStartupScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private fun show(state: DatabaseStartupState) {
        rule.setContent {
            ToxiTheme {
                DatabaseStartupScreen(
                    state,
                    onRetry = { calls += "retry" },
                    onContinueUnencrypted = { calls += "continue" },
                    onDeleteHistory = { calls += "delete" },
                )
            }
        }
        rule.waitForIdle()
    }

    private fun screenshot(name: String) = saveScreenshot(rule.activity.window.decorView, name)

    @Test
    fun `while a database is converted the screen says so and offers nothing to press`() {
        show(DatabaseStartupState.Working(migrating = true))

        rule.onNodeWithTag(DATABASE_STARTUP_TITLE_TAG).assertExists()
        rule.onNodeWithText("Encrypting your message history").assertExists()
        rule.onNodeWithText("Try again").assertDoesNotExist()
        rule.onNodeWithText("Delete message history").assertDoesNotExist()
        rule.onNodeWithText("Continue without encryption").assertDoesNotExist()
        screenshot("database-migrating")
    }

    @Test
    fun `an unreadable history is explained without claiming that anything was deleted`() {
        show(DatabaseStartupState.Unreadable("WrappingKeyMissing"))

        rule.onNodeWithText("Toxi cannot read your message history").assertExists()
        rule.onNodeWithText("Toxi has not changed or deleted anything.", substring = true).assertExists()
        rule.onNodeWithText("is not affected", substring = true).assertExists()
        rule.onNodeWithText("Details for a bug report: WrappingKeyMissing").assertExists()
        rule.onNodeWithText("Continue without encryption").assertDoesNotExist()
        screenshot("database-unreadable")

        rule.onNodeWithText("Try again").performScrollTo().assertHasClickAction().performClick()
        assertEquals(listOf("retry"), calls)
    }

    @Test
    fun `deleting the history takes a second, explicit confirmation`() {
        show(DatabaseStartupState.Unreadable("KeyRejected"))

        rule.onNodeWithText("Delete message history").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Delete message history?").assertExists()
        rule.onNodeWithText("This cannot be undone.", substring = true).assertExists()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "database-delete-confirm")

        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Delete message history?").assertDoesNotExist()

        rule.onNodeWithText("Delete message history").performScrollTo().performClick()
        rule.waitForIdle()
        // The dialog's button has the same label as the one that opened it; the dialog is on top.
        rule.onAllNodes(androidx.compose.ui.test.hasText("Delete message history"))[1].performClick()
        rule.waitForIdle()
        assertEquals(listOf("delete"), calls)
    }

    @Test
    fun `a deletion that failed is reported`() {
        show(DatabaseStartupState.Unreadable("Unexpected-IOException", deleteFailed = true))
        rule.onNodeWithText("The database could not be deleted.").assertExists()
    }

    @Test
    fun `a failed encryption says that the history is still unencrypted and lets the user go on`() {
        show(DatabaseStartupState.NotEncrypted("ExportFailed"))

        rule.onNodeWithText("The message history could not be encrypted").assertExists()
        rule.onNodeWithText("still stored unencrypted", substring = true).assertExists()
        rule.onNodeWithText("Details for a bug report: ExportFailed").assertExists()
        rule.onNodeWithText("Delete message history").assertDoesNotExist()
        screenshot("database-not-encrypted")

        rule.onNodeWithText("Continue without encryption").performScrollTo().performClick()
        rule.onNodeWithText("Try again").performScrollTo().performClick()
        assertEquals(listOf("continue", "retry"), calls)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-notnight-xxhdpi")
    fun `the German texts fit and say the same`() {
        show(DatabaseStartupState.Unreadable("WrappingKeyMissing"))
        rule.onNodeWithText("Toxi kann deinen Nachrichtenverlauf nicht lesen").assertExists()
        rule.onNodeWithText("Toxi hat nichts verändert oder gelöscht.", substring = true).assertExists()
        rule.onNodeWithText("Nachrichtenverlauf löschen").performScrollTo().assertHasClickAction()
        screenshot("database-unreadable-de")
    }
}

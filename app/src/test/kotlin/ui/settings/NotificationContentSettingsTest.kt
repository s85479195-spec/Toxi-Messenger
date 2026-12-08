// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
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
import im.toxi.app.settings.NotificationContent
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

/** What notifications show, in Privacy and security: the row, the sheet and what each choice says. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class NotificationContentSettingsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val chosen = mutableListOf<NotificationContent>()

    private fun show(content: NotificationContent) {
        val state = SettingsState(nospam = 0x12AB34CD, notificationContent = content)
        val actions = SettingsActions(onNotificationContent = { chosen += it })
        rule.setContent { ToxiTheme { SettingsScreen(state, actions) } }
        rule.waitForIdle()
    }

    private fun row() = rule.onNodeWithTag(NOTIFICATION_CONTENT_TAG).performScrollTo()

    @Test
    fun `the row says what is shown, and the sheet what each choice leaves out`() {
        show(NotificationContent.NameAndMessage)
        row().assertTextContains("Notifications show").assertTextContains("Name and message")
        saveScreenshot(rule.activity.window.decorView, "settings-notification-content-row")
        row().performClick()

        rule.onNodeWithText("What is left out is not in the notification at all", substring = true)
            .assertIsDisplayed()
        // Two paragraphs: what is left out, and when it applies.
        rule.onNodeWithText("cannot show it.\n\nThis applies to new notifications.", substring = true)
            .assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-notification-content")
        rule.onNode(hasText("Name and message") and isSelectable()).assertIsSelected()
        rule.onNode(hasText("Name only") and isSelectable()).assertIsNotSelected()
        rule.onNodeWithText("not what they say", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Calls do not say who is calling.", substring = true).performScrollTo().assertIsDisplayed()

        // Nothing is claimed about encryption or security.
        val sheet = rule.onNodeWithText("What is left out", substring = true)
            .fetchSemanticsNode().config[SemanticsProperties.Text].joinToString(" ")
        for (claim in listOf("secur", "encrypt", "safe")) assertFalse(sheet.contains(claim, ignoreCase = true), claim)

        rule.onNode(hasText("No name or message") and isSelectable()).performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf(NotificationContent.Nothing), chosen)
    }

    @Test
    fun `choosing what is already chosen changes nothing`() {
        show(NotificationContent.NameOnly)
        row().assertTextContains("Name only").performClick()
        rule.onNode(hasText("Name only") and isSelectable()).assertIsSelected().performClick()
        rule.waitForIdle()
        assertEquals(emptyList(), chosen)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `in German`() {
        show(NotificationContent.Nothing)
        row().assertTextContains("Benachrichtigungen zeigen").assertTextContains("Weder Name noch Nachricht")
            .performClick()
        rule.onNodeWithText("Anrufe sagen nicht, wer anruft.", substring = true).performScrollTo().assertIsDisplayed()
        saveScreenshot(
            checkNotNull(ShadowDialog.getLatestDialog().window).decorView,
            "settings-notification-content-de-dark",
        )
    }
}

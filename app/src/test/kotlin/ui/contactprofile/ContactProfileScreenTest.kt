// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.design.groupKey
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.UserStatus
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val KEY = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ContactProfileScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val grace = ContactProfileState.Found(
        name = "Grace Hopper",
        statusMessage = "It is easier to ask forgiveness than permission",
        status = UserStatus.Away,
        connection = ConnectionStatus.UDP,
        publicKey = KEY,
    )

    private var back = 0
    private var messages = 0
    private var copies = 0
    private var deletions = 0

    @Test
    fun `the profile shows name, status message, presence in words, connection and the whole key`() {
        show(grace)

        rule.onNodeWithText("Grace Hopper").assertIsDisplayed()
        rule.onNodeWithText("It is easier to ask forgiveness than permission").assertIsDisplayed()
        rule.onNodeWithText("Away").assertIsDisplayed()
        rule.onNodeWithText("Connected (UDP)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Direct connection").assertIsDisplayed()
        rule.onNodeWithText("Public key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(groupKey(KEY)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `an offline contact is offline whatever status it had, and can still be written to`() {
        show(grace.copy(connection = ConnectionStatus.None))

        // Below the avatar and as the connection.
        rule.onAllNodesWithText("Offline").assertCountEquals(2)
        rule.onNodeWithText("Away").assertDoesNotExist()
        rule.onNodeWithText("Message").performClick()
        assertEquals(1, messages)
    }

    @Test
    fun `a relayed connection is named as such`() {
        show(grace.copy(connection = ConnectionStatus.TCP, status = UserStatus.Busy))
        rule.onNodeWithText("Busy").assertIsDisplayed()
        rule.onNodeWithText("Connected (TCP)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Through a relay").assertIsDisplayed()
    }

    @Test
    fun `a contact without a name is unknown`() {
        show(grace.copy(name = ""))
        rule.onNodeWithText("Unknown").assertIsDisplayed()
    }

    @Test
    fun `while Toxi is not connected the profile explains why the contact looks offline`() {
        show(grace.copy(connection = ConnectionStatus.None, selfConnected = false))
        rule.onNodeWithText("Toxi is not connected, so every contact appears offline.").assertIsDisplayed()
    }

    @Test
    fun `message, copy and back each fire once`() {
        show(grace)

        rule.onNodeWithText("Message").performClick()
        assertEquals(listOf(1, 0, 0, 0), listOf(messages, copies, back, deletions))

        rule.onNodeWithContentDescription("Copy public key")
            .performScrollTo()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(1, 1, 0, 0), listOf(messages, copies, back, deletions))

        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf(1, 1, 1, 0), listOf(messages, copies, back, deletions))
    }

    @Test
    @Config(qualifiers = "+night")
    fun `deleting asks first, says what is lost and happens once when confirmed`() {
        show(grace)

        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        assertEquals(0, deletions)
        rule.onNodeWithText("Really delete \"Grace Hopper\" from contacts?").assertIsDisplayed()
        rule.onNodeWithText(
            "The chat history with this contact and the files received from them that Toxi stored are deleted " +
                "from this device.",
        ).assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-contact-delete-dark")

        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, deletions)
        rule.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test
    fun `cancelling the question deletes nothing`() {
        show(grace)

        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(0, deletions)
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Delete contact").assertHasClickAction()
    }

    @Test
    fun `a long name is shortened in the question`() {
        show(grace.copy(name = "N".repeat(40)))
        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        rule.onNodeWithText("Really delete \"${"N".repeat(31)}…\" from contacts?").assertIsDisplayed()
    }

    @Test
    fun `a contact that is gone is reported and offers the way back`() {
        var state: ContactProfileState by mutableStateOf(grace)
        rule.setContent { ToxiTheme { Screen(state) } }
        rule.onNodeWithText("Delete contact").performScrollTo().performClick()

        state = ContactProfileState.NotFound
        rule.onNodeWithText("Contact not found").assertIsDisplayed()
        // The question about a contact that no longer exists is gone too.
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, back)
        saveScreenshot(rule.activity.window.decorView, "profile-contact-not-found-light")
    }

    @Test
    fun `nothing is shown before the contact has been read`() {
        show(ContactProfileState.Loading)
        rule.onNodeWithText("Profile").assertIsDisplayed()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithText("Contact not found").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `contact profile in the dark theme`() = render("profile-contact-dark", grace)

    @Test
    fun `contact profile in the light theme`() = render("profile-contact-light", grace)

    @Test
    @Config(qualifiers = "+night")
    fun `contact profile of an offline contact while Toxi is not connected`() = render(
        "profile-contact-offline-dark",
        grace.copy(name = "", statusMessage = "...", connection = ConnectionStatus.None, selfConnected = false),
    )

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `contact profile on a small screen with the largest font stays usable`() {
        show(grace)
        saveScreenshot(rule.activity.window.decorView, "profile-contact-dark-small-large-font")
        // The screen scrolls instead of clipping: every action can still be reached.
        rule.onNodeWithText("Message").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy public key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Delete contact").performScrollTo().assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-dark-small-large-font-end")
    }

    private fun render(name: String, state: ContactProfileState) {
        show(state)
        rule.onNodeWithText("Message").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    private fun show(state: ContactProfileState) {
        rule.setContent { ToxiTheme { Screen(state) } }
        rule.waitForIdle()
    }

    @Composable
    private fun Screen(state: ContactProfileState) = ContactProfileScreen(
        state = state,
        onBack = { back++ },
        onMessage = { messages++ },
        onCopyKey = { copies++ },
        onDelete = { deletions++ },
    )
}

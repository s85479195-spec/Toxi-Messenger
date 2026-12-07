// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.call

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.Contact
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val KEY = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"
private const val MIC = "Microphone control"
private const val SPEAKER = "Toggle speakerphone"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class CallScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val contact = Contact(KEY, name = "Margaret Hamilton")

    private fun state(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    @Test
    fun `the call names the contact and claims nothing about the other side`() {
        rule.setContent { ToxiTheme { CallScreen(contact, true, false, {}, {}, {}, {}) } }

        rule.onNodeWithText("Margaret Hamilton").assertIsDisplayed()
        rule.onNodeWithText("Audio call").assertIsDisplayed()
        rule.onNodeWithText("Your microphone is on").assertIsDisplayed()
    }

    @Test
    fun `the microphone switch follows what is really sent`() {
        var sending by mutableStateOf(false)
        var toggles = 0
        rule.setContent { ToxiTheme { CallScreen(contact, sending, false, { toggles++ }, {}, {}, {}) } }

        rule.onNodeWithText("Your microphone is off").assertIsDisplayed()
        rule.onNodeWithContentDescription(MIC).assertIsOff().assert(state("Off")).performClick()
        assertEquals(1, toggles)
        // Asking is not sending: the switch stays off until audio is sent (the permission may be refused).
        rule.onNodeWithContentDescription(MIC).assertIsOff()

        sending = true
        rule.onNodeWithContentDescription(MIC).assertIsOn().assert(state("On"))
        rule.onNodeWithText("Your microphone is on").assertIsDisplayed()
    }

    @Test
    fun `speakerphone, end call and back to chat each do their one thing`() {
        val calls = mutableListOf<String>()
        rule.setContent {
            ToxiTheme {
                CallScreen(
                    contact,
                    sendingAudio = true,
                    speakerphoneOn = true,
                    onToggleMicrophone = { calls += "mic" },
                    onToggleSpeakerphone = { calls += "speaker" },
                    onEndCall = { calls += "end" },
                    onBackToChat = { calls += "chat" },
                )
            }
        }

        rule.onNodeWithContentDescription(SPEAKER).assertIsOn().performClick()
        rule.onNodeWithContentDescription("Return to chat").performClick()
        rule.onNodeWithContentDescription("End call").performClick()
        assertEquals(listOf("speaker", "chat", "end"), calls)
    }

    @Test
    fun `every control is large enough to touch`() {
        rule.setContent { ToxiTheme { CallScreen(contact, true, false, {}, {}, {}, {}) } }
        for (control in listOf(MIC, SPEAKER, "End call", "Return to chat")) {
            rule.onNodeWithContentDescription(control).assertWidthIsAtLeast(48.dp).assertHeightIsAtLeast(48.dp)
        }
    }

    @Test
    fun `the controls work before the contact is loaded`() {
        var ended = 0
        rule.setContent { ToxiTheme { CallScreen(null, false, false, {}, {}, { ended++ }, {}) } }
        rule.onNodeWithContentDescription("End call").performClick()
        assertEquals(1, ended)
    }

    @Test
    fun `renders by day`() = render("call-light", sending = true, speaker = false)

    @Test
    @Config(qualifiers = "+night")
    fun `renders at night`() = render("call-dark", sending = true, speaker = true)

    @Test
    @Config(qualifiers = "+night")
    fun `renders muted at night`() = render("call-dark-muted", sending = false, speaker = false)

    @Test
    @Config(qualifiers = "+ar-ldrtl-night")
    fun `renders right to left`() = render("call-dark-rtl", sending = true, speaker = false)

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `stays usable on a small screen with the largest font`() {
        rule.setContent { ToxiTheme { CallScreen(contact, false, false, {}, {}, {}, {}) } }
        for (control in listOf(MIC, SPEAKER, "End call", "Return to chat")) {
            rule.onNodeWithContentDescription(control).assertIsDisplayed()
        }
        saveScreenshot(rule.activity.window.decorView, "call-dark-small-large-font")
    }

    private fun render(name: String, sending: Boolean, speaker: Boolean) {
        rule.setContent { ToxiTheme { CallScreen(contact, sending, speaker, {}, {}, {}, {}) } }
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, name)
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// A valid Tox ID (public key, nospam, checksum), from the tests of the domain module.
private const val TOX_ID = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39218F515C39A6"
private const val PUBLIC_KEY = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER_KEY = "A6518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A31"
private const val DEFAULT_MESSAGE = "Talk to me on Toxi like a reasonable human being."

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class AddContactScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val added = mutableListOf<Pair<String, String>>()
    private var scans = 0

    private fun show(
        toxId: String = "",
        message: String = DEFAULT_MESSAGE,
        own: String = OTHER_KEY,
        contacts: Set<String> = emptySet(),
        camera: Boolean = true,
        adding: Boolean = false,
        addError: String? = null,
    ) = rule.setContent {
        ToxiTheme {
            AddContactScreen(
                toxId = TextFieldState(toxId),
                message = TextFieldState(message),
                ownPublicKey = own,
                contactKeys = contacts,
                onScan = if (camera) ({ scans++ }) else null,
                onAdd = { id, text -> added += id to text },
                onBack = {},
                adding = adding,
                addError = addError,
            )
        }
    }

    @Test
    fun `the checks of a Tox ID come in the order of the old screen`() {
        assertEquals(ToxIdProblem.Empty, toxIdProblem("", OTHER_KEY, emptySet()))
        assertEquals(ToxIdProblem.NotHex, toxIdProblem("XYZ", OTHER_KEY, emptySet()))
        assertEquals(ToxIdProblem.Length(4), toxIdProblem("7651", OTHER_KEY, emptySet()))
        assertEquals(ToxIdProblem.Checksum, toxIdProblem(TOX_ID.dropLast(1) + "7", OTHER_KEY, emptySet()))
        assertEquals(ToxIdProblem.Self, toxIdProblem(TOX_ID, PUBLIC_KEY, emptySet()))
        assertEquals(ToxIdProblem.AlreadyContact, toxIdProblem(TOX_ID, OTHER_KEY, setOf(PUBLIC_KEY)))
        assertNull(toxIdProblem(TOX_ID, OTHER_KEY, setOf(OTHER_KEY)))
    }

    @Test
    fun `a pasted link is brought into the form Tox uses`() {
        assertEquals(TOX_ID, normalizeToxId("tox:" + TOX_ID.lowercase()))
        assertEquals(TOX_ID, normalizeToxId(" ${TOX_ID.take(40)}\n${TOX_ID.drop(40)} "))
        // Mistakes stay visible.
        assertEquals("NOT-HEX", normalizeToxId("not-hex"))
    }

    @Test
    fun `a valid ID and a message can be added`() {
        show()

        // Nothing typed is not a mistake yet.
        rule.onNodeWithText("Add").assertIsNotEnabled()
        rule.onAllNodesWithText("Tox ID must be 76 characters (0/76)").assertCountEquals(0)

        rule.onNodeWithText("Tox ID").performTextInput("tox:" + TOX_ID.lowercase())
        rule.onNodeWithText("Add").assertIsEnabled().performClick()
        assertEquals(listOf(TOX_ID to DEFAULT_MESSAGE), added)
    }

    @Test
    fun `what is wrong with the ID is said and blocks adding`() {
        show()
        val field = rule.onNodeWithText("Tox ID")

        field.performTextInput("7651")
        rule.onNodeWithText("Tox ID must be 76 characters (4/76)").assertIsDisplayed()
        field.performTextInput("zz")
        rule.onNodeWithText("Only hex allowed").assertIsDisplayed()
        field.performTextClearance()
        field.performTextInput(TOX_ID.dropLast(1) + "7")
        rule.onNodeWithText("Invalid checksum").assertIsDisplayed()
        rule.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun `the own ID and an existing contact cannot be added`() {
        show(toxId = TOX_ID, own = PUBLIC_KEY)
        rule.onNodeWithText("You can't add yourself").assertIsDisplayed()
        rule.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun `an existing contact cannot be added again`() {
        show(toxId = TOX_ID, contacts = setOf(PUBLIC_KEY))
        rule.onNodeWithText("A contact with that Tox ID already exists").assertIsDisplayed()
        rule.onNodeWithText("Add").assertIsNotEnabled()
    }

    @Test
    fun `nothing is added twice while a contact is being added`() {
        show(toxId = TOX_ID, adding = true)

        rule.onNodeWithText("Add").assertIsNotEnabled().performClick()
        assertEquals(emptyList(), added)
    }

    @Test
    fun `a contact that Tox refuses is reported and can be tried again`() {
        show(toxId = TOX_ID, addError = "Tox did not accept this contact (ALREADY_SENT).")

        rule.onNodeWithText("Tox did not accept this contact (ALREADY_SENT).").assertIsDisplayed()
        rule.onNodeWithText("Add").assertIsEnabled().performClick()
        assertEquals(listOf(TOX_ID to DEFAULT_MESSAGE), added)
    }

    @Test
    fun `a link is recognized however its scheme is written`() {
        assertEquals(TOX_ID, normalizeToxId("Tox:" + TOX_ID.lowercase()))
        assertEquals(TOX_ID, normalizeToxId("tox:$TOX_ID"))
    }

    @Test
    fun `an empty message blocks adding`() {
        show(toxId = TOX_ID, message = "")
        rule.onNodeWithText("Write something to send first").assertIsDisplayed()
        rule.onNodeWithText("Add").assertIsNotEnabled()

        rule.onNodeWithText("Message").performTextInput("Hello")
        rule.onNodeWithText("Add").assertIsEnabled()
    }

    @Test
    fun `the message cannot grow past what a friend request carries`() {
        show(toxId = TOX_ID, message = "")
        rule.onNodeWithText("Message").performTextInput("é".repeat(600))
        rule.onNodeWithText("Add").performClick()
        // 921 bytes hold 460 two-byte characters.
        assertEquals(460, added.single().second.length)
    }

    @Test
    fun `the scanner is offered only with a camera`() {
        show(camera = false)
        rule.onAllNodesWithText("Scan QR code").assertCountEquals(0)
    }

    @Test
    fun `the scan button starts the scanner`() {
        show()
        rule.onNodeWithText("Scan QR code").performClick()
        assertEquals(1, scans)
    }

    @Test
    fun `renders by day`() = render("add-contact-light")

    @Test
    @Config(qualifiers = "+night")
    fun `renders at night`() = render("add-contact-dark")

    @Test
    @Config(qualifiers = "+night")
    fun `renders a mistake`() {
        show(toxId = TOX_ID.dropLast(1) + "7")
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "add-contact-error-dark")
    }

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `stays usable on a small screen with the largest font`() {
        show(toxId = TOX_ID)
        rule.onNodeWithText("Add").assertExists()
        saveScreenshot(rule.activity.window.decorView, "add-contact-dark-small-large-font")
    }

    private fun render(name: String) {
        show(toxId = TOX_ID)
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, name)
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.userprofile

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.design.QR_QUIET_ZONE
import im.toxi.app.ui.design.groupKey
import im.toxi.app.ui.design.qrCodeBitmap
import im.toxi.app.ui.design.qrCodeOf
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.UserStatus
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val TOX_ID = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39218F515C39A6"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class UserProfileScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val ada = UserProfileState(
        name = "Ada Lovelace",
        statusMessage = "Brought to you live, by Toxi",
        status = UserStatus.None,
        connected = true,
        toxId = TOX_ID,
    )

    private val names = mutableListOf<String>()
    private val statusMessages = mutableListOf<String>()
    private val statuses = mutableListOf<UserStatus>()
    private var back = 0
    private var sharedId = 0
    private var copiedId = 0
    private var sharedQr = 0

    @Test
    fun `the profile shows the name, the status message, the status in words and the whole Tox ID`() {
        show(ada)

        rule.onNodeWithText("Ada Lovelace").assertIsDisplayed()
        rule.onNodeWithText("Brought to you live, by Toxi").assertIsDisplayed()
        // Once below the avatar and once as the selected choice.
        rule.onAllNodesWithText("Available").assertCountEquals(2)
        rule.onNodeWithText(groupKey(TOX_ID)).assertIsDisplayed()
        rule.onNodeWithText("Connecting…").assertDoesNotExist()
    }

    @Test
    fun `without a connection the profile says so instead of showing the chosen status as reachable`() {
        show(ada.copy(connected = false, status = UserStatus.Away))

        rule.onNodeWithText("Connecting…").assertIsDisplayed()
        rule.onNodeWithText("Toxi is not connected. Changes you make here reach your contacts once it is.")
            .assertIsDisplayed()
        // The choice itself stays visible and selected.
        rule.onNodeWithText("Away").performScrollTo().assertIsSelected()
    }

    @Test
    fun `an empty name is shown as missing, not invented`() {
        show(ada.copy(name = ""))
        rule.onNodeWithText("No name set").assertIsDisplayed()
    }

    @Test
    fun `back leaves the screen`() {
        show(ada)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }

    @Test
    fun `the name is edited in a dialog and cannot grow past the limit of the Tox protocol`() {
        show(ada)

        rule.onNodeWithText("Change your nickname").performScrollTo().performClick()
        // 100 two-byte characters are 200 bytes; Tox allows 128, which is 64 of them.
        rule.onNode(hasSetTextAction()).performTextReplacement("é".repeat(100))
        rule.onNodeWithText("Maximum length reached").assertIsDisplayed()
        rule.onNodeWithText("Update").performClick()

        assertEquals(listOf("é".repeat(64)), names)
        rule.onNodeWithText("Update").assertDoesNotExist()
    }

    @Test
    fun `the name dialog starts with the current name and saves it trimmed`() {
        show(ada)

        rule.onNodeWithText("Change your nickname").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).assert(hasText("Ada Lovelace"))
        rule.onNode(hasSetTextAction()).performTextReplacement("  Grace Hopper ")
        rule.onNodeWithText("Update").performClick()

        assertEquals(listOf("Grace Hopper"), names)
        assertEquals(emptyList(), statusMessages)
    }

    @Test
    fun `cancelling an edit changes nothing`() {
        show(ada)

        rule.onNodeWithText("Change your nickname").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Someone else")
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(emptyList(), names)
        rule.onNodeWithText("Update").assertDoesNotExist()
    }

    @Test
    fun `the status message is limited to 1007 bytes`() {
        show(ada)

        rule.onNodeWithText("Change your status message").performScrollTo().performClick()
        // The euro sign takes three bytes: 335 of them are 1005 bytes, a 336th would not fit.
        rule.onNode(hasSetTextAction()).performTextReplacement("€".repeat(500))
        rule.onNodeWithText("Update").performClick()

        assertEquals(listOf("€".repeat(335)), statusMessages)
        assertEquals(emptyList(), names)
    }

    @Test
    fun `an empty status message can be saved`() {
        show(ada)

        rule.onNodeWithText("Change your status message").performScrollTo().performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("")
        rule.onNodeWithText("Update").performClick()

        assertEquals(listOf(""), statusMessages)
    }

    @Test
    fun `choosing a status sets it once and choosing the current one does nothing`() {
        show(ada)

        rule.onNodeWithText("Busy").performScrollTo().performClick()
        assertEquals(listOf(UserStatus.Busy), statuses)

        // The screen still shows "available": nothing came back from the database in this test.
        rule.onAllNodesWithText("Available")[1].performScrollTo().performClick()
        assertEquals(listOf(UserStatus.Busy), statuses)
    }

    @Test
    fun `the selected status follows the profile`() {
        var state by mutableStateOf(ada)
        rule.setContent { ToxiTheme { Screen(state) } }

        state = ada.copy(status = UserStatus.Busy)
        rule.onAllNodesWithText("Busy")[1].performScrollTo().assertIsSelected()
    }

    @Test
    fun `share and copy each fire once`() {
        show(ada)

        rule.onNodeWithText("Share Tox ID").performScrollTo().performClick()
        assertEquals(listOf(1, 0, 0), listOf(sharedId, copiedId, sharedQr))

        rule.onNodeWithText("Copy").performScrollTo().performClick()
        assertEquals(listOf(1, 1, 0), listOf(sharedId, copiedId, sharedQr))
    }

    @Test
    @Config(qualifiers = "+night")
    fun `the QR code opens in a sheet and is shared as a picture once`() {
        show(ada)

        rule.onNodeWithText("QR code").performScrollTo().performClick()
        rule.onNodeWithContentDescription("QR code of your Tox ID").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-own-qr-dark")

        rule.onNodeWithText("Share").performClick()
        assertEquals(listOf(0, 0, 1), listOf(sharedId, copiedId, sharedQr))

        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("QR code of your Tox ID").assertDoesNotExist()
        assertEquals(listOf(0, 0, 1), listOf(sharedId, copiedId, sharedQr))
    }

    @Test
    fun `the QR code holds the tox URI and keeps its quiet zone in the shared picture`() {
        assertEquals("tox:$TOX_ID", toxUri(TOX_ID))

        val bitmap = qrCodeBitmap(toxUri(TOX_ID), sizePx = 1024, paddingPx = 200)
        assertEquals(1424, bitmap.width)
        assertEquals(1424, bitmap.height)
        // The margin is white and wider than the four modules a scanner needs.
        val module = 1024 / qrCodeOf(toxUri(TOX_ID)).size
        assertTrue(200 >= QR_QUIET_ZONE * module)
        for (i in 0 until 1424 step 16) {
            assertEquals(Color.WHITE, bitmap.getPixel(i, 100))
            assertEquals(Color.WHITE, bitmap.getPixel(100, i))
        }
        // The finder pattern starts right after the margin.
        assertEquals(Color.BLACK, bitmap.getPixel(200 + module / 2, 200 + module / 2))
    }

    @Test
    fun `keys are grouped for reading`() {
        assertEquals("7651 8406 F6", groupKey("76518406F6"))
        assertEquals(TOX_ID, groupKey(TOX_ID).replace(" ", ""))
    }

    @Test
    fun `nothing is shown before the profile has been read`() {
        show(null)
        rule.onNodeWithText("Profile").assertIsDisplayed()
        rule.onNodeWithText("Tox ID").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `own profile in the dark theme`() = render("profile-own-dark", ada)

    @Test
    fun `own profile in the light theme`() = render("profile-own-light", ada)

    @Test
    @Config(qualifiers = "+night")
    fun `own profile while not connected`() =
        render("profile-own-offline-dark", ada.copy(connected = false, status = UserStatus.Busy))

    @Test
    @Config(qualifiers = "+night")
    fun `the name dialog in the dark theme`() {
        show(ada)
        rule.onNodeWithText("Change your nickname").performScrollTo().performClick()
        rule.onNodeWithText("Update").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-own-name-dark")
    }

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `own profile on a small screen with the largest font stays usable`() {
        show(ada.copy(name = "Augusta Ada King, Countess of Lovelace"))
        // The screen scrolls instead of clipping: every action can still be reached.
        for (action in listOf("Share Tox ID", "Copy", "QR code", "Change your nickname", "Busy")) {
            rule.onNodeWithText(action).performScrollTo().assertIsDisplayed()
        }
        saveScreenshot(rule.activity.window.decorView, "profile-own-dark-small-large-font-end")
        rule.onNodeWithText("Tox ID").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-own-dark-small-large-font")
    }

    @Test
    fun `own profile from right to left keeps the Tox ID readable`() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) { ToxiTheme { Screen(ada) } }
        }
        rule.onNodeWithText(groupKey(TOX_ID)).assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "profile-own-light-rtl")
    }

    private fun render(name: String, state: UserProfileState) {
        show(state)
        rule.onNodeWithText("Tox ID").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    private fun show(state: UserProfileState?) {
        rule.setContent { ToxiTheme { Screen(state) } }
        rule.waitForIdle()
    }

    @Composable
    private fun Screen(state: UserProfileState?) = UserProfileScreen(
        state = state,
        onBack = { back++ },
        onSetName = names::add,
        onSetStatusMessage = statusMessages::add,
        onSetStatus = statuses::add,
        onShareId = { sharedId++ },
        onCopyId = { copiedId++ },
        onShareQr = { sharedQr++ },
    )
}

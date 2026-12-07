// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.vpn

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.app.vpn.OPENVPN_PACKAGE
import im.toxi.app.vpn.OpenVpnLevel
import im.toxi.app.vpn.OpenVpnProfile
import im.toxi.domain.vpn.OvpnConfig
import im.toxi.domain.vpn.VpnState
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val ABOUT_DOES =
    "With a VPN, your contacts and the Tox nodes Toxi connects to see the VPN's address instead of yours."
private const val ABOUT_PROVIDER =
    "The VPN provider sees that you use Tox, when and how much, and knows your real address."
private const val ABOUT_NOT = "It changes only the address others see. Your Tox ID, your name and status, " +
    "who your contacts are and when you are online are not hidden by it."
private const val ABOUT_LOCAL = "A firewall or ad blocker that works as a local VPN on this device counts as a VPN too"
private const val SYSTEM_HINT = "Only Android itself can block every connection outside the VPN"
private const val LIMIT = "Toxi's switch reacts after the VPN is gone; for a moment data can still leave"
private const val MISSING = "To use an .ovpn file, install the app “OpenVPN for Android”"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class VpnScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()

    private val recording = VpnActions(
        onBack = { calls += "back" },
        onVpnOnly = { calls += "vpnOnly=$it" },
        onConsent = { calls += "consent" },
        onRetry = { calls += "retry" },
        onImport = { calls += "import" },
        onConfirmImport = { calls += "confirm" },
        onDismissImport = { calls += "dismiss" },
        onChooseProfile = { calls += "choose" },
        onProfileChosen = { calls += "chosen=${it?.name}" },
        onConnect = { calls += "connect" },
        onDisconnect = { calls += "disconnect" },
        onSystemSettings = { calls += "system" },
        onNoticeShown = { calls += "noticeShown" },
    )

    private val home = OpenVpnProfile("uuid-home", "Home")
    private val work = OpenVpnProfile("uuid-work", "Work VPN")
    private val ready = VpnUiState(vpn = VpnState.NoVpn, openVpn = OpenVpnUi.Ready(OpenVpnLevel.NotConnected))

    private val review = ImportReview(
        "Work VPN",
        OvpnConfig.Result.Accepted(
            config = "client\nremote vpn.example 1194\n",
            removed = listOf(OvpnConfig.Removed(3, "script-security"), OvpnConfig.Removed(4, "up")),
            asksForCredentials = true,
            carriesCredentials = false,
            carriesPrivateKey = true,
        ),
    )

    private fun show(state: () -> VpnUiState) {
        rule.setContent { ToxiTheme { VpnScreen(state(), recording) } }
        rule.waitForIdle()
    }

    private fun show(state: VpnUiState) = show { state }

    @Test
    fun `the switch is off by default and passes a change on`() {
        var state by mutableStateOf(ready)
        show { state }

        rule.onNodeWithTag("vpn-only").assertIsOff().performClick()
        assertEquals(listOf("vpnOnly=true"), calls)
        rule.onNodeWithTag("vpn-state").assertTextEquals("No VPN is active for Toxi.")
        rule.onAllNodesWithText("While this is on", substring = true).assertCountEquals(0)

        state = ready.copy(vpnOnly = true)
        rule.onNodeWithTag("vpn-only").assertIsOn()
        rule.onNodeWithTag("vpn-state").assertTextEquals("No VPN is active for Toxi. Tox is paused.")
        rule.onNodeWithText(
            "While this is on, Tox does not announce itself in the local network, and its UDP traffic uses IPv4 only.",
        ).assertIsDisplayed()
    }

    @Test
    fun `the state line says what the guard sees, and whether that pauses Tox`() {
        var state by mutableStateOf(ready.copy(vpnOnly = true))
        show { state }
        val said = mapOf(
            VpnState.VpnActive to "A VPN is active for Toxi.",
            VpnState.PartialVpn to "A VPN is active for Toxi, but it lets some internet addresses pass beside it " +
                "(split tunnelling). Tox is paused.",
            VpnState.Unknown to "Android does not tell Toxi whether a VPN carries its traffic. Tox stays paused.",
            VpnState.NoVpn to "No VPN is active for Toxi. Tox is paused.",
        )
        for ((vpn, text) in said) {
            state = state.copy(vpn = vpn)
            rule.onNodeWithTag("vpn-state").assertTextEquals(text)
        }
        state = state.copy(vpnOnly = false, vpn = VpnState.PartialVpn)
        rule.onNodeWithTag("vpn-state").assertTextEquals(
            "A VPN is active for Toxi, but it lets some internet addresses pass beside it (split tunnelling).",
        )
    }

    @Test
    fun `what the switch does and does not protect, and its limit, are said on the screen`() {
        show(ready)
        for (text in listOf(ABOUT_DOES, ABOUT_PROVIDER, ABOUT_NOT)) {
            rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
        rule.onNodeWithText(ABOUT_LOCAL, substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(SYSTEM_HINT, substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(LIMIT, substring = true).assertIsDisplayed()
        // Android's own VPN settings are one tap away.
        rule.onNodeWithText("Open Android's VPN settings").performScrollTo().performClick()
        assertEquals(listOf("system"), calls)
    }

    @Test
    fun `before OpenVPN for Android was asked nothing is said about it`() {
        show(ready.copy(openVpn = OpenVpnUi.Checking))
        rule.onAllNodesWithText("OpenVPN for Android").assertCountEquals(0)
        rule.onAllNodesWithText("Import .ovpn file").assertCountEquals(0)
        rule.onNodeWithText("Open Android's VPN settings").assertExists()
    }

    @Test
    fun `without OpenVPN for Android its rows are replaced by an explanation`() {
        show(ready.copy(openVpn = OpenVpnUi.NotInstalled, profile = home))
        rule.onNodeWithText(MISSING, substring = true).performScrollTo().assertIsDisplayed()
        for (row in listOf("Import .ovpn file", "Profile", "Connect", "Disconnect")) {
            rule.onAllNodesWithText(row).assertCountEquals(0)
        }
        // The switch works with any VPN app all the same.
        rule.onNodeWithTag("vpn-only").assertIsEnabled()
    }

    @Test
    fun `the question of OpenVPN for Android and a retry are reachable`() {
        var state by mutableStateOf(ready.copy(openVpn = OpenVpnUi.NeedsConsent(consent)))
        show { state }
        rule.onNodeWithText("Allow Toxi to control OpenVPN for Android").performScrollTo().performClick()
        assertEquals(listOf("consent"), calls)

        state = ready.copy(openVpn = OpenVpnUi.Unreachable)
        rule.onNodeWithText("OpenVPN for Android does not answer.").assertExists()
        rule.onNodeWithText("Try again").performScrollTo().performClick()
        assertEquals(listOf("consent", "retry"), calls)
    }

    @Test
    fun `every row for OpenVPN for Android does what it says`() {
        var state by mutableStateOf(ready)
        show { state }

        rule.onNodeWithTag("openvpn-level").assertTextEquals("OpenVPN for Android: not connected")
        rule.onNodeWithText("Import .ovpn file").performScrollTo().performClick()
        rule.onNodeWithText("None chosen").performScrollTo().performClick()
        // Without a profile there is nothing to connect.
        rule.onAllNodesWithText("Connect").assertCountEquals(0)
        assertEquals(listOf("import", "choose"), calls)

        state = ready.copy(profile = work)
        rule.onNodeWithText("Work VPN").assertExists()
        rule.onNodeWithText("Connect").performScrollTo().performClick()
        assertEquals(listOf("import", "choose", "connect"), calls)

        for ((level, text) in listOf(
            OpenVpnLevel.Connecting to "OpenVPN for Android: connecting…",
            OpenVpnLevel.WaitingForUser to "OpenVPN for Android is waiting for your input",
            OpenVpnLevel.Connected to "OpenVPN for Android: connected",
        )) {
            state = ready.copy(profile = work, openVpn = OpenVpnUi.Ready(level))
            rule.onNodeWithTag("openvpn-level").assertTextEquals(text)
            rule.onAllNodesWithText("Connect").assertCountEquals(0)
        }
        rule.onNodeWithText("Disconnect").performScrollTo().performClick()
        assertEquals(listOf("import", "choose", "connect", "disconnect"), calls)

        // A failed sign-in leaves nothing to disconnect: Connect is offered again.
        state = ready.copy(profile = work, openVpn = OpenVpnUi.Ready(OpenVpnLevel.AuthFailed))
        rule.onNodeWithTag("openvpn-level").assertTextEquals("OpenVPN for Android: sign-in failed")
        rule.onNodeWithText("Connect").assertExists()
        rule.onAllNodesWithText("Disconnect").assertCountEquals(0)
    }

    @Test
    fun `while a request is under way the rows wait`() {
        show(ready.copy(profile = work, busy = true))
        for (row in listOf("Import .ovpn file", "Profile", "Connect")) {
            rule.onNodeWithText(row).performScrollTo().assertIsNotEnabled()
        }
        rule.onNodeWithText("Import .ovpn file").performClick()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `a profile is chosen in a sheet`() {
        show(ready.copy(profile = home, choices = listOf(home, work)))
        rule.onNodeWithText("Choose profile").assertIsDisplayed()
        // "Home" also stands in the profile row underneath; the one in the sheet is the selectable one.
        rule.onNode(hasText("Home") and isSelectable()).assertIsSelected()
        rule.onNodeWithText("Work VPN").performClick()
        assertEquals(listOf("chosen=Work VPN"), calls)
    }

    @Test
    fun `the review names what is left out and what the file holds, and only the button hands it over`() {
        var state by mutableStateOf(ready.copy(review = review))
        show { state }

        rule.onNodeWithText("Hand over profile").assertIsDisplayed()
        rule.onNodeWithText("“Work VPN” will be stored in OpenVPN for Android", substring = true).assertExists()
        rule.onNodeWithText("Line 3: script-security").assertExists()
        rule.onNodeWithText("Line 4: up").assertExists()
        rule.onNodeWithText("The file contains a private key.").assertExists()
        rule.onNodeWithText("The profile needs a user name and password.", substring = true).assertExists()
        rule.onAllNodesWithText("The file contains a user name and password.").assertCountEquals(0)
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("Cancel").performClick()
        assertEquals(listOf("dismiss"), calls)
        rule.onNodeWithText("Hand over").assertHasClickAction().performClick()
        assertEquals(listOf("dismiss", "confirm"), calls)
    }

    @Test
    fun `a notice is shown once and stays while the model forgets it`() {
        var state by mutableStateOf(ready)
        // As the view model does: the notice is cleared as soon as the screen says it is shown.
        val actions = VpnActions(onNoticeShown = {
            calls += "noticeShown"
            state = state.copy(notice = null)
        })
        rule.setContent { ToxiTheme { VpnScreen(state, actions) } }
        state = ready.copy(
            notice = VpnNotice.FileRefused(OvpnConfig.Problem.NeedsOtherFiles, listOf("ca", "cert")),
        )
        rule.waitForIdle()
        assertEquals(null, state.notice)
        rule.onNodeWithText("The file refers to other files (ca, cert).", substring = true).assertIsDisplayed()
        assertEquals(listOf("noticeShown"), calls)
    }

    @Test
    fun `back is passed on`() {
        show(ready)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), calls)
    }

    // --- Renders -----------------------------------------------------------------------------------------

    private val everything = ready.copy(
        vpnOnly = true,
        openVpn = OpenVpnUi.Ready(OpenVpnLevel.Connecting),
        profile = work,
    )

    private fun render(name: String, state: VpnUiState, rtl: Boolean = false) {
        rule.setContent {
            val direction = if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                ToxiTheme { VpnScreen(state, recording) }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("vpn-only").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    @Test
    @Config(qualifiers = "w411dp-h2000dp-xxhdpi")
    fun `renders in the light theme`() = render("vpn-light-full", everything)

    @Test
    @Config(qualifiers = "w411dp-h2000dp-night-xxhdpi")
    fun `renders in the dark theme`() = render("vpn-dark-full", everything.copy(vpn = VpnState.PartialVpn))

    @Test
    @Config(qualifiers = "w411dp-h1600dp-night-xxhdpi")
    fun `renders without OpenVPN for Android`() =
        render("vpn-dark-not-installed", ready.copy(openVpn = OpenVpnUi.NotInstalled))

    @Test
    @Config(qualifiers = "w320dp-h5000dp-night-xhdpi", fontScale = 2f)
    fun `renders with the largest font on a small screen`() {
        render("vpn-dark-small-scale2-full", everything)
        // Nothing is cut off: the last note is still there.
        rule.onNodeWithText("A proxy set under Network stays in use together with this switch.").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h2000dp-night-xxhdpi")
    fun `renders from right to left`() = render("vpn-dark-rtl-full", everything, rtl = true)

    @Test
    @Config(qualifiers = "+night")
    fun `renders the review`() {
        show(ready.copy(review = review))
        rule.onNodeWithText("Hand over profile").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "vpn-review-dark")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 2f)
    fun `renders the review large on a small screen`() {
        show(ready.copy(review = review))
        rule.onNodeWithText("Hand over").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "vpn-review-small-scale2-light")
        // The text scrolls between the title and the buttons: its last line can be reached, the buttons stay.
        rule.onNodeWithText("The profile needs a user name and password.", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithText("Hand over").assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertIsDisplayed()
    }

    private companion object {
        val consent: Intent = Intent().setClassName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ConfirmDialog")
    }
}

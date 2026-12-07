// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.domain.tox.ToxSaveStatus
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val KEY_A = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val KEY_B = "A6518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A31"
private const val KEY_C = "C0518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A32"
private const val KEY_D = "D1518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A33"
private const val KEY_R = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HomeScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val self = HomeSelf(KEY_D, "Robin", "Brought to you live, by Toxi", Presence.Available, connected = true)

    private val ada = ChatRow(KEY_A, "Ada Lovelace", null, Presence.Available, "", ChatLine.Typing, 0, unread = true)
    private val chats = listOf(
        ada,
        ChatRow(KEY_B, "Grace Hopper", null, Presence.Away, "", ChatLine.Draft("see you at"), 0, unread = false),
        ChatRow(KEY_C, "Linus", null, Presence.Busy, "", ChatLine.Status("Compiling"), 0, unread = false),
        ChatRow(KEY_D, "Unknown", "D151 8406", Presence.Offline, "", ChatLine.None, 0, unread = false),
    )
    private val request = RequestRow(KEY_R, "Hi, it is Margaret from the conference. Add me!")

    private val populated = HomeState(loaded = true, self = self, chats = chats)
    private val withRequest = populated.copy(requests = listOf(request))

    private fun show(state: HomeState, actions: HomeActions = HomeActions(), confirmQuit: Boolean = true) =
        rule.setContent { ToxiTheme { HomeScreen(state, actions, confirmQuit) } }

    @Test
    fun `a chat row shows name and line and opens the chat`() {
        val opened = mutableListOf<String>()
        show(populated, HomeActions(onOpenChat = opened::add))

        rule.onNodeWithText("Typing…").assertIsDisplayed()
        rule.onNodeWithText("Draft: see you at").assertIsDisplayed()
        rule.onNodeWithText("Compiling").assertIsDisplayed()
        // Only the contact without a name of its own shows a key fingerprint.
        rule.onNodeWithText("D151 8406").assertIsDisplayed()
        rule.onAllNodesWithText("7651 8406").assertCountEquals(0)

        rule.onNodeWithText("Grace Hopper").performClick()
        assertEquals(listOf(KEY_B), opened)
    }

    @Test
    fun `presence and unread are said, not only drawn`() {
        show(populated)

        rule.onNodeWithText("Ada Lovelace").assert(stateIs("Available, Unread messages"))
        rule.onNodeWithText("Grace Hopper").assert(stateIs("Away"))
        rule.onNodeWithText("Unknown").assert(stateIs("Offline"))
    }

    @Test
    fun `a long press offers the profile and deleting, and deleting asks first`() {
        val profiles = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        show(populated, HomeActions(onOpenContactProfile = profiles::add, onDeleteContact = deleted::add))

        rule.onNodeWithText("Linus").performTouchInput { longClick() }
        onScreen("Profile").performClick()
        assertEquals(listOf(KEY_C), profiles)

        rule.onNodeWithText("Linus").performTouchInput { longClick() }
        onScreen("Delete contact").performClick()
        assertEquals(emptyList(), deleted)
        rule.onNodeWithText("Really delete \"Linus\" from contacts?").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(listOf(KEY_C), deleted)
    }

    @Test
    fun `friend requests stand on top with both answers`() {
        val accepted = mutableListOf<RequestRow>()
        val opened = mutableListOf<String>()
        show(withRequest, HomeActions(onAcceptRequest = accepted::add, onOpenRequest = opened::add))

        rule.onNodeWithText("Friend requests").assertIsDisplayed()
        rule.onNodeWithText("Chats").assertIsDisplayed()
        rule.onNodeWithText(request.message).performClick()
        assertEquals(listOf(KEY_R), opened)

        rule.onNodeWithText("Accept").performClick()
        assertEquals(listOf(request), accepted)
    }

    @Test
    fun `a request is answered once however often its buttons are tapped`() {
        val accepted = mutableListOf<RequestRow>()
        val rejected = mutableListOf<RequestRow>()
        // The request stays in the state, as it does until the database has dropped it.
        show(withRequest, HomeActions(onAcceptRequest = accepted::add, onRejectRequest = rejected::add))

        rule.onNodeWithText("Accept").performClick()
        rule.onNodeWithText("Accept").assertIsNotEnabled().performClick()
        rule.onNodeWithText("Reject").assertIsNotEnabled().performClick()
        assertEquals(listOf(request), accepted)
        assertEquals(emptyList(), rejected)
    }

    @Test
    fun `rejecting a request can be undone`() {
        val rejected = mutableListOf<RequestRow>()
        val restored = mutableListOf<RequestRow>()
        var state by mutableStateOf(withRequest)
        val actions = HomeActions(
            onRejectRequest = {
                rejected += it
                state = populated
            },
            onRestoreRequest = restored::add,
        )
        rule.setContent { ToxiTheme { HomeScreen(state, actions) } }

        rule.onNodeWithText("Reject").performClick()
        assertEquals(listOf(request), rejected)
        rule.onNodeWithText("Friend request rejected").assertIsDisplayed()
        rule.onNodeWithText("Undo").performClick()
        assertEquals(listOf(request), restored)
    }

    @Test
    fun `without chats there are the two next steps`() {
        var adds = 0
        var profiles = 0
        show(HomeState(loaded = true, self = self), HomeActions(onAddContact = { adds++ }, onProfile = { profiles++ }))

        rule.onNodeWithText("No chats yet").assertIsDisplayed()
        onScreen("Add contact").performClick()
        rule.onNodeWithText("Show my Tox ID").performClick()
        assertEquals(1 to 1, adds to profiles)
    }

    @Test
    fun `nothing claims an empty list before the data is there`() {
        show(HomeState(loaded = false, self = self))

        rule.onAllNodesWithText("No chats yet").assertCountEquals(0)
    }

    @Test
    fun `the banner follows the connection`() {
        var state by mutableStateOf(populated)
        rule.setContent { ToxiTheme { HomeScreen(state, HomeActions()) } }

        rule.onAllNodesWithText("Not connected to the Tox network. Toxi keeps trying.").assertCountEquals(0)
        rule.onNodeWithText("Available").assertIsDisplayed()

        state = populated.copy(self = self.copy(connected = false))
        rule.onNodeWithText("Not connected to the Tox network. Toxi keeps trying.").assertIsDisplayed()
        rule.onNodeWithText("Connecting…").assertIsDisplayed()
    }

    @Test
    fun `while the VPN rule keeps Tox off the network the banner says so and its button works`() {
        val calls = mutableListOf<String>()
        val actions = HomeActions(onVpnConnect = { calls += "connect" }, onVpnSettings = { calls += "settings" })
        var state by mutableStateOf(populated.copy(self = self.copy(connected = false)))
        rule.setContent { ToxiTheme { HomeScreen(state, actions) } }
        rule.onNodeWithText("Not connected to the Tox network. Toxi keeps trying.").assertIsDisplayed()

        // Not "keeps trying": it does not, until there is a VPN.
        state = state.copy(vpnPause = VpnPause(canConnect = true))
        rule.onNodeWithText("Paused: no VPN active").assertIsDisplayed()
        rule.onAllNodesWithText("Not connected to the Tox network. Toxi keeps trying.").assertCountEquals(0)
        rule.onNodeWithText("Connect").assertHasClickAction().performClick()
        assertEquals(listOf("connect"), calls)
        // With the normal font the button sits beside the text.
        assertTrue(bounds("Connect").top < bounds("Paused: no VPN active").bottom)

        // Without OpenVPN for Android or a profile there is nothing to connect: the button leads to the settings.
        state = state.copy(vpnPause = VpnPause(canConnect = false))
        rule.onAllNodesWithText("Connect").assertCountEquals(0)
        rule.onNodeWithText("VPN settings").assertHasClickAction().performClick()
        assertEquals(listOf("connect", "settings"), calls)

        state = state.copy(vpnPause = null)
        rule.onAllNodesWithText("Paused: no VPN active").assertCountEquals(0)
    }

    @Test
    fun `the drawer reaches every destination`() {
        val calls = mutableListOf<String>()
        show(
            populated,
            HomeActions(
                onProfile = { calls += "profile" },
                onAddContact = { calls += "add" },
                onSettings = { calls += "settings" },
                onExport = { calls += "export" },
                onQuit = { calls += "quit" },
            ),
            confirmQuit = false,
        )

        for (item in listOf("Profile", "Add contact", "Settings", "Export Tox save", "Quit")) {
            rule.onNodeWithContentDescription("Open navigation drawer").performClick()
            onScreen(item).performClick()
        }
        assertEquals(listOf("profile", "add", "settings", "export", "quit"), calls)
    }

    @Test
    fun `quitting asks first when the setting says so`() {
        var quits = 0
        show(populated, HomeActions(onQuit = { quits++ }))

        rule.onNodeWithContentDescription("Open navigation drawer").performClick()
        onScreen("Quit").performClick()
        assertEquals(0, quits)
        rule.onNodeWithText("Are you sure you wish to quit?").assertIsDisplayed()
        rule.waitForIdle()
        onScreen("Quit").performClick()
        assertEquals(1, quits)
    }

    @Test
    fun `a shared text goes to the contact that is picked`() {
        val picked = mutableListOf<String>()
        show(populated.copy(share = "https://example.org/an-article"), HomeActions(onShareTo = picked::add))

        rule.onNodeWithText("Share to…").assertIsDisplayed()
        rule.onNodeWithText("https://example.org/an-article").assertIsDisplayed()
        rule.onAllNodesWithText("Linus")[1].performClick()
        assertEquals(listOf(KEY_C), picked)
    }

    @Test
    fun `the share picker tells contacts with the same name apart`() {
        val alexes = listOf(
            ChatRow(KEY_A, "Alex", null, Presence.Available, "", ChatLine.None, 0, unread = false),
            ChatRow(KEY_B, "Alex", null, Presence.Available, "", ChatLine.None, 0, unread = false),
        )
        val picked = mutableListOf<String>()
        show(populated.copy(chats = alexes, share = "for the right Alex"), HomeActions(onShareTo = picked::add))

        rule.onNodeWithText("7651 8406", substring = true).assertIsDisplayed()
        rule.onNodeWithText("A651 8406", substring = true).performClick()
        assertEquals(listOf(KEY_B), picked)
    }

    @Test
    fun `a wrong password can be tried again`() {
        val tried = mutableListOf<String>()
        var attempts by mutableStateOf(0)
        rule.setContent {
            ToxiTheme {
                UnlockScreen(
                    error = if (attempts > 0) "Incorrect password" else null,
                    onUnlock = {
                        tried += it
                        attempts++
                    },
                    onQuit = {},
                    failedAttempts = attempts,
                )
            }
        }
        val password = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)

        rule.onNodeWithText("Unlock profile").assertIsNotEnabled()
        rule.onNode(password).performTextInput("hunter2")
        rule.onNodeWithText("Unlock profile").performClick()
        rule.onNodeWithText("Incorrect password").assertIsDisplayed()

        // The field was emptied, here and after every further attempt.
        rule.onNodeWithText("Unlock profile").assertIsNotEnabled()
        rule.onNode(password).performTextInput("hunter3")
        rule.onNode(password).performImeAction()
        rule.onNodeWithText("Unlock profile").assertIsNotEnabled()
        assertEquals(listOf("hunter2", "hunter3"), tried)
    }

    @Test
    fun `only a password that does not decrypt the profile is called wrong`() {
        assertEquals(null, unlockFailure(ToxSaveStatus.Ok))
        assertEquals(UnlockFailure.WrongPassword, unlockFailure(ToxSaveStatus.Encrypted))
        for (status in listOf(
            ToxSaveStatus.BadProxyHost,
            ToxSaveStatus.BadProxyPort,
            ToxSaveStatus.BadProxyType,
            ToxSaveStatus.ProxyNotFound,
        )) {
            assertEquals(UnlockFailure.Proxy, unlockFailure(status))
        }
        assertEquals(UnlockFailure.Other(ToxSaveStatus.PortAlloc), unlockFailure(ToxSaveStatus.PortAlloc))
        assertEquals(UnlockFailure.Other(ToxSaveStatus.BadFormat), unlockFailure(ToxSaveStatus.BadFormat))
    }

    @Test
    fun renders() {
        var state by mutableStateOf(populated)
        rule.setContent { ToxiTheme { HomeScreen(state, HomeActions()) } }
        val night = if (rule.activity.resources.configuration.isNightModeActive) "dark" else "light"

        fun shot(name: String, next: HomeState) {
            state = next
            rule.waitForIdle()
            saveScreenshot(rule.activity.window.decorView, "home-$name-$night")
        }
        val now = System.currentTimeMillis()
        val timed = chats.mapIndexed { i, chat ->
            if (i <
                3
            ) {
                chat.copy(lastActivity = now - i * 26 * 3_600_000L)
            } else {
                chat
            }
        }
        shot("populated", populated.copy(chats = timed))
        shot("request", withRequest.copy(chats = timed))
        shot("offline", populated.copy(chats = timed, self = self.copy(connected = false)))
        val offline = populated.copy(chats = timed, self = self.copy(connected = false))
        shot("vpn-paused", offline.copy(vpnPause = VpnPause(canConnect = true)))
        shot("empty", HomeState(loaded = true, self = self))

        state = populated
        rule.onNodeWithContentDescription("Open navigation drawer").performClick()
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "home-drawer-$night")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `renders at night`() = renders()

    @Test
    fun `renders the sheets`() {
        var state by mutableStateOf(populated)
        rule.setContent { ToxiTheme { HomeScreen(state, HomeActions()) } }

        rule.onNodeWithText("Linus").performTouchInput { longClick() }
        rule.waitForIdle()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "home-contact-sheet-light")
    }

    @Test
    @Config(qualifiers = "+night", fontScale = 2f)
    fun `renders large and right to left`() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ToxiTheme { HomeScreen(withRequest, HomeActions()) }
            }
        }
        rule.onNodeWithText("Accept").assertIsDisplayed()
        rule.onNodeWithText("Reject").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "home-request-scale2-rtl-dark")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 2f)
    fun `the VPN banner large on a small screen and right to left`() {
        val paused = populated.copy(self = self.copy(connected = false), vpnPause = VpnPause(canConnect = false))
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ToxiTheme { HomeScreen(paused, HomeActions()) }
            }
        }
        rule.onNodeWithText("Paused: no VPN active").assertIsDisplayed()
        rule.onNodeWithText("VPN settings").assertIsDisplayed().assertHasClickAction()
        // The button goes under the text instead of squeezing it into a column of broken words.
        assertTrue(bounds("VPN settings").top >= bounds("Paused: no VPN active").bottom)
        saveScreenshot(rule.activity.window.decorView, "home-vpn-paused-small-scale2-rtl-dark")
    }

    private fun bounds(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot()

    /** The clickable node with [text] that is on the screen; the entries of the closed drawer lie beside it. */
    private fun onScreen(text: String) = rule.onAllNodesWithText(text)
        .filterToOne(hasClickAction() and SemanticsMatcher("on screen") { it.positionInRoot.x >= 0f })

    private fun stateIs(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
}

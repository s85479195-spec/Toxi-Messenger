// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.GroupInviteRow
import im.toxi.app.ui.group.GroupLine
import im.toxi.app.ui.group.GroupRow
import im.toxi.app.ui.group.GroupStatus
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
private const val GROUP_A = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val GROUP_B = "20C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val KEY_R = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HomeScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val self = HomeSelf(KEY_D, "Robin", "Brought to you live, by Toxi", Presence.Available, connected = true)

    private val ada = ChatRow(KEY_A, "Ada Lovelace", null, Presence.Available, "", ChatLine.Typing, 0, unread = 2)
    private val chats = listOf(
        ada,
        ChatRow(KEY_B, "Grace Hopper", null, Presence.Away, "", ChatLine.Draft("see you at"), 0),
        ChatRow(KEY_C, "Linus", null, Presence.Busy, "", ChatLine.Status("Compiling"), 0),
        ChatRow(KEY_D, "Unknown", "D151 8406", Presence.Offline, "", ChatLine.None, 0),
    )
    private val request = RequestRow(KEY_R, "Hi, it is Margaret from the conference. Add me!")

    private val populated = HomeState(loaded = true, self = self, chats = chats)
    private val withRequest = populated.copy(requests = listOf(request))

    private val groups = listOf(
        GroupRow(
            GROUP_A,
            "Birdwatchers",
            GroupStatus.Connected,
            GroupLine.Message("Grace", "the herons are back", private = false, action = false),
            unread = 3,
            muted = false,
            lastActivity = System.currentTimeMillis() - 60_000L,
        ),
        GroupRow(
            GROUP_B,
            "Night owls",
            GroupStatus.WrongPassword,
            GroupLine.Topic("Owls, mostly"),
            unread = 0,
            muted = true,
            lastActivity = 0L,
        ),
    )
    private val withGroups = populated.copy(groups = groups)
    private val invite = GroupInviteRow(7, "Ferry watch", "Ada Lovelace")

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

        rule.onNodeWithText("Ada Lovelace").assert(stateIs("Available, 2 unread messages"))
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
    fun `groups stand among the contacts by their last message and say how they are connected`() {
        val opened = mutableListOf<String>()
        show(withGroups, HomeActions(onOpenGroup = opened::add))

        // By the last message, newest first, then contacts by presence; a group that is not connected stands
        // with the contacts offline, after them.
        val order = listOf("Birdwatchers", "Ada Lovelace", "Grace Hopper", "Linus", "Unknown", "Night owls")
        val tops = order.map { bounds(it).top }
        assertEquals(tops.sorted(), tops, "order on screen")

        rule.onNodeWithText("Grace: the herons are back").assertIsDisplayed()
        rule.onNodeWithText("Wrong password · Owls, mostly").assertIsDisplayed()
        rule.onNodeWithText("Birdwatchers").assert(stateIs("Connected, 3 unread messages"))
        rule.onNodeWithText("Night owls").assert(stateIs("Wrong password, Muted"))
        rule.onNodeWithText("Birdwatchers").performClick()
        assertEquals(listOf(GROUP_A), opened)
    }

    @Test
    fun `a long press on a group offers its info and muting`() {
        val calls = mutableListOf<String>()
        show(
            withGroups,
            HomeActions(
                onOpenGroupInfo = { calls += "info=$it" },
                onMuteGroup = { chatId, muted -> calls += "mute=$chatId:$muted" },
            ),
        )
        rule.onNodeWithText("Birdwatchers").performTouchInput { longClick() }
        rule.onNodeWithText("Mute notifications").performClick()
        rule.onNodeWithText("Night owls").performTouchInput { longClick() }
        rule.onNodeWithText("Unmute notifications").performClick()
        rule.onNodeWithText("Night owls").performTouchInput { longClick() }
        rule.onNodeWithText("Group info").performClick()
        assertEquals(listOf("mute=$GROUP_A:true", "mute=$GROUP_B:false", "info=$GROUP_B"), calls)
    }

    @Test
    fun `a group invite is accepted with a name and an optional password, or declined`() {
        val calls = mutableListOf<String>()
        show(
            withGroups.copy(groupInvites = listOf(invite)),
            HomeActions(
                onAcceptGroupInvite = { id, name, password -> calls += "accept=$id:$name:$password" },
                onDeclineGroupInvite = { calls += "decline=$it" },
            ),
        )
        rule.onNodeWithText("Group invites").assertIsDisplayed()
        rule.onNodeWithText("Invited by Ada Lovelace").assertIsDisplayed()
        rule.onNodeWithText("Decline").performClick()
        assertEquals(listOf("decline=7"), calls)

        rule.onNodeWithText("Accept").performClick()
        rule.onNodeWithText("Join Ferry watch?").assertIsDisplayed()
        rule.onNodeWithText("the members' apps check it", substring = true).assertIsDisplayed()
        // The profile name is the default; a password that is too long is refused before toxcore sees it.
        rule.onNodeWithText("Password (optional)").performTextInput("x".repeat(33))
        rule.onNodeWithText("At most 32 bytes").assertIsDisplayed()
        rule.onNodeWithText("Join").assertIsNotEnabled()
        rule.onNodeWithText("Password (optional)").performTextReplacement("geheim")
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "home-group-invite-dialog-light")
        rule.onNodeWithText("Join").assertIsEnabled().performClick()
        assertEquals(listOf("decline=7", "accept=7:Robin:geheim"), calls)
    }

    @Test
    fun `the group button offers creating and joining`() {
        val calls = mutableListOf<String>()
        show(populated, HomeActions(onCreateGroup = { calls += "create" }, onJoinGroup = { calls += "join" }))
        rule.onNodeWithContentDescription("New group").performClick()
        rule.onNodeWithText("Public groups only; private ones need an invite").assertIsDisplayed()
        onScreen("Create group").performClick()
        rule.onNodeWithContentDescription("New group").performClick()
        onScreen("Join group by chat ID").performClick()
        assertEquals(listOf("create", "join"), calls)
    }

    @Test
    fun `without chats a group can be the next step too`() {
        val calls = mutableListOf<String>()
        show(HomeState(loaded = true, self = self), HomeActions(onJoinGroup = { calls += "join" }))
        rule.onNodeWithText("New group").performClick()
        onScreen("Join group by chat ID").performClick()
        assertEquals(listOf("join"), calls)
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
    fun `a profile only this device opens comes with a note to export it, which can be put away`() {
        val calls = mutableListOf<String>()
        val actions = HomeActions(onExport = { calls += "export" }, onDismissExportReminder = { calls += "dismiss" })
        var state by mutableStateOf(populated)
        rule.setContent { ToxiTheme { HomeScreen(state, actions) } }
        rule.onAllNodesWithText("only this device can open it", substring = true).assertCountEquals(0)

        state = state.copy(exportReminder = true)
        rule.onNodeWithText(
            "Your Tox profile has no password, and only this device can open it. Export it once and keep the file " +
                "in a safe place: after a change of device or a reset of the keystore, only the export brings your " +
                "identity back.",
        ).assertIsDisplayed()
        rule.onNodeWithText("Export…").assertHasClickAction().performClick()
        rule.onNodeWithContentDescription("Put away the export note").assertHasClickAction()
            .assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("export", "dismiss"), calls)
        // The chats stay under it.
        rule.onNodeWithText("Grace Hopper").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "home-export-reminder")

        state = state.copy(exportReminder = false)
        rule.onAllNodesWithText("only this device can open it", substring = true).assertCountEquals(0)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-xxhdpi")
    fun `the export note in German`() {
        show(populated.copy(exportReminder = true))
        rule.onNodeWithText("lässt sich nur auf diesem Gerät öffnen", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Exportieren …").assertHasClickAction()
        rule.onNodeWithContentDescription("Export-Hinweis ausblenden").assertHasClickAction()
    }

    @Test
    fun `the drawer reaches every destination`() {
        val calls = mutableListOf<String>()
        show(
            populated,
            HomeActions(
                onProfile = { calls += "profile" },
                onAddContact = { calls += "add" },
                onCreateGroup = { calls += "create group" },
                onJoinGroup = { calls += "join group" },
                onSettings = { calls += "settings" },
                onExport = { calls += "export" },
                onQuit = { calls += "quit" },
            ),
            confirmQuit = false,
        )

        val items = listOf(
            "Profile",
            "Add contact",
            "Create group",
            "Join group by chat ID",
            "Settings",
            "Export Tox save",
            "Quit",
        )
        for (item in items) {
            rule.onNodeWithContentDescription("Open navigation drawer").performClick()
            onScreen(item).performClick()
        }
        assertEquals(listOf("profile", "add", "create group", "join group", "settings", "export", "quit"), calls)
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
            ChatRow(KEY_A, "Alex", null, Presence.Available, "", ChatLine.None, 0),
            ChatRow(KEY_B, "Alex", null, Presence.Available, "", ChatLine.None, 0),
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
        val invites = listOf(invite)
        shot("groups", populated.copy(chats = timed, groups = groups, groupInvites = invites))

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

    // C3: previews, counts, pins, mutes, search, filters and quick actions.

    private val minute = 60_000L
    private val listed = System.currentTimeMillis()
    private val previews = listOf(
        ChatRow(
            KEY_A, "Ada Lovelace", null, Presence.Available, "",
            ChatLine.Message(own = false, kind = PreviewKind.Text, text = "Did the engine run?"),
            listed - 2 * minute, unread = 3, pinned = true, statusMessage = "Counting",
        ),
        ChatRow(
            KEY_B, "Grace Hopper", null, Presence.Away, "",
            ChatLine.Message(own = true, kind = PreviewKind.File, text = "bug-report.pdf"),
            listed - 30 * minute, muted = true, statusMessage = "Debugging the Mark II",
        ),
        ChatRow(
            KEY_C,
            "Linus",
            null,
            Presence.Busy,
            "",
            ChatLine.Message(own = false, kind = PreviewKind.Action, text = "compiles the kernel"),
            listed - 26 * 60 * minute,
            unread = 120,
        ),
        ChatRow(
            KEY_D,
            "Unknown",
            "D151 8406",
            Presence.Offline,
            "",
            ChatLine.Message(own = true, kind = PreviewKind.Text, text = "Who is this?"),
            listed - 3 * 24 * 60 * minute,
            unreadUncounted = true,
        ),
    )
    private val listState = withRequest.copy(chats = previews, groups = groups)

    @Test
    fun `a chat shows its last message, its count and its signs, and says them`() {
        show(listState)

        rule.onNodeWithText("Did the engine run?").assertIsDisplayed()
        rule.onNodeWithText("You sent a file: bug-report.pdf").assertIsDisplayed()
        rule.onNodeWithText("* compiles the kernel").assertIsDisplayed()
        rule.onNodeWithText("You: Who is this?").assertIsDisplayed()
        rule.onNodeWithText("Ada Lovelace").assert(stateIs("Available, Pinned, 3 unread messages"))
        rule.onNodeWithText("Grace Hopper").assert(stateIs("Away, Muted"))
        rule.onNodeWithText("Linus").assert(stateIs("Busy, 120 unread messages"))
        // From before the count was kept: unread, without a number.
        rule.onNodeWithText("Unknown").assert(stateIs("Offline, Unread messages"))
        // The count is said once, in the state; the badge shows it, capped.
        rule.onNodeWithText("99+", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `pinned chats stand on top`() {
        val pinnedGroup = groups[1].copy(pinned = true)
        show(listState.copy(groups = listOf(groups[0], pinnedGroup)))

        // Ada and the group are pinned; among themselves the usual order holds (Ada wrote last, the group is not
        // connected), and so it does below them.
        val order = listOf("Ada Lovelace", "Night owls", "Birdwatchers", "Grace Hopper", "Linus", "Unknown")
        val tops = order.map { bounds(it).top }
        assertEquals(tops.sorted(), tops, "order on screen")
    }

    @Test
    fun `the long press offers marking read, pinning and muting, marking read only where something is unread`() {
        val calls = mutableListOf<String>()
        show(
            listState,
            HomeActions(
                onMarkContactRead = { calls += "read=$it" },
                onPinContact = { key, pinned -> calls += "pin=$key:$pinned" },
                onMuteContact = { key, muted -> calls += "mute=$key:$muted" },
                onMarkGroupRead = { calls += "group-read=$it" },
                onPinGroup = { id, pinned -> calls += "group-pin=$id:$pinned" },
            ),
        )

        rule.onNodeWithText("Ada Lovelace").performTouchInput { longClick() }
        onScreen("Mark as read").performClick()
        rule.onNodeWithText("Ada Lovelace").performTouchInput { longClick() }
        onScreen("Unpin").performClick()
        rule.onNodeWithText("Grace Hopper").performTouchInput { longClick() }
        rule.onAllNodesWithText("Mark as read").assertCountEquals(0)
        rule.onNodeWithText("Only on this device; the contact does not learn of it. Calls still ring.")
            .assertIsDisplayed()
        onScreen("Unmute notifications").performClick()
        rule.onNodeWithText("Linus").performTouchInput { longClick() }
        onScreen("Pin to top").performClick()
        rule.onNodeWithText("Linus").performTouchInput { longClick() }
        onScreen("Mute notifications").performClick()
        rule.onNodeWithText("Birdwatchers").performTouchInput { longClick() }
        onScreen("Mark as read").performClick()
        rule.onNodeWithText("Night owls").performTouchInput { longClick() }
        rule.onAllNodesWithText("Mark as read").assertCountEquals(0)
        onScreen("Pin to top").performClick()

        assertEquals(
            listOf(
                "read=$KEY_A",
                "pin=$KEY_A:false",
                "mute=$KEY_B:false",
                "pin=$KEY_C:true",
                "mute=$KEY_C:true",
                "group-read=$GROUP_A",
                "group-pin=$GROUP_B:true",
            ),
            calls,
        )
    }

    @Test
    fun `screen readers reach the quick actions on the row`() {
        val calls = mutableListOf<String>()
        show(
            listState,
            HomeActions(onMarkContactRead = { calls += "read=$it" }, onPinGroup = { id, _ ->
                calls +=
                    "pin=$id"
            }),
        )

        val ada = rule.onNodeWithText("Ada Lovelace").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(
            listOf("Mark as read", "Unpin", "Mute notifications", "Profile", "Delete contact"),
            ada.map { it.label },
        )
        val grace = rule.onNodeWithText("Grace Hopper").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Pin to top", "Unmute notifications", "Profile", "Delete contact"), grace.map { it.label })
        val owls = rule.onNodeWithText("Night owls").fetchSemanticsNode().config[SemanticsActions.CustomActions]
        assertEquals(listOf("Group info", "Pin to top", "Unmute notifications"), owls.map { it.label })

        rule.runOnIdle {
            ada.first { it.label == "Mark as read" }.action()
            owls.first { it.label == "Pin to top" }.action()
        }
        assertEquals(listOf("read=$KEY_A", "pin=$GROUP_B"), calls)
    }

    @Test
    fun `the search finds chats by name and status message, says when none matches, and back ends it`() {
        show(listState)
        val field = rule.onNode(hasSetTextAction())

        field.performTextInput("mark ii")
        rule.onNodeWithText("Grace Hopper").assertIsDisplayed()
        rule.onAllNodesWithText("Ada Lovelace").assertCountEquals(0)
        rule.onAllNodesWithText("Birdwatchers").assertCountEquals(0)
        // Requests wait above the chats, but not in a search.
        rule.onAllNodesWithText("Friend requests").assertCountEquals(0)

        field.performTextReplacement("owl")
        rule.onNodeWithText("Night owls").assertIsDisplayed()
        rule.onAllNodesWithText("Grace Hopper").assertCountEquals(0)

        field.performTextReplacement("engine")
        rule.onNodeWithText("No chat matches \u201cengine\u201d.").assertIsDisplayed()
        rule.onNodeWithText("not messages", substring = true).assertIsDisplayed()

        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithText("Ada Lovelace").assertIsDisplayed()
        rule.onNodeWithText("Friend requests").assertIsDisplayed()
        assertTrue(!rule.activity.isFinishing, "back ended the search, not the screen")
    }

    @Test
    fun `the filters narrow the list down, one at a time`() {
        var state by mutableStateOf(listState)
        rule.setContent { ToxiTheme { HomeScreen(state, HomeActions()) } }

        rule.onNodeWithText("All").assertIsSelected()
        rule.onNodeWithText("Unread").performClick().assertIsSelected()
        rule.onNodeWithText("All").assertIsNotSelected()
        for (shown in listOf("Ada Lovelace", "Linus", "Unknown", "Birdwatchers")) {
            rule.onNodeWithText(shown).assertIsDisplayed()
        }
        for (hidden in listOf("Grace Hopper", "Night owls", "Friend requests")) {
            rule.onAllNodesWithText(hidden).assertCountEquals(0)
        }

        rule.onNodeWithText("Groups").performClick()
        rule.onNodeWithText("Night owls").assertIsDisplayed()
        rule.onAllNodesWithText("Ada Lovelace").assertCountEquals(0)

        rule.onNodeWithText("Contacts").performClick()
        rule.onNodeWithText("Grace Hopper").assertIsDisplayed()
        rule.onAllNodesWithText("Birdwatchers").assertCountEquals(0)

        // A filter that leaves nothing says so.
        rule.onNodeWithText("Unread").performClick()
        state = populated.copy(chats = chats.map { it.copy(unread = 0) })
        rule.onNodeWithText("No unread chats.").assertIsDisplayed()
    }

    @Test
    fun `renders the list of C3`() {
        var state by mutableStateOf(listState)
        rule.setContent { ToxiTheme { HomeScreen(state, HomeActions()) } }
        val night = if (rule.activity.resources.configuration.isNightModeActive) "dark" else "light"

        state = listState.copy(requests = emptyList(), groupInvites = emptyList())
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "home-c3-list-$night")

        rule.onNodeWithText("Unread").performClick()
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "home-c3-filter-unread-$night")
        rule.onNodeWithText("All").performClick()

        rule.onNode(hasSetTextAction()).performTextInput("lab")
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "home-c3-search-none-$night")
        rule.onNode(hasSetTextAction()).performTextReplacement("gr")
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "home-c3-search-$night")
        rule.onNode(hasSetTextAction()).performTextReplacement("")

        rule.onNodeWithText("Ada Lovelace").performTouchInput { longClick() }
        rule.waitForIdle()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "home-c3-contact-sheet-$night")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `renders the list of C3 at night`() = `renders the list of C3`()

    @Test
    @Config(qualifiers = "w320dp-h640dp-night-xhdpi", fontScale = 2f)
    fun `the list of C3 large on a small screen and right to left`() {
        rule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                ToxiTheme { HomeScreen(listState.copy(requests = emptyList()), HomeActions()) }
            }
        }
        // The filters scroll sideways instead of breaking into pieces.
        rule.onNodeWithText("All").assertIsDisplayed()
        rule.onNodeWithText("Groups").performScrollTo().assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "home-c3-small-scale2-rtl-dark")
    }

    private fun bounds(text: String) = rule.onNodeWithText(text).getUnclippedBoundsInRoot()

    /** The clickable node with [text] that is on the screen; the entries of the closed drawer lie beside it. */
    private fun onScreen(text: String) = rule.onAllNodesWithText(text)
        .filterToOne(hasClickAction() and SemanticsMatcher("on screen") { it.positionInRoot.x >= 0f })

    private fun stateIs(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)
}

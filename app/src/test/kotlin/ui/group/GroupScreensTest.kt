// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.GroupFailure
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val SELF = "5E1F0000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val GRACE = "64ACE000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val LINUS = "11A05000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val FRIEND = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"
private const val MINUTE = 60_000L

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class GroupScreensTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every call a screen makes, in order. */
    private val calls = mutableListOf<String>()

    private val night get() = if (rule.activity.resources.configuration.isNightModeActive) "dark" else "light"

    private fun shot(name: String) {
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "$name-$night")
    }

    private fun shotOfDialog(name: String) {
        rule.waitForIdle()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "$name-$night")
    }

    private fun stateIs(text: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, text)

    // Create and join

    @Test
    fun `creating needs a name and the own name, takes the privacy and refuses a password toxcore would not`() {
        val name = TextFieldState()
        val selfName = TextFieldState("Robin")
        val password = TextFieldState()
        var privacy by mutableStateOf(GroupPrivacy.Private)
        rule.setContent {
            ToxiTheme {
                CreateGroupScreen(
                    name,
                    selfName,
                    password,
                    privacy,
                    onPrivacy = {
                        calls += "privacy=$it"
                        privacy = it
                    },
                    onCreate = { calls += "create" },
                    onBack = { calls += "back" },
                )
            }
        }
        val create = rule.onNode(hasText("Create group") and hasClickAction())
        create.performScrollTo().assertIsNotEnabled()
        rule.onNodeWithText("Group name").performTextInput("Birdwatchers")
        create.assertIsEnabled()

        // What private and public mean, and what a password does not do.
        rule.onNodeWithText("Private").assertIsSelected()
        rule.onNodeWithText("Only friends who get an invite from a member can join.", substring = true)
            .assertIsDisplayed()
        rule.onNodeWithText("Anyone who knows the chat ID can try to join.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("It adds no encryption", substring = true).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Public").performClick()
        assertEquals(listOf("privacy=Public"), calls)
        rule.onNodeWithText("Public").assertIsSelected()

        rule.onNodeWithText("Password (optional)").performTextInput("x".repeat(GroupLimits.PASSWORD + 1))
        rule.onNodeWithText("At most ${GroupLimits.PASSWORD} bytes").assertIsDisplayed()
        create.assertIsNotEnabled()
        password.edit { replace(0, length, "geheim") }
        create.assertIsEnabled().performClick()

        selfName.edit { replace(0, length, " ") }
        rule.onNodeWithText("Enter a name").performScrollTo().assertIsDisplayed()
        create.assertIsNotEnabled()
        assertEquals(listOf("privacy=Public", "create"), calls)
    }

    @Test
    fun `a failure says why, and the button waits while toxcore works`() {
        var working by mutableStateOf(true)
        var failure by mutableStateOf<GroupFailure?>(null)
        rule.setContent {
            ToxiTheme {
                CreateGroupScreen(
                    TextFieldState("Birds"),
                    TextFieldState("Robin"),
                    TextFieldState(),
                    GroupPrivacy.Private,
                    onPrivacy = {},
                    onCreate = { calls += "create" },
                    onBack = {},
                    working = working,
                    failure = failure,
                )
            }
        }
        rule.onNode(hasText("Create group") and hasClickAction()).performScrollTo().assertIsNotEnabled()
        working = false
        failure = GroupFailure.TooLong
        rule.onNodeWithText("The group was not created: The text is too long for Tox.").performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `a chat ID is counted while typed, wrong characters are named, and only 64 hex characters join`() {
        val chatId = TextFieldState()
        rule.setContent {
            ToxiTheme {
                JoinGroupScreen(
                    chatId,
                    TextFieldState("Robin"),
                    TextFieldState(),
                    onJoin = { calls += "join" },
                    onBack = {},
                )
            }
        }
        rule.onNodeWithText("Only a public group can be joined with its chat ID.", substring = true)
            .assertIsDisplayed()
        val join = rule.onNode(hasText("Join") and hasClickAction())
        join.performScrollTo().assertIsNotEnabled()

        rule.onNodeWithText("Chat ID").performTextInput("10c0 0eb2")
        // Spaces go, letters are upper case.
        assertEquals("10C00EB2", chatId.text.toString())
        rule.onNodeWithText("8 of 64 characters").assertIsDisplayed()
        join.assertIsNotEnabled()

        chatId.edit { replace(0, length, CHAT_ID.dropLast(1) + "X") }
        rule.onNodeWithText("A chat ID has only the characters 0–9 and A–F").assertIsDisplayed()
        join.assertIsNotEnabled()

        chatId.edit { replace(0, length, CHAT_ID + "0") }
        rule.onNodeWithText("65 of 64 characters").assertIsDisplayed()
        join.assertIsNotEnabled()

        chatId.edit { replace(0, length, CHAT_ID) }
        join.assertIsEnabled().performClick()
        assertEquals(listOf("join"), calls)
    }

    @Test
    fun `renders the forms`() {
        rule.setContent {
            ToxiTheme {
                CreateGroupScreen(
                    TextFieldState("Birdwatchers"),
                    TextFieldState("Robin"),
                    TextFieldState("geheim"),
                    GroupPrivacy.Private,
                    onPrivacy = {},
                    onCreate = {},
                    onBack = {},
                )
            }
        }
        shot("group-create")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `renders the forms at night`() {
        rule.setContent {
            ToxiTheme {
                JoinGroupScreen(
                    TextFieldState(CHAT_ID.take(40)),
                    TextFieldState("Robin"),
                    TextFieldState(),
                    onJoin = {},
                    onBack = {},
                    failure = GroupFailure.Failed,
                )
            }
        }
        shot("group-join")
    }

    // Chat

    private var nextId = 1L

    private fun message(
        text: String,
        sender: Sender,
        time: Long,
        peer: String? = ADA,
        name: String = "Ada",
        private: Boolean = false,
        type: MessageType = MessageType.Normal,
    ) = GroupMessage(
        CHAT_ID,
        sender,
        if (sender == Sender.Sent && !private) null else peer,
        if (sender == Sender.Sent && !private) "" else name,
        private,
        type,
        text,
        1,
        time,
    ).apply { id = nextId++ }

    private val start = System.currentTimeMillis() - 30 * MINUTE

    private val conversation = buildGroupItems(
        listOf(
            message("Morning! Who is at the lake today?", Sender.Received, start),
            message("waves from the hide", Sender.Received, start + MINUTE, GRACE, "Grace", type = MessageType.Action),
            message("@Robin, the herons are back", Sender.Received, start + 2 * MINUTE, GRACE, "Grace"),
            message("On my way, 20 minutes", Sender.Sent, start + 5 * MINUTE),
            message("Can you bring my binoculars?", Sender.Received, start + 7 * MINUTE, private = true),
            message("Sure, they are in the car", Sender.Sent, start + 8 * MINUTE, ADA, "Ada", private = true),
        ),
        selfName = "Robin",
    )

    private val connected = GroupChatState(
        CHAT_ID,
        "Birdwatchers",
        GroupStatus.Connected,
        othersHere = 2,
        items = conversation,
        canWritePrivately = true,
        canReconnect = true,
    )

    private val recording = GroupChatActions(
        onBack = { calls += "back" },
        onOpenInfo = { calls += "info" },
        onSend = { text, type -> calls += "send=$type:$text" },
        onWritePrivately = { calls += "private=$it" },
        onWriteToAll = { calls += "all" },
        onReconnect = { calls += "reconnect=$it" },
        onCopy = { calls += "copy=$it" },
        onDelete = { calls += "delete=$it" },
    )

    private fun showChat(state: () -> GroupChatState, input: TextFieldState = TextFieldState()) =
        rule.setContent { ToxiTheme { GroupChatScreen(state(), input, recording) } }

    @Test
    fun `private messages say so on both sides, and a mention is announced`() {
        showChat({ connected })
        rule.onNodeWithText("Ada, privately to you").assertIsDisplayed()
        rule.onNodeWithText("Privately to Ada").assertIsDisplayed()
        rule.onNodeWithText("* Grace waves from the hide").assertIsDisplayed()
        rule.onNode(hasText("@Robin, the herons are back") and stateIs("Mentions you")).assertIsDisplayed()
        rule.onNode(hasText("On my way, 20 minutes") and stateIs("You")).assertIsDisplayed()
        rule.onNodeWithContentDescription("Birdwatchers, 2 other members here").assertIsDisplayed()
    }

    @Test
    fun `sending passes the trimmed text on, as an action after a long press`() {
        val input = TextFieldState()
        showChat({ connected }, input)
        rule.onNodeWithTag(GroupChatTags.INPUT).performTextInput("  Hello birds  ")
        rule.onNodeWithContentDescription("Send").performClick()
        assertEquals(listOf("send=Normal:Hello birds"), calls)
        assertEquals("", input.text.toString())

        rule.onNodeWithTag(GroupChatTags.INPUT).performTextInput("looks up")
        rule.onNodeWithContentDescription("Send").performTouchInput { longClick() }
        rule.onNodeWithText("Send as action").performClick()
        assertEquals(listOf("send=Normal:Hello birds", "send=Action:looks up"), calls)
    }

    @Test
    fun `while not connected nothing can be sent, the bar says why and the banner offers to connect again`() {
        var state by mutableStateOf(
            connected.copy(status = GroupStatus.Disconnected, sendBlock = SendBlock.NotConnected),
        )
        showChat({ state })
        rule.onNodeWithTag(GroupChatTags.INPUT).performTextInput("anyone?")
        rule.onNodeWithContentDescription("Send").assertIsNotEnabled().performClick()
        rule.onNodeWithText("Not connected to the group: messages cannot be sent now.").assertIsDisplayed()
        rule.onNodeWithText("Not connected to this group. Nothing can be sent or received.").assertIsDisplayed()
        rule.onNodeWithText("Connect again").performClick()
        assertEquals(listOf("reconnect=null"), calls)

        // Connecting blocks too: toxcore would report success with nobody to receive it.
        state = connected.copy(status = GroupStatus.Connecting, sendBlock = SendBlock.Connecting)
        rule.onNodeWithText("Still connecting: messages can be sent once the group is reached.").assertIsDisplayed()
        rule.onNodeWithContentDescription("Send").assertIsNotEnabled()

        // Without a name in the group toxcore cannot connect again: no button that would fail.
        state =
            connected.copy(status = GroupStatus.Disconnected, sendBlock = SendBlock.NotConnected, canReconnect = false)
        rule.onNodeWithText("Connect again").assertDoesNotExist()
        assertEquals(listOf("reconnect=null"), calls)
    }

    @Test
    fun `a public group takes another password, a private one needs a new invite, and so does a removal`() {
        val refused = connected.copy(status = GroupStatus.WrongPassword, sendBlock = SendBlock.NotConnected)
        var state by mutableStateOf(refused.copy(privacy = GroupPrivacy.Public))
        showChat({ state })
        rule.onNodeWithText("The members' apps did not accept the password.").assertIsDisplayed()
        rule.onNodeWithText("Enter password").performClick()
        rule.onNodeWithText("Password").performTextInput("geheim")
        rule.onNode(hasText("Connect again") and hasClickAction()).performClick()
        assertEquals(listOf("reconnect=geheim"), calls)

        // toxcore cannot look a private group up again: no button that would wait in vain.
        state = refused
        rule.onNodeWithText("A private group cannot be looked up again", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Enter password").assertDoesNotExist()
        rule.onNodeWithText("Group info").performClick()
        assertEquals(listOf("reconnect=geheim", "info"), calls)
        state = refused.copy(status = GroupStatus.Full)
        rule.onNodeWithText("The group is full", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Connect again").assertDoesNotExist()
        state = state.copy(privacy = GroupPrivacy.Public)
        rule.onNodeWithText("Connect again").assertIsDisplayed()

        state = connected.copy(status = GroupStatus.Kicked, sendBlock = SendBlock.NotConnected)
        // toxcore keeps the group after a kick and drops invites to it until the user has left it.
        rule.onNodeWithText("leave the group in its info first, then accept the invite", substring = true)
            .assertIsDisplayed()
        rule.onNodeWithText("Connect again").assertDoesNotExist()
        rule.onNodeWithText("Group info").assertIsDisplayed()
        state = state.copy(privacy = GroupPrivacy.Public)
        rule.onNodeWithText("Connect again").assertIsDisplayed()
    }

    @Test
    fun `alone in a connected group the banner says nobody gets it and leads to the invites`() {
        showChat({ connected.copy(othersHere = 0, items = emptyList()) })
        rule.onNodeWithText("What you send now reaches nobody", substring = true).assertIsDisplayed()
        rule.onNodeWithContentDescription("Birdwatchers, Only you are here").assertIsDisplayed()
        rule.onNodeWithText("Invite friends").performClick()
        assertEquals(listOf("info"), calls)
    }

    @Test
    fun `a received message can be answered privately where the role allows it, and the strip leads back`() {
        var state by mutableStateOf(connected)
        showChat({ state })
        rule.onNodeWithText("Morning! Who is at the lake today?").performTouchInput { longClick() }
        rule.onNodeWithText("Reply privately to Ada").performClick()
        assertEquals(listOf("private=$ADA"), calls)

        // Own messages, and an observer, get no such answer.
        rule.onNodeWithText("On my way, 20 minutes").performTouchInput { longClick() }
        rule.onNodeWithText("Copy").assertIsDisplayed()
        rule.onNodeWithText("Reply privately", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Copy").performClick()
        state = connected.copy(canWritePrivately = false)
        rule.onNodeWithText("Morning! Who is at the lake today?").performTouchInput { longClick() }
        rule.onNodeWithText("Copy").assertIsDisplayed()
        rule.onNodeWithText("Reply privately", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Copy").performClick()

        state = connected.copy(privateTo = PrivateTarget(ADA, "Ada"))
        rule.onNodeWithContentDescription("Private message").assertIsDisplayed()
        rule.onNodeWithContentDescription("Write to the whole group").performClick()
        assertEquals(
            listOf("private=$ADA", "copy=On my way, 20 minutes", "copy=Morning! Who is at the lake today?", "all"),
            calls,
        )
    }

    @Test
    fun `deleting a message asks first and says it is only here`() {
        showChat({ connected })
        rule.onNodeWithText("On my way, 20 minutes").performTouchInput { longClick() }
        rule.onNodeWithText("Only on this device").assertIsDisplayed()
        rule.onNodeWithText("Delete").performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("The other members keep their copy.", substring = true).assertIsDisplayed()
        rule.onNode(hasText("Delete") and hasClickAction()).performClick()
        val id = conversation.filterIsInstance<GroupTextItem>().single { it.text == "On my way, 20 minutes" }.key
        assertEquals(listOf("delete=$id"), calls)
    }

    @Test
    fun `renders the chat`() {
        var state by mutableStateOf(connected)
        val input = TextFieldState()
        showChat({ state }, input)
        shot("group-chat")

        state = connected.copy(privateTo = PrivateTarget(ADA, "Ada"))
        input.edit { append("See you at the hide") }
        shot("group-chat-private")

        input.edit { replace(0, length, "") }
        state = connected.copy(status = GroupStatus.Disconnected, sendBlock = SendBlock.NotConnected)
        shot("group-chat-disconnected")

        state = connected.copy(status = GroupStatus.WrongPassword, sendBlock = SendBlock.NotConnected)
        shot("group-chat-wrong-password")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `renders the chat at night`() = `renders the chat`()

    // Info

    private val members = listOf(
        MemberRow(SELF, "Robin", GroupRole.User, online = true, self = true),
        MemberRow(ADA, "Ada", GroupRole.Founder, online = true),
        MemberRow(GRACE, "Grace", GroupRole.Moderator, online = true),
        MemberRow(LINUS, "Linus", GroupRole.Observer, online = false),
    )

    private val info = GroupInfoState(
        chatId = CHAT_ID,
        name = "Birdwatchers",
        topic = "Herons, ducks and the odd kingfisher",
        status = GroupStatus.Connected,
        privacy = GroupPrivacy.Private,
        hasPassword = true,
        voice = GroupVoice.All,
        selfName = "Robin",
        selfRole = GroupRole.User,
        members = members,
        canWritePrivately = true,
        canInvite = true,
        friends = listOf(InviteFriendRow(FRIEND, "Margaret")),
    )

    private val infoActions = GroupInfoActions(
        onBack = { calls += "back" },
        onCopyChatId = { calls += "copy" },
        onShareChatId = { calls += "share" },
        onSetSelfName = { calls += "name=$it" },
        onMute = { calls += "mute=$it" },
        onWritePrivately = { calls += "private=$it" },
        onInvite = { calls += "invite=$it" },
        onLeave = { calls += "leave=$it" },
        onDelete = { calls += "delete" },
    )

    private fun showInfo(state: () -> GroupInfoState) =
        rule.setContent { ToxiTheme { GroupInfoScreen(state(), infoActions) } }

    @Test
    fun `members show name, role and presence, and only those who are there can be written to`() {
        var state by mutableStateOf(info)
        showInfo { state }
        rule.onNodeWithText("Robin (you)").performScrollTo().assertHasNoClickAction()
        rule.onNodeWithText("Founder · here").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Moderator · here").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Observer · not here").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Linus").assertHasNoClickAction()
        rule.onNodeWithText("Ada").performScrollTo().assertHasClickAction().performClick()
        assertEquals(listOf("private=$ADA"), calls)

        // An observer cannot write privately, so no member is a button.
        state = info.copy(canWritePrivately = false, selfRole = GroupRole.Observer)
        rule.onNodeWithText("Ada").assertHasNoClickAction()
        rule.onNodeWithText("Grace").assertHasNoClickAction()
    }

    @Test
    fun `the info offers no moderation, and the settings of the group can only be read`() {
        showInfo { info }
        for (text in listOf("Protected with a password", "Who can write to the whole group", "Private")) {
            rule.onNodeWithText(text).performScrollTo().assertHasNoClickAction()
        }
        for (word in listOf("Kick", "Ban", "Make moderator", "Set topic", "Change password")) {
            rule.onNodeWithText(word, substring = true, ignoreCase = true).assertDoesNotExist()
        }
        rule.onNodeWithText("Roles can only be viewed here.", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `inviting lists the friends online, says when there are none, and is not offered while it cannot work`() {
        var state by mutableStateOf(info.copy(status = GroupStatus.Disconnected, canInvite = false))
        showInfo { state }
        rule.onNodeWithText("Robin (you)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Invite friends").assertDoesNotExist()

        state = info
        rule.onNodeWithText("Invite friends").performScrollTo().performClick()
        rule.onNodeWithText("An invite goes straight to a friend who is online now.", substring = true)
            .assertIsDisplayed()
        shotOfDialog("group-invite-sheet")
        rule.onNodeWithText("Margaret").performClick()
        assertEquals(listOf("invite=$FRIEND"), calls)

        state = info.copy(friends = emptyList())
        rule.onNodeWithText("Invite friends").performScrollTo().performClick()
        rule.onNodeWithText("None of your friends is online.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Margaret").assertDoesNotExist()
        assertEquals(listOf("invite=$FRIEND"), calls)
    }

    @Test
    fun `leaving asks first, with an optional parting message, and a chat that was left can be deleted`() {
        var state by mutableStateOf(info)
        showInfo { state }
        rule.onNodeWithText("Leave group").performScrollTo().performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Leave Birdwatchers?").assertIsDisplayed()
        rule.onNodeWithText("Parting message (optional)").performTextInput(" Bye for now ")
        shotOfDialog("group-leave-dialog")
        rule.onNode(hasText("Leave group") and hasClickAction() and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("leave=Bye for now"), calls)

        state = info.copy(member = false, status = GroupStatus.Left, canInvite = false, canWritePrivately = false)
        rule.onNodeWithText("Leave group").assertDoesNotExist()
        rule.onNodeWithText("Delete chat").performScrollTo().performClick()
        rule.onNodeWithText("The chat of Birdwatchers and all its messages are deleted from this device.")
            .assertIsDisplayed()
        rule.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals(listOf("leave=Bye for now", "delete"), calls)
    }

    @Test
    fun `the own name can be changed and the group muted`() {
        showInfo { info }
        rule.onNodeWithText("Your name in this group").performScrollTo().performClick()
        rule.onNodeWithText("The other members see the new name.", substring = true).assertIsDisplayed()
        rule.onNode(hasText("Save") and hasClickAction()).performClick()
        rule.onNodeWithText("Mute notifications").performScrollTo().performClick()
        assertEquals(listOf("name=Robin", "mute=true"), calls)
    }

    @Test
    fun `renders the info`() {
        showInfo { info }
        shot("group-info")
        rule.onNodeWithText("Linus").performScrollTo()
        shot("group-info-members")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `renders the info at night`() = `renders the info`()
}

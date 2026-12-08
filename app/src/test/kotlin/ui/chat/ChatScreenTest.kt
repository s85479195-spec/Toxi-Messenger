// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.text.format.Formatter
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.LoadStates
import androidx.paging.PagingData
import androidx.paging.compose.collectAsLazyPagingItems
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.DrainMainLooper
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.SendBlock
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.FT_NOT_STARTED
import im.toxi.core.vo.FT_REJECTED
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ChatScreenTest {
    val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(DrainMainLooper()).around(rule)

    private val now = System.currentTimeMillis()
    private var nextId = 1L

    private fun message(
        text: String,
        sender: Sender,
        timestamp: Long,
        type: MessageType = MessageType.Normal,
        // An id toxcore gives; 0 marks the text of a contact request.
        correlationId: Int = 1,
    ) = Message(PK, text, sender, type, correlationId, timestamp).apply { id = nextId++ }

    private fun transfer(
        id: Int,
        name: String,
        size: Long,
        outgoing: Boolean,
        progress: Long,
        destination: String = "",
    ) = FileTransfer(PK, id, 0, size, name, outgoing, progress, destination).apply { this.id = id }

    /** A conversation, oldest first, with what its rows are made from besides the messages. */
    private class Conversation(
        val messages: List<Message>,
        val transfers: List<FileTransfer>,
        val awaiting: Set<Long>,
        val cleaned: Set<Int>,
    )

    private fun items(
        messages: List<Message>,
        transfers: List<FileTransfer> = emptyList(),
        awaiting: Set<Long> = emptySet(),
        cleaned: Set<Int> = emptySet(),
    ) = Conversation(messages, transfers, awaiting, cleaned)

    /** The history the screen shows: that of the [state] made last, read newest first like the database's. */
    private val history = MutableStateFlow(PagingData.empty<Message>())

    /** The screen with [items]; null while they are loading. */
    private fun state(items: Conversation? = items(emptyList()), presence: Presence = Presence.Available): ChatState {
        history.value = if (items == null) {
            PagingData.empty(LoadStates(LoadState.Loading, LoadState.Loading, LoadState.Loading))
        } else {
            // A copy: the list a test goes on to add to is not the one shown. With its load states: a static
            // list keeps those of the history before it otherwise.
            PagingData.from(
                items.messages.asReversed().toList(),
                LoadStates(LoadState.NotLoading(false), LoadState.NotLoading(true), LoadState.NotLoading(true)),
            )
        }
        return ChatState(
            name = "Ada Lovelace",
            publicKey = PK,
            presence = presence,
            transfers = items?.transfers?.associateBy { it.id },
            cleaned = items?.cleaned.orEmpty(),
            awaitingReceipt = items?.awaiting.orEmpty(),
            call = if (presence == Presence.Offline) CallAvailability.Unavailable else CallAvailability.Available,
            canAttach = presence != Presence.Offline,
        )
    }

    private fun time(timestamp: Long) = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))

    private fun show(
        state: ChatState,
        actions: ChatActions = ChatActions(),
        input: TextFieldState = TextFieldState(),
        listState: LazyListState = LazyListState(),
        rtl: Boolean = false,
    ) {
        rule.setContent {
            CompositionLocalProvider(
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                ToxiTheme {
                    ChatScreen(state, history.collectAsLazyPagingItems(), input, actions, listState = listState, now = {
                        now
                    }, elapsedRealtime = { 125_000 })
                }
            }
        }
        rule.waitForIdle()
    }

    private val sendButton get() = rule.onNode(hasContentDescription("Send") and hasClickAction())

    // --- Input bar ---

    @Test
    fun `send fires once with the trimmed text and clears the field`() {
        val sent = mutableListOf<Pair<String, MessageType>>()
        val input = TextFieldState()
        show(state(), ChatActions(onSend = { text, type -> sent += text to type }), input)

        rule.onNodeWithTag(ChatTags.INPUT).performTextInput("  Hello Ada \n")
        sendButton.assertIsEnabled().performClick()

        assertEquals(listOf("Hello Ada" to MessageType.Normal), sent)
        assertEquals("", input.text.toString())
        sendButton.assertIsNotEnabled()
    }

    @Test
    fun `empty or blank text cannot be sent`() {
        val sent = mutableListOf<String>()
        show(state(), ChatActions(onSend = { text, _ -> sent += text }))

        sendButton.assertIsNotEnabled().performClick()
        rule.onNodeWithTag(ChatTags.INPUT).performTextInput("   \n ")
        sendButton.assertIsNotEnabled().performClick()
        sendButton.performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText("Send as action").assertDoesNotExist()

        assertEquals(emptyList<String>(), sent)
    }

    @Test
    fun `a long press on send offers to send the text as an action`() {
        val sent = mutableListOf<Pair<String, MessageType>>()
        val input = TextFieldState()
        show(state(), ChatActions(onSend = { text, type -> sent += text to type }), input)

        rule.onNodeWithTag(ChatTags.INPUT).performTextInput("waves ")
        sendButton.performTouchInput { longClick() }
        // The long press alone sends nothing.
        assertEquals(emptyList<Pair<String, MessageType>>(), sent)
        rule.onNodeWithText("Send as action").performClick()

        assertEquals(listOf("waves" to MessageType.Action), sent)
        assertEquals("", input.text.toString())
    }

    @Test
    fun `a message can be written while the contact is offline but no file attached`() {
        var attached = 0
        val sent = mutableListOf<String>()
        show(
            state(presence = Presence.Offline),
            ChatActions(onAttach = { attached++ }, onSend = { text, _ -> sent += text }),
        )

        rule.onNodeWithContentDescription("Attach file").assertIsNotEnabled().performClick()
        rule.onNodeWithTag(ChatTags.INPUT).performTextInput("later")
        sendButton.performClick()

        assertEquals(0, attached)
        assertEquals(listOf("later"), sent)
    }

    @Test
    fun `attach opens the picker while the contact is online`() {
        var attached = 0
        show(state(), ChatActions(onAttach = { attached++ }))
        rule.onNodeWithContentDescription("Attach file").assertIsEnabled().performClick()
        assertEquals(1, attached)
    }

    // --- Top bar ---

    @Test
    fun `back and the contact header fire`() {
        val fired = mutableListOf<String>()
        show(state(), ChatActions(onBack = { fired += "back" }, onOpenProfile = { fired += "profile" }))

        rule.onNodeWithContentDescription("Ada Lovelace, Available").assertHasClickAction().performClick()
        rule.onNodeWithContentDescription("Back").performClick()

        assertEquals(listOf("profile", "back"), fired)
    }

    @Test
    fun `the status line says typing or the presence in words`() {
        var state by mutableStateOf(state(presence = Presence.Away))
        rule.setContent {
            ToxiTheme { ChatScreen(state, history.collectAsLazyPagingItems(), TextFieldState(), ChatActions()) }
        }
        rule.onNodeWithContentDescription("Ada Lovelace, Away").assertExists()

        state = state.copy(presence = Presence.Offline)
        rule.onNodeWithContentDescription("Ada Lovelace, Offline").assertExists()

        state = state.copy(presence = Presence.Busy, typing = true)
        rule.onNodeWithContentDescription("Ada Lovelace, Typing…").assertExists()
    }

    @Test
    fun `the call button calls at once without the confirmation setting`() {
        var calls = 0
        show(state(), ChatActions(onCall = { calls++ }))
        rule.onNodeWithContentDescription("Call").assertIsEnabled().performClick()
        assertEquals(1, calls)
    }

    @Test
    fun `the call button asks first when the setting says so`() {
        var calls = 0
        show(state().copy(confirmCall = true), ChatActions(onCall = { calls++ }))

        rule.onNodeWithContentDescription("Call").performClick()
        rule.onNodeWithText("Are you sure you wish to call?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, calls)

        rule.onNodeWithContentDescription("Call").performClick()
        rule.onNodeWithText("Call").performClick()
        assertEquals(1, calls)
        rule.onNodeWithText("Are you sure you wish to call?").assertDoesNotExist()
    }

    @Test
    fun `calling is not offered while the contact cannot be called`() {
        var calls = 0
        show(state(presence = Presence.Offline), ChatActions(onCall = { calls++ }))
        rule.onNodeWithContentDescription("Call").assertIsNotEnabled().performClick()
        assertEquals(0, calls)
    }

    @Test
    fun `an offline contact with an agreed push address is woken by the call button, without a call`() {
        val fired = mutableListOf<String>()
        show(
            state(presence = Presence.Offline).copy(call = CallAvailability.Wake, confirmCall = true),
            ChatActions(onCall = { fired += "call" }, onWake = { fired += "wake" }),
        )

        rule.onNodeWithContentDescription("Call").assertDoesNotExist()
        // The confirmation is about calling; waking calls nobody, so it is not asked.
        rule.onNodeWithContentDescription("Wake up Ada Lovelace").assertIsEnabled().performClick()
        rule.onNodeWithText("Are you sure you wish to call?").assertDoesNotExist()
        assertEquals(listOf("wake"), fired)
    }

    // --- A push address on offer ---

    private val conversation get() = items(
        listOf(
            message("Are you there?", Sender.Sent, now - 5 * MINUTE),
            message("Back tomorrow", Sender.Received, now - 2 * MINUTE),
        ),
    )

    @Test
    fun `a push address on offer is pointed out, and answered only in the profile`() {
        val fired = mutableListOf<String>()
        show(
            state(conversation, presence = Presence.Offline).copy(wakeOffer = true),
            ChatActions(onOpenProfile = { fired += "profile" }, onWake = { fired += "wake" }),
        )

        rule.onNodeWithText("Ada Lovelace offers a wake-up address – review it in the profile.").assertIsDisplayed()
        // Nothing is decided here.
        rule.onNodeWithText("Agree").assertDoesNotExist()
        rule.onNodeWithText("Decline").assertDoesNotExist()
        saveScreenshot(rule.activity.window.decorView, "chat-wake-offer-en")

        rule.onNodeWithText("Review").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf("profile"), fired)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the push address on offer in German`() {
        show(state(conversation, presence = Presence.Offline).copy(wakeOffer = true))
        rule.onNodeWithText("Ada Lovelace bietet eine Aufweck-Adresse an – prüfe sie im Profil.").assertIsDisplayed()
        rule.onNodeWithText("Prüfen").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "chat-wake-offer-de-dark")
    }

    @Test
    fun `without an offer there is no such note`() {
        show(state(conversation, presence = Presence.Offline))
        rule.onNodeWithText("offers a wake-up address", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Review").assertDoesNotExist()
    }

    @Test
    fun `export history fires from the menu`() {
        var exports = 0
        show(state(), ChatActions(onExportHistory = { exports++ }))
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Export history").performClick()
        assertEquals(1, exports)
        rule.onNodeWithText("Export history").assertDoesNotExist()
    }

    @Test
    fun `clear history asks first and names the contact`() {
        var cleared = 0
        show(state(), ChatActions(onClearHistory = { cleared++ }))
        val confirm = hasText("Clear history") and hasClickAction()

        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Clear history").performClick()
        rule.onNodeWithText("Are you sure you want to clear your chat history with Ada Lovelace?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, cleared)

        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Clear history").performClick()
        rule.onNode(confirm).performClick()
        assertEquals(1, cleared)
    }

    // --- Ongoing call ---

    @Test
    fun `the call bar shows the duration, opens the call and ends it`() {
        val fired = mutableListOf<String>()
        show(
            // Started 5 s after boot; the test clock stands at 125 s.
            state().copy(call = CallAvailability.Active, callStartedAt = 5_000),
            ChatActions(onCall = { fired += "open" }, onEndCall = { fired += "end" }),
        )

        rule.onNodeWithText("02:00").assertIsDisplayed()
        // During the call the call button leads back to it.
        rule.onNodeWithContentDescription("Ongoing call").assertIsEnabled()
        rule.onNodeWithText("In call with Ada Lovelace").performClick()
        rule.onNodeWithText("End call").performClick()

        assertEquals(listOf("open", "end"), fired)
    }

    @Test
    fun `there is no call bar without a call with this contact`() {
        show(state())
        rule.onNodeWithText("End call").assertDoesNotExist()
        rule.onNodeWithText("In call with Ada Lovelace").assertDoesNotExist()
    }

    // --- Messages ---

    @Test
    fun `delivery is told in words and never as read`() {
        val request = now - 20 * MINUTE
        val delivered = now - 10 * MINUTE
        val received = now - 5 * MINUTE
        val handedOver = message("Sent one", Sender.Sent, 0)
        show(
            state(
                items(
                    listOf(
                        message("Hi, it's me", Sender.Sent, request, correlationId = 0),
                        message("Delivered one", Sender.Sent, delivered),
                        message("From Ada", Sender.Received, received),
                        handedOver,
                        message("Queued one", Sender.Sent, 0),
                    ),
                    awaiting = setOf(handedOver.id),
                ),
            ),
        )

        // Heard as one phrase each, with the name and the time (what is seen is the design system's MessageMeta).
        rule.onNode(hasContentDescription("Sent with the contact request at ${time(request)}")).assertExists()
        rule.onNode(hasContentDescription("Delivered at ${time(delivered)}")).assertExists()
        rule.onNode(hasContentDescription("Sent, not confirmed by Ada Lovelace yet")).assertExists()
        rule.onNode(hasContentDescription("Waiting, goes out when Ada Lovelace is online")).assertExists()
        // An incoming message has a time and no state.
        rule.onNodeWithText(time(received)).assertIsDisplayed()
        rule.onNodeWithText("Read", substring = true, ignoreCase = true).assertDoesNotExist()
        rule.onNodeWithText("Seen", substring = true, ignoreCase = true).assertDoesNotExist()
    }

    @Test
    fun `the menu of an own message says what its state means`() {
        show(state(items(listOf(message("Queued one", Sender.Sent, 0)))))
        rule.onNodeWithText("Queued one").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithText("Waiting").assertExists()
        rule.onNodeWithText("Toxi keeps the message on this device and sends it when Ada Lovelace is online.")
            .assertExists()
        // The contact's messages have no state to explain.
        rule.onNodeWithText("Copy").assertExists()
    }

    @Test
    fun `the explanation of all states is in the menu and says there is no read`() {
        show(state())
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Message status").performClick()
        rule.waitForIdle()
        for (state in listOf("Waiting", "Sent", "Delivered", "Sent with the contact request")) {
            rule.onNodeWithText(state).assertExists()
        }
        rule.onNodeWithText(
            "The app of Ada Lovelace confirmed that it received the message.",
        ).assertExists()
        rule.onNodeWithText(
            "Tox does not report whether a message was read. These states are what this device knows.",
        ).assertExists()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "chat-delivery-legend")
    }

    @Test
    fun `own messages are told apart from the contact's without colour`() {
        show(state(items(listOf(message("Mine", Sender.Sent, now), message("Hers", Sender.Received, now)))))
        val own = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "You")
        rule.onNode(hasText("Mine") and own).assertExists()
        rule.onNode(hasText("Hers") and own).assertDoesNotExist()
    }

    @Test
    fun `days are separated and today is called today`() {
        show(state(items(listOf(message("Old", Sender.Received, now - 3 * DAY), message("New", Sender.Received, now)))))
        rule.onNodeWithText("Today").assertIsDisplayed()
        rule.onNodeWithText(DateFormat.getDateInstance(DateFormat.LONG).format(Date(now - 3 * DAY))).assertIsDisplayed()
    }

    @Test
    fun `an action message is marked with a star`() {
        show(state(items(listOf(message("waves", Sender.Received, now, MessageType.Action)))))
        rule.onNodeWithText("* waves").assertIsDisplayed()
    }

    @Test
    fun `links in a message open through the screen`() {
        val opened = mutableListOf<String>()
        show(
            state(items(listOf(message("See https://tox.chat now", Sender.Received, now)))),
            ChatActions(onOpenLink = { opened += it }),
        )
        val node = rule.onNodeWithText("See https://tox.chat now").fetchSemanticsNode()
        val text = node.config[SemanticsProperties.Text].first()
        val link = text.getLinkAnnotations(0, text.length).single()
        assertEquals(4, link.start)
        assertEquals(20, link.end)
        (link.item as androidx.compose.ui.text.LinkAnnotation.Clickable).linkInteractionListener!!.onClick(link.item)
        assertEquals(listOf("https://tox.chat"), opened)
    }

    @Test
    fun `a long press on a message offers copy`() {
        val copied = mutableListOf<String>()
        show(state(items(listOf(message("Copy me", Sender.Received, now)))), ChatActions(onCopy = { copied += it }))

        rule.onNodeWithText("Copy me").performTouchInput { longClick() }
        rule.onNodeWithText("Copy").performClick()

        assertEquals(listOf("Copy me"), copied)
        rule.onNodeWithText("Copy").assertDoesNotExist()
    }

    @Test
    fun `reply puts a quote of the message in front of what is being written`() {
        val input = TextFieldState("my answer")
        show(state(items(listOf(message("Are you there?\nIt is late", Sender.Received, now)))), input = input)

        rule.onNodeWithText("Are you there?\nIt is late").performTouchInput { longClick() }
        rule.onNodeWithText("Quotes it with “>” at the start of the lines").assertIsDisplayed()
        rule.onNodeWithText("Reply").performClick()

        assertEquals("> Are you there?\n> It is late\n\nmy answer", input.text.toString())
        rule.onNodeWithTag(ChatTags.INPUT).assertIsFocused()
        rule.onNodeWithText("Reply").assertDoesNotExist()
    }

    @Test
    fun `a message that starts with a quote shows it set off and reads it out as a quote`() {
        show(
            state(
                items(
                    listOf(
                        message("> Are you there?\nYes, here", Sender.Received, now),
                        message(">.< no quote\nreally", Sender.Received, now),
                    ),
                ),
            ),
        )
        rule.onNodeWithText("Yes, here").assertIsDisplayed()
        rule.onNode(hasContentDescription("Quote: Are you there?")).assertExists()
        rule.onNodeWithText("> Are you there?", substring = true).assertDoesNotExist()
        // Only lines that start with "> " are a quote.
        rule.onNodeWithText(">.< no quote\nreally").assertIsDisplayed()
    }

    private val bob = ForwardTarget.Friend("B0B".padEnd(64, '0'), "Bob", Presence.Offline)
    private val cleo = ForwardTarget.Friend("C1E0".padEnd(64, '0'), "Cleo", Presence.Available)

    @Test
    fun `forward lists the other chats, says what the receiver sees and passes the pick`() {
        val forwarded = mutableListOf<Pair<Long, ForwardTarget>>()
        val owls = ForwardTarget.Group("1".repeat(64), "Night owls", SendBlock.NotConnected)
        val message = message("See you at eight", Sender.Received, now)
        show(
            state(items(listOf(message))).copy(forwardTargets = listOf(bob, cleo, owls)),
            ChatActions(onForward = { id, to -> forwarded += id to to }),
        )

        rule.onNodeWithText("See you at eight").performTouchInput { longClick() }
        rule.onNodeWithText("Forward").performClick()
        rule.onNodeWithText(
            "It arrives as a new message from you. Nothing tells the receiver that it was forwarded.",
        ).assertIsDisplayed()
        rule.onNodeWithText("Offline – it is sent once they are online").assertIsDisplayed()
        rule.onNodeWithText("Not connected to the group: messages cannot be sent now.").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "chat-forward")

        rule.onNodeWithText("Night owls").performClick()
        assertEquals(emptyList<Pair<Long, ForwardTarget>>(), forwarded)
        rule.onNodeWithText("Bob").performClick()
        assertEquals(listOf(message.id to bob), forwarded)
        rule.onNodeWithText("Forward to").assertDoesNotExist()
    }

    @Test
    fun `a received file goes only to contacts who are online`() {
        val forwarded = mutableListOf<Pair<Long, ForwardTarget>>()
        val ft = transfer(10, "notes.txt", 2048, outgoing = false, progress = 2048, destination = "file:///files/ft/10")
        val message = message("notes.txt", Sender.Received, now, MessageType.FileTransfer, 10)
        val owls = ForwardTarget.Group("1".repeat(64), "Night owls", block = null)
        show(
            state(items(listOf(message), listOf(ft))).copy(forwardTargets = listOf(bob, cleo, owls)),
            ChatActions(onForward = { id, to -> forwarded += id to to }),
        )

        rule.onNodeWithText("notes.txt").performTouchInput { longClick() }
        rule.onNodeWithText("Forward").performClick()
        rule.onNodeWithText("Offline – files go only to contacts who are online").assertIsDisplayed()
        rule.onNodeWithText("Groups cannot receive files").assertIsDisplayed()
        rule.onNodeWithText("Bob").performClick()
        rule.onNodeWithText("Night owls").performClick()
        rule.onNodeWithText("Cleo").performClick()

        assertEquals(listOf(message.id to cleo), forwarded)
    }

    @Test
    fun `a file the device does not keep says that it cannot be forwarded`() {
        val sent = transfer(11, "sent.txt", 2048, outgoing = true, progress = 2048, destination = "content://docs/1")
        show(state(items(listOf(message("sent.txt", Sender.Sent, now, MessageType.FileTransfer, 11)), listOf(sent))))

        rule.onNodeWithText("sent.txt").performTouchInput { longClick() }
        rule.onNodeWithText("Only received files that are still on this device can be forwarded.").assertIsDisplayed()
        rule.onNode(hasText("Forward") and hasClickAction()).assertIsNotEnabled().performClick()
        rule.onNodeWithText("Forward to").assertDoesNotExist()
    }

    @Test
    fun `delete asks first, quotes the shortened message and passes its id`() {
        val deleted = mutableListOf<Long>()
        val first = message("Keep", Sender.Received, now)
        val second = message("This message is far too long to quote", Sender.Sent, now)
        show(state(items(listOf(first, second))), ChatActions(onDelete = { deleted += it }))
        val confirm = hasText("Delete") and hasClickAction()

        rule.onNodeWithText(second.message).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Are you sure you want to delete the message \"This message is far…\"?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList<Long>(), deleted)

        rule.onNodeWithText(second.message).performSemanticsAction(SemanticsActions.OnLongClick)
        rule.onNodeWithText("Delete").performClick()
        rule.onNode(confirm).performClick()
        assertEquals(listOf(second.id), deleted)
    }

    @Test
    fun `the typing indicator is there only while the contact types`() {
        var state by mutableStateOf(state(items(listOf(message("Hi", Sender.Received, now)))))
        rule.setContent {
            ToxiTheme { ChatScreen(state, history.collectAsLazyPagingItems(), TextFieldState(), ChatActions()) }
        }
        rule.onNodeWithContentDescription("Typing…").assertDoesNotExist()

        state = state.copy(typing = true)
        rule.onNodeWithContentDescription("Typing…").assertIsDisplayed()

        state = state.copy(typing = false)
        rule.onNodeWithContentDescription("Typing…").assertDoesNotExist()
    }

    @Test
    fun `an empty conversation says so and one that is loading says nothing`() {
        var state by mutableStateOf(state(items = null))
        rule.setContent {
            ToxiTheme { ChatScreen(state, history.collectAsLazyPagingItems(), TextFieldState(), ChatActions()) }
        }
        rule.onNodeWithText("No messages yet").assertDoesNotExist()

        // The messages are there, the transfers are not yet: still loading.
        state = state(items(emptyList())).copy(transfers = null)
        rule.onNodeWithText("No messages yet").assertDoesNotExist()

        state = state(items(emptyList()))
        rule.onNodeWithText("No messages yet").assertIsDisplayed()
        rule.onNodeWithText("Write Ada Lovelace a first message below.").assertIsDisplayed()

        state = state(items(listOf(message("Hi", Sender.Sent, 0))))
        rule.onNodeWithText("No messages yet").assertDoesNotExist()
    }

    // --- File transfers ---

    private fun transferState(ft: FileTransfer, sender: Sender = if (ft.outgoing) Sender.Sent else Sender.Received) =
        state(items(listOf(message(ft.fileName, sender, now, MessageType.FileTransfer, ft.id)), listOf(ft)))

    private class Recorded {
        val calls = mutableListOf<String>()
        val actions = ChatActions(
            transfers = TransferActions(
                onAccept = { calls += "accept $it" },
                onReject = { calls += "reject $it" },
                onOpen = { calls += "open $it" },
            ),
            onSaveTransfer = { id, name -> calls += "save $id $name" },
            onDelete = { calls += "delete $it" },
        )
    }

    // --- Metadata ---

    @Test
    fun `files that cannot be cleaned are named and sent only on send anyway`() {
        val calls = mutableListOf<String>()
        show(
            state().copy(uncleanable = listOf("holiday.mp4", "contract.pdf")),
            ChatActions(onSendUncleaned = { calls += "send" }, onCancelUncleaned = { calls += "cancel" }),
        )

        rule.onNodeWithText("Send with metadata?").assertIsDisplayed()
        rule.onNodeWithText("Toxi cannot remove metadata from these 2 files.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("location, an author or the device", substring = true).assertIsDisplayed()
        rule.onNodeWithText("holiday.mp4").assertIsDisplayed()
        rule.onNodeWithText("contract.pdf").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "chat-unclean-files")
        assertEquals(emptyList<String>(), calls)

        rule.onNodeWithText("Send anyway").performClick()

        assertEquals(listOf("send"), calls)
    }

    @Test
    fun `cancelling the question about one file sends nothing`() {
        val calls = mutableListOf<String>()
        show(
            state().copy(uncleanable = listOf("holiday.mp4")),
            ChatActions(onSendUncleaned = { calls += "send" }, onCancelUncleaned = { calls += "cancel" }),
        )

        rule.onNodeWithText("Toxi cannot remove metadata from this file.", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(listOf("cancel"), calls)
    }

    @Test
    fun `there is no question and no note while nothing asks for them`() {
        show(transferState(transfer(8, "notes.txt", 2048, outgoing = true, progress = FT_NOT_STARTED)))

        rule.onNodeWithText("Send with metadata?").assertDoesNotExist()
        rule.onNodeWithText("Removing metadata…").assertDoesNotExist()
        rule.onNodeWithText("Metadata removed").assertDoesNotExist()
    }

    @Test
    fun `a transfer says that metadata was removed and the screen says while it is being removed`() {
        val ft = transfer(8, "holiday.jpg", 2048, outgoing = true, progress = FT_NOT_STARTED)
        val message = message(ft.fileName, Sender.Sent, now, MessageType.FileTransfer, ft.id)
        show(state(items(listOf(message), listOf(ft), cleaned = setOf(8))).copy(preparingFiles = 1))

        rule.onNodeWithText("Metadata removed").assertIsDisplayed()
        rule.onNodeWithText("Removing metadata…").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "chat-metadata-removed")
    }

    @Test
    fun `an offered file can be accepted or rejected`() {
        val recorded = Recorded()
        show(
            transferState(transfer(7, "notes.txt", 2048, outgoing = false, progress = FT_NOT_STARTED)),
            recorded.actions,
        )

        rule.onNodeWithText("Incoming file", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        rule.onNodeWithText("Open").assertDoesNotExist()
        rule.onNodeWithText("Accept").performClick()
        rule.onNodeWithText("Reject").performClick()

        assertEquals(listOf("accept 7", "reject 7"), recorded.calls)
    }

    @Test
    fun `an offer of ours waits for the contact and can be cancelled`() {
        val recorded = Recorded()
        show(
            transferState(transfer(8, "notes.txt", 2048, outgoing = true, progress = FT_NOT_STARTED)),
            recorded.actions,
        )

        rule.onNodeWithText("Waiting for Ada Lovelace to accept", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Accept").assertDoesNotExist()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(listOf("reject 8"), recorded.calls)
    }

    @Test
    fun `a running transfer shows how far it is and can be cancelled`() {
        val recorded = Recorded()
        show(transferState(transfer(9, "notes.txt", 2048, outgoing = false, progress = 1024)), recorded.actions)

        val size = { bytes: Long -> Formatter.formatFileSize(rule.activity, bytes) }
        rule.onNodeWithText("${size(1024)} of ${size(2048)}").assertIsDisplayed()
        val bar = rule.onNode(
            hasContentDescription("notes.txt") and
                SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo),
        )
        assertEquals(0.5f, bar.fetchSemanticsNode().config[SemanticsProperties.ProgressBarRangeInfo].current, 0.001f)
        rule.onNodeWithText("Accept").assertDoesNotExist()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(listOf("reject 9"), recorded.calls)
    }

    @Test
    fun `a received file opens by its button and by a tap, and can be saved or deleted`() {
        val recorded = Recorded()
        val ft = transfer(10, "notes.txt", 2048, outgoing = false, progress = 2048, destination = "file:///files/ft/10")
        show(transferState(ft), recorded.actions)

        rule.onNodeWithText("Completed", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Cancel").assertDoesNotExist()
        rule.onNodeWithText("Open").performClick()
        rule.onNodeWithText("notes.txt").performClick()
        assertEquals(listOf("open 10", "open 10"), recorded.calls)

        rule.onNodeWithText("notes.txt").performTouchInput { longClick() }
        rule.onNodeWithText("Save as…").performClick()
        assertEquals("save 10 notes.txt", recorded.calls.last())

        rule.onNodeWithText("notes.txt").performTouchInput { longClick() }
        rule.onNodeWithText("Copy").assertDoesNotExist()
        rule.onNodeWithText("Delete").performClick()
        rule.onNode(hasText("Delete") and hasClickAction()).performClick()
        assertEquals("delete 1", recorded.calls.last())
    }

    @Test
    fun `a file we sent or a cancelled one has no actions and cannot be saved`() {
        val recorded = Recorded()
        val sent = transfer(11, "sent.txt", 2048, outgoing = true, progress = 2048, destination = "content://docs/1")
        val cancelled = transfer(12, "gone.txt", 2048, outgoing = false, progress = FT_REJECTED)
        show(
            state(
                items(
                    listOf(
                        message("sent.txt", Sender.Sent, now, MessageType.FileTransfer, 11),
                        message("gone.txt", Sender.Received, now, MessageType.FileTransfer, 12),
                    ),
                    listOf(sent, cancelled),
                ),
            ),
            recorded.actions,
        )

        rule.onNodeWithText("Cancelled", substring = true).assertIsDisplayed()
        for (action in listOf("Accept", "Reject", "Cancel", "Open")) rule.onNodeWithText(action).assertDoesNotExist()
        rule.onNodeWithText("sent.txt").performClick()
        assertEquals(emptyList<String>(), recorded.calls)

        rule.onNodeWithText("sent.txt").performTouchInput { longClick() }
        rule.onNodeWithText("Delete").assertIsDisplayed()
        rule.onNodeWithText("Save as…").assertDoesNotExist()
    }

    @Test
    fun `a transfer without its record offers nothing that cannot work`() {
        val recorded = Recorded()
        show(
            state(items(listOf(message("lost.bin", Sender.Received, now, MessageType.FileTransfer, 99)))),
            recorded.actions,
        )
        rule.onNodeWithText("lost.bin").assertIsDisplayed()
        rule.onNodeWithText("The details of this transfer are gone").assertIsDisplayed()
        for (action in listOf("Accept", "Reject", "Cancel", "Open")) rule.onNodeWithText(action).assertDoesNotExist()
    }

    // --- Search ---

    private val searchField get() = rule.onNode(hasContentDescription("Search messages") and hasSetTextAction())

    /** For each piece of text that is [text] (a message or a quote): the backgrounds of its marks, in order. */
    private fun marksIn(text: String) = rule.onAllNodes(hasText(text), useUnmergedTree = true)
        .fetchSemanticsNodes()
        .map { node -> node.config[SemanticsProperties.Text].flatMap { it.spanStyles }.map { it.item.background } }

    @Test
    fun `search opens from the menu, says what it searches and hands on what is typed`() {
        val queries = mutableListOf<String?>()
        var state by mutableStateOf(state(items(listOf(message("See you at eight", Sender.Received, now)))))
        val actions = ChatActions(onSearch = { queries += it })
        val input = TextFieldState("half a draft")
        rule.setContent { ToxiTheme { ChatScreen(state, history.collectAsLazyPagingItems(), input, actions) } }

        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Search in chat").performClick()
        assertEquals(listOf<String?>(""), queries)

        state = state.copy(search = ChatSearch("", hits = emptyList()))
        searchField.assertIsFocused()
        rule.onNodeWithText("Searches the messages stored on this device, not file names.").assertIsDisplayed()
        // The bar to write in makes room; what was written is kept.
        rule.onNodeWithTag(ChatTags.INPUT).assertDoesNotExist()
        rule.onNodeWithContentDescription("Older match").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Newer match").assertIsNotEnabled()

        searchField.performTextInput("eight")
        rule.waitForIdle()
        assertEquals("eight", queries.last())
        state = state.copy(search = ChatSearch("eight"))
        rule.onNodeWithText("Searching…").assertIsDisplayed()

        rule.onNodeWithContentDescription("Close search").performClick()
        assertEquals(null, queries.last())
        state = state.copy(search = null)
        rule.onNodeWithTag(ChatTags.INPUT).assert(hasText("half a draft"))
    }

    @Test
    fun `back closes the search`() {
        val queries = mutableListOf<String?>()
        show(state().copy(search = ChatSearch("", hits = emptyList())), ChatActions(onSearch = { queries += it }))
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        assertEquals(null, queries.last())
    }

    @Test
    fun `hits are counted and marked, the shown one most, and the buttons go to older and newer ones`() {
        val steps = mutableListOf<Int>()
        val messages = listOf(
            message("Café at eight?", Sender.Received, now - 3 * MINUTE),
            message("Something else", Sender.Sent, now - 2 * MINUTE),
            message("> Café at eight?\nYes, the CAFE", Sender.Sent, now - MINUTE),
        )
        val (older, _, newer) = messages.map { it.id }
        var state by mutableStateOf(
            state(items(messages)).copy(search = ChatSearch("cafe", hits = listOf(newer, older), position = 0)),
        )
        rule.setContent {
            ToxiTheme {
                ChatScreen(
                    state,
                    history.collectAsLazyPagingItems(),
                    TextFieldState(),
                    ChatActions(onSearchStep = { steps += it }),
                    now = { now },
                )
            }
        }

        rule.onNodeWithText("1 of 2").assertIsDisplayed()
        // The newest hit is the one shown, in its text and its quote; the other one is marked less.
        val current = listOf(CurrentHitMark.background)
        val other = listOf(HitMark.background)
        assertEquals(listOf(current), marksIn("Yes, the CAFE"))
        assertEquals(setOf(current, other), marksIn("Café at eight?").toSet())
        assertEquals(listOf(emptyList<Any>()), marksIn("Something else"))
        rule.onNodeWithContentDescription("Newer match").assertIsNotEnabled()
        // For the picture, the field holds what was searched for; the state here is fixed, so nothing else changes.
        searchField.performTextInput("cafe")
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, "chat-search")
        rule.onNodeWithContentDescription("Older match").assertIsEnabled().performClick()
        assertEquals(listOf(1), steps)

        state = state.copy(search = ChatSearch("cafe", hits = listOf(newer, older), current = 1, position = 2))
        rule.onNodeWithText("2 of 2").assertIsDisplayed()
        assertEquals(listOf(other), marksIn("Yes, the CAFE"))
        rule.onNodeWithContentDescription("Older match").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Newer match").assertIsEnabled().performClick()
        assertEquals(listOf(1, -1), steps)

        state = state.copy(search = ChatSearch("tea", hits = emptyList()))
        rule.onNodeWithText("No message contains “tea”").assertIsDisplayed()
        rule.onNodeWithContentDescription("Older match").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Newer match").assertIsNotEnabled()
        assertEquals(listOf(emptyList<Any>()), marksIn("Yes, the CAFE"))
    }

    @Test
    fun `the hit shown is brought into view`() {
        val messages = generated(400)
        val hit = messages.single { it.message == "Message 37" }
        show(state(items(messages)).copy(search = ChatSearch("message 37", hits = listOf(hit.id), position = 400 - 37)))
        rule.onNodeWithText("Message 37").assertIsDisplayed()
        rule.onNodeWithText("Message 400").assertDoesNotExist()
    }

    // --- The list ---

    private fun generated(count: Int) = (1..count).map {
        message("Message $it", if (it % 3 == 0) Sender.Sent else Sender.Received, now - (count - it) * 5 * MINUTE)
    }

    @Test
    fun `a long conversation opens at the newest message`() {
        val listState = LazyListState()
        show(state(items(generated(400))), listState = listState)
        rule.onNodeWithText("Message 400").assertIsDisplayed()
        rule.onNodeWithText("Message 1").assertDoesNotExist()
        // Only what is on the screen is composed.
        assertTrue(listState.layoutInfo.visibleItemsInfo.size < 40)
    }

    @Test
    fun `the list follows new messages at its end but not while older ones are read`() {
        val messages = generated(120).toMutableList()
        val listState = LazyListState()
        var state by mutableStateOf(state(items(messages)))
        rule.setContent {
            ToxiTheme {
                ChatScreen(
                    state,
                    history.collectAsLazyPagingItems(),
                    TextFieldState(),
                    ChatActions(),
                    listState = listState,
                    now = { now },
                )
            }
        }
        rule.onNodeWithContentDescription("Jump to the newest message").assertDoesNotExist()

        // At the end: a new message comes into view.
        messages += message("Fresh from Ada", Sender.Received, now)
        state = state(items(messages))
        rule.onNodeWithText("Fresh from Ada").assertIsDisplayed()

        // Reading older messages: what is on the screen stays where it is.
        rule.runOnIdle { kotlinx.coroutines.runBlocking { listState.scrollToItem(60) } }
        rule.waitForIdle()
        val reading = listState.layoutInfo.visibleItemsInfo.first().key
        messages += message("Arrives meanwhile", Sender.Received, now)
        state = state(items(messages))
        rule.waitForIdle()
        assertEquals(reading, listState.layoutInfo.visibleItemsInfo.first().key)
        rule.onNodeWithText("Arrives meanwhile").assertDoesNotExist()

        // The user's own new message brings the list back to the end.
        messages += message("My answer", Sender.Sent, 0)
        state = state(items(messages))
        rule.onNodeWithText("My answer").assertIsDisplayed()

        // And so does the button that appears while away from the end.
        rule.runOnIdle { kotlinx.coroutines.runBlocking { listState.scrollToItem(60) } }
        rule.onNodeWithContentDescription("Jump to the newest message").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("My answer").assertIsDisplayed()
        assertEquals(0, listState.firstVisibleItemIndex)
        assertEquals(0, listState.firstVisibleItemScrollOffset)
    }

    @Test
    fun `the typing indicator comes into view at the end of the list`() {
        val messages = generated(60)
        var state by mutableStateOf(state(items(messages)))
        rule.setContent {
            ToxiTheme {
                ChatScreen(state, history.collectAsLazyPagingItems(), TextFieldState(), ChatActions(), now = { now })
            }
        }
        state = state.copy(typing = true)
        rule.onNodeWithContentDescription("Typing…").assertIsDisplayed()
    }

    // --- Renders ---

    private fun conversation(): Pair<List<Message>, List<FileTransfer>> {
        val yesterday = now - DAY
        val messages = listOf(
            message("Did the build go through?", Sender.Sent, yesterday),
            message("Yes, all green. I pushed the icons too.", Sender.Received, yesterday + 2 * MINUTE),
            message("Have a look: https://tox.chat/download.html", Sender.Received, yesterday + 2 * MINUTE + 20_000),
            message("is impressed", Sender.Sent, yesterday + 4 * MINUTE, MessageType.Action),
            message("Morning! Can you send me the board again?", Sender.Received, now - 30 * MINUTE),
            message("board-2-overview.png", Sender.Sent, now - 28 * MINUTE, MessageType.FileTransfer, 1),
            message("Got it, thanks.", Sender.Received, now - 20 * MINUTE),
            message("The mascot on the empty state is my favourite.", Sender.Received, now - 20 * MINUTE + 15_000),
            message("> The mascot on the empty state is my favourite.\nMine too.", Sender.Sent, now - 10 * MINUTE),
            message("I will be offline for a bit, write anyway.", Sender.Sent, 0),
        )
        val transfers = listOf(transfer(1, "board-2-overview.png", 1_843_200, outgoing = true, progress = 1_843_200))
        return messages to transfers
    }

    private fun populated() = conversation().let { (messages, transfers) -> state(items(messages, transfers)) }

    private fun transfersInProgress(): ChatState {
        val messages = listOf(
            message("Here come the files.", Sender.Received, now - 5 * MINUTE),
            message("holiday-pictures.zip", Sender.Received, now - 4 * MINUTE, MessageType.FileTransfer, 1),
            message(
                "a-very-long-file-name-for-the-release-notes-of-version-2.md",
                Sender.Sent,
                now - 3 * MINUTE,
                MessageType.FileTransfer,
                2,
            ),
            message("draft.pdf", Sender.Received, now - 2 * MINUTE, MessageType.FileTransfer, 3),
            message("old.iso", Sender.Sent, now - MINUTE, MessageType.FileTransfer, 4),
            message("notes.txt", Sender.Received, now, MessageType.FileTransfer, 5),
        )
        val transfers = listOf(
            transfer(1, "holiday-pictures.zip", 48_000_000, outgoing = false, progress = 17_500_000),
            transfer(2, "a-very-long-file-name-for-the-release-notes-of-version-2.md", 12_000, true, FT_NOT_STARTED),
            transfer(3, "draft.pdf", 320_000, outgoing = false, progress = FT_NOT_STARTED),
            transfer(4, "old.iso", 700_000_000, outgoing = true, progress = FT_REJECTED),
            transfer(5, "notes.txt", 2048, outgoing = false, progress = 2048, destination = "file:///files/ft/5"),
        )
        return state(items(messages, transfers))
    }

    private fun render(name: String, state: ChatState, rtl: Boolean = false, input: String = "") {
        show(state, input = TextFieldState(input), rtl = rtl)
        saveScreenshot(rule.activity.window.decorView, name)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `render populated dark`() = render("chat-populated-dark", populated().copy(typing = true))

    @Test
    fun `render populated light`() = render("chat-populated-light", populated().copy(typing = true))

    @Test
    @Config(qualifiers = "+night")
    fun `render transfers dark`() = render("chat-transfers-dark", transfersInProgress())

    @Test
    fun `render transfers light`() = render("chat-transfers-light", transfersInProgress())

    @Test
    @Config(qualifiers = "+night")
    fun `render empty dark`() = render("chat-empty-dark", state(presence = Presence.Offline))

    @Test
    fun `render empty light`() = render("chat-empty-light", state(presence = Presence.Offline))

    private fun inCall() = populated().copy(call = CallAvailability.Active, callStartedAt = 5_000)

    @Test
    @Config(qualifiers = "+night")
    fun `render ongoing call dark`() = render("chat-call-dark", inCall(), input = "Can you hear me?")

    @Test
    fun `render ongoing call light`() = render("chat-call-light", inCall(), input = "Can you hear me?")

    @Test
    @Config(qualifiers = "+night", fontScale = 2f)
    fun `render font scale 2 dark`() {
        render("chat-font2-dark", inCall().copy(typing = true), input = "A longer text that wraps in the field")
        // Everything that can be done is still there.
        sendButton.assertIsDisplayed()
        rule.onNodeWithContentDescription("Attach file").assertIsDisplayed()
        rule.onNodeWithText("End call").assertIsDisplayed()
        rule.onNodeWithContentDescription("More options").assertIsDisplayed()
    }

    @Test
    @Config(fontScale = 2f)
    fun `render font scale 2 light`() = render("chat-font2-light", transfersInProgress())

    @Test
    @Config(qualifiers = "+night")
    fun `render right to left dark`() = render("chat-rtl-dark", populated().copy(typing = true), rtl = true)

    @Test
    fun `render right to left light`() = render("chat-rtl-light", transfersInProgress(), rtl = true)

    @Test
    @Config(qualifiers = "+night")
    fun `render the message menu and the delete question`() {
        show(populated())
        rule.onNodeWithText("Got it, thanks.").performTouchInput { longClick() }
        rule.onNodeWithText("Copy").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "chat-menu-dark")
        rule.onNodeWithText("Delete").performClick()
        rule.onNodeWithText("Delete message").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "chat-delete-dark")
    }
}

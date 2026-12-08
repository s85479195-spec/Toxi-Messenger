// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.User
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.ToxEventListener
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

// A chat ID is a signing key, and toxcore refuses one that is not valid: this is the public key of RFC 8032, test 1.
private const val OTHER_CHAT_ID = "D75A980182B10AB7D54BFED3C964073A0EE172F3DAA62325AF021A68F707511A"

/**
 * The view models of the group screens over the real GroupManager, real toxcore (one instance, off the
 * network) and a database in memory. What needs a second member is in GroupFlowTest.
 */
@RunWith(AndroidJUnit4::class)
// libtox4j-c is loaded into the NATIVE sandbox only; see GroupIntegrationTest.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupViewModelsTest {
    private lateinit var graph: TestGraph
    private val models = ArrayList<ViewModel>()
    private val jobs = ArrayList<Job>()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        val listener = ToxEventListener()
        graph.groupManager.attach(listener)
        // Tox reports its groups at the start from a coroutine, and the GroupManager then sets every stored group
        // not connected (or missing). A group made in between keeps its state (GroupManagerTest checks that); the
        // tests still wait for the report, so that each starts from the same settled state.
        val reconcile = listener.groupListHandler
        val listed = AtomicBoolean(false)
        listener.groupListHandler = {
            reconcile(it)
            listed.set(true)
        }
        graph.startTox(listener)
        awaitUntil("Tox to report its groups") { listed.get() }
        graph.userRepository.add(User(graph.tox.publicKey.string(), name = "Robin"))
    }

    @AfterTest
    fun tearDown() {
        graph.close(*(jobs + models.map { it.viewModelScope.coroutineContext.job }).toTypedArray())
    }

    private fun <T : ViewModel> T.kept(): T = also { models += it }

    private fun newGroupModel() =
        NewGroupViewModel(graph.groupManager, graph.tox, UserManager(graph.scope, graph.userRepository, graph.tox))
            .kept()

    private fun chatModel(chatId: ChatId, privateTo: String? = null) = GroupChatViewModel(
        graph.groupManager,
        graph.groupRepository,
        graph.groupMessageRepository,
        graph.groupNotifier,
        graph.scope,
    ).kept().apply {
        setGroup(chatId, privateTo)
        // The rows are only put together while the screen collects them.
        jobs += CoroutineScope(Dispatchers.Default).launch { items.collect {} }
    }

    private fun stored(chatId: String): GroupChat? = graph.groupRepository.find(chatId)
    private fun messages(chatId: String): List<GroupMessage> =
        runBlocking { graph.groupMessageRepository.get(chatId).first() }

    private fun createGroup(): ChatId {
        val result = runBlocking { graph.groupManager.create("Birds", GroupPrivacy.Private, "Robin") }
        return assertIs<GroupResult.Done<ChatId>>(result).value
    }

    private fun created(model: NewGroupViewModel): String {
        awaitUntil("the group to be made or refused") { model.state.value !is NewGroupState.Working }
        return assertIs<NewGroupState.Done>(model.state.value).chatId
    }

    private fun GroupChatViewModel.failures(): MutableList<GroupFailure> {
        val seen = CopyOnWriteArrayList<GroupFailure>()
        jobs += CoroutineScope(Dispatchers.Default).launch { sendFailures.collect { seen += it } }
        return seen
    }

    @Test
    fun `a new group takes the profile name, the privacy and a password, and opens connected`() {
        val model = newGroupModel()
        awaitUntil("the profile name in the form") { model.selfName.text.toString() == "Robin" }
        assertEquals(GroupPrivacy.Private, model.privacy)

        model.name.edit { append("Birds") }
        model.privacy = GroupPrivacy.Public
        model.password.edit { append("pa55wort") }
        model.create()
        val chatId = created(model)

        val group = checkNotNull(stored(chatId))
        assertEquals(
            listOf("Birds", "Robin", GroupPrivacy.Public, true),
            listOf(group.name, group.selfName, group.privacy, group.hasPassword),
        )
        assertEquals(GroupStatus.Connected, statusOf(group))
        // A second tap after it worked makes no second group.
        model.create()
        assertEquals(NewGroupState.Done(chatId), model.state.value)
        runBlocking { graph.groupManager.awaitWrites() }
        assertEquals(1, runBlocking { graph.groupRepository.getAll().first() }.size)
    }

    @Test
    fun `a password toxcore does not take means no group, and the form says why`() {
        val model = newGroupModel()
        model.name.edit { append("Birds") }
        model.selfName.edit { replace(0, length, "Robin") }
        model.password.edit { append("x".repeat(GroupLimits.PASSWORD + 1)) }
        model.create()

        awaitUntil("the refusal") { model.state.value is NewGroupState.Failed }
        assertEquals(GroupFailure.TooLong, (model.state.value as NewGroupState.Failed).failure)
        assertEquals(emptyList(), runBlocking { graph.groupRepository.getAll().first() })
    }

    @Test
    fun `joining by chat ID needs a valid one and leaves the group connecting`() {
        val model = newGroupModel()
        model.selfName.edit { replace(0, length, "Robin") }
        model.chatId.edit { append("not an id") }
        model.join()
        assertEquals(NewGroupState.Idle, model.state.value)

        model.chatId.edit { replace(0, length, OTHER_CHAT_ID.lowercase()) }
        model.join()
        assertEquals(OTHER_CHAT_ID, created(model))
        assertEquals(GroupConnection.Connecting, stored(OTHER_CHAT_ID)?.connection)
    }

    @Test
    fun `a message goes out while the group is connected and is kept as sent`() {
        val id = createGroup()
        val chat = chatModel(id)
        val failures = chat.failures()

        chat.send("hello all", MessageType.Normal)
        chat.send("waves", MessageType.Action)

        awaitUntil("both messages to be stored or refused") { messages(id.string()).size + failures.size >= 2 }
        assertEquals(emptyList(), failures.toList())
        assertEquals(
            listOf(Sender.Sent to "hello all", Sender.Sent to "waves"),
            messages(id.string()).map { it.sender to it.message },
        )
        assertEquals(MessageType.Action, messages(id.string()).last().type)
        awaitUntil("the rows") { chat.items.value.orEmpty().count { it is GroupTextItem } == 2 }
        assertEquals(emptyList(), failures.toList())
    }

    @Test
    fun `while connecting nothing is sent, the text comes back and the failure is reported`() {
        val joined = runBlocking { graph.groupManager.join(ChatId(OTHER_CHAT_ID), "Robin") }
        val id = assertIs<GroupResult.Done<ChatId>>(joined).value
        assertEquals(GroupConnection.Connecting, stored(OTHER_CHAT_ID)?.connection)
        val chat = chatModel(id)
        val failures = chat.failures()

        // The screen empties the field before it calls send.
        chat.send("anyone?", MessageType.Normal)

        awaitUntil("the failure") { failures.isNotEmpty() }
        assertEquals(listOf(GroupFailure.Disconnected), failures.toList())
        assertEquals("anyone?", chat.input.text.toString())
        runBlocking { graph.groupManager.awaitWrites() }
        assertEquals(emptyList(), messages(OTHER_CHAT_ID))
    }

    @Test
    fun `a private message to a member who is not there fails and comes back`() {
        val id = createGroup()
        val chat = chatModel(id, privateTo = "AB".repeat(32))
        val failures = chat.failures()
        assertEquals("AB".repeat(32), chat.privateTo.value)

        chat.send("just you", MessageType.Normal)
        awaitUntil("the failure") { failures.isNotEmpty() }
        assertEquals(listOf(GroupFailure.PeerNotThere), failures.toList())
        assertEquals("just you", chat.input.text.toString())

        chat.writePrivatelyTo(null)
        assertNull(chat.privateTo.value)
    }

    @Test
    fun `what arrives while the chat is on the screen is read, and the screen holds back notifications`() {
        val id = createGroup()
        val chatId = id.string()
        fun receive(text: String) = graph.groupMessageRepository.add(
            GroupMessage(chatId, Sender.Received, "AB".repeat(32), "Ada", false, MessageType.Normal, text, 1, 1L),
        )
        fun unread() = runBlocking { graph.groupMessageRepository.getUnread().first() }.sumOf { it.unread }

        receive("before")
        assertEquals(1, unread())
        val chat = chatModel(id)
        chat.setActive(true)
        assertEquals(chatId, graph.groupNotifier.activeGroup)
        awaitUntil("the chat to be read") { unread() == 0 }

        receive("while open")
        awaitUntil("the new message to be read too") { unread() == 0 && messages(chatId).size == 2 }

        chat.setActive(false)
        assertEquals("", graph.groupNotifier.activeGroup)
        receive("after")
        awaitUntil("the message to stay unread") { unread() == 1 }
    }

    @Test
    fun `a received message is notified unless its group is muted or on the screen`() {
        shadowOf(graph.context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = checkNotNull(graph.context.getSystemService<NotificationManager>())
        val group = GroupChat(OTHER_CHAT_ID, name = "Birds")
        val message =
            GroupMessage(
                OTHER_CHAT_ID, Sender.Received,
                "AB".repeat(
                    32,
                ),
                "Ada", true, MessageType.Normal, "psst", 1, 1L,
            )

        graph.groupNotifier.onReceived(group.copy(muted = true), message)
        assertEquals(0, manager.activeNotifications.size)

        graph.groupNotifier.activeGroup = OTHER_CHAT_ID
        graph.groupNotifier.onReceived(group, message)
        assertEquals(0, manager.activeNotifications.size)

        graph.groupNotifier.activeGroup = ""
        graph.groupNotifier.onReceived(group, message)
        val shown = manager.activeNotifications.single().notification
        val style = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown))
        assertEquals("Birds", style.conversationTitle.toString())
        // A private message says so.
        assertEquals(
            listOf("Ada" to "Privately: psst"),
            style.messages.map { it.person?.name.toString() to it.text.toString() },
        )

        graph.groupNotifier.dismiss(OTHER_CHAT_ID)
        assertEquals(0, manager.activeNotifications.size)
    }

    @Test
    fun `the info screen mutes, renames, leaves and deletes`() {
        val id = createGroup()
        val chatId = id.string()
        val info = GroupInfoViewModel(
            graph.groupManager,
            graph.groupRepository,
            graph.contactManager,
            graph.scope,
        ).kept()
        info.setGroup(id)

        info.setMuted(true)
        awaitUntil("the group to be muted") { stored(chatId)?.muted == true }

        assertEquals(GroupResult.Done(Unit), runBlocking { info.setSelfName("Rob") })
        assertEquals("Rob", stored(chatId)?.selfName)

        // Inviting someone who is not a friend fails, and says so.
        assertIs<GroupResult.Failed>(runBlocking { info.invite("AB".repeat(32)) })

        assertEquals(GroupResult.Done(Unit), runBlocking { info.leave("bye") })
        assertEquals(GroupMembership.Left, stored(chatId)?.membership)
        assertEquals(GroupStatus.Left, statusOf(checkNotNull(stored(chatId))))

        assertEquals(GroupResult.Done(Unit), runBlocking { info.delete() })
        assertNull(stored(chatId))
        assertTrue(messages(chatId).isEmpty())
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.BootstrapNode
import im.toxi.domain.tox.ToxEventListener
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val POLL_MS = 20L
private const val TIMEOUT_MS = 90_000L

/**
 * The group screens' view models on two real toxcore instances that reach each other over 127.0.0.1. A private
 * group: Alice creates it with a password and invites Bob, Bob's first answer has the wrong password, he leaves
 * and accepts a new invite with the right one; then messages, a mention, Bob's notification and a private answer.
 * A public group: Bob joins by chat ID with the wrong password and connects again with the right one.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GroupFlowTest {
    private class Side(name: String) {
        val graph = TestGraph()
        val listener = ToxEventListener()
        val requests = CopyOnWriteArrayList<String>()
        val connections = ConcurrentHashMap<String, ConnectionStatus>()
        val models = ArrayList<ViewModel>()
        val jobs = ArrayList<Job>()
        val listed = AtomicBoolean(false)

        init {
            listener.friendRequestHandler = { pk, _ -> requests += pk }
            listener.friendConnectionStatusHandler = { pk, status -> connections[pk] = status }
            graph.groupManager.attach(listener)
            graph.groupNotifier.attach(graph.groupManager)
            // Tox reports its groups from a coroutine after the start; see GroupViewModelsTest.
            val reconcile = listener.groupListHandler
            listener.groupListHandler = {
                reconcile(it)
                listed.set(true)
            }
            graph.startTox(listener, udpEnabled = true)
            graph.userRepository.add(im.toxi.core.vo.User(graph.tox.publicKey.string(), name = name))
        }

        val publicKey: PublicKey get() = graph.tox.publicKey
        fun node() = BootstrapNode("127.0.0.1", graph.tox.udpPort(), PublicKey.fromBytes(graph.tox.dhtId()))
        fun isConnectedTo(other: Side) = connections[other.publicKey.string()].let {
            it != null && it != ConnectionStatus.None
        }

        fun group(chatId: String): GroupChat? = graph.groupRepository.find(chatId)
        fun peers(chatId: String): List<GroupPeer> = runBlocking { graph.groupRepository.getPeers(chatId).first() }
        fun messages(chatId: String): List<GroupMessage> =
            runBlocking { graph.groupMessageRepository.get(chatId).first() }

        fun <T : ViewModel> T.kept(): T = also { models += it }

        fun chat(chatId: String) = GroupChatViewModel(
            graph.groupManager,
            graph.groupRepository,
            graph.groupMessageRepository,
            graph.groupNotifier,
            graph.scope,
        ).kept().apply {
            setGroup(ChatId(chatId), null)
            jobs += CoroutineScope(Dispatchers.Default).launch { items.collect {} }
        }

        fun close() = graph.close(*(jobs + models.map { it.viewModelScope.coroutineContext.job }).toTypedArray())
    }

    private val alice = Side("Alice")
    private val bob = Side("Bob")

    @After
    fun tearDown() {
        bob.close()
        alice.close()
    }

    private fun awaitUntil(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + Duration.ofMillis(TIMEOUT_MS).toNanos()
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out waiting for: $what" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(POLL_MS))
            Thread.sleep(POLL_MS)
        }
    }

    private fun bootstrap() {
        awaitUntil("both to report their groups") { alice.listed.get() && bob.listed.get() }
        alice.graph.bootstrapNodes += bob.node()
        bob.graph.bootstrapNodes += alice.node()
        alice.graph.tox.isBootstrapNeeded = true
        bob.graph.tox.isBootstrapNeeded = true
    }

    private fun form(side: Side) = with(side) {
        NewGroupViewModel(graph.groupManager, graph.tox, UserManager(graph.scope, graph.userRepository, graph.tox))
            .kept()
    }

    private fun info(side: Side, chatId: String) = with(side) {
        GroupInfoViewModel(graph.groupManager, graph.groupRepository, graph.contactManager, graph.scope).kept()
            .apply { setGroup(ChatId(chatId)) }
    }

    /** What the form made, once toxcore has answered. */
    private fun created(form: NewGroupViewModel): String {
        awaitUntil("the group") { form.state.value !is NewGroupState.Working }
        return assertIs<NewGroupState.Done>(form.state.value).chatId
    }

    private fun awaitInvite(): Long {
        awaitUntil("Bob to get the invite") {
            runBlocking { bob.graph.groupInviteRepository.getAll().first() }.isNotEmpty()
        }
        return runBlocking { bob.graph.groupInviteRepository.getAll().first() }.single().id
    }

    @Test
    fun `a private group with a password, a wrong answer, a new invite, a mention and a private answer`() {
        bootstrap()
        alice.graph.tox.addContact(bob.graph.tox.toxId, "Hallo Bob")
        awaitUntil("Bob to get Alice's friend request") { bob.requests.isNotEmpty() }
        bob.graph.tox.acceptFriendRequest(alice.publicKey)
        awaitUntil("both to connect") { alice.isConnectedTo(bob) && bob.isConnectedTo(alice) }
        shadowOf(bob.graph.context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

        // Alice creates a private group with a password, as the form does it.
        val form = form(alice)
        awaitUntil("Alice's name in the form") { form.selfName.text.toString() == "Alice" }
        form.name.edit { append("Vögel") }
        form.password.edit { append("geheim") }
        form.create()
        val chatId = created(form)
        assertEquals(
            listOf(true, GroupPrivacy.Private),
            alice.group(chatId)?.let {
                listOf(it.hasPassword, it.privacy)
            },
        )

        // She invites Bob from the group's info; he accepts with the wrong password and Alice's client refuses him.
        val alicesInfo = info(alice, chatId)
        assertEquals(GroupResult.Done(Unit), runBlocking { alicesInfo.invite(bob.publicKey.string()) })
        val first = awaitInvite()
        val accepted = runBlocking { bob.graph.groupManager.acceptInvite(first, "Bob", "falsch") }
        assertEquals(ChatId(chatId), assertIs<GroupResult.Done<ChatId>>(accepted).value)
        awaitUntil("Bob to be refused") { bob.group(chatId)?.let(::statusOf) == GroupStatus.WrongPassword }

        // As the banner says: he leaves, Alice invites him again, and he accepts with the right password.
        assertEquals(GroupResult.Done(Unit), runBlocking { info(bob, chatId).leave("") })
        assertEquals(GroupStatus.Left, bob.group(chatId)?.let(::statusOf))
        // toxcore removes a group it left in its next iteration, and until then drops an invite to it
        // (group_not_added). A person takes longer than that to ask for a new invite; the test waits for it.
        awaitUntil("Bob's toxcore to remove the group") {
            (0..3).none { bob.graph.tox.groupChatId(it) == ChatId(chatId) }
        }
        assertEquals(GroupResult.Done(Unit), runBlocking { alicesInfo.invite(bob.publicKey.string()) })
        val second = awaitInvite()
        assertIs<GroupResult.Done<ChatId>>(runBlocking { bob.graph.groupManager.acceptInvite(second, "Bob", "geheim") })
        awaitUntil("Bob to sync and see Alice") {
            bob.group(chatId)?.connection == GroupConnection.Connected && bob.peers(chatId).any { it.online }
        }
        awaitUntil("Alice to see Bob") { alice.peers(chatId).any { it.online } }

        // Alice writes to the group and mentions Bob; Bob's chat is not on the screen, so he is notified.
        val bobsChat = bob.chat(chatId)
        val alicesChat = alice.chat(chatId)
        alicesChat.send("Hallo @Bob!", MessageType.Normal)
        awaitUntil("Bob to get the message") { bob.messages(chatId).isNotEmpty() }
        awaitUntil("Bob's row") { bobsChat.items.value.orEmpty().any { it is GroupTextItem } }
        val row = bobsChat.items.value.orEmpty().filterIsInstance<GroupTextItem>().single()
        assertEquals(listOf("Hallo @Bob!", "Alice", false), listOf(row.text, row.peerName, row.outgoing))
        assertEquals(listOf(6..9), row.mentions)
        val manager = checkNotNull(bob.graph.context.getSystemService<NotificationManager>())
        awaitUntil("Bob's notification") { manager.activeNotifications.isNotEmpty() }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(
            manager.activeNotifications.single().notification,
        )
        assertEquals("Vögel", style?.conversationTitle.toString())

        // Bob answers Alice privately.
        val aliceKey = checkNotNull(alice.group(chatId)).selfPublicKey
        bobsChat.writePrivatelyTo(aliceKey)
        bobsChat.send("nur für dich", MessageType.Normal)
        awaitUntil("Alice to get the private message") { alice.messages(chatId).size == 2 }
        val private = alice.messages(chatId).last()
        assertEquals(
            listOf(Sender.Received, "Bob", true, "nur für dich"),
            listOf(private.sender, private.peerName, private.isPrivate, private.message),
        )
        val sent = bob.messages(chatId).last()
        assertEquals(
            listOf(Sender.Sent, aliceKey, "Alice", true),
            listOf(sent.sender, sent.peerPublicKey, sent.peerName, sent.isPrivate),
        )
        // On both sides the chat marks it as private.
        awaitUntil("Alice's row for it") { alicesChat.items.value.orEmpty().count { it is GroupTextItem } == 2 }
        assertEquals(true, alicesChat.items.value.orEmpty().filterIsInstance<GroupTextItem>().last().private)
    }

    @Test
    fun `a public group joined by chat ID with a wrong password connects again with the right one`() {
        bootstrap()
        val form = form(alice)
        awaitUntil("Alice's name in the form") { form.selfName.text.toString() == "Alice" }
        form.name.edit { append("Hafen") }
        form.privacy = GroupPrivacy.Public
        form.password.edit { append("geheim") }
        form.create()
        val chatId = created(form)

        val join = form(bob)
        awaitUntil("Bob's name in the form") { join.selfName.text.toString() == "Bob" }
        join.chatId.edit { append(chatId) }
        join.password.edit { append("falsch") }
        join.join()
        assertEquals(chatId, created(join))
        awaitUntil("Bob to be refused") { bob.group(chatId)?.let(::statusOf) == GroupStatus.WrongPassword }

        bob.chat(chatId).reconnect("Bob", "geheim")
        awaitUntil("Bob to sync and see Alice") {
            bob.group(chatId)?.connection == GroupConnection.Connected && bob.peers(chatId).any { it.online }
        }
        assertEquals(
            listOf("Hafen", GroupPrivacy.Public, true),
            bob.group(chatId)?.let {
                listOf(it.name, it.privacy, it.hasPassword)
            },
        )
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.os.Looper
import androidx.core.content.getSystemService
import androidx.lifecycle.LiveData
import androidx.lifecycle.Observer
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.enums.ToxMessageType
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.app.ui.group.GroupRow
import im.toxi.app.vpn.FakeOpenVpnController
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.FriendRequestManager
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxEventListener
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"

/**
 * The chat list's view model over the real managers and a database in memory: the rows it builds from what is
 * stored, and the quick actions, which have to arrive in the database. With real toxcore (one instance, off the
 * network) for the notifications, which ask Tox for the user's status.
 */
@RunWith(AndroidJUnit4::class)
// libtox4j-c is loaded into the NATIVE sandbox only; see GroupIntegrationTest.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContactListViewModelTest {
    private lateinit var graph: TestGraph
    private lateinit var vm: ContactListViewModel
    private val observers = mutableListOf<Pair<LiveData<*>, Observer<Any?>>>()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.contactRepository.add(Contact(ADA, name = "Ada"))
        graph.contactRepository.add(Contact(BOB, name = "Bob"))
        vm = graph.run {
            ContactListViewModel(
                scope,
                context,
                context.contentResolver,
                callManager,
                chatManager,
                contactManager,
                fileTransferManager,
                FriendRequestManager(scope, contactRepository, friendRequestRepository, messageRepository, tox),
                friendRequestRepository,
                notificationHelper,
                tox,
                toxStarter,
                settings,
                vpnPolicy,
                FakeOpenVpnController(),
                groupManager,
                groupRepository,
                groupMessageRepository,
                UserManager(scope, userRepository, tox),
            )
        }
    }

    @AfterTest
    fun tearDown() {
        observers.forEach { (data, observer) -> data.removeObserver(observer) }
        graph.close(vm.viewModelScope.coroutineContext.job)
    }

    /** The latest value of [data], which only updates while observed, as on the screen. */
    private fun <T> watch(data: LiveData<T>): () -> T? {
        val observer = Observer<Any?> {}
        data.observeForever(observer)
        observers += data to observer
        return { data.value }
    }

    private fun receive(key: String, text: String, type: MessageType = MessageType.Normal): Long {
        graph.messageRepository.add(Message(key, text, Sender.Received, type, 0, 1L))
        return runBlocking { graph.messageRepository.get(key).first() }.maxOf { it.id }
    }

    @Test
    fun `a chat shows its last message and counts what came after it was read last`() {
        val chats = watch(vm.chats)
        fun row(key: String = ADA): ChatRow? = chats()?.find { it.publicKey == key }

        // The last messages and the unread counts are two queries that are each read again on a change: what is
        // waited for is the row once both have come.
        receive(ADA, "hi")
        receive(ADA, "anyone there?")
        val latest = ChatLine.Message(own = false, kind = PreviewKind.Text, text = "anyone there?")
        awaitUntil("two unread and the last message") { row()?.unread == 2 && row()?.line == latest }
        assertEquals(0, row(BOB)?.unread)

        // The chat on the screen is read, and so is what arrives while it is.
        graph.chatManager.activeChat = ADA
        awaitUntil("the chat to be read") { row()?.unread == 0 }
        graph.chatManager.activeChat = ""

        graph.messageRepository.add(Message(ADA, "on my way", Sender.Sent, MessageType.Normal, 0, 2L))
        awaitUntil("the own message as the preview") { (row()?.line as? ChatLine.Message)?.own == true }
        assertEquals(0, row()?.unread)

        // A file is described by its name; deleting it lowers the count again.
        val file = receive(ADA, "holiday.png", MessageType.FileTransfer)
        val holiday = ChatLine.Message(own = false, kind = PreviewKind.File, text = "holiday.png")
        awaitUntil("the file as preview") { row()?.unread == 1 && row()?.line == holiday }
        graph.messageRepository.deleteMessage(file)
        awaitUntil("the count to drop") { row()?.unread == 0 && (row()?.line as? ChatLine.Message)?.own == true }
    }

    @Test
    fun `the export note shows while only this device opens the profile, until put away`() {
        val reminder = watch(vm.exportReminder)
        assertEquals(false, reminder())

        // A new profile without a password is protected by this device from its first write.
        graph.startTox()
        awaitUntil("the note") { reminder() == true }

        vm.dismissExportReminder()
        awaitUntil("the note to go") { reminder() == false }
        assertTrue(graph.settings.profileExportReminded)
    }

    @Test
    fun `a profile with a password needs no export note`() {
        val reminder = watch(vm.exportReminder)
        graph.startTox()
        awaitUntil("the note") { reminder() == true }
        assertEquals(Tox.PasswordChange.Done, runBlocking { graph.tox.changePassword("secret").await() })
        awaitUntil("the note to go") { reminder() == false }
        assertFalse(graph.settings.profileExportReminded)
    }

    @Test
    fun `the quick actions reach the database for contacts and groups`() {
        val chats = watch(vm.chats)
        val groups = watch(vm.groups)
        fun row(): ChatRow? = chats()?.find { it.publicKey == BOB }
        fun group(): GroupRow? = groups()?.singleOrNull()

        receive(BOB, "ping")
        awaitUntil("an unread message") { row()?.unread == 1 }
        vm.pinContact(PublicKey(BOB), true)
        vm.muteContact(PublicKey(BOB), true)
        vm.markContactRead(PublicKey(BOB))
        awaitUntil("pinned, muted and read") { row()?.let { it.pinned && it.muted && it.unread == 0 } == true }
        vm.pinContact(PublicKey(BOB), false)
        vm.muteContact(PublicKey(BOB), false)
        awaitUntil("neither pinned nor muted") { row()?.let { !it.pinned && !it.muted } == true }

        graph.groupRepository.put(GroupChat(CHAT_ID, name = "Birds"))
        graph.groupMessageRepository.add(
            GroupMessage(CHAT_ID, Sender.Received, "AB".repeat(32), "Ada", false, MessageType.Normal, "tweet", 1, 1L),
        )
        awaitUntil("the group with an unread message") { group()?.unread == 1 }
        vm.pinGroup(CHAT_ID, true)
        vm.muteGroup(CHAT_ID, true)
        vm.markGroupRead(CHAT_ID)
        awaitUntil("the group pinned, muted and read") {
            group()?.let { it.pinned && it.muted && it.unread == 0 } == true
        }
        // A pinned chat stands on top.
        assertEquals("g:$CHAT_ID", homeEntries(chats().orEmpty(), groups().orEmpty()).first().key)
    }

    @Test
    fun `messages and files of a muted contact are not notified, those in the open chat are read at once`() {
        shadowOf(graph.context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val manager = checkNotNull(graph.context.getSystemService<NotificationManager>())
        graph.startTox()
        val listener = ToxEventListener()
        graph.eventListenerCallbacks.setUp(listener)
        fun unread(key: String) = runBlocking { graph.messageRepository.getUnread().first() }
            .find { it.publicKey == key }?.unread ?: 0

        graph.contactRepository.setMuted(ADA, true)
        listener.friendMessageHandler(ADA, ToxMessageType.NORMAL, "psst")
        listener.fileRecvHandler(ADA, 0, FileKind.Data.ordinal, 10L, "secret.txt")
        listener.friendMessageHandler(BOB, ToxMessageType.NORMAL, "hello")
        awaitUntil("Bob's notification") { manager.activeNotifications.size == 1 }
        // Muted means silent, not unread: Ada's message and file still count.
        assertEquals(2, unread(ADA))
        assertEquals(1, unread(BOB))
        // Give a notification for Ada the time to show up if one were on its way.
        Thread.sleep(200)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(listOf(BOB.hashCode()), manager.activeNotifications.map { it.id })

        graph.chatManager.activeChat = BOB
        awaitUntil("Bob's chat to be read") { unread(BOB) == 0 }
        listener.friendMessageHandler(BOB, ToxMessageType.NORMAL, "you there?")
        assertEquals(0, unread(BOB))
        graph.chatManager.activeChat = ""
    }
}

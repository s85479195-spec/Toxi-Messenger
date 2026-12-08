// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.graphics.Bitmap
import androidx.compose.foundation.text.input.clearText
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.ensurePicasso
import im.toxi.app.wake.WakeDecision
import im.toxi.app.wake.WakeSkipped
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.CallState
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val PUSH_URL = "https://push.example/up/ROBIN"
private const val OTHER = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

/**
 * The view model of the chat over the real managers and a database in memory: what the screen asks for
 * has to arrive in the database, whatever state the rows are in.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatViewModelTest {
    private lateinit var graph: TestGraph
    private lateinit var vm: ChatViewModel
    private lateinit var shown: ShownChat
    private var now = 1_000_000L
    private val wakeCalls get() = graph.wakeTransport.calls

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.friendWaker.clock = { now }
        graph.db.contactDao().save(Contact(PK, name = "Robin"))
        vm = graph.chatViewModel()
        vm.setActiveChat(PublicKey(PK))
        // The rows are only read while the screen collects them.
        shown = ShownChat(vm)
    }

    @AfterTest
    fun tearDown() {
        shown.close()
        // The history and the transfers are read by flows that live in the view model's scope.
        graph.close(vm.viewModelScope.coroutineContext.job)
    }

    private fun messages() = runBlocking { graph.db.messageDao().load(PK).first() }
    private fun transfers() = runBlocking { graph.db.fileTransferDao().load(PK).first() }
    private fun storedDraft() = checkNotNull(runBlocking { graph.db.contactDao().load(PK).first() }).draftMessage

    private fun transferMessage(transferId: Int) =
        graph.db.messageDao().save(Message(PK, "holiday.png", Sender.Received, MessageType.FileTransfer, transferId, 1))

    private fun transferRow(): TransferItem {
        awaitUntil("the transfer row") { shown.items().any { it is TransferItem } }
        return shown.items().filterIsInstance<TransferItem>().single()
    }

    @Test
    fun `a transfer row whose record is gone can be deleted`() {
        transferMessage(transferId = 4711)
        val row = transferRow()
        assertEquals(TransferState.Missing, row.state)

        vm.delete(row.key)

        awaitUntil("the message to be deleted or the delete to fail") {
            messages().isEmpty() || graph.failures.isNotEmpty()
        }
        assertEquals(emptyList(), graph.failures.toList())
        assertEquals(emptyList(), messages())
        awaitUntil("the row to leave the list") { shown.items().isEmpty() }
    }

    @Test
    fun `deleting a transfer row deletes its record and the received file`() {
        val received = File(graph.context.filesDir, "holiday.png").apply { writeText("not really a picture") }
        val id = graph.db.fileTransferDao().save(
            FileTransfer(PK, 0, FileKind.Data.ordinal, received.length(), "holiday.png", outgoing = false).apply {
                progress = received.length()
                destination = received.toUri().toString()
            },
        ).toInt()
        transferMessage(id)
        awaitUntil("the row with its record") {
            shown.items().filterIsInstance<TransferItem>().singleOrNull()?.state == TransferState.Completed
        }

        vm.delete(transferRow().key)

        awaitUntil("message and record to be deleted") { messages().isEmpty() && transfers().isEmpty() }
        assertEquals(emptyList(), graph.failures.toList())
        assertTrue(!received.exists(), "the received file is deleted with its transfer")
    }

    private fun messagesOf(key: String) = runBlocking { graph.db.messageDao().load(key).first() }

    @Test
    fun `a forwarded text goes to the other contact as a new message of the user's`() {
        graph.db.contactDao().save(Contact(OTHER, name = "Bob"))
        val id = graph.db.messageDao().save(Message(PK, "See you at eight", Sender.Received, MessageType.Normal, 0, 1))

        vm.forward(id, ForwardTarget.Friend(OTHER, "Bob", Presence.Offline))

        awaitUntil("the forwarded message") { messagesOf(OTHER).isNotEmpty() || graph.failures.isNotEmpty() }
        assertEquals(emptyList(), graph.failures.toList())
        val forwarded = messagesOf(OTHER).single()
        assertEquals("See you at eight", forwarded.message)
        assertEquals(Sender.Sent, forwarded.sender)
        // Bob is offline: it waits on this device, as a message written to him would.
        assertEquals(0L, forwarded.timestamp)
        awaitUntil("the toast") { ShadowToast.getTextOfLatestToast() == "Forwarded to Bob" }
        assertEquals(listOf("See you at eight"), messages().map { it.message })
    }

    @Test
    fun `a message that is gone is not forwarded, and the user is told`() {
        graph.db.contactDao().save(Contact(OTHER, name = "Bob"))

        vm.forward(4711, ForwardTarget.Friend(OTHER, "Bob", Presence.Offline))

        awaitUntil("the toast") { ShadowToast.getTextOfLatestToast() == "Could not forward to Bob" }
        assertEquals(emptyList(), messagesOf(OTHER))
    }

    @Test
    fun `deleting a text message leaves the others`() {
        graph.db.messageDao().save(Message(PK, "one", Sender.Received, MessageType.Normal, 0, 1))
        graph.db.messageDao().save(Message(PK, "two", Sender.Received, MessageType.Normal, 0, 2))
        awaitUntil("both rows") { shown.items().count { it is TextItem } == 2 }
        val first = shown.items().filterIsInstance<TextItem>().first { it.text == "one" }

        vm.delete(first.key)

        awaitUntil("one message to be deleted") { messages().size == 1 }
        assertEquals("two", messages().single().message)
        assertEquals(emptyList(), graph.failures.toList())
    }

    @Test
    fun `the stored draft is restored into the empty field and cleared`() {
        graph.db.contactDao().setDraftMessage(PK, "abc")

        vm.restoreDraft(Contact(PK, draftMessage = "abc"))

        assertEquals("abc", vm.input.text.toString())
        awaitUntil("the stored draft to be cleared") { storedDraft().isEmpty() }
    }

    @Test
    fun `an erased draft does not come back with the next change of the contact`() {
        vm.restoreDraft(Contact(PK))
        vm.input.edit { append("abc") }

        // Leaving the app stores what is in the field; coming back keeps the field.
        vm.setDraft(vm.input.text.toString())
        awaitUntil("the draft to be stored") { storedDraft() == "abc" }

        vm.input.clearText()
        // The friend starts typing: the contact is delivered again, with the draft that is still stored.
        vm.restoreDraft(Contact(PK, typing = true, draftMessage = "abc"))

        assertEquals("", vm.input.text.toString())
    }

    @Test
    fun `text typed before the contact arrives is kept and the stored draft is dropped`() {
        graph.db.contactDao().setDraftMessage(PK, "old")
        vm.input.edit { append("new") }

        vm.restoreDraft(Contact(PK, draftMessage = "old"))

        assertEquals("new", vm.input.text.toString())
        awaitUntil("the stored draft to be cleared") { storedDraft().isEmpty() }
    }

    @Test
    fun `a preview is decoded once per width and forgotten when the file is sent again`() {
        ensurePicasso(graph.context)
        val picture = File(graph.context.filesDir, "picture.png")
        picture.outputStream().use {
            Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        val location = picture.toUri().toString()
        assertNull(vm.cachedPreview(location, 400))

        val first = assertNotNull(runBlocking { vm.preview(location, 400) })
        assertEquals(40 to 20, first.width to first.height)
        assertSame(first, vm.cachedPreview(location, 400))
        assertSame(first, runBlocking { vm.preview(location, 400) })
        assertNull(vm.cachedPreview(location, 200))

        assertNull(runBlocking { vm.preview(File(graph.context.filesDir, "missing.png").toUri().toString(), 400) })

        // Sending a file means its content may be new.
        vm.createFt(picture.toUri())
        awaitUntil("the cached preview to be dropped") { vm.cachedPreview(location, 400) == null }
    }

    // --- Waking an offline contact ---

    private fun agreeToPushUrl() {
        graph.contactRepository.offerPushUrl(PK, PUSH_URL)
        check(graph.contactRepository.approvePushUrl(PK, PUSH_URL))
    }

    private fun awaitCallState(expected: CallAvailability) =
        awaitUntil("the call button to be $expected") { vm.callState.value == expected }

    @Test
    fun `the call button wakes an offline contact only with an agreed push URL`() {
        vm.callState.observeForever {}
        awaitCallState(CallAvailability.Unavailable)

        agreeToPushUrl()
        awaitCallState(CallAvailability.Wake)

        graph.contactRepository.setConnectionStatus(PK, ConnectionStatus.UDP)
        awaitCallState(CallAvailability.Available)
        graph.contactRepository.setConnectionStatus(PK, ConnectionStatus.None)
        awaitCallState(CallAvailability.Wake)

        graph.contactRepository.removeApprovedPushUrl(PK, PUSH_URL)
        awaitCallState(CallAvailability.Unavailable)
        // An offer the user has not agreed to does not make the button wake anyone.
        graph.contactRepository.offerPushUrl(PK, "https://push.example/up/ROBIN-NEW")
        graph.contactRepository.setConnectionStatus(PK, ConnectionStatus.TCP)
        awaitCallState(CallAvailability.Available)
        graph.contactRepository.setConnectionStatus(PK, ConnectionStatus.None)
        awaitCallState(CallAvailability.Unavailable)
        assertEquals(emptyList(), wakeCalls)
    }

    @Test
    fun `the wake button calls the push URL and starts no call`() {
        agreeToPushUrl()

        assertIs<WakeDecision.Send>(runBlocking { vm.wakeForCall() })
        awaitUntil("the call to the push URL") { wakeCalls.isNotEmpty() }
        assertEquals(PUSH_URL, wakeCalls.single().first.toString())
        assertEquals(CallState.NotInCall, graph.callManager.inCall.value)

        assertEquals(WakeSkipped.RecentlyWoken, runBlocking { vm.wakeForCall() })
        assertEquals(1, wakeCalls.size)
    }

    @Test
    fun `a message to an offline contact with an agreed push URL wakes it, also when it is queued`() {
        vm.send("hello", MessageType.Normal)
        awaitUntil("the first message to be queued") { messages().size == 1 }
        assertEquals(emptyList(), wakeCalls, "nothing is called without the user's agreement")

        agreeToPushUrl()
        vm.send("are you there?", MessageType.Normal)
        awaitUntil("the call to the push URL") { wakeCalls.isNotEmpty() }
        assertEquals(PUSH_URL, wakeCalls.single().first.toString())
        awaitUntil("the second message to be queued") { messages().size == 2 }
    }

    @Test
    fun `search finds the texts of this chat whatever the case and accents, newest first, and steps through them`() {
        val dao = graph.db.messageDao()
        val older = dao.save(Message(PK, "Café at eight?", Sender.Received, MessageType.Normal, 0, 1))
        dao.save(Message(PK, "cafe.png", Sender.Received, MessageType.FileTransfer, 4711, 2))
        dao.save(Message(PK, "Something else", Sender.Sent, MessageType.Normal, 0, 3))
        val newer = dao.save(Message(PK, "> Café at eight?\nYES, the CAFE", Sender.Sent, MessageType.Normal, 0, 4))
        dao.save(Message(OTHER, "cafe", Sender.Received, MessageType.Normal, 0, 5))

        vm.search("")
        assertEquals(ChatSearch("", hits = emptyList()), vm.search.value)

        vm.search("cafe")
        assertEquals(ChatSearch("cafe"), vm.search.value, "looking")
        awaitUntil("the hits") { vm.search.value?.position != null }
        // File names are not searched; the newest hit is at the end of the list.
        assertEquals(ChatSearch("cafe", hits = listOf(newer, older), position = 0), vm.search.value)

        vm.moveSearch(1)
        awaitUntil("the place of the older hit") { vm.search.value?.position != null }
        assertEquals(ChatSearch("cafe", listOf(newer, older), current = 1, position = 3), vm.search.value)
        vm.moveSearch(1)
        assertEquals(1, vm.search.value?.current, "there is nothing older")

        vm.search("tea")
        awaitUntil("the search to end") { vm.search.value?.hits != null }
        assertEquals(ChatSearch("tea", hits = emptyList()), vm.search.value)

        vm.search(null)
        assertNull(vm.search.value)
    }
}

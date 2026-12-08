// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.enums.ToxConnection
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.CustomPacketError
import im.toxi.domain.tox.ToxEventListener
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLog

private const val ALICE = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "A1B2C3D4E5F60718293A4B5C6D7E8F90A1B2C3D4E5F60718293A4B5C6D7E8F90"
private const val CAROL = "0F1E2D3C4B5A69788796A5B4C3D2E1F00F1E2D3C4B5A69788796A5B4C3D2E1F0"
private const val CAROL_NUMBER = 2
private const val URL = "https://push.example/up/SECRET-TOKEN"

/**
 * Giving contacts this device's push address (packet 181) and taking it back, on real toxcore with the
 * packets written down instead of sent ([im.toxi.app.ui.RecordingTox]), through the callbacks the app installs.
 */
@RunWith(AndroidJUnit4::class)
// The JVM loads libtox4j-c into one class loader only, and Robolectric gives each graphics mode its own:
// like every other test on real toxcore, this one runs in the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushAddressSharerTest {
    private lateinit var graph: TestGraph
    private val store get() = graph.wakeUpStore
    private val sharer get() = graph.pushAddressSharer
    private val listener = ToxEventListener()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.contactRepository.add(Contact(ALICE, name = "Alice", connectionStatus = ConnectionStatus.UDP))
        graph.contactRepository.add(Contact(BOB, name = "Bob", connectionStatus = ConnectionStatus.TCP))
        graph.contactRepository.add(Contact(CAROL, name = "Carol"))
        graph.startToxAndAwaitContactsOffline(ALICE, BOB)
        graph.contactRepository.setConnectionStatus(ALICE, ConnectionStatus.UDP)
        graph.contactRepository.setConnectionStatus(BOB, ConnectionStatus.TCP)
        graph.tox.recording = true
        listener.contactMapping = listOf(PublicKey(CAROL) to CAROL_NUMBER)
        graph.eventListenerCallbacks.setUp(listener)
        ShadowLog.clear()
    }

    @AfterTest
    fun tearDown() = graph.close()

    private fun packetsTo(pk: String) = graph.tox.packets.filter { it.first.string() == pk }.map { it.second.toList() }
    private fun address(url: String) = (byteArrayOf(181.toByte()) + url.toByteArray(Charsets.UTF_8)).toList()
    private val withdrawal = listOf(181.toByte())

    private fun turnOn() {
        store.reachability = Reachability.UnifiedPush
        store.endpoint = URL
    }

    private fun carolComesOnline() = listener.friendConnectionStatus(
        ToxFriendNumber(CAROL_NUMBER),
        ToxConnection.UDP,
        Unit,
    )

    @Test
    fun `every contact who is online gets the address and is remembered as having it`() {
        turnOn()
        sharer.shareWithOnlineFriends()
        awaitUntil("both online contacts to have the address") { store.holders == setOf(ALICE, BOB) }

        assertEquals(listOf(address(URL)), packetsTo(ALICE))
        assertEquals(listOf(address(URL)), packetsTo(BOB))
        assertEquals(emptyList(), packetsTo(CAROL))
    }

    @Test
    fun `a contact gets the address each time it comes online`() {
        turnOn()
        carolComesOnline()
        awaitUntil("Carol to have the address") { packetsTo(CAROL).size == 1 }
        assertEquals(address(URL), packetsTo(CAROL).single())
        assertEquals(setOf(CAROL), store.holders)
        val carol = runBlocking { checkNotNull(graph.contactRepository.get(CAROL).first()) }
        assertEquals(ConnectionStatus.UDP, carol.connectionStatus)

        carolComesOnline()
        awaitUntil("Carol to have it again") { packetsTo(CAROL).size == 2 }
    }

    @Test
    fun `going offline sends nothing`() {
        turnOn()
        listener.friendConnectionStatus(ToxFriendNumber(CAROL_NUMBER), ToxConnection.NONE, Unit)
        carolComesOnline()
        awaitUntil("Carol to have the address") { packetsTo(CAROL).isNotEmpty() }
        // Only the second event sent something.
        assertEquals(1, packetsTo(CAROL).size)
    }

    @Test
    fun `once the address is taken back, each holder is told when it is next online, then forgotten`() {
        store.addHolder(ALICE)
        store.addHolder(CAROL)
        // Wake-up is off again.
        sharer.shareWithOnlineFriends()
        awaitUntil("Alice to be told") { store.holders == setOf(CAROL) }
        assertEquals(listOf(withdrawal), packetsTo(ALICE))
        // Bob never had it.
        assertEquals(emptyList(), packetsTo(BOB))
        assertEquals(emptyList(), packetsTo(CAROL))

        carolComesOnline()
        awaitUntil("Carol to be told") { store.holders.isEmpty() }
        assertEquals(listOf(withdrawal), packetsTo(CAROL))

        // Told once is enough.
        assertNull(sharer.shareWith(CAROL))
        assertEquals(1, packetsTo(CAROL).size)
    }

    @Test
    fun `a contact the packet did not reach does not count as having the address`() {
        turnOn()
        graph.tox.packetResult = CustomPacketError.FriendNotConnected
        assertEquals(CustomPacketError.FriendNotConnected, sharer.shareWith(ALICE))
        assertEquals(emptySet(), store.holders)

        // Nor as told to forget it.
        store.reachability = Reachability.AlwaysOnline
        store.addHolder(ALICE)
        assertEquals(CustomPacketError.FriendNotConnected, sharer.shareWith(ALICE))
        assertEquals(setOf(ALICE), store.holders)

        // A contact who is no friend any more has no one left to tell.
        graph.tox.packetResult = CustomPacketError.FriendNotFound
        assertEquals(CustomPacketError.FriendNotFound, sharer.shareWith(ALICE))
        assertEquals(emptySet(), store.holders)
    }

    @Test
    fun `an address that is not https is never given`() {
        store.reachability = Reachability.UnifiedPush
        store.endpoint = "http://push.example/up/SECRET-TOKEN"
        assertNull(sharer.shareWith(ALICE))
        store.addHolder(ALICE)
        assertEquals(CustomPacketError.Success, sharer.shareWith(ALICE))
        assertEquals(listOf(withdrawal), packetsTo(ALICE))
    }

    @Test
    fun `the address is not written to the log`() {
        turnOn()
        sharer.shareWith(ALICE)
        val logged = ShadowLog.getLogs().joinToString("\n") { it.msg }
        assertTrue("Push address to ${ALICE.take(8)}: Send -> Success" in logged, logged)
        assertTrue("SECRET" !in logged && "push.example" !in logged, logged)
    }

    @Test
    fun `nothing is sent while Tox is not running`() {
        turnOn()
        runBlocking { graph.tox.stop().join() }
        assertNull(sharer.shareWith(ALICE))
        assertEquals(emptyList(), graph.tox.packets.toList())
    }
}

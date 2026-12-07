// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.data.ToxFriendNumber
import im.toxi.app.ui.TestGraph
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.wake.PUSH_URL_PACKET_ID
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLog

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val FRIEND = 3
private const val URL = "https://push.example/up/SECRET-TOKEN"

/**
 * A lossless packet of a friend, as toxcore hands it to Toxi's event listener, through the callbacks the
 * app installs, into the contact's row.
 */
@RunWith(AndroidJUnit4::class)
class PushUrlReceiveTest {
    private lateinit var graph: TestGraph
    private val listener = ToxEventListener()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.contactRepository.add(Contact(PK, name = "Grace"))
        listener.contactMapping = listOf(PublicKey(PK) to FRIEND)
        graph.eventListenerCallbacks.setUp(listener)
        ShadowLog.clear()
    }

    @AfterTest
    fun tearDown() = graph.close()

    private fun receive(vararg data: Byte) = listener.friendLosslessPacket(ToxFriendNumber(FRIEND), data, Unit)
    private fun receive(url: String) =
        receive(PUSH_URL_PACKET_ID.toByte(), *url.toByteArray(Charsets.UTF_8))

    private fun urls() = runBlocking { checkNotNull(graph.contactRepository.get(PK).first()) }
        .let { it.pushUrlOffered to it.pushUrlApproved }

    @Test
    fun `a push URL from a friend is stored as an offer, not agreed to`() {
        receive(URL)
        assertEquals(URL to null, urls())
    }

    @Test
    fun `an empty packet withdraws the URL, also one that was agreed to`() {
        receive(URL)
        graph.contactRepository.approvePushUrl(PK, URL)
        assertEquals(null to URL, urls())
        receive(PUSH_URL_PACKET_ID.toByte())
        assertEquals(null to null, urls())
    }

    @Test
    fun `a bad URL changes nothing and is not written to the log`() {
        receive(URL)
        graph.contactRepository.approvePushUrl(PK, URL)
        for (bad in listOf("http://push.example/up/SECRET-TOKEN", "https://user@push.example/SECRET-TOKEN")) {
            receive(bad)
        }
        receive(PUSH_URL_PACKET_ID.toByte(), 'h'.code.toByte(), 0xC3.toByte(), 0x28)
        receive(PUSH_URL_PACKET_ID.toByte(), *ByteArray(1001) { 'a'.code.toByte() })
        assertEquals(null to URL, urls())
        val logged = ShadowLog.getLogs().joinToString("\n") { it.msg }
        assertTrue("NotHttps" in logged && "UserInfo" in logged && "NotUtf8" in logged && "TooLong" in logged, logged)
        assertTrue("SECRET" !in logged && "push.example" !in logged, logged)
    }

    @Test
    fun `other packet ids are ignored`() {
        receive(160.toByte(), *URL.toByteArray())
        receive(182.toByte(), *URL.toByteArray())
        assertEquals(null to null, urls())
    }

    @Test
    fun `an accepted URL is never logged`() {
        receive(URL)
        assertTrue(ShadowLog.getLogs().none { "SECRET" in it.msg || "push.example" in it.msg })
    }
}

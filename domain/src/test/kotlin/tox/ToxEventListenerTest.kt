// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import im.tox.tox4j.av.enums.ToxavFriendCallState
import im.tox.tox4j.core.enums.ToxMessageType
import java.util.EnumSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import ltd.evilcorp.core.vo.PublicKey

private val ALICE = PublicKey("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39")
private val BOB = PublicKey("10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E")

class FriendKeyMappingTest {
    @Test
    fun `known friend numbers resolve to their public key`() {
        val mapping = FriendKeyMapping().apply { update(listOf(ALICE to 0, BOB to 7)) }
        assertEquals(ALICE.string(), mapping.keyFor(0))
        assertEquals(BOB.string(), mapping.keyFor(7))
    }

    @Test
    fun `unknown friend numbers resolve to null`() {
        val mapping = FriendKeyMapping().apply { update(listOf(ALICE to 0)) }
        assertNull(mapping.keyFor(1))
        assertNull(FriendKeyMapping().keyFor(0))
    }

    @Test
    fun `updating replaces the previous mapping`() {
        val mapping = FriendKeyMapping().apply { update(listOf(ALICE to 0)) }
        mapping.update(listOf(BOB to 0))
        assertEquals(BOB.string(), mapping.keyFor(0))
    }
}

class ToxEventListenerTest {
    @Test
    fun `events for known friends are dispatched with their public key`() {
        val names = mutableListOf<Pair<String, String>>()
        val listener = ToxEventListener().apply {
            contactMapping = listOf(ALICE to 3)
            friendNameHandler = { pk, name -> names.add(pk to name) }
            unknownFriendHandler = { error("unexpected unknown friend $it") }
        }

        listener.friendName(3, "Alice".toByteArray(), null)

        assertEquals(listOf(ALICE.string() to "Alice"), names)
    }

    @Test
    fun `events for unknown friends are dropped instead of crashing`() {
        val unknown = mutableListOf<Int>()
        var dispatched = false
        val listener = ToxEventListener().apply {
            contactMapping = listOf(ALICE to 3)
            friendMessageHandler = { _, _, _, _ -> dispatched = true }
            unknownFriendHandler = { unknown.add(it) }
        }

        listener.friendMessage(42, ToxMessageType.NORMAL, 0, "hi".toByteArray(), null)

        assertEquals(listOf(42), unknown)
        assertEquals(false, dispatched)
    }

    @Test
    fun `friend requests do not need a friend number mapping`() {
        val requests = mutableListOf<String>()
        val listener = ToxEventListener().apply {
            friendRequestHandler = { pk, _, message -> requests.add("$pk:$message") }
            unknownFriendHandler = { error("unexpected unknown friend $it") }
        }

        listener.friendRequest(ALICE.bytes(), 0, "hello".toByteArray(), null)

        assertEquals(listOf("${ALICE.string()}:hello"), requests)
    }
}

class ToxAvEventListenerTest {
    @Test
    fun `av events for unknown friends are dropped instead of crashing`() {
        val unknown = mutableListOf<Int>()
        val listener = ToxAvEventListener().apply {
            contactMapping = listOf(BOB to 1)
            callStateHandler = { _, _ -> error("must not dispatch") }
            unknownFriendHandler = { unknown.add(it) }
        }

        listener.callState(9, EnumSet.of(ToxavFriendCallState.FINISHED), null)

        assertEquals(listOf(9), unknown)
    }

    @Test
    fun `av events for known friends are dispatched`() {
        val calls = mutableListOf<String>()
        val listener = ToxAvEventListener().apply {
            contactMapping = listOf(BOB to 1)
            callHandler = { pk, audio, video -> calls.add("$pk:$audio:$video") }
        }

        listener.call(1, true, false, null)

        assertEquals(listOf("${BOB.string()}:true:false"), calls)
    }
}

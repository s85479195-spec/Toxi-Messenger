// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.vo

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val HEX = "0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF0123456789ABCDEF"

class ChatIdTest {
    @Test
    fun `bytes and upper-case hex convert both ways`() {
        val bytes = ByteArray(ChatId.SIZE) { it.toByte() }
        val chatId = ChatId.fromBytes(bytes)
        assertEquals("000102030405060708090A0B0C0D0E0F101112131415161718191A1B1C1D1E1F", chatId.string())
        assertContentEquals(bytes, chatId.bytes())
        assertEquals("00010203", chatId.fingerprint())
    }

    @Test
    fun `a chat ID as people pass it around is read in either case, without surrounding spaces`() {
        assertEquals(ChatId(HEX), ChatId.parse(HEX))
        assertEquals(ChatId(HEX), ChatId.parse(HEX.lowercase()))
        assertEquals(ChatId(HEX), ChatId.parse("  $HEX\n"))
    }

    @Test
    fun `anything else is not a chat ID`() {
        assertNull(ChatId.parse(""))
        assertNull(ChatId.parse(HEX.dropLast(1)))
        assertNull(ChatId.parse(HEX + "0"))
        assertNull(ChatId.parse(HEX.replaceFirst('0', 'G')))
        assertNull(ChatId.parse(HEX.substring(0, 32) + " " + HEX.substring(33)))
        // A Tox ID (76 digits) is not a chat ID.
        assertNull(ChatId.parse(HEX + "0123456789AB"))
    }
}

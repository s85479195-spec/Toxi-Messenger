// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.SecureRandom
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals

class DatabaseKeyTest {
    @Test
    fun `a generated key has 32 bytes and differs from the next one`() {
        val random = SecureRandom()
        val first = DatabaseKey.generate(random).copyBytes()
        val second = DatabaseKey.generate(random).copyBytes()
        assertEquals(32, first.size)
        assertFalse(first.contentEquals(second))
        assertFalse(first.all { it == 0.toByte() })
    }

    @Test
    fun `the key spec is SQLCipher's raw key form`() {
        val raw = ByteArray(32) { (it * 8 + 1).toByte() }
        val spec = DatabaseKey.of(raw).toKeySpec().toString(Charsets.US_ASCII)
        assertEquals(67, spec.length)
        assertEquals("x'" + raw.joinToString("") { "%02x".format(it) } + "'", spec)
    }

    @Test
    fun `the key is a copy of the bytes it was made from`() {
        val raw = ByteArray(32) { 7 }
        val key = DatabaseKey.of(raw)
        raw.fill(0)
        assertContentEquals(ByteArray(32) { 7 }, key.copyBytes())
    }

    @Test
    fun `a destroyed key cannot be used`() {
        val key = DatabaseKey.of(ByteArray(32) { 7 })
        key.destroy()
        assertFailsWith<IllegalStateException> { key.copyBytes() }
        assertFailsWith<IllegalStateException> { key.toKeySpec() }
    }

    @Test
    fun `a key of another length is refused`() {
        assertFailsWith<IllegalArgumentException> { DatabaseKey.of(ByteArray(16)) }
    }

    @Test
    fun `the text form of a key says nothing about it`() {
        val raw = ByteArray(32) { 0x41 }
        val key = DatabaseKey.of(raw)
        assertEquals("DatabaseKey(redacted)", key.toString())
        assertNotEquals(key.toString(), DatabaseKey.of(raw).toKeySpec().toString(Charsets.US_ASCII))
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MessageSplitTest {
    @Test
    fun `a message that fits stays whole, an empty one too`() {
        assertEquals(listOf("Hallo"), "Hallo".splitUtf8(1372))
        assertEquals(listOf(""), "".splitUtf8(1372))
    }

    @Test
    fun `parts stay below the limit in UTF-8 bytes and no character is cut apart`() {
        // Two bytes each in UTF-8, so an odd limit cannot be filled exactly.
        val message = "ä".repeat(1000)
        val parts = message.splitUtf8(1372)

        assertEquals(message, parts.joinToString(""))
        assertTrue(parts.size > 1)
        assertTrue(parts.all { it.toByteArray().size < 1372 })
        assertTrue(parts.all { part -> part.all { it == 'ä' } })
    }

    @Test
    fun `characters outside the basic plane are not split between parts`() {
        val message = "🙂".repeat(700)
        val parts = message.splitUtf8(1372)

        assertEquals(message, parts.joinToString(""))
        assertTrue(parts.all { it.toByteArray().size < 1372 && it.codePoints().allMatch { cp -> cp == 0x1F642 } })
    }
}

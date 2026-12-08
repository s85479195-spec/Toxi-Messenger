// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.compose.ui.text.AnnotatedString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSearchTest {
    private fun find(source: String, query: String) = fold(source).find(fold(query))

    @Test
    fun `case and accents do not matter`() {
        assertEquals("uber apfel", foldText("Über Äpfel"))
        assertEquals("cafe", foldText("CAFÉ"))
        assertTrue(fold("UBER") in fold("Über Äpfel"))
        assertTrue(foldText("Crème brûlée").contains(foldText("creme BRULEE")))
        // Nothing is not found anywhere.
        assertFalse(fold("") in fold("Hallo"))
    }

    @Test
    fun `lower-case ASCII is compared as it is`() {
        val text = "nothing to fold here"
        assertSame(text, foldText(text))
    }

    @Test
    fun `hits are found where they are in the original text`() {
        assertEquals(listOf(0 until 3), find("Äpfel", "apf"))
        // A letter written with a separate accent mark is one letter: the mark goes with it.
        assertEquals(listOf(0 until 3), find("Äpfel", "äp"))
        // Characters that take two places count as what they are.
        assertEquals(listOf(3 until 8), find("😀 Hallo", "HALLO"))
        assertEquals(listOf(0 until 2, 2 until 4), find("aaaaa", "aa"))
        assertEquals(emptyList<IntRange>(), find("Hallo", ""))
        assertEquals(emptyList<IntRange>(), find("Hallo", "xyz"))
    }

    @Test
    fun `the hits are marked in the text, those of the current hit differently`() {
        val text = AnnotatedString("Café, then CAFE again")
        val marked = text.marked(fold("cafe"), current = false)
        assertEquals(listOf(0 until 4, 11 until 15), marked.spanStyles.map { it.start until it.end })
        val current = text.marked(fold("cafe"), current = true)
        assertEquals(listOf(0 until 4, 11 until 15), current.spanStyles.map { it.start until it.end })
        assertNotEquals(marked.spanStyles.first().item.background, current.spanStyles.first().item.background)
        assertSame(text, text.marked(fold("tea"), current = false))
    }

    @Test
    fun `the current hit is the one at its index`() {
        val search = ChatSearch("hi", hits = listOf(9L, 5L, 2L), current = 1)
        assertEquals(5L, search.currentId)
        assertEquals(null, ChatSearch("hi").currentId)
        assertEquals(null, ChatSearch("hi", hits = emptyList()).currentId)
    }
}

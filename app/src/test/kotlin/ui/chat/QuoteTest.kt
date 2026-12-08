// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuoteTest {
    @Test
    fun `a message that starts with quote lines and goes on is a quote and an answer`() {
        assertEquals(Quoted("Are you there?", "Yes"), splitQuote("> Are you there?\nYes"))
        assertEquals(
            Quoted("one\n\ntwo", "Both, thanks"),
            splitQuote("> one\n>\n> two\n\nBoth, thanks\n"),
        )
    }

    @Test
    fun `quote lines alone, a face and a quote further down are no quote`() {
        assertNull(splitQuote("> only a quote"))
        assertNull(splitQuote("> one\n> two\n\n"))
        assertNull(splitQuote(">.< oh no\nreally"))
        assertNull(splitQuote(">no space\nanswer"))
        assertNull(splitQuote("answer\n> quote below"))
        assertNull(splitQuote(">\nanswer"))
        assertNull(splitQuote(""))
    }

    @Test
    fun `a reply quotes each line and leaves room for the answer`() {
        assertEquals("> Are you there?\n\n", replyQuote("Are you there?"))
        assertEquals("> one\n> two\n\n", replyQuote("one\n\n  two  \n"))
    }

    @Test
    fun `a reply to a reply quotes only its answer`() {
        assertEquals("> Yes\n\n", replyQuote("> Are you there?\nYes"))
    }

    @Test
    fun `a long message is quoted in part, and says so`() {
        assertEquals(
            "> 1\n> 2\n> 3\n> 4…\n\n",
            replyQuote((1..6).joinToString("\n")),
        )
        val long = "a".repeat(300)
        assertEquals("> ${"a".repeat(280)}…\n\n", replyQuote(long))
        // A character that takes two places is not cut in half.
        val quoted = replyQuote("a" + "😀".repeat(200)).removePrefix("> ").removeSuffix("…\n\n")
        assertEquals("a" + "😀".repeat(139), quoted)
    }

    @Test
    fun `replying again replaces the quote and keeps what was written`() {
        assertEquals("> new\n\nmy answer", withReply("> old\n\nmy answer", "> new\n\n"))
        assertEquals("> new\n\nmy answer", withReply("my answer", "> new\n\n"))
        assertEquals("> new\n\n", withReply("> old\n\n", "> new\n\n"))
        assertEquals("> new\n\n", withReply("", "> new\n\n"))
    }
}

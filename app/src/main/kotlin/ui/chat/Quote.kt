// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

/** A reply quotes at most this many lines of the message ... */
private const val MAX_QUOTE_LINES = 4

/** ... and at most this many characters of them. */
private const val MAX_QUOTE_CHARS = 280

private const val QUOTE_MARK = "> "

/** A message that starts with a quote: the quoted text, without its marks, and the answer below it. */
data class Quoted(val quote: String, val body: String)

/** A line of a quote: "> " and the text, or a lone ">" for an empty line of it. */
private fun isQuoteLine(line: String) = line.startsWith(QUOTE_MARK) || line.trimEnd() == ">"

/**
 * Splits [text] into the quote it starts with and the answer, if it is written that way: one or more lines
 * that start with "> ", then text that is not blank. A message of quote lines alone, or one that starts with
 * ">.<", is not a quote. This is a way of writing, not part of the Tox protocol: other clients show the same
 * text, marks and all.
 */
fun splitQuote(text: String): Quoted? {
    val lines = text.split('\n')
    val quoted = lines.indexOfFirst { !isQuoteLine(it) }
    if (quoted <= 0) return null
    val body = lines.drop(quoted).joinToString("\n").trim()
    val quote = lines.take(quoted).joinToString("\n") { it.removePrefix(">").removePrefix(" ") }.trim()
    if (body.isEmpty() || quote.isEmpty()) return null
    return Quoted(quote, body)
}

/**
 * The start of a reply to [text]: its lines with "> " in front, then an empty line for the answer. A quote
 * [text] starts with itself is left out, so a reply quotes the answer, not the whole thread. Long text is cut
 * to [MAX_QUOTE_LINES] lines and [MAX_QUOTE_CHARS] characters, with "…" where it was cut.
 */
fun replyQuote(text: String): String {
    val own = splitQuote(text)?.body ?: text
    val lines = own.lines().map { it.trim() }.filter { it.isNotEmpty() }
    if (lines.isEmpty()) return ""
    val kept = mutableListOf<String>()
    var room = MAX_QUOTE_CHARS
    for (line in lines) {
        if (kept.size == MAX_QUOTE_LINES || room == 0) break
        val part = line.cutTo(room)
        kept += part
        room -= part.length
        if (part.length < line.length) break
    }
    val cut = kept.size < lines.size || kept.last().length < lines[kept.lastIndex].length
    if (cut) kept[kept.lastIndex] = kept.last().trimEnd() + "…"
    return kept.joinToString("\n", postfix = "\n\n") { QUOTE_MARK + it }
}

/** [current], the text being written, with [quote] in front instead of a quote it already starts with. */
fun withReply(current: String, quote: String): String {
    val lines = current.split('\n')
    val quoted = lines.indexOfFirst { !isQuoteLine(it) }.let { if (it < 0) lines.size else it }
    val answer = lines.drop(quoted).joinToString("\n").trimStart('\n')
    return quote + answer
}

/** At most [length] characters, without splitting a character that takes two. */
private fun String.cutTo(length: Int): String {
    if (this.length <= length) return this
    val end = if (length > 0 && this[length - 1].isHighSurrogate()) length - 1 else length
    return substring(0, end)
}

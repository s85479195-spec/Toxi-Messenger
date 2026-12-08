// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import java.text.Normalizer
import java.util.Locale

private val CombiningMark = Regex("\\p{Mn}+")

/**
 * A search in the chat. [hits] are the ids of the messages that contain [query], newest first; null while
 * they are being looked for. [current] is the index of the hit shown, [position] where it is in the
 * conversation counted from the newest message (the list's index), null until known.
 */
@Immutable
data class ChatSearch(
    val query: String,
    val hits: List<Long>? = null,
    val current: Int = 0,
    val position: Int? = null,
) {
    val currentId: Long? get() = hits?.getOrNull(current)
}

/** The marks of a search on the messages shown: wherever [query] is, and more strongly in [currentId]. */
@Immutable
data class SearchMarks(val query: Folded, val currentId: Long?)

// Marker colours with dark text on them, the same in every theme; the current hit is the darker one.
internal val HitMark = SpanStyle(color = Color(0xFF1A1A1A), background = Color(0xFFFFE58A))
internal val CurrentHitMark = SpanStyle(color = Color(0xFF1A1A1A), background = Color(0xFFFFA726))

/** [text] with the places that contain [query] marked, as the current hit if [current]. */
internal fun AnnotatedString.marked(query: Folded, current: Boolean): AnnotatedString {
    val found = fold(text).find(query)
    if (found.isEmpty()) return this
    val style = if (current) CurrentHitMark else HitMark
    return AnnotatedString.Builder(this).apply { for (part in found) addStyle(style, part.first, part.last + 1) }
        .toAnnotatedString()
}

/**
 * [source] as search compares it: lower case, without accents and other combining marks ("Ä" and "a" are
 * the same), one code point at a time. [starts] and [ends] give for each character of [text] the part of
 * [source] it comes from.
 */
class Folded(val source: String, val text: String, private val starts: IntArray, private val ends: IntArray) {
    /** The parts of [source] that contain [query], as folded by [fold]; they do not overlap. */
    fun find(query: Folded): List<IntRange> {
        if (query.text.isEmpty()) return emptyList()
        val found = mutableListOf<IntRange>()
        var from = 0
        while (true) {
            val at = text.indexOf(query.text, from)
            if (at < 0) return found
            val last = at + query.text.length - 1
            found += starts[at] until ends[last]
            from = last + 1
        }
    }

    operator fun contains(query: Folded): Boolean = query.text.isNotEmpty() && query.text in text
}

/** [source] folded as [Folded] does, without keeping where each character came from: for comparing only. */
fun foldText(source: String): String {
    // Most text is ASCII: only lower-cased, and without a copy if it is lower case already.
    if (source.all { it < ASCII_END && !it.isUpperCase() }) return source
    val text = StringBuilder(source.length)
    var i = 0
    while (i < source.length) {
        val c = source[i]
        if (c < ASCII_END) {
            text.append(c.lowercaseChar())
            i++
        } else {
            val end = i + Character.charCount(source.codePointAt(i))
            text.append(foldNonAscii(source.substring(i, end)))
            i = end
        }
    }
    return text.toString()
}

/** See [Folded]. */
fun fold(source: String): Folded {
    val text = StringBuilder(source.length)
    var starts = IntArray(source.length)
    var ends = IntArray(source.length)
    var i = 0
    while (i < source.length) {
        val end = i + Character.charCount(source.codePointAt(i))
        val folded = if (source[i] < ASCII_END) source[i].lowercase() else foldNonAscii(source.substring(i, end))
        for (c in folded) {
            if (text.length == starts.size) {
                starts = starts.copyOf(starts.size * 2 + 1)
                ends = ends.copyOf(ends.size * 2 + 1)
            }
            starts[text.length] = i
            ends[text.length] = end
            text.append(c)
        }
        i = end
    }
    return Folded(source, text.toString(), starts.copyOf(text.length), ends.copyOf(text.length))
}

private const val ASCII_END = '\u0080'

/** One code point outside ASCII: its marks taken off, then lower-cased. */
private fun foldNonAscii(codePoint: String): String =
    CombiningMark.replace(Normalizer.normalize(codePoint, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

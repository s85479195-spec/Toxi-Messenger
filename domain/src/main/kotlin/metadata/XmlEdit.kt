// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** A start tag: where it stands in the text ([start] until [end]), its name without prefix and its attributes. */
internal class XmlTag(
    val start: Int,
    val end: Int,
    val name: String,
    val attributes: Map<String, String>,
    val selfClosing: Boolean,
)

private val BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
private val ENCODING = Regex("""^<\?xml[^>]*?encoding\s*=\s*["']([^"']*)["']""")
private val ENTITIES = mapOf("&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"", "&apos;" to "'")

/**
 * Just enough XML to take single elements out of the small part lists of
 * office files (`[Content_Types].xml`, `_rels/.rels`) and to read the root
 * of `meta.xml`, without a parser that might follow references out of the
 * file: the text is UTF-8, has no DOCTYPE and no CDATA, or it is [damaged].
 */
internal object XmlEdit {
    /** The text of an XML part. With [hadBom], [encode] writes the byte order mark back. */
    class Text(val text: String, val hadBom: Boolean)

    fun decode(bytes: ByteArray): Text {
        val bom = bytes.startsWith(BOM)
        val body = ByteBuffer.wrap(bytes, if (bom) BOM.size else 0, bytes.size - if (bom) BOM.size else 0)
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(body)
                .toString()
        } catch (_: CharacterCodingException) {
            damaged("XML part is not UTF-8")
        }
        val declared = ENCODING.find(text)?.groupValues?.get(1)
        if (declared != null && !declared.equals("UTF-8", ignoreCase = true)) damaged("XML part is not UTF-8")
        return Text(text, bom)
    }

    fun encode(text: String, bom: Boolean): ByteArray =
        (if (bom) BOM else ByteArray(0)) + text.toByteArray(Charsets.UTF_8)

    /** All start tags of [xml], in order. */
    fun tags(xml: String): List<XmlTag> {
        val tags = mutableListOf<XmlTag>()
        var i = xml.indexOf('<')
        while (i >= 0) {
            i = when {
                xml.startsWith("<!--", i) -> after(xml, "-->", i)
                xml.startsWith("<?", i) -> after(xml, "?>", i)
                xml.startsWith("<!", i) -> damaged("DOCTYPE or CDATA in XML part")
                xml.startsWith("</", i) -> after(xml, ">", i)
                else -> startTag(xml, i).also { tags += it }.end
            }
            i = xml.indexOf('<', i)
        }
        return tags
    }

    /**
     * [xml] without the elements whose start tag [drop] picks. Such an
     * element has to be empty (`<a/>` or `<a></a>`), as the entries of the
     * part lists are.
     */
    fun without(xml: String, drop: (XmlTag) -> Boolean): String {
        val result = StringBuilder(xml.length)
        var copied = 0
        for (tag in tags(xml)) {
            if (!drop(tag)) continue
            var end = tag.end
            if (!tag.selfClosing) {
                val close = xml.indexOf('<', end)
                if (close < 0 || xml.substring(end, close).isNotBlank() || !xml.startsWith("</", close)) {
                    damaged("element to remove is not empty")
                }
                end = after(xml, ">", close)
            }
            result.append(xml, copied, tag.start)
            copied = end
        }
        result.append(xml, copied, xml.length)
        return result.toString()
    }

    private fun after(xml: String, token: String, from: Int): Int {
        val at = xml.indexOf(token, from)
        if (at < 0) damaged("XML part ends early")
        return at + token.length
    }

    private fun startTag(xml: String, start: Int): XmlTag {
        var i = start + 1
        fun end(): Nothing = damaged("XML part ends early")
        fun skipSpace() {
            while (i < xml.length && xml[i].isWhitespace()) i++
            if (i >= xml.length) end()
        }
        fun name(): String {
            val from = i
            while (i < xml.length && !xml[i].isWhitespace() && xml[i] !in "=/><\"'") i++
            if (i >= xml.length) end()
            if (i == from) damaged("malformed tag")
            return xml.substring(from, i)
        }

        val tagName = name()
        val attributes = LinkedHashMap<String, String>()
        while (true) {
            skipSpace()
            when (xml[i]) {
                '>' -> return XmlTag(start, i + 1, tagName.substringAfter(':'), attributes, selfClosing = false)
                '/' -> {
                    if (i + 1 >= xml.length || xml[i + 1] != '>') damaged("malformed tag")
                    return XmlTag(start, i + 2, tagName.substringAfter(':'), attributes, selfClosing = true)
                }
                else -> {
                    val attribute = name()
                    skipSpace()
                    if (xml[i] != '=') damaged("malformed attribute")
                    i++
                    skipSpace()
                    val quote = xml[i]
                    if (quote != '"' && quote != '\'') damaged("malformed attribute")
                    val close = xml.indexOf(quote, i + 1)
                    if (close < 0) end()
                    var value = xml.substring(i + 1, close)
                    if ('<' in value) damaged("malformed attribute")
                    for ((entity, char) in ENTITIES) value = value.replace(entity, char)
                    if (attributes.put(attribute, value) != null) damaged("attribute twice")
                    i = close + 1
                }
            }
        }
    }
}

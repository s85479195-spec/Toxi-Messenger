// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.ByteArrayOutputStream
import java.io.File
import java.util.GregorianCalendar
import java.util.Locale
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

private const val MAX_ENTRIES = 20_000
private const val MAX_XML_PART = 4 * 1024 * 1024
private const val MAX_TOTAL = 2L * 1024 * 1024 * 1024
private const val SNIFF = 16

private const val CONTENT_TYPES = "[Content_Types].xml"
private const val ROOT_RELS = "_rels/.rels"
private const val SIGNATURES = "_xmlsignatures/"
private val PROPERTY_PARTS = listOf("docProps/core.xml", "docProps/app.xml", "docProps/custom.xml")
private val PROPERTY_RELATIONSHIPS = listOf("/metadata/core-properties", "/extended-properties", "/custom-properties")

private const val MIMETYPE = "mimetype"
private const val ODF_MIME_PREFIX = "application/vnd.oasis.opendocument."
private const val ODF_MANIFEST = "META-INF/manifest.xml"
private const val ODF_META = "meta.xml"
private const val ODF_OFFICE_NS = "urn:oasis:names:tc:opendocument:xmlns:office:1.0"
private val ODF_VERSION = Regex("""[0-9]+(\.[0-9]+)*""")

/**
 * Rewrites office files, which are ZIP archives, entry by entry into a new
 * archive. The content of every entry that stays is the same, byte for byte
 * after decompression; it is compressed anew.
 *
 * In every archive: the dates of the entries are set to one fixed value
 * ([FIXED_TIME]), extra fields and comments are not written, and entries
 * that are JPEG, PNG, GIF or WebP pictures go through the scrubbers for
 * those formats.
 *
 * OOXML (docx, xlsx, pptx and their macro and template variants; Office Open
 * XML, ECMA-376 part 2): the parts with the core, extended and custom
 * properties are found through the relationships in `_rels/.rels` (and by
 * their usual names under `docProps/`), left out, and their entries in
 * `_rels/.rels` and `[Content_Types].xml` are removed with them.
 *
 * ODF (odt, ods, odp, ...; OpenDocument 1.x): the content of `meta.xml` is
 * replaced by an empty `office:meta`, so the manifest stays true. `mimetype`
 * stays the first entry and is stored without compression and extra field,
 * as the format demands.
 *
 * Not touched, in both: what is inside the document itself, such as the
 * names on comments and tracked changes, hidden text, or printer settings.
 *
 * Signed packages and encrypted ODF files are refused: changing them would
 * break the signature or the file.
 */
internal object ZipScrubber {
    /**
     * A date every entry gets. Not 1980-01-01, the first one the ZIP format
     * has: java.util.zip would add the exact time in an extra field for it.
     */
    val FIXED_TIME: Long get() = GregorianCalendar(1980, 1, 1, 0, 0, 0).timeInMillis

    fun scrub(input: File, output: File, work: File, tick: () -> Unit): Pair<ScrubFormat, Set<Removed>> = try {
        ZipFile(input).use { zip -> scrub(zip, output, work, tick) }
    } catch (e: ZipException) {
        damaged("not a readable ZIP archive: ${e.message}")
    }

    private fun scrub(zip: ZipFile, output: File, work: File, tick: () -> Unit): Pair<ScrubFormat, Set<Removed>> {
        val entries = zip.entries().toList()
        if (entries.size > MAX_ENTRIES) damaged("too many entries")
        if (entries.map { it.name }.toSet().size != entries.size) damaged("entry twice")
        val names = entries.map { it.name }.toSet()
        val removed = mutableSetOf<Removed>()

        val plan = when {
            entries.firstOrNull()?.name == MIMETYPE &&
                String(small(zip, entries.first()), Charsets.ISO_8859_1).startsWith(ODF_MIME_PREFIX) ->
                odf(zip, names, removed)
            CONTENT_TYPES in names && ROOT_RELS in names -> ooxml(zip, names, removed)
            else -> throw ScrubFailure(CannotCleanReason.Unsupported, "not an office file")
        }

        val fixedTime = FIXED_TIME
        // What tools that record no date write, Microsoft Office among them: nothing to remove there.
        val dosEpoch = GregorianCalendar(1980, 0, 1, 0, 0, 0).timeInMillis
        var total = 0L
        ZipOutputStream(output.outputStream().buffered(COPY_BUFFER)).use { out ->
            for (entry in entries) {
                tick()
                if (entry.name in plan.dropped) continue
                if (entry.time != fixedTime && entry.time != dosEpoch) removed += Removed.Timestamp
                val target = ZipEntry(entry.name).apply { time = fixedTime }
                val replacement = plan.replaced[entry.name]
                when {
                    entry.name == MIMETYPE && plan.format == ScrubFormat.Odf -> {
                        val bytes = small(zip, entry)
                        target.method = ZipEntry.STORED
                        target.size = bytes.size.toLong()
                        target.compressedSize = bytes.size.toLong()
                        target.crc = CRC32().apply { update(bytes) }.value
                        out.putNextEntry(target)
                        out.write(bytes)
                    }
                    replacement != null -> {
                        out.putNextEntry(target)
                        out.write(replacement)
                    }
                    entry.isDirectory -> out.putNextEntry(target)
                    else -> {
                        out.putNextEntry(target)
                        zip.getInputStream(entry).use { stream ->
                            val src = Source(stream, tick)
                            val picture = ScrubEngine.pictureFormat(src.peek(SNIFF))
                            if (picture == null) {
                                total += src.copyRest(out)
                            } else {
                                val clean = File.createTempFile("picture", null, work)
                                try {
                                    if (ScrubEngine.scrubPicture(picture, src, clean).isNotEmpty()) {
                                        removed += Removed.EmbeddedPictures
                                    }
                                    total += clean.length()
                                    clean.inputStream().use { it.copyTo(out, COPY_BUFFER) }
                                } finally {
                                    clean.delete()
                                }
                            }
                        }
                        if (total > MAX_TOTAL) damaged("too large when unpacked")
                    }
                }
                out.closeEntry()
            }
        }
        return plan.format to removed
    }

    private class Plan(val format: ScrubFormat, val dropped: Set<String>, val replaced: Map<String, ByteArray>)

    private fun ooxml(zip: ZipFile, names: Set<String>, removed: MutableSet<Removed>): Plan {
        if (names.any { it.startsWith(SIGNATURES) }) {
            throw ScrubFailure(CannotCleanReason.Protected, "signed package")
        }
        // Part names are compared without regard to case (ECMA-376 part 2).
        fun key(name: String) = name.lowercase(Locale.ROOT)
        val parts = PROPERTY_PARTS.map(::key).toMutableSet()

        val rels = XmlEdit.decode(small(zip, zip.getEntry(ROOT_RELS)))
        val newRels = XmlEdit.without(rels.text) { tag ->
            val type = tag.attributes["Type"].orEmpty()
            val property = tag.name == "Relationship" && PROPERTY_RELATIONSHIPS.any { type.endsWith(it) }
            if (property && tag.attributes["TargetMode"] != "External") {
                val target = tag.attributes["Target"] ?: damaged("relationship without target")
                if (".." in target || "%" in target) damaged("unusual relationship target")
                parts += key(target.removePrefix("/"))
            }
            property
        }
        val dropped = names.filter { name ->
            key(name) in parts || parts.any { key(name) == relsOf(it) }
        }.toSet()

        val types = XmlEdit.decode(small(zip, zip.getEntry(CONTENT_TYPES)))
        val newTypes = XmlEdit.without(types.text) { tag ->
            tag.name == "Override" && key(tag.attributes["PartName"].orEmpty().removePrefix("/")) in parts
        }

        val replaced = mutableMapOf<String, ByteArray>()
        if (newRels != rels.text) replaced[ROOT_RELS] = XmlEdit.encode(newRels, rels.hadBom)
        if (newTypes != types.text) replaced[CONTENT_TYPES] = XmlEdit.encode(newTypes, types.hadBom)
        if (dropped.isNotEmpty() || replaced.isNotEmpty()) removed += Removed.DocumentProperties
        return Plan(ScrubFormat.Ooxml, dropped, replaced)
    }

    /** The name of the relationships part that belongs to [part]. */
    private fun relsOf(part: String): String {
        val slash = part.lastIndexOf('/')
        return part.substring(0, slash + 1) + "_rels/" + part.substring(slash + 1) + ".rels"
    }

    private fun odf(zip: ZipFile, names: Set<String>, removed: MutableSet<Removed>): Plan {
        if (names.any { it.startsWith("META-INF/") && it.endsWith("signatures.xml") }) {
            throw ScrubFailure(CannotCleanReason.Protected, "signed document")
        }
        val manifest = zip.getEntry(ODF_MANIFEST) ?: damaged("no manifest")
        if (XmlEdit.tags(XmlEdit.decode(small(zip, manifest)).text).any { it.name == "encryption-data" }) {
            throw ScrubFailure(CannotCleanReason.Protected, "encrypted document")
        }
        val meta = zip.getEntry(ODF_META) ?: return Plan(ScrubFormat.Odf, emptySet(), emptyMap())
        val original = small(zip, meta)
        val root = XmlEdit.tags(XmlEdit.decode(original).text).firstOrNull()
        if (root?.name != "document-meta") damaged("unexpected meta.xml")
        val version = root.attributes.entries.firstOrNull { it.key.substringAfter(':') == "version" }?.value
        val empty = emptyOdfMeta(version?.takeIf { ODF_VERSION.matches(it) })
        if (original.contentEquals(empty)) return Plan(ScrubFormat.Odf, emptySet(), emptyMap())
        removed += Removed.DocumentProperties
        return Plan(ScrubFormat.Odf, emptySet(), mapOf(ODF_META to empty))
    }

    internal fun emptyOdfMeta(version: String?): ByteArray {
        val versionAttribute = if (version != null) " office:version=\"$version\"" else ""
        return (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
                "<office:document-meta xmlns:office=\"$ODF_OFFICE_NS\"$versionAttribute><office:meta/></office:document-meta>"
            ).toByteArray(Charsets.UTF_8)
    }

    /** The content of a small part; a part list of several megabytes is not one. */
    private fun small(zip: ZipFile, entry: ZipEntry): ByteArray {
        val bytes = ByteArrayOutputStream()
        val buffer = ByteArray(COPY_BUFFER)
        zip.getInputStream(entry).use { stream ->
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                bytes.write(buffer, 0, n)
                if (bytes.size() > MAX_XML_PART) damaged("part ${entry.name} is too large")
            }
        }
        return bytes.toByteArray()
    }
}

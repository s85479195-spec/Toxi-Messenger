// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import im.toxi.domain.metadata.ScrubEngine.Outcome
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.TimeZone
import java.util.concurrent.CancellationException
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The scrubbers over real bytes. Pictures are written by the JDK's encoders and decoded again by its
 * decoders; the metadata is put in by the fixtures the way the formats define it.
 */
class ScrubEngineTest {
    private lateinit var work: File

    @BeforeTest
    fun setUp() {
        work = Files.createTempDirectory("scrub").toFile()
    }

    @AfterTest
    fun tearDown() {
        work.deleteRecursively()
    }

    private fun scrub(
        input: ByteArray,
        verify: (ScrubFormat, File) -> Boolean = { _, _ -> true },
        tick: () -> Unit = {},
    ): Outcome = ScrubEngine.scrub({ ByteArrayInputStream(input) }, work, verify, tick)

    private fun cleaned(input: ByteArray): Pair<ByteArray, Outcome.Cleaned> {
        val outcome = assertIs<Outcome.Cleaned>(scrub(input))
        assertEquals(listOf(outcome.file), work.listFiles().orEmpty().toList(), "only the copy is left")
        return outcome.file.readBytes() to outcome
    }

    private fun assertNoSecrets(file: ByteArray) {
        for (secret in SECRETS) assertFalse(file.contains(secret), "$secret is still in the file")
    }

    private fun assertWorkEmpty() = assertEquals(emptyList(), work.listFiles().orEmpty().toList())

    // --- JPEG ---

    @Test
    fun `jpeg loses Exif, XMP, IPTC, MPF and comment and keeps picture, colour profile and orientation`() {
        val original = jpegWithMetadata(orientation = 6)
        SECRETS.forEach { assertTrue(original.contains(it), "the fixture holds $it") }

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Jpeg, outcome.format)
        assertEquals(
            setOf(Removed.Exif, Removed.Xmp, Removed.Iptc, Removed.ApplicationData, Removed.Text),
            outcome.removed,
        )
        assertNoSecrets(clean)
        val before = parseJpeg(original)
        val after = parseJpeg(clean)
        assertEquals(1, before.scans.size)
        assertContentEquals(before.scans.single(), after.scans.single(), "the entropy-coded data is the same")
        // Everything needed to decode, in the same order and with the same bytes.
        val decoding = setOf(0xC0, 0xC4, 0xDB, 0xDD, 0xDA)
        assertEquals(
            before.segments.filter { it.first in decoding }.map { it.first to it.second.toList() },
            after.segments.filter { it.first in decoding }.map { it.first to it.second.toList() },
        )
        assertEquals(pixels(original), pixels(clean))
        // JFIF, the orientation, the colour profile; then the tables and the picture.
        assertEquals(
            listOf(0xE0, 0xE1, 0xE2),
            after.segments.map {
                it.first
            }.filter { it in 0xE0..0xEF || it == 0xFE },
        )
        val icc = after.segments.single { it.first == 0xE2 }.second
        assertContentEquals(bytesOf("ICC_PROFILE\u0000", 1, 1, ICC_DATA), icc)
        val exif = after.segments.single { it.first == 0xE1 }.second
        assertContentEquals(
            bytesOf(
                "Exif\u0000\u0000", "MM", 0, 42,
                be32(
                    8,
                ),
                be16(1), be16(0x0112), be16(3), be32(1), be16(6), be16(0), be32(0),
            ),
            exif,
        )
        assertEquals(6, JpegScrubber.orientationOf(exif, 6))
    }

    @Test
    fun `jpeg in normal orientation keeps no Exif at all`() {
        val (clean, _) = cleaned(jpegWithMetadata(orientation = 1))
        assertEquals(listOf(0xE0, 0xE2), parseJpeg(clean).segments.map { it.first }.filter { it in 0xE0..0xEF })
    }

    @Test
    fun `every orientation survives`() {
        for (orientation in 2..8) {
            val (clean, _) = cleaned(jpegWithMetadata(orientation))
            val exif = parseJpeg(clean).segments.single { it.first == 0xE1 }.second
            assertEquals(orientation, JpegScrubber.orientationOf(exif, 6))
            work.listFiles()?.forEach { it.delete() }
        }
    }

    @Test
    fun `what follows the end of a jpeg is dropped`() {
        val (clean, outcome) = cleaned(jpegWithMetadata(trailing = bytesOf("ftypmp42", SECRET_GPS)))
        assertTrue(Removed.TrailingData in outcome.removed)
        assertEquals(0, parseJpeg(clean).trailing)
        assertNoSecrets(clean)
    }

    @Test
    fun `a cleaned jpeg and a plain jpeg have nothing to remove`() {
        val (clean, _) = cleaned(jpegWithMetadata())
        work.listFiles()?.forEach { it.delete() }

        assertEquals(Outcome.Unchanged(ScrubFormat.Jpeg), scrub(clean))
        assertEquals(Outcome.Unchanged(ScrubFormat.Jpeg), scrub(encode(testImage(), "jpg")))
        assertWorkEmpty()
    }

    @Test
    fun `a jfif thumbnail is cut off`() {
        val plain = encode(testImage(), "jpg")
        val jfifLength = ((plain[4].toInt() and 0xFF) shl 8) or (plain[5].toInt() and 0xFF)
        val jfif = plain.copyOfRange(6, 4 + jfifLength)
        jfif[12] = 1
        jfif[13] = 1
        val withThumbnail = bytesOf(
            plain.copyOfRange(0, 2),
            jpegSegment(0xE0, bytesOf(jfif, 1, 2, 3)),
            jpegSegment(0xE0, bytesOf("JFXX\u0000", 0x13, 1, 1, 1, 2, 3)),
            plain.copyOfRange(4 + jfifLength, plain.size),
        )

        val (clean, outcome) = cleaned(withThumbnail)

        assertEquals(setOf(Removed.Thumbnail), outcome.removed)
        assertContentEquals(plain, clean, "what is left is the file the encoder wrote")
    }

    @Test
    fun `restart markers and stuffed bytes in the scan are copied`() {
        // Not a decodable picture: the scan is made up to hold everything a scan may hold.
        val scan = bytesOf(1, 2, 0xFF, 0, 3, 0xFF, 0xD0, 4, 0xFF, 0xFF, 0xD7, 5, 0xFF, 0)
        val file = bytesOf(
            0xFF, 0xD8,
            jpegSegment(0xFE, SECRET_COMMENT.toByteArray()),
            jpegSegment(0xC2, ByteArray(8)),
            jpegSegment(0xDA, ByteArray(6)), scan,
            jpegSegment(0xC4, ByteArray(4)),
            jpegSegment(0xDA, ByteArray(6)), scan, 0xFF,
            0xFF, 0xD9,
        )

        val (clean, _) = cleaned(file)

        val expected = bytesOf(
            0xFF, 0xD8,
            jpegSegment(0xC2, ByteArray(8)),
            jpegSegment(0xDA, ByteArray(6)), scan,
            jpegSegment(0xC4, ByteArray(4)),
            jpegSegment(0xDA, ByteArray(6)), scan, 0xFF,
            0xFF, 0xD9,
        )
        assertContentEquals(expected, clean)
    }

    @Test
    fun `a jpeg with an unknown marker or without picture is refused`() {
        val plain = encode(testImage(), "jpg")
        val unknown =
            bytesOf(plain.copyOfRange(0, 2), jpegSegment(0xF0, ByteArray(2)), plain.copyOfRange(2, plain.size))
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(unknown))
        val empty = bytesOf(0xFF, 0xD8, jpegSegment(0xFE, SECRET_COMMENT.toByteArray()), 0xFF, 0xD9)
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(empty))
        assertWorkEmpty()
    }

    // --- PNG ---

    @Test
    fun `png loses text, Exif, time and private chunks and keeps picture and colour chunks`() {
        val original = pngWithMetadata(trailing = bytesOf(SECRET_GPS))
        SECRETS.forEach { assertTrue(original.contains(it), "the fixture holds $it") }

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Png, outcome.format)
        assertEquals(
            setOf(Removed.Text, Removed.Exif, Removed.Timestamp, Removed.ApplicationData, Removed.TrailingData),
            outcome.removed,
        )
        assertNoSecrets(clean)
        val dropped = setOf("tEXt", "iTXt", "zTXt", "eXIf", "tIME", "prVt")
        val before = pngChunks(original).filter { it.first !in dropped }
        val after = pngChunks(clean)
        // The chunks that stay are the same bytes, length and checksum included.
        assertEquals(before.map { it.first to it.second.toList() }, after.map { it.first to it.second.toList() })
        assertTrue(after.map { it.first }.containsAll(listOf("IHDR", "sRGB", "gAMA", "pHYs", "IDAT", "IEND")))
        assertEquals(after.sumOf { it.second.size } + 8, clean.size, "nothing after IEND")
        assertEquals(pixels(original), pixels(clean))
    }

    @Test
    fun `a plain png has nothing to remove`() {
        assertEquals(Outcome.Unchanged(ScrubFormat.Png), scrub(encode(testImage(), "png")))
        assertWorkEmpty()
    }

    @Test
    fun `a png with a wrong checksum or an unknown critical chunk is refused`() {
        val original = pngWithMetadata()
        val idat = original.indexOf("IDAT".toByteArray())
        val flipped = original.copyOf().also { it[idat + 6] = (it[idat + 6] + 1).toByte() }
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(flipped))

        val critical =
            bytesOf(
                original.copyOfRange(0, 33),
                pngChunk("CgBI", ByteArray(4)),
                original.copyOfRange(33, original.size),
            )
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(critical))
        assertWorkEmpty()
    }

    // --- WebP ---

    @Test
    fun `webp loses EXIF, XMP and unknown chunks, and flags and size are set right`() {
        val original = webpWithMetadata()
        assertTrue(
            original.contains(SECRET_GPS) && original.contains(SECRET_AUTHOR) && original.contains(SECRET_DEVICE),
        )

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Webp, outcome.format)
        assertEquals(setOf(Removed.Exif, Removed.Xmp, Removed.ApplicationData), outcome.removed)
        assertNoSecrets(clean)
        assertEquals("RIFF", String(clean, 0, 4, Charsets.ISO_8859_1))
        assertContentEquals(le32(clean.size - 8), clean.copyOfRange(4, 8), "RIFF size")
        val chunks = riffChunks(clean)
        assertEquals(listOf("VP8X", "ICCP", "VP8L"), chunks.map { it.first })
        val vp8x = chunks[0].second
        assertEquals(0x20 or 0x10, vp8x[0].toInt(), "ICC and alpha stay set, EXIF and XMP are cleared")
        assertContentEquals(riffChunks(original)[0].second.copyOfRange(1, 10), vp8x.copyOfRange(1, 10))
        assertContentEquals(ICC_DATA, chunks[1].second)
        assertContentEquals(riffChunks(TINY_WEBP).single().second, chunks[2].second, "the bitstream is the same")
    }

    @Test
    fun `a simple webp has nothing to remove and a broken one is refused`() {
        assertEquals(Outcome.Unchanged(ScrubFormat.Webp), scrub(TINY_WEBP))
        val wrongSize = TINY_WEBP.copyOf().also { it[4] = 40 }
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(wrongSize))
        val noPicture = bytesOf("RIFF", le32(4 + 18), "WEBP", riffChunk("VP8X", ByteArray(10)))
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(noPicture))
        assertWorkEmpty()
    }

    // --- GIF ---

    @Test
    fun `gif loses comment, XMP and unknown application blocks and keeps looping and picture`() {
        val original = gifWithMetadata(trailing = bytesOf(SECRET_GPS))
        assertTrue(
            original.contains(SECRET_COMMENT) && original.contains(SECRET_AUTHOR) && original.contains(SECRET_DEVICE),
        )
        val plain = encode(testImage(type = java.awt.image.BufferedImage.TYPE_BYTE_INDEXED), "gif")

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Gif, outcome.format)
        assertEquals(setOf(Removed.Text, Removed.Xmp, Removed.ApplicationData, Removed.TrailingData), outcome.removed)
        assertNoSecrets(clean)
        // What is left is the encoder's file with the looping block in it.
        val at = clean.indexOf(GIF_LOOP)
        assertTrue(at > 0, "the looping block stays")
        assertContentEquals(plain, bytesOf(clean.copyOfRange(0, at), clean.copyOfRange(at + GIF_LOOP.size, clean.size)))
        assertEquals(pixels(original), pixels(clean))
    }

    @Test
    fun `a plain gif has nothing to remove`() {
        val plain = encode(testImage(type = java.awt.image.BufferedImage.TYPE_BYTE_INDEXED), "gif")
        assertEquals(Outcome.Unchanged(ScrubFormat.Gif), scrub(plain))
        assertWorkEmpty()
    }

    // --- Office ---

    @Test
    fun `docx loses its property parts with their references and the metadata of its pictures`() {
        val original = zipOf(docxParts())

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Ooxml, outcome.format)
        assertEquals(setOf(Removed.DocumentProperties, Removed.EmbeddedPictures, Removed.Timestamp), outcome.removed)
        val entries = unzip(clean)
        assertEquals(
            listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/media/image1.jpeg"),
            entries.map { it.first },
        )
        val byName = entries.toMap()
        assertEquals(docxContentTypes(properties = false), String(byName.getValue("[Content_Types].xml")))
        assertEquals(docxRels(properties = false), String(byName.getValue("_rels/.rels")))
        assertEquals(DOCX_BODY, String(byName.getValue("word/document.xml")))
        val picture = byName.getValue("word/media/image1.jpeg")
        assertEquals(pixels(jpegWithMetadata()), pixels(picture))
        entries.forEach { assertNoSecrets(it.second) }
        // Not in the container either: names, comment, dates.
        assertNoSecrets(clean)
        ZipFile(File(work, "check.zip").apply { writeBytes(clean) }).use { zip ->
            assertNull(zip.comment)
            for (entry in zip.entries()) {
                assertEquals(ZipScrubber.FIXED_TIME, entry.time)
                assertNull(entry.extra, "no extra field for ${entry.name}")
            }
        }
    }

    @Test
    fun `the cleaned archive does not depend on the time zone of the device`() {
        val original = zipOf(docxParts())
        val zone = TimeZone.getDefault()
        try {
            val outputs = listOf("Pacific/Kiritimati", "America/Los_Angeles", "UTC").map {
                TimeZone.setDefault(TimeZone.getTimeZone(it))
                val (clean, _) = cleaned(original)
                work.listFiles()?.forEach { f -> f.delete() }
                clean.toList()
            }
            assertEquals(1, outputs.toSet().size)
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test
    fun `a cleaned docx has nothing to remove`() {
        val (clean, _) = cleaned(zipOf(docxParts()))
        work.listFiles()?.forEach { it.delete() }
        assertEquals(Outcome.Unchanged(ScrubFormat.Ooxml), scrub(clean))
        assertWorkEmpty()
    }

    @Test
    fun `odt gets an empty meta xml and keeps mimetype first and stored`() {
        val original = zipOf(odtParts())

        val (clean, outcome) = cleaned(original)

        assertEquals(ScrubFormat.Odf, outcome.format)
        assertEquals(setOf(Removed.DocumentProperties, Removed.EmbeddedPictures, Removed.Timestamp), outcome.removed)
        // The local header of the first entry: stored (method 0), name "mimetype", no extra field, then the type.
        assertContentEquals(bytesOf("PK", 3, 4), clean.copyOfRange(0, 4))
        assertContentEquals(le16(0), clean.copyOfRange(8, 10), "stored")
        assertContentEquals(le16(8), clean.copyOfRange(26, 28))
        assertContentEquals(le16(0), clean.copyOfRange(28, 30), "no extra field")
        assertEquals("mimetype$ODT_MIME", String(clean, 30, 8 + ODT_MIME.length, Charsets.ISO_8859_1))

        val entries = unzip(clean)
        assertEquals(odtParts().map { it.name }, entries.map { it.first })
        val byName = entries.toMap()
        assertEquals(odtManifest(), String(byName.getValue("META-INF/manifest.xml")))
        assertEquals(ODT_CONTENT, String(byName.getValue("content.xml")))
        assertEquals(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<office:document-meta " +
                "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" office:version=\"1.3\">" +
                "<office:meta/></office:document-meta>",
            String(byName.getValue("meta.xml")),
        )
        assertEquals(pixels(pngWithMetadata()), pixels(byName.getValue("Pictures/1.png")))
        entries.forEach { assertNoSecrets(it.second) }
        assertNoSecrets(clean)

        work.listFiles()?.forEach { it.delete() }
        assertEquals(Outcome.Unchanged(ScrubFormat.Odf), scrub(clean))
    }

    @Test
    fun `signed and encrypted office files are refused`() {
        val signedDocx = zipOf(docxParts() + ZipPart("_xmlsignatures/sig1.xml", ByteArray(4)))
        assertEquals(Outcome.Failed(CannotCleanReason.Protected), scrub(signedDocx))
        val signedOdt = zipOf(odtParts() + ZipPart("META-INF/documentsignatures.xml", ByteArray(4)))
        assertEquals(Outcome.Failed(CannotCleanReason.Protected), scrub(signedOdt))
        val encrypted = zipOf(odtParts(odtManifest("<manifest:encryption-data manifest:checksum=\"x\"/>")))
        assertEquals(Outcome.Failed(CannotCleanReason.Protected), scrub(encrypted))
        assertWorkEmpty()
    }

    @Test
    fun `office files with unusual part lists are refused`() {
        fun docxWith(name: String, content: String) = zipOf(
            docxParts().map { if (it.name == name) ZipPart(name, content.toByteArray()) else it },
        )
        val doctype = docxWith("_rels/.rels", "<!DOCTYPE x [<!ENTITY e SYSTEM \"file:///etc/passwd\">]>" + docxRels())
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(doctype))
        val notEmpty = docxWith(
            "[Content_Types].xml",
            docxContentTypes().replace("core-properties+xml\"/>", "core-properties+xml\"><x/></Override>"),
        )
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(notEmpty))
        val utf16 = zipOf(
            docxParts().map {
                if (it.name == "_rels/.rels") ZipPart(it.name, docxRels().toByteArray(Charsets.UTF_16)) else it
            },
        )
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(utf16))
        val badPicture = zipOf(docxParts() + ZipPart("word/media/image2.png", pngWithMetadata().copyOf(200)))
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(badPicture))
        assertWorkEmpty()
    }

    // --- Everything else ---

    @Test
    fun `other formats are not touched`() {
        val others = mapOf(
            "pdf" to bytesOf("%PDF-1.7\n/Author ($SECRET_AUTHOR)"),
            "mkv" to bytesOf(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81, 0x01, "matroska", SECRET_GPS),
            "webm" to bytesOf(0x1A, 0x45, 0xDF, 0xA3, 0x9F, 0x42, 0x86, 0x81, 0x01, "webm", SECRET_GPS),
            "heic" to bytesOf(be32(24), "ftypheic", ByteArray(12)),
            "avif" to bytesOf(be32(24), "ftypavif", ByteArray(4), "mif1miaf"),
            "dash segment" to bytesOf(be32(24), "stypmsdh", ByteArray(12)),
            "tiff" to bytesOf("II", le16(42), le32(8), ByteArray(16)),
            "zip" to zipOf(listOf(ZipPart("notes.txt", "hello".toByteArray()))),
            "epub" to zipOf(listOf(ZipPart("mimetype", "application/epub+zip".toByteArray(), stored = true))),
            "text" to "hello".toByteArray(),
            "empty" to ByteArray(0),
        )
        for ((name, bytes) in others) {
            assertEquals(Outcome.Failed(CannotCleanReason.Unsupported), scrub(bytes), name)
        }
        assertWorkEmpty()
    }

    @Test
    fun `a file that cannot be opened is reported and leaves nothing`() {
        assertEquals(
            Outcome.Failed(CannotCleanReason.ReadFailed),
            ScrubEngine.scrub({
                null
            }, work, { _, _ -> true }, {}),
        )
        val failing = object : InputStream() {
            override fun read(): Int = throw java.io.IOException("gone")
        }
        assertEquals(
            Outcome.Failed(CannotCleanReason.ReadFailed),
            ScrubEngine.scrub({
                failing
            }, work, { _, _ -> true }, {}),
        )
        assertWorkEmpty()
    }

    @Test
    fun `a file cut off anywhere is refused and leaves no copy`() {
        val fixtures = mapOf(
            "jpeg" to jpegWithMetadata(),
            "png" to pngWithMetadata(),
            "webp" to webpWithMetadata(),
            "gif" to gifWithMetadata(),
        )
        for ((name, file) in fixtures) {
            for (length in 0 until file.size) {
                val outcome = scrub(file.copyOf(length))
                assertIs<Outcome.Failed>(outcome, "$name cut to $length of ${file.size} bytes")
                assertWorkEmpty()
            }
        }
        for ((name, file) in mapOf("docx" to zipOf(docxParts()), "odt" to zipOf(odtParts()))) {
            for (length in 0 until file.size step 7) {
                assertIs<Outcome.Failed>(scrub(file.copyOf(length)), "$name cut to $length of ${file.size} bytes")
                assertWorkEmpty()
            }
        }
    }

    @Test
    fun `no damaged input makes the scrubbers throw, and what they accept still decodes to the same picture`() {
        val random = Random(20261207)
        val fixtures = listOf(jpegWithMetadata(), pngWithMetadata(), gifWithMetadata())
        var accepted = 0
        var refused = 0
        for (file in fixtures) {
            repeat(400) {
                val mutated = file.copyOf()
                repeat(1 + random.nextInt(3)) { mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte() }
                val decodesBefore = runCatching { pixels(mutated) }.getOrNull()
                when (val outcome = scrub(mutated)) {
                    is Outcome.Cleaned -> {
                        accepted++
                        // Whatever the damage did to the picture, cleaning did nothing to it on top.
                        if (decodesBefore != null) {
                            assertEquals(decodesBefore, runCatching { pixels(outcome.file.readBytes()) }.getOrNull())
                        }
                        outcome.file.delete()
                    }
                    is Outcome.Unchanged -> accepted++
                    is Outcome.Failed -> refused++
                }
                assertWorkEmpty()
            }
        }
        assertTrue(accepted > 0 && refused > 0, "both ways were taken: $accepted accepted, $refused refused")
    }

    @Test
    fun `a copy that does not decode any more is not used`() {
        assertEquals(Outcome.Failed(CannotCleanReason.Damaged), scrub(jpegWithMetadata(), verify = { _, _ -> false }))
        assertWorkEmpty()
    }

    @Test
    fun `cancelling leaves no copy`() {
        for (file in listOf(
            jpegWithMetadata(),
            pngWithMetadata(),
            webpWithMetadata(),
            gifWithMetadata(),
            zipOf(docxParts()),
        )) {
            var ticks = 0
            // First find out how often the work asks, then stop it at every one of those points.
            scrub(file, tick = { ticks++ })
            work.listFiles()?.forEach { it.delete() }
            assertTrue(ticks > 0)
            for (stopAt in 1..ticks) {
                var seen = 0
                assertFailsWith<CancellationException> {
                    scrub(file, tick = { if (++seen == stopAt) throw CancellationException("stop") })
                }
                assertWorkEmpty()
            }
        }
    }

    /**
     * A PNG whose single IDAT chunk is larger than all the memory this JVM may use, made up while it is
     * read. It can only get through if neither the scrubber nor anything under it holds the file.
     */
    @Test
    fun `a picture larger than the heap is cleaned`() {
        val heap = Runtime.getRuntime().maxMemory()
        val idat = heap + 64L * 1024 * 1024
        assertTrue(idat < Int.MAX_VALUE, "the heap of the test JVM ($heap bytes) is too large for this test")
        val head = bytesOf(
            byteArrayOf(0x89.toByte()),
            "PNG\r\n",
            26,
            10,
            pngChunk("IHDR", bytesOf(be32(1), be32(1), 8, 2, 0, 0, 0)),
            pngChunk("tEXt", bytesOf("Author\u0000", SECRET_AUTHOR)),
            be32(idat.toInt()),
            "IDAT",
        )
        val stream = SyntheticChunk(head, idat, pngChunk("IEND", ByteArray(0)))
        println("heap of the test JVM: $heap bytes, picture: ${stream.total} bytes")

        val outcome = assertIs<Outcome.Cleaned>(ScrubEngine.scrub({ stream }, work, { _, _ -> true }, {}))

        assertEquals(setOf(Removed.Text), outcome.removed)
        assertEquals(
            stream.total - pngChunk("tEXt", bytesOf("Author\u0000", SECRET_AUTHOR)).size,
            outcome.file.length(),
        )
        // The end of the copy: the last bytes of the data, its checksum as the stream made it, and IEND.
        val tail = outcome.file.inputStream().use {
            it.skip(outcome.file.length() - 16 - 4)
            it.readBytes()
        }
        assertContentEquals(
            bytesOf(be32(stream.crc.value.toInt()), pngChunk("IEND", ByteArray(0))),
            tail.copyOfRange(4, 20),
        )
    }
}

/** [head], then [length] bytes of a pattern, then their CRC-32 (counted from the last four bytes of [head]) and [tail]. */
private class SyntheticChunk(private val head: ByteArray, private val length: Long, private val tail: ByteArray) :
    InputStream() {
    val crc = CRC32().apply { update(head, head.size - 4, 4) }
    val total = head.size + length + 4 + tail.size
    private var position = 0L
    private var end: ByteArray? = null

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (position >= total) return -1
        if (len == 0) return 0
        val dataStart = head.size.toLong()
        val dataEnd = dataStart + length
        val n: Int
        when {
            position < dataStart -> {
                n = minOf(len.toLong(), dataStart - position).toInt()
                System.arraycopy(head, position.toInt(), b, off, n)
            }
            position < dataEnd -> {
                n = minOf(len.toLong(), dataEnd - position).toInt()
                for (i in 0 until n) b[off + i] = ((position + i) * 31 ushr 3).toByte()
                crc.update(b, off, n)
            }
            else -> {
                val rest = end ?: bytesOf(be32(crc.value.toInt()), tail).also { end = it }
                val at = (position - dataEnd).toInt()
                n = minOf(len, rest.size - at)
                System.arraycopy(rest, at, b, off, n)
            }
        }
        position += n
        return n
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.awt.color.ColorSpace
import java.awt.color.ICC_Profile
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.imageio.ImageIO

/** Strings that stand for what must not reach the contact; none may be left in a cleaned file. */
const val SECRET_GPS = "SECRET-GPS-52.5200N-13.4050E"
const val SECRET_AUTHOR = "SECRET-AUTHOR-Erika-Mustermann"
const val SECRET_DEVICE = "SECRET-DEVICE-ToxiCam-9000"
const val SECRET_COMMENT = "SECRET-COMMENT-shot-at-home"
val SECRETS = listOf(SECRET_GPS, SECRET_AUTHOR, SECRET_DEVICE, SECRET_COMMENT)

const val XMP_PACKET = "<?xpacket begin='' id='W5M0MpCehiHzreSzNTczkc9d'?><x:xmpmeta xmlns:x='adobe:ns:meta/'>" +
    "<dc:creator>$SECRET_AUTHOR</dc:creator><exif:GPSLatitude>$SECRET_GPS</exif:GPSLatitude></x:xmpmeta><?xpacket end='w'?>"

fun ByteArray.indexOf(needle: ByteArray, from: Int = 0): Int {
    outer@ for (i in from..size - needle.size) {
        for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
        return i
    }
    return -1
}

fun ByteArray.contains(text: String): Boolean = indexOf(text.toByteArray(Charsets.ISO_8859_1)) >= 0

fun bytesOf(vararg parts: Any): ByteArray {
    val out = ByteArrayOutputStream()
    for (part in parts) {
        when (part) {
            is ByteArray -> out.write(part)
            is String -> out.write(part.toByteArray(Charsets.ISO_8859_1))
            is Int -> out.write(part)
            else -> error("unsupported part $part")
        }
    }
    return out.toByteArray()
}

fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
fun le16(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte())
fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

/** A picture with enough structure that a wrong pixel would show. */
fun testImage(width: Int = 48, height: Int = 32, type: Int = BufferedImage.TYPE_INT_RGB): BufferedImage {
    val image = BufferedImage(width, height, type)
    for (y in 0 until height) {
        for (x in 0 until width) {
            image.setRGB(x, y, (0xFF shl 24) or ((x * 5) shl 16) or ((y * 7) shl 8) or ((x xor y) * 3 and 0xFF))
        }
    }
    return image
}

fun encode(image: BufferedImage, format: String): ByteArray =
    ByteArrayOutputStream().also { check(ImageIO.write(image, format, it)) }.toByteArray()

fun pixels(file: ByteArray): List<Int> {
    val image = checkNotNull(ImageIO.read(ByteArrayInputStream(file))) { "does not decode" }
    return (0 until image.height).flatMap { y -> (0 until image.width).map { x -> image.getRGB(x, y) } }
}

// --- JPEG ---

fun jpegSegment(marker: Int, payload: ByteArray): ByteArray = bytesOf(0xFF, marker, be16(payload.size + 2), payload)

/**
 * An Exif block the way cameras write it: little-endian TIFF, IFD0 with make, orientation and a pointer to
 * a GPS directory. The texts are stored as the values of ASCII tags.
 */
fun exifPayload(orientation: Int): ByteArray {
    val make = "$SECRET_DEVICE\u0000".toByteArray(Charsets.ISO_8859_1)
    val gps = "$SECRET_GPS\u0000".toByteArray(Charsets.ISO_8859_1)
    val ifd0 = 8
    val ifd0Size = 2 + 3 * 12 + 4
    val makeAt = ifd0 + ifd0Size
    val gpsIfd = makeAt + make.size
    val gpsIfdSize = 2 + 1 * 12 + 4
    val gpsAt = gpsIfd + gpsIfdSize
    return bytesOf(
        "Exif\u0000\u0000",
        "II", le16(42), le32(ifd0),
        le16(3),
        le16(0x010F), le16(2), le32(make.size), le32(makeAt),
        le16(0x0112), le16(3), le32(1), le16(orientation), le16(0),
        le16(0x8825), le16(4), le32(1), le32(gpsIfd),
        le32(0),
        make,
        le16(1),
        // GPSAreaInformation would be UNDEFINED; an ASCII tag keeps the fixture simple.
        le16(0x001D), le16(2), le32(gps.size), le32(gpsAt),
        le32(0),
        gps,
    )
}

val ICC_DATA: ByteArray by lazy { ICC_Profile.getInstance(ColorSpace.CS_sRGB).data }
fun iccSegment(): ByteArray = jpegSegment(0xE2, bytesOf("ICC_PROFILE\u0000", 1, 1, ICC_DATA))

/** A real JPEG (written by the JDK) with everything a phone adds put in after the JFIF header. */
fun jpegWithMetadata(orientation: Int = 6, trailing: ByteArray = ByteArray(0)): ByteArray {
    val plain = encode(testImage(), "jpg")
    // SOI, then the JFIF APP0 segment the JDK writes.
    check(plain[2] == 0xFF.toByte() && plain[3] == 0xE0.toByte())
    val afterJfif = 4 + (((plain[4].toInt() and 0xFF) shl 8) or (plain[5].toInt() and 0xFF))
    return bytesOf(
        plain.copyOfRange(0, afterJfif),
        jpegSegment(0xE1, exifPayload(orientation)),
        jpegSegment(0xE1, bytesOf("http://ns.adobe.com/xap/1.0/\u0000", XMP_PACKET)),
        iccSegment(),
        jpegSegment(0xED, bytesOf("Photoshop 3.0\u00008BIM", SECRET_AUTHOR)),
        jpegSegment(0xE2, bytesOf("MPF\u0000", "MM", SECRET_DEVICE)),
        jpegSegment(0xFE, bytesOf(SECRET_COMMENT)),
        plain.copyOfRange(afterJfif, plain.size),
        trailing,
    )
}

class JpegParts(val segments: List<Pair<Int, ByteArray>>, val scans: List<ByteArray>, val trailing: Int)

/** An independent reading of a JPEG for the assertions: the segments in order and the bytes of each scan. */
fun parseJpeg(file: ByteArray): JpegParts {
    val segments = mutableListOf<Pair<Int, ByteArray>>()
    val scans = mutableListOf<ByteArray>()
    var i = 2
    while (true) {
        check(file[i] == 0xFF.toByte()) { "marker expected at $i" }
        val marker = file[i + 1].toInt() and 0xFF
        if (marker == 0xD9) return JpegParts(segments, scans, file.size - (i + 2))
        val length = ((file[i + 2].toInt() and 0xFF) shl 8) or (file[i + 3].toInt() and 0xFF)
        segments += marker to file.copyOfRange(i + 4, i + 2 + length)
        i += 2 + length
        if (marker == 0xDA) {
            val start = i
            while (true) {
                if (file[i] == 0xFF.toByte()) {
                    val next = file[i + 1].toInt() and 0xFF
                    if (next != 0 && next !in 0xD0..0xD7 && next != 0xFF) break
                }
                i++
            }
            scans += file.copyOfRange(start, i)
        }
    }
}

// --- PNG ---

fun pngChunk(type: String, data: ByteArray): ByteArray {
    val crc = CRC32().apply {
        update(type.toByteArray(Charsets.ISO_8859_1))
        update(data)
    }
    return bytesOf(be32(data.size), type, data, be32(crc.value.toInt()))
}

fun pngChunks(file: ByteArray): List<Pair<String, ByteArray>> {
    val chunks = mutableListOf<Pair<String, ByteArray>>()
    var i = 8
    while (i < file.size) {
        val length = java.nio.ByteBuffer.wrap(file, i, 4).int
        val type = String(file, i + 4, 4, Charsets.ISO_8859_1)
        chunks += type to file.copyOfRange(i, i + 12 + length)
        i += 12 + length
        if (type == "IEND") break
    }
    return chunks
}

/** A real PNG with text, Exif, time and a private chunk after IHDR, and colour chunks that have to stay. */
fun pngWithMetadata(trailing: ByteArray = ByteArray(0)): ByteArray {
    val plain = encode(testImage(type = BufferedImage.TYPE_INT_ARGB), "png")
    val afterIhdr = 8 + 12 + 13
    return bytesOf(
        plain.copyOfRange(0, afterIhdr),
        pngChunk("sRGB", byteArrayOf(0)),
        pngChunk("gAMA", be32(45455)),
        pngChunk("pHYs", bytesOf(be32(2835), be32(2835), 1)),
        pngChunk("tEXt", bytesOf("Author\u0000", SECRET_AUTHOR)),
        pngChunk("iTXt", bytesOf("XML:com.adobe.xmp\u0000\u0000\u0000\u0000\u0000", XMP_PACKET)),
        pngChunk("zTXt", bytesOf("Comment\u0000\u0000", SECRET_COMMENT)),
        pngChunk("eXIf", exifPayload(6).copyOfRange(6, exifPayload(6).size)),
        pngChunk("tIME", bytesOf(be16(2026), 12, 7, 14, 32, 11)),
        pngChunk("prVt", bytesOf(SECRET_DEVICE)),
        plain.copyOfRange(afterIhdr, plain.size),
        trailing,
    )
}

// --- WebP ---

/** The smallest lossless WebP: one pixel, in the simple format. */
val TINY_WEBP: ByteArray = bytesOf(
    "RIFF",
    le32(26),
    "WEBP",
    "VP8L",
    le32(13),
    byteArrayOf(0x2F, 0, 0, 0, 0x10, 0x07, 0x10, 0x11, 0x11, 0x88.toByte(), 0x88.toByte(), 0xFE.toByte(), 0x07),
    0,
)

fun riffChunk(type: String, data: ByteArray): ByteArray =
    bytesOf(type, le32(data.size), data, if (data.size % 2 == 1) byteArrayOf(0) else ByteArray(0))

fun riffChunks(file: ByteArray): List<Pair<String, ByteArray>> {
    val chunks = mutableListOf<Pair<String, ByteArray>>()
    var i = 12
    while (i < file.size) {
        val size = java.nio.ByteBuffer.wrap(file, i + 4, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        chunks += String(file, i, 4, Charsets.ISO_8859_1) to file.copyOfRange(i + 8, i + 8 + size)
        i += 8 + size + (size and 1)
    }
    return chunks
}

/**
 * [simple] (a WebP in the simple format) in the extended format with a colour profile, Exif, XMP and an
 * unknown chunk. The canvas size is that of [simple].
 */
fun webpWithMetadata(simple: ByteArray = TINY_WEBP, width: Int = 1, height: Int = 1): ByteArray {
    val bitstream = simple.copyOfRange(12, simple.size)
    val canvas = bytesOf(
        (width - 1) and 0xFF,
        (width - 1) ushr 8 and 0xFF,
        0,
        (height - 1) and 0xFF,
        (height - 1) ushr 8 and 0xFF,
        0,
    )
    // ICC (0x20), EXIF (0x08), XMP (0x04); alpha (0x10) as the lossless bitstream may have it.
    val body = bytesOf(
        riffChunk("VP8X", bytesOf(0x20 or 0x10 or 0x08 or 0x04, 0, 0, 0, canvas)),
        riffChunk("ICCP", ICC_DATA),
        bitstream,
        riffChunk("EXIF", exifPayload(6).copyOfRange(6, exifPayload(6).size)),
        riffChunk("XMP ", XMP_PACKET.toByteArray()),
        riffChunk("PRVT", SECRET_DEVICE.toByteArray()),
    )
    return bytesOf("RIFF", le32(body.size + 4), "WEBP", body)
}

// --- GIF ---

fun gifSubBlocks(data: ByteArray): ByteArray {
    val out = ByteArrayOutputStream()
    data.asList().chunked(255).forEach {
        out.write(it.size)
        out.write(it.toByteArray())
    }
    out.write(0)
    return out.toByteArray()
}

val GIF_LOOP: ByteArray = bytesOf(0x21, 0xFF, 11, "NETSCAPE2.0", 3, 1, 0, 0, 0)

/** The XMP application extension as the XMP specification defines it: the packet, then the "magic trailer". */
fun gifXmp(): ByteArray = bytesOf(
    0x21,
    0xFF,
    11,
    "XMP DataXMP",
    XMP_PACKET,
    1,
    ByteArray(256) { (255 - it).toByte() },
    0,
)

/** A real GIF with a comment, XMP, an unknown application block and the looping block put before the picture. */
fun gifWithMetadata(trailing: ByteArray = ByteArray(0)): ByteArray {
    val plain = encode(testImage(type = BufferedImage.TYPE_BYTE_INDEXED), "gif")
    val packed = plain[10].toInt()
    val afterHeader = 13 + if (packed and 0x80 != 0) 3 shl ((packed and 7) + 1) else 0
    return bytesOf(
        plain.copyOfRange(0, afterHeader),
        GIF_LOOP,
        0x21, 0xFE, gifSubBlocks(SECRET_COMMENT.toByteArray()),
        gifXmp(),
        0x21, 0xFF, 11, "PRIVATE1.00", gifSubBlocks(SECRET_DEVICE.toByteArray()),
        plain.copyOfRange(afterHeader, plain.size),
        trailing,
    )
}

// --- Office ---

class ZipPart(val name: String, val data: ByteArray, val stored: Boolean = false, val time: Long = 1_765_000_000_000)

fun zipOf(parts: List<ZipPart>): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        zip.setComment(SECRET_COMMENT)
        for (part in parts) {
            val entry = ZipEntry(part.name).apply { time = part.time }
            if (part.stored) {
                entry.method = ZipEntry.STORED
                entry.size = part.data.size.toLong()
                entry.crc = CRC32().apply { update(part.data) }.value
            }
            zip.putNextEntry(entry)
            zip.write(part.data)
            zip.closeEntry()
        }
    }
    return bytes.toByteArray()
}

/** The entries of an archive in the order of the file, read front to back. */
fun unzip(file: ByteArray): List<Pair<String, ByteArray>> {
    val entries = mutableListOf<Pair<String, ByteArray>>()
    ZipInputStream(ByteArrayInputStream(file)).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            entries += entry.name to zip.readBytes()
        }
    }
    return entries
}

const val DOCX_BODY = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>" +
    "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">" +
    "<w:body><w:p><w:r><w:t>Hello</w:t></w:r></w:p></w:body></w:document>"

private const val REL = "http://schemas.openxmlformats.org"

fun docxContentTypes(properties: Boolean = true): String =
    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
        "<Types xmlns=\"$REL/package/2006/content-types\">" +
        "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
        "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
        "<Default Extension=\"jpeg\" ContentType=\"image/jpeg\"/>" +
        "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument." +
        "wordprocessingml.document.main+xml\"/>" +
        (
            if (properties) {
                "<Override PartName=\"/docProps/core.xml\" " +
                    "ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/>" +
                    "<Override PartName=\"/docProps/app.xml\" " +
                    "ContentType=\"application/vnd.openxmlformats-officedocument.extended-properties+xml\">" +
                    "</Override>" +
                    "<Override ContentType=\"application/vnd.openxmlformats-officedocument.custom-properties+xml\" " +
                    "PartName='/docProps/custom.xml' />"
            } else {
                ""
            }
            ) +
        "</Types>"

fun docxRels(properties: Boolean = true): String = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n" +
    "<Relationships xmlns=\"$REL/package/2006/relationships\">" +
    (
        if (properties) {
            "<Relationship Id=\"rId3\" Type=\"$REL/officeDocument/2006/relationships/extended-properties\" " +
                "Target=\"docProps/app.xml\"/>" +
                "<Relationship Id=\"rId2\" Type=\"$REL/package/2006/relationships/metadata/core-properties\" " +
                "Target=\"/docProps/core.xml\"/>" +
                "<Relationship Id=\"rId4\" Type=\"$REL/officeDocument/2006/relationships/custom-properties\" " +
                "Target=\"docProps/custom.xml\"/>"
        } else {
            ""
        }
        ) +
    "<Relationship Id=\"rId1\" Type=\"$REL/officeDocument/2006/relationships/officeDocument\" " +
    "Target=\"word/document.xml\"/>" +
    "</Relationships>"

fun docxParts(): List<ZipPart> = listOf(
    ZipPart("[Content_Types].xml", docxContentTypes().toByteArray()),
    ZipPart("_rels/.rels", docxRels().toByteArray()),
    ZipPart(
        "docProps/core.xml",
        "<cp:coreProperties><dc:creator>$SECRET_AUTHOR</dc:creator></cp:coreProperties>".toByteArray(),
    ),
    ZipPart("docProps/app.xml", "<Properties><Company>$SECRET_DEVICE</Company></Properties>".toByteArray()),
    ZipPart(
        "docProps/custom.xml",
        "<Properties><property name=\"x\">$SECRET_COMMENT</property></Properties>".toByteArray(),
    ),
    ZipPart("word/document.xml", DOCX_BODY.toByteArray()),
    ZipPart("word/media/image1.jpeg", jpegWithMetadata()),
)

const val ODT_MIME = "application/vnd.oasis.opendocument.text"
const val ODT_CONTENT = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-content " +
    "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" office:version=\"1.3\">" +
    "<office:body><office:text>Hello</office:text></office:body></office:document-content>"

fun odtManifest(extra: String = ""): String = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
    "<manifest:manifest xmlns:manifest=\"urn:oasis:names:tc:opendocument:xmlns:manifest:1.0\" " +
    "manifest:version=\"1.3\">" +
    "<manifest:file-entry manifest:full-path=\"/\" manifest:media-type=\"$ODT_MIME\"/>" +
    "<manifest:file-entry manifest:full-path=\"content.xml\" manifest:media-type=\"text/xml\"/>" +
    "<manifest:file-entry manifest:full-path=\"meta.xml\" manifest:media-type=\"text/xml\"/>" +
    "<manifest:file-entry manifest:full-path=\"Pictures/1.png\" manifest:media-type=\"image/png\">$extra" +
    "</manifest:file-entry></manifest:manifest>"

fun odtParts(manifest: String = odtManifest()): List<ZipPart> = listOf(
    ZipPart("mimetype", ODT_MIME.toByteArray(), stored = true),
    ZipPart("META-INF/manifest.xml", manifest.toByteArray()),
    ZipPart("content.xml", ODT_CONTENT.toByteArray()),
    ZipPart(
        "meta.xml",
        (
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><office:document-meta " +
                "xmlns:office=\"urn:oasis:names:tc:opendocument:xmlns:office:1.0\" " +
                "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" office:version=\"1.3\"><office:meta>" +
                "<dc:creator>$SECRET_AUTHOR</dc:creator><meta:generator>$SECRET_DEVICE</meta:generator>" +
                "</office:meta></office:document-meta>"
            ).toByteArray(),
    ),
    ZipPart("Pictures/1.png", pngWithMetadata()),
)

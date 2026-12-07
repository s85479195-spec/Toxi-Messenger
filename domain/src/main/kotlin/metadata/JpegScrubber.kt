// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.io.OutputStream

private const val MARK = 0xFF
private const val SOI = 0xD8
private const val EOI = 0xD9
private const val SOS = 0xDA
private const val DHT = 0xC4
private const val JPG = 0xC8
private const val DAC = 0xCC
private const val SOF_FIRST = 0xC0
private const val SOF_LAST = 0xCF
private const val RST_FIRST = 0xD0
private const val RST_LAST = 0xD7
private const val DQT = 0xDB
private const val DNL = 0xDC
private const val DRI = 0xDD
private const val APP0 = 0xE0
private const val APP1 = 0xE1
private const val APP2 = 0xE2
private const val APP13 = 0xED
private const val APP14 = 0xEE
private const val APP15 = 0xEF
private const val COM = 0xFE

private val JFIF = ascii("JFIF\u0000")
private val JFXX = ascii("JFXX\u0000")
private val EXIF = ascii("Exif\u0000\u0000")
private val XMP = ascii("http://ns.adobe.com/xap/1.0/\u0000")
private val XMP_EXTENSION = ascii("http://ns.adobe.com/xmp/extension/\u0000")
private val ICC = ascii("ICC_PROFILE\u0000")
private val ADOBE = ascii("Adobe")

// JFIF APP0: identifier (5), version (2), units (1), density (4), thumbnail width and height (1 + 1).
private const val JFIF_HEADER = 14
private const val JFIF_THUMB_WIDTH = 12
private const val JFIF_THUMB_HEIGHT = 13

private const val TIFF_HEADER = 8
private const val IFD_ENTRY = 12
private const val TAG_ORIENTATION = 0x0112
private const val TYPE_SHORT = 3
private const val ORIENTATION_NORMAL = 1
private const val ORIENTATION_MAX = 8

/**
 * Rewrites a JPEG file segment by segment without touching the picture:
 * tables, frame headers and the entropy-coded scans are copied byte for
 * byte, nothing is decoded or encoded again.
 *
 * Kept: SOF, DHT, DQT, DRI, DAC, DNL, SOS and the scans; APP0 "JFIF" (its
 * optional thumbnail is cut off); APP2 "ICC_PROFILE" (colours); APP14
 * "Adobe" (needed to decode CMYK/YCCK).
 *
 * Dropped: APP1 (Exif, XMP, extended XMP), every other APPn (APP13
 * IPTC/Photoshop, APP2 MPF/FlashPix, APP11 JUMBF, maker blocks), COM, and
 * whatever follows the end-of-image marker (motion photo video, MPF
 * pictures, HDR gain map).
 *
 * Orientation: without the Exif orientation a picture taken in portrait
 * would be shown lying on its side. So when the Exif block says the picture
 * is rotated or mirrored (values 2 to 8), an Exif block that holds that one
 * tag and nothing else takes its place ([orientationExif], 36 bytes as a
 * segment). The value says how the camera was held when the picture was
 * taken; that much stays visible, as it is in the displayed picture anyway.
 *
 * Anything the JPEG standard does not allow at that place, or a marker this
 * code does not know, makes the file [damaged]: better no copy than a broken
 * one.
 */
internal object JpegScrubber {
    fun scrub(src: Source, output: File): Set<Removed> {
        val removed = mutableSetOf<Removed>()
        output.outputStream().buffered(COPY_BUFFER).use { out ->
            if (src.u8() != MARK || src.u8() != SOI) damaged("no SOI")
            out.u8(MARK)
            out.u8(SOI)
            var frames = 0
            var scans = 0
            var exifSeen = false
            var marker = nextMarker(src)
            while (marker != EOI) {
                when (marker) {
                    SOS -> {
                        if (frames == 0) damaged("scan before frame header")
                        copySegment(src, out, marker)
                        scans++
                        marker = copyScan(src, out)
                        continue
                    }
                    DHT, DQT, DRI, DAC, DNL -> copySegment(src, out, marker)
                    JPG -> damaged("reserved marker")
                    in SOF_FIRST..SOF_LAST -> {
                        frames++
                        copySegment(src, out, marker)
                    }
                    APP0 -> {
                        val data = payload(src)
                        when {
                            data.startsWith(JFIF) && data.size >= JFIF_HEADER -> {
                                if (data.size > JFIF_HEADER) {
                                    removed += Removed.Thumbnail
                                    data[JFIF_THUMB_WIDTH] = 0
                                    data[JFIF_THUMB_HEIGHT] = 0
                                }
                                writeSegment(out, marker, data, JFIF_HEADER)
                            }
                            data.startsWith(JFXX) -> removed += Removed.Thumbnail
                            else -> removed += Removed.ApplicationData
                        }
                    }
                    APP1 -> {
                        val data = payload(src)
                        when {
                            data.startsWith(EXIF) -> {
                                val orientation = if (exifSeen) ORIENTATION_NORMAL else orientationOf(data, EXIF.size)
                                exifSeen = true
                                val minimal = orientationExif(orientation)
                                if (orientation != ORIENTATION_NORMAL) writeSegment(out, marker, minimal, minimal.size)
                                if (orientation == ORIENTATION_NORMAL || !data.contentEquals(minimal)) {
                                    removed += Removed.Exif
                                }
                            }
                            data.startsWith(XMP) || data.startsWith(XMP_EXTENSION) -> removed += Removed.Xmp
                            else -> removed += Removed.ApplicationData
                        }
                    }
                    APP2 -> {
                        val data = payload(src)
                        if (data.startsWith(ICC)) {
                            writeSegment(out, marker, data, data.size)
                        } else {
                            removed += Removed.ApplicationData
                        }
                    }
                    APP14 -> {
                        val data = payload(src)
                        if (data.startsWith(ADOBE)) {
                            writeSegment(out, marker, data, data.size)
                        } else {
                            removed += Removed.ApplicationData
                        }
                    }
                    APP13 -> {
                        payload(src)
                        removed += Removed.Iptc
                    }
                    in APP0..APP15 -> {
                        payload(src)
                        removed += Removed.ApplicationData
                    }
                    COM -> {
                        payload(src)
                        removed += Removed.Text
                    }
                    else -> damaged("unexpected marker $marker")
                }
                marker = nextMarker(src)
            }
            if (frames == 0 || scans == 0) damaged("no picture data")
            out.u8(MARK)
            out.u8(EOI)
            if (src.peek() >= 0) removed += Removed.TrailingData
        }
        return removed
    }

    /** The code of the marker that starts here. Fill bytes (0xFF) before it are allowed and not copied. */
    private fun nextMarker(src: Source): Int {
        if (src.u8() != MARK) damaged("marker expected")
        var code = src.u8()
        while (code == MARK) code = src.u8()
        if (code == 0) damaged("stuffed byte outside a scan")
        return code
    }

    private fun payload(src: Source): ByteArray {
        val length = src.u16be()
        if (length < 2) damaged("segment length")
        return src.bytes(length - 2)
    }

    private fun writeSegment(out: OutputStream, marker: Int, data: ByteArray, size: Int) {
        out.u8(MARK)
        out.u8(marker)
        out.u16be(size + 2)
        out.write(data, 0, size)
    }

    private fun copySegment(src: Source, out: OutputStream, marker: Int) {
        val data = payload(src)
        writeSegment(out, marker, data, data.size)
    }

    /**
     * Copies the entropy-coded data of a scan as it is, including stuffed
     * bytes (FF 00), restart markers and fill bytes, and returns the code of
     * the marker that ends it.
     */
    private fun copyScan(src: Source, out: OutputStream): Int {
        while (true) {
            val b = src.u8()
            if (b != MARK) {
                out.write(b)
                continue
            }
            var code = src.u8()
            while (code == MARK) {
                // A fill byte; it belongs to the scan data as written.
                out.write(MARK)
                code = src.u8()
            }
            if (code == 0 || code in RST_FIRST..RST_LAST) {
                out.write(MARK)
                out.write(code)
            } else {
                return code
            }
        }
    }

    /** The Exif orientation (1 to 8) in the TIFF structure that starts at [start]; 1 if it cannot be found. */
    internal fun orientationOf(data: ByteArray, start: Int): Int {
        val size = data.size - start
        if (size < TIFF_HEADER) return ORIENTATION_NORMAL
        val little = when {
            data[start] == 'I'.code.toByte() && data[start + 1] == 'I'.code.toByte() -> true
            data[start] == 'M'.code.toByte() && data[start + 1] == 'M'.code.toByte() -> false
            else -> return ORIENTATION_NORMAL
        }
        fun u16(at: Int): Int {
            val a = data[start + at].toInt() and MARK
            val b = data[start + at + 1].toInt() and MARK
            return if (little) a or (b shl 8) else (a shl 8) or b
        }
        fun u32(at: Int): Long = if (little) {
            u16(at).toLong() or (u16(at + 2).toLong() shl 16)
        } else {
            (u16(at).toLong() shl 16) or u16(at + 2).toLong()
        }
        if (u16(2) != 42) return ORIENTATION_NORMAL
        val ifd = u32(4)
        if (ifd < TIFF_HEADER || ifd + 2 > size) return ORIENTATION_NORMAL
        val entries = u16(ifd.toInt())
        for (i in 0 until entries) {
            val entry = ifd + 2 + i.toLong() * IFD_ENTRY
            if (entry + IFD_ENTRY > size) return ORIENTATION_NORMAL
            val at = entry.toInt()
            if (u16(at) == TAG_ORIENTATION) {
                if (u16(at + 2) != TYPE_SHORT || u32(at + 4) != 1L) return ORIENTATION_NORMAL
                val value = u16(at + 8)
                return if (value in ORIENTATION_NORMAL..ORIENTATION_MAX) value else ORIENTATION_NORMAL
            }
        }
        return ORIENTATION_NORMAL
    }

    /**
     * The content of an APP1 segment with a TIFF structure (big-endian, as
     * the TIFF 6.0 and Exif standards define it) whose only entry is the
     * orientation: "Exif\0\0", header "MM" 42 and the offset 8 of the first
     * directory, one entry (tag 0x0112, type SHORT, count 1, the value in
     * the first two bytes of the value field), no further directory.
     */
    internal fun orientationExif(orientation: Int): ByteArray = EXIF + byteArrayOf(
        'M'.code.toByte(), 'M'.code.toByte(), 0, 42,
        0, 0, 0, 8,
        0, 1,
        0x01, 0x12, 0, TYPE_SHORT.toByte(), 0, 0, 0, 1, 0, orientation.toByte(), 0, 0,
        0, 0, 0, 0,
    )
}

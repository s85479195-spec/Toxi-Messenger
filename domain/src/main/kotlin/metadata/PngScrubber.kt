// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.util.zip.CRC32

private val SIGNATURE =
    byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10)
private const val IHDR_LENGTH = 13L
private const val MAX_CHUNK = 0x7FFFFFFFL
private const val TYPE_LENGTH = 4

// Needed to decode the picture (critical chunks of PNG and of APNG's frames).
private val PICTURE = setOf("IHDR", "PLTE", "IDAT", "IEND", "acTL", "fcTL", "fdAT")

// Change how the picture looks: transparency, colour space, pixel size, stereo layout.
private val RENDERING = setOf(
    "tRNS", "gAMA", "cHRM", "sRGB", "iCCP", "sBIT", "bKGD", "pHYs", "sPLT", "hIST", "cICP", "mDCV", "cLLI", "sTER",
)

/**
 * Rewrites a PNG file chunk by chunk. Chunks that are kept are copied as
 * they are, with their own checksum, which is checked on the way: nothing is
 * inflated or compressed again.
 *
 * Kept: [PICTURE] and [RENDERING]. Dropped: every other ancillary chunk,
 * which the PNG standard allows a decoder to ignore: text (`tEXt`, `zTXt`,
 * `iTXt`, where XMP lives), `eXIf`, `tIME` and private chunks. The
 * orientation in `eXIf` goes with it; decoders, Android's among them, do not
 * turn a PNG by it. A critical chunk this code does not know, a wrong
 * checksum or a wrong order makes the file [damaged]. Bytes after `IEND` are
 * dropped.
 */
internal object PngScrubber {
    fun scrub(src: Source, output: File): Set<Removed> {
        val removed = mutableSetOf<Removed>()
        output.outputStream().buffered(COPY_BUFFER).use { out ->
            if (!src.bytes(SIGNATURE.size).contentEquals(SIGNATURE)) damaged("no PNG signature")
            out.write(SIGNATURE)
            var first = true
            var data = false
            while (true) {
                val length = src.u32be()
                if (length > MAX_CHUNK) damaged("chunk length")
                val typeBytes = src.bytes(TYPE_LENGTH)
                if (typeBytes.any { !isLetter(it) }) damaged("chunk type")
                val type = String(typeBytes, Charsets.ISO_8859_1)
                if (first != (type == "IHDR") || (first && length != IHDR_LENGTH)) damaged("IHDR")
                first = false
                if (type == "IEND" && (length != 0L || !data)) damaged("IEND")
                if (type == "IDAT") data = true

                if (type in PICTURE || type in RENDERING) {
                    val crc = CRC32()
                    crc.update(typeBytes)
                    out.u32be(length)
                    out.write(typeBytes)
                    src.copy(length, out) { bytes, n -> crc.update(bytes, 0, n) }
                    val stored = src.u32be()
                    if (stored != crc.value) damaged("checksum of $type")
                    out.u32be(stored)
                } else {
                    if (typeBytes[0].toInt().toChar().isUpperCase()) damaged("unknown critical chunk $type")
                    src.skip(length + TYPE_LENGTH)
                    removed += when (type) {
                        "tEXt", "zTXt", "iTXt" -> Removed.Text
                        "eXIf" -> Removed.Exif
                        "tIME" -> Removed.Timestamp
                        else -> Removed.ApplicationData
                    }
                }
                if (type == "IEND") break
            }
            if (src.peek() >= 0) removed += Removed.TrailingData
        }
        return removed
    }

    private fun isLetter(b: Byte): Boolean =
        b in 'A'.code.toByte()..'Z'.code.toByte() || b in 'a'.code.toByte()..'z'.code.toByte()
}

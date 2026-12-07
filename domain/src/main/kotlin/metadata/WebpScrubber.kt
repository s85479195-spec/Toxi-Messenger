// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.io.RandomAccessFile

private const val FOURCC = 4
private const val CHUNK_HEADER = 8L
private const val VP8X_SIZE = 10
private const val FLAG_EXIF = 0x08
private const val FLAG_XMP = 0x04
private const val RIFF_SIZE_AT = 4L
private const val MAX_U32 = 0xFFFFFFFFL

// Extended format: colour profile, animation, alpha and the bitstreams themselves.
private val KEPT = setOf("ICCP", "ANIM", "ANMF", "ALPH", "VP8 ", "VP8L")
private val BITSTREAM = setOf("ANMF", "VP8 ", "VP8L")

/**
 * Rewrites a WebP file (RIFF container) chunk by chunk; the bitstreams
 * (`VP8 `, `VP8L`, `ALPH`, the frames in `ANMF`) are copied as they are.
 *
 * Dropped: `EXIF`, `XMP ` and chunks the WebP container specification does
 * not define (readers ignore those). The EXIF and XMP bits of the `VP8X`
 * header are cleared and the RIFF size is written anew. The orientation in
 * `EXIF` goes with it. Bytes after the RIFF container are dropped.
 */
internal object WebpScrubber {
    fun scrub(src: Source, output: File): Set<Removed> {
        val removed = mutableSetOf<Removed>()
        var written = 0L
        output.outputStream().buffered(COPY_BUFFER).use { out ->
            if (fourcc(src) != "RIFF") damaged("no RIFF")
            val riffSize = src.u32le()
            if (fourcc(src) != "WEBP") damaged("no WEBP")
            if (riffSize < FOURCC + CHUNK_HEADER || riffSize % 2 != 0L) damaged("RIFF size")
            var left = riffSize - FOURCC
            out.write(ascii("RIFF"))
            out.u32le(0)
            out.write(ascii("WEBP"))
            written = FOURCC.toLong()

            var first = true
            var extended = false
            var picture = false
            while (left > 0) {
                if (left < CHUNK_HEADER) damaged("chunk header")
                val type = fourcc(src)
                val size = src.u32le()
                val padded = size + (size and 1)
                left -= CHUNK_HEADER
                if (padded > left) damaged("chunk size")
                left -= padded

                if (first) {
                    first = false
                    when (type) {
                        "VP8X" -> {
                            if (size != VP8X_SIZE.toLong()) damaged("VP8X size")
                            val header = src.bytes(VP8X_SIZE)
                            header[0] = (header[0].toInt() and (FLAG_EXIF or FLAG_XMP).inv()).toByte()
                            out.write(ascii(type))
                            out.u32le(size)
                            out.write(header)
                            written += CHUNK_HEADER + size
                            extended = true
                            continue
                        }
                        "VP8 ", "VP8L" -> Unit
                        else -> damaged("first chunk $type")
                    }
                } else if (!extended) {
                    damaged("chunk after the picture of a simple file")
                }

                if (type in KEPT) {
                    if (type in BITSTREAM) picture = true
                    out.write(ascii(type))
                    out.u32le(size)
                    src.copy(padded, out)
                    written += CHUNK_HEADER + padded
                } else {
                    if (type == "VP8X") damaged("second VP8X")
                    src.skip(padded)
                    removed += when (type) {
                        "EXIF" -> Removed.Exif
                        "XMP " -> Removed.Xmp
                        else -> Removed.ApplicationData
                    }
                }
            }
            if (!picture) damaged("no picture data")
            if (src.peek() >= 0) removed += Removed.TrailingData
        }
        check(written <= MAX_U32)
        RandomAccessFile(output, "rw").use { file ->
            file.seek(RIFF_SIZE_AT)
            file.write(
                byteArrayOf(
                    written.toByte(),
                    (written ushr 8).toByte(),
                    (written ushr 16).toByte(),
                    (written ushr 24).toByte(),
                ),
            )
        }
        return removed
    }

    private fun fourcc(src: Source): String = String(src.bytes(FOURCC), Charsets.ISO_8859_1)
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.io.OutputStream

private const val HEADER = 6
private const val SCREEN_DESCRIPTOR = 7
private const val IMAGE_DESCRIPTOR = 9
private const val HAS_COLOR_TABLE = 0x80
private const val COLOR_TABLE_BITS = 0x07
private const val COLOR_BYTES = 3

private const val IMAGE = 0x2C
private const val EXTENSION = 0x21
private const val TRAILER = 0x3B
private const val GRAPHIC_CONTROL = 0xF9
private const val PLAIN_TEXT = 0x01
private const val COMMENT = 0xFE
private const val APPLICATION = 0xFF
private const val APPLICATION_ID = 11

// Looping of an animation (both spellings) and the colour profile.
private val KEPT_APPLICATIONS = setOf("NETSCAPE2.0", "ANIMEXTS1.0", "ICCRGBG1012")
private const val XMP_APPLICATION = "XMP DataXMP"

/**
 * Rewrites a GIF file block by block; colour tables and the LZW data of the
 * pictures are copied as they are.
 *
 * Dropped: comment extensions and application extensions other than
 * [KEPT_APPLICATIONS], which includes the one XMP is stored in. Graphic
 * control and plain text extensions are part of what is shown and stay. A
 * block this code does not know or a missing trailer makes the file
 * [damaged]; bytes after the trailer are dropped.
 */
internal object GifScrubber {
    fun scrub(src: Source, output: File): Set<Removed> {
        val removed = mutableSetOf<Removed>()
        output.outputStream().buffered(COPY_BUFFER).use { out ->
            val header = src.bytes(HEADER)
            if (!header.contentEquals(ascii("GIF87a")) && !header.contentEquals(ascii("GIF89a"))) damaged("no GIF")
            out.write(header)
            val screen = src.bytes(SCREEN_DESCRIPTOR)
            out.write(screen)
            copyColorTable(src, out, screen[4].toInt())

            var pictures = 0
            while (true) {
                when (val block = src.u8()) {
                    TRAILER -> break
                    IMAGE -> {
                        out.write(block)
                        val descriptor = src.bytes(IMAGE_DESCRIPTOR)
                        out.write(descriptor)
                        copyColorTable(src, out, descriptor[IMAGE_DESCRIPTOR - 1].toInt())
                        out.write(src.u8())
                        subBlocks(src, out)
                        pictures++
                    }
                    EXTENSION -> when (val label = src.u8()) {
                        GRAPHIC_CONTROL, PLAIN_TEXT -> {
                            out.write(block)
                            out.write(label)
                            subBlocks(src, out)
                        }
                        COMMENT -> {
                            subBlocks(src, null)
                            removed += Removed.Text
                        }
                        APPLICATION -> {
                            if (src.u8() != APPLICATION_ID) damaged("application extension")
                            val id = src.bytes(APPLICATION_ID)
                            val name = String(id, Charsets.ISO_8859_1)
                            if (name in KEPT_APPLICATIONS) {
                                out.write(block)
                                out.write(label)
                                out.write(APPLICATION_ID)
                                out.write(id)
                                subBlocks(src, out)
                            } else {
                                subBlocks(src, null)
                                removed += if (name == XMP_APPLICATION) Removed.Xmp else Removed.ApplicationData
                            }
                        }
                        else -> damaged("unknown extension $label")
                    }
                    else -> damaged("unknown block $block")
                }
            }
            if (pictures == 0) damaged("no picture data")
            out.write(TRAILER)
            if (src.peek() >= 0) removed += Removed.TrailingData
        }
        return removed
    }

    private fun copyColorTable(src: Source, out: OutputStream, packed: Int) {
        if (packed and HAS_COLOR_TABLE == 0) return
        src.copy((COLOR_BYTES shl ((packed and COLOR_TABLE_BITS) + 1)).toLong(), out)
    }

    /** Data sub-blocks up to and including the empty one that ends them; copied to [out] or dropped. */
    private fun subBlocks(src: Source, out: OutputStream?) {
        while (true) {
            val size = src.u8()
            out?.write(size)
            if (size == 0) return
            if (out != null) src.copy(size.toLong(), out) else src.skip(size.toLong())
        }
    }
}

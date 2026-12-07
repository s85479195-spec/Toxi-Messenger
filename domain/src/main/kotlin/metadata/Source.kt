// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.BufferedInputStream
import java.io.InputStream
import java.io.OutputStream

internal const val COPY_BUFFER = 64 * 1024
private const val TICK_MASK = COPY_BUFFER - 1L
private const val BYTE = 0xFF
private const val BITS = 8

/**
 * Strict reading from a stream: whatever is asked for has to be there, a file
 * that ends early is [damaged]. Nothing is kept but one buffer of
 * [COPY_BUFFER] bytes, so the size of the file does not matter. [tick] is
 * called at least once per buffer; it throws when the work is cancelled.
 */
internal class Source(stream: InputStream, private val tick: () -> Unit) {
    private val input = BufferedInputStream(stream, COPY_BUFFER)
    private val buffer = ByteArray(COPY_BUFFER)
    private var count = 0L

    /** The next byte, or -1 at the end. */
    fun read(): Int {
        if (count++ and TICK_MASK == 0L) tick()
        return input.read()
    }

    /** The next byte without taking it, or -1 at the end. */
    fun peek(): Int {
        input.mark(1)
        val b = input.read()
        input.reset()
        return b
    }

    /** Up to [n] bytes from here without taking them; fewer only at the end of the stream. */
    fun peek(n: Int): ByteArray {
        input.mark(n)
        val bytes = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(bytes, got, n - got)
            if (r < 0) break
            got += r
        }
        input.reset()
        return bytes.copyOf(got)
    }

    fun u8(): Int {
        val b = read()
        if (b < 0) damaged("ends early")
        return b
    }

    fun u16be(): Int = (u8() shl BITS) or u8()
    fun u16le(): Int = u8() or (u8() shl BITS)
    fun u32be(): Long = (u16be().toLong() shl 2 * BITS) or u16be().toLong()
    fun u32le(): Long = u16le().toLong() or (u16le().toLong() shl 2 * BITS)

    /** Exactly [n] bytes; only for the small, bounded parts of a format. */
    fun bytes(n: Int): ByteArray {
        val bytes = ByteArray(n)
        var got = 0
        while (got < n) {
            val r = input.read(bytes, got, n - got)
            if (r < 0) damaged("ends early")
            got += r
        }
        tick()
        return bytes
    }

    /** Copies exactly [n] bytes to [out]; [seen] gets each piece (for a checksum). */
    fun copy(n: Long, out: OutputStream, seen: ((ByteArray, Int) -> Unit)? = null) {
        var left = n
        while (left > 0) {
            tick()
            val r = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (r < 0) damaged("ends early")
            seen?.invoke(buffer, r)
            out.write(buffer, 0, r)
            left -= r
        }
    }

    /** Copies everything that is left to [out] and returns how much that was. */
    fun copyRest(out: OutputStream): Long {
        var n = 0L
        while (true) {
            tick()
            val r = input.read(buffer)
            if (r < 0) return n
            out.write(buffer, 0, r)
            n += r
        }
    }

    /** Reads exactly [n] bytes and drops them. */
    fun skip(n: Long) {
        var left = n
        while (left > 0) {
            tick()
            val r = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            if (r < 0) damaged("ends early")
            left -= r
        }
    }
}

internal fun OutputStream.u8(v: Int) = write(v and BYTE)

internal fun OutputStream.u16be(v: Int) {
    write((v ushr BITS) and BYTE)
    write(v and BYTE)
}

internal fun OutputStream.u32be(v: Long) {
    u16be((v ushr 2 * BITS).toInt())
    u16be(v.toInt())
}

internal fun OutputStream.u32le(v: Long) {
    write(v.toInt() and BYTE)
    write((v ushr BITS).toInt() and BYTE)
    write((v ushr 2 * BITS).toInt() and BYTE)
    write((v ushr 3 * BITS).toInt() and BYTE)
}

internal fun ByteArray.startsWith(prefix: ByteArray, at: Int = 0): Boolean {
    if (size < at + prefix.size) return false
    for (i in prefix.indices) if (this[at + i] != prefix[i]) return false
    return true
}

internal fun ascii(text: String): ByteArray = text.toByteArray(Charsets.ISO_8859_1)

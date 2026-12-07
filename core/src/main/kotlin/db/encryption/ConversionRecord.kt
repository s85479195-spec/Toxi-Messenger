// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.security.MessageDigest

private const val DIGEST = "SHA-256"
private const val BUFFER_BYTES = 64 * 1024
private const val SEPARATOR = ' '

/**
 * What the plaintext database looked like when the encrypted one was made
 * from it: a digest of each of its files. A plaintext file found later
 * next to the encrypted database is a copy that may be deleted only if it
 * still has the digest recorded here. Anything else may hold rows the
 * encrypted database does not have, and is kept.
 *
 * The digests identify content; they protect nothing and are no secret
 * (the files they describe lie next to them in the clear).
 */
internal class ConversionRecord(private val file: File, private val durable: DurableFiles) {
    /** Records [sources] as they are now. Files that do not exist or are empty are left out. */
    @Throws(IOException::class)
    fun write(sources: List<File>) {
        val text = sources.filter { it.isFile && it.length() > 0 }
            .joinToString("") { "${digestOf(it)}$SEPARATOR${it.name}\n" }
        file.writeText(text, Charsets.UTF_8)
        durable.sync(file)
    }

    /** Whether [candidate] is, byte for byte, a file that was recorded. False without a record. */
    @Throws(IOException::class)
    fun matches(candidate: File): Boolean {
        if (!file.isFile) return false
        val recorded = file.readLines(Charsets.UTF_8)
            .filter { it.contains(SEPARATOR) }
            .associate { it.substringAfter(SEPARATOR) to it.substringBefore(SEPARATOR) }
        return recorded[candidate.name] == digestOf(candidate)
    }

    @Throws(IOException::class)
    fun delete() = durable.delete(file)

    private fun digestOf(source: File): String {
        val digest = MessageDigest.getInstance(DIGEST)
        val buffer = ByteArray(BUFFER_BYTES)
        source.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

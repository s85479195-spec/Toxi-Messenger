// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.SecretKey

/**
 * The file operations whose order decides what a crash leaves behind.
 * They are an interface so that tests can stop the sequence at any of them.
 */
interface DurableFiles {
    /** Forces the content of [file] to storage. */
    @Throws(IOException::class)
    fun sync(file: File)

    /** Forces the entries of [directory] (a rename, a delete) to storage. */
    @Throws(IOException::class)
    fun syncDirectory(directory: File)

    /** Moves [from] to [to] in one step, replacing [to]: afterwards [to] is the old or the new file, never neither. */
    @Throws(IOException::class)
    fun rename(from: File, to: File)

    /** Deletes [file] if it exists. */
    @Throws(IOException::class)
    fun delete(file: File)
}

/**
 * The key that wraps the database key. On a device it lives in the Android
 * Keystore and cannot be read out; tests use a plain AES key.
 */
interface WrappingKeySource {
    /** The key, or null if there is none. */
    @Throws(GeneralSecurityException::class)
    fun get(): SecretKey?

    /** Makes a new key, replacing an existing one. */
    @Throws(GeneralSecurityException::class)
    fun create(): SecretKey

    @Throws(GeneralSecurityException::class)
    fun delete()
}

/** The wrapped database key in a file of its own, replaced in one step when it is written. */
class WrappedKeyFile(private val file: File, private val files: DurableFiles) {
    private val temporary = File(file.path + ".tmp")

    /** The blob, or null if there is no file. */
    @Throws(IOException::class)
    fun read(): ByteArray? = if (file.exists()) file.readBytes() else null

    @Throws(IOException::class)
    fun write(blob: ByteArray) {
        val directory = file.parentFile ?: throw IOException("The key file has no directory")
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create the key directory")
        temporary.writeBytes(blob)
        files.sync(temporary)
        files.rename(temporary, file)
        files.syncDirectory(directory)
    }

    @Throws(IOException::class)
    fun delete() {
        files.delete(temporary)
        files.delete(file)
    }
}

// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.content.Context
import android.util.Log
import im.toxi.core.db.encryption.AndroidDurableFiles
import im.toxi.core.db.encryption.DurableFiles
import im.toxi.core.vo.PublicKey
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject

private const val TAG = "AndroidSaveManager"
private const val EXTENSION = "tox"

/** Where the profile files are kept, as the bytes they hold: plain, or encrypted with toxencryptsave. */
interface SaveManager {
    fun list(): List<String>

    @Throws(IOException::class)
    fun save(pk: PublicKey, saveData: ByteArray)

    /**
     * Like [save], but [check] is given what was written, read back, before it replaces the old file;
     * if it throws, the old file stays.
     */
    @Throws(IOException::class)
    fun save(pk: PublicKey, saveData: ByteArray, check: (written: ByteArray) -> Unit) {
        check(saveData.copyOf())
        save(pk, saveData)
    }

    @Throws(IOException::class)
    fun load(pk: PublicKey): ByteArray?

    /**
     * Renames the profile file of [pk] so that it is no longer listed, without deleting it. [suffix] tells
     * it apart from other files that were set aside.
     */
    @Throws(IOException::class)
    fun setAside(pk: PublicKey, suffix: String)
}

/**
 * The profile files in [directory] (the app's private files), one per profile: `<public key>.tox`.
 *
 * A save writes a temporary file, forces it to storage, and renames it over the old one in one step;
 * afterwards the directory is forced to storage too. A crash at any point leaves the old or the new file,
 * complete. Versions before this one wrote through Android's `AtomicFile`; what an interrupted write of
 * that class left behind (`.bak` holds the complete old file on Android < 11, `.new` a partial new one on
 * Android 11 and later) is put right before a profile is read or written, as `AtomicFile` itself does.
 */
class AndroidSaveManager(private val directory: File, private val files: DurableFiles) : SaveManager {
    @Inject constructor(context: Context) : this(context.filesDir, AndroidDurableFiles)

    override fun list(): List<String> = directory.listFiles().orEmpty()
        .mapNotNull { file ->
            when {
                file.extension == EXTENSION -> file.nameWithoutExtension
                // An interrupted write of an older version: the profile is there, only under this name.
                file.name.endsWith(".$EXTENSION.bak") -> file.name.removeSuffix(".$EXTENSION.bak")
                else -> null
            }
        }
        .distinct()

    override fun save(pk: PublicKey, saveData: ByteArray) = save(pk, saveData) {}

    override fun save(pk: PublicKey, saveData: ByteArray, check: (written: ByteArray) -> Unit) {
        Log.i(TAG, "Saving profile")
        recoverInterruptedWrite(pk)
        val target = fileFor(pk)
        val temporary = File(target.path + ".tmp")
        try {
            FileOutputStream(temporary).use { it.write(saveData) }
            files.sync(temporary)
            check(temporary.readBytes())
            files.rename(temporary, target)
        } catch (e: IOException) {
            deleteQuietly(temporary)
            throw e
        } catch (e: RuntimeException) {
            deleteQuietly(temporary)
            throw e
        }
        // From here on the new file is the profile, whatever follows: a failure now must not make it look
        // as if the old one were still in place.
        syncDirectoryQuietly()
    }

    override fun load(pk: PublicKey): ByteArray? {
        recoverInterruptedWrite(pk)
        val file = fileFor(pk)
        return if (file.exists()) file.readBytes() else null
    }

    override fun setAside(pk: PublicKey, suffix: String) {
        recoverInterruptedWrite(pk)
        val file = fileFor(pk)
        if (!file.exists()) return
        files.rename(file, File(file.path + ".$suffix"))
        syncDirectoryQuietly()
    }

    /** What `AtomicFile.openRead` does: a backup is the last complete version, a new file is unfinished. */
    private fun recoverInterruptedWrite(pk: PublicKey) {
        val file = fileFor(pk)
        val backup = File(file.path + ".bak")
        val unfinished = File(file.path + ".new")
        if (backup.exists()) {
            Log.w(TAG, "Restoring the profile from an interrupted write")
            files.rename(backup, file)
            files.syncDirectory(directory)
        }
        if (unfinished.exists()) files.delete(unfinished)
    }

    private fun syncDirectoryQuietly() {
        try {
            files.syncDirectory(directory)
        } catch (e: IOException) {
            // Only a power failure could still undo the rename, and it would leave the old file, complete.
            Log.w(TAG, "The directory of the profiles could not be synced (${e.javaClass.simpleName})")
        }
    }

    private fun deleteQuietly(file: File) {
        try {
            files.delete(file)
        } catch (_: IOException) {
            // The next save overwrites it.
        }
    }

    private fun fileFor(pk: PublicKey) = File(directory, "${pk.string()}.$EXTENSION")
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * The files of the database. The encrypted database has a name of its own
 * instead of taking over the plaintext one's: its `-wal` and `-journal`
 * files then can never be mistaken for leftovers of the plaintext database,
 * whatever a crash leaves behind, and "the encrypted file exists" alone
 * says that the migration is done.
 */
class DatabaseFiles(val plaintext: File, val encrypted: File) {
    /** Where the encrypted copy is built before it becomes [encrypted] in one step. */
    val temporary = File(encrypted.path + ".tmp")
}

/** Why the database cannot be read. */
enum class UnreadableReason {
    KeyFileMissing,
    KeyFileUnreadable,
    WrappingKeyMissing,
    WrappingKeyInvalid,
    KeyRejected,
    KeystoreError,

    /** The key is there, but the database does not open with it or is damaged. */
    DatabaseRejected,

    /** The database library does not load. */
    CipherLibrary,
}

/** Why there is no encrypted database. */
enum class NotEncryptedReason {
    /** The database library does not load. */
    CipherLibrary,

    /** No key could be created, wrapped or stored. */
    Keystore,

    /** The existing plaintext database could not be read. */
    SourceUnreadable,

    /** Writing the encrypted copy failed, for instance for lack of space. */
    ExportFailed,

    /** The encrypted copy did not match the original. */
    VerificationFailed,

    /** The encrypted copy could not be put in place. */
    ReplaceFailed,
}

sealed interface DatabaseEncryptionState {
    /**
     * The database is encrypted, or there is none yet and it will be created with [key].
     *
     * @property migrated an existing plaintext database was converted just now.
     * @property plaintextLeftover files of the old plaintext database could not be deleted.
     */
    class Encrypted(val key: DatabaseKey, val migrated: Boolean, val plaintextLeftover: Boolean) :
        DatabaseEncryptionState

    /** An encrypted database exists and cannot be read. Nothing was changed. */
    data class Unreadable(val reason: UnreadableReason) : DatabaseEncryptionState

    /**
     * No encrypted database could be set up. A plaintext database, if there
     * was one, is unchanged and still the one to use.
     */
    data class NotEncrypted(val reason: NotEncryptedReason) : DatabaseEncryptionState
}

private val SIDECARS = listOf("-wal", "-shm", "-journal")

private class MigrationException(val reason: NotEncryptedReason, cause: Throwable? = null) : IOException(cause)

/**
 * Decides, before the database is opened, what is on disk and brings it to
 * "encrypted" where it can:
 *
 * - nothing there: make a key; the database is created encrypted;
 * - a plaintext database from an older version: build an encrypted copy
 *   next to it, compare the two, put the copy in place in one step, and
 *   only then delete the plaintext files;
 * - an encrypted database: load the key and check that it opens.
 *
 * Every step can be repeated. Whatever interrupts [prepare], the next call
 * finds either the untouched plaintext database (and starts over) or the
 * complete encrypted one (and finishes the cleanup). Nothing is ever
 * deleted that is the only copy of the data, except by [discardUnreadable],
 * which is the user's explicit decision.
 *
 * Not thread safe; the caller runs one call at a time and none while the
 * database is open.
 */
class DatabaseEncryption(
    private val files: DatabaseFiles,
    private val vault: DatabaseKeyVault,
    private val ops: CipherDatabaseOps,
    private val durable: DurableFiles,
) {
    /** A plaintext database is waiting to be converted, which takes time in proportion to its size. */
    val migrationPending: Boolean
        get() = !hasContent(files.encrypted) && hasContent(files.plaintext)

    fun prepare(): DatabaseEncryptionState {
        val encryptedExists = hasContent(files.encrypted)
        try {
            ops.checkAvailable()
        } catch (_: IOException) {
            return if (encryptedExists) {
                DatabaseEncryptionState.Unreadable(UnreadableReason.CipherLibrary)
            } else {
                DatabaseEncryptionState.NotEncrypted(NotEncryptedReason.CipherLibrary)
            }
        }
        return if (encryptedExists) openExisting() else createOrMigrate()
    }

    /**
     * Deletes an encrypted database that cannot be read, together with its
     * key, and starts over. Only on the user's decision: the history in it
     * is gone for good.
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun discardUnreadable(): DatabaseEncryptionState {
        deleteWithSidecars(files.encrypted)
        durable.syncDirectory(directoryOf(files.encrypted))
        vault.clear()
        return prepare()
    }

    private fun openExisting(): DatabaseEncryptionState {
        val key = when (val loaded = vault.load()) {
            is DatabaseKeyVault.LoadResult.Loaded -> loaded.key
            is DatabaseKeyVault.LoadResult.Unavailable ->
                return DatabaseEncryptionState.Unreadable(loaded.reason.toUnreadableReason())
        }
        try {
            ops.summarize(files.encrypted, key)
        } catch (_: IOException) {
            key.destroy()
            return DatabaseEncryptionState.Unreadable(UnreadableReason.DatabaseRejected)
        }
        // The encrypted database is complete (it only ever appears under its name in one step), so
        // whatever is left of the plaintext one is a copy that an interrupted cleanup did not get to.
        val leftover = !removeQuietly { deleteWithSidecars(files.plaintext) }
        removeQuietly { deleteWithSidecars(files.temporary) }
        return DatabaseEncryptionState.Encrypted(key, migrated = false, plaintextLeftover = leftover)
    }

    private fun createOrMigrate(): DatabaseEncryptionState {
        // No encrypted database exists, so nothing depends on a key that may be stored: one that
        // cannot be used any more is replaced.
        val key = when (val loaded = vault.load()) {
            is DatabaseKeyVault.LoadResult.Loaded -> loaded.key
            is DatabaseKeyVault.LoadResult.Unavailable -> try {
                vault.createNew()
            } catch (_: IOException) {
                return DatabaseEncryptionState.NotEncrypted(NotEncryptedReason.Keystore)
            } catch (_: GeneralSecurityException) {
                return DatabaseEncryptionState.NotEncrypted(NotEncryptedReason.Keystore)
            }
        }

        if (!hasContent(files.plaintext)) {
            // Nothing to convert. Empty files of either name would only confuse the next start.
            val clean = removeQuietly {
                deleteWithSidecars(files.temporary)
                deleteWithSidecars(files.encrypted)
                deleteWithSidecars(files.plaintext)
            }
            if (!clean) {
                key.destroy()
                return DatabaseEncryptionState.NotEncrypted(NotEncryptedReason.ReplaceFailed)
            }
            return DatabaseEncryptionState.Encrypted(key, migrated = false, plaintextLeftover = false)
        }

        try {
            migrate(key)
        } catch (e: MigrationException) {
            key.destroy()
            removeQuietly { deleteWithSidecars(files.temporary) }
            return DatabaseEncryptionState.NotEncrypted(e.reason)
        }
        val leftover = !removeQuietly {
            deleteWithSidecars(files.plaintext)
            durable.syncDirectory(directoryOf(files.plaintext))
        }
        return DatabaseEncryptionState.Encrypted(key, migrated = true, plaintextLeftover = leftover)
    }

    /** Leaves [DatabaseFiles.encrypted] in place, or throws and leaves the plaintext database as the one to use. */
    private fun migrate(key: DatabaseKey) {
        val temporary = files.temporary
        step(NotEncryptedReason.ExportFailed) {
            deleteWithSidecars(temporary)
            deleteWithSidecars(files.encrypted)
        }
        val original = step(NotEncryptedReason.SourceUnreadable) {
            if (!hasPlainSqliteHeader(files.plaintext)) throw IOException("Not a plain SQLite database")
            ops.summarize(files.plaintext, null)
        }
        step(NotEncryptedReason.ExportFailed) {
            ops.exportEncrypted(files.plaintext, temporary, key)
            durable.sync(temporary)
        }
        step(NotEncryptedReason.VerificationFailed) {
            if (!hasContent(temporary) ||
                hasPlainSqliteHeader(temporary)
            ) {
                throw IOException("The copy is not encrypted")
            }
            val copy = ops.summarize(temporary, key)
            if (copy != original) throw IOException("The copy differs from the original")
            // All of the copy has to be in the one file that is about to be renamed.
            if (SIDECARS.any {
                    hasContent(File(temporary.path + it))
                }
            ) {
                throw IOException("The copy is not self-contained")
            }
            // The original must not have changed while it was copied.
            if (ops.summarize(files.plaintext, null) != original) throw IOException("The original changed")
        }
        step(NotEncryptedReason.ReplaceFailed) {
            deleteSidecars(temporary)
            durable.rename(temporary, files.encrypted)
            durable.syncDirectory(directoryOf(files.encrypted))
        }
    }

    private inline fun <T> step(reason: NotEncryptedReason, block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw MigrationException(reason, e)
    }

    private fun deleteWithSidecars(file: File) {
        // The main file first: without it the others mean nothing, so no state in between can be misread.
        durable.delete(file)
        deleteSidecars(file)
    }

    private fun deleteSidecars(file: File) = SIDECARS.forEach { durable.delete(File(file.path + it)) }

    private inline fun removeQuietly(block: () -> Unit): Boolean = try {
        block()
        true
    } catch (_: IOException) {
        false
    }

    private fun hasContent(file: File) = file.isFile && file.length() > 0

    private fun directoryOf(file: File): File = file.absoluteFile.parentFile ?: throw IOException("No directory")
}

private fun KeyUnavailableReason.toUnreadableReason() = when (this) {
    KeyUnavailableReason.KeyFileMissing -> UnreadableReason.KeyFileMissing
    KeyUnavailableReason.KeyFileUnreadable -> UnreadableReason.KeyFileUnreadable
    KeyUnavailableReason.WrappingKeyMissing -> UnreadableReason.WrappingKeyMissing
    KeyUnavailableReason.WrappingKeyInvalid -> UnreadableReason.WrappingKeyInvalid
    KeyUnavailableReason.KeyRejected -> UnreadableReason.KeyRejected
    KeyUnavailableReason.KeystoreError -> UnreadableReason.KeystoreError
}

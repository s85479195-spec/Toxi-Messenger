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

    /** Digests of the plaintext files [encrypted] was made from (see [ConversionRecord]). */
    val conversionRecord = File(encrypted.path + ".source")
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

/** What is left of the plaintext database next to the encrypted one. */
enum class PlaintextRemains {
    None,

    /** The files the encrypted database was made from; they could not be deleted yet. */
    Stale,

    /**
     * Files that are not, or cannot be shown to be, what the encrypted
     * database was made from. They may hold rows it lacks, so they are
     * neither used nor deleted.
     */
    Unverified,
}

sealed interface DatabaseEncryptionState {
    /**
     * The database is encrypted, or there is none yet and it will be created with [key].
     *
     * @property migrated an existing plaintext database was converted just now.
     * @property plaintext files of the old plaintext database that are still there.
     */
    class Encrypted(val key: DatabaseKey, val migrated: Boolean, val plaintext: PlaintextRemains) :
        DatabaseEncryptionState {
        val plaintextLeftover: Boolean get() = plaintext != PlaintextRemains.None
    }

    /** An encrypted database exists and cannot be read. Nothing was changed. */
    data class Unreadable(val reason: UnreadableReason) : DatabaseEncryptionState

    /**
     * No encrypted database exists and none could be set up. A plaintext
     * database, if there was one, is unchanged and still the one to use.
     */
    data class NotEncrypted(val reason: NotEncryptedReason) : DatabaseEncryptionState
}

private val SIDECARS = listOf("-wal", "-shm", "-journal")

private class MigrationException(val reason: NotEncryptedReason, cause: Throwable? = null) : IOException(cause)

/**
 * Decides, before the database is opened, what is on disk and brings it to
 * "encrypted" where it can. The files alone decide, never what an earlier
 * call returned:
 *
 * - an encrypted database: load the key and check that it fits. From the
 *   moment this file exists it is the database. The answer is then
 *   [DatabaseEncryptionState.Encrypted] or
 *   [DatabaseEncryptionState.Unreadable], never "not encrypted", whatever
 *   else lies next to it;
 * - no encrypted database, a plaintext one from an older version: build an
 *   encrypted copy next to it, compare the two, put the copy in place in
 *   one step, and only then delete the plaintext files;
 * - nothing: make a key; the database is created encrypted.
 *
 * Every step can be repeated. Whatever interrupts [prepare], the next call
 * finds either the untouched plaintext database (and starts over) or the
 * complete encrypted one (and finishes the cleanup).
 *
 * Plaintext files next to an encrypted database are deleted only if they
 * are byte for byte what that database was made from ([ConversionRecord]).
 * Nothing is ever deleted that is the only copy of the data, except by
 * [discardUnreadable], which is the user's explicit decision.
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
    private val record = ConversionRecord(files.conversionRecord, durable)

    /** The one definition of "there is an encrypted database": its file has content. */
    val encryptedDatabaseExists: Boolean
        get() = hasContent(files.encrypted)

    /** A plaintext database is waiting to be converted, which takes time in proportion to its size. */
    val migrationPending: Boolean
        get() = !encryptedDatabaseExists && hasContent(files.plaintext)

    fun prepare(): DatabaseEncryptionState {
        val encryptedExists = encryptedDatabaseExists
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
     * key and with whatever is left of an older plaintext database, and
     * starts over. Only on the user's decision: the history is gone for
     * good.
     *
     * If this throws, part of it may already be deleted; [prepare] then
     * says what is left.
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun discardUnreadable(): DatabaseEncryptionState {
        // The plaintext files first: left behind, they would be converted by the next start and bring
        // back, as the "new" history, an old state of the one the user has just deleted.
        deleteWithSidecars(files.plaintext)
        record.delete()
        deleteWithSidecars(files.temporary)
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
            // Only that the key fits. The content was checked when the database was made; reading all
            // of it again on every start would cost time in proportion to the history.
            ops.probe(files.encrypted, key)
        } catch (_: IOException) {
            key.destroy()
            return DatabaseEncryptionState.Unreadable(UnreadableReason.DatabaseRejected)
        }
        removeQuietly { deleteWithSidecars(files.temporary) }
        return DatabaseEncryptionState.Encrypted(key, migrated = false, removeConvertedPlaintext(nameSynced = false))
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
                record.delete()
            }
            if (!clean) {
                key.destroy()
                return DatabaseEncryptionState.NotEncrypted(NotEncryptedReason.ReplaceFailed)
            }
            return DatabaseEncryptionState.Encrypted(key, migrated = false, PlaintextRemains.None)
        }

        val nameSynced = try {
            migrate(key)
        } catch (e: MigrationException) {
            if (!encryptedDatabaseExists) {
                key.destroy()
                removeQuietly {
                    deleteWithSidecars(files.temporary)
                    record.delete()
                }
                return DatabaseEncryptionState.NotEncrypted(e.reason)
            }
            // The copy is in place although a step reported a failure. It is the database from now
            // on; only the cleanup waits for a start on which everything works.
            false
        }
        // Without the directory entry of the encrypted database on storage, a power failure could
        // leave neither file. The plaintext files then stay until the next start has synced it.
        val remains = if (nameSynced) removeConvertedPlaintext(nameSynced = true) else PlaintextRemains.Stale
        return DatabaseEncryptionState.Encrypted(key, migrated = true, remains)
    }

    /**
     * Leaves [DatabaseFiles.encrypted] in place, or throws and leaves the plaintext database as the
     * one to use.
     *
     * @return whether the new name is on storage, which the deletion of the plaintext files waits for.
     */
    private fun migrate(key: DatabaseKey): Boolean {
        val temporary = files.temporary
        step(NotEncryptedReason.ExportFailed) {
            deleteWithSidecars(temporary)
            deleteWithSidecars(files.encrypted)
            record.delete()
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
            // Counts alone would accept a damaged page: every page and the structure are checked too.
            ops.checkIntegrity(temporary, key)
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
            // What the copy was made from, so that a later start can tell these files from others.
            record.write(plaintextFiles())
            durable.rename(temporary, files.encrypted)
        }
        // From here on the encrypted database exists, and no failure may make this a failed
        // conversion any more: the caller would go on with the plaintext database, and the next
        // start would take that one for a leftover.
        return removeQuietly { durable.syncDirectory(directoryOf(files.encrypted)) }
    }

    /**
     * Deletes the plaintext files that the encrypted database was made from. Called only while that
     * database exists and opens.
     */
    private fun removeConvertedPlaintext(nameSynced: Boolean): PlaintextRemains {
        val present = plaintextFiles().filter { it.exists() }
        if (present.isEmpty()) {
            removeQuietly { record.delete() }
            return PlaintextRemains.None
        }
        val converted = try {
            present.all { isDerived(it) || !hasContent(it) || record.matches(it) }
        } catch (_: IOException) {
            false
        }
        if (!converted) return PlaintextRemains.Unverified
        val removed = removeQuietly {
            val directory = directoryOf(files.plaintext)
            if (!nameSynced) durable.syncDirectory(directoryOf(files.encrypted))
            deleteWithSidecars(files.plaintext)
            durable.syncDirectory(directory)
            record.delete()
        }
        return if (removed) PlaintextRemains.None else PlaintextRemains.Stale
    }

    private fun plaintextFiles(): List<File> =
        listOf(files.plaintext) + SIDECARS.map { File(files.plaintext.path + it) }

    /** The shared-memory file is an index of the write-ahead log and holds no rows of its own. */
    private fun isDerived(file: File) = file.name.endsWith("-shm")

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

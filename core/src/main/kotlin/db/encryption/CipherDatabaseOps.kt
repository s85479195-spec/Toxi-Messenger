// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException

/** What must be the same in a database and its encrypted copy. */
data class DatabaseSummary(
    /** `PRAGMA user_version`, which Room uses as the schema version. */
    val userVersion: Int,
    /** Number of entries in the schema: tables, indices, views, triggers. */
    val schemaObjects: Int,
    /** Number of rows of every table. */
    val rowCounts: Map<String, Long>,
)

/** The database cannot be opened or read: wrong key, damaged file, or not a database. */
class DatabaseUnreadableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The database library itself cannot be used on this device. */
class CipherUnavailableException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * The database operations of the migration to an encrypted database. On a
 * device they are SQLCipher's; tests replace them, because SQLCipher's
 * native library does not load on the build machine's JVM.
 */
interface CipherDatabaseOps {
    /** @throws CipherUnavailableException if the library cannot be loaded. */
    @Throws(IOException::class)
    fun checkAvailable()

    /**
     * Opens the encrypted database [file] with [key] and reads its first
     * page, which shows whether the key fits. Costs the same however large
     * the database is; this is what every start does.
     *
     * @throws DatabaseUnreadableException if the database does not open with [key].
     */
    @Throws(IOException::class)
    fun probe(file: File, key: DatabaseKey)

    /**
     * Opens [file] with [key], or as a plain SQLite database if [key] is
     * null, and reads all of it once: every row of every table is counted.
     * Takes time in proportion to the size; for the conversion only.
     *
     * @throws DatabaseUnreadableException if that does not work.
     */
    @Throws(IOException::class)
    fun summarize(file: File, key: DatabaseKey?): DatabaseSummary

    /**
     * Has the database library check every page of the encrypted database
     * [file] (its authentication codes) and the structure of the database
     * in them.
     *
     * @throws DatabaseUnreadableException if anything is reported.
     */
    @Throws(IOException::class)
    fun checkIntegrity(file: File, key: DatabaseKey)

    /**
     * Writes an encrypted copy of the plain SQLite database [plaintext] to
     * [encrypted], which must not exist. [plaintext] keeps its content.
     */
    @Throws(IOException::class)
    fun exportEncrypted(plaintext: File, encrypted: File, key: DatabaseKey)
}

private val SQLITE_MAGIC = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

/**
 * Whether [file] starts like a plain SQLite database. An encrypted
 * SQLCipher database starts with its random salt instead.
 */
@Throws(IOException::class)
fun hasPlainSqliteHeader(file: File): Boolean {
    val header = ByteArray(SQLITE_MAGIC.size)
    val read = file.inputStream().use { it.read(header) }
    return read == header.size && header.contentEquals(SQLITE_MAGIC)
}

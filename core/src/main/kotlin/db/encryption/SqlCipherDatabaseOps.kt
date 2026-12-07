// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import android.database.SQLException
import androidx.sqlite.db.SupportSQLiteOpenHelper
import java.io.File
import java.io.IOException
import net.zetetic.database.DatabaseErrorHandler
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

private const val ATTACHED = "encrypted"

/** Never deletes a database: one that does not open with the key at hand may still be the user's history. */
private val KEEP_FILES = DatabaseErrorHandler { _, _ -> }

private object SqlCipherLibrary {
    private var loaded = false

    @Synchronized
    fun load() {
        if (loaded) return
        try {
            System.loadLibrary("sqlcipher")
        } catch (e: UnsatisfiedLinkError) {
            throw CipherUnavailableException("SQLCipher does not load", e)
        }
        loaded = true
    }
}

/**
 * The factory that makes Room open its database through SQLCipher with
 * [key]. The cipher settings are SQLCipher's defaults; the key is given in
 * the raw key form (see [DatabaseKey.toKeySpec]), so SQLCipher uses it as
 * it is.
 *
 * SQLCipher keeps the key for as long as the database is open: it needs
 * it for every connection it opens.
 */
@Throws(CipherUnavailableException::class)
fun sqlCipherOpenHelperFactory(key: DatabaseKey): SupportSQLiteOpenHelper.Factory {
    SqlCipherLibrary.load()
    return SupportOpenHelperFactory(key.toKeySpec())
}

/** [CipherDatabaseOps] with SQLCipher for Android. */
object SqlCipherDatabaseOps : CipherDatabaseOps {
    override fun checkAvailable() = SqlCipherLibrary.load()

    override fun probe(file: File, key: DatabaseKey) {
        SqlCipherLibrary.load()
        if (!file.isFile) throw DatabaseUnreadableException("There is no database file")
        try {
            // Opening already fails on a key that does not fit; the query makes that independent of
            // how the library goes about it. The schema is in the first page.
            withDatabase(file, key, SQLiteDatabase.OPEN_READONLY) { db ->
                db.long("SELECT count(*) FROM sqlite_master")
            }
        } catch (e: SQLException) {
            throw DatabaseUnreadableException("The database cannot be opened", e)
        }
    }

    /**
     * `PRAGMA cipher_integrity_check` verifies the authentication code of
     * every page and returns a row per failure; `PRAGMA integrity_check`
     * is SQLite's check of the b-trees and returns the single row `ok`.
     */
    override fun checkIntegrity(file: File, key: DatabaseKey) {
        SqlCipherLibrary.load()
        try {
            withDatabase(file, key, SQLiteDatabase.OPEN_READONLY) { db ->
                val pages = db.strings("PRAGMA cipher_integrity_check")
                if (pages.isNotEmpty()) throw DatabaseUnreadableException("${pages.size} damaged pages")
                val structure = db.strings("PRAGMA integrity_check")
                if (structure != listOf("ok")) throw DatabaseUnreadableException("The database structure is damaged")
            }
        } catch (e: SQLException) {
            throw DatabaseUnreadableException("The database cannot be checked", e)
        }
    }

    override fun summarize(file: File, key: DatabaseKey?): DatabaseSummary {
        SqlCipherLibrary.load()
        if (!file.isFile) throw DatabaseUnreadableException("There is no database file")
        try {
            // A plaintext database may have a write-ahead log to recover, which needs write access.
            val flags = if (key == null) SQLiteDatabase.OPEN_READWRITE else SQLiteDatabase.OPEN_READONLY
            return withDatabase(file, key, flags) { db ->
                val tables = db.strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
                DatabaseSummary(
                    userVersion = db.long("PRAGMA user_version").toInt(),
                    schemaObjects = db.long("SELECT count(*) FROM sqlite_master").toInt(),
                    rowCounts = tables.associateWith { db.long("SELECT count(*) FROM ${quoted(it)}") },
                )
            }
        } catch (e: SQLException) {
            throw DatabaseUnreadableException("The database cannot be read", e)
        }
    }

    /**
     * The conversion SQLCipher documents for an existing plaintext
     * database: attach a new database with the key and let
     * `sqlcipher_export` copy schema and rows into it. `user_version` is
     * not part of what it copies and is set afterwards.
     */
    override fun exportEncrypted(plaintext: File, encrypted: File, key: DatabaseKey) {
        SqlCipherLibrary.load()
        if (encrypted.exists()) throw IOException("The target of the export exists")
        val keySpec = key.toKeySpec()
        try {
            withDatabase(plaintext, null, SQLiteDatabase.OPEN_READWRITE) { db ->
                // The key is bound as bytes, not written into the statement, so it is in no SQL text.
                db.execSQL("ATTACH DATABASE ? AS $ATTACHED KEY ?", arrayOf<Any>(encrypted.path, keySpec))
                try {
                    // As a query: a statement run with rawExecSQL does not report its errors.
                    db.rawQuery("SELECT sqlcipher_export('$ATTACHED')", arrayOf<String>()).use { it.moveToFirst() }
                    db.execSQL("PRAGMA $ATTACHED.user_version = ${db.long("PRAGMA user_version")}")
                } finally {
                    db.execSQL("DETACH DATABASE $ATTACHED")
                }
            }
        } catch (e: SQLException) {
            throw IOException("The encrypted copy could not be written", e)
        } finally {
            keySpec.fill(0)
        }
    }

    private inline fun <T> withDatabase(file: File, key: DatabaseKey?, flags: Int, block: (SQLiteDatabase) -> T): T {
        // Without a key SQLCipher reads and writes plain SQLite files.
        val keySpec = key?.toKeySpec() ?: ByteArray(0)
        try {
            // The database keeps using this array while it is open; it is overwritten after the close.
            val db = SQLiteDatabase.openDatabase(file.path, keySpec, null, flags, KEEP_FILES, null)
            try {
                return block(db)
            } finally {
                db.close()
            }
        } finally {
            keySpec.fill(0)
        }
    }

    private fun SQLiteDatabase.long(sql: String): Long = rawQuery(sql, arrayOf<String>()).use { cursor ->
        if (!cursor.moveToFirst()) throw DatabaseUnreadableException("No result for a query")
        cursor.getLong(0)
    }

    private fun SQLiteDatabase.strings(sql: String): List<String> = rawQuery(sql, arrayOf<String>()).use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
    }

    private fun quoted(name: String) = "\"" + name.replace("\"", "\"\"") + "\""
}

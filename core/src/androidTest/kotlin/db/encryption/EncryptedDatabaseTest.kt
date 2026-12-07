// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import android.content.Context
import android.database.sqlite.SQLiteException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import im.toxi.core.db.ALL_MIGRATIONS
import im.toxi.core.db.Database
import java.io.File
import java.security.SecureRandom
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith

private const val PLAINTEXT = "enc-test-plain"
private const val ENCRYPTED = "enc-test-encrypted"
private const val MIGRATED = "enc-test-migration"
private const val ALIAS = "im.toxi.core_db.wrap.test"
private const val SECRET = "a message nobody but the two of us should read"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val MESSAGES = 250

/**
 * The real path on a device: SQLCipher's native library, the Android
 * Keystore, real files. The decisions around it are tested on the JVM with
 * fakes (DatabaseEncryptionTest); here it is shown that the pieces those
 * fakes stand for do what the fakes assume.
 */
@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val files = DatabaseFiles(context.getDatabasePath(PLAINTEXT), context.getDatabasePath(ENCRYPTED))
    private val keyFile = File(context.noBackupFilesDir, "enc-test.key")
    private val wrappingKeys = AndroidKeystoreWrappingKey(context, ALIAS)
    private val vault = DatabaseKeyVault(wrappingKeys, WrappedKeyFile(keyFile, AndroidDurableFiles))
    private val encryption = DatabaseEncryption(files, vault, SqlCipherDatabaseOps, AndroidDurableFiles)

    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        Database::class.java,
        emptyList(),
        sqlCipherOpenHelperFactory(MIGRATION_KEY),
    )

    @BeforeTest
    @AfterTest
    fun cleanUp() {
        for (name in listOf(PLAINTEXT, ENCRYPTED, "$ENCRYPTED.tmp", MIGRATED)) {
            for (suffix in listOf(
                "",
                "-wal",
                "-shm",
                "-journal",
            )) {
                File(context.getDatabasePath(name).path + suffix).delete()
            }
        }
        keyFile.delete()
        File(keyFile.path + ".tmp").delete()
        wrappingKeys.delete()
    }

    private fun room(name: String, factory: SupportSQLiteOpenHelper.Factory?): Database {
        val builder = Room.databaseBuilder(context, Database::class.java, name).addMigrations(*ALL_MIGRATIONS)
        factory?.let { builder.openHelperFactory(it) }
        return builder.build()
    }

    private fun fill(db: Database) {
        val sql = db.openHelper.writableDatabase
        sql.execSQL(
            "INSERT INTO contacts (public_key, name, status_message, last_message, status, connection_status, " +
                "typing, avatar_uri, has_unread_messages, draft_message) VALUES (?, 'robot', '', 0, 0, 0, 0, '', 0, '')",
            arrayOf<Any>(PK),
        )
        sql.beginTransaction()
        try {
            repeat(MESSAGES) { i ->
                sql.execSQL(
                    "INSERT INTO messages (conversation, message, sender, type, correlation_id, timestamp) " +
                        "VALUES (?, ?, 0, 0, ?, ?)",
                    arrayOf<Any>(PK, "$SECRET #$i", i, 1000L + i),
                )
            }
            sql.setTransactionSuccessful()
        } finally {
            sql.endTransaction()
        }
        sql.execSQL(
            "INSERT INTO friend_requests (public_key, message) VALUES (?, 'hello')",
            arrayOf<Any>(PK.reversed()),
        )
    }

    private fun messagesOf(db: Database): List<String> =
        db.openHelper.readableDatabase.query("SELECT message FROM messages ORDER BY id").use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
        }

    private fun contains(file: File, text: String): Boolean {
        val haystack = file.readBytes()
        val needle = text.toByteArray()
        return (0..haystack.size - needle.size).any { start ->
            needle.indices.all { haystack[start + it] == needle[it] }
        }
    }

    private fun newKey() = DatabaseKey.generate(SecureRandom())

    @Test
    fun a_new_encrypted_database_is_not_readable_as_plain_SQLite() {
        val key = newKey()
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            fill(this)
            assertEquals(MESSAGES, messagesOf(this).size)
            close()
        }

        assertFalse(hasPlainSqliteHeader(files.encrypted))
        assertFalse(contains(files.encrypted, SECRET))
        assertFalse(contains(files.encrypted, PK))
        // The platform's SQLite cannot open it. (Opened read-only and without Room, so that nothing
        // reacts to the failure by deleting the file.)
        assertFailsWith<SQLiteException> {
            android.database.sqlite.SQLiteDatabase.openDatabase(
                files.encrypted.path,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
            ).use { it.rawQuery("SELECT count(*) FROM sqlite_master", null).use { c -> c.moveToFirst() } }
        }
        // With the key everything is there again.
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            assertEquals(List(MESSAGES) { "$SECRET #$it" }, messagesOf(this))
            close()
        }
    }

    @Test
    fun the_wrong_key_does_not_open_the_database_and_does_not_delete_it() {
        room(ENCRYPTED, sqlCipherOpenHelperFactory(newKey())).apply {
            fill(this)
            close()
        }
        val before = files.encrypted.readBytes()

        assertFailsWith<DatabaseUnreadableException> { SqlCipherDatabaseOps.summarize(files.encrypted, newKey()) }
        assertFailsWith<DatabaseUnreadableException> { SqlCipherDatabaseOps.summarize(files.encrypted, null) }
        val wrong = room(ENCRYPTED, sqlCipherOpenHelperFactory(newKey()))
        assertFailsWith<SQLiteException> { messagesOf(wrong) }
        wrong.close()

        assertContentEquals(before, files.encrypted.readBytes())
    }

    @Test
    fun a_key_given_as_a_passphrase_of_the_same_bytes_does_not_open_the_database() {
        // Shows that the key is used as a raw key: were it run through the passphrase derivation,
        // the raw bytes as a passphrase would be a different key.
        val key = newKey()
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            fill(this)
            close()
        }
        val asPassphrase = net.zetetic.database.sqlcipher.SupportOpenHelperFactory(key.copyBytes())
        val wrong = room(ENCRYPTED, asPassphrase)
        assertFailsWith<SQLiteException> { messagesOf(wrong) }
        wrong.close()
    }

    @Test
    fun a_plaintext_database_is_converted_with_all_its_rows() {
        // An installation of an older version: plain SQLite in WAL mode, as Room makes it.
        room(PLAINTEXT, null).apply {
            fill(this)
            close()
        }
        assertTrue(hasPlainSqliteHeader(files.plaintext))
        assertTrue(contains(files.plaintext, SECRET) || contains(File(files.plaintext.path + "-wal"), SECRET))
        val original = SqlCipherDatabaseOps.summarize(files.plaintext, null)
        assertEquals(MESSAGES.toLong(), original.rowCounts["messages"])
        assertEquals(5, original.userVersion)
        assertTrue(encryption.migrationPending)

        val state = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())

        assertTrue(state.migrated)
        assertFalse(state.plaintextLeftover)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) assertFalse(File(files.plaintext.path + suffix).exists())
        assertFalse(files.temporary.exists())
        assertFalse(hasPlainSqliteHeader(files.encrypted))
        assertFalse(contains(files.encrypted, SECRET))
        assertEquals(original, SqlCipherDatabaseOps.summarize(files.encrypted, state.key))
        // Room accepts the copy as its database (schema and version) and reads every row.
        room(ENCRYPTED, sqlCipherOpenHelperFactory(state.key)).apply {
            assertEquals(List(MESSAGES) { "$SECRET #$it" }, messagesOf(this))
            openHelper.readableDatabase.query("SELECT name FROM contacts WHERE public_key = ?", arrayOf<Any>(PK)).use {
                assertTrue(it.moveToFirst())
                assertEquals("robot", it.getString(0))
            }
            close()
        }

        // The next start finds the encrypted database and the same key.
        val again = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())
        assertFalse(again.migrated)
        assertContentEquals(state.key.copyBytes(), again.key.copyBytes())
    }

    @Test
    fun the_keystore_wraps_the_key_and_a_lost_keystore_key_is_reported() {
        val state = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())
        val raw = state.key.copyBytes()
        // The file holds the wrapped key, not the key.
        assertFalse(keyFile.readBytes().toList().windowed(raw.size).any { it == raw.toList() })
        assertContentEquals(raw, assertIs<DatabaseKeyVault.LoadResult.Loaded>(vault.load()).key.copyBytes())
        room(ENCRYPTED, sqlCipherOpenHelperFactory(state.key)).apply {
            fill(this)
            close()
        }
        val database = files.encrypted.readBytes()

        // As after a keystore reset, or with the files on another device.
        wrappingKeys.delete()

        repeat(2) {
            assertEquals(
                DatabaseEncryptionState.Unreadable(UnreadableReason.WrappingKeyMissing),
                encryption.prepare(),
            )
            assertContentEquals(database, files.encrypted.readBytes())
        }

        // A wrapping key of another device does not fit either.
        wrappingKeys.create()
        assertEquals(DatabaseEncryptionState.Unreadable(UnreadableReason.KeyRejected), encryption.prepare())
        assertContentEquals(database, files.encrypted.readBytes())

        // Only the explicit decision deletes it.
        assertIs<DatabaseEncryptionState.Encrypted>(encryption.discardUnreadable())
        assertFalse(files.encrypted.exists())
    }

    @Test
    fun the_schema_migrations_run_on_an_encrypted_database() {
        migrationHelper.createDatabase(MIGRATED, 1).apply {
            execSQL(
                "INSERT INTO contacts (public_key, name, status_message, last_message, status, connection_status, " +
                    "typing, avatar_uri) VALUES (?, 'robot', '', 0, 0, 0, 0, '')",
                arrayOf<Any>(PK),
            )
            close()
        }
        assertFalse(hasPlainSqliteHeader(context.getDatabasePath(MIGRATED)))

        migrationHelper.runMigrationsAndValidate(MIGRATED, 5, true, *ALL_MIGRATIONS).use { db ->
            db.query("SELECT name, draft_message, has_unread_messages FROM contacts").use {
                assertTrue(it.moveToFirst())
                assertEquals("robot", it.getString(0))
                assertEquals("", it.getString(1))
                assertEquals(0, it.getInt(2))
            }
        }
    }

    private companion object {
        val MIGRATION_KEY: DatabaseKey = DatabaseKey.generate(SecureRandom())
    }
}

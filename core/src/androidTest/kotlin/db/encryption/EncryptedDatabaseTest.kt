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
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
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
private const val PASSPHRASE = "enc-test-passphrase"
private const val ALIAS = "im.toxi.core_db.wrap.test"
private const val SECRET = "a message nobody but the two of us should read"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val MESSAGES = 250

// SQLCipher 4 defaults.
private const val PAGE_SIZE = 4096
private const val SALT_SIZE = 16
private const val IV_SIZE = 16
private const val RESERVED = 80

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
        for (name in listOf(PLAINTEXT, ENCRYPTED, "$ENCRYPTED.tmp", MIGRATED, PASSPHRASE)) {
            for (suffix in listOf(
                "",
                "-wal",
                "-shm",
                "-journal",
                ".killed",
                "-wal.killed",
            )) {
                File(context.getDatabasePath(name).path + suffix).delete()
            }
        }
        files.conversionRecord.delete()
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

    /**
     * The first page of [file] decrypted with [aesKey] the way SQLCipher 4 lays a page out with its
     * default settings: the content, AES-256-CBC, then a 16 byte IV, then a 64 byte HMAC; in the
     * first page the 16 byte salt stands in the clear before the content. Returns the first bytes of
     * the content, which in an SQLite file are bytes 16 to 23 of the header.
     */
    private fun firstPageHeader(file: File, aesKey: ByteArray): List<Int> {
        val page = ByteArray(PAGE_SIZE)
        file.inputStream().use { assertEquals(PAGE_SIZE, it.read(page)) }
        val cipher = Cipher.getInstance("AES/CBC/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(aesKey, "AES"),
            IvParameterSpec(page, PAGE_SIZE - RESERVED, IV_SIZE),
        )
        val content = cipher.doFinal(page, SALT_SIZE, PAGE_SIZE - RESERVED - SALT_SIZE)
        return content.take(8).map { it.toInt() and 0xff }
    }

    /** What every SQLite file with 4096 byte pages and 80 reserved bytes has at these places of its header. */
    private fun assertSqliteHeader(header: List<Int>) {
        // Page size 4096, big endian.
        assertEquals(listOf(0x10, 0x00), header.subList(0, 2), "page size in $header")
        // Reserved bytes per page, then the three payload fractions SQLite fixes at 64, 32, 32.
        assertEquals(listOf(RESERVED, 64, 32, 32), header.subList(4, 8), "reserved bytes and fractions in $header")
    }

    @Test
    fun the_database_key_is_the_AES_key_of_the_pages_without_any_derivation() {
        // A known answer: if SQLCipher takes the key in its raw form, the 32 bytes are the AES key
        // of every page, and the first page decrypts with them, outside SQLCipher, to an SQLite
        // header. If it took the same text for a passphrase, the AES key would be derived from it
        // (PBKDF2) and this decryption would give noise.
        val key = newKey()
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            fill(this)
            close()
        }
        val raw = key.copyBytes()

        assertSqliteHeader(firstPageHeader(files.encrypted, raw))

        // The counter-check, so that the test above is known to be able to fail: a database made
        // with the same bytes as a passphrase does not decrypt this way.
        val passphraseFile = context.getDatabasePath(PASSPHRASE)
        room(PASSPHRASE, net.zetetic.database.sqlcipher.SupportOpenHelperFactory(raw.copyOf())).apply {
            fill(this)
            close()
        }
        val derived = firstPageHeader(passphraseFile, raw)
        assertFalse(
            derived.subList(0, 2) == listOf(0x10, 0x00) && derived.subList(4, 8) == listOf(RESERVED, 64, 32, 32),
            "a passphrase database decrypted with the passphrase bytes as the AES key: $derived",
        )
    }

    @Test
    fun the_library_settings_are_the_ones_the_page_layout_above_assumes() {
        val key = newKey()
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            val settings = openHelper.readableDatabase.query("PRAGMA cipher_settings").use { cursor ->
                buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
            }
            close()
            assertTrue("PRAGMA cipher_page_size = 4096;" in settings, "$settings")
            assertTrue("PRAGMA cipher_use_hmac = 1;" in settings, "$settings")
            assertTrue("PRAGMA cipher_hmac_algorithm = HMAC_SHA512;" in settings, "$settings")
            assertTrue("PRAGMA cipher_plaintext_header_size = 0;" in settings, "$settings")
        }
    }

    @Test
    fun the_key_bytes_given_as_a_passphrase_do_not_open_the_database() {
        // Fails for a raw key and would fail for a passphrase too; kept as a plain wrong-key case.
        // That the raw form is used is shown by the known-answer test above.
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
    fun the_start_check_accepts_the_right_key_only_and_the_integrity_check_finds_a_damaged_page() {
        val key = newKey()
        room(ENCRYPTED, sqlCipherOpenHelperFactory(key)).apply {
            fill(this)
            close()
        }

        SqlCipherDatabaseOps.probe(files.encrypted, key)
        assertFailsWith<DatabaseUnreadableException> { SqlCipherDatabaseOps.probe(files.encrypted, newKey()) }
        SqlCipherDatabaseOps.checkIntegrity(files.encrypted, key)

        // One bit in the second page: the row counts could still come out right.
        assertTrue(files.encrypted.length() > 2 * PAGE_SIZE)
        java.io.RandomAccessFile(files.encrypted, "rw").use { file ->
            file.seek(PAGE_SIZE + 100L)
            val byte = file.read()
            file.seek(PAGE_SIZE + 100L)
            file.write(byte xor 1)
        }
        assertFailsWith<DatabaseUnreadableException> { SqlCipherDatabaseOps.checkIntegrity(files.encrypted, key) }
    }

    /**
     * Leaves the files of the database [name] the way a killed process leaves them: [db] is still
     * open and has rows that are only in its write-ahead log; main file and log are copied as they
     * are, and the copies put in their place after the database was closed.
     */
    private fun asAfterAKill(name: String, db: Database): File {
        val main = context.getDatabasePath(name)
        val wal = File(main.path + "-wal")
        assertTrue(wal.length() > 0, "the test needs rows in the write-ahead log")
        val mainCopy = File(main.path + ".killed").apply { writeBytes(main.readBytes()) }
        val walCopy = File(wal.path + ".killed").apply { writeBytes(wal.readBytes()) }
        db.close()
        for (suffix in listOf("", "-wal", "-shm", "-journal")) File(main.path + suffix).delete()
        assertTrue(mainCopy.renameTo(main))
        assertTrue(walCopy.renameTo(wal))
        return wal
    }

    @Test
    fun an_encrypted_database_with_an_unfinished_write_ahead_log_opens_on_the_next_start() {
        val key = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare()).key
        val db = room(ENCRYPTED, sqlCipherOpenHelperFactory(key))
        fill(db)
        val wal = asAfterAKill(ENCRYPTED, db)
        assertFalse(contains(wal, SECRET))

        // The start check opens the database read-only; the log has to be no obstacle to that.
        val state = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())

        room(ENCRYPTED, sqlCipherOpenHelperFactory(state.key)).apply {
            assertEquals(List(MESSAGES) { "$SECRET #$it" }, messagesOf(this))
            close()
        }
    }

    @Test
    fun a_plaintext_database_with_rows_only_in_its_write_ahead_log_is_converted_with_them() {
        val db = room(PLAINTEXT, null)
        fill(db)
        val wal = asAfterAKill(PLAINTEXT, db)
        assertTrue(contains(wal, SECRET))

        val state = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())

        assertTrue(state.migrated)
        assertEquals(PlaintextRemains.None, state.plaintext)
        for (suffix in listOf("", "-wal", "-shm", "-journal")) assertFalse(File(files.plaintext.path + suffix).exists())
        assertFalse(files.conversionRecord.exists())
        room(ENCRYPTED, sqlCipherOpenHelperFactory(state.key)).apply {
            assertEquals(List(MESSAGES) { "$SECRET #$it" }, messagesOf(this))
            close()
        }
    }

    @Test
    fun plaintext_written_after_the_conversion_is_kept_next_to_the_encrypted_database() {
        room(PLAINTEXT, null).apply {
            fill(this)
            close()
        }
        val before = files.plaintext.readBytes()
        assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())
        // A plaintext database appears again and is not what the encrypted one was made from.
        files.plaintext.writeBytes(before)
        room(PLAINTEXT, null).apply {
            openHelper.writableDatabase.execSQL("DELETE FROM friend_requests")
            close()
        }
        val newer = files.plaintext.readBytes()

        val state = assertIs<DatabaseEncryptionState.Encrypted>(encryption.prepare())

        assertEquals(PlaintextRemains.Unverified, state.plaintext)
        assertContentEquals(newer, files.plaintext.readBytes())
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

        migrationHelper.runMigrationsAndValidate(MIGRATED, 11, true, *ALL_MIGRATIONS).use { db ->
            db.query(
                "SELECT name, draft_message, has_unread_messages, push_url_offered, push_url_approved, " +
                    "push_url_declined, last_read_id, muted, pinned, verified, verified_at FROM contacts",
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("robot", it.getString(0))
                assertEquals("", it.getString(1))
                assertEquals(0, it.getInt(2))
                assertTrue(it.isNull(3))
                assertTrue(it.isNull(4))
                assertTrue(it.isNull(5))
                // Version 10: no message, nothing read; not muted, not pinned.
                assertEquals(0L, it.getLong(6))
                assertEquals(0, it.getInt(7))
                assertEquals(0, it.getInt(8))
                // Version 11: not verified.
                assertEquals(0, it.getInt(9))
                assertTrue(it.isNull(10))
            }
            // Version 7 added the group tables, empty; version 8 two columns of group_chats.
            db.query("SELECT COUNT(*), COUNT(muted), COUNT(last_read_id) FROM group_chats").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            // Version 9 the table of ignored peers, empty.
            db.query("SELECT COUNT(*) FROM group_ignored_peers").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            // Version 10 an index on the messages of a chat.
            db.query("SELECT COUNT(*) FROM sqlite_master WHERE name = 'index_messages_conversation'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }
    }

    private companion object {
        val MIGRATION_KEY: DatabaseKey = DatabaseKey.generate(SecureRandom())
    }
}

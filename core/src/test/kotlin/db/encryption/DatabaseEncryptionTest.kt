// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.KeyStoreException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

private val HISTORY = DatabaseSummary(
    userVersion = 5,
    schemaObjects = 9,
    rowCounts = mapOf(
        "contacts" to 12L,
        "messages" to 3456L,
        "friend_requests" to 1L,
        "file_transfers" to 7L,
        "user" to 1L,
    ),
)

/**
 * The decisions around the encrypted database, with fakes for SQLCipher,
 * the keystore and the file operations (see Fakes.kt). The real ones are
 * exercised by the instrumented tests.
 */
class DatabaseEncryptionTest {
    private val root: File = Files.createTempDirectory("dbenc").toFile()
    private val databases = File(root, "databases").apply { mkdirs() }
    private val files = DatabaseFiles(File(databases, "core_db"), File(databases, "core_db_enc"))
    private val keyFile = File(root, "no_backup/core_db.key")

    // The keystore outlives the process, like the files.
    private val wrappingKeyStore = FakeWrappingKeys()

    private class Run(
        val encryption: DatabaseEncryption,
        val ops: FakeCipherOps,
        val durable: FakeDurableFiles,
        val vault: DatabaseKeyVault,
        val plan: CrashPlan,
    )

    /** A process start: new objects over the same files and keystore. */
    private fun start(crashAt: Int? = null): Run {
        val plan = CrashPlan(crashAt)
        val durable = FakeDurableFiles(plan)
        val wrappingKeys = object : WrappingKeySource {
            override fun get() = wrappingKeyStore.get()
            override fun create() = plan.around("create wrapping key") { wrappingKeyStore.create() }
            override fun delete() = plan.around("delete wrapping key") { wrappingKeyStore.delete() }
        }
        val vault = DatabaseKeyVault(wrappingKeys, WrappedKeyFile(keyFile, durable))
        val ops = FakeCipherOps(plan)
        return Run(DatabaseEncryption(files, vault, ops, durable), ops, durable, vault, plan)
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun writePlaintextDatabase(withSidecars: Boolean = true) {
        FakeCipherOps.writePlaintext(files.plaintext, HISTORY)
        if (withSidecars) {
            File(files.plaintext.path + "-wal").writeText("write-ahead log")
            File(files.plaintext.path + "-shm").writeText("shared memory")
            File(files.plaintext.path + "-journal").writeText("")
        }
    }

    private fun databaseFiles(): List<String> = databases.list()!!.sorted()

    private fun storedKey(): DatabaseKey = assertIs<DatabaseKeyVault.LoadResult.Loaded>(start().vault.load()).key

    private fun encrypted(state: DatabaseEncryptionState) = assertIs<DatabaseEncryptionState.Encrypted>(state)

    // Fresh install

    @Test
    fun `a fresh install gets a key and no database file`() {
        val run = start()
        assertFalse(run.encryption.migrationPending)
        val state = encrypted(run.encryption.prepare())
        assertFalse(state.migrated)
        assertFalse(state.plaintextLeftover)
        assertTrue(keyFile.isFile)
        assertEquals(emptyList(), databaseFiles())
        assertContentEquals(state.key.copyBytes(), storedKey().copyBytes())
    }

    @Test
    fun `every start before the database exists uses the same key`() {
        val first = encrypted(start().encryption.prepare()).key.copyBytes()
        val second = encrypted(start().encryption.prepare()).key.copyBytes()
        assertContentEquals(first, second)
        assertEquals(1, wrappingKeyStore.created)
    }

    @Test
    fun `an existing encrypted database opens with the stored key and is left alone`() {
        val key = encrypted(start().encryption.prepare()).key
        FakeCipherOps.writeEncrypted(files.encrypted, HISTORY, key)
        val before = files.encrypted.readBytes()

        val run = start()
        val state = encrypted(run.encryption.prepare())
        assertFalse(state.migrated)
        assertContentEquals(key.copyBytes(), state.key.copyBytes())
        assertContentEquals(before, files.encrypted.readBytes())
        assertEquals(1, wrappingKeyStore.created)
    }

    @Test
    fun `a start with an encrypted database only checks that the key fits and does not read it in full`() {
        val key = encrypted(start().encryption.prepare()).key
        FakeCipherOps.writeEncrypted(files.encrypted, HISTORY, key)

        val run = start()
        encrypted(run.encryption.prepare())

        assertEquals(listOf("core_db_enc"), run.ops.probed)
        assertEquals(emptyList(), run.ops.summarized)
        // Nothing is written, synced or deleted either.
        assertEquals(emptyList(), run.durable.attempted)
    }

    // Migration of a plaintext database

    @Test
    fun `a plaintext database is converted and then removed with its side files`() {
        writePlaintextDatabase()
        val run = start()
        assertTrue(run.encryption.migrationPending)

        val state = encrypted(run.encryption.prepare())

        assertTrue(state.migrated)
        assertFalse(state.plaintextLeftover)
        assertEquals(listOf("core_db_enc"), databaseFiles())
        assertFalse(hasPlainSqliteHeader(files.encrypted))
        assertEquals(HISTORY, run.ops.summarize(files.encrypted, state.key))
        assertFalse(run.encryption.migrationPending)
    }

    @Test
    fun `the steps of the conversion run in the safe order`() {
        writePlaintextDatabase(withSidecars = false)
        val run = start()
        run.encryption.prepare()
        val steps = run.plan.points.filter { it.startsWith("after") }.map { it.removePrefix("after ") }
        val relevant = steps.dropWhile { it != "export" }
        assertEquals(
            listOf(
                "export",
                "sync core_db_enc.tmp",
                "sync core_db_enc.source",
                "rename core_db_enc.tmp to core_db_enc",
                "syncDirectory",
                "delete core_db",
                "syncDirectory",
                "delete core_db_enc.source",
            ),
            relevant,
        )
        // The copy is checked with the key, and the original once more, before the rename.
        assertEquals(listOf("core_db", "core_db", "core_db_enc.tmp", "core_db"), run.ops.summarized)
        assertEquals(listOf("core_db_enc.tmp"), run.ops.probed)
    }

    @Test
    fun `a second start after the conversion changes nothing`() {
        writePlaintextDatabase()
        val first = encrypted(start().encryption.prepare())
        val after = files.encrypted.readBytes()

        val second = encrypted(start().encryption.prepare())

        assertFalse(second.migrated)
        assertContentEquals(first.key.copyBytes(), second.key.copyBytes())
        assertContentEquals(after, files.encrypted.readBytes())
        assertEquals(listOf("core_db_enc"), databaseFiles())
    }

    @Test
    fun `a crash at any point leaves the old or the new database usable and the next start finishes`() {
        writePlaintextDatabase()
        val clean = start()
        clean.encryption.prepare()
        val pointCount = clean.plan.points.size
        assertTrue(pointCount > 20, "expected the fakes to offer many crash points, got $pointCount")

        for (crashAt in 1..pointCount) {
            // Back to an old installation with a plaintext database and no key.
            databases.listFiles()!!.forEach { it.delete() }
            keyFile.parentFile?.deleteRecursively()
            wrappingKeyStore.key = null
            writePlaintextDatabase()

            val crashed = start(crashAt)
            val where = try {
                crashed.encryption.prepare()
                fail("point $crashAt did not crash")
            } catch (crash: SimulatedCrash) {
                "crash $crashAt of $pointCount (${crash.at})"
            }

            // Right after the crash: one of the two databases is complete and readable.
            val probe = FakeCipherOps()
            if (files.encrypted.exists()) {
                assertEquals(HISTORY, probe.summarize(files.encrypted, storedKey()), where)
            } else {
                assertEquals(HISTORY, probe.summarize(files.plaintext, null), where)
            }

            // The next start completes the work, and the one after that has nothing left to do.
            val state = encrypted(start().encryption.prepare())
            assertEquals(listOf("core_db_enc"), databaseFiles(), where)
            assertEquals(HISTORY, probe.summarize(files.encrypted, state.key), where)
            assertFalse(state.plaintextLeftover, where)
            val again = encrypted(start().encryption.prepare())
            assertFalse(again.migrated, where)
            assertContentEquals(state.key.copyBytes(), again.key.copyBytes(), where)
        }
    }

    @Test
    fun `a crash followed by a crash still ends with the complete history`() {
        writePlaintextDatabase()
        val clean = start()
        clean.encryption.prepare()
        val pointCount = clean.plan.points.size

        for (first in 1..pointCount step 3) {
            for (second in 1..pointCount step 4) {
                databases.listFiles()!!.forEach { it.delete() }
                keyFile.parentFile?.deleteRecursively()
                wrappingKeyStore.key = null
                writePlaintextDatabase()

                for (crashAt in listOf(first, second)) {
                    try {
                        start(crashAt).encryption.prepare()
                    } catch (_: SimulatedCrash) {
                        // The process died; the next one starts below.
                    }
                }
                val state = encrypted(start().encryption.prepare())
                assertEquals(listOf("core_db_enc"), databaseFiles(), "crashes $first and $second")
                assertEquals(
                    HISTORY,
                    FakeCipherOps().summarize(files.encrypted, state.key),
                    "crashes $first and $second",
                )
            }
        }
    }

    @Test
    fun `leftovers of an interrupted attempt are not taken for a database`() {
        writePlaintextDatabase()
        files.temporary.writeText("half an encrypted database")
        File(files.temporary.path + "-journal").writeText("journal")

        val state = encrypted(start().encryption.prepare())

        assertTrue(state.migrated)
        assertEquals(listOf("core_db_enc"), databaseFiles())
        assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, state.key))
    }

    /** Dies right after the encrypted database got its name; the plaintext files are all still there. */
    private fun crashAfterTheRename() {
        writePlaintextDatabase()
        val clean = start()
        clean.encryption.prepare()
        val crashAt = clean.plan.points.indexOf("after rename core_db_enc.tmp to core_db_enc") + 1
        check(crashAt > 0)
        databases.listFiles()!!.forEach { it.delete() }
        keyFile.parentFile?.deleteRecursively()
        wrappingKeyStore.key = null
        writePlaintextDatabase()
        try {
            start(crashAt).encryption.prepare()
            fail("did not crash")
        } catch (_: SimulatedCrash) {
            // The process died.
        }
        check(files.plaintext.exists() && files.encrypted.exists())
    }

    @Test
    fun `plaintext files next to a complete encrypted database are removed`() {
        crashAfterTheRename()

        val state = encrypted(start().encryption.prepare())

        assertFalse(state.migrated)
        assertEquals(PlaintextRemains.None, state.plaintext)
        assertEquals(listOf("core_db_enc"), databaseFiles())
        assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, state.key))
    }

    @Test
    fun `the name of the encrypted database is synced before the plaintext files are deleted`() {
        crashAfterTheRename()

        val run = start()
        encrypted(run.encryption.prepare())

        val operations = run.durable.attempted
        assertTrue(operations.indexOf("syncDirectory") in 0 until operations.indexOf("delete core_db"), "$operations")
    }

    @Test
    fun `plaintext files that changed after the conversion are kept and reported`() {
        crashAfterTheRename()
        // Something wrote to the old database after the encrypted one was made from it.
        val wal = File(files.plaintext.path + "-wal")
        wal.writeText("write-ahead log with a message that exists nowhere else")
        val main = files.plaintext.readBytes()

        repeat(2) {
            val state = encrypted(start().encryption.prepare())

            assertEquals(PlaintextRemains.Unverified, state.plaintext)
            assertContentEquals(main, files.plaintext.readBytes())
            assertEquals("write-ahead log with a message that exists nowhere else", wal.readText())
            assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, state.key))
        }
    }

    @Test
    fun `a plaintext database of unknown origin next to an encrypted one is kept and reported`() {
        val key = encrypted(start().encryption.prepare()).key
        FakeCipherOps.writeEncrypted(files.encrypted, HISTORY, key)
        // No record says that the encrypted database was made from these files.
        writePlaintextDatabase()
        val main = files.plaintext.readBytes()

        val state = encrypted(start().encryption.prepare())

        assertEquals(PlaintextRemains.Unverified, state.plaintext)
        assertContentEquals(main, files.plaintext.readBytes())
        assertTrue(File(files.plaintext.path + "-wal").exists())
        assertFalse(start().encryption.migrationPending)
    }

    @Test
    fun `a record that does not fit the plaintext files does not let them be deleted`() {
        crashAfterTheRename()
        files.conversionRecord.writeText("0000 core_db\n")

        assertEquals(PlaintextRemains.Unverified, encrypted(start().encryption.prepare()).plaintext)
        assertTrue(files.plaintext.exists())
    }

    @Test
    fun `what a partly finished cleanup left behind is removed`() {
        crashAfterTheRename()
        // The main file went first; its side files and the record are what is left.
        files.plaintext.delete()

        val state = encrypted(start().encryption.prepare())

        assertEquals(PlaintextRemains.None, state.plaintext)
        assertEquals(listOf("core_db_enc"), databaseFiles())
    }

    @Test
    fun `plaintext files that cannot be deleted are reported`() {
        writePlaintextDatabase()
        val run = start()
        run.durable.failOn = { it == "delete core_db-wal" }

        val state = encrypted(run.encryption.prepare())

        assertEquals(PlaintextRemains.Stale, state.plaintext)
        assertTrue(File(files.plaintext.path + "-wal").exists())
        // The next start tries again.
        assertFalse(encrypted(start().encryption.prepare()).plaintextLeftover)
        assertEquals(listOf("core_db_enc"), databaseFiles())
    }

    // Failures of the conversion: the plaintext database stays as it is

    private fun assertPlaintextKept(run: Run, expected: NotEncryptedReason, before: ByteArray) {
        val state = assertIs<DatabaseEncryptionState.NotEncrypted>(run.encryption.prepare())
        assertEquals(expected, state.reason)
        assertContentEquals(before, files.plaintext.readBytes())
        assertFalse(files.encrypted.exists())
        assertFalse(files.temporary.exists())
        assertTrue(File(files.plaintext.path + "-wal").exists())
        assertTrue(run.encryption.migrationPending)
    }

    @Test
    fun `a failed export keeps the plaintext database`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.exportFailure = IOException("simulated: no space left")
        assertPlaintextKept(run, NotEncryptedReason.ExportFailed, before)
    }

    @Test
    fun `a copy with a missing row is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.corruptExport = { it.copy(rowCounts = it.rowCounts + ("messages" to 3455L)) }
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)
    }

    @Test
    fun `a copy with a missing table or index is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.corruptExport = { it.copy(rowCounts = it.rowCounts - "user") }
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)

        val second = start()
        second.ops.corruptExport = { it.copy(schemaObjects = it.schemaObjects - 1) }
        assertPlaintextKept(second, NotEncryptedReason.VerificationFailed, before)
    }

    @Test
    fun `a copy with another schema version is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.corruptExport = { it.copy(userVersion = 0) }
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)
    }

    @Test
    fun `a copy that is not encrypted is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.exportAsPlaintext = true
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)
    }

    @Test
    fun `a copy with content outside its main file is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.duringExport = { File(files.temporary.path + "-wal").writeText("frames that are not in the main file") }
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)
        assertFalse(File(files.temporary.path + "-wal").exists())
    }

    @Test
    fun `a copy that fails the integrity check is not accepted`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        // The counts are right; a page is damaged.
        run.ops.integrityFailure = DatabaseUnreadableException("simulated: HMAC verification failed for page 2")
        assertPlaintextKept(run, NotEncryptedReason.VerificationFailed, before)
    }

    @Test
    fun `a failure at any file operation never ends as not encrypted next to an encrypted database`() {
        writePlaintextDatabase()
        val clean = start()
        clean.encryption.prepare()
        val operations = clean.durable.attempted.size
        assertTrue(operations >= 10, "expected many file operations, got $operations")

        for (failAt in 1..operations) {
            databases.listFiles()!!.forEach { it.delete() }
            keyFile.parentFile?.deleteRecursively()
            wrappingKeyStore.key = null
            writePlaintextDatabase()
            val before = files.plaintext.readBytes()

            val run = start()
            var count = 0
            run.durable.failOn = { ++count == failAt }
            val state = run.encryption.prepare()
            val where = "failure of operation $failAt (${run.durable.attempted.last()}): $state"

            when (state) {
                is DatabaseEncryptionState.NotEncrypted -> {
                    assertFalse(files.encrypted.exists(), where)
                    assertContentEquals(before, files.plaintext.readBytes(), where)
                }
                is DatabaseEncryptionState.Encrypted ->
                    assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, state.key), where)
                is DatabaseEncryptionState.Unreadable -> fail(where)
            }

            // The next start, on which everything works, ends with the encrypted database alone.
            val next = encrypted(start().encryption.prepare())
            assertEquals(PlaintextRemains.None, next.plaintext, where)
            assertEquals(listOf("core_db_enc"), databaseFiles(), where)
            assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, next.key), where)
        }
    }

    @Test
    fun `a copy that cannot be put in place keeps the plaintext database`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.durable.failOn = { it.startsWith("rename core_db_enc.tmp") }
        assertPlaintextKept(run, NotEncryptedReason.ReplaceFailed, before)
    }

    @Test
    fun `a file that is not an SQLite database is not converted`() {
        files.plaintext.writeText("this is not a database, but it is the user's file")
        val before = files.plaintext.readBytes()
        val run = start()
        val state = assertIs<DatabaseEncryptionState.NotEncrypted>(run.encryption.prepare())
        assertEquals(NotEncryptedReason.SourceUnreadable, state.reason)
        assertContentEquals(before, files.plaintext.readBytes())
    }

    @Test
    fun `without a working keystore the plaintext database stays`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        wrappingKeyStore.failure = KeyStoreException("simulated")
        assertPlaintextKept(start(), NotEncryptedReason.Keystore, before)
    }

    @Test
    fun `without the database library the plaintext database stays`() {
        writePlaintextDatabase()
        val before = files.plaintext.readBytes()
        val run = start()
        run.ops.available = false
        assertPlaintextKept(run, NotEncryptedReason.CipherLibrary, before)
        assertFalse(keyFile.exists())
    }

    @Test
    fun `a fresh install without a working keystore is reported as not encrypted`() {
        wrappingKeyStore.failure = KeyStoreException("simulated")
        val state = assertIs<DatabaseEncryptionState.NotEncrypted>(start().encryption.prepare())
        assertEquals(NotEncryptedReason.Keystore, state.reason)
        assertEquals(emptyList(), databaseFiles())
    }

    @Test
    fun `the conversion succeeds on the start after a failure`() {
        writePlaintextDatabase()
        val failing = start()
        failing.ops.exportFailure = IOException("simulated: no space left")
        assertIs<DatabaseEncryptionState.NotEncrypted>(failing.encryption.prepare())

        val state = encrypted(start().encryption.prepare())

        assertTrue(state.migrated)
        assertEquals(listOf("core_db_enc"), databaseFiles())
        assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, state.key))
    }

    // An encrypted database whose key is gone

    private fun encryptedInstallation(): ByteArray {
        val key = encrypted(start().encryption.prepare()).key
        FakeCipherOps.writeEncrypted(files.encrypted, HISTORY, key)
        return files.encrypted.readBytes()
    }

    private fun assertUnreadable(expected: UnreadableReason, database: ByteArray) {
        val keyFileBefore = if (keyFile.exists()) keyFile.readBytes() else null
        val createdBefore = wrappingKeyStore.created
        // More than once: every start has to end in the same state, without changing anything.
        repeat(3) {
            val state = assertIs<DatabaseEncryptionState.Unreadable>(start().encryption.prepare())
            assertEquals(expected, state.reason)
            assertContentEquals(database, files.encrypted.readBytes())
            assertContentEquals(keyFileBefore, if (keyFile.exists()) keyFile.readBytes() else null)
            assertEquals(createdBefore, wrappingKeyStore.created)
        }
    }

    @Test
    fun `a lost key file is reported and the database is kept`() {
        val database = encryptedInstallation()
        keyFile.delete()
        assertUnreadable(UnreadableReason.KeyFileMissing, database)
    }

    @Test
    fun `a wiped keystore is reported and the database is kept`() {
        val database = encryptedInstallation()
        wrappingKeyStore.key = null
        assertUnreadable(UnreadableReason.WrappingKeyMissing, database)
    }

    @Test
    fun `data restored on another device is reported and the database is kept`() {
        val database = encryptedInstallation()
        // The files arrive, the keystore key of the old device does not: the new device has its own.
        wrappingKeyStore.key = FakeWrappingKeys.newAesKey()
        assertUnreadable(UnreadableReason.KeyRejected, database)
    }

    @Test
    fun `a damaged key file is reported and the database is kept`() {
        val database = encryptedInstallation()
        keyFile.writeBytes(keyFile.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() })
        assertUnreadable(UnreadableReason.KeyRejected, database)
    }

    @Test
    fun `a keystore error is reported, the database is kept, and it opens once the keystore works again`() {
        val database = encryptedInstallation()
        wrappingKeyStore.failure = KeyStoreException("simulated")
        assertUnreadable(UnreadableReason.KeystoreError, database)
        wrappingKeyStore.failure = null
        encrypted(start().encryption.prepare())
        assertContentEquals(database, files.encrypted.readBytes())
    }

    @Test
    fun `a database that does not open with the stored key is reported and kept`() {
        encrypted(start().encryption.prepare())
        FakeCipherOps.writeEncrypted(files.encrypted, HISTORY, DatabaseKey.of(ByteArray(32) { 9 }))
        assertUnreadable(UnreadableReason.DatabaseRejected, files.encrypted.readBytes())
    }

    @Test
    fun `a missing database library is reported and the database is kept`() {
        val database = encryptedInstallation()
        repeat(2) {
            val run = start()
            run.ops.available = false
            val state = assertIs<DatabaseEncryptionState.Unreadable>(run.encryption.prepare())
            assertEquals(UnreadableReason.CipherLibrary, state.reason)
            assertContentEquals(database, files.encrypted.readBytes())
        }
    }

    @Test
    fun `an unreadable database is never replaced by a plaintext one lying next to it`() {
        val database = encryptedInstallation()
        writePlaintextDatabase()
        keyFile.delete()
        assertUnreadable(UnreadableReason.KeyFileMissing, database)
        assertTrue(files.plaintext.exists())
    }

    @Test
    fun `discarding an unreadable database starts over with a new key`() {
        encryptedInstallation()
        File(files.encrypted.path + "-wal").writeText("log")
        val oldBlob = keyFile.readBytes()
        wrappingKeyStore.key = null
        val run = start()
        assertIs<DatabaseEncryptionState.Unreadable>(run.encryption.prepare())

        val state = encrypted(run.encryption.discardUnreadable())

        assertEquals(emptyList(), databaseFiles())
        assertFalse(oldBlob.contentEquals(keyFile.readBytes()))
        assertContentEquals(state.key.copyBytes(), storedKey().copyBytes())
        encrypted(start().encryption.prepare())
    }

    @Test
    fun `discarding deletes an old plaintext copy too, so that the deleted history does not come back`() {
        crashAfterTheRename()
        wrappingKeyStore.key = null
        val run = start()
        assertIs<DatabaseEncryptionState.Unreadable>(run.encryption.prepare())
        assertTrue(files.plaintext.exists())

        val state = encrypted(run.encryption.discardUnreadable())

        assertFalse(state.migrated)
        assertEquals(emptyList(), databaseFiles())
        assertFalse(start().encryption.migrationPending)
    }

    @Test
    fun `a discard that fails half way leaves a state the next start can name`() {
        encryptedInstallation()
        File(files.encrypted.path + "-wal").writeText("log")
        wrappingKeyStore.key = null
        val run = start()
        run.durable.failOn = { it == "delete core_db_enc-wal" }

        assertFailsWith<IOException> { run.encryption.discardUnreadable() }

        // The main file is gone, so there is no encrypted database any more, and the start says so.
        assertFalse(run.encryption.encryptedDatabaseExists)
        val state = encrypted(start().encryption.prepare())
        assertFalse(state.migrated)
        assertEquals(emptyList(), databaseFiles())
    }

    @Test
    fun `a crash while discarding does not block the next start`() {
        encryptedInstallation()
        wrappingKeyStore.key = null
        val clean = start()
        val before = clean.plan.points.size
        clean.encryption.discardUnreadable()
        val pointCount = clean.plan.points.size - before

        for (crashAt in 1..pointCount) {
            databases.listFiles()!!.forEach { it.delete() }
            keyFile.parentFile?.deleteRecursively()
            wrappingKeyStore.key = null
            encryptedInstallation()
            wrappingKeyStore.key = null

            try {
                start(crashAt).encryption.discardUnreadable()
                fail("point $crashAt did not crash")
            } catch (_: SimulatedCrash) {
                // The process died while deleting.
            }

            // Either the database is still there and still reported, or it is gone and a new start is possible.
            when (val state = start().encryption.prepare()) {
                is DatabaseEncryptionState.Unreadable -> assertTrue(files.encrypted.exists(), "crash $crashAt")
                is DatabaseEncryptionState.Encrypted -> assertFalse(files.encrypted.exists(), "crash $crashAt")
                is DatabaseEncryptionState.NotEncrypted -> fail("crash $crashAt: $state")
            }
        }
    }

    @Test
    fun `a stored key that cannot be used is replaced while no database depends on it`() {
        val first = encrypted(start().encryption.prepare()).key.copyBytes()
        wrappingKeyStore.key = null

        val second = encrypted(start().encryption.prepare()).key.copyBytes()

        assertFalse(first.contentEquals(second))
        assertContentEquals(second, storedKey().copyBytes())
    }

    @Test
    fun `empty database files are not taken for databases`() {
        files.plaintext.writeText("")
        files.encrypted.writeText("")
        File(files.plaintext.path + "-wal").writeText("orphan")

        val run = start()
        assertFalse(run.encryption.migrationPending)
        val state = encrypted(run.encryption.prepare())

        assertFalse(state.migrated)
        assertEquals(emptyList(), databaseFiles())
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val HISTORY = DatabaseSummary(userVersion = 5, schemaObjects = 9, rowCounts = mapOf("messages" to 3456L))

/**
 * The directory sync right after the rename fails: the encrypted database
 * has its name, and the operation that put it there reports an error. The
 * conversion must not count as failed then. If it did, the app would
 * offer to go on with the plaintext database, the user would write new
 * messages into it, and the next start would find the encrypted database
 * and delete the plaintext one, with those messages, as a leftover.
 */
class ReplaceFailureTest {
    private val root: File = Files.createTempDirectory("dbenc-replace").toFile()
    private val databases = File(root, "databases").apply { mkdirs() }
    private val files = DatabaseFiles(File(databases, "core_db"), File(databases, "core_db_enc"))
    private val wrappingKeys = FakeWrappingKeys()

    /** A process start: new objects over the same files and keystore. */
    private fun start(durable: FakeDurableFiles = FakeDurableFiles()) = DatabaseEncryption(
        files,
        DatabaseKeyVault(wrappingKeys, WrappedKeyFile(File(root, "no_backup/core_db.key"), durable)),
        FakeCipherOps(),
        durable,
    )

    /** Fails the first directory sync that follows the rename of the encrypted copy into place. */
    private fun failingTheSyncAfterTheRename(): FakeDurableFiles {
        var renamed = false
        var failed = false
        val durable = FakeDurableFiles()
        durable.failOn = { operation ->
            if (operation == "rename core_db_enc.tmp to core_db_enc") renamed = true
            (renamed && !failed && operation == "syncDirectory").also { if (it) failed = true }
        }
        return durable
    }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun `a directory sync that fails after the rename does not make the conversion a failure`() {
        FakeCipherOps.writePlaintext(files.plaintext, HISTORY)
        val durable = failingTheSyncAfterTheRename()

        val state = start(durable).prepare()

        assertTrue("syncDirectory" in durable.attempted, "the fault was not injected")
        assertTrue(files.encrypted.exists())
        // Not "not encrypted": that answer would send the app back to the plaintext database.
        val encrypted = assertIs<DatabaseEncryptionState.Encrypted>(state)
        assertTrue(encrypted.migrated)
        assertEquals(HISTORY, FakeCipherOps().summarize(files.encrypted, encrypted.key))
        // The plaintext files wait until the new name is known to be on storage.
        assertTrue(encrypted.plaintextLeftover)
        assertTrue(files.plaintext.exists())
        assertFalse(start().migrationPending)

        // The next start, with a working sync, finishes the cleanup.
        val next = assertIs<DatabaseEncryptionState.Encrypted>(start().prepare())
        assertFalse(next.plaintextLeftover)
        assertEquals(listOf("core_db_enc"), databases.list()!!.sorted())
    }

    @Test
    fun `plaintext written after that failure is not deleted by the next start`() {
        FakeCipherOps.writePlaintext(files.plaintext, HISTORY)
        start(failingTheSyncAfterTheRename()).prepare()
        // What going on with the plaintext database would have done: a newer history in it.
        val newer = HISTORY.copy(rowCounts = mapOf("messages" to 3460L))
        FakeCipherOps.writePlaintext(files.plaintext, newer)
        val wal = File(files.plaintext.path + "-wal").apply { writeText("four more messages") }
        val written = files.plaintext.readBytes()

        repeat(2) {
            val state = start().prepare()

            assertIs<DatabaseEncryptionState.Encrypted>(state)
            assertTrue(files.plaintext.exists(), "the newer plaintext database was deleted")
            assertContentEquals(written, files.plaintext.readBytes())
            assertEquals("four more messages", wal.readText())
            assertTrue(state.plaintextLeftover)
        }
    }
}

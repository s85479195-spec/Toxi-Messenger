// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.KeyStoreException
import javax.crypto.SecretKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class DatabaseKeyVaultTest {
    private val directory: File = Files.createTempDirectory("vault").toFile()
    private val keyFile = File(directory, "keys/core_db.key")
    private val wrappingKeys = FakeWrappingKeys()
    private val durable = FakeDurableFiles()
    private val vault = DatabaseKeyVault(wrappingKeys, WrappedKeyFile(keyFile, durable))

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun load(): DatabaseKey = assertIs<DatabaseKeyVault.LoadResult.Loaded>(vault.load()).key

    private fun reasonOf(result: DatabaseKeyVault.LoadResult): KeyUnavailableReason =
        assertIs<DatabaseKeyVault.LoadResult.Unavailable>(result).reason

    @Test
    fun `without a stored key there is nothing to load`() {
        assertEquals(KeyUnavailableReason.KeyFileMissing, reasonOf(vault.load()))
        assertFalse(keyFile.exists())
    }

    @Test
    fun `a new key is stored wrapped and loads again`() {
        val created = vault.createNew().copyBytes()
        assertContentEquals(created, load().copyBytes())
        // What is on disk is the wrapped form: it unwraps to the key but does not contain it.
        val blob = keyFile.readBytes()
        assertContentEquals(created, AesGcmKeyWrapper.unwrap(wrappingKeys.key!!, blob))
        assertFalse(
            (0..blob.size - created.size).any { start ->
                created.indices.all { blob[start + it] == created[it] }
            },
        )
        assertFalse(File(keyFile.path + ".tmp").exists())
    }

    @Test
    fun `creating again replaces the key and its wrapping key`() {
        val first = vault.createNew().copyBytes()
        val firstWrappingKey = wrappingKeys.key
        val second = vault.createNew().copyBytes()
        assertFalse(first.contentEquals(second))
        assertFalse(firstWrappingKey === wrappingKeys.key)
        assertContentEquals(second, load().copyBytes())
    }

    @Test
    fun `a missing wrapping key is reported and nothing is changed`() {
        vault.createNew()
        val blob = keyFile.readBytes()
        wrappingKeys.key = null
        assertEquals(KeyUnavailableReason.WrappingKeyMissing, reasonOf(vault.load()))
        assertContentEquals(blob, keyFile.readBytes())
        assertEquals(1, wrappingKeys.created)
    }

    @Test
    fun `a wrapping key from elsewhere is reported as a rejected key`() {
        vault.createNew()
        wrappingKeys.key = FakeWrappingKeys.newAesKey()
        assertEquals(KeyUnavailableReason.KeyRejected, reasonOf(vault.load()))
    }

    @Test
    fun `a changed or cut key file is reported as a rejected key`() {
        vault.createNew()
        val blob = keyFile.readBytes()
        keyFile.writeBytes(blob.copyOf().also { it[20] = (it[20].toInt() xor 0x40).toByte() })
        assertEquals(KeyUnavailableReason.KeyRejected, reasonOf(vault.load()))
        keyFile.writeBytes(blob.copyOf(10))
        assertEquals(KeyUnavailableReason.KeyRejected, reasonOf(vault.load()))
        keyFile.writeBytes(ByteArray(0))
        assertEquals(KeyUnavailableReason.KeyRejected, reasonOf(vault.load()))
    }

    @Test
    fun `a wrapped value of the wrong length is not taken for a key`() {
        vault.createNew()
        keyFile.writeBytes(AesGcmKeyWrapper.wrap(wrappingKeys.key!!, ByteArray(16)))
        assertEquals(KeyUnavailableReason.KeyRejected, reasonOf(vault.load()))
    }

    @Test
    fun `a keystore failure is reported as such`() {
        vault.createNew()
        wrappingKeys.failure = KeyStoreException("simulated")
        assertEquals(KeyUnavailableReason.KeystoreError, reasonOf(vault.load()))
        wrappingKeys.failure = null
        load()
    }

    @Test
    fun `a keystore that cannot create a key leaves nothing behind`() {
        wrappingKeys.failure = KeyStoreException("simulated")
        assertFailsWith<GeneralSecurityException> { vault.createNew() }
        assertFalse(keyFile.exists())
    }

    @Test
    fun `a key that does not survive wrapping is not handed out`() {
        val broken = object : KeyWrapper {
            override fun wrap(wrappingKey: SecretKey, plain: ByteArray) =
                AesGcmKeyWrapper.wrap(wrappingKey, ByteArray(plain.size))
            override fun unwrap(wrappingKey: SecretKey, blob: ByteArray) = AesGcmKeyWrapper.unwrap(wrappingKey, blob)
        }
        val vault = DatabaseKeyVault(wrappingKeys, WrappedKeyFile(keyFile, durable), broken)
        assertFailsWith<GeneralSecurityException> { vault.createNew() }
        assertFalse(keyFile.exists())
    }

    @Test
    fun `a key that cannot be stored is not handed out`() {
        durable.failOn = { it.startsWith("rename") }
        assertFailsWith<IOException> { vault.createNew() }
        assertFalse(keyFile.exists())
    }

    @Test
    fun `clearing removes the key file and the wrapping key`() {
        vault.createNew()
        vault.clear()
        assertFalse(keyFile.exists())
        assertTrue(wrappingKeys.key == null)
        assertEquals(KeyUnavailableReason.KeyFileMissing, reasonOf(vault.load()))
    }
}

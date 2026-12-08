// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.toxi.core.db.encryption.KeyUnavailableReason
import im.toxi.core.vo.PublicKey
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private val ALICE = PublicKey("76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39")
private val BOB = PublicKey("3F0A45A268367C1BEA652F258C85F4A66DA76BCAA667A49E770BCC4917AB6A25")

/** The records of the device secrets, with a JCA AES key in the place of the Android Keystore key. */
class DeviceProfileKeysTest {
    private val directory: File = Files.createTempDirectory("records").toFile()
    private val keystore = FakeKeystore()
    private val durable = FakeDurableFiles()
    private val keys = WrappedDeviceProfileKeys(directory, keystore::source, durable)
    private val record = File(directory, "${ALICE.string()}.devicekey")

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun loaded(pk: PublicKey = ALICE): DeviceSecret = assertIs<DeviceSecretResult.Loaded>(keys.load(pk)).secret

    private fun reason(pk: PublicKey = ALICE): KeyUnavailableReason =
        assertIs<DeviceSecretResult.Unavailable>(keys.load(pk)).reason

    @Test
    fun `without a record there is nothing`() {
        assertEquals(DeviceKeyRecord.None, keys.record(ALICE))
        assertEquals(KeyUnavailableReason.KeyFileMissing, reason())
    }

    @Test
    fun `a new secret is stored wrapped and loads again with its salt`() {
        val created = keys.create(ALICE)
        val present = assertIs<DeviceKeyRecord.Present>(keys.record(ALICE))
        assertContentEquals(created.salt, present.salt)
        assertTrue(loaded().sameAs(created))
        assertEquals(1, keystore.keys.size)
        assertEquals("im.toxi.profile.wrap.v1.", keystore.keys.keys.single().dropLast(32))
        assertFalse(File(record.path + ".tmp").exists())
        assertEquals("DeviceSecret(redacted)", created.toString())
    }

    @Test
    fun `the record does not contain the secret`() {
        val created = keys.create(ALICE)
        val bytes = record.readBytes()
        // The salt is in it in the clear, the secret is not.
        assertTrue(contains(bytes, created.salt))
        assertFalse(contains(bytes, secretOf(created)))
    }

    @Test
    fun `creating again replaces the record and deletes the key of the old one only`() {
        val bob = keys.create(BOB)
        val first = keys.create(ALICE)
        val firstAliases = keystore.keys.keys.toSet()
        val second = keys.create(ALICE)
        assertFalse(second.sameAs(first))
        assertTrue(loaded().sameAs(second))
        assertTrue(loaded(BOB).sameAs(bob), "another profile's record must not be touched")
        assertEquals(2, keystore.keys.size)
        assertNotEquals(firstAliases, keystore.keys.keys.toSet())
    }

    @Test
    fun `a lost keystore key is reported and nothing is changed`() {
        keys.create(ALICE)
        val bytes = record.readBytes()
        keystore.lose()
        assertEquals(KeyUnavailableReason.WrappingKeyMissing, reason())
        // The record still says which file is the device's.
        assertIs<DeviceKeyRecord.Present>(keys.record(ALICE))
        assertContentEquals(bytes, record.readBytes())
    }

    @Test
    fun `a keystore key from elsewhere is reported as a rejected key`() {
        keys.create(ALICE)
        val alias = keystore.keys.keys.single()
        keystore.keys[alias] = FakeKeystore.newAesKey()
        assertEquals(KeyUnavailableReason.KeyRejected, reason())
    }

    @Test
    fun `a key the keystore no longer accepts is reported as invalid`() {
        keys.create(ALICE)
        keystore.failure = InvalidKeyException("simulated: permanently invalidated")
        assertEquals(KeyUnavailableReason.WrappingKeyInvalid, reason())
    }

    @Test
    fun `a keystore failure is reported as such and may pass`() {
        keys.create(ALICE)
        keystore.failure = SimulatedKeystoreFailure()
        assertEquals(KeyUnavailableReason.KeystoreError, reason())
        keystore.failure = null
        loaded()
    }

    @Test
    fun `any changed byte of the record is detected`() {
        keys.create(ALICE)
        val bytes = record.readBytes()
        for (index in bytes.indices) {
            record.writeBytes(bytes.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() })
            val result = keys.load(ALICE)
            assertIs<DeviceSecretResult.Unavailable>(result, "byte $index")
        }
        record.writeBytes(bytes.copyOf(40))
        assertEquals(DeviceKeyRecord.Unreadable, keys.record(ALICE))
        assertEquals(KeyUnavailableReason.KeyRejected, reason())
        record.writeBytes(ByteArray(0))
        assertEquals(DeviceKeyRecord.Unreadable, keys.record(ALICE))
    }

    @Test
    fun `a record does not unwrap for another profile`() {
        keys.create(ALICE)
        record.copyTo(File(directory, "${BOB.string()}.devicekey"))
        assertEquals(KeyUnavailableReason.KeyRejected, reason(BOB))
    }

    @Test
    fun `a keystore that cannot make a key leaves nothing behind`() {
        keystore.failure = SimulatedKeystoreFailure()
        assertFailsWith<GeneralSecurityException> { keys.create(ALICE) }
        keystore.failure = null
        assertFalse(record.exists())
        assertEquals(emptyMap(), keystore.keys)
    }

    @Test
    fun `a record that cannot be stored is not handed out, the old one stays and the new key is deleted`() {
        val old = keys.create(ALICE)
        durable.failOn = { it.startsWith("rename") }
        assertFailsWith<IOException> { keys.create(ALICE) }
        durable.failOn = null
        assertTrue(loaded().sameAs(old))
        assertEquals(1, keystore.keys.size)
    }

    @Test
    fun `deleting removes the record and its key`() {
        keys.create(ALICE)
        keys.create(BOB)
        keys.delete(ALICE)
        assertFalse(record.exists())
        assertEquals(DeviceKeyRecord.None, keys.record(ALICE))
        assertEquals(1, keystore.keys.size)
        loaded(BOB)
    }

    @Test
    fun `a record set aside keeps its key and is no longer the profile's`() {
        val created = keys.create(ALICE)
        keys.setAside(ALICE, "unopenable-1")
        assertEquals(DeviceKeyRecord.None, keys.record(ALICE))
        assertTrue(File(record.path + ".unopenable-1").exists())
        assertEquals(1, keystore.keys.size)
        // A new record for the same profile does not touch the one set aside.
        keys.create(ALICE)
        assertEquals(2, keystore.keys.size)
        File(record.path + ".unopenable-1").renameTo(record)
        assertTrue(loaded().sameAs(created))
    }

    private fun secretOf(secret: DeviceSecret): ByteArray {
        // Private to the class; a test reads it by reflection.
        val field = DeviceSecret::class.java.getDeclaredField("secret").apply { isAccessible = true }
        return (field.get(secret) as ByteArray).copyOf()
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { start -> needle.indices.all { haystack[start + it] == needle[it] } }
}

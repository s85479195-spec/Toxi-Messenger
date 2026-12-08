// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** AES-GCM wrapping with a JCA AES key in the place of the Android Keystore key. */
class KeyWrapperTest {
    private val wrappingKey = FakeWrappingKeys.newAesKey()
    private val secret = ByteArray(DatabaseKey.LENGTH).also { SecureRandom().nextBytes(it) }

    @Test
    fun `a wrapped key unwraps to the same bytes`() {
        val blob = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        assertContentEquals(secret, AesGcmKeyWrapper.unwrap(wrappingKey, blob))
    }

    @Test
    fun `the blob has the documented layout and does not contain the key`() {
        val blob = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        // version, nonce length, 12 byte nonce, ciphertext as long as the key, 16 byte tag
        assertEquals(2 + 12 + DatabaseKey.LENGTH + 16, blob.size)
        assertEquals(1, blob[0])
        assertEquals(12, blob[1])
        assertFalse(contains(blob, secret))
    }

    @Test
    fun `every wrap uses a new nonce`() {
        val first = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        val second = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        assertFalse(first.copyOfRange(2, 14).contentEquals(second.copyOfRange(2, 14)))
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `a change to any byte of the blob is detected`() {
        val blob = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        for (index in blob.indices) {
            val tampered = blob.copyOf().also { it[index] = (it[index].toInt() xor 0x01).toByte() }
            val error = runCatching { AesGcmKeyWrapper.unwrap(wrappingKey, tampered) }.exceptionOrNull()
            assertTrue(
                error is AEADBadTagException || error is MalformedWrappedKeyException,
                "byte $index: expected a rejection, got $error",
            )
        }
    }

    @Test
    fun `a shortened or extended blob is rejected`() {
        val blob = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        assertFailsWith<AEADBadTagException> { AesGcmKeyWrapper.unwrap(wrappingKey, blob.copyOf(blob.size - 1)) }
        assertFailsWith<AEADBadTagException> { AesGcmKeyWrapper.unwrap(wrappingKey, blob + 0) }
        assertFailsWith<MalformedWrappedKeyException> { AesGcmKeyWrapper.unwrap(wrappingKey, blob.copyOf(20)) }
        assertFailsWith<MalformedWrappedKeyException> { AesGcmKeyWrapper.unwrap(wrappingKey, ByteArray(0)) }
    }

    @Test
    fun `another wrapping key does not unwrap the blob`() {
        val blob = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        assertFailsWith<AEADBadTagException> { AesGcmKeyWrapper.unwrap(FakeWrappingKeys.newAesKey(), blob) }
    }

    @Test
    fun `the database key is still wrapped as before, with its purpose as additional data`() {
        // Made with the platform's Cipher alone, as the format is documented: a stored database key
        // must unwrap after the wrapper was made usable for other purposes.
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
        val header = byteArrayOf(1, 12)
        cipher.updateAAD("im.toxi.core_db.key".toByteArray(Charsets.US_ASCII))
        cipher.updateAAD(header)
        val blob = header + cipher.iv + cipher.doFinal(secret)
        assertContentEquals(secret, AesGcmKeyWrapper.unwrap(wrappingKey, blob))
        // And the other way round.
        val wrapped = AesGcmKeyWrapper.wrap(wrappingKey, secret)
        val decrypt = Cipher.getInstance("AES/GCM/NoPadding")
        decrypt.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(128, wrapped, 2, 12))
        decrypt.updateAAD("im.toxi.core_db.key".toByteArray(Charsets.US_ASCII))
        decrypt.updateAAD(wrapped, 0, 2)
        assertContentEquals(secret, decrypt.doFinal(wrapped, 14, wrapped.size - 14))
    }

    @Test
    fun `a blob wrapped for one purpose does not unwrap for another`() {
        val profile = AesGcmWrapper("im.toxi.profile.test".toByteArray())
        val blob = profile.wrap(wrappingKey, secret)
        assertContentEquals(secret, profile.unwrap(wrappingKey, blob))
        assertContentEquals(secret, AesGcmWrapper("im.toxi.profile.test".toByteArray()).unwrap(wrappingKey, blob))
        assertFailsWith<AEADBadTagException> { AesGcmKeyWrapper.unwrap(wrappingKey, blob) }
        assertFailsWith<AEADBadTagException> {
            AesGcmWrapper("im.toxi.profile.other".toByteArray()).unwrap(wrappingKey, blob)
        }
        assertFailsWith<AEADBadTagException> {
            profile.unwrap(wrappingKey, AesGcmKeyWrapper.wrap(wrappingKey, secret))
        }
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { start -> needle.indices.all { haystack[start + it] == needle[it] } }
}

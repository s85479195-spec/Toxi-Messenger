// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Encrypts a key under another key, so that it can be stored. */
interface KeyWrapper {
    @Throws(GeneralSecurityException::class)
    fun wrap(wrappingKey: SecretKey, plain: ByteArray): ByteArray

    /**
     * @throws javax.crypto.AEADBadTagException if [blob] was changed or was made with another key.
     * @throws MalformedWrappedKeyException if [blob] is not in the format of [wrap].
     */
    @Throws(GeneralSecurityException::class)
    fun unwrap(wrappingKey: SecretKey, blob: ByteArray): ByteArray
}

/** The stored blob is not something [AesGcmWrapper] wrote. */
class MalformedWrappedKeyException(message: String) : GeneralSecurityException(message)

private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val FORMAT_VERSION: Byte = 1
private const val IV_LENGTH = 12
private const val TAG_BITS = 128
private const val HEADER_LENGTH = 2

/** What the database key is wrapped for. Part of the stored format of `core_db.key`: never to be changed. */
private val DATABASE_PURPOSE = "im.toxi.core_db.key".toByteArray(Charsets.US_ASCII)

/**
 * AES-GCM from the platform's `Cipher`, nothing else. Format of a blob:
 * one byte version, one byte nonce length (12), the nonce, then ciphertext
 * and 128-bit tag. The nonce is the random one the `Cipher` picks: an
 * Android Keystore key refuses a nonce chosen by the caller.
 *
 * [purpose] says what the ciphertext is for. It is authenticated together
 * with the header as additional data and not stored, so that a blob made
 * for one purpose does not unwrap for another.
 */
class AesGcmWrapper(purpose: ByteArray) : KeyWrapper {
    private val purpose = purpose.copyOf()

    override fun wrap(wrappingKey: SecretKey, plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrappingKey)
        val iv = cipher.iv
        if (iv == null || iv.size != IV_LENGTH) {
            throw GeneralSecurityException("The cipher did not pick a $IV_LENGTH byte nonce")
        }
        val header = byteArrayOf(FORMAT_VERSION, IV_LENGTH.toByte())
        cipher.updateAAD(purpose)
        cipher.updateAAD(header)
        return header + iv + cipher.doFinal(plain)
    }

    override fun unwrap(wrappingKey: SecretKey, blob: ByteArray): ByteArray {
        if (blob.size < HEADER_LENGTH + IV_LENGTH + TAG_BITS / 8) {
            throw MalformedWrappedKeyException("The wrapped key is too short")
        }
        if (blob[0] != FORMAT_VERSION || blob[1] != IV_LENGTH.toByte()) {
            throw MalformedWrappedKeyException("The wrapped key has an unknown format")
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, wrappingKey, GCMParameterSpec(TAG_BITS, blob, HEADER_LENGTH, IV_LENGTH))
        cipher.updateAAD(purpose)
        cipher.updateAAD(blob, 0, HEADER_LENGTH)
        val start = HEADER_LENGTH + IV_LENGTH
        return cipher.doFinal(blob, start, blob.size - start)
    }
}

/** [AesGcmWrapper] for the key of the message database. */
object AesGcmKeyWrapper : KeyWrapper by AesGcmWrapper(DATABASE_PURPOSE)

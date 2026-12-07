// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.MessageDigest
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

/** Why the stored database key cannot be used. */
enum class KeyUnavailableReason {
    /** There is no wrapped key on this device. */
    KeyFileMissing,

    /** The wrapped key cannot be read from storage. */
    KeyFileUnreadable,

    /** The wrapped key is there, the key that wraps it is not: the keystore was reset, or the data came from another device. */
    WrappingKeyMissing,

    /** The keystore no longer accepts the wrapping key. */
    WrappingKeyInvalid,

    /** The wrapped key does not decrypt: it was changed or belongs to another wrapping key. */
    KeyRejected,

    /** The keystore failed for another reason; this may pass. */
    KeystoreError,
}

/**
 * Keeps the database key: random bytes that are stored only wrapped with
 * AES-GCM under a key from a [WrappingKeySource].
 */
class DatabaseKeyVault(
    private val wrappingKeys: WrappingKeySource,
    private val file: WrappedKeyFile,
    private val wrapper: KeyWrapper = AesGcmKeyWrapper,
    private val random: SecureRandom = SecureRandom(),
) {
    sealed interface LoadResult {
        class Loaded(val key: DatabaseKey) : LoadResult
        data class Unavailable(val reason: KeyUnavailableReason) : LoadResult
    }

    /** Reads and unwraps the stored key. Changes nothing. */
    fun load(): LoadResult {
        val blob = try {
            file.read()
        } catch (_: IOException) {
            return LoadResult.Unavailable(KeyUnavailableReason.KeyFileUnreadable)
        } ?: return LoadResult.Unavailable(KeyUnavailableReason.KeyFileMissing)

        val raw = try {
            val wrappingKey = wrappingKeys.get()
                ?: return LoadResult.Unavailable(KeyUnavailableReason.WrappingKeyMissing)
            wrapper.unwrap(wrappingKey, blob)
        } catch (_: AEADBadTagException) {
            return LoadResult.Unavailable(KeyUnavailableReason.KeyRejected)
        } catch (_: MalformedWrappedKeyException) {
            return LoadResult.Unavailable(KeyUnavailableReason.KeyRejected)
        } catch (_: InvalidKeyException) {
            // Includes Android's KeyPermanentlyInvalidatedException.
            return LoadResult.Unavailable(KeyUnavailableReason.WrappingKeyInvalid)
        } catch (_: GeneralSecurityException) {
            return LoadResult.Unavailable(KeyUnavailableReason.KeystoreError)
        } catch (_: ProviderException) {
            return LoadResult.Unavailable(KeyUnavailableReason.KeystoreError)
        }

        try {
            if (raw.size != DatabaseKey.LENGTH) return LoadResult.Unavailable(KeyUnavailableReason.KeyRejected)
            return LoadResult.Loaded(DatabaseKey.of(raw))
        } finally {
            raw.fill(0)
        }
    }

    /**
     * Replaces whatever is stored with a new random key under a new wrapping
     * key. Only for when no database depends on the old key. The new key is
     * returned only after it was wrapped, stored and read back.
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun createNew(): DatabaseKey {
        file.delete()
        val wrappingKey = try {
            wrappingKeys.create()
        } catch (e: ProviderException) {
            throw GeneralSecurityException("The keystore could not create a key", e)
        }
        val key = DatabaseKey.generate(random)
        val raw = key.copyBytes()
        var unwrapped: ByteArray? = null
        try {
            val blob = wrapper.wrap(wrappingKey, raw)
            unwrapped = wrapper.unwrap(wrappingKey, blob)
            if (!MessageDigest.isEqual(raw, unwrapped)) {
                throw GeneralSecurityException("The keystore did not return the key it wrapped")
            }
            file.write(blob)
            if (file.read()?.contentEquals(blob) != true) throw IOException("The wrapped key was not stored")
            return key
        } catch (e: ProviderException) {
            key.destroy()
            throw GeneralSecurityException("The keystore could not wrap the key", e)
        } catch (e: IOException) {
            key.destroy()
            throw e
        } catch (e: GeneralSecurityException) {
            key.destroy()
            throw e
        } finally {
            raw.fill(0)
            unwrapped?.fill(0)
        }
    }

    /** Removes the wrapped key and the key that wraps it. */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun clear() {
        file.delete()
        try {
            wrappingKeys.delete()
        } catch (e: ProviderException) {
            throw GeneralSecurityException("The keystore could not delete the key", e)
        }
    }
}

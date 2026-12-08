// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.content.Context
import android.util.Log
import im.tox.tox4j.core.data.ToxPassSalt
import im.tox.tox4j.crypto.ToxCryptoConstants
import im.tox.tox4j.impl.jni.PassKey
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.core.db.encryption.AesGcmWrapper
import im.toxi.core.db.encryption.AndroidDurableFiles
import im.toxi.core.db.encryption.AndroidKeystoreWrappingKey
import im.toxi.core.db.encryption.DurableFiles
import im.toxi.core.db.encryption.KeyUnavailableReason
import im.toxi.core.db.encryption.MalformedWrappedKeyException
import im.toxi.core.db.encryption.WrappedKeyFile
import im.toxi.core.db.encryption.WrappingKeySource
import im.toxi.core.vo.PublicKey
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.security.MessageDigest
import java.security.ProviderException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException

private const val TAG = "DeviceProfileKeys"
private const val RECORD_EXTENSION = "devicekey"
private const val RECORD_VERSION: Byte = 1
private const val ALIAS_ID_LENGTH = 16
private const val HEADER_LENGTH = 1 + ALIAS_ID_LENGTH + ToxCryptoConstants.SALT_LENGTH
private const val ALIAS_PREFIX = "im.toxi.profile.wrap.v1."
private const val PURPOSE = "im.toxi.profile.device-secret.v1"

/**
 * The random passphrase a profile without a user password is encrypted with by toxencryptsave, and
 * the salt of that encryption. It exists in the clear only in memory; on disk it is kept wrapped by a
 * key of the Android Keystore (see [WrappedDeviceProfileKeys]).
 */
class DeviceSecret internal constructor(private val secret: ByteArray, salt: ByteArray) {
    val salt: ByteArray = salt.copyOf()

    /** toxencryptsave's key for this secret and salt (one run of its key derivation). The caller closes it. */
    fun passKey(): PassKey = ToxCryptoImpl.passKeyDeriveWithSalt(secret, ToxPassSalt(salt))

    /** Whether [other] holds the same secret and salt. */
    fun sameAs(other: DeviceSecret): Boolean =
        MessageDigest.isEqual(secret, other.secret) && salt.contentEquals(other.salt)

    /** Overwrites this copy of the secret. */
    fun destroy() = secret.fill(0)

    /** Never the secret itself, so that it cannot end up in a log. */
    override fun toString(): String = "DeviceSecret(redacted)"

    companion object {
        /** Bytes of the secret: as many as the key toxencryptsave derives from it. */
        const val LENGTH = 32
    }
}

/** What the record of a profile says without asking the keystore. */
sealed interface DeviceKeyRecord {
    /** No record: the profile is not protected by this device, or never was. */
    data object None : DeviceKeyRecord

    /** A record that cannot be read or is not in a known format. */
    data object Unreadable : DeviceKeyRecord

    /** A record for a profile encrypted with [salt]. */
    class Present(salt: ByteArray) : DeviceKeyRecord {
        val salt: ByteArray = salt.copyOf()
    }
}

sealed interface DeviceSecretResult {
    class Loaded(val secret: DeviceSecret) : DeviceSecretResult
    data class Unavailable(val reason: KeyUnavailableReason) : DeviceSecretResult
}

/** Keeps the device secrets of the profiles, one per public key. */
interface DeviceProfileKeys {
    /** Reads the record of [pk] without the keystore. */
    fun record(pk: PublicKey): DeviceKeyRecord

    /** Reads and unwraps the secret of [pk]. Changes nothing. */
    fun load(pk: PublicKey): DeviceSecretResult

    /**
     * Makes a new secret and salt for [pk] under a new keystore key, and replaces the record of [pk]
     * with it; the key of the old record is deleted afterwards. Only for when no file depends on the
     * old record. Returned only after the record was stored, read back and unwrapped again.
     */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun create(pk: PublicKey): DeviceSecret

    /** Removes the record of [pk] and its keystore key. */
    @Throws(IOException::class, GeneralSecurityException::class)
    fun delete(pk: PublicKey)

    /** Renames the record of [pk], with [suffix], as [SaveManager.setAside] does with the profile. Keeps its key. */
    @Throws(IOException::class)
    fun setAside(pk: PublicKey, suffix: String)
}

/**
 * The records in [directory], next to the profile files: `<public key>.devicekey`. A record holds,
 * in this order: a format version (1), 16 random bytes that name its keystore key, the salt the
 * profile is encrypted with (in the clear: toxencryptsave stores it in the clear in the profile too),
 * and the secret wrapped with AES-GCM ([AesGcmWrapper]) under that keystore key. The additional data
 * of the wrapping binds it to the profile's public key and to the rest of the record.
 *
 * Every record has a keystore key of its own (alias `im.toxi.profile.wrap.v1.<id>`), so that making
 * a record never touches the key of another, including one that was set aside.
 *
 * The salt says, without the keystore, whether an encrypted profile file is the one this record
 * belongs to: a profile encrypted with a user password has a salt of its own. So a lost keystore key
 * can be told apart from a profile that has a password.
 */
class WrappedDeviceProfileKeys(
    private val directory: File,
    private val wrappingKeyFor: (alias: String) -> WrappingKeySource,
    private val files: DurableFiles,
    private val random: SecureRandom = SecureRandom(),
) : DeviceProfileKeys {
    private class Record(val aliasId: ByteArray, val salt: ByteArray, val wrapped: ByteArray) {
        val alias: String get() = ALIAS_PREFIX + aliasId.toHex()

        fun header(): ByteArray = byteArrayOf(RECORD_VERSION) + aliasId + salt

        fun bytes(): ByteArray = header() + wrapped
    }

    override fun record(pk: PublicKey): DeviceKeyRecord {
        val record = try {
            read(pk)
        } catch (_: IOException) {
            return DeviceKeyRecord.Unreadable
        } catch (_: MalformedWrappedKeyException) {
            return DeviceKeyRecord.Unreadable
        } ?: return DeviceKeyRecord.None
        return DeviceKeyRecord.Present(record.salt)
    }

    override fun load(pk: PublicKey): DeviceSecretResult {
        val record = try {
            read(pk)
        } catch (_: IOException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyFileUnreadable)
        } catch (_: MalformedWrappedKeyException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyRejected)
        } ?: return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyFileMissing)

        val raw = try {
            val wrappingKey = wrappingKeyFor(record.alias).get()
                ?: return DeviceSecretResult.Unavailable(KeyUnavailableReason.WrappingKeyMissing)
            wrapperFor(pk, record).unwrap(wrappingKey, record.wrapped)
        } catch (_: AEADBadTagException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyRejected)
        } catch (_: MalformedWrappedKeyException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyRejected)
        } catch (_: InvalidKeyException) {
            // Includes Android's KeyPermanentlyInvalidatedException.
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.WrappingKeyInvalid)
        } catch (_: GeneralSecurityException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeystoreError)
        } catch (_: ProviderException) {
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeystoreError)
        }
        if (raw.size != DeviceSecret.LENGTH) {
            raw.fill(0)
            return DeviceSecretResult.Unavailable(KeyUnavailableReason.KeyRejected)
        }
        return DeviceSecretResult.Loaded(DeviceSecret(raw, record.salt))
    }

    override fun create(pk: PublicKey): DeviceSecret {
        val old = try {
            read(pk)
        } catch (_: IOException) {
            null
        } catch (_: MalformedWrappedKeyException) {
            null
        }
        val aliasId = ByteArray(ALIAS_ID_LENGTH).also { random.nextBytes(it) }
        val salt = ByteArray(ToxCryptoConstants.SALT_LENGTH).also { random.nextBytes(it) }
        val secret = ByteArray(DeviceSecret.LENGTH).also { random.nextBytes(it) }
        val wrappingKeys = wrappingKeyFor(ALIAS_PREFIX + aliasId.toHex())
        var unwrapped: ByteArray? = null
        try {
            val wrappingKey = try {
                wrappingKeys.create()
            } catch (e: ProviderException) {
                throw GeneralSecurityException("The keystore could not create a key", e)
            }
            val partial = Record(aliasId, salt, ByteArray(0))
            val wrapper = wrapperFor(pk, partial)
            val record = Record(aliasId, salt, wrapper.wrap(wrappingKey, secret))
            unwrapped = wrapper.unwrap(wrappingKey, record.wrapped)
            if (!MessageDigest.isEqual(secret, unwrapped)) {
                throw GeneralSecurityException("The keystore did not return the secret it wrapped")
            }
            val stored = record.bytes()
            val file = fileFor(pk)
            file.write(stored)
            if (file.read()?.contentEquals(stored) != true) throw IOException("The record was not stored")
        } catch (e: ProviderException) {
            secret.fill(0)
            discard(wrappingKeys)
            throw GeneralSecurityException("The keystore could not wrap the secret", e)
        } catch (e: IOException) {
            secret.fill(0)
            discard(wrappingKeys)
            throw e
        } catch (e: GeneralSecurityException) {
            secret.fill(0)
            discard(wrappingKeys)
            throw e
        } finally {
            unwrapped?.fill(0)
        }
        // The old record is replaced; nothing can use its key any more.
        if (old != null) discard(wrappingKeyFor(old.alias))
        return DeviceSecret(secret, salt)
    }

    override fun delete(pk: PublicKey) {
        val old = try {
            read(pk)
        } catch (_: MalformedWrappedKeyException) {
            null
        }
        // The record first: a key without a record is only a leftover, a record without its key a lost profile.
        fileFor(pk).delete()
        if (old != null) {
            try {
                wrappingKeyFor(old.alias).delete()
            } catch (e: ProviderException) {
                throw GeneralSecurityException("The keystore could not delete the key", e)
            }
        }
    }

    override fun setAside(pk: PublicKey, suffix: String) {
        val record = recordFile(pk)
        if (!record.exists()) return
        files.rename(record, File(record.path + ".$suffix"))
        files.syncDirectory(directory)
    }

    @Throws(IOException::class, MalformedWrappedKeyException::class)
    private fun read(pk: PublicKey): Record? {
        val bytes = fileFor(pk).read() ?: return null
        if (bytes.size <= HEADER_LENGTH || bytes[0] != RECORD_VERSION) {
            throw MalformedWrappedKeyException("Not a device key record")
        }
        return Record(
            aliasId = bytes.copyOfRange(1, 1 + ALIAS_ID_LENGTH),
            salt = bytes.copyOfRange(1 + ALIAS_ID_LENGTH, HEADER_LENGTH),
            wrapped = bytes.copyOfRange(HEADER_LENGTH, bytes.size),
        )
    }

    private fun wrapperFor(pk: PublicKey, record: Record) = AesGcmWrapper(
        PURPOSE.toByteArray(Charsets.US_ASCII) + pk.string().toByteArray(Charsets.US_ASCII) + record.header(),
    )

    private fun discard(keys: WrappingKeySource) {
        try {
            keys.delete()
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "A keystore key that is no longer used could not be deleted (${e.javaClass.simpleName})")
        } catch (e: ProviderException) {
            Log.w(TAG, "A keystore key that is no longer used could not be deleted (${e.javaClass.simpleName})")
        }
    }

    private fun recordFile(pk: PublicKey) = File(directory, "${pk.string()}.$RECORD_EXTENSION")

    private fun fileFor(pk: PublicKey) = WrappedKeyFile(recordFile(pk), files)

    companion object {
        /** On a device: records next to the profiles, keys in the Android Keystore. */
        fun android(context: Context): WrappedDeviceProfileKeys = WrappedDeviceProfileKeys(
            context.filesDir,
            { alias -> AndroidKeystoreWrappingKey(context, alias) },
            AndroidDurableFiles,
        )
    }
}

private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.util.Log
import im.tox.tox4j.core.data.ToxPassSalt
import im.tox.tox4j.crypto.ToxCryptoConstants
import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.crypto.exceptions.ToxEncryptionException
import im.tox.tox4j.crypto.exceptions.ToxKeyDerivationException
import im.tox.tox4j.impl.jni.PassKey
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.core.db.encryption.KeyUnavailableReason
import im.toxi.core.vo.PublicKey
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "ProfileStore"

/**
 * The key a profile file is written with: toxencryptsave's key, derived from the user's password or
 * from a device secret. Closing it frees toxcore's copy; nothing may use it afterwards.
 */
sealed class ProfileKey(internal val passKey: PassKey) : AutoCloseable {
    /** Derived from the password the user chose. */
    class Password(passKey: PassKey, val password: String) : ProfileKey(passKey)

    /** Derived from a random secret that only this device's keystore can unwrap; [salt] marks the file. */
    class Device(passKey: PassKey, salt: ByteArray) : ProfileKey(passKey) {
        val salt: ByteArray = salt.copyOf()
    }

    override fun close() = passKey.close()
}

/** How the profile file of the running profile is stored. The settings say exactly this. */
sealed interface ProfileProtection {
    /** Tox does not run, or the first write of a profile without a password has not happened yet. */
    data object Pending : ProfileProtection

    /** Encrypted with the user's password. */
    data object Password : ProfileProtection

    /** Encrypted with a secret that is kept wrapped by this device's keystore. */
    data object Device : ProfileProtection

    /** Stored unencrypted, because the device protection could not be set up; [code] names the cause. */
    data class Unprotected(val code: String) : ProfileProtection
}

/** Why a profile protected by this device cannot be opened. */
enum class DeviceKeyProblem {
    KeyFileUnreadable,
    WrappingKeyMissing,
    WrappingKeyInvalid,
    KeyRejected,
    KeystoreError,

    /** The secret is there, the profile does not decrypt with it: the file is damaged. */
    ProfileRejected,

    /** toxencryptsave could not derive the key, usually for lack of memory. This may pass. */
    KeyDerivationFailed,
}

/** The device protection of a profile could not be set up; [code] names the cause. */
class DeviceProtectionException(val code: String, cause: Throwable? = null) : Exception(code, cause)

/** Writing the profile failed; the file on disk is the one from before. */
class ProfileWriteException(message: String, cause: Throwable? = null) : IOException(message, cause)

sealed interface OpenedProfile {
    /**
     * The profile as toxcore's save data, in the clear, and the key to write it back with. A null [key]
     * means that the file is not encrypted (a profile from an older version, or one whose device
     * protection could not be set up): Tox sets up the device protection with its first write.
     * The caller owns [saveData] and overwrites it after use.
     */
    class Ready(val saveData: ByteArray, val key: ProfileKey?) : OpenedProfile

    data object NotFound : OpenedProfile

    /** Encrypted with a user password, and none was given. */
    data object NeedsPassword : OpenedProfile

    /** Encrypted with a user password, and the given one does not decrypt it. */
    data object WrongPassword : OpenedProfile

    /** Protected by this device, which cannot open it. The file is unchanged. */
    data class DeviceKeyUnavailable(val problem: DeviceKeyProblem) : OpenedProfile
}

/**
 * The profile files and how they are protected. A profile file is in one of three forms, all of them
 * standard Tox profiles:
 *
 * - encrypted with toxencryptsave under the user's password;
 * - encrypted with toxencryptsave under a random device secret (no user password). The secret is kept
 *   only wrapped by an Android Keystore key ([DeviceProfileKeys]); a record next to the profile has the
 *   salt of the file, so the file itself says, without the keystore, which of the two it is;
 * - not encrypted: a profile from a version before the device protection, or one whose device
 *   protection could not be set up. Tox converts it with its first write ([write]).
 *
 * Every write is checked before it replaces the old file: what was written is read back and decrypted,
 * and has to be the profile that was meant to be written. Nothing here deletes a profile.
 *
 * Not thread safe: Tox calls it with its save lock held, and nothing else while Tox runs.
 */
@Singleton
class ProfileStore @Inject constructor(
    private val saveManager: SaveManager,
    private val deviceKeys: DeviceProfileKeys,
) {
    private val random = SecureRandom()

    fun list(): List<PublicKey> = saveManager.list().map { PublicKey(it) }

    /** Opens the profile file of [pk]; [password] is used only if the file is encrypted with a user password. */
    @Throws(IOException::class)
    fun open(pk: PublicKey, password: String?): OpenedProfile {
        val data = saveManager.load(pk) ?: return OpenedProfile.NotFound
        if (!ToxCryptoImpl.isDataEncrypted(data)) return OpenedProfile.Ready(data, null)
        val salt = ToxCryptoImpl.getSalt(data).value
        val record = deviceKeys.record(pk)
        return when {
            record is DeviceKeyRecord.Present && record.salt.contentEquals(salt) -> openWithDevice(pk, data, salt)

            // Cannot say whether the file is the device's: a given password is tried, nothing else.
            record == DeviceKeyRecord.Unreadable && password == null ->
                OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.KeyFileUnreadable)

            // No record, or one left over from before a password was set: the file has a password.
            password == null -> OpenedProfile.NeedsPassword

            else -> openWithPassword(data, password)
        }
    }

    /** Opens a profile from a file the user picked: not encrypted, or encrypted with a password. */
    fun openImported(data: ByteArray, password: String?): OpenedProfile = when {
        !ToxCryptoImpl.isDataEncrypted(data) -> OpenedProfile.Ready(data.copyOf(), null)
        password == null -> OpenedProfile.NeedsPassword
        else -> openWithPassword(data, password)
    }

    /**
     * The device key for [pk]: from its record if that is there and loads, otherwise from a new record.
     * A record that a profile file depends on is never replaced; if it does not load, this fails. One
     * that does not load and that the profile file does not depend on is set aside with its keystore
     * key, not deleted: nothing shows that no other copy of the profile needs it.
     */
    @Throws(DeviceProtectionException::class)
    fun deviceKey(pk: PublicKey): ProfileKey.Device {
        val secret = when (val record = deviceKeys.record(pk)) {
            is DeviceKeyRecord.Present -> when (val loaded = deviceKeys.load(pk)) {
                is DeviceSecretResult.Loaded -> loaded.secret
                is DeviceSecretResult.Unavailable ->
                    if (fileDependsOn(pk, record.salt)) {
                        throw DeviceProtectionException(loaded.reason.name)
                    } else {
                        replaceRecord(pk)
                    }
            }
            DeviceKeyRecord.Unreadable ->
                if (fileMayDependOnUnreadableRecord(pk)) {
                    throw DeviceProtectionException(KeyUnavailableReason.KeyFileUnreadable.name)
                } else {
                    replaceRecord(pk)
                }
            DeviceKeyRecord.None -> createSecret(pk)
        }
        try {
            return ProfileKey.Device(secret.passKey(), secret.salt)
        } catch (e: ToxKeyDerivationException) {
            throw DeviceProtectionException(DeviceKeyProblem.KeyDerivationFailed.name, e)
        } finally {
            secret.destroy()
        }
    }

    /** A key for [password], with a new random salt. */
    @Throws(ToxKeyDerivationException::class)
    fun passwordKey(password: String): ProfileKey.Password =
        ProfileKey.Password(ToxCryptoImpl.passKeyDeriveWithSalt(password.toByteArray(), newSalt()), password)

    /**
     * Writes [saveData] (toxcore's save data, in the clear) as the profile of [pk]: encrypted with [key],
     * or as it is if [key] is null. What was written is read back before it replaces the old file, and
     * has to decrypt with [key] to [saveData]; a profile protected by this device also has to carry the
     * salt of the device's record, or the next start would not know it for one.
     */
    @Throws(IOException::class)
    fun write(pk: PublicKey, saveData: ByteArray, key: ProfileKey?) {
        val stored = try {
            if (key == null) saveData else ToxCryptoImpl.encrypt(key.passKey, saveData)
        } catch (e: ToxEncryptionException) {
            throw ProfileWriteException("The profile could not be encrypted", e)
        }
        saveManager.save(pk, stored) { written -> check(pk, written, saveData, key) }
    }

    /** After the profile was written with a user password: the device's record of [pk] is no longer needed. */
    fun forgetDeviceKey(pk: PublicKey) {
        try {
            if (deviceKeys.record(pk) != DeviceKeyRecord.None) deviceKeys.delete(pk)
        } catch (e: IOException) {
            // Left over, it is harmless: the profile file now has a salt of its own.
            Log.w(TAG, "The device key of the profile could not be deleted (${e.javaClass.simpleName})")
        } catch (e: GeneralSecurityException) {
            Log.w(TAG, "The device key of the profile could not be deleted (${e.javaClass.simpleName})")
        }
    }

    /**
     * Moves the profile of [pk] and its device record out of the way, without deleting either: Toxi no
     * longer lists the profile and starts as if there were none. On the user's decision only.
     */
    @Throws(IOException::class)
    fun setAside(pk: PublicKey, suffix: String) {
        // The profile first: a record without its profile is harmless, a profile without its record would
        // be taken for one with a password.
        saveManager.setAside(pk, suffix)
        deviceKeys.setAside(pk, suffix)
    }

    /**
     * A copy of the profile for use elsewhere: encrypted with toxencryptsave under [password] (with a
     * new salt), as other Tox clients read it, or in the clear if [password] is null.
     */
    @Throws(ToxKeyDerivationException::class, ToxEncryptionException::class)
    fun export(saveData: ByteArray, password: String?): ByteArray {
        if (password == null) return saveData.copyOf()
        return passwordKey(password).use { ToxCryptoImpl.encrypt(it.passKey, saveData) }
    }

    private fun openWithDevice(pk: PublicKey, data: ByteArray, salt: ByteArray): OpenedProfile {
        val secret = when (val loaded = deviceKeys.load(pk)) {
            is DeviceSecretResult.Loaded -> loaded.secret
            is DeviceSecretResult.Unavailable -> return OpenedProfile.DeviceKeyUnavailable(loaded.reason.toProblem())
        }
        val passKey = try {
            secret.passKey()
        } catch (_: ToxKeyDerivationException) {
            return OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.KeyDerivationFailed)
        } finally {
            secret.destroy()
        }
        return try {
            OpenedProfile.Ready(ToxCryptoImpl.decrypt(passKey, data), ProfileKey.Device(passKey, salt))
        } catch (_: ToxDecryptionException) {
            passKey.close()
            OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.ProfileRejected)
        }
    }

    private fun openWithPassword(data: ByteArray, password: String): OpenedProfile {
        val passKey = ToxCryptoImpl.passKeyDeriveWithSalt(password.toByteArray(), ToxCryptoImpl.getSalt(data))
        return try {
            OpenedProfile.Ready(ToxCryptoImpl.decrypt(passKey, data), ProfileKey.Password(passKey, password))
        } catch (_: ToxDecryptionException) {
            passKey.close()
            OpenedProfile.WrongPassword
        }
    }

    private fun replaceRecord(pk: PublicKey): DeviceSecret {
        try {
            deviceKeys.setAside(pk, "unusable-${System.currentTimeMillis()}")
        } catch (e: IOException) {
            throw DeviceProtectionException("RecordNotSetAside", e)
        }
        return createSecret(pk)
    }

    private fun createSecret(pk: PublicKey): DeviceSecret = try {
        deviceKeys.create(pk)
    } catch (e: IOException) {
        throw DeviceProtectionException("RecordNotStored", e)
    } catch (e: GeneralSecurityException) {
        throw DeviceProtectionException("Keystore", e)
    }

    /** Whether the profile file of [pk] is encrypted with [salt]. In doubt, it is. */
    private fun fileDependsOn(pk: PublicKey, salt: ByteArray): Boolean {
        val data = try {
            saveManager.load(pk)
        } catch (_: IOException) {
            return true
        } ?: return false
        return ToxCryptoImpl.isDataEncrypted(data) && ToxCryptoImpl.getSalt(data).value.contentEquals(salt)
    }

    /** Whether the profile file of [pk] could be one that an unreadable record belongs to. In doubt, it could. */
    private fun fileMayDependOnUnreadableRecord(pk: PublicKey): Boolean {
        val data = try {
            saveManager.load(pk)
        } catch (_: IOException) {
            return true
        } ?: return false
        return ToxCryptoImpl.isDataEncrypted(data)
    }

    private fun check(pk: PublicKey, written: ByteArray, saveData: ByteArray, key: ProfileKey?) {
        if (key == null) {
            if (!MessageDigest.isEqual(
                    written,
                    saveData,
                )
            ) {
                throw ProfileWriteException("The profile was not written as it is")
            }
            return
        }
        if (!ToxCryptoImpl.isDataEncrypted(written)) throw ProfileWriteException("The written profile is not encrypted")
        if (key is ProfileKey.Device) {
            val record = deviceKeys.record(pk)
            val salt = ToxCryptoImpl.getSalt(written).value
            if (record !is DeviceKeyRecord.Present || !record.salt.contentEquals(salt) ||
                !key.salt.contentEquals(salt)
            ) {
                throw ProfileWriteException("The written profile does not match the device's record")
            }
        }
        val decrypted = try {
            ToxCryptoImpl.decrypt(key.passKey, written)
        } catch (e: ToxDecryptionException) {
            throw ProfileWriteException("The written profile does not decrypt", e)
        }
        try {
            if (!MessageDigest.isEqual(decrypted, saveData)) throw ProfileWriteException("The written profile differs")
        } finally {
            decrypted.fill(0)
        }
    }

    private fun newSalt(): ToxPassSalt = ToxPassSalt(
        ByteArray(ToxCryptoConstants.SALT_LENGTH).also {
            random.nextBytes(it)
        },
    )
}

private fun KeyUnavailableReason.toProblem(): DeviceKeyProblem = when (this) {
    // The record was there a moment ago; gone now, it is as unreadable as a damaged one.
    KeyUnavailableReason.KeyFileMissing, KeyUnavailableReason.KeyFileUnreadable -> DeviceKeyProblem.KeyFileUnreadable
    KeyUnavailableReason.WrappingKeyMissing -> DeviceKeyProblem.WrappingKeyMissing
    KeyUnavailableReason.WrappingKeyInvalid -> DeviceKeyProblem.WrappingKeyInvalid
    KeyUnavailableReason.KeyRejected -> DeviceKeyProblem.KeyRejected
    KeyUnavailableReason.KeystoreError -> DeviceKeyProblem.KeystoreError
}

/** What the profile file is, once written with this key. */
internal fun ProfileKey.protection(): ProfileProtection = when (this) {
    is ProfileKey.Password -> ProfileProtection.Password
    is ProfileKey.Device -> ProfileProtection.Device
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

private const val TAG = "DatabaseKeystore"
private const val KEYSTORE = "AndroidKeyStore"
private const val KEY_BITS = 256

/**
 * The wrapping key as an AES-256 key in the Android Keystore, usable for
 * AES-GCM only. Its key material cannot be exported from the keystore;
 * where the device has a StrongBox it is generated there, otherwise in the
 * keystore's default implementation (a TEE on most devices).
 *
 * The key does not require user authentication: the Tox service has to
 * open the database after a reboot and in the background, with nobody
 * there to unlock anything. So this key protects the database against
 * someone who has the files (a copy of the storage, a backup, another
 * app's leak) but not against someone who can run code as this app on the
 * unlocked device.
 */
class AndroidKeystoreWrappingKey(context: Context, private val alias: String = DEFAULT_ALIAS) : WrappingKeySource {
    private val packageManager = context.applicationContext.packageManager

    private fun keyStore(): KeyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    override fun get(): SecretKey? = keyStore().getKey(alias, null) as? SecretKey

    override fun create(): SecretKey {
        delete()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
        ) {
            try {
                return generate(strongBox = true)
            } catch (e: ProviderException) {
                // StrongBoxUnavailableException is one; some devices announce a StrongBox that then fails.
                Log.w(TAG, "No StrongBox key (${e.javaClass.simpleName}), using the default keystore")
                delete()
            }
        }
        return generate(strongBox = false)
    }

    override fun delete() {
        val keyStore = keyStore()
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(KEY_BITS)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(true)
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        generator.init(spec.build())
        return generator.generateKey()
    }

    companion object {
        const val DEFAULT_ALIAS = "im.toxi.core_db.wrap.v1"
    }
}

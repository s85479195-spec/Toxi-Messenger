// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.core.db.encryption.AndroidDurableFiles
import im.toxi.core.db.encryption.AndroidKeystoreWrappingKey
import im.toxi.core.vo.PublicKey
import java.io.File
import java.security.KeyStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.runner.RunWith

private const val ALIAS_PREFIX = "im.toxi.profile.wrap.v1."

/**
 * The real path on a device: the Android Keystore (StrongBox where there is one, else the TEE), real
 * files, toxcore's own toxencryptsave. The decisions around it are tested on the JVM with fakes
 * (ProfileStoreTest, DeviceProfileKeysTest); here it is shown that the pieces those fakes stand for do
 * what the fakes assume.
 */
@RunWith(AndroidJUnit4::class)
class DeviceProtectionTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.noBackupFilesDir, "device-protection-test")
    private val keys = WrappedDeviceProfileKeys(
        directory,
        { alias -> AndroidKeystoreWrappingKey(context, alias) },
        AndroidDurableFiles,
    )
    private val store = ProfileStore(AndroidSaveManager(directory, AndroidDurableFiles), keys)

    @BeforeTest
    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
        directory.mkdirs()
        // Only the keys of this kind; in this test package there are no others of it.
        profileAliases().forEach { keyStore().deleteEntry(it) }
    }

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun profileAliases(): List<String> = keyStore().aliases().toList().filter { it.startsWith(ALIAS_PREFIX) }

    /** A new profile, as toxcore makes it, and its public key. */
    private fun newProfile(): Pair<PublicKey, ByteArray> {
        val options = SaveOptions(null, udpEnabled = false, ProxyType.None, "", 0, offline = true)
        val tox = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options)
        return try {
            tox.getPublicKey() to tox.getSaveData()
        } finally {
            tox.stop()
        }
    }

    @Test
    fun a_secret_wrapped_by_the_keystore_is_unwrapped_again() {
        val (pk, _) = newProfile()
        val created = keys.create(pk)
        val loaded = assertIs<DeviceSecretResult.Loaded>(keys.load(pk))
        assertTrue(created.sameAs(loaded.secret))
        assertEquals(1, profileAliases().size)
    }

    @Test
    fun a_profile_protected_by_the_keystore_opens_again_and_says_so_when_the_key_is_gone() {
        val (pk, saveData) = newProfile()
        store.deviceKey(pk).use { store.write(pk, saveData, it) }
        assertTrue(ToxCryptoImpl.isDataEncrypted(File(directory, "${pk.string()}.tox").readBytes()))

        val opened = assertIs<OpenedProfile.Ready>(store.open(pk, null))
        opened.key?.close()
        assertContentEquals(saveData, opened.saveData)

        // As after a reset of the keystore: the files stay, the key is gone.
        profileAliases().forEach { keyStore().deleteEntry(it) }
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.WrappingKeyMissing), store.open(pk, null))
    }
}

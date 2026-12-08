// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.tox

import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.DeviceKeyProblem
import im.toxi.domain.tox.DeviceKeyRecord
import im.toxi.domain.tox.OpenedProfile
import im.toxi.domain.tox.ProfileKey
import im.toxi.domain.tox.ProfileProtection
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.tox.testToxSave
import java.security.GeneralSecurityException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

/**
 * The profile file as the running app writes it: Tox and ToxStarter on real toxcore, the profile store over
 * a fake keystore ([im.toxi.app.ui.TestKeystore]). Without a password the profile is never written in the
 * clear while the keystore works; a profile this device cannot open is reported and kept.
 */
@RunWith(AndroidJUnit4::class)
// Real toxcore: in the NATIVE sandbox like every other test that loads libtox4j-c.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProfileProtectionTest {
    private lateinit var graph: TestGraph

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
    }

    @AfterTest
    fun tearDown() {
        graph.close()
    }

    private val pk get() = PublicKey(graph.saveManager.list().single())
    private val protection get() = graph.tox.protection.value

    private fun startAndAwait(expected: ProfileProtection = ProfileProtection.Device) {
        graph.startTox()
        awaitUntil("the profile to be written as $expected") { protection == expected }
    }

    private fun change(password: String?): Tox.PasswordChange =
        runBlocking { graph.tox.changePassword(password).await() }

    private fun stop() = runBlocking { graph.tox.stop().join() }

    private fun offline(saveData: ByteArray) =
        SaveOptions(saveData, udpEnabled = false, ProxyType.None, "", 0, ipv6Enabled = false, offline = true)

    private fun allEncrypted() = graph.saveManager.saves.all { ToxCryptoImpl.isDataEncrypted(it) }

    @Test
    fun `a new profile is protected by the device from its first write on`() {
        startAndAwait()
        assertTrue(allEncrypted())
        assertNull(graph.tox.password)
        val opened = assertIs<OpenedProfile.Ready>(graph.profileStore.open(pk, null))
        assertIs<ProfileKey.Device>(opened.key).close()
    }

    @Test
    fun `a password replaces the device protection, and removing it brings that back, never plain text`() {
        startAndAwait()

        assertEquals(Tox.PasswordChange.Done, change("secret"))
        assertEquals("secret", graph.tox.password)
        assertEquals(ProfileProtection.Password, protection)
        assertEquals(OpenedProfile.NeedsPassword, graph.profileStore.open(pk, null))
        // The device's record and its keystore key are gone once the file has the password.
        assertEquals(DeviceKeyRecord.None, graph.deviceKeys.record(pk))
        assertTrue(graph.keystore.keys.isEmpty())
        assertEquals(ToxSaveStatus.Ok, testToxSave(offline(graph.saveManager.saves.last()), "secret"))

        assertEquals(Tox.PasswordChange.Done, change(null))
        assertNull(graph.tox.password)
        assertEquals(ProfileProtection.Device, protection)
        assertIs<ProfileKey.Device>(assertIs<OpenedProfile.Ready>(graph.profileStore.open(pk, null)).key).close()
        assertTrue(allEncrypted(), "the profile was written in the clear")
    }

    @Test
    fun `when the device protection cannot be set up the password stays`() {
        startAndAwait()
        assertEquals(Tox.PasswordChange.Done, change("secret"))
        val saves = graph.saveManager.saves.size
        graph.keystore.failure = GeneralSecurityException("simulated")

        assertEquals(Tox.PasswordChange.DeviceProtectionFailed, change(""))
        assertEquals("secret", graph.tox.password)
        assertEquals(ProfileProtection.Password, protection)
        assertEquals(saves, graph.saveManager.saves.size)
        assertEquals(OpenedProfile.NeedsPassword, graph.profileStore.open(pk, null))
    }

    @Test
    fun `a profile whose device protection cannot be set up is written as before, said so, and tried again`() {
        graph.keystore.failure = GeneralSecurityException("simulated")
        startAndAwait(ProfileProtection.Unprotected("Keystore"))
        assertFalse(ToxCryptoImpl.isDataEncrypted(graph.saveManager.saves.last()))

        stop()
        assertEquals(ProfileProtection.Pending, protection)
        graph.keystore.failure = null
        assertEquals(ToxSaveStatus.Ok, graph.toxStarter.tryLoadTox(null))
        awaitUntil("the profile to be protected on the next start") { protection == ProfileProtection.Device }
        assertTrue(ToxCryptoImpl.isDataEncrypted(graph.saveManager.saves.last()))
    }

    @Test
    fun `a profile this device can no longer open is reported and kept, and set aside only on request`() {
        startAndAwait()
        stop()
        val file = checkNotNull(graph.saveManager.load(pk))
        graph.keystore.lose()

        assertEquals(ToxSaveStatus.DeviceKeyUnavailable, graph.toxStarter.tryLoadTox(null))
        assertEquals(DeviceKeyProblem.WrappingKeyMissing, graph.toxStarter.deviceKeyProblem)
        // There is no password to try.
        assertEquals(ToxSaveStatus.DeviceKeyUnavailable, graph.toxStarter.tryLoadTox("secret"))
        assertFalse(graph.tox.started)
        assertContentEquals(file, graph.saveManager.load(pk))
        assertIs<DeviceKeyRecord.Present>(graph.deviceKeys.record(pk))

        graph.toxStarter.setAsideUnopenableProfile()
        assertEquals(ToxSaveStatus.SaveNotFound, graph.toxStarter.tryLoadTox(null))
        assertContentEquals(file, graph.saveManager.setAside.values.single())
        assertNull(graph.toxStarter.deviceKeyProblem)
    }

    @Test
    fun `a profile that opens is never set aside`() {
        startAndAwait()
        stop()
        graph.toxStarter.setAsideUnopenableProfile()
        assertEquals(listOf(pk.string()), graph.saveManager.list())
        assertTrue(graph.saveManager.setAside.isEmpty())
    }

    @Test
    fun `a profile with a password still asks for it`() {
        startAndAwait()
        assertEquals(Tox.PasswordChange.Done, change("secret"))
        stop()

        assertEquals(ToxSaveStatus.Encrypted, graph.toxStarter.tryLoadTox(null))
        assertNull(graph.toxStarter.deviceKeyProblem)
        assertEquals(ToxSaveStatus.Encrypted, graph.toxStarter.tryLoadTox("wrong"))
        assertEquals(ToxSaveStatus.Ok, graph.toxStarter.tryLoadTox("secret"))
        awaitUntil("the profile to be written with the password") { protection == ProfileProtection.Password }
        assertEquals("secret", graph.tox.password)
    }

    @Test
    fun `an export is a standard profile under the password chosen for it, or in the clear`() {
        startAndAwait()
        val identity = pk
        val withPassword = runBlocking { graph.tox.exportProfile("backup") }
        val clear = runBlocking { graph.tox.exportProfile(null) }

        assertTrue(ToxCryptoImpl.isDataEncrypted(withPassword))
        assertEquals(ToxSaveStatus.Ok, testToxSave(offline(withPassword), "backup"))
        assertFalse(ToxCryptoImpl.isDataEncrypted(clear))
        assertEquals(ToxSaveStatus.Ok, testToxSave(offline(clear), null))
        // The profile on this device stays as it was.
        assertEquals(ProfileProtection.Device, protection)

        // Imported again, it is the same identity, and keeps the password it came with.
        stop()
        graph.saveManager.setAside(identity, "before-import")
        assertEquals(ToxSaveStatus.Encrypted, graph.toxStarter.startTox(withPassword, "wrong"))
        assertEquals(ToxSaveStatus.Ok, graph.toxStarter.startTox(withPassword, "backup"))
        assertEquals(identity, graph.tox.toxId.toPublicKey())
        awaitUntil("the imported profile to be written") { protection == ProfileProtection.Password }
        assertEquals("backup", graph.tox.password)
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import im.toxi.core.vo.PublicKey
import java.io.File
import java.nio.file.Files
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * How the profile file is protected, on disk, with the real toxencryptsave of the host build of
 * libtox4j-c and a JCA AES key in the place of the Android Keystore key. The profile is the one aTox
 * 0.8.0 saved (scripts/fixtures/legacy-savedata): what an existing installation converts.
 */
class ProfileStoreTest {
    private val directory: File = Files.createTempDirectory("profile").toFile()
    private val keystore = FakeKeystore()
    private val expected = Properties().apply {
        checkNotNull(ProfileStoreTest::class.java.getResourceAsStream("$DIR/expected.properties")).use { load(it) }
    }
    private val pk = PublicKey(expected.getProperty("public_key"))
    private val passphrase = expected.getProperty("passphrase")
    private val profileFile = File(directory, "${pk.string()}.tox")
    private val recordFile = File(directory, "${pk.string()}.devicekey")
    private val plain = fixture("plain.tox")

    @BeforeTest
    fun setUp() {
        NativeTox.assumeAvailable()
        profileFile.writeBytes(plain)
    }

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    private fun fixture(name: String): ByteArray =
        checkNotNull(ProfileStoreTest::class.java.getResourceAsStream("$DIR/$name")) { "missing $name" }
            .use { it.readBytes() }

    /** A new store over the same files and keystore, as after a restart of the app. */
    private fun store(plan: CrashPlan = CrashPlan(), files: FakeDurableFiles = FakeDurableFiles(plan)): ProfileStore {
        keystore.plan = plan
        return ProfileStore(
            AndroidSaveManager(directory, files),
            WrappedDeviceProfileKeys(directory, keystore::source, files),
        )
    }

    private fun deviceKeys() = WrappedDeviceProfileKeys(directory, keystore::source, FakeDurableFiles())

    private fun options(saveData: ByteArray) =
        SaveOptions(saveData, udpEnabled = false, ProxyType.None, "", 0, ipv6Enabled = false, offline = true)

    /** What Tox does with a profile it opened: write it back, with a device key if it has none yet. */
    private fun startAndWrite(store: ProfileStore) {
        val opened = assertIs<OpenedProfile.Ready>(store.open(pk, null))
        val key = opened.key ?: store.deviceKey(pk)
        key.use { store.write(pk, opened.saveData, it) }
    }

    /** Opens the profile as a start does and returns its save data and how it was protected. */
    private fun reopen(password: String? = null): Pair<ByteArray, ProfileProtection?> {
        val opened = assertIs<OpenedProfile.Ready>(store().open(pk, password))
        opened.key?.close()
        return opened.saveData to opened.key?.protection()
    }

    private fun recordSalt(): ByteArray = assertIs<DeviceKeyRecord.Present>(deviceKeys().record(pk)).salt

    @Test
    fun `a profile of an older version opens unencrypted as it is`() {
        val opened = assertIs<OpenedProfile.Ready>(store().open(pk, null))
        assertContentEquals(plain, opened.saveData)
        assertNull(opened.key)
        assertEquals(listOf(pk), store().list())
    }

    @Test
    fun `the first write protects it in toxcore's own format, with a secret only this device's keystore unwraps`() {
        startAndWrite(store())

        val file = profileFile.readBytes()
        assertTrue(ToxCryptoImpl.isDataEncrypted(file))
        assertEquals(plain.size + 80, file.size)
        assertFalse(contains(file, expected.getProperty("status_message").toByteArray()))
        // The file marks itself as the device's: its salt is the record's.
        assertContentEquals(recordSalt(), ToxCryptoImpl.getSalt(file).value)
        // A standard toxencryptsave file: the passphrase from the record decrypts it.
        val secret = assertIs<DeviceSecretResult.Loaded>(deviceKeys().load(pk)).secret
        val decrypted = secret.passKey().use { ToxCryptoImpl.decrypt(it, file) }
        assertContentEquals(plain, decrypted)

        val (saveData, protection) = reopen()
        assertContentEquals(plain, saveData)
        assertEquals(ProfileProtection.Device, protection)
        // Same identity as before.
        val tox = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(saveData))
        try {
            assertEquals(pk, tox.getPublicKey())
        } finally {
            tox.stop()
        }
    }

    @Test
    fun `a conversion interrupted at any point opens to the same data, and the next start ends it`() {
        val plan = CrashPlan()
        startAndWrite(store(plan))
        val points = plan.points.toList()
        assertTrue(points.any { it.contains("create key") } && points.any { it.contains("rename") }, "$points")

        for (crashAt in 1..points.size) {
            directory.listFiles()!!.forEach { it.delete() }
            keystore.lose()
            profileFile.writeBytes(plain)

            assertFailsWith<SimulatedCrash> { startAndWrite(store(CrashPlan(crashAt))) }
            val (afterCrash, _) = reopen()
            assertContentEquals(plain, afterCrash, "after a crash at ${points[crashAt - 1]}")

            // The same crash again on the next start, then a start that gets through.
            runCatching {
                startAndWrite(store(CrashPlan(crashAt)))
            }.exceptionOrNull()?.let { assertIs<SimulatedCrash>(it) }
            assertContentEquals(plain, reopen().first, "after a second crash at ${points[crashAt - 1]}")
            startAndWrite(store())
            val (saveData, protection) = reopen()
            assertContentEquals(plain, saveData, "after the crash at ${points[crashAt - 1]}")
            assertEquals(ProfileProtection.Device, protection, "after the crash at ${points[crashAt - 1]}")
        }
    }

    @Test
    fun `a password replaces the device protection, and the record is forgotten only afterwards`() {
        startAndWrite(store())
        val store = store()
        store.passwordKey("new password").use { store.write(pk, plain, it) }
        // The record is still there, as after a crash before it was deleted: it is not taken for the file's.
        assertIs<DeviceKeyRecord.Present>(deviceKeys().record(pk))
        assertEquals(OpenedProfile.NeedsPassword, store().open(pk, null))

        store().forgetDeviceKey(pk)
        assertEquals(DeviceKeyRecord.None, deviceKeys().record(pk))
        assertTrue(keystore.keys.isEmpty())
        assertEquals(OpenedProfile.NeedsPassword, store().open(pk, null))
        assertEquals(OpenedProfile.WrongPassword, store().open(pk, "wrong"))
        val (saveData, protection) = reopen("new password")
        assertContentEquals(plain, saveData)
        assertEquals(ProfileProtection.Password, protection)
        // Any Tox client reads it with the password.
        assertEquals(ToxSaveStatus.Ok, testToxSave(options(profileFile.readBytes()), "new password"))
    }

    @Test
    fun `a record left over from before the password, its keystore key lost, does not hide the password`() {
        startAndWrite(store())
        val store = store()
        store.passwordKey("new password").use { store.write(pk, plain, it) }
        keystore.lose()
        assertEquals(OpenedProfile.NeedsPassword, store().open(pk, null))
        assertContentEquals(plain, reopen("new password").first)
    }

    @Test
    fun `a profile with a password opens with it when a record left over from before is unreadable`() {
        startAndWrite(store())
        val store = store()
        store.passwordKey("new password").use { store.write(pk, plain, it) }
        recordFile.writeBytes(ByteArray(0))
        // Toxi cannot tell whose the file is: the screen for this offers the password too.
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.KeyFileUnreadable), store().open(pk, null))
        assertEquals(OpenedProfile.WrongPassword, store().open(pk, "wrong"))
        assertContentEquals(plain, reopen("new password").first)
    }

    @Test
    fun `removing the password goes back to the device, never to plain text`() {
        val store = store()
        store.passwordKey(passphrase).use { store.write(pk, plain, it) }
        assertEquals(DeviceKeyRecord.None, deviceKeys().record(pk))

        store().deviceKey(pk).use { store().write(pk, plain, it) }
        assertTrue(ToxCryptoImpl.isDataEncrypted(profileFile.readBytes()))
        val (saveData, protection) = reopen()
        assertContentEquals(plain, saveData)
        assertEquals(ProfileProtection.Device, protection)
    }

    @Test
    fun `a record left over from before the password is used again when the password is removed`() {
        startAndWrite(store())
        val salt = recordSalt()
        store().passwordKey("pw").use { store().write(pk, plain, it) }
        store().deviceKey(pk).use { store().write(pk, plain, it) }
        assertContentEquals(salt, recordSalt())
        assertEquals(1, keystore.keys.size)
        assertEquals(ProfileProtection.Device, reopen().second)
    }

    /** The profile opens, without a password or with "pw", to the save data it had. */
    private fun assertOpens(context: String) {
        val opened = store().open(pk, null)
        val ready = opened as? OpenedProfile.Ready ?: run {
            assertEquals(OpenedProfile.NeedsPassword, opened, context)
            assertIs<OpenedProfile.Ready>(store().open(pk, "pw"), context)
        }
        ready.key?.close()
        assertContentEquals(plain, ready.saveData, context)
    }

    /** Runs [change] from the state [prepare] makes, once to the end and then with a crash at each point. */
    private fun interruptEverywhere(prepare: () -> Unit, change: (ProfileStore) -> Unit) {
        fun reset() {
            directory.listFiles()!!.forEach { it.delete() }
            keystore.lose()
            profileFile.writeBytes(plain)
            prepare()
        }
        reset()
        val plan = CrashPlan()
        change(store(plan))
        assertOpens("after the change")
        val points = plan.points.toList()
        assertTrue(points.size > 4, "$points")
        for (crashAt in 1..points.size) {
            reset()
            assertFailsWith<SimulatedCrash> { change(store(CrashPlan(crashAt))) }
            assertOpens("after a crash at ${points[crashAt - 1]}")
        }
    }

    @Test
    fun `setting a password, interrupted at any point, leaves the profile open to the device or the password`() =
        interruptEverywhere(prepare = { startAndWrite(store()) }) { store ->
            store.passwordKey("pw").use { store.write(pk, plain, it) }
            store.forgetDeviceKey(pk)
        }

    @Test
    fun `removing the password, interrupted at any point, leaves the profile open to the password or the device`() =
        interruptEverywhere(prepare = { store().passwordKey("pw").use { store().write(pk, plain, it) } }) { store ->
            store.deviceKey(pk).use { store.write(pk, plain, it) }
        }

    @Test
    fun `a record that no longer loads, and that the profile does not depend on, is set aside with its key`() {
        startAndWrite(store())
        val oldRecord = recordFile.readBytes()
        val oldAlias = keystore.keys.keys.single()
        store().passwordKey("pw").use { store().write(pk, plain, it) }
        // Another key under the old name: the record no longer loads, as after app data copied over.
        keystore.keys[oldAlias] = FakeKeystore.newAesKey()

        store().deviceKey(pk).use { store().write(pk, plain, it) }
        assertEquals(ProfileProtection.Device, reopen().second)
        val setAside = directory.listFiles()!!.single { it.name.startsWith("${recordFile.name}.unusable-") }
        assertContentEquals(oldRecord, setAside.readBytes())
        // The key under the old name is not deleted: nothing shows that no copy of the profile needs it.
        assertTrue(oldAlias in keystore.keys)
        assertEquals(2, keystore.keys.size)
    }

    @Test
    fun `a lost keystore key is told apart from a password, and nothing is changed or replaced`() {
        startAndWrite(store())
        val file = profileFile.readBytes()
        val record = recordFile.readBytes()
        keystore.lose()

        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.WrappingKeyMissing), store().open(pk, null))
        // A password changes nothing about it.
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.WrappingKeyMissing), store().open(pk, "x"))
        // The only key that could open the file is never replaced by a new one.
        assertFailsWith<DeviceProtectionException> { store().deviceKey(pk) }
        assertTrue(keystore.keys.isEmpty())
        assertContentEquals(file, profileFile.readBytes())
        assertContentEquals(record, recordFile.readBytes())
    }

    @Test
    fun `app data copied to a device whose keystore has another key under the name is rejected, not replaced`() {
        startAndWrite(store())
        val alias = keystore.keys.keys.single()
        keystore.keys[alias] = FakeKeystore.newAesKey()
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.KeyRejected), store().open(pk, null))
        assertFailsWith<DeviceProtectionException> { store().deviceKey(pk) }
    }

    @Test
    fun `a damaged profile file is reported as such, not as a password`() {
        startAndWrite(store())
        val file = profileFile.readBytes()
        profileFile.writeBytes(file.copyOf().also { it[it.size - 20] = (it[it.size - 20].toInt() xor 1).toByte() })
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.ProfileRejected), store().open(pk, null))
    }

    @Test
    fun `an unreadable record is not taken for a password, a given password is still tried`() {
        startAndWrite(store())
        recordFile.writeBytes(ByteArray(0))
        assertEquals(OpenedProfile.DeviceKeyUnavailable(DeviceKeyProblem.KeyFileUnreadable), store().open(pk, null))
        assertEquals(OpenedProfile.WrongPassword, store().open(pk, "x"))
        assertFailsWith<DeviceProtectionException> { store().deviceKey(pk) }
    }

    @Test
    fun `a write whose read-back differs keeps the old file`() {
        startAndWrite(store())
        val before = profileFile.readBytes()
        val corrupting = FakeDurableFiles(
            afterSync = {
                if (it.name.endsWith(".tox.tmp")) {
                    it.writeBytes(
                        it.readBytes().also { b ->
                            b[100] =
                                (b[100].toInt() xor 1).toByte()
                        },
                    )
                }
            },
        )
        val store = store(files = corrupting)
        val key = assertIs<OpenedProfile.Ready>(store.open(pk, null)).key!!
        key.use { assertFailsWith<ProfileWriteException> { store.write(pk, plain, it) } }
        assertContentEquals(before, profileFile.readBytes())
    }

    @Test
    fun `a keystore that fails leaves the plain profile as it was, and it can still be written`() {
        keystore.failure = SimulatedKeystoreFailure()
        assertFailsWith<DeviceProtectionException> { store().deviceKey(pk) }
        assertContentEquals(plain, profileFile.readBytes())
        store().write(pk, plain, null)
        assertContentEquals(plain, profileFile.readBytes())
        keystore.failure = null
        // The next start tries again.
        startAndWrite(store())
        assertEquals(ProfileProtection.Device, reopen().second)
    }

    @Test
    fun `a new profile is protected from its first write`() {
        profileFile.delete()
        assertEquals(OpenedProfile.NotFound, store().open(pk, null))
        store().deviceKey(pk).use { store().write(pk, plain, it) }
        assertEquals(ProfileProtection.Device, reopen().second)
    }

    @Test
    fun `an export with a password is a standard Tox profile, readable with that password only`() {
        startAndWrite(store())
        val exported = store().export(plain, "backup password")
        assertTrue(ToxCryptoImpl.isDataEncrypted(exported))
        assertFalse(ToxCryptoImpl.getSalt(exported).value.contentEquals(recordSalt()), "the device's salt in a backup")
        val decrypted = ToxCryptoImpl.passKeyDeriveWithSalt(
            "backup password".toByteArray(),
            ToxCryptoImpl.getSalt(exported),
        )
            .use { ToxCryptoImpl.decrypt(it, exported) }
        assertContentEquals(plain, decrypted)
        assertEquals(ToxSaveStatus.Ok, testToxSave(options(exported), "backup password"))
        assertFailsWith<ToxDecryptionException> { testToxSave(options(exported), "wrong") }
        // And it is imported again like any other.
        assertEquals(OpenedProfile.NeedsPassword, store().openImported(exported, null))
        val imported = assertIs<OpenedProfile.Ready>(store().openImported(exported, "backup password"))
        imported.key?.close()
        assertContentEquals(plain, imported.saveData)
    }

    @Test
    fun `an export without a password is the profile in the clear`() {
        startAndWrite(store())
        val exported = store().export(plain, null)
        assertContentEquals(plain, exported)
        assertEquals(ToxSaveStatus.Ok, testToxSave(options(exported), null))
    }

    @Test
    fun `profiles of other clients are imported as before, with and without a password`() {
        val encrypted = fixture("encrypted.tox")
        assertNull(assertIs<OpenedProfile.Ready>(store().openImported(plain, null)).key)
        assertEquals(OpenedProfile.NeedsPassword, store().openImported(encrypted, null))
        assertEquals(OpenedProfile.WrongPassword, store().openImported(encrypted, "wrong"))
        val imported = assertIs<OpenedProfile.Ready>(store().openImported(encrypted, passphrase))
        assertEquals(ProfileProtection.Password, imported.key?.protection())
        imported.key?.close()
        assertContentEquals(plain, imported.saveData)
    }

    @Test
    fun `a profile with a password from an older version still asks for it`() {
        profileFile.writeBytes(fixture("encrypted.tox"))
        assertEquals(OpenedProfile.NeedsPassword, store().open(pk, null))
        assertEquals(OpenedProfile.WrongPassword, store().open(pk, "wrong"))
        val (saveData, protection) = reopen(passphrase)
        assertContentEquals(plain, saveData)
        assertEquals(ProfileProtection.Password, protection)
    }

    @Test
    fun `a profile set aside is no longer found and nothing of it is deleted`() {
        startAndWrite(store())
        val file = profileFile.readBytes()
        val record = recordFile.readBytes()
        keystore.lose()
        store().setAside(pk, "unopenable-7")
        assertEquals(emptyList<PublicKey>(), store().list())
        assertEquals(OpenedProfile.NotFound, store().open(pk, null))
        assertContentEquals(file, File(profileFile.path + ".unopenable-7").readBytes())
        assertContentEquals(record, File(recordFile.path + ".unopenable-7").readBytes())
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean =
        (0..haystack.size - needle.size).any { start -> needle.indices.all { haystack[start + it] == needle[it] } }

    private companion object {
        const val DIR = "/savedata/toxcore-0.2.20"
    }
}

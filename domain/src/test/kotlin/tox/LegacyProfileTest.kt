// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import ltd.evilcorp.core.vo.PublicKey
import ltd.evilcorp.core.vo.UserStatus

/**
 * Profiles saved by aTox 0.8.0 (c-toxcore 0.2.20) go through aTox's own loading
 * code: same identity, profile data and friends, plain and password-encrypted.
 * The fixtures come from scripts/fixtures/legacy-savedata.
 */
class LegacyProfileTest {
    private fun fixture(name: String): ByteArray =
        checkNotNull(LegacyProfileTest::class.java.getResourceAsStream("$DIR/$name")) { "missing $name" }
            .use { it.readBytes() }

    private val expected = Properties().apply {
        checkNotNull(LegacyProfileTest::class.java.getResourceAsStream("$DIR/expected.properties")).use { load(it) }
    }
    private val passphrase get() = expected.getProperty("passphrase")

    private fun options(saveData: ByteArray?) =
        SaveOptions(saveData, udpEnabled = false, ProxyType.None, "", 0, ipv6Enabled = false)

    private val wrappers = mutableListOf<ToxWrapper>()

    @BeforeTest
    fun setUp() = NativeTox.assumeAvailable()

    @AfterTest
    fun tearDown() = wrappers.forEach { it.stop() }

    private fun load(saveData: ByteArray) =
        ToxWrapper(ToxEventListener(), ToxAvEventListener(), options(saveData)).also { wrappers.add(it) }

    private fun assertProfile(tox: ToxWrapper) {
        assertEquals(PublicKey(expected.getProperty("public_key")), tox.getPublicKey())
        assertEquals(expected.getProperty("address"), tox.getToxId().string())
        assertEquals(expected.getProperty("nospam").toLong(16).toInt(), tox.getNospam())
        assertEquals(expected.getProperty("name"), tox.getName())
        assertEquals(expected.getProperty("status_message"), tox.getStatusMessage())
        assertEquals(UserStatus.Away, tox.getStatus())
        assertEquals(
            expected.getProperty("friends").split(",").map { PublicKey(it) },
            tox.getContacts().map { it.first },
        )
    }

    @Test
    fun `plain profile passes the save check`() {
        assertEquals(ToxSaveStatus.Ok, testToxSave(options(fixture("plain.tox")), null))
    }

    @Test
    fun `encrypted profile without a password is reported as encrypted`() {
        assertEquals(ToxSaveStatus.Encrypted, testToxSave(options(fixture("encrypted.tox")), null))
    }

    @Test
    fun `encrypted profile with its password passes the save check`() {
        assertEquals(ToxSaveStatus.Ok, testToxSave(options(fixture("encrypted.tox")), passphrase))
    }

    @Test
    fun `wrong password fails to decrypt`() {
        assertFailsWith<ToxDecryptionException> { testToxSave(options(fixture("encrypted.tox")), "wrong") }
    }

    @Test
    fun `plain profile keeps identity and friends`() {
        assertProfile(load(fixture("plain.tox")))
    }

    @Test
    fun `encrypted profile decrypts to the same profile`() {
        val encrypted = fixture("encrypted.tox")
        val decrypted = ToxCryptoImpl.passKeyDeriveWithSalt(passphrase.toByteArray(), ToxCryptoImpl.getSalt(encrypted))
            .use { ToxCryptoImpl.decrypt(it, encrypted) }
        assertContentEquals(fixture("plain.tox"), decrypted)
        assertProfile(load(decrypted))
    }

    @Test
    fun `profile saved again keeps identity and friends`() {
        assertProfile(load(load(fixture("plain.tox")).getSaveData()))
    }

    private companion object {
        const val DIR = "/savedata/toxcore-0.2.20"
    }
}

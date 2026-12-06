// SPDX-FileCopyrightText: 2026 aTox Modern contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.tox.tox4j.compat

import im.tox.tox4j.core.enums.ToxUserStatus
import im.tox.tox4j.core.exceptions.ToxNewException
import im.tox.tox4j.core.options.SavedataOptions
import im.tox.tox4j.core.options.ToxOptions
import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.impl.jni.ToxCoreImpl
import im.tox.tox4j.impl.jni.ToxCryptoImpl
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Profiles written by c-toxcore 0.2.20 (what aTox 0.8 ships) must load with the
 * same identity, profile data and friends, plain and password-encrypted.
 * Fixtures: scripts/fixtures/legacy-savedata in aTox.
 */
class LegacySavedataCompatTest {
    private fun resource(name: String): ByteArray =
        checkNotNull(LegacySavedataCompatTest::class.java.getResourceAsStream("$DIR/$name")) { "missing fixture $name" }.use { it.readBytes() }

    private val expected = Properties().apply {
        checkNotNull(LegacySavedataCompatTest::class.java.getResourceAsStream("$DIR/expected.properties")).use { load(it) }
    }

    private fun options(savedata: ByteArray) = ToxOptions(
        ipv6Enabled = false,
        udpEnabled = false,
        localDiscoveryEnabled = false,
        savedata = SavedataOptions.ToxSave(savedata),
    )

    private fun ByteArray.hex() = joinToString("") { "%02X".format(it) }

    private fun assertProfile(tox: ToxCoreImpl) {
        assertEquals(expected.getProperty("public_key"), tox.publicKey.value.hex())
        assertEquals(expected.getProperty("address"), tox.address.value.hex())
        assertEquals(expected.getProperty("nospam").toLong(16).toInt(), tox.nospam)
        assertEquals(expected.getProperty("name"), tox.name.decodeToString())
        assertEquals(expected.getProperty("status_message"), tox.statusMessage.decodeToString())
        assertEquals(ToxUserStatus.valueOf(expected.getProperty("status")), tox.status)
        assertEquals(
            expected.getProperty("friends").split(","),
            tox.friendList.map { tox.friendGetPublicKey(it).value.hex() },
        )
    }

    @Test
    fun fixture_isFromToxcore0220() {
        assertEquals("0.2.20", expected.getProperty("toxcore_version"))
    }

    @Test
    fun plainProfile_keepsIdentityAndFriends() {
        ToxCoreImpl(options(resource("plain.tox"))).use { assertProfile(it) }
    }

    @Test
    fun encryptedProfile_decryptsTheWayATox08Does() {
        val encrypted = resource("encrypted.tox")
        assertTrue(ToxCryptoImpl.isDataEncrypted(encrypted))
        val salt = ToxCryptoImpl.getSalt(encrypted)
        val passphrase = expected.getProperty("passphrase").encodeToByteArray()
        ToxCryptoImpl.passKeyDeriveWithSalt(passphrase, salt).use { key ->
            val plain = ToxCryptoImpl.decrypt(key, encrypted)
            assertContentEquals(resource("plain.tox"), plain)
            ToxCoreImpl(options(plain)).use { assertProfile(it) }
        }
    }

    @Test
    fun encryptedProfile_withoutPassphrase_reportsLoadEncrypted() {
        val e = assertFailsWith<ToxNewException> { ToxCoreImpl(options(resource("encrypted.tox"))) }
        assertEquals(ToxNewException.Code.LOAD_ENCRYPTED, e.code)
    }

    @Test
    fun encryptedProfile_wrongPassphrase_failsToDecrypt() {
        val encrypted = resource("encrypted.tox")
        ToxCryptoImpl.passKeyDeriveWithSalt("wrong".encodeToByteArray(), ToxCryptoImpl.getSalt(encrypted)).use { key ->
            assertFailsWith<ToxDecryptionException> { ToxCryptoImpl.decrypt(key, encrypted) }
        }
    }

    @Test
    fun resavedProfile_keepsIdentityAndFriends() {
        val resaved = ToxCoreImpl(options(resource("plain.tox"))).use { it.savedata }
        ToxCoreImpl(options(resaved)).use { assertProfile(it) }
    }

    private companion object {
        const val DIR = "/savedata/toxcore-0.2.20"
    }
}

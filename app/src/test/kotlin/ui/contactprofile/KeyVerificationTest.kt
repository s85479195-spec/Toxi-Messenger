// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import kotlin.test.Test
import kotlin.test.assertEquals

private const val CONTACT = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OWN = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A38"

/** A Tox ID as Tox builds it: key, NoSpam, and the XOR of the 2-byte blocks of both as checksum. */
fun toxIdOf(key: String, nospam: String = "0A0B0C0D"): String {
    val body = key + nospam
    return body + "%04X".format(body.chunked(4).fold(0) { checksum, block -> checksum xor block.toInt(16) })
}

/** The QR code scanned in a contact's profile, checked against the contact's key. */
class KeyVerificationTest {
    private fun check(scanned: String) = checkScannedToxId(scanned, CONTACT, OWN)

    @Test
    fun `a valid Tox ID with the contact's key matches, whatever its NoSpam and however it is written`() {
        assertEquals(ScanResult.Matches, check(toxIdOf(CONTACT)))
        assertEquals(ScanResult.Matches, check(toxIdOf(CONTACT, "FFFFFFFF")))
        // As Toxi's own profile shows it in the QR code, and as people type it.
        assertEquals(ScanResult.Matches, check("tox:" + toxIdOf(CONTACT)))
        assertEquals(ScanResult.Matches, check(" " + toxIdOf(CONTACT).lowercase().chunked(4).joinToString(" ") + "\n"))
    }

    @Test
    fun `a valid Tox ID with another key does not match, one character is enough`() {
        assertEquals(ScanResult.DoesNotMatch, check(toxIdOf(OTHER)))
    }

    @Test
    fun `the user's own Tox ID is named as such`() {
        assertEquals(ScanResult.OwnId, check("tox:" + toxIdOf(OWN)))
    }

    @Test
    fun `a wrong checksum is reported as such, even when the key would match`() {
        val valid = toxIdOf(CONTACT)
        val wrongChecksum = valid.dropLast(1) + if (valid.last() == '0') '1' else '0'
        assertEquals(ScanResult.Checksum, check(wrongChecksum))
        // A changed key with the old checksum.
        assertEquals(ScanResult.Checksum, check(OTHER + valid.drop(64)))
    }

    @Test
    fun `anything that is not a Tox ID is not one`() {
        val id = toxIdOf(CONTACT)
        for (text in listOf("", "hello", "https://example.com/", CONTACT, id + "00", "G" + id.drop(1))) {
            assertEquals(ScanResult.NotToxId, check(text), text)
        }
    }
}

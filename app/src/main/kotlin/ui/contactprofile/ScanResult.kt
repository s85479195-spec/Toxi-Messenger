// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import im.toxi.app.ui.addcontact.normalizeToxId
import im.toxi.domain.tox.ToxID
import im.toxi.domain.tox.ToxIdValidator

/** What a QR code scanned in a contact's profile says about the contact's key. */
enum class ScanResult {
    /** A Tox ID whose public key is this contact's key: the contact is marked as verified. */
    Matches,

    /** A valid Tox ID with another public key. Nothing is marked. */
    DoesNotMatch,

    /** A valid Tox ID with the user's own public key: the user scanned their own code. Nothing is marked. */
    OwnId,

    /** 76 hexadecimal characters whose checksum is wrong: misread or changed. Nothing is marked. */
    Checksum,

    /** No Tox ID at all. Nothing is marked. */
    NotToxId,
}

/**
 * Compares the Tox ID in a scanned QR code with [contactKey]. The text is taken the way the "add contact" form
 * takes it ([normalizeToxId]: without "tox:", spaces and line breaks, in upper case) and checked the same way
 * ([ToxIdValidator]), checksum included: only a Tox ID that is valid as a whole counts. Its public key (the first
 * 64 characters) decides; the NoSpam and checksum after it change nothing about whose key it is.
 */
fun checkScannedToxId(scanned: String, contactKey: String, ownKey: String): ScanResult {
    val text = normalizeToxId(scanned)
    return when (ToxIdValidator.validate(ToxID(text))) {
        ToxIdValidator.Result.NOT_HEX, ToxIdValidator.Result.INCORRECT_LENGTH -> ScanResult.NotToxId

        ToxIdValidator.Result.INVALID_CHECKSUM -> ScanResult.Checksum

        ToxIdValidator.Result.NO_ERROR -> {
            val key = ToxID(text).toPublicKey().string()
            when {
                key.equals(contactKey, ignoreCase = true) -> ScanResult.Matches
                key.equals(ownKey, ignoreCase = true) -> ScanResult.OwnId
                else -> ScanResult.DoesNotMatch
            }
        }
    }
}

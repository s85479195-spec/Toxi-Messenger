// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.security.SecureRandom
import java.util.Locale

private const val ID_LENGTH = 8
private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
private val EXTENSION = Regex("[a-z0-9]{1,8}")

object FileNames {
    private val random = SecureRandom()

    /**
     * A name that says nothing about the file: eight random characters and
     * the extension of [original], so that the receiver's device still knows
     * what kind of file it is. The extension is kept only if it is short and
     * made of letters and digits; it is written in lower case.
     */
    fun anonymous(original: String): String {
        val id = String(CharArray(ID_LENGTH) { ALPHABET[random.nextInt(ALPHABET.length)] })
        val dot = original.lastIndexOf('.')
        val extension = if (dot > 0) original.substring(dot + 1).lowercase(Locale.ROOT) else ""
        return if (EXTENSION.matches(extension)) "$id.$extension" else id
    }
}

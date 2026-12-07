// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.SecureRandom

private const val HEX = "0123456789abcdef"

/**
 * The key of the encrypted database: [LENGTH] random bytes. It exists in
 * the clear only in memory; on disk it is kept wrapped (see
 * [DatabaseKeyVault]). Call [destroy] when a copy is no longer needed.
 */
class DatabaseKey private constructor(private val bytes: ByteArray) {
    @Volatile
    private var destroyed = false

    /** A copy of the raw key. The caller overwrites it after use. */
    fun copyBytes(): ByteArray {
        check(!destroyed) { "The database key was destroyed" }
        return bytes.copyOf()
    }

    /**
     * The key in SQLCipher's raw key form: the ASCII text `x'<64 hex digits>'`.
     * SQLCipher uses a key given like this directly as the 256-bit key, without
     * deriving one from a passphrase. The caller owns the array.
     */
    fun toKeySpec(): ByteArray {
        check(!destroyed) { "The database key was destroyed" }
        val spec = ByteArray(KEY_SPEC_LENGTH)
        spec[0] = 'x'.code.toByte()
        spec[1] = '\''.code.toByte()
        for (i in bytes.indices) {
            val value = bytes[i].toInt() and 0xff
            spec[2 + 2 * i] = HEX[value ushr 4].code.toByte()
            spec[3 + 2 * i] = HEX[value and 0x0f].code.toByte()
        }
        spec[KEY_SPEC_LENGTH - 1] = '\''.code.toByte()
        return spec
    }

    /** Overwrites this copy of the key. */
    fun destroy() {
        destroyed = true
        bytes.fill(0)
    }

    /** Never the key itself, so that it cannot end up in a log. */
    override fun toString(): String = "DatabaseKey(redacted)"

    companion object {
        const val LENGTH = 32
        const val KEY_SPEC_LENGTH = 2 * LENGTH + 3

        fun generate(random: SecureRandom): DatabaseKey {
            val bytes = ByteArray(LENGTH)
            random.nextBytes(bytes)
            return DatabaseKey(bytes)
        }

        /** Copies [raw]; the caller still owns and overwrites its array. */
        fun of(raw: ByteArray): DatabaseKey {
            require(raw.size == LENGTH) { "A database key has $LENGTH bytes" }
            return DatabaseKey(raw.copyOf())
        }
    }
}

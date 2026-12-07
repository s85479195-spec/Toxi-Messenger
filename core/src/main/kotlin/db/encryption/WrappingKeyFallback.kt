// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.ProviderException
import javax.crypto.SecretKey

/** One way to make a wrapping key, for instance in a StrongBox. [name] is for the log. */
class WrappingKeyAttempt(val name: String, val generate: () -> SecretKey)

/**
 * Returns the key of the first of [attempts] that both makes a key and
 * wraps and unwraps with it. A keystore can hand out a key and then fail
 * to use it; such a key is removed with [discard] and the next attempt
 * made, so that one broken implementation does not rule out the working
 * one for good.
 *
 * @param fallingBack told the name of an attempt that did not work and why, before the next one.
 * @throws GeneralSecurityException if none of them works; nothing is left behind then.
 */
@Throws(GeneralSecurityException::class)
fun firstWorkingWrappingKey(
    attempts: List<WrappingKeyAttempt>,
    discard: () -> Unit,
    wrapper: KeyWrapper = AesGcmKeyWrapper,
    fallingBack: (name: String, cause: Exception) -> Unit = { _, _ -> },
): SecretKey {
    var last: Exception? = null
    for ((index, attempt) in attempts.withIndex()) {
        val failure = try {
            val key = attempt.generate()
            checkRoundTrip(key, wrapper)
            return key
        } catch (e: ProviderException) {
            e
        } catch (e: GeneralSecurityException) {
            e
        }
        last = failure
        discard()
        if (index < attempts.lastIndex) fallingBack(attempt.name, failure)
    }
    throw GeneralSecurityException("The keystore could not make a usable key", last)
}

private fun checkRoundTrip(key: SecretKey, wrapper: KeyWrapper) {
    // Not a secret: all that matters is that it comes back unchanged.
    val probe = ByteArray(DatabaseKey.LENGTH) { it.toByte() }
    val unwrapped = wrapper.unwrap(key, wrapper.wrap(key, probe))
    if (!MessageDigest.isEqual(probe, unwrapped)) {
        throw GeneralSecurityException("The keystore did not return what it wrapped")
    }
}

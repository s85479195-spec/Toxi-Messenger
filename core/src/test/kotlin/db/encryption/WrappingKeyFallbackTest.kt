// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db.encryption

import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.crypto.SecretKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

/** A wrapper that fails for the keys in [broken], as a keystore does that makes keys it cannot use. */
private class SelectiveWrapper(private val broken: Set<SecretKey>, private val failure: () -> Exception) : KeyWrapper {
    override fun wrap(wrappingKey: SecretKey, plain: ByteArray): ByteArray {
        if (wrappingKey in broken) throw failure()
        return AesGcmKeyWrapper.wrap(wrappingKey, plain)
    }

    override fun unwrap(wrappingKey: SecretKey, blob: ByteArray): ByteArray = AesGcmKeyWrapper.unwrap(wrappingKey, blob)
}

class WrappingKeyFallbackTest {
    private val strongBox = FakeWrappingKeys.newAesKey()
    private val default = FakeWrappingKeys.newAesKey()
    private var discarded = 0
    private val fallbacks = mutableListOf<String>()

    private fun pick(attempts: List<WrappingKeyAttempt>, wrapper: KeyWrapper = AesGcmKeyWrapper) =
        firstWorkingWrappingKey(attempts, { discarded++ }, wrapper) { name, _ -> fallbacks += name }

    @Test
    fun `the first keystore is used when its key works`() {
        val key = pick(
            listOf(
                WrappingKeyAttempt("StrongBox") { strongBox },
                WrappingKeyAttempt("default") { error("must not be asked") },
            ),
        )
        assertSame(strongBox, key)
        assertEquals(0, discarded)
        assertEquals(emptyList(), fallbacks)
    }

    @Test
    fun `a keystore that cannot make a key is followed by the next`() {
        val key = pick(
            listOf(
                WrappingKeyAttempt("StrongBox") { throw ProviderException("simulated: StrongBox unavailable") },
                WrappingKeyAttempt("default") { default },
            ),
        )
        assertSame(default, key)
        assertEquals(1, discarded)
        assertEquals(listOf("StrongBox"), fallbacks)
    }

    @Test
    fun `a keystore whose key cannot wrap is followed by the next, and its key is removed`() {
        for (failure in listOf<() -> Exception>(
            { ProviderException("simulated: keystore operation failed") },
            { GeneralSecurityException("simulated") },
        )) {
            discarded = 0
            fallbacks.clear()
            val key = pick(
                listOf(WrappingKeyAttempt("StrongBox") { strongBox }, WrappingKeyAttempt("default") { default }),
                SelectiveWrapper(setOf(strongBox), failure),
            )
            assertSame(default, key)
            assertEquals(1, discarded)
            assertEquals(listOf("StrongBox"), fallbacks)
        }
    }

    @Test
    fun `a key that does not return what it wrapped is not used`() {
        val lying = object : KeyWrapper {
            override fun wrap(wrappingKey: SecretKey, plain: ByteArray) = AesGcmKeyWrapper.wrap(wrappingKey, plain)
            override fun unwrap(wrappingKey: SecretKey, blob: ByteArray): ByteArray {
                val plain = AesGcmKeyWrapper.unwrap(wrappingKey, blob)
                if (wrappingKey === strongBox) plain[0] = (plain[0].toInt() xor 1).toByte()
                return plain
            }
        }
        val key = pick(
            listOf(WrappingKeyAttempt("StrongBox") { strongBox }, WrappingKeyAttempt("default") { default }),
            lying,
        )
        assertSame(default, key)
    }

    @Test
    fun `when no keystore works nothing is left behind and the failure is reported`() {
        assertFailsWith<GeneralSecurityException> {
            pick(
                listOf(WrappingKeyAttempt("StrongBox") { strongBox }, WrappingKeyAttempt("default") { default }),
                SelectiveWrapper(setOf(strongBox, default)) { ProviderException("simulated") },
            )
        }
        assertEquals(2, discarded)
        assertEquals(listOf("StrongBox"), fallbacks)
    }
}

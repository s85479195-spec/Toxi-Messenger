// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import android.app.Application
import android.app.KeyguardManager
import android.os.Build
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What Toxi asks BiometricPrompt for, on the Android versions where the library behaves differently. */
@RunWith(AndroidJUnit4::class)
class DeviceAuthenticationTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `a strong biometric or the screen lock, and on Android 9 and 10 the documented fallback`() {
        for (sdk in 24..27) assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, appLockAuthenticators(sdk), "$sdk")
        for (sdk in 28..29) assertEquals(BIOMETRIC_WEAK or DEVICE_CREDENTIAL, appLockAuthenticators(sdk), "$sdk")
        for (sdk in 30..36) assertEquals(BIOMETRIC_STRONG or DEVICE_CREDENTIAL, appLockAuthenticators(sdk), "$sdk")
        // The screen lock is always one of them.
        for (sdk in 24..36) assertTrue(appLockAuthenticators(sdk) and DEVICE_CREDENTIAL != 0)
    }

    /** BiometricPrompt refuses, when the prompt is built, what this Android version does not support. */
    @Test
    @Config(sdk = [28, 30, 31, 36])
    fun `the prompt builds on this Android version with what it accepts`() {
        val info = appLockPromptInfo("Unlock Toxi", "Use your screen lock or biometrics")
        assertEquals(appLockAuthenticators(), info.allowedAuthenticators)
        assertEquals("Unlock Toxi", info.title)
        assertEquals("Use your screen lock or biometrics", info.subtitle)
        // Unlocking with the face needs no extra tap, and the screen lock replaces a "cancel" button.
        assertEquals(false, info.isConfirmationRequired)
        assertEquals("", info.negativeButtonText.toString())
        assertTrue(info.allowedAuthenticators and DEVICE_CREDENTIAL != 0)
    }

    @Test
    @Config(sdk = [28])
    fun `on Android 9 the strong combination is refused, which is why the fallback is used`() {
        assertFailsWith<IllegalArgumentException> {
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Unlock Toxi")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build()
        }
    }

    @Test
    fun `cancelling is not an error, a removed screen lock is told apart, anything else keeps Android's text`() {
        for (code in listOf(
            BiometricPrompt.ERROR_USER_CANCELED,
            BiometricPrompt.ERROR_CANCELED,
            BiometricPrompt.ERROR_NEGATIVE_BUTTON,
        )) {
            assertEquals(AuthOutcome.Canceled, outcomeOfError(code, "x"), "$code")
        }
        assertEquals(AuthOutcome.NoScreenLock, outcomeOfError(BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL, "x"))
        assertEquals(
            AuthOutcome.Failed(BiometricPrompt.ERROR_LOCKOUT, "Too many attempts. Try again later."),
            outcomeOfError(BiometricPrompt.ERROR_LOCKOUT, "Too many attempts. Try again later."),
        )
        assertEquals(
            AuthOutcome.Failed(BiometricPrompt.ERROR_HW_UNAVAILABLE, "Hardware not available"),
            outcomeOfError(BiometricPrompt.ERROR_HW_UNAVAILABLE, "Hardware not available"),
        )
    }

    @Test
    @Config(sdk = [28, 30, 36])
    fun `without a PIN, pattern or password there is nothing to ask for`() {
        shadowOf(checkNotNull(app.getSystemService<KeyguardManager>())).setIsDeviceSecure(false)
        assertEquals(LockAvailability.NoScreenLock, BiometricDeviceAuthentication(app).availability())
    }

    /** Below Android 11 the library itself decides: the screen lock is enough. */
    @Test
    @Config(sdk = [28])
    fun `with a screen lock the prompt is available`() {
        assertEquals(Build.VERSION_CODES.P, Build.VERSION.SDK_INT)
        shadowOf(checkNotNull(app.getSystemService<KeyguardManager>())).setIsDeviceSecure(true)
        assertEquals(LockAvailability.Available, BiometricDeviceAuthentication(app).availability())
    }
}

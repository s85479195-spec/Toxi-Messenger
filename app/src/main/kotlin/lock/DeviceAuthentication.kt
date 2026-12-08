// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity

/** Whether Android can ask for the screen lock on this device. */
sealed interface LockAvailability {
    data object Available : LockAvailability

    /** No PIN, pattern or password is set: there is nothing to ask for. */
    data object NoScreenLock : LockAvailability

    /** A screen lock is set, but Android refuses the prompt; [code] is BiometricManager's answer. */
    data class Unavailable(val code: Int) : LockAvailability
}

/** How a prompt ended. A single wrong fingerprint is not an end: the prompt stays and the user tries again. */
sealed interface AuthOutcome {
    data object Succeeded : AuthOutcome

    /** The user closed the prompt, or Android did (e.g. Toxi left the screen). */
    data object Canceled : AuthOutcome

    /** The screen lock was removed while Toxi was locked. */
    data object NoScreenLock : AuthOutcome

    /** Any other error, with Android's own text for it (e.g. too many attempts). */
    data class Failed(val code: Int, val message: String) : AuthOutcome
}

/** A prompt bound to the activity or fragment that shows it. */
fun interface UnlockPrompt {
    fun show(title: String, subtitle: String)
}

/**
 * Android's prompt for the screen lock (PIN, pattern, password) or biometrics. Toxi keeps no PIN or
 * password of its own for this and never sees what the user enters.
 */
interface DeviceAuthentication {
    fun availability(): LockAvailability

    /** Call from `onCreate`: the prompt survives configuration changes and reports to [onResult]. */
    fun prompt(activity: FragmentActivity, onResult: (AuthOutcome) -> Unit): UnlockPrompt

    /** Call from `onCreate`. */
    fun prompt(fragment: Fragment, onResult: (AuthOutcome) -> Unit): UnlockPrompt
}

/**
 * What the app lock accepts: a strong (Class 3) biometric or the screen lock. Android 9 and 10 do not
 * support that combination in BiometricPrompt (androidx.biometric, `setAllowedAuthenticators`); there the
 * documented fallback, a weak (Class 2) biometric or the screen lock, is used. The screen lock always works.
 */
fun appLockAuthenticators(sdk: Int = Build.VERSION.SDK_INT): Int =
    if (sdk == Build.VERSION_CODES.P || sdk == Build.VERSION_CODES.Q) {
        BIOMETRIC_WEAK or DEVICE_CREDENTIAL
    } else {
        BIOMETRIC_STRONG or DEVICE_CREDENTIAL
    }

/** The prompt's texts and what it accepts. Throws, as BiometricPrompt does, for a combination this Android rejects. */
fun appLockPromptInfo(title: String, subtitle: String): BiometricPrompt.PromptInfo =
    BiometricPrompt.PromptInfo.Builder()
        .setTitle(title)
        .setSubtitle(subtitle)
        .setAllowedAuthenticators(appLockAuthenticators())
        // Unlocking with the face needs no extra tap.
        .setConfirmationRequired(false)
        .build()

/** The outcome of an error code of [BiometricPrompt.AuthenticationCallback.onAuthenticationError]. */
fun outcomeOfError(code: Int, message: CharSequence): AuthOutcome = when (code) {
    BiometricPrompt.ERROR_USER_CANCELED,
    BiometricPrompt.ERROR_CANCELED,
    BiometricPrompt.ERROR_NEGATIVE_BUTTON,
    -> AuthOutcome.Canceled
    BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL -> AuthOutcome.NoScreenLock
    else -> AuthOutcome.Failed(code, message.toString())
}

/**
 * The answers come through the main thread's executor, which posts them: never in the middle of a fragment
 * transaction (MainActivity runs one when it unlocks).
 */
class BiometricDeviceAuthentication(context: Context) : DeviceAuthentication {
    private val context = context.applicationContext

    override fun availability(): LockAvailability {
        val keyguard = context.getSystemService<KeyguardManager>()
        if (keyguard == null || !keyguard.isDeviceSecure) return LockAvailability.NoScreenLock
        val code = BiometricManager.from(context).canAuthenticate(appLockAuthenticators())
        return if (code == BiometricManager.BIOMETRIC_SUCCESS) {
            LockAvailability.Available
        } else {
            LockAvailability.Unavailable(code)
        }
    }

    override fun prompt(activity: FragmentActivity, onResult: (AuthOutcome) -> Unit): UnlockPrompt =
        BiometricPrompt(activity, ContextCompat.getMainExecutor(context), callback(onResult)).asUnlockPrompt()

    override fun prompt(fragment: Fragment, onResult: (AuthOutcome) -> Unit): UnlockPrompt =
        BiometricPrompt(fragment, ContextCompat.getMainExecutor(context), callback(onResult)).asUnlockPrompt()

    private fun BiometricPrompt.asUnlockPrompt() = UnlockPrompt { title, subtitle ->
        authenticate(appLockPromptInfo(title, subtitle))
    }

    private fun callback(onResult: (AuthOutcome) -> Unit) = object : BiometricPrompt.AuthenticationCallback() {
        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) =
            onResult(AuthOutcome.Succeeded)

        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) =
            onResult(outcomeOfError(errorCode, errString))
    }
}

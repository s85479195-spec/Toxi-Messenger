// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity

/** An [AppLockStore] in memory. */
class MemoryAppLockStore(
    override var appLockEnabled: Boolean = false,
    override var appLockTimeout: AppLockTimeout = AppLockTimeout.Default,
) : AppLockStore

/** A clock the test moves. */
class FakeClock(var now: Long = 1_000_000L) {
    fun advance(millis: Long) {
        now += millis
    }
}

/**
 * Android's prompt as the test plays it: [shown] records each prompt that came up, and [answer] gives the
 * answer Android would give to the one shown last.
 */
class FakeDeviceAuthentication(var availability: LockAvailability = LockAvailability.Available) : DeviceAuthentication {
    val shown = mutableListOf<Pair<String, String>>()
    private var open: ((AuthOutcome) -> Unit)? = null
    private var openInActivity = false

    override fun availability(): LockAvailability = availability

    override fun prompt(activity: FragmentActivity, onResult: (AuthOutcome) -> Unit): UnlockPrompt {
        // As BiometricPrompt: made again by a recreated activity, it answers the prompt that is still open.
        if (open != null && openInActivity) open = onResult
        return prompt(onResult, inActivity = true)
    }

    override fun prompt(fragment: Fragment, onResult: (AuthOutcome) -> Unit) = prompt(onResult, inActivity = false)

    private fun prompt(onResult: (AuthOutcome) -> Unit, inActivity: Boolean) = UnlockPrompt { title, subtitle ->
        shown += title to subtitle
        open = onResult
        openInActivity = inActivity
    }

    fun answer(outcome: AuthOutcome) {
        val callback = checkNotNull(open) { "no prompt is shown" }
        open = null
        callback(outcome)
    }
}

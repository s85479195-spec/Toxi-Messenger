// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** How long Toxi may be away from the screen before it asks for the screen lock again. */
enum class AppLockTimeout(val key: String, val millis: Long) {
    Immediately("immediately", 0),
    OneMinute("1min", 60_000),
    FiveMinutes("5min", 300_000),
    FifteenMinutes("15min", 900_000),
    ;

    companion object {
        val Default = OneMinute

        fun fromKey(key: String?): AppLockTimeout = entries.firstOrNull { it.key == key } ?: Default
    }
}

/** Where the choice is kept; [im.toxi.app.settings.Settings] in the app. */
interface AppLockStore {
    var appLockEnabled: Boolean
    var appLockTimeout: AppLockTimeout
}

data class AppLockState(
    val enabled: Boolean = false,
    val timeout: AppLockTimeout = AppLockTimeout.Default,
    /** Nothing of Toxi's content is shown while this is set. */
    val locked: Boolean = false,
)

/**
 * Whether Toxi's screens may be shown. One per process (App.appLock): a new process starts locked when the
 * app lock is on, and so does Toxi when it was away from the screen for at least the chosen time.
 *
 * Unlocking is only done by [authenticated], which the activity calls when Android's prompt for the screen
 * lock or biometrics reports success. Nothing here is a secret or protects data: this decides what the
 * activity shows.
 *
 * [clock] counts milliseconds and must not jump: `SystemClock.elapsedRealtime` in the app, which also
 * counts while the device sleeps.
 */
class AppLock(private val store: AppLockStore, private val clock: () -> Long) {
    private val _state = MutableStateFlow(
        store.appLockEnabled.let { enabled -> AppLockState(enabled, store.appLockTimeout, locked = enabled) },
    )
    val state: StateFlow<AppLockState> = _state.asStateFlow()

    val locked: Boolean get() = _state.value.locked

    /** When Toxi left the screen while it was unlocked; null while it is on the screen. */
    private var leftAt: Long? = null

    /** Android's prompt is on the screen and has not answered yet. */
    var prompting: Boolean = false
        private set

    /** Whether the prompt comes up by itself the next time the activity is resumed. */
    private var autoPrompt: Boolean = locked

    /** Toxi is no longer on the screen (the activity stopped, not for a configuration change). */
    fun left() {
        val now = _state.value
        if (now.enabled && !now.locked) leftAt = clock()
    }

    /** Toxi is on the screen again. Locks if it was away for at least the chosen time. */
    fun returned() {
        val at = leftAt
        leftAt = null
        val now = _state.value
        if (!now.enabled) return
        if (now.locked) {
            // Back after leaving the lock screen: ask again by itself, but not while a prompt is still open
            // (below Android 10 the screen lock is an activity of its own, which stops Toxi's).
            if (!prompting) autoPrompt = true
            return
        }
        if (at == null) return
        val away = clock() - at
        // A clock that went backwards cannot say how long Toxi was away.
        if (away >= now.timeout.millis || away < 0) lock()
    }

    /** Whether the activity should bring up the prompt now; true once per time Toxi was locked or came back. */
    fun takeAutoPrompt(): Boolean {
        if (!locked || !autoPrompt || prompting) return false
        autoPrompt = false
        return true
    }

    /** The prompt is shown. */
    fun prompted() {
        prompting = true
    }

    /** The prompt answered without success (cancelled or an error). Toxi stays locked. */
    fun promptEnded() {
        prompting = false
    }

    /** Android confirmed the screen lock or biometrics. */
    fun authenticated() {
        prompting = false
        leftAt = null
        _state.update { it.copy(locked = false) }
    }

    /** Turned on in the settings, after the user confirmed the screen lock there; Toxi stays unlocked. */
    fun turnOn() {
        store.appLockEnabled = true
        leftAt = null
        _state.update { it.copy(enabled = true, locked = false) }
    }

    /** Turned off: in the settings, or on the lock screen of a device that has no screen lock any more. */
    fun turnOff() {
        store.appLockEnabled = false
        leftAt = null
        prompting = false
        autoPrompt = false
        _state.update { it.copy(enabled = false, locked = false) }
    }

    fun setTimeout(timeout: AppLockTimeout) {
        store.appLockTimeout = timeout
        _state.update { it.copy(timeout = timeout) }
    }

    private fun lock() {
        autoPrompt = true
        _state.update { it.copy(locked = true) }
    }
}

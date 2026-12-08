// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import im.toxi.domain.wake.pushUrlProblem
import javax.inject.Inject

private const val PREFERENCES = "wake_up"
private const val KEY_REACHABILITY = "reachability"
private const val KEY_ENDPOINT = "endpoint"
private const val KEY_REGISTRATION = "registration"
private const val KEY_FAILURE = "failure"
private const val KEY_HOLDERS = "holders"

/** How Toxi is reachable while the app is not on the screen. */
enum class Reachability {
    /** The foreground service keeps Toxi online all the time, as it always has. The default. */
    AlwaysOnline,

    /** Toxi goes offline between uses; a UnifiedPush distributor app wakes it (opt-in, T5 part 2). */
    UnifiedPush,
}

/** Where the registration with the distributor app stands. Only meaningful with [Reachability.UnifiedPush]. */
enum class PushRegistration {
    /** Not registered, and not trying to. */
    None,

    /** Asked the distributor to register Toxi; no address yet. */
    Pending,

    /** The distributor gave an https address, which Toxi shares with its contacts. */
    Registered,

    /** The distributor reported that it could not register Toxi; see [WakeUpStore.failure]. */
    Failed,

    /** The distributor gave an address Toxi does not share: not https, or not one [pushUrlProblem] accepts. */
    NotHttps,

    /** The distributor ended the registration (or was uninstalled). */
    Unregistered,

    /** The distributor's server is unavailable for now; the address stays. */
    TempUnavailable,
}

/**
 * What Toxi keeps about being woken through UnifiedPush, in a preferences file of its own ("wake_up"), not in
 * the database: it is read by the push service and the foreground service before the database is open, and
 * changing it needs no migration.
 *
 * - the chosen [reachability];
 * - the push address ([endpoint]) the distributor gave, only if it is an https address Toxi shares;
 * - the [registration] state, for the settings screen;
 * - the contacts who were sent an address and have not yet been told to forget it ([holders]). They are told
 *   (an empty packet 181) when they are next online after the address was taken back.
 *
 * The address is not secret from contacts (they get it), but it is not logged either: anyone who has it can
 * wake the device.
 */
class WakeUpStore @Inject constructor(context: Context) {
    private val preferences: SharedPreferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

    var reachability: Reachability
        get() = Reachability.entries.firstOrNull { it.name == preferences.getString(KEY_REACHABILITY, null) }
            ?: Reachability.AlwaysOnline
        set(value) = preferences.edit { putString(KEY_REACHABILITY, value.name) }

    /** The push address to share: null unless the distributor gave one and it is an https address. */
    var endpoint: String?
        get() = preferences.getString(KEY_ENDPOINT, null)?.takeIf { pushUrlProblem(it) == null }
        set(value) = preferences.edit {
            if (value == null) remove(KEY_ENDPOINT) else putString(KEY_ENDPOINT, value)
        }

    var registration: PushRegistration
        get() = PushRegistration.entries.firstOrNull { it.name == preferences.getString(KEY_REGISTRATION, null) }
            ?: PushRegistration.None
        set(value) = preferences.edit { putString(KEY_REGISTRATION, value.name) }

    /** The distributor's reason with [PushRegistration.Failed], as it named it (`FailedReason`). */
    var failure: String?
        get() = preferences.getString(KEY_FAILURE, null)
        set(value) = preferences.edit {
            if (value == null) remove(KEY_FAILURE) else putString(KEY_FAILURE, value)
        }

    /**
     * Whether Toxi may go offline between uses: wake-up is chosen and there is an address to be woken at.
     * Without one Toxi stays online, so that choosing wake-up never leaves it silently unreachable.
     */
    val wakesUp: Boolean get() = reachability == Reachability.UnifiedPush && endpoint != null

    /** Public keys of the contacts who may hold an address of this device. */
    val holders: Set<String> get() = preferences.getStringSet(KEY_HOLDERS, null).orEmpty().toSet()

    // Several instances share one SharedPreferences object per process: it is the lock.
    fun addHolder(publicKey: String) = synchronized(preferences) {
        val now = holders
        if (publicKey !in now) preferences.edit { putStringSet(KEY_HOLDERS, now + publicKey) }
    }

    fun removeHolder(publicKey: String) = synchronized(preferences) {
        val now = holders
        if (publicKey in now) preferences.edit { putStringSet(KEY_HOLDERS, now - publicKey) }
    }

    /** Called on the main thread after each change. Held weakly by Android: keep a reference. */
    fun listen(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.registerOnSharedPreferenceChangeListener(listener)

    fun stopListening(listener: SharedPreferences.OnSharedPreferenceChangeListener) =
        preferences.unregisterOnSharedPreferenceChangeListener(listener)
}

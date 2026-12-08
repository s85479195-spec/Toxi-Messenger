// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.util.Log
import im.toxi.app.App
import im.toxi.domain.wake.pushUrlProblem
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

private const val TAG = "PushEvents"

/**
 * What the distributor app tells Toxi, through the UnifiedPush connector (its receiver binds [ToxiPushService],
 * which passes everything on to here). This runs before the database is open, and maybe in a process that was
 * started for it: it keeps to [WakeUpStore] and [WakeKeeper], and gets [sharer] only while Tox runs.
 *
 * Toxi registers one instance, the connector's default; events for any other are ignored. So are all events
 * while wake-up is not chosen: the user may have turned it off while the distributor was still answering.
 */
class PushEvents(
    private val store: WakeUpStore,
    private val keeper: WakeKeeper,
    /** The sharer while Tox runs, otherwise null (contacts then get the address when they next come online). */
    private val sharer: () -> PushAddressSharer?,
) {
    private fun ours(instance: String) = instance == INSTANCE_DEFAULT && store.reachability == Reachability.UnifiedPush

    /** A new address: shared if it is https, otherwise kept back and the user told why. */
    fun onNewEndpoint(url: String, instance: String) {
        if (!ours(instance)) return
        val problem = pushUrlProblem(url)
        if (problem == null) {
            store.endpoint = url
            store.failure = null
            store.registration = PushRegistration.Registered
        } else {
            // The address contacts may have from before is no longer the one: they are told to forget it.
            store.endpoint = null
            store.failure = problem.name
            store.registration = PushRegistration.NotHttps
        }
        Log.i(TAG, "New push address (${if (problem == null) "https" else problem.name})")
        sharer()?.shareWithOnlineFriends()
    }

    fun onRegistrationFailed(reason: FailedReason, instance: String) {
        if (!ours(instance)) return
        Log.w(TAG, "Registration failed: $reason")
        store.failure = reason.name
        // An address from an earlier registration stays as long as the distributor does not take it back.
        if (store.endpoint == null) store.registration = PushRegistration.Failed
    }

    /** The distributor ended the registration (or it was uninstalled): contacts are told to forget the address. */
    fun onUnregistered(instance: String) {
        if (!ours(instance)) return
        Log.i(TAG, "Unregistered by the distributor")
        store.endpoint = null
        store.failure = null
        store.registration = PushRegistration.Unregistered
        sharer()?.shareWithOnlineFriends()
    }

    fun onTempUnavailable(instance: String) {
        if (!ours(instance)) return
        Log.i(TAG, "The distributor's server is unavailable for now")
        store.registration = PushRegistration.TempUnavailable
    }

    /** A push message. Its content is never read; see [WakeKeeper.onPush]. */
    fun onMessage(instance: String) {
        if (!ours(instance)) return
        val result = keeper.onPush()
        Log.i(TAG, "Push message: $result")
    }
}

/**
 * The service the UnifiedPush connector forwards the distributor's events to (not exported; the connector's
 * receiver binds it from inside the app). The message content goes no further than this class.
 */
class ToxiPushService : PushService() {
    private val events: PushEvents get() = (application as App).pushEvents

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) = events.onNewEndpoint(endpoint.url, instance)

    override fun onMessage(message: PushMessage, instance: String) = events.onMessage(instance)

    override fun onRegistrationFailed(reason: FailedReason, instance: String) =
        events.onRegistrationFailed(reason, instance)

    override fun onUnregistered(instance: String) = events.onUnregistered(instance)

    override fun onTempUnavailable(instance: String) = events.onTempUnavailable(instance)
}

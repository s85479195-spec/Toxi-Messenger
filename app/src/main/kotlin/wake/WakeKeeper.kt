// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import im.toxi.app.R
import im.toxi.app.ToxService
import im.toxi.app.db.notifyToOpenToxi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

private const val TAG = "WakeKeeper"
private const val MISSED_CHANNEL = "Toxi wake-up"

/**
 * How long Toxi stays online in wake-up mode after the last thing that needed it: the app leaving the screen,
 * a call or a file transfer ending, a push message, an incoming message.
 */
const val WAKE_WINDOW_MS = 3 * 60_000L

/** A push message starts a new window at most this often; the ones in between are ignored. */
const val PUSH_WINDOW_INTERVAL_MS = 30_000L

/** Whether the foreground service (and with it Tox) keeps running. */
sealed interface ServiceLifetime {
    /** Keep running; nothing ends it by itself. */
    data object Stay : ServiceLifetime

    /** Keep running until [time] (on the clock of the decision), then decide again. */
    data class StayUntil(val time: Long) : ServiceLifetime

    /** Stop now: Toxi is offline until the app is opened or a push message wakes it. */
    data object Stop : ServiceLifetime
}

/**
 * The whole rule for the foreground service. Without wake-up ([wakesUp] false: the default, or wake-up chosen
 * but no address to be woken at) it always stays, as before. In wake-up mode it stays while it is [busy] (the
 * app on the screen, a call, a ringing call, a file transfer) and for [WAKE_WINDOW_MS] after [lastActive];
 * then it stops.
 */
fun decideLifetime(wakesUp: Boolean, busy: Boolean, lastActive: Long?, now: Long): ServiceLifetime = when {
    !wakesUp || busy -> ServiceLifetime.Stay
    lastActive != null && now < lastActive + WAKE_WINDOW_MS -> ServiceLifetime.StayUntil(lastActive + WAKE_WINDOW_MS)
    else -> ServiceLifetime.Stop
}

/** Whether a push message that arrives at [now] starts a new window. */
fun isNewPushWindow(lastPushWindow: Long?, now: Long): Boolean =
    lastPushWindow == null || now - lastPushWindow >= PUSH_WINDOW_INTERVAL_MS

/** What came of a push message. */
enum class PushWake {
    /** The foreground service was asked to start. */
    Started,

    /** The service runs already; its window was extended. */
    Extended,

    /** Less than [PUSH_WINDOW_INTERVAL_MS] after the last window a push message started: ignored. */
    TooSoon,

    /** Android did not let Toxi start its foreground service from the background; the user was told. */
    Refused,
}

/**
 * The state that decides how long Toxi stays online in wake-up mode, for the whole process. It exists before
 * the database is open (the push service and the foreground service ask it first), so it is not part of the
 * object graph; [im.toxi.app.App.wakeKeeper] holds it.
 *
 * Whether the app is on the screen comes from the activities ([activityStarted], [activityStopped]), the rest
 * from the foreground service, which decides with [decideLifetime].
 */
class WakeKeeper(private val context: Context, private val store: WakeUpStore) {
    /** The clock of the windows; it does not jump with the wall clock. */
    @VisibleForTesting
    var clock: () -> Long = SystemClock::elapsedRealtime

    /** Starts the foreground service; replaced in tests to play Android refusing it. */
    @VisibleForTesting
    var startService: (Context) -> Unit = {
        ContextCompat.startForegroundService(it, Intent(it, ToxService::class.java))
    }

    private val _wakesUp = MutableStateFlow(store.wakesUp)

    /** [WakeUpStore.wakesUp], kept current. */
    val wakesUp: StateFlow<Boolean> get() = _wakesUp

    // Android keeps only a weak reference to it.
    private val storeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        _wakesUp.value = store.wakesUp
    }

    init {
        store.listen(storeListener)
    }

    private var startedActivities = 0
    private val _visible = MutableStateFlow(false)

    /** Whether one of Toxi's activities is started, i.e. the app is on the screen. */
    val visible: StateFlow<Boolean> get() = _visible

    @Volatile
    private var lastActiveAt: Long? = null

    /** The last moment that counts for the window: see [WAKE_WINDOW_MS]. */
    val lastActive: Long? get() = lastActiveAt

    @Volatile
    private var lastPushWindow: Long? = null

    /** Set by [ToxService] from its creation to its end. */
    @Volatile
    var serviceRunning = false

    // Set when a push message asked for the service, until the service has tried to start Tox.
    @Volatile
    private var pushStartPending = false

    // Set when the service stopped for the window, until an activity started again; with the job that stops Tox.
    @Volatile
    private var stoppedForWindow: Job? = null

    /** On the main thread, from the activity callbacks of the application. */
    fun activityStarted() {
        startedActivities++
        _visible.value = true
    }

    /** On the main thread. When the last activity stops, the app has left the screen and the window starts. */
    fun activityStopped() {
        startedActivities = (startedActivities - 1).coerceAtLeast(0)
        if (startedActivities == 0) {
            markActive()
            _visible.value = false
        }
    }

    /** Something happened that keeps Toxi online for another window, counted from now. */
    fun markActive(now: Long = clock()) {
        synchronized(this) {
            val last = lastActiveAt
            if (last == null || now > last) lastActiveAt = now
        }
    }

    /**
     * A push message arrived. Its content is not looked at: it may be anything, also plain text from a contact's
     * client. At most once per [PUSH_WINDOW_INTERVAL_MS] it starts a window: it starts the foreground service if
     * it does not run, which Android may refuse in the background; then the user gets a notification instead.
     */
    fun onPush(): PushWake {
        val now = clock()
        synchronized(this) {
            if (!isNewPushWindow(lastPushWindow, now)) return PushWake.TooSoon
            lastPushWindow = now
            markActive(now)
        }
        if (serviceRunning) return PushWake.Extended
        pushStartPending = true
        return try {
            startService(context)
            PushWake.Started
        } catch (e: IllegalStateException) {
            // ForegroundServiceStartNotAllowedException (Android 12+) is one.
            pushStartPending = false
            Log.w(TAG, "Android refused to start the service: ${e.javaClass.simpleName}")
            notifyMissedWakeUp(context, locked = false)
            PushWake.Refused
        } catch (e: SecurityException) {
            pushStartPending = false
            Log.w(TAG, "Android refused to start the service: ${e.javaClass.simpleName}")
            notifyMissedWakeUp(context, locked = false)
            PushWake.Refused
        }
    }

    /** True once after a push message asked for the service: the service tells the user if Tox cannot start. */
    fun takePushStart(): Boolean = pushStartPending.also { pushStartPending = false }

    /** The service stops for the window: [toxStop] is the job that takes Tox down. */
    fun stoppedForWindow(toxStop: Job) {
        stoppedForWindow = toxStop
    }

    /**
     * The job that stops Tox if the service stopped for the window since the last call; then Tox has to be
     * started again for the screen that is shown.
     */
    fun takeStoppedForWindow(): Job? = stoppedForWindow.also { stoppedForWindow = null }
}

/**
 * A push message woke Toxi (anyone with the address can send one), and Toxi could not go online by itself:
 * Android did not let it start in the background, or the profile has a password ([locked]).
 */
fun notifyMissedWakeUp(context: Context, locked: Boolean) = notifyToOpenToxi(
    context,
    MISSED_CHANNEL,
    R.string.wakeup_channel,
    R.string.wakeup_channel_text,
    R.string.wakeup_missed_title,
    if (locked) R.string.wakeup_missed_locked else R.string.wakeup_missed_text,
)

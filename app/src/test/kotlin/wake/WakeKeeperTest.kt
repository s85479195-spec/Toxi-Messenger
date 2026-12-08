// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.Manifest
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Looper
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ToxService
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Job
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

private const val URL = "https://push.example/up/token"

/** The process-wide state of wake-up mode: push messages, their rate limit, a refused start, the screen. */
@RunWith(AndroidJUnit4::class)
class WakeKeeperTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val store = WakeUpStore(context)
    private var now = 1_000_000L
    private val starts = mutableListOf<Context>()
    private lateinit var keeper: WakeKeeper

    @BeforeTest
    fun setUp() {
        keeper = WakeKeeper(context, store)
        keeper.clock = { now }
        keeper.startService = { starts += it }
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun notifications(): List<Notification> =
        shadowOf(checkNotNull(context.getSystemService<NotificationManager>())).allNotifications

    @Test
    fun `a push message starts the service and opens a window, at most once per 30 seconds`() {
        assertEquals(PushWake.Started, keeper.onPush())
        assertEquals(1, starts.size)
        assertEquals(now, keeper.lastActive)
        assertTrue(keeper.takePushStart())
        assertFalse(keeper.takePushStart())

        now += PUSH_WINDOW_INTERVAL_MS - 1
        assertEquals(PushWake.TooSoon, keeper.onPush())
        assertEquals(1, starts.size)
        // The ignored one does not extend the window either.
        assertEquals(now - PUSH_WINDOW_INTERVAL_MS + 1, keeper.lastActive)

        now += 1
        assertEquals(PushWake.Started, keeper.onPush())
        assertEquals(2, starts.size)
        assertEquals(now, keeper.lastActive)
    }

    @Test
    fun `while the service runs a push message only extends its window`() {
        keeper.serviceRunning = true
        assertEquals(PushWake.Extended, keeper.onPush())
        assertEquals(emptyList(), starts)
        assertEquals(now, keeper.lastActive)
        assertFalse(keeper.takePushStart())
    }

    @Test
    fun `the start goes to Toxi's foreground service`() {
        val real = WakeKeeper(context, store)
        assertEquals(PushWake.Started, real.onPush())
        val started = shadowOf(context as Application).nextStartedService
        assertEquals(ToxService::class.java.name, started.component?.className)
    }

    @Test
    fun `when Android refuses the start in the background the user is told to open Toxi`() {
        keeper.startService = { throw ForegroundServiceStartNotAllowedException("not allowed in the background") }
        assertEquals(PushWake.Refused, keeper.onPush())
        assertFalse(keeper.takePushStart())

        val shown = notifications().single()
        assertEquals("Toxi was woken up and is still offline", shown.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(
            "Someone may be trying to reach you. Android did not let Toxi go online in the background. Open " +
                "Toxi to go online.",
            shown.extras.getString(Notification.EXTRA_TEXT),
        )
        // Expanded, the whole text.
        assertEquals(
            shown.extras.getString(Notification.EXTRA_TEXT),
            shown.extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString(),
        )
        // It opens Toxi.
        assertTrue(shown.contentIntent != null)
        val channel = checkNotNull(context.getSystemService<NotificationManager>()).getNotificationChannel(
            shown.channelId,
        )
        assertEquals("Missed wake-ups", channel.name)
    }

    @Test
    fun `a start refused for lack of permission is handled the same way`() {
        keeper.startService = { throw SecurityException("no") }
        assertEquals(PushWake.Refused, keeper.onPush())
        assertEquals(1, notifications().size)
    }

    @Test
    fun `a locked profile gets its own text`() {
        notifyMissedWakeUp(context, locked = true)
        assertEquals(
            "Someone may be trying to reach you. Your profile has a password, so Toxi cannot go online by " +
                "itself. Open Toxi and unlock it.",
            notifications().single().extras.getString(Notification.EXTRA_TEXT),
        )
    }

    @Test
    fun `the window starts when the last activity leaves the screen`() {
        keeper.activityStarted()
        keeper.activityStarted()
        assertTrue(keeper.visible.value)
        keeper.activityStopped()
        assertTrue(keeper.visible.value)
        assertNull(keeper.lastActive)

        now += 5_000
        keeper.activityStopped()
        assertFalse(keeper.visible.value)
        assertEquals(now, keeper.lastActive)

        // More stops than starts do not count below zero.
        keeper.activityStopped()
        keeper.activityStarted()
        assertTrue(keeper.visible.value)
    }

    @Test
    fun `the window is never moved back`() {
        keeper.markActive(500)
        keeper.markActive(400)
        assertEquals(500, keeper.lastActive)
        keeper.markActive(600)
        assertEquals(600, keeper.lastActive)
    }

    @Test
    fun `whether Toxi may go offline follows the store`() {
        assertFalse(keeper.wakesUp.value)
        store.reachability = Reachability.UnifiedPush
        shadowOf(Looper.getMainLooper()).idle()
        // Chosen, but no address yet: Toxi stays online.
        assertFalse(keeper.wakesUp.value)

        store.endpoint = URL
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(keeper.wakesUp.value)

        store.endpoint = "http://push.example/up/token"
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(keeper.wakesUp.value)

        store.endpoint = URL
        store.reachability = Reachability.AlwaysOnline
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(keeper.wakesUp.value)
    }

    @Test
    fun `the service hands over the job that stops Tox once`() {
        val job = Job()
        keeper.stoppedForWindow(job)
        assertEquals(job, keeper.takeStoppedForWindow())
        assertNull(keeper.takeStoppedForWindow())
    }
}

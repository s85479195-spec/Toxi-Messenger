// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import im.toxi.domain.wake.MAX_PUSH_URL_BYTES
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val URL = "https://push.example/up/token"

/** The pure rules of wake-up via UnifiedPush: how long the service stays, how often a push counts, what is sent. */
class WakeRulesTest {
    @Test
    fun `without wake-up the service always stays, as before`() {
        for (busy in listOf(true, false)) {
            for (lastActive in listOf(null, 0L, 1_000_000L)) {
                assertEquals(ServiceLifetime.Stay, decideLifetime(wakesUp = false, busy, lastActive, now = 9_999_999L))
            }
        }
    }

    @Test
    fun `in wake-up mode the service stays while it is busy, whenever it was last active`() {
        assertEquals(ServiceLifetime.Stay, decideLifetime(wakesUp = true, busy = true, lastActive = null, now = 5))
        assertEquals(ServiceLifetime.Stay, decideLifetime(wakesUp = true, busy = true, lastActive = 0, now = 1_000_000))
    }

    @Test
    fun `in wake-up mode the service stays for the window after the last activity, then stops`() {
        val last = 100_000L
        assertEquals(
            ServiceLifetime.StayUntil(last + WAKE_WINDOW_MS),
            decideLifetime(wakesUp = true, busy = false, lastActive = last, now = last),
        )
        assertEquals(
            ServiceLifetime.StayUntil(last + WAKE_WINDOW_MS),
            decideLifetime(wakesUp = true, busy = false, lastActive = last, now = last + WAKE_WINDOW_MS - 1),
        )
        assertEquals(
            ServiceLifetime.Stop,
            decideLifetime(wakesUp = true, busy = false, lastActive = last, now = last + WAKE_WINDOW_MS),
        )
        // Nothing happened at all since the process started.
        assertEquals(ServiceLifetime.Stop, decideLifetime(wakesUp = true, busy = false, lastActive = null, now = 0))
    }

    @Test
    fun `the window is about three minutes`() {
        assertEquals(180_000L, WAKE_WINDOW_MS)
    }

    @Test
    fun `a push message starts a new window at most every 30 seconds`() {
        assertEquals(true, isNewPushWindow(lastPushWindow = null, now = 0))
        assertEquals(false, isNewPushWindow(lastPushWindow = 1_000, now = 1_000))
        assertEquals(false, isNewPushWindow(lastPushWindow = 1_000, now = 1_000 + PUSH_WINDOW_INTERVAL_MS - 1))
        assertEquals(true, isNewPushWindow(lastPushWindow = 1_000, now = 1_000 + PUSH_WINDOW_INTERVAL_MS))
        assertEquals(30_000L, PUSH_WINDOW_INTERVAL_MS)
    }

    @Test
    fun `contacts are sent the address only with wake-up on and an https address`() {
        assertEquals(ShareAction.Send(URL), decideShare(Reachability.UnifiedPush, URL, hold = false))
        assertEquals(ShareAction.Send(URL), decideShare(Reachability.UnifiedPush, URL, hold = true))
        assertEquals(ShareAction.Nothing, decideShare(Reachability.UnifiedPush, null, hold = false))
        assertEquals(ShareAction.Nothing, decideShare(Reachability.AlwaysOnline, URL, hold = false))
        assertEquals(ShareAction.Nothing, decideShare(Reachability.UnifiedPush, "http://push.example/x", false))
    }

    @Test
    fun `a contact who may hold an address is told to forget it once there is none to give`() {
        assertEquals(ShareAction.Withdraw, decideShare(Reachability.AlwaysOnline, null, hold = true))
        assertEquals(ShareAction.Withdraw, decideShare(Reachability.AlwaysOnline, URL, hold = true))
        assertEquals(ShareAction.Withdraw, decideShare(Reachability.UnifiedPush, null, hold = true))
        assertEquals(ShareAction.Withdraw, decideShare(Reachability.UnifiedPush, "http://push.example/x", true))
    }

    @Test
    fun `the address is never part of what is printed`() {
        assertEquals("Send", ShareAction.Send(URL).toString())
    }

    @Test
    fun `packet 181 is the id and the address in UTF-8, or the id alone`() {
        val url = "https://push.example/ü"
        assertContentEquals(byteArrayOf(181.toByte()) + url.toByteArray(Charsets.UTF_8), pushAddressPacket(url))
        assertContentEquals(byteArrayOf(181.toByte()), pushAddressPacket(null))
    }

    @Test
    fun `packet 181 carries at most 1000 bytes of address`() {
        val longest = "https://push.example/" + "a".repeat(MAX_PUSH_URL_BYTES - "https://push.example/".length)
        assertEquals(MAX_PUSH_URL_BYTES + 1, pushAddressPacket(longest).size)
        assertFailsWith<IllegalArgumentException> { pushAddressPacket(longest + "a") }
    }
}

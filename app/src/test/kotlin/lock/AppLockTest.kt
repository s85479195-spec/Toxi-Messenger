// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** When the app lock closes and opens, with a clock the test moves. */
class AppLockTest {
    private val clock = FakeClock()

    private fun lock(store: AppLockStore) = AppLock(store) { clock.now }

    /** An app lock that is on and was opened, as after unlocking. */
    private fun unlocked(timeout: AppLockTimeout): AppLock =
        lock(MemoryAppLockStore(appLockEnabled = true, appLockTimeout = timeout)).also {
            assertTrue(it.locked)
            it.authenticated()
            assertFalse(it.locked)
        }

    /** Toxi leaves the screen and comes back [away] milliseconds later. */
    private fun AppLock.awayFor(away: Long) {
        left()
        clock.advance(away)
        returned()
    }

    @Test
    fun `a new process starts locked when the app lock is on, and only then`() {
        val on = lock(MemoryAppLockStore(appLockEnabled = true, appLockTimeout = AppLockTimeout.FiveMinutes))
        assertEquals(AppLockState(enabled = true, timeout = AppLockTimeout.FiveMinutes, locked = true), on.state.value)

        val off = lock(MemoryAppLockStore(appLockEnabled = false))
        assertEquals(AppLockState(enabled = false, timeout = AppLockTimeout.OneMinute, locked = false), off.state.value)
        // Off, Toxi never locks, however long it was away.
        off.awayFor(24 * 60 * 60 * 1000L)
        assertFalse(off.locked)
    }

    @Test
    fun `only a confirmed screen lock opens it, and coming back does not`() {
        val lock = lock(MemoryAppLockStore(appLockEnabled = true))
        lock.awayFor(0)
        lock.awayFor(10 * 60 * 1000L)
        lock.prompted()
        lock.promptEnded()
        assertTrue(lock.locked)
        lock.authenticated()
        assertFalse(lock.locked)
    }

    @Test
    fun `each time locks again once Toxi was away for at least that long`() {
        for (timeout in AppLockTimeout.entries) {
            val lock = unlocked(timeout)
            if (timeout.millis > 0) {
                lock.awayFor(timeout.millis - 1)
                assertFalse(lock.locked, "$timeout, one millisecond short")
            }
            lock.awayFor(timeout.millis)
            assertTrue(lock.locked, "$timeout, exactly")

            lock.authenticated()
            lock.awayFor(timeout.millis + 60 * 60 * 1000L)
            assertTrue(lock.locked, "$timeout, an hour more")
        }
    }

    @Test
    fun `the absences do not add up, each is measured from when Toxi left`() {
        val lock = unlocked(AppLockTimeout.OneMinute)
        repeat(10) { lock.awayFor(50_000) }
        assertFalse(lock.locked)
        clock.advance(10 * 60 * 1000L)
        // On the screen all that time: no absence.
        lock.returned()
        assertFalse(lock.locked)
    }

    @Test
    fun `immediately means every return, even at once`() {
        val lock = unlocked(AppLockTimeout.Immediately)
        lock.awayFor(0)
        assertTrue(lock.locked)
    }

    @Test
    fun `a clock that went backwards locks`() {
        val lock = unlocked(AppLockTimeout.FifteenMinutes)
        lock.awayFor(-1)
        assertTrue(lock.locked)
    }

    @Test
    fun `a new time applies to the next return and is stored`() {
        val store = MemoryAppLockStore(appLockEnabled = true, appLockTimeout = AppLockTimeout.FifteenMinutes)
        val lock = lock(store).also { it.authenticated() }
        lock.left()
        clock.advance(2 * 60 * 1000L)
        lock.setTimeout(AppLockTimeout.OneMinute)
        lock.returned()
        assertTrue(lock.locked)
        assertEquals(AppLockTimeout.OneMinute, store.appLockTimeout)
        assertEquals(AppLockTimeout.OneMinute, lock.state.value.timeout)
    }

    @Test
    fun `turning it on keeps Toxi open and is stored, so that the next process starts locked`() {
        val store = MemoryAppLockStore()
        val lock = lock(store)
        lock.turnOn()
        assertEquals(AppLockState(enabled = true, timeout = AppLockTimeout.OneMinute, locked = false), lock.state.value)
        assertTrue(store.appLockEnabled)
        lock.awayFor(60_000)
        assertTrue(lock.locked)

        assertTrue(lock(store).locked)
    }

    @Test
    fun `turning it off opens it, is stored, and Toxi no longer locks`() {
        val store = MemoryAppLockStore(appLockEnabled = true, appLockTimeout = AppLockTimeout.Immediately)
        val lock = lock(store)
        lock.turnOff()
        assertEquals(
            AppLockState(enabled = false, timeout = AppLockTimeout.Immediately, locked = false),
            lock.state.value,
        )
        assertFalse(store.appLockEnabled)
        lock.awayFor(60_000)
        assertFalse(lock.locked)
        assertFalse(lock(store).locked)
    }

    @Test
    fun `the prompt comes up by itself once per lock, and again after Toxi was away`() {
        val lock = lock(MemoryAppLockStore(appLockEnabled = true))
        assertTrue(lock.takeAutoPrompt())
        assertFalse(lock.takeAutoPrompt())

        // The user closed the prompt: it does not come back by itself while Toxi stays on the screen.
        lock.prompted()
        lock.promptEnded()
        assertFalse(lock.takeAutoPrompt())

        // Away and back: it does.
        lock.awayFor(1_000)
        assertTrue(lock.takeAutoPrompt())
        assertFalse(lock.takeAutoPrompt())
    }

    @Test
    fun `while the prompt is open, coming back does not ask a second time`() {
        val lock = lock(MemoryAppLockStore(appLockEnabled = true))
        assertTrue(lock.takeAutoPrompt())
        lock.prompted()
        // Below Android 10 the screen lock is an activity of its own: Toxi stops and starts behind it.
        lock.awayFor(5_000)
        assertFalse(lock.takeAutoPrompt())
        // The user cancelled there; Toxi is resumed, and the prompt does not open again by itself.
        lock.promptEnded()
        assertFalse(lock.takeAutoPrompt())
        assertTrue(lock.locked)
    }

    @Test
    fun `after locking again the prompt comes up by itself, and never while unlocked`() {
        val lock = unlocked(AppLockTimeout.OneMinute)
        assertFalse(lock.takeAutoPrompt())
        lock.awayFor(60_000)
        assertTrue(lock.takeAutoPrompt())
    }

    @Test
    fun `the time is kept by key, and an unknown key is the default`() {
        for (timeout in AppLockTimeout.entries) assertEquals(timeout, AppLockTimeout.fromKey(timeout.key))
        assertEquals(AppLockTimeout.OneMinute, AppLockTimeout.fromKey(null))
        assertEquals(AppLockTimeout.OneMinute, AppLockTimeout.fromKey("2min"))
        assertEquals(listOf(0L, 60_000L, 300_000L, 900_000L), AppLockTimeout.entries.map { it.millis })
    }
}

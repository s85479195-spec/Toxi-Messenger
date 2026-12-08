// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import android.os.Build
import android.os.PowerManager
import androidx.core.content.getSystemService
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.FakeDatabaseStartup
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.AppLockTimeout
import im.toxi.app.lock.FakeDeviceAuthentication
import im.toxi.app.lock.LockAvailability
import im.toxi.app.lock.MemoryAppLockStore
import im.toxi.app.settings.NotificationContent
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.domain.tox.BootstrapNodeJsonParser
import im.toxi.domain.tox.ProfileProtection
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxAvEventListener
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.ToxWrapper
import java.security.GeneralSecurityException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode

private const val NEW_NOSPAM = 0x1234ABCD

/**
 * The view model of the settings over the real settings, the real [im.toxi.domain.tox.Tox] (on toxcore
 * for the build machine where a test needs it running) and a save manager that records what is written.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsViewModelTest {
    private lateinit var graph: TestGraph
    private val jobs = mutableListOf<Job>()
    private val lockStore = MemoryAppLockStore()
    private val appLock = AppLock(lockStore) { 0L }
    private val device = FakeDeviceAuthentication()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
    }

    @AfterTest
    fun tearDown() {
        graph.close(*jobs.toTypedArray())
    }

    private fun viewModel() = graph.run {
        SettingsViewModel(
            context,
            context.contentResolver,
            settings,
            toxStarter,
            tox,
            BootstrapNodeJsonParser(),
            nodeRegistry,
            FakeDatabaseStartup(),
            wakeUpSwitch,
            wakeUpStore,
            appLock,
            device,
            notificationHelper,
        )
    }.also { jobs += it.viewModelScope.coroutineContext.job }

    @Test
    fun `the app lock is read with whether the device has a screen lock, and changed through the lock`() {
        device.availability = LockAvailability.NoScreenLock
        val vm = viewModel()
        assertEquals(
            AppLockSettings(
                enabled = false,
                timeout = AppLockTimeout.OneMinute,
                availability = LockAvailability.NoScreenLock,
                blocksScreenshots = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU,
            ),
            vm.state.appLock,
        )

        // A screen lock was set in Android's settings; the screen reads it again when the user comes back.
        device.availability = LockAvailability.Available
        assertEquals(LockAvailability.NoScreenLock, vm.state.appLock.availability)
        vm.refreshAppLock()
        assertEquals(LockAvailability.Available, vm.state.appLock.availability)

        vm.turnOnAppLock()
        assertTrue(vm.state.appLock.enabled)
        assertTrue(appLock.state.value.enabled)
        assertFalse(appLock.locked)
        assertTrue(lockStore.appLockEnabled)

        vm.setAppLockTimeout(AppLockTimeout.FifteenMinutes)
        assertEquals(AppLockTimeout.FifteenMinutes, vm.state.appLock.timeout)
        assertEquals(AppLockTimeout.FifteenMinutes, lockStore.appLockTimeout)

        vm.turnOffAppLock()
        assertFalse(vm.state.appLock.enabled)
        assertFalse(lockStore.appLockEnabled)
    }

    @Test
    fun `whether battery optimisation applies is read at the start and again when asked`() {
        val power = shadowOf(checkNotNull(graph.context.getSystemService<PowerManager>()))
        val app = graph.context.packageName
        power.setIgnoringBatteryOptimizations(app, false)
        val vm = viewModel()
        assertEquals(BatteryOptimization.On, vm.state.batteryOptimization)

        // The user turned it off in Android's settings and came back.
        power.setIgnoringBatteryOptimizations(app, true)
        assertEquals(BatteryOptimization.On, vm.state.batteryOptimization)
        vm.refreshBatteryOptimization()
        assertEquals(BatteryOptimization.Off, vm.state.batteryOptimization)

        power.setIgnoringBatteryOptimizations(app, false)
        vm.refreshBatteryOptimization()
        assertEquals(BatteryOptimization.On, vm.state.batteryOptimization)
    }

    @Test
    fun `the state carries the protection of the database that is open`() {
        fun protectionWith(protection: DatabaseProtection) = graph.run {
            SettingsViewModel(
                context,
                context.contentResolver,
                settings,
                toxStarter,
                tox,
                BootstrapNodeJsonParser(),
                nodeRegistry,
                FakeDatabaseStartup(DatabaseStatus.Ready("name", null, protection)),
                wakeUpSwitch,
                wakeUpStore,
                AppLock(MemoryAppLockStore()) { 0L },
                FakeDeviceAuthentication(),
                notificationHelper,
            ).state.databaseProtection
        }
        for (protection in DatabaseProtection.entries) assertEquals(protection, protectionWith(protection))
    }

    /** The NoSpam in a profile as it was written. */
    private fun nospamIn(saveData: ByteArray): Int {
        val options = SaveOptions(saveData, udpEnabled = false, ProxyType.None, "", 0, ipv6Enabled = false)
        val wrapper = ToxWrapper(ToxEventListener(), ToxAvEventListener(), options)
        return try {
            wrapper.getNospam()
        } finally {
            wrapper.stop()
        }
    }

    private fun countSaved(vm: SettingsViewModel): AtomicInteger {
        val count = AtomicInteger()
        jobs += CoroutineScope(Dispatchers.Unconfined).launch { vm.nospamSaved.collect { count.incrementAndGet() } }
        return count
    }

    @Test
    fun `a change updates its own value without reading the other settings again`() {
        val vm = viewModel()
        assertTrue(vm.state.confirmQuitting)

        // Changed behind the view model: only a full read of the settings would bring it into the state.
        graph.settings.confirmQuitting = false
        vm.setAutoAwaySeconds(42)
        vm.setProxyAddress("localhost")
        vm.setConfirmCalling(false)

        assertEquals(42, vm.state.autoAwaySeconds)
        assertEquals("localhost", vm.state.proxyAddress)
        assertFalse(vm.state.confirmCalling)
        assertTrue(vm.state.confirmQuitting, "the settings were read again")
        assertEquals(42, graph.settings.autoAwaySeconds)
        assertEquals("localhost", graph.settings.proxyAddress)
        assertFalse(graph.settings.confirmCalling)
    }

    @Test
    fun `every switch and choice reaches the settings and the state`() {
        val vm = viewModel()

        vm.setTheme(1)
        vm.setAutoAwayEnabled(true)
        vm.setRunAtStartup(true)
        vm.setConfirmQuitting(false)
        vm.setDisableScreenshots(true)
        vm.setUdpEnabled(true)
        assertEquals(NotificationContent.NameAndMessage, vm.state.notificationContent)
        vm.setNotificationContent(NotificationContent.NameOnly)

        assertEquals(1, vm.state.theme)
        assertEquals(NotificationContent.NameOnly, vm.state.notificationContent)
        assertEquals(NotificationContent.NameOnly, graph.settings.notificationContent)
        assertTrue(vm.state.autoAwayEnabled && graph.settings.autoAwayEnabled)
        assertTrue(vm.state.runAtStartup && graph.settings.runAtStartup)
        assertFalse(vm.state.confirmQuitting || graph.settings.confirmQuitting)
        assertTrue(vm.state.disableScreenshots && graph.settings.disableScreenshots)
        assertTrue(vm.state.udpEnabled && graph.settings.udpEnabled)
        assertEquals(vm.state, viewModel().state.copy(proxyStatus = vm.state.proxyStatus))
    }

    @Test
    fun `the metadata settings have their defaults and are stored`() {
        val vm = viewModel()
        assertTrue(vm.state.removeMetadata && graph.settings.removeMetadata)
        assertFalse(vm.state.anonymiseFileNames || graph.settings.anonymiseFileNames)
        assertTrue(vm.state.sendTyping && graph.settings.sendTypingNotifications)

        vm.setRemoveMetadata(false)
        vm.setAnonymiseFileNames(true)
        vm.setSendTyping(false)

        assertFalse(vm.state.removeMetadata || graph.settings.removeMetadata)
        assertTrue(vm.state.anonymiseFileNames && graph.settings.anonymiseFileNames)
        assertFalse(vm.state.sendTyping || graph.settings.sendTypingNotifications)
        assertEquals(vm.state, viewModel().state.copy(proxyStatus = vm.state.proxyStatus))
    }

    @Test
    fun `a proxy turns UDP off, when it is chosen and when the screen opens`() {
        graph.settings.udpEnabled = true
        val vm = viewModel()
        assertTrue(vm.state.udpEnabled)

        vm.setProxyType(ProxyType.SOCKS5)
        assertEquals(ProxyType.SOCKS5, vm.state.proxyType)
        assertFalse(vm.state.udpEnabled)
        assertFalse(graph.settings.udpEnabled)

        graph.settings.udpEnabled = true
        assertFalse(viewModel().state.udpEnabled)
        assertFalse(graph.settings.udpEnabled)
    }

    @Test
    fun `leaving without a change to the network closes the screen at once`() {
        val vm = viewModel()
        vm.setConfirmCalling(false)

        vm.commit()

        assertEquals(true, vm.committed.value)
        assertFalse(vm.state.applying)
    }

    @Test
    fun `without Tox the NoSpam is not offered`() {
        assertNull(viewModel().state.nospam)
    }

    @Test
    fun `saved is only said once the profile with the new NoSpam is written`() {
        graph.startTox()
        val vm = viewModel()
        val saved = countSaved(vm)
        val old = graph.tox.nospam
        assertEquals(old, vm.state.nospam)
        assertNotEquals(NEW_NOSPAM, old)
        val savesBefore = graph.saveManager.saves.size

        vm.setNospam(NEW_NOSPAM)

        awaitUntil("saved to be said") { saved.get() > 0 }
        assertTrue(graph.saveManager.saves.size > savesBefore, "nothing was written before Saved was said")
        assertEquals(NEW_NOSPAM, nospamIn(graph.savedProfile()))
        assertEquals(NEW_NOSPAM, vm.state.nospam)
        assertEquals(1, saved.get())
    }

    private fun passwordResults(vm: SettingsViewModel): MutableList<Tox.PasswordChange> {
        val results = CopyOnWriteArrayList<Tox.PasswordChange>()
        jobs += CoroutineScope(Dispatchers.Unconfined).launch { vm.passwordChanged.collect { results += it } }
        return results
    }

    @Test
    fun `a password change is said once it is written, and without a password the device protects the profile`() {
        graph.startTox()
        awaitUntil("the first write") { graph.tox.protection.value == ProfileProtection.Device }
        val vm = viewModel()
        assertEquals(ProfileProtection.Device, vm.state.profileProtection)
        assertFalse(vm.state.hasPassword)
        val results = passwordResults(vm)

        assertTrue(vm.setPassword("secret"))
        awaitUntil("the password to be written") { results.size == 1 }
        assertEquals(Tox.PasswordChange.Done, results[0])
        assertTrue(vm.state.hasPassword)
        assertEquals(ProfileProtection.Password, vm.state.profileProtection)
        assertTrue(vm.isCurrentPassword("secret"))

        assertTrue(vm.setPassword(""))
        awaitUntil("the password to be removed") { results.size == 2 }
        assertEquals(Tox.PasswordChange.Done, results[1])
        assertFalse(vm.state.hasPassword)
        assertEquals(ProfileProtection.Device, vm.state.profileProtection)
    }

    @Test
    fun `a password that cannot be removed stays, and the outcome says why`() {
        graph.startTox()
        val vm = viewModel()
        val results = passwordResults(vm)
        assertTrue(vm.setPassword("secret"))
        awaitUntil("the password to be written") { results.size == 1 }
        graph.keystore.failure = GeneralSecurityException("simulated")

        assertTrue(vm.setPassword(""))
        awaitUntil("the answer") { results.size == 2 }
        assertEquals(Tox.PasswordChange.DeviceProtectionFailed, results[1])
        assertTrue(vm.state.hasPassword)
        assertEquals(ProfileProtection.Password, vm.state.profileProtection)
        assertTrue(vm.isCurrentPassword("secret"))
    }

    @Test
    fun `without Tox no password can be set`() {
        assertFalse(viewModel().setPassword("secret"))
    }

    @Test
    fun `while Tox restarts nothing is changed in it and the screen closes when it is back`() {
        graph.startTox()
        val vm = viewModel()
        val saved = countSaved(vm)
        val nospam = graph.tox.nospam

        vm.setUdpEnabled(true)
        vm.commit()
        assertTrue(vm.state.applying)
        assertEquals(false, vm.committed.value)

        // Nothing stops Tox in this test until further down, so this is the time of the restart.
        vm.setNospam(NEW_NOSPAM)
        assertFalse(vm.setPassword("secret"))
        vm.setConfirmCalling(false)
        vm.commit()
        awaitUntil("the switch to be stored") { !graph.settings.confirmCalling }

        assertEquals(nospam, graph.tox.nospam)
        assertNull(graph.tox.password)
        assertEquals(nospam, vm.state.nospam, "the NoSpam row must not turn into the error of a failed start")
        assertFalse(vm.state.hasPassword)
        assertTrue(vm.state.applying)
        assertEquals(false, vm.committed.value)
        assertEquals(0, saved.get())

        // What the service does when it is stopped.
        runBlocking { graph.tox.stop().join() }
        awaitUntil("the screen to be closed") { vm.committed.value == true }
        assertEquals(emptyList(), graph.failures.toList())
    }
}

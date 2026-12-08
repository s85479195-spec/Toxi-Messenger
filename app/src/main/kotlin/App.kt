// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.db.EncryptedDatabaseStartup
import im.toxi.app.di.AppComponent
import im.toxi.app.di.DaggerAppComponent
import im.toxi.app.lock.AppLock
import im.toxi.app.lock.BiometricDeviceAuthentication
import im.toxi.app.lock.DeviceAuthentication
import im.toxi.app.settings.Settings
import im.toxi.app.wake.PushEvents
import im.toxi.app.wake.WakeKeeper
import im.toxi.app.wake.WakeUpStore

open class App : Application() {
    /**
     * Asked before [component] is touched: the component opens the database, and whether and how it
     * can be opened is decided here.
     */
    val databaseStartup: DatabaseStartup
        get() = databaseStartupOverride ?: realDatabaseStartup

    private val realDatabaseStartup by lazy { EncryptedDatabaseStartup(this) }

    @VisibleForTesting
    internal var databaseStartupOverride: DatabaseStartup? = null

    val component: AppComponent by lazy {
        componentOverride ?: DaggerAppComponent.factory().create(applicationContext)
    }

    @VisibleForTesting
    internal var componentOverride: AppComponent? = null

    /**
     * Whether Toxi's screens may be shown (the app lock in Privacy & security). One per process, so that a new
     * process starts locked; needs no database, unlike [component].
     */
    val appLock: AppLock by lazy { appLockOverride ?: AppLock(Settings(this)) { SystemClock.elapsedRealtime() } }

    @VisibleForTesting
    internal var appLockOverride: AppLock? = null

    /** Android's prompt for the screen lock or biometrics. */
    val deviceAuthentication: DeviceAuthentication
        get() = deviceAuthenticationOverride ?: realDeviceAuthentication

    private val realDeviceAuthentication by lazy { BiometricDeviceAuthentication(this) }

    @VisibleForTesting
    internal var deviceAuthenticationOverride: DeviceAuthentication? = null

    /** How long Toxi stays online in wake-up mode; needs no database, unlike [component]. */
    val wakeKeeper: WakeKeeper by lazy { WakeKeeper(this, WakeUpStore(this)) }

    /**
     * What the distributor app's events do (wake-up via UnifiedPush). They can come before the database is open:
     * the sharer is only asked for while the database is ready and Tox runs.
     */
    val pushEvents: PushEvents by lazy {
        PushEvents(WakeUpStore(this), wakeKeeper) {
            if (databaseStartup.decided is DatabaseStatus.Ready && component.tox().started) {
                component.pushAddressSharer()
            } else {
                null
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Before the first activity is created, so it does not start in the
        // wrong mode and get recreated (Settings.theme applies later changes).
        AppCompatDelegate.setDefaultNightMode(Settings(this).theme)
        // Loading the key and checking it against the database starts now, on a thread of its own, so
        // that whoever needs the database first (activity, service, receiver) waits as little as possible.
        databaseStartup.warmUp()
        // Whether the app is on the screen, for wake-up via UnifiedPush (Toxi then stays online while it is).
        registerActivityLifecycleCallbacks(
            object : ActivityLifecycleCallbacks {
                override fun onActivityStarted(activity: Activity) = wakeKeeper.activityStarted()
                override fun onActivityStopped(activity: Activity) = wakeKeeper.activityStopped()
                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityResumed(activity: Activity) = Unit
                override fun onActivityPaused(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }
}

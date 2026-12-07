// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.EncryptedDatabaseStartup
import im.toxi.app.di.AppComponent
import im.toxi.app.di.DaggerAppComponent
import im.toxi.app.settings.Settings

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

    override fun onCreate() {
        super.onCreate()
        // Before the first activity is created, so it does not start in the
        // wrong mode and get recreated (Settings.theme applies later changes).
        AppCompatDelegate.setDefaultNightMode(Settings(this).theme)
        // Loading the key and checking it against the database starts now, on a thread of its own, so
        // that whoever needs the database first (activity, service, receiver) waits as little as possible.
        databaseStartup.warmUp()
    }
}

// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.app.Application
import androidx.annotation.VisibleForTesting
import androidx.appcompat.app.AppCompatDelegate
import im.toxi.app.di.AppComponent
import im.toxi.app.di.DaggerAppComponent
import im.toxi.app.settings.Settings

class App : Application() {
    val component: AppComponent by lazy {
        componentOverride ?: DaggerAppComponent.factory().create(applicationContext)
    }

    @VisibleForTesting
    var componentOverride: AppComponent? = null

    override fun onCreate() {
        super.onCreate()
        // Before the first activity is created, so it does not start in the
        // wrong mode and get recreated (Settings.theme applies later changes).
        AppCompatDelegate.setDefaultNightMode(Settings(this).theme)
    }
}

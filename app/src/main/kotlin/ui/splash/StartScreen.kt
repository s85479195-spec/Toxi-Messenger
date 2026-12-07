// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.splash

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.StyleRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.edit
import androidx.core.content.res.ResourcesCompat
import im.toxi.app.R
import im.toxi.app.ui.database.DatabaseStartupState
import im.toxi.app.ui.database.OPENING_NOTICE_DELAY_MS

/** Holds nothing of the user's: the name of the start screen theme last handed to the system. */
private const val PREFERENCES = "start_screen"
private const val KEY_THEME = "theme"

/**
 * Whether the start screen (the system's splash screen, values/splash.xml) stays in front of
 * MainActivity, which asks before each frame it would draw.
 *
 * It stays only while the app's own start decision is pending: how the database can be opened is
 * still being decided on its thread (db.DatabaseStartup) and the activity has nothing to show but an
 * empty background ([gate] is [DatabaseStartupState.Working]). It goes as soon as
 * - the decision is there: the app, or the screen that says why the database cannot be opened;
 * - an old database is converted, which the activity explains on a screen of its own;
 * - deciding has taken [OPENING_NOTICE_DELAY_MS] ([sinceShownMs] since the activity put up that
 *   background), when the activity says that it is opening the database.
 *
 * Nothing keeps it for a set time or for show. A [gate] of null means that the database was ready
 * when the activity started: nothing is pending.
 */
internal fun keepStartScreen(gate: DatabaseStartupState?, sinceShownMs: Long): Boolean =
    gate is DatabaseStartupState.Working && !gate.migrating && sinceShownMs < OPENING_NOTICE_DELAY_MS

/**
 * The start screen theme for the app's light/dark setting [nightMode] (an [AppCompatDelegate] mode,
 * see settings.Settings.theme), or [ResourcesCompat.ID_NULL] for the one of the manifest, which is dark.
 */
@StyleRes
internal fun startScreenTheme(nightMode: Int): Int = when (nightMode) {
    AppCompatDelegate.MODE_NIGHT_NO -> R.style.Theme_Toxi_Starting_Light
    AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM -> R.style.Theme_Toxi_Starting_DayNight
    // Dark, the setting as installed, and any mode the settings do not offer.
    else -> ResourcesCompat.ID_NULL
}

/**
 * Hands the start screen for the app's light/dark setting to the system, which keeps it and draws it
 * from the next start on (Android 13+, `SplashScreen.setSplashScreenTheme`). The system draws the start
 * screen before any code of the app runs and has no other way of knowing the setting.
 *
 * The system keeps the theme's name until it is replaced, so it is only handed over when it differs
 * from the one handed over last, which [preferences] remember.
 */
internal class StartScreenTheme(
    private val preferences: SharedPreferences,
    /** The name the system keeps for a theme id (`Resources.getResourceName`). */
    private val nameOf: (Int) -> String,
    private val handOver: (Int) -> Unit,
) {
    fun update(nightMode: Int) {
        val theme = startScreenTheme(nightMode)
        val name = if (theme == ResourcesCompat.ID_NULL) "" else nameOf(theme)
        // Not known after the app's data was cleared: handed over once more, which does no harm.
        if (preferences.getString(KEY_THEME, null) == name) return
        handOver(theme)
        preferences.edit { putString(KEY_THEME, name) }
    }
}

/** [StartScreenTheme] for this activity and the night mode the app is in. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun Activity.updateStartScreenTheme() {
    StartScreenTheme(
        getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE),
        resources::getResourceName,
        splashScreen::setSplashScreenTheme,
    ).update(AppCompatDelegate.getDefaultNightMode())
}

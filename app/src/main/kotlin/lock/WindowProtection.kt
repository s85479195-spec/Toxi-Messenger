// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import android.app.Activity
import android.os.Build
import android.view.WindowManager

/** What the activity's window allows. */
data class WindowProtection(
    /** FLAG_SECURE: no screenshots, no screen recording, and a blank picture in the list of recent apps. */
    val secure: Boolean,
    /** Whether Android may keep a picture of Toxi for the list of recent apps (Android 13 and later). */
    val recentsScreenshot: Boolean,
)

/**
 * Android takes the picture for the list of recent apps when Toxi leaves the screen, which is while it is still
 * unlocked. So with the app lock on, no picture may be taken at all: Android 13 and later can be told exactly
 * that; on older versions only FLAG_SECURE does it, which also blocks screenshots of Toxi.
 */
fun windowProtection(sdk: Int, blockScreenshots: Boolean, appLock: Boolean): WindowProtection =
    if (sdk >= Build.VERSION_CODES.TIRAMISU) {
        WindowProtection(secure = blockScreenshots, recentsScreenshot = !appLock)
    } else {
        WindowProtection(secure = blockScreenshots || appLock, recentsScreenshot = !appLock)
    }

/** Whether the app lock blocks screenshots on this Android version as a side effect (see [windowProtection]). */
fun appLockBlocksScreenshots(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk < Build.VERSION_CODES.TIRAMISU

fun Activity.applyWindowProtection(blockScreenshots: Boolean, appLock: Boolean) {
    val protection = windowProtection(Build.VERSION.SDK_INT, blockScreenshots, appLock)
    if (protection.secure) {
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
    } else {
        window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(protection.recentsScreenshot)
}

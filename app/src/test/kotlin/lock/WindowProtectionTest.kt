// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.lock

import android.app.Activity
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class WindowProtectionTest {
    @Test
    fun `with the app lock on, no picture for the recent apps is ever allowed`() {
        for (sdk in 24..36) {
            for (screenshots in listOf(false, true)) {
                val on = windowProtection(sdk, blockScreenshots = screenshots, appLock = true)
                // Android 13 and later take no picture; before, only FLAG_SECURE prevents it.
                assertFalse(on.recentsScreenshot, "$sdk")
                assertEquals(screenshots || sdk < 33, on.secure, "$sdk, screenshots blocked: $screenshots")
                assertEquals(sdk < 33, appLockBlocksScreenshots(sdk))

                // Without the app lock, as before: only the screenshot setting counts.
                val off = windowProtection(sdk, blockScreenshots = screenshots, appLock = false)
                assertEquals(WindowProtection(secure = screenshots, recentsScreenshot = true), off, "$sdk")
            }
        }
    }

    @Test
    @Config(sdk = [30, 36])
    fun `the window follows`() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        fun secure() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

        activity.applyWindowProtection(blockScreenshots = false, appLock = true)
        assertEquals(appLockBlocksScreenshots(), secure())
        activity.applyWindowProtection(blockScreenshots = true, appLock = true)
        assertTrue(secure())
        activity.applyWindowProtection(blockScreenshots = false, appLock = false)
        assertFalse(secure())
    }
}

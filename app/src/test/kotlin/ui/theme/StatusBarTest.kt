// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import android.content.Context
import android.view.ContextThemeWrapper
import androidx.core.content.res.use
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.R
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The status bar is transparent over the app's background, so its icons follow the light/dark mode. */
@RunWith(AndroidJUnit4::class)
class StatusBarTest {
    private fun lightStatusBar(): Boolean {
        val app = ApplicationProvider.getApplicationContext<Context>()
        return ContextThemeWrapper(app, R.style.AppTheme)
            .obtainStyledAttributes(intArrayOf(android.R.attr.windowLightStatusBar))
            .use { it.getBoolean(0, false) }
    }

    @Test
    fun `by day the status bar has dark icons`() {
        assertEquals(true, lightStatusBar())
    }

    @Test
    @Config(qualifiers = "+night")
    fun `at night the status bar has light icons`() {
        assertEquals(false, lightStatusBar())
    }
}

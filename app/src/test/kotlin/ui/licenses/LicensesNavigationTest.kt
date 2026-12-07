// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import android.content.Context
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.MainActivity
import im.toxi.app.R
import im.toxi.app.ui.saveScreenshot
import kotlin.coroutines.CoroutineContext
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The licences screen in the real MainActivity, over the licence data the
 * build put into the assets: reached from the settings, left with back,
 * and kept when the activity is recreated (as on a rotation).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
class LicensesNavigationTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    @Test
    fun `from the settings to a licence text, through a rotation, and back`() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            idle()
            scenario.onActivity { nav(it).navigate(R.id.settingsFragment) }
            idle()

            rule.onNodeWithText("Open-source licenses").performScrollTo().performClick()
            await { rule.onNodeWithText("Tox and native libraries").assertExists() }
            scenario.onActivity { assertEquals(R.id.licensesFragment, nav(it).currentDestination?.id) }
            rule.onNodeWithText("Toxi is a modified version of aTox", substring = true).assertIsDisplayed()
            scenario.onActivity { saveScreenshot(it.window.decorView, "licenses-real-dark") }

            // The fonts and the icons are there, each with its own notice.
            rule.onNodeWithText("Lucide (icons)").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Space Grotesk (font)").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Inter (font)").performScrollTo().performClick()
            await { rule.onNodeWithText("Inter-OFL.txt").assertExists() }
            rule.onNodeWithText("License: OFL-1.1").assertIsDisplayed()
            rule.onNodeWithTag(LICENSE_TEXT_TAG)
                .performScrollToNode(hasText("SIL OPEN FONT LICENSE Version 1.1", substring = true))
            scenario.onActivity { saveScreenshot(it.window.decorView, "licenses-real-inter-dark") }

            scenario.recreate()
            idle()
            await { rule.onNodeWithText("SIL OPEN FONT LICENSE Version 1.1", substring = true).assertExists() }
            rule.onNodeWithText("SIL OPEN FONT LICENSE Version 1.1", substring = true).assertIsDisplayed()
            scenario.onActivity { assertEquals(R.id.licensesFragment, nav(it).currentDestination?.id) }

            // Back: to the list, to the settings.
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            idle()
            rule.onNodeWithText("Inter-OFL.txt").assertDoesNotExist()
            rule.onNodeWithText("Inter (font)").assertIsDisplayed()
            scenario.onActivity { assertEquals(R.id.licensesFragment, nav(it).currentDestination?.id) }
            rule.onNodeWithContentDescription("Back").performClick()
            idle()
            scenario.onActivity { assertEquals(R.id.settingsFragment, nav(it).currentDestination?.id) }
            rule.onNodeWithText("Settings").assertIsDisplayed()
        }
    }

    @Test
    fun `the view model reads the list and the texts on the dispatcher it is given, not on the caller's thread`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val io = QueueDispatcher()
        val vm = LicensesViewModel(LicenseAssets(context.assets), io)
        idle()
        // Nothing was read on the main thread.
        assertTrue(vm.state.loading)

        io.runAll()
        idle()
        assertFalse(vm.state.loading)
        assertFalse(vm.state.failed)
        assertTrue(vm.state.components.any { it.id == "lucide" })

        vm.load("lucide")
        vm.load(OWN_LICENSE_ID)
        vm.load("no-such-component")
        idle()
        assertEquals(emptySet(), vm.state.texts.keys)
        io.runAll()
        idle()
        assertEquals(setOf("lucide", OWN_LICENSE_ID), vm.state.texts.keys)
        assertEquals(listOf("LICENSE"), vm.state.texts.getValue("lucide").map { it.title })
        assertFalse(vm.state.failed)
    }

    @Test
    fun `the view model the app injects reads the same list`() {
        val vm = LicensesViewModel(ApplicationProvider.getApplicationContext<Context>())
        await { assertFalse(vm.state.loading) }
        assertTrue(vm.state.components.any { it.id == "c-toxcore" })
    }

    /** Holds what is dispatched to it until the test runs it. */
    private class QueueDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            queue += block
        }

        fun runAll() {
            while (queue.isNotEmpty()) queue.removeFirst().run()
        }
    }

    /** Lets the main thread and the IO dispatcher finish, then checks; retried for a few seconds. */
    private fun await(check: () -> Unit) {
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            idle()
            try {
                rule.waitForIdle()
                check()
                return
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() > deadline) throw e
                Thread.sleep(20)
            }
        }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun nav(activity: AppCompatActivity): NavController =
        (activity.supportFragmentManager.findFragmentById(R.id.nav_host_fragment) as NavHostFragment).navController
}

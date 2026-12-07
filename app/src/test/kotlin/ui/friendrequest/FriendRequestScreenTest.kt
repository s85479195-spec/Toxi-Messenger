// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.friendrequest

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.FriendRequest
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val KEY = "F00DBABEF6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A34"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class FriendRequestScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val request = FriendRequest(KEY, "Hi, it is Margaret from the conference. Add me!")

    @Test
    fun `the request shows who it is from and what it says`() {
        var backs = 0
        rule.setContent { ToxiTheme { FriendRequestScreen(request, {}, {}, onBack = { backs++ }) } }

        rule.onNodeWithText(KEY).assertIsDisplayed()
        rule.onNodeWithText(request.message).assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, backs)
    }

    @Test
    fun `accept and reject pass the request on`() {
        val accepted = mutableListOf<FriendRequest>()
        val rejected = mutableListOf<FriendRequest>()
        rule.setContent { ToxiTheme { FriendRequestScreen(request, accepted::add, rejected::add, {}) } }

        rule.onNodeWithText("Accept").performClick()
        rule.onNodeWithText("Reject").performClick()
        assertEquals(listOf(request), accepted)
        assertEquals(listOf(request), rejected)
    }

    @Test
    fun `the answers wait until the request is loaded`() {
        val accepted = mutableListOf<FriendRequest>()
        var loaded by mutableStateOf<FriendRequest?>(null)
        rule.setContent { ToxiTheme { FriendRequestScreen(loaded, accepted::add, {}, {}) } }

        rule.onNodeWithText("Accept").assertIsNotEnabled()
        rule.onNodeWithText("Reject").assertIsNotEnabled()

        loaded = request
        rule.onNodeWithText("Accept").assertIsEnabled().performClick()
        assertEquals(listOf(request), accepted)
    }

    @Test
    fun `renders by day`() = render("friend-request-light")

    @Test
    @Config(qualifiers = "+night")
    fun `renders at night`() = render("friend-request-dark")

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `stays usable on a small screen with the largest font`() {
        rule.setContent { ToxiTheme { FriendRequestScreen(request, {}, {}, {}) } }
        rule.onNodeWithText("Accept").assertExists()
        saveScreenshot(rule.activity.window.decorView, "friend-request-dark-small-large-font")
    }

    private fun render(name: String) {
        rule.setContent { ToxiTheme { FriendRequestScreen(request, {}, {}, {}) } }
        rule.waitForIdle()
        saveScreenshot(rule.activity.window.decorView, name)
    }
}

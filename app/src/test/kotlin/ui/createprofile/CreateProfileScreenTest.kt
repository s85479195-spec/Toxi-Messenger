// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.createprofile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class CreateProfileScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val password = SemanticsMatcher.keyIsDefined(SemanticsProperties.Password)

    @Test
    fun `create passes the trimmed name`() {
        val created = mutableListOf<String>()
        show(CreateProfileState(), onCreate = created::add)

        rule.onNodeWithText("Name").performTextInput("  Ada Lovelace ")
        rule.onNodeWithText("Create").performClick()

        assertEquals(listOf("Ada Lovelace"), created)
    }

    @Test
    fun `the name cannot grow past the limit of the Tox protocol`() {
        val created = mutableListOf<String>()
        show(CreateProfileState(), onCreate = created::add)

        // 100 two-byte characters are 200 bytes; Tox allows 128, which is 64 of them.
        rule.onNodeWithText("Name").performTextInput("é".repeat(100))
        rule.onNodeWithText("Create").performClick()

        assertEquals(listOf("é".repeat(64)), created)
    }

    @Test
    fun `while creating the form is locked`() {
        val created = mutableListOf<String>()
        show(CreateProfileState(creating = true), onCreate = created::add)

        rule.onNodeWithText("Create").assertIsNotEnabled()
        rule.onNodeWithText("Import").assertIsNotEnabled()
        rule.onNodeWithText("Name").assertIsNotEnabled()
        assertEquals(emptyList(), created)
    }

    @Test
    fun `import opens the picker and a failure is shown on the screen`() {
        var imports = 0
        var state by mutableStateOf(CreateProfileState())
        rule.setContent { ToxiTheme { CreateProfileScreen(state, {}, { imports++ }, {}, {}) } }

        rule.onNodeWithText("Import").performClick()
        assertEquals(1, imports)

        state = CreateProfileState(importError = "BadFormat")
        rule.onNodeWithText("Import failed: BadFormat").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `an encrypted import asks for the password and reports a wrong one`() {
        val tried = mutableListOf<String>()
        var dismissed = 0
        var state by mutableStateOf(CreateProfileState(askPassword = true))
        rule.setContent {
            ToxiTheme { CreateProfileScreen(state, {}, {}, onUnlock = tried::add, onDismissUnlock = { dismissed++ }) }
        }

        rule.onNodeWithText("Unlock profile").assertIsDisplayed()
        // Nothing to try yet.
        rule.onNodeWithText("OK").assertIsNotEnabled()
        rule.onNode(password).performTextInput("hunter2")
        rule.onNodeWithText("OK").assertIsEnabled().performClick()
        assertEquals(listOf("hunter2"), tried)

        state = state.copy(wrongPassword = true)
        rule.onNodeWithText("Incorrect password").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "first-run-unlock-dark")

        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `first run in the dark theme`() = render("first-run-dark")

    @Test
    fun `first run in the light theme`() = render("first-run-light")

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `first run on a small screen with the largest font stays usable`() {
        show(CreateProfileState())
        // The form scrolls instead of clipping: both actions can still be reached.
        rule.onNodeWithText("Create").assertExists()
        rule.onNodeWithText("Import").assertExists()
        saveScreenshot(rule.activity.window.decorView, "first-run-dark-small-large-font")
    }

    private fun render(name: String) {
        show(CreateProfileState())
        rule.onNodeWithText("Create a Tox profile").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    private fun show(state: CreateProfileState, onCreate: (String) -> Unit = {}) {
        rule.setContent { ToxiTheme { CreateProfileScreen(state, onCreate, {}, {}, {}) } }
        rule.waitForIdle()
    }
}

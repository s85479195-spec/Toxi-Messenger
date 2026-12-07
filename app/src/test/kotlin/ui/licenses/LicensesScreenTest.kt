// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class LicensesScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every call the screen makes, in order. */
    private val calls = mutableListOf<String>()

    private val opus = LicenseComponent(
        id = "opus",
        name = "Opus audio codec",
        version = "1.6.1",
        license = "BSD-3-Clause",
        copyright = listOf("2001-2023 Xiph.Org, Skype Limited", "2010 Somebody Else"),
        url = "https://github.com/xiph/opus",
        part = ComponentPart.Native,
        texts = listOf("third_party/notices/opus-COPYING.txt"),
        note = "Built from the pinned tag.",
    )
    private val inter = LicenseComponent(
        id = "font-inter",
        name = "Inter (font)",
        version = "4.001",
        license = "OFL-1.1",
        copyright = listOf("2016 The Inter Project Authors"),
        url = "https://github.com/rsms/inter",
        part = ComponentPart.Asset,
        texts = listOf("third_party/fonts/Inter-OFL.txt"),
    )
    private val lifecycle = LicenseComponent(
        id = "androidx-lifecycle",
        name = "AndroidX Lifecycle",
        version = "2.11.1",
        license = "Apache-2.0",
        copyright = listOf("The Android Open Source Project"),
        url = "https://github.com/androidx/androidx",
        part = ComponentPart.Library,
        texts = listOf("LICENSES/Apache-2.0.txt"),
        artifacts = listOf("androidx.lifecycle:lifecycle-common:2.11.1", "androidx.lifecycle:lifecycle-runtime:2.11.1"),
    )
    private val opusText = LicenseText(
        "opus-COPYING.txt",
        listOf("Redistribution and use in source and binary forms are permitted.") +
            List(60) { "Paragraph $it of the license, long enough to fill a line of the screen and then some." },
    )
    private val loaded = LicensesState(loading = false, components = listOf(opus, inter, lifecycle))
    private val withTexts = loaded.copy(
        texts = mapOf(
            "opus" to listOf(opusText, LicenseText("PATENTS.txt", listOf("A patent grant."))),
            "androidx-lifecycle" to listOf(LicenseText("Apache-2.0.txt", listOf("Apache License, Version 2.0"))),
            OWN_LICENSE_ID to listOf(LicenseText("GPL-3.0-only.txt", listOf("GNU GENERAL PUBLIC LICENSE"))),
        ),
    )

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun `Toxi's own notice names the licence, the origin, the missing warranty and the right to the source`() {
        show(loaded)

        rule.onNodeWithText("Open-source licenses").assertIsDisplayed()
        rule.onNodeWithText("Toxi").assert(isHeading)
        rule.onNodeWithText(
            "under the terms of the GNU General Public License, version 3 only (GPL-3.0-only)",
            substring = true,
        )
            .assertIsDisplayed()
        rule.onNodeWithText(
            "Toxi is a modified version of aTox by Robin Lindén and the aTox contributors.",
            substring = true,
        )
            .assertIsDisplayed()
        rule.onNodeWithText("since 6 December 2026", substring = true).assertExists()
        rule.onNodeWithText(
            "There is no warranty for Toxi, to the extent permitted by applicable law.",
            substring = true,
        )
            .assertIsDisplayed()
        rule.onNodeWithText("The license entitles you to the complete source code of this version.", substring = true)
            .assertIsDisplayed()
        // This build names no address, so none is shown.
        rule.onNodeWithText("Source code of this version:").assertDoesNotExist()
    }

    @Test
    fun `the address of the source is shown when the build has one`() {
        show(loaded.copy(sourceUrl = "https://example.org/toxi"))
        rule.onNodeWithText("Source code of this version:").assertIsDisplayed()
        rule.onNodeWithText("https://example.org/toxi").assertIsDisplayed()
    }

    @Test
    fun `the components are listed in three groups with version and licence`() {
        show(loaded)

        for (heading in listOf("Tox and native libraries", "Fonts and icons", "Libraries")) {
            rule.onNodeWithText(heading).performScrollTo().assert(isHeading)
        }
        for ((name, detail) in listOf(
            "Opus audio codec" to "1.6.1 · BSD-3-Clause",
            "Inter (font)" to "4.001 · OFL-1.1",
            "AndroidX Lifecycle" to "2.11.1 · Apache-2.0",
        )) {
            rule.onNodeWithText(name).performScrollTo()
                .assertTextContains(detail)
                .assertHasClickAction()
                .assertHeightIsAtLeast(48.dp)
        }
        rule.onNodeWithText("GNU General Public License, version 3").assertHasClickAction().assertHeightIsAtLeast(48.dp)
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `opening a component asks for its texts and shows them with its facts`() {
        var state by mutableStateOf(loaded)
        show { state }

        rule.onNodeWithText("Opus audio codec").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(listOf("load=opus"), calls)
        // The name is the heading now; the list is gone.
        rule.onNodeWithText("Opus audio codec").assertIsDisplayed().assert(isHeading)
        rule.onNodeWithText("Inter (font)").assertDoesNotExist()
        rule.onNodeWithText("Version: 1.6.1").assertIsDisplayed()
        rule.onNodeWithText("License: BSD-3-Clause").assertIsDisplayed()
        rule.onNodeWithText("Copyright 2001-2023 Xiph.Org, Skype Limited").assertIsDisplayed()
        rule.onNodeWithText("Copyright 2010 Somebody Else").assertIsDisplayed()
        rule.onNodeWithText("https://github.com/xiph/opus").assertIsDisplayed()
        rule.onNodeWithText("Built from the pinned tag.").assertIsDisplayed()
        // Still being read.
        rule.onNodeWithContentDescription("Loading…").assertExists()
        rule.onNodeWithText("opus-COPYING.txt").assertDoesNotExist()

        state = withTexts
        rule.waitForIdle()
        rule.onNodeWithContentDescription("Loading…").assertDoesNotExist()
        rule.onNodeWithText("opus-COPYING.txt").assertIsDisplayed().assert(isHeading)
        rule.onNodeWithText("Redistribution and use in source and binary forms are permitted.").assertIsDisplayed()
        // The whole text can be reached, to the last file.
        rule.onNodeWithTag(
            LICENSE_TEXT_TAG,
        ).assert(hasScrollToNodeAction()).performScrollToNode(hasText("A patent grant."))
        rule.onNodeWithText("A patent grant.").assertIsDisplayed()
        rule.onNodeWithTag(LICENSE_TEXT_TAG).performScrollToNode(hasText("PATENTS.txt"))
        rule.onNodeWithText("PATENTS.txt").assert(isHeading)
        assertEquals(listOf("load=opus"), calls)
    }

    @Test
    fun `a library lists its Maven artifacts`() {
        show(withTexts)
        rule.onNodeWithText("AndroidX Lifecycle").performScrollTo().performClick()

        rule.onNodeWithText("Maven artifacts").assertIsDisplayed().assert(isHeading)
        rule.onNodeWithText("androidx.lifecycle:lifecycle-common:2.11.1").assertIsDisplayed()
        rule.onNodeWithText("androidx.lifecycle:lifecycle-runtime:2.11.1").assertIsDisplayed()
        rule.onNodeWithText("Apache License, Version 2.0").assertIsDisplayed()
    }

    @Test
    fun `Toxi's own licence opens like a component`() {
        show(withTexts)
        rule.onNodeWithText("GNU General Public License, version 3").performClick()
        rule.waitForIdle()

        assertEquals(listOf("load=$OWN_LICENSE_ID"), calls)
        rule.onNodeWithText("GNU General Public License, version 3").assertIsDisplayed().assert(isHeading)
        rule.onNodeWithText("The license entitles you", substring = true).assertDoesNotExist()
        rule.onNodeWithText("GPL-3.0-only.txt").assertIsDisplayed()
        rule.onNodeWithText("GNU GENERAL PUBLIC LICENSE").assertIsDisplayed()
        rule.onNodeWithText("Version:", substring = true).assertDoesNotExist()
    }

    @Test
    fun `back closes the open component first and then the screen`() {
        show(withTexts)
        rule.onNodeWithText("Inter (font)").performScrollTo().performClick()
        rule.waitForIdle()
        calls.clear()

        // The arrow in the top bar.
        rule.onNodeWithText("Version: 4.001").assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Version: 4.001").assertDoesNotExist()
        rule.onNodeWithText("Opus audio codec").assertExists()
        rule.onNodeWithText("Inter (font)").assertIsDisplayed()
        assertEquals(emptyList(), calls)

        // The system's back.
        rule.onNodeWithText("Inter (font)").performClick()
        rule.onNodeWithText("Version: 4.001").assertIsDisplayed()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithText("Version: 4.001").assertDoesNotExist()
        rule.onNodeWithText("Opus audio codec").assertExists()
        assertEquals(listOf("load=font-inter"), calls)

        calls.clear()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), calls)
    }

    @Test
    fun `the open component survives the screen being recreated`() {
        val tester = StateRestorationTester(rule)
        tester.setContent { ToxiTheme { LicensesScreen(withTexts, { calls += "back" }, { calls += "load=$it" }) } }
        rule.onNodeWithText("Opus audio codec").performScrollTo().performClick()
        rule.onNodeWithTag(LICENSE_TEXT_TAG).performScrollToNode(hasText("Paragraph 40", substring = true))
        rule.waitForIdle()
        calls.clear()

        tester.emulateSavedInstanceStateRestore()

        rule.onNodeWithText("Version: 1.6.1").assertDoesNotExist()
        rule.onNodeWithText("Paragraph 40", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Inter (font)").assertDoesNotExist()
        // The restored screen asks for the texts again; they may be gone with the process.
        assertEquals(listOf("load=opus"), calls)
    }

    @Test
    fun `a restored component that the list no longer has falls back to the list`() {
        var state by mutableStateOf(withTexts)
        val tester = StateRestorationTester(rule)
        tester.setContent { ToxiTheme { LicensesScreen(state, { calls += "back" }, { calls += "load=$it" }) } }
        rule.onNodeWithText("Opus audio codec").performScrollTo().performClick()

        state = LicensesState(loading = true)
        tester.emulateSavedInstanceStateRestore()
        rule.onNodeWithContentDescription("Loading…").assertExists()

        state = loaded.copy(components = listOf(inter))
        rule.waitForIdle()
        rule.onNodeWithText("Version: 1.6.1").assertDoesNotExist()
        rule.onNodeWithText("Inter (font)").assertIsDisplayed().assertHasClickAction()
    }

    @Test
    fun `while the list is read a spinner shows, and a failure is said`() {
        var state by mutableStateOf(LicensesState())
        show { state }
        rule.onNodeWithContentDescription("Loading…").assertExists()
        rule.onNodeWithText("Toxi").assertDoesNotExist()

        state = LicensesState(loading = false, failed = true)
        rule.waitForIdle()
        rule.onNodeWithText("The license information in this app could not be read.").assertIsDisplayed()
        // What does not depend on the data is still there.
        rule.onNodeWithText("There is no warranty for Toxi", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w411dp-h1800dp-night-xxhdpi")
    fun `the list in the dark theme`() = render("licenses-dark", withTexts)

    @Test
    @Config(qualifiers = "w411dp-h1800dp-xxhdpi")
    fun `the list in the light theme`() = render("licenses-light", withTexts)

    @Test
    @Config(qualifiers = "w360dp-h3600dp-night-xhdpi", fontScale = 2f)
    fun `the list with the largest font`() {
        render("licenses-dark-large-font", withTexts)
        rule.onNodeWithText("AndroidX Lifecycle").assertIsDisplayed().assertTextContains("2.11.1 · Apache-2.0")
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h1800dp-night-xxhdpi")
    fun `the list from right to left`() = render("licenses-dark-rtl", withTexts)

    @Test
    @Config(qualifiers = "+night")
    fun `a component in the dark theme`() = renderOpus("licenses-component-dark")

    @Test
    fun `a component in the light theme`() = renderOpus("licenses-component-light")

    @Test
    @Config(qualifiers = "w360dp-h640dp-night-xhdpi", fontScale = 2f)
    fun `a component with the largest font`() {
        renderOpus("licenses-component-dark-large-font")
        // The name is there in full, however little of it the top bar fits.
        rule.onNodeWithTag(LICENSE_TEXT_TAG).performScrollToNode(hasText("Opus audio codec"))
        rule.onNodeWithText("Opus audio codec").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h891dp-night-xxhdpi")
    fun `a component from right to left`() = renderOpus("licenses-component-dark-rtl")

    private fun renderOpus(name: String) {
        show(withTexts)
        rule.onNodeWithText("Opus audio codec").performScrollTo().performClick()
        rule.onNodeWithText("Version: 1.6.1").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
        // With the largest font the text starts below the fold; it is reached by scrolling.
        rule.onNodeWithTag(LICENSE_TEXT_TAG)
            .performScrollToNode(hasText("Redistribution and use in source and binary forms are permitted."))
        rule.onNodeWithText("Redistribution and use in source and binary forms are permitted.").assertIsDisplayed()
    }

    private fun render(name: String, state: LicensesState) {
        show(state)
        rule.onAllNodesWithText("Toxi")[0].assertIsDisplayed()
        rule.onNodeWithText("AndroidX Lifecycle").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    private fun show(state: LicensesState) = show { state }

    private fun show(state: () -> LicensesState) {
        rule.setContent { ToxiTheme { LicensesScreen(state(), { calls += "back" }, { calls += "load=$it" }) } }
        rule.waitForIdle()
    }
}

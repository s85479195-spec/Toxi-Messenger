// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * The parts of the design system that were there first, and the rendered
 * catalog (the pages are in Catalog.kt). The newer components are tested in
 * ComponentsTest, the colour scheme in ColorSchemeTest.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1000dp-xxhdpi")
class DesignSystemTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `initials take the first letter of up to two words`() {
        assertEquals("AL", initialsOf("Ada Lovelace"))
        assertEquals("ÉZ", initialsOf("  émile   zola "))
        assertEquals("T", initialsOf("toxi"))
        assertEquals("?", initialsOf("   "))
        assertEquals("😀X", initialsOf("😀 x"))
    }

    @Test
    fun `avatar colour depends only on the key`() {
        assertEquals(avatarColorFor("ABC"), avatarColorFor("ABC"))
        val colors = (0 until 64).map { avatarColorFor("key$it") }.toSet()
        assertTrue(colors.size > 1)
    }

    @Test
    fun `white initials stay readable on every avatar colour`() {
        for (color in avatarColors) {
            val contrast = ColorUtils.calculateContrast(Color.White.toArgb(), color.toArgb())
            assertTrue(contrast >= 4.5, "contrast $contrast for $color")
        }
    }

    @Test
    fun `bubbles join with a tight corner on the sender's side only`() {
        val density = Density(1f)
        fun corners(outgoing: Boolean, position: BubblePosition) =
            (bubbleShape(outgoing, position) as RoundedCornerShape).let { shape ->
                listOf(shape.topStart, shape.topEnd, shape.bottomEnd, shape.bottomStart)
                    .map { it.toPx(Size(100f, 100f), density) }
            }
        val big = Radius.m.value
        val join = Radius.bubbleJoin.value
        assertEquals(listOf(big, big, big, big), corners(true, BubblePosition.Single))
        assertEquals(listOf(big, join, join, big), corners(true, BubblePosition.Middle))
        assertEquals(listOf(join, big, big, join), corners(false, BubblePosition.Middle))
        assertEquals(listOf(big, big, join, big), corners(true, BubblePosition.First))
        assertEquals(listOf(big, join, big, big), corners(true, BubblePosition.Last))
    }

    @Test
    fun `loading buttons cannot be pressed twice and actions fire`() {
        var created = 0
        var retried = 0
        rule.setContent {
            ToxiTheme {
                Column {
                    PrimaryButton("Create", onClick = { created++ })
                    PrimaryButton("Saving", onClick = {}, loading = true)
                    EmptyState("No chats yet", "Add a contact", action = "Retry" to { retried++ })
                }
            }
        }
        rule.onNodeWithText("Create").assertIsEnabled().performClick()
        rule.onNodeWithText("Saving").assertIsNotEnabled()
        rule.onNodeWithText("Retry").performClick()
        assertEquals(1, created)
        assertEquals(1, retried)
    }

    @Test
    fun `delivery state and presence are spoken, not only coloured`() {
        rule.setContent {
            ToxiTheme {
                Column {
                    MessageBubble("Hi", outgoing = true, meta = "09:42", delivery = Delivery.Delivered)
                    MessageBubble("Later", outgoing = true, meta = "09:43", delivery = Delivery.Waiting)
                    MessageBubble("Now", outgoing = true, meta = "", delivery = Delivery.Sent)
                    MessageBubble("Hello", outgoing = false, meta = "09:44", delivery = Delivery.Delivered)
                    Avatar("Ada Lovelace", "A1", presence = Presence.Away, presenceLabel = "Away")
                }
            }
        }
        rule.onNodeWithText("09:42 · Delivered").assertExists()
        rule.onNodeWithText("09:43 · Waiting").assertExists()
        rule.onNodeWithText("Sent").assertExists()
        rule.onNodeWithText("Read", substring = true, ignoreCase = true).assertDoesNotExist()
        // Incoming messages carry no delivery state: Tox only reports it for our own messages.
        rule.onNodeWithText("09:44").assertExists()
        rule.onNodeWithContentDescription("Ada Lovelace, Away").assertExists()
    }

    @Test
    fun `password field is marked as a password and offers no copy or cut`() {
        rule.setContent { ToxiTheme { ToxiPasswordField(rememberTextFieldState("hunter2"), label = "Password") } }
        // Android keeps fields marked as passwords away from accessibility services and autofill saves.
        rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.Password))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CopyText))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.CutText))
    }

    @Test
    @Config(qualifiers = "+night")
    fun `catalog in the dark theme`() = renderCatalog("design-system-dark", ToxiVariant.CyanMagenta)

    @Test
    fun `catalog in the light theme`() = renderCatalog("design-system-light", ToxiVariant.CyanMagenta)

    @Test
    @Config(qualifiers = "+night")
    fun `catalog with a neon variant in the dark theme`() = renderCatalog("design-system-dark-green", ToxiVariant.Green)

    @Test
    fun `catalog with another variant in the light theme`() = renderCatalog("design-system-light-red", ToxiVariant.Red)

    @Test
    @Config(qualifiers = "+night")
    fun `catalog from right to left`() = renderCatalog("design-system-dark-rtl", ToxiVariant.CyanMagenta, rtl = true)

    @Test
    @Config(qualifiers = "+w411dp-h2000dp-night")
    fun `catalog at twice the font size`() = renderCatalog("design-system-dark-font2", ToxiVariant.CyanMagenta, 2f)

    @Test
    @Config(qualifiers = "+w411dp-h891dp-night")
    fun `snackbar, dialog and bottom sheet in the dark theme`() = renderOverlays("design-system-dark")

    @Test
    @Config(qualifiers = "+w411dp-h891dp")
    fun `snackbar, dialog and bottom sheet in the light theme`() = renderOverlays("design-system-light")

    private fun renderCatalog(name: String, variant: ToxiVariant, fontScale: Float = 1f, rtl: Boolean = false) {
        var page by mutableStateOf(CatalogPage.Actions)
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale),
                LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr,
            ) {
                ToxiTheme(variant) { Catalog(page) }
            }
        }
        for ((index, next) in CatalogPage.entries.withIndex()) {
            page = next
            rule.waitForIdle()
            rule.onNodeWithText(next.title).assertExists()
            saveScreenshot(rule.activity.window.decorView, "$name-${index + 1}-${next.name.lowercase()}")
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    private fun renderOverlays(name: String) {
        val snackbars = SnackbarHostState()
        var overlay by mutableStateOf("snackbar")
        rule.setContent {
            ToxiTheme {
                ToxiScaffold(title = "Chats", onBack = {}, snackbarState = snackbars) { padding ->
                    Column(Modifier.padding(padding)) {
                        ListRow("Ada Lovelace", supporting = "The icons look great.", onClick = {})
                    }
                }
                LaunchedEffect(Unit) {
                    snackbars.showSnackbar(
                        "Contact deleted",
                        actionLabel = "Undo",
                        duration = SnackbarDuration.Indefinite,
                    )
                }
                when (overlay) {
                    "dialog" -> ToxiDialog("Delete contact", "Delete", {}, "Cancel", {}) {
                        Text("Really delete \"Ada Lovelace\" from contacts?")
                    }

                    "sheet" -> ToxiBottomSheet(onDismiss = {}, title = "Message") {
                        ListRow("Copy", onClick = {})
                        ListRow("Delete message", supporting = "Only on this device", onClick = {})
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithText("Contact deleted").assertExists()
        rule.onNodeWithText("Undo").assertHasClickAction()
        saveScreenshot(rule.activity.window.decorView, "$name-snackbar")

        overlay = "dialog"
        rule.waitForIdle()
        rule.onNodeWithText("Delete contact").assertExists()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "$name-dialog")

        overlay = "sheet"
        rule.waitForIdle()
        rule.onNodeWithText("Delete message").assertExists()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "$name-sheet")
    }
}

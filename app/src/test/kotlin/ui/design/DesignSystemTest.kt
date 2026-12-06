// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.ToxiTheme
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h1500dp-xxhdpi")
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
                    MessageBubble("Hi", outgoing = true, meta = "09:42", delivery = Delivery.Received)
                    MessageBubble("Later", outgoing = true, meta = "09:43", delivery = Delivery.Pending)
                    MessageBubble("Hello", outgoing = false, meta = "09:44", delivery = Delivery.Received)
                    Avatar("Ada Lovelace", "A1", presence = Presence.Away, presenceLabel = "Away")
                }
            }
        }
        rule.onNodeWithText("09:42 · Delivered").assertExists()
        rule.onNodeWithText("09:43 · Sending…").assertExists()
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
    fun `catalog with another accent`() = renderCatalog("design-system-dark-violet", ToxiVariant.Violet)

    private fun renderCatalog(name: String, variant: ToxiVariant) {
        rule.setContent { ToxiTheme(variant) { Catalog() } }
        rule.waitForIdle()
        rule.onNodeWithText("Neon Noir").assertExists()
        val dir = System.getProperty("toxi.screenshotDir") ?: return
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@androidx.compose.runtime.Composable
private fun Catalog() {
    // Screens put their content on a Surface (via Scaffold), which sets the text colour.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().brandGlow().padding(vertical = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.l)) {
                BrandMark(size = 64.dp)
                Column {
                    Text("Neon Noir", style = MaterialTheme.typography.headlineLarge)
                    Text(
                        "Toxi design system",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                PrimaryButton("Create", onClick = {})
                SecondaryButton("Import", onClick = {})
                PrimaryButton("Busy", onClick = {}, loading = true)
            }
            Column(Modifier.padding(horizontal = Spacing.l)) {
                ToxiTextField(rememberTextFieldState("Ada"), label = "Name", hint = "Shown to your contacts")
                ToxiTextField(rememberTextFieldState("12"), label = "Port", error = "Must be between 1 and 65535")
                ToxiPasswordField(rememberTextFieldState("secret"), label = "Password")
            }
            Row(Modifier.padding(horizontal = Spacing.l), horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Avatar("Ada Lovelace", "A1", presence = Presence.Available, presenceLabel = "Online")
                Avatar("Grace Hopper", "G2", presence = Presence.Away)
                Avatar("Linus", "L3", presence = Presence.Busy)
                Avatar("Offline Person", "O4", presence = Presence.Offline)
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l)) {
                MessageBubble(
                    "Hey! Did the new build work?",
                    outgoing = false,
                    meta = "09:41",
                    position = BubblePosition.First,
                )
                MessageBubble("The icons look great.", outgoing = false, meta = "09:41", position = BubblePosition.Last)
                MessageBubble(
                    "Yes, all tests are green.",
                    outgoing = true,
                    meta = "09:42",
                    position = BubblePosition.First,
                    delivery = Delivery.Received,
                )
                MessageBubble(
                    "Sending the APK now",
                    outgoing = true,
                    meta = "09:42",
                    position = BubblePosition.Last,
                    delivery = Delivery.Pending,
                )
            }
            Section("Privacy") {
                ListRow("Typing indicator", supporting = "Show contacts when you are typing", trailing = {
                    Switch(checked = true, onCheckedChange = {})
                })
                ListRow("Blocked contacts", supporting = "Only on this device", onClick = {})
            }
            ConversationSkeleton()
            EmptyState(
                "No chats yet",
                "Share your Tox ID or scan a friend's QR code to start.",
                action = "Add contact" to {},
            )
        }
    }
}

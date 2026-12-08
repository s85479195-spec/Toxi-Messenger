// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.R
import im.toxi.app.ui.theme.FallbackToxiColors
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.LocalToxiColors
import im.toxi.app.ui.theme.ToxiTheme
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Behaviour and semantics of the components added for the concept boards. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
class ComponentsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private class RecordingHaptics : HapticFeedback {
        val performed = mutableListOf<HapticFeedbackType>()

        override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
            performed += hapticFeedbackType
        }
    }

    private val haptics = RecordingHaptics()

    private fun show(reduceMotion: Boolean = false, content: @Composable () -> Unit) {
        rule.setContent {
            ToxiTheme {
                CompositionLocalProvider(
                    LocalHapticFeedback provides haptics,
                    LocalReduceMotion provides reduceMotion,
                ) {
                    Surface(color = MaterialTheme.colorScheme.background) { Column { content() } }
                }
            }
        }
    }

    private fun render(): IntArray {
        val view = rule.activity.window.decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
    }

    @Test
    fun `every kind of button fires once and not at all when disabled`() {
        val clicks = mutableMapOf<String, Int>()
        fun count(name: String): () -> Unit = { clicks[name] = (clicks[name] ?: 0) + 1 }
        show {
            val icon = painterResource(R.drawable.ic_send)
            PrimaryButton("Primary", count("Primary"), icon = icon)
            SecondaryButton("Secondary", count("Secondary"), icon = icon)
            GhostButton("Ghost", count("Ghost"), icon = icon)
            QuietButton("Quiet", count("Quiet"), icon = icon)
            PrimaryButton("Primary off", count("Primary off"), enabled = false)
            SecondaryButton("Secondary off", count("Secondary off"), enabled = false)
            SecondaryButton("Secondary busy", count("Secondary busy"), loading = true)
            GhostButton("Ghost off", count("Ghost off"), enabled = false)
            QuietButton("Quiet off", count("Quiet off"), enabled = false)
        }
        for (name in listOf("Primary", "Secondary", "Ghost", "Quiet")) {
            rule.onNodeWithText(name).assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(1, clicks[name], name)
        }
        for (name in listOf("Primary off", "Secondary off", "Secondary busy", "Ghost off", "Quiet off")) {
            rule.onNodeWithText(name).assertIsNotEnabled().performClick()
            assertEquals(null, clicks[name], name)
        }
    }

    @Test
    fun `icon buttons are named, 48 dp and fire once`() {
        var sent = 0
        var attached = 0
        var off = 0
        show {
            Row {
                PrimaryIconButton(painterResource(R.drawable.ic_send), "Send", { sent++ })
                PlainIconButton(painterResource(R.drawable.ic_attach_file), "Attach file", { attached++ })
                PlainIconButton(painterResource(R.drawable.ic_call), "Call", {}, tile = true)
                PrimaryIconButton(painterResource(R.drawable.ic_send), "Send later", { off++ }, enabled = false)
                PlainIconButton(painterResource(R.drawable.ic_tx_mic), "Record", { off++ }, enabled = false)
            }
        }
        for (name in listOf("Send", "Attach file", "Call", "Send later", "Record")) {
            rule.onNodeWithContentDescription(name)
                .assertHasClickAction()
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
        }
        rule.onNodeWithContentDescription("Send").performClick()
        rule.onNodeWithContentDescription("Attach file").performClick()
        rule.onNodeWithContentDescription("Send later").assertIsNotEnabled().performClick()
        rule.onNodeWithContentDescription("Record").assertIsNotEnabled().performClick()
        assertEquals(1, sent)
        assertEquals(1, attached)
        assertEquals(0, off)
    }

    @Test
    fun `count badges stop at 99 and say what they show`() {
        assertEquals("1", badgeText(1))
        assertEquals("99", badgeText(99))
        assertEquals("99+", badgeText(100))
        assertEquals("99+", badgeText(Int.MAX_VALUE))
        show {
            CountBadge(0, Modifier.testTag("zero"))
            CountBadge(-4, Modifier.testTag("negative"))
            CountBadge(7, Modifier.testTag("seven"))
            CountBadge(250, Modifier.testTag("many"))
            CountBadge(250, Modifier.testTag("unread"), contentDescription = "250 unread messages")
            LabelBadge("BETA", tone = BadgeTone.Highlight)
        }
        rule.onNodeWithTag("zero").assertDoesNotExist()
        rule.onNodeWithTag("negative").assertDoesNotExist()
        rule.onNodeWithTag("seven").assertContentDescriptionEquals("7")
        rule.onNodeWithTag("many").assertContentDescriptionEquals("More than 99")
        rule.onNodeWithTag("unread").assertContentDescriptionEquals("250 unread messages")
        // A label badge is text, read as written.
        rule.onNodeWithText("BETA").assertExists()
    }

    @Test
    fun `progress bars report their value or that it is unknown`() {
        show {
            ToxiProgressBar(0.45f, Modifier.testTag("known"), contentDescription = "Sending photo.jpg")
            ToxiProgressBar(7f, Modifier.testTag("over"))
            ToxiProgressBar(-1f, Modifier.testTag("under"))
            ToxiProgressBar(null, Modifier.testTag("unknown"))
            ToxiProgressBar(Float.NaN, Modifier.testTag("nan"))
            LoadingRing(Modifier.testTag("ring"))
            LoadingRing(Modifier.testTag("silent"), contentDescription = null)
        }
        fun range(tag: String) =
            rule.onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ProgressBarRangeInfo)
        assertEquals(ProgressBarRangeInfo(0.45f, 0f..1f), range("known"))
        rule.onNodeWithTag("known").assertContentDescriptionEquals("Sending photo.jpg")
        assertEquals(1f, range("over")?.current)
        assertEquals(0f, range("under")?.current)
        assertEquals(ProgressBarRangeInfo.Indeterminate, range("unknown"))
        assertEquals(ProgressBarRangeInfo.Indeterminate, range("nan"))
        assertEquals(ProgressBarRangeInfo.Indeterminate, range("ring"))
        rule.onNodeWithTag("ring").assertContentDescriptionEquals("Loading…")
        // Where text next to the ring says what is going on, the ring itself is silent.
        assertEquals(null, range("silent"))
    }

    private fun framesDiffer(reduceMotion: Boolean): Boolean {
        rule.mainClock.autoAdvance = false
        show(reduceMotion) {
            ToxiProgressBar(null)
            LoadingRing()
            TypingIndicator()
            PrimaryButton("Busy", {}, loading = true)
        }
        rule.mainClock.advanceTimeBy(64)
        val first = render()
        rule.mainClock.advanceTimeBy(350)
        val second = render()
        return !first.contentEquals(second)
    }

    @Test
    fun `the animations move`() = assertTrue(framesDiffer(reduceMotion = false))

    @Test
    fun `with reduced motion every animation is a static frame`() = assertFalse(framesDiffer(reduceMotion = true))

    @Test
    fun `each presence state has its own name`() {
        show { for (presence in Presence.entries) PresenceBadge(presence, Modifier.testTag(presence.name)) }
        val names = Presence.entries.map {
            rule.onNodeWithTag(it.name).fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        }
        assertEquals(listOf("Available", "Away", "Busy", "Offline"), names)
    }

    @Test
    fun `each presence state has its own shape`() {
        // All four in one colour: what still tells them apart is the shape.
        val grey = Color(0xFF808080)
        val oneColour = FallbackToxiColors.copy(online = grey, away = grey, busy = grey, offline = grey)
        var shown by mutableStateOf(Presence.Available)
        rule.setContent {
            ToxiTheme {
                CompositionLocalProvider(LocalToxiColors provides oneColour) {
                    PresenceBadge(shown, Modifier.size(48.dp), size = 48.dp)
                }
            }
        }
        val shapes = Presence.entries.map {
            shown = it
            rule.waitForIdle()
            render().toList()
        }
        assertEquals(Presence.entries.size, shapes.toSet().size)
    }

    @Test
    fun `an avatar is announced with its name and presence`() {
        show {
            Avatar("Ada Lovelace", "A1", presence = Presence.Busy, ring = true)
            Avatar("Linus", "L3")
        }
        rule.onNodeWithContentDescription("Ada Lovelace, Busy").assertExists()
        rule.onNodeWithContentDescription("Linus").assertExists()
    }

    @Test
    fun `a switch row is one switch that toggles with a haptic`() {
        var checked by mutableStateOf(false)
        var changes = 0
        var offChanges = 0
        show {
            SwitchRow("Run at boot", checked, {
                checked = it
                changes++
            }, supporting = "Starts Toxi with the device")
            SwitchRow("UDP", true, { offChanges++ }, enabled = false)
        }
        val row = rule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch).and(hasAnyText("Run at boot")),
        )
        row.assertIsOff().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, changes)
        assertTrue(checked)
        row.assertIsOn()
        assertEquals(listOf(HapticFeedbackType.ToggleOn), haptics.performed)
        row.performClick()
        assertEquals(listOf(HapticFeedbackType.ToggleOn, HapticFeedbackType.ToggleOff), haptics.performed)
        // The switch inside the row is not a second thing to focus.
        assertEquals(
            2,
            rule.onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch),
            ).fetchSemanticsNodes().size,
        )
        rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch).and(hasAnyText("UDP")))
            .assertIsNotEnabled()
            .performClick()
        assertEquals(0, offChanges)
    }

    @Test
    fun `radio rows select one of a group`() {
        var theme by mutableStateOf("Dark")
        var clicks = 0
        show {
            Column(Modifier.selectableGroup()) {
                for (name in listOf("Dark", "Light")) {
                    RadioRow(name, theme == name, {
                        theme = name
                        clicks++
                    })
                }
                RadioRow("System", false, { clicks += 100 }, enabled = false)
            }
        }
        fun radio(name: String) =
            rule.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton).and(hasAnyText(name)))
        radio("Dark").assertIsSelected().assertHeightIsAtLeast(48.dp)
        radio("Light").performClick()
        assertEquals("Light", theme)
        assertEquals(1, clicks)
        radio("Light").assertIsSelected()
        radio("System").assertIsNotEnabled().performClick()
        assertEquals(1, clicks)
    }

    @Test
    fun `standalone controls change once, with a haptic, and not when disabled`() {
        val changes = mutableListOf<String>()
        show {
            ToxiSwitch(false, { changes += "switch $it" }, Modifier.testTag("switch"))
            ToxiCheckbox(true, { changes += "checkbox $it" }, Modifier.testTag("checkbox"))
            ToxiRadioButton(false, { changes += "radio" }, Modifier.testTag("radio"))
            ToxiSwitch(false, { changes += "off" }, Modifier.testTag("switch off"), enabled = false)
            ToxiCheckbox(false, { changes += "off" }, Modifier.testTag("checkbox off"), enabled = false)
            ToxiRadioButton(false, { changes += "off" }, Modifier.testTag("radio off"), enabled = false)
        }
        for (tag in listOf("switch", "checkbox", "radio")) {
            // The drawn control is smaller; what counts is the area that takes the touch.
            val touch = rule.onNodeWithTag(tag).fetchSemanticsNode().touchBoundsInRoot
            val minimum = with(rule.density) { 48.dp.toPx() }
            assertTrue(touch.width >= minimum - 0.5f && touch.height >= minimum - 0.5f, "$tag: $touch")
            rule.onNodeWithTag(tag).performClick()
        }
        for (tag in listOf(
            "switch off",
            "checkbox off",
            "radio off",
        )) {
            rule.onNodeWithTag(tag).assertIsNotEnabled().performClick()
        }
        assertEquals(listOf("switch true", "checkbox false", "radio"), changes)
        assertEquals(listOf(HapticFeedbackType.ToggleOn, HapticFeedbackType.ToggleOff), haptics.performed)
    }

    @Test
    fun `the search field keeps its name and can be cleared`() {
        val state = TextFieldState("Ada")
        val empty = TextFieldState()
        var searched = 0
        show {
            SearchField(state, "Search contacts", Modifier.testTag("field"), onSearch = { searched++ })
            SearchField(empty, "Search messages")
        }
        rule.onNodeWithTag("field").assertContentDescriptionEquals("Search contacts")
        rule.onNodeWithTag("field").performSemanticsAction(SemanticsActions.OnImeAction)
        assertEquals(1, searched)
        // Only the field with text offers to clear it.
        rule.onNodeWithContentDescription("Clear text").assertHeightIsAtLeast(48.dp).performClick()
        assertEquals("", state.text.toString())
        rule.onNodeWithContentDescription("Clear text").assertDoesNotExist()
    }

    @Test
    fun `a banner is announced and its action fires once`() {
        var retried = 0
        var dismissed = 0
        show {
            Banner(
                "Not connected",
                Modifier.testTag("banner"),
                tone = BannerTone.Warning,
                action =
                "Retry" to { retried++ },
            )
            Banner("Connected through a proxy", Modifier.testTag("plain"))
            Banner("Export your profile", action = "Export" to {}, dismiss = "Put away" to { dismissed++ })
        }
        val live = rule.onNodeWithTag("banner").fetchSemanticsNode().config.getOrNull(SemanticsProperties.LiveRegion)
        assertEquals(LiveRegionMode.Polite, live)
        rule.onNodeWithText("Not connected").assertExists()
        rule.onNodeWithText("Retry").assertHasClickAction().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, retried)
        rule.onNodeWithText("Connected through a proxy").assertExists()
        // Only the banner that can be put away has the button, a full touch target named for screen readers.
        rule.onAllNodesWithContentDescription("Put away").assertCountEquals(1)
        rule.onNodeWithContentDescription("Put away").assertHasClickAction().assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp).performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `date separators and section titles are headings`() {
        show {
            DateSeparator("Today")
            Section("Privacy") { ListRow("Blocked contacts") }
        }
        rule.onNode(isHeading().and(hasAnyText("Today"))).assertExists()
        rule.onNode(isHeading().and(hasAnyText("Privacy"))).assertExists()
    }

    @Test
    fun `a long press on a message opens its actions with a haptic`() {
        var opened = 0
        show {
            MessageBubble("Hello", outgoing = false, meta = "09:41", onLongClick = {
                opened++
            }, longClickLabel = "Message actions")
            MessageBubble("Plain", outgoing = true, meta = "09:42")
        }
        rule.onNodeWithText("Hello").performTouchInput { longClick() }
        assertEquals(1, opened)
        assertEquals(listOf(HapticFeedbackType.LongPress), haptics.performed)
        // Screen readers get the same action, with a name.
        val action = rule.onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick))
            .fetchSemanticsNode().config[SemanticsActions.OnLongClick]
        assertEquals("Message actions", action.label)
        assertNotNull(action.action).invoke()
        assertEquals(2, opened)
        // A tap does nothing, so the bubble is not a button.
        rule.onNodeWithText("Hello").performClick()
        assertEquals(2, opened)
    }

    @Test
    fun `the typing indicator says that the friend is typing`() {
        show(reduceMotion = true) { TypingIndicator() }
        rule.onNodeWithContentDescription("Typing…").assertExists()
    }

    @Test
    fun `confirming a dialog gives the confirm haptic and fires once`() {
        var confirmed = 0
        var dismissed = 0
        show { ToxiDialog("Delete contact", "Delete", { confirmed++ }, "Cancel", { dismissed++ }) {} }
        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, confirmed)
        assertEquals(listOf(HapticFeedbackType.Confirm), haptics.performed)
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
        assertEquals(1, haptics.performed.size)
    }

    @Test
    fun `the haptics map onto the platform's four effects`() {
        val toxi = ToxiHaptics(haptics)
        toxi.toggle(true)
        toxi.toggle(false)
        toxi.longPress()
        toxi.confirm()
        toxi.reject()
        assertEquals(
            listOf(
                HapticFeedbackType.ToggleOn,
                HapticFeedbackType.ToggleOff,
                HapticFeedbackType.LongPress,
                HapticFeedbackType.Confirm,
                HapticFeedbackType.Reject,
            ),
            haptics.performed,
        )
    }

    private fun hasAnyText(text: String) = androidx.compose.ui.test.hasText(text)
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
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
 * The optional parts of existing components: a destructive confirm button
 * for [ToxiDialog], the keyboard's action key for [ToxiTextField] and a
 * decoration in a [RadioRow]. Leaving them out keeps the old behaviour.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
class OptionsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `a destructive dialog confirms in the error colour`() {
        var confirmed = 0
        var error = 0
        rule.setContent {
            ToxiTheme {
                error = MaterialTheme.colorScheme.error.toArgb()
                ToxiDialog("Delete Ada?", "Delete", { confirmed++ }, "Cancel", {}, destructive = true) {
                    Text("Body")
                }
            }
        }
        rule.waitForIdle()

        assertTrue(dialogPixels().count { it == error } > 50, "no text in the error colour")
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "options-dialog-destructive-dark")
        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun `a dialog is not destructive unless asked, and a destructive one can be disabled`() {
        var confirmed = 0
        var error = 0
        rule.setContent {
            ToxiTheme {
                error = MaterialTheme.colorScheme.error.toArgb()
                ToxiDialog("Rename", "OK", { confirmed++ }, "Cancel", {}) { Text("Body") }
            }
        }
        rule.waitForIdle()
        assertEquals(0, dialogPixels().count { it == error })
        rule.onNodeWithText("OK").performClick()
        assertEquals(1, confirmed)
    }

    @Test
    fun `a destructive confirm button can be disabled`() {
        var confirmed = 0
        rule.setContent {
            ToxiTheme {
                ToxiDialog(
                    "Delete Ada?",
                    "Delete",
                    { confirmed++ },
                    "Cancel",
                    {},
                    confirmEnabled = false,
                    destructive = true,
                ) { Text("Body") }
            }
        }
        rule.onNodeWithText("Delete").assertIsNotEnabled().performClick()
        assertEquals(0, confirmed)
    }

    @Test
    fun `a text field with onSubmit offers Done and calls it for the action key`() {
        var submitted = 0
        rule.setContent {
            ToxiTheme {
                Surface {
                    Column {
                        ToxiTextField(rememberTextFieldState(), "Plain")
                        ToxiTextField(rememberTextFieldState(), "Done", onSubmit = { submitted++ })
                        ToxiTextField(
                            rememberTextFieldState(),
                            "Go",
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            onSubmit = { submitted += 10 },
                        )
                    }
                }
            }
        }

        assertEquals(ImeAction.Done, imeActionOf("Done"))
        assertEquals(ImeAction.Go, imeActionOf("Go"))
        rule.onNodeWithText("Done").performImeAction()
        assertEquals(1, submitted)
        rule.onNodeWithText("Go").performImeAction()
        assertEquals(11, submitted)
        // Without onSubmit the field is as it was: no action of its own.
        assertTrue(imeActionOf("Plain") in setOf(ImeAction.Default, ImeAction.Unspecified, null))
    }

    @Test
    fun `a radio row shows a decoration next to its button and still selects as a whole`() {
        val picked = mutableListOf<String>()
        rule.setContent {
            ToxiTheme {
                Surface {
                    Column {
                        RadioRow("Dark", selected = true, onClick = { picked += "dark" }) {
                            Icon(ToxiIcons.Moon, contentDescription = null, Modifier.size(24.dp).testTag("moon"))
                        }
                        RadioRow("Light", selected = false, onClick = { picked += "light" })
                    }
                }
            }
        }

        rule.onNodeWithTag("moon", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithText("Dark").assertIsSelected()
        rule.onNodeWithText("Light").assertIsNotSelected().performClick()
        assertEquals(listOf("light"), picked)
        saveScreenshot(rule.activity.window.decorView, "options-radio-leading-dark")
    }

    private fun imeActionOf(label: String): ImeAction? =
        rule.onNodeWithText(label).fetchSemanticsNode().config.getOrNull(SemanticsProperties.ImeAction)

    private fun dialogPixels(): IntArray {
        val view = checkNotNull(ShadowDialog.getLatestDialog().window).decorView
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bitmap))
        return IntArray(bitmap.width * bitmap.height).also {
            bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
        }
    }
}

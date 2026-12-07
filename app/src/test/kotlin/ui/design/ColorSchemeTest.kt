// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.activity.ComponentActivity
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.theme.FallbackToxiColors
import im.toxi.app.ui.theme.ToxiColors
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.app.ui.theme.toxiColors
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The colours the Compose theme hands to components, for every variant by
 * day and by night: each Material pair of a colour and the content on it,
 * and every text colour on every surface. (The colour resources behind
 * them are checked in settings/ToxiVariantTest.)
 */
@RunWith(AndroidJUnit4::class)
class ColorSchemeTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the scheme keeps its contrast by day`() = assertSchemes()

    @Test
    @Config(qualifiers = "night")
    fun `the scheme keeps its contrast by night`() = assertSchemes()

    @Test
    @Config(qualifiers = "night")
    fun `outside a theme components get the default variant at night`() {
        var themed: ToxiColors? = null
        rule.setContent { ToxiTheme(ToxiVariant.Default) { themed = MaterialTheme.toxiColors } }
        rule.waitForIdle()
        assertEquals(themed, FallbackToxiColors)
    }

    private fun assertSchemes() {
        val schemes = mutableMapOf<ToxiVariant, Pair<ColorScheme, ToxiColors>>()
        rule.setContent {
            for (variant in ToxiVariant.entries) {
                ToxiTheme(variant) { schemes[variant] = MaterialTheme.colorScheme to MaterialTheme.toxiColors }
            }
        }
        rule.waitForIdle()
        val failures = mutableListOf<String>()
        fun check(what: String, foreground: Color, background: Color, atLeast: Double) {
            val contrast = ColorUtils.calculateContrast(foreground.toArgb(), background.toArgb())
            if (contrast < atLeast) failures += "$what: %.2f, needs %.1f".format(contrast, atLeast)
        }
        assertEquals(ToxiVariant.entries.toSet(), schemes.keys)
        for ((variant, colors) in schemes) {
            val (scheme, toxi) = colors
            // Each container with the content Material puts on it.
            check("$variant onPrimary", scheme.onPrimary, scheme.primary, 4.5)
            check("$variant onPrimaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer, 4.5)
            check("$variant onSecondary", scheme.onSecondary, scheme.secondary, 4.5)
            check("$variant onSecondaryContainer", scheme.onSecondaryContainer, scheme.secondaryContainer, 4.5)
            check("$variant onTertiary", scheme.onTertiary, scheme.tertiary, 4.5)
            check("$variant onTertiaryContainer", scheme.onTertiaryContainer, scheme.tertiaryContainer, 4.5)
            check("$variant onError", scheme.onError, scheme.error, 4.5)
            check("$variant onErrorContainer", scheme.onErrorContainer, scheme.errorContainer, 4.5)
            check("$variant inverseOnSurface", scheme.inverseOnSurface, scheme.inverseSurface, 4.5)
            check("$variant inversePrimary", scheme.inversePrimary, scheme.inverseSurface, 4.5)
            check("$variant onFill", toxi.onFill, toxi.fill, 4.5)

            val surfaces = mapOf(
                "background" to scheme.background,
                "surface" to scheme.surface,
                "surfaceVariant" to scheme.surfaceVariant,
                "surfaceDim" to scheme.surfaceDim,
                "surfaceBright" to scheme.surfaceBright,
                "surfaceContainerLowest" to scheme.surfaceContainerLowest,
                "surfaceContainerLow" to scheme.surfaceContainerLow,
                "surfaceContainer" to scheme.surfaceContainer,
                "surfaceContainerHigh" to scheme.surfaceContainerHigh,
                "surfaceContainerHighest" to scheme.surfaceContainerHighest,
            )
            for ((name, surface) in surfaces) {
                check("$variant onSurface on $name", scheme.onSurface, surface, 4.5)
                check("$variant onSurfaceVariant on $name", scheme.onSurfaceVariant, surface, 4.5)
                check("$variant primary on $name", scheme.primary, surface, 4.5)
                check("$variant secondary on $name", scheme.secondary, surface, 4.5)
                check("$variant tertiary on $name", scheme.tertiary, surface, 4.5)
                check("$variant error on $name", scheme.error, surface, 4.5)
                check("$variant accent on $name", toxi.accent, surface, 4.5)
                check("$variant outline on $name", scheme.outline, surface, 3.0)
                check("$variant fill on $name", toxi.fill, surface, 3.0)
                for ((state, color) in listOf(
                    "online" to toxi.online,
                    "away" to toxi.away,
                    "busy" to toxi.busy,
                    "offline" to toxi.offline,
                )) {
                    check("$variant $state on $name", color, surface, 3.0)
                }
            }
            // Bubbles: outgoing on the fill, incoming on the highest container.
            check("$variant outgoing bubble", toxi.onFill, toxi.fill, 4.5)
            check("$variant incoming bubble", scheme.onSurface, scheme.surfaceContainerHighest, 4.5)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n", prefix = "\n"))
    }
}

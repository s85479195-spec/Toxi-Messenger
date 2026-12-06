// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.colorResource
import im.toxi.app.R
import im.toxi.app.settings.ToxiVariant

/**
 * The colour roles of Toxi by name. Use these in components instead of
 * guessing which Material slot holds what.
 *
 * The concept boards fill primary actions, the send button, checked
 * controls and outgoing bubbles with the brand purple and put white
 * content on it. That purple is too dark to be read as text on the night
 * surfaces, and a colour light enough for that is too light under white
 * text, so every variant has two colours: [fill] with [onFill], and
 * [accent] for text, icons and thin lines.
 */
@Immutable
data class ToxiColors(
    /** Background of primary buttons, the send button, checked controls and outgoing bubbles. */
    val fill: Color,
    /** Text and icons on [fill], at least 4.5:1. */
    val onFill: Color,
    /** The variant's colour as text, icons and lines; at least 4.5:1 on the background and every container. */
    val accent: Color,
    /** Second accent: focus, links, secondary emphasis. Cyan in the default variant. Readable like [accent]. */
    val second: Color,
    /** Highlight for small labels such as "Beta". Not an error colour. Readable like [accent]. */
    val highlight: Color,
    /** Presence colours, at least 3:1 on every surface. Each state also has its own shape. */
    val online: Color,
    val away: Color,
    val busy: Color,
    val offline: Color,
    /** The empty part of a progress bar; [fill] and [second] keep 3:1 against it. */
    val progressTrack: Color,
) {
    /** The brand gradient, from [second] to [fill]: cyan to purple in the default variant. */
    val gradient: List<Color> get() = listOf(second, fill)
}

/** The default variant at night, for components shown outside a [ToxiTheme] (tests compare it with the resources). */
internal val FallbackToxiColors = ToxiColors(
    fill = Color(0xFFA020F0),
    onFill = Color.White,
    accent = Color(0xFFBB5FF4),
    second = Color(0xFF20DDF5),
    highlight = Color(0xFFFF3DAE),
    online = Color(0xFF9AF52A),
    away = Color(0xFFFFC83D),
    busy = Color(0xFFFF5C5C),
    offline = Color(0xFF8686A0),
    progressTrack = Color(0xFF151622),
)

val LocalToxiColors = staticCompositionLocalOf { FallbackToxiColors }

/** The Toxi colour roles of the current theme: `MaterialTheme.toxiColors.fill`. */
val MaterialTheme.toxiColors: ToxiColors
    @Composable
    @ReadOnlyComposable
    get() = LocalToxiColors.current

/** The [ToxiColors] of a variant, from the colour resources (with night overrides). */
@Composable
fun toxiColors(variant: ToxiVariant): ToxiColors = ToxiColors(
    fill = colorResource(variant.fillColor),
    onFill = colorResource(variant.onFillColor),
    accent = colorResource(variant.accentColor),
    second = colorResource(variant.secondaryColor),
    highlight = colorResource(R.color.toxiHighlight),
    online = colorResource(R.color.toxiOnline),
    away = colorResource(R.color.toxiAway),
    busy = colorResource(R.color.toxiBusy),
    offline = colorResource(R.color.toxiOffline),
    progressTrack = colorResource(R.color.toxiProgressTrack),
)

/**
 * The Material 3 colour scheme for a variant. All values come from the
 * colour resources (with night overrides), which the remaining XML views
 * use as well, so both kinds of screens always match.
 *
 * How the Toxi roles map onto Material's:
 * - `primary` is the **accent**, not the fill. Material components use
 *   `primary` for text and thin lines too (text buttons, the focused label
 *   of a text field, links, the cursor), and those must stay readable on
 *   every surface. `onPrimary` is black at night and white by day.
 * - `primaryContainer` / `onPrimaryContainer` are the **fill** and the
 *   content on it. The design-system components (PrimaryButton,
 *   PrimaryIconButton, ToxiSwitch, ToxiCheckbox, ToxiRadioButton,
 *   MessageBubble) use them; a plain Material `Button` or `Switch` would be
 *   filled with the lighter accent instead: readable, but not the brand look.
 * - `secondary` is the second accent, `tertiary` the highlight.
 * - Surfaces are neutral: elevation is shown by the container levels.
 * - The "inverse" roles are not inverted: a snackbar is a raised surface
 *   in the same mode, which keeps the night theme dark.
 */
@Composable
fun toxiColorScheme(variant: ToxiVariant, dark: Boolean): ColorScheme {
    val toxi = toxiColors(variant)
    // The accents are light at night and dark by day; content on them is the opposite.
    val onAccent = if (dark) Color.Black else Color.White
    val background = colorResource(R.color.toxiBackground)
    val onBackground = colorResource(R.color.toxiOnBackground)
    val container = colorResource(R.color.toxiContainer)
    val highest = colorResource(R.color.toxiContainerHighest)
    val error = colorResource(R.color.colorWarning)
    val tint = if (dark) 0.22f else 0.14f

    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = toxi.accent,
        onPrimary = onAccent,
        primaryContainer = toxi.fill,
        onPrimaryContainer = toxi.onFill,
        inversePrimary = toxi.accent,
        secondary = toxi.second,
        onSecondary = onAccent,
        secondaryContainer = lerp(container, toxi.second, tint),
        onSecondaryContainer = onBackground,
        tertiary = toxi.highlight,
        onTertiary = onAccent,
        tertiaryContainer = lerp(container, toxi.highlight, tint),
        onTertiaryContainer = onBackground,
        background = background,
        onBackground = onBackground,
        surface = background,
        onSurface = onBackground,
        surfaceVariant = colorResource(R.color.toxiContainerHigh),
        onSurfaceVariant = colorResource(R.color.toxiOnSurfaceVariant),
        // Neutral surfaces: elevation is shown by the container levels, not by tinting.
        surfaceTint = Color.Transparent,
        surfaceDim = colorResource(R.color.toxiContainerLowest),
        surfaceBright = highest,
        surfaceContainerLowest = colorResource(R.color.toxiContainerLowest),
        surfaceContainerLow = colorResource(R.color.toxiContainerLow),
        surfaceContainer = container,
        surfaceContainerHigh = colorResource(R.color.toxiContainerHigh),
        surfaceContainerHighest = highest,
        outline = colorResource(R.color.toxiOutline),
        outlineVariant = colorResource(R.color.toxiOutlineVariant),
        error = error,
        onError = onAccent,
        errorContainer = lerp(container, error, tint),
        onErrorContainer = onBackground,
        inverseSurface = highest,
        inverseOnSurface = onBackground,
        scrim = Color.Black,
    )
}

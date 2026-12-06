// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.colorResource
import im.toxi.app.R
import im.toxi.app.settings.ToxiVariant

/**
 * The Material 3 colour scheme for a variant. All values come from the
 * colour resources (with night overrides), which the remaining XML views
 * use as well, so both kinds of screens always match.
 */
@Composable
fun toxiColorScheme(variant: ToxiVariant, dark: Boolean): ColorScheme {
    val accent = colorResource(variant.accentColor)
    val second = colorResource(variant.secondaryColor)
    val onAccent = colorResource(R.color.toxiOnAccent)
    val background = colorResource(R.color.toxiBackground)
    val onBackground = colorResource(R.color.toxiOnBackground)
    val container = colorResource(R.color.toxiContainer)
    val warning = colorResource(R.color.colorWarning)
    val tint = if (dark) 0.22f else 0.14f

    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = lerp(container, accent, tint),
        onPrimaryContainer = onBackground,
        inversePrimary = accent,
        secondary = second,
        onSecondary = onAccent,
        secondaryContainer = lerp(container, second, tint),
        onSecondaryContainer = onBackground,
        tertiary = second,
        onTertiary = onAccent,
        tertiaryContainer = lerp(container, second, tint),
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
        surfaceBright = colorResource(R.color.toxiContainerHigh),
        surfaceContainerLowest = colorResource(R.color.toxiContainerLowest),
        surfaceContainerLow = colorResource(R.color.toxiContainerLow),
        surfaceContainer = container,
        surfaceContainerHigh = colorResource(R.color.toxiContainerHigh),
        surfaceContainerHighest = colorResource(R.color.toxiContainerHighest),
        outline = colorResource(R.color.toxiOutline),
        outlineVariant = colorResource(R.color.toxiOutlineVariant),
        error = warning,
        onError = onAccent,
        errorContainer = lerp(container, warning, tint),
        onErrorContainer = onBackground,
        inverseSurface = onBackground,
        inverseOnSurface = background,
        scrim = Color.Black,
    )
}

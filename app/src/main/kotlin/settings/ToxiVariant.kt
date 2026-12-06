// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.settings

import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.annotation.StyleRes
import im.toxi.app.R

/**
 * The nine colour variants of the Toxi icon. Each one can be chosen as the
 * accent colour of the app and, separately, as the launcher icon.
 *
 * [key] is what the settings store; it must never change for an existing
 * variant. [launcherAlias] is the simple name of the matching
 * `<activity-alias>` in the manifest.
 *
 * A variant has two colour roles, because no single colour is both a good
 * background for text and readable as text on every surface:
 * [fillColor] with [onFillColor] on it (primary buttons, outgoing bubbles,
 * checked controls), and [accentColor] for text, icons and thin lines.
 * All of them have day and night values (values/colors_accent.xml).
 */
enum class ToxiVariant(
    val key: String,
    @StringRes val label: Int,
    @StyleRes val accentOverlay: Int,
    /** The variant's colour as text, icons and lines: at least 4.5:1 on the background and every container. */
    @ColorRes val accentColor: Int,
    /** What filled controls are filled with. Text on it uses [onFillColor], never the theme's text colour. */
    @ColorRes val fillColor: Int,
    @DrawableRes val icon: Int,
    val launcherAlias: String,
    /** Text and icons on [fillColor], at least 4.5:1. */
    @ColorRes val onFillColor: Int = R.color.onFillNeon,
    /** Second accent (focus, links, start of the brand gradient); the accent itself for single-colour variants. */
    @ColorRes val secondaryColor: Int = accentColor,
) {
    CyanMagenta(
        key = "cyanmagenta",
        label = R.string.variant_cyanmagenta,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_CyanMagenta,
        accentColor = R.color.accentCyanMagenta,
        fillColor = R.color.fillCyanMagenta,
        icon = R.mipmap.ic_launcher_cyanmagenta_round,
        launcherAlias = "LauncherCyanMagenta",
        onFillColor = R.color.onFillBrand,
        secondaryColor = R.color.accentCyanMagentaSecondary,
    ),
    Cyan(
        key = "cyan",
        label = R.string.variant_cyan,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Cyan,
        accentColor = R.color.accentCyan,
        fillColor = R.color.fillCyan,
        icon = R.mipmap.ic_launcher_cyan_round,
        launcherAlias = "LauncherCyan",
    ),
    Violet(
        key = "violet",
        label = R.string.variant_violet,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Violet,
        accentColor = R.color.accentViolet,
        fillColor = R.color.fillViolet,
        icon = R.mipmap.ic_launcher_violet_round,
        launcherAlias = "LauncherViolet",
    ),
    Green(
        key = "green",
        label = R.string.variant_green,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Green,
        accentColor = R.color.accentGreen,
        fillColor = R.color.fillGreen,
        icon = R.mipmap.ic_launcher_green_round,
        launcherAlias = "LauncherGreen",
    ),
    Blue(
        key = "blue",
        label = R.string.variant_blue,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Blue,
        accentColor = R.color.accentBlue,
        fillColor = R.color.fillBlue,
        icon = R.mipmap.ic_launcher_blue_round,
        launcherAlias = "LauncherBlue",
    ),
    Magenta(
        key = "magenta",
        label = R.string.variant_magenta,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Magenta,
        accentColor = R.color.accentMagenta,
        fillColor = R.color.fillMagenta,
        icon = R.mipmap.ic_launcher_magenta_round,
        launcherAlias = "LauncherMagenta",
    ),
    Red(
        key = "red",
        label = R.string.variant_red,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Red,
        accentColor = R.color.accentRed,
        fillColor = R.color.fillRed,
        icon = R.mipmap.ic_launcher_red_round,
        launcherAlias = "LauncherRed",
    ),
    Yellow(
        key = "yellow",
        label = R.string.variant_yellow,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Yellow,
        accentColor = R.color.accentYellow,
        fillColor = R.color.fillYellow,
        icon = R.mipmap.ic_launcher_yellow_round,
        launcherAlias = "LauncherYellow",
    ),
    White(
        key = "white",
        label = R.string.variant_white,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_White,
        accentColor = R.color.accentWhite,
        fillColor = R.color.fillWhite,
        icon = R.mipmap.ic_launcher_white_round,
        launcherAlias = "LauncherWhite",
    ),
    ;

    companion object {
        /** The variant the app ships with: the only launcher alias enabled in the manifest. */
        val Default = CyanMagenta

        fun fromKey(key: String?): ToxiVariant = entries.firstOrNull { it.key == key } ?: Default
    }
}

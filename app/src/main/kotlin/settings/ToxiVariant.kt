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
 */
enum class ToxiVariant(
    val key: String,
    @StringRes val label: Int,
    @StyleRes val accentOverlay: Int,
    @ColorRes val accentColor: Int,
    @DrawableRes val icon: Int,
    val launcherAlias: String,
    /** Second colour for brand gradients; the accent itself for the single-colour variants. */
    @ColorRes val secondaryColor: Int = accentColor,
) {
    CyanMagenta(
        key = "cyanmagenta",
        label = R.string.variant_cyanmagenta,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_CyanMagenta,
        accentColor = R.color.accentCyanMagenta,
        icon = R.mipmap.ic_launcher_cyanmagenta_round,
        launcherAlias = "LauncherCyanMagenta",
        secondaryColor = R.color.accentCyanMagentaSecondary,
    ),
    Cyan(
        key = "cyan",
        label = R.string.variant_cyan,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Cyan,
        accentColor = R.color.accentCyan,
        icon = R.mipmap.ic_launcher_cyan_round,
        launcherAlias = "LauncherCyan",
    ),
    Violet(
        key = "violet",
        label = R.string.variant_violet,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Violet,
        accentColor = R.color.accentViolet,
        icon = R.mipmap.ic_launcher_violet_round,
        launcherAlias = "LauncherViolet",
    ),
    Green(
        key = "green",
        label = R.string.variant_green,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Green,
        accentColor = R.color.accentGreen,
        icon = R.mipmap.ic_launcher_green_round,
        launcherAlias = "LauncherGreen",
    ),
    Blue(
        key = "blue",
        label = R.string.variant_blue,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Blue,
        accentColor = R.color.accentBlue,
        icon = R.mipmap.ic_launcher_blue_round,
        launcherAlias = "LauncherBlue",
    ),
    Magenta(
        key = "magenta",
        label = R.string.variant_magenta,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Magenta,
        accentColor = R.color.accentMagenta,
        icon = R.mipmap.ic_launcher_magenta_round,
        launcherAlias = "LauncherMagenta",
    ),
    Red(
        key = "red",
        label = R.string.variant_red,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Red,
        accentColor = R.color.accentRed,
        icon = R.mipmap.ic_launcher_red_round,
        launcherAlias = "LauncherRed",
    ),
    Yellow(
        key = "yellow",
        label = R.string.variant_yellow,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_Yellow,
        accentColor = R.color.accentYellow,
        icon = R.mipmap.ic_launcher_yellow_round,
        launcherAlias = "LauncherYellow",
    ),
    White(
        key = "white",
        label = R.string.variant_white,
        accentOverlay = R.style.ThemeOverlay_Toxi_Accent_White,
        accentColor = R.color.accentWhite,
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

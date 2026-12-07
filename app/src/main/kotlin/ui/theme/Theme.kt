// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import android.content.res.Configuration
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import im.toxi.app.settings.ToxiVariant

/** The variant whose colours the current screen uses (e.g. for the brand mark). */
val LocalToxiVariant = staticCompositionLocalOf { ToxiVariant.Default }

/**
 * Root of every Compose screen. Day or night follows the configuration,
 * which AppCompat sets from the theme setting. Provides the Material
 * colour scheme, the Toxi colour roles (`MaterialTheme.toxiColors`), the
 * variant and whether animations are turned off.
 */
@Composable
fun ToxiTheme(variant: ToxiVariant = ToxiVariant.Default, content: @Composable () -> Unit) {
    val configuration = LocalConfiguration.current
    val dark = (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    val resolver = LocalContext.current.contentResolver
    val reduceMotion = remember(resolver) {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    CompositionLocalProvider(
        LocalReduceMotion provides reduceMotion,
        LocalToxiVariant provides variant,
        LocalToxiColors provides toxiColors(variant),
    ) {
        MaterialTheme(
            colorScheme = toxiColorScheme(variant, dark),
            typography = ToxiTypography,
            shapes = ToxiShapes,
            content = content,
        )
    }
}

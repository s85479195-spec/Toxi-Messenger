// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.theme.LocalToxiVariant

/**
 * The brand mark of a variant for use inside the app: the paper bag, its
 * glitch streaks and the wordmark as a cutout on transparency, with a thin
 * night-coloured contour so that it reads on a light background as well as on
 * a dark one. All nine have the same canvas (358 x 358 px) with the artwork on
 * the same spot, so they can be swapped without a jump.
 *
 * The launcher icons (`R.mipmap.ic_launcher_*`, [ToxiVariant.icon]) carry an
 * opaque background for the launcher's mask and are not meant for the UI.
 */
@DrawableRes
fun brandMarkOf(variant: ToxiVariant): Int = when (variant) {
    ToxiVariant.CyanMagenta -> R.drawable.brand_cyanmagenta
    ToxiVariant.Cyan -> R.drawable.brand_cyan
    ToxiVariant.Violet -> R.drawable.brand_violet
    ToxiVariant.Green -> R.drawable.brand_green
    ToxiVariant.Blue -> R.drawable.brand_blue
    ToxiVariant.Magenta -> R.drawable.brand_magenta
    ToxiVariant.Red -> R.drawable.brand_red
    ToxiVariant.Yellow -> R.drawable.brand_yellow
    ToxiVariant.White -> R.drawable.brand_white
}

/**
 * The largest size at which [BrandMark] is still sharp. The artwork exists
 * only as a 358 px raster: that is one image pixel per screen pixel at 119 dp
 * on an xxhdpi screen, and enlarged by a third at this size on an xxxhdpi one,
 * which still looks clean. Beyond it the edges turn soft.
 */
val BrandMarkMaxSize: Dp = 120.dp

/**
 * The brand mark of the current variant, without any tile or background;
 * decorative (no content description). Keep [size] at or below [BrandMarkMaxSize].
 */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 96.dp) {
    Image(
        painter = painterResource(brandMarkOf(LocalToxiVariant.current)),
        contentDescription = null,
        modifier = modifier.size(size),
    )
}

/**
 * The brand glow for brand moments only (splash, onboarding, calls, empty
 * states): the variant's two colours fading into the background.
 */
@Composable
fun Modifier.brandGlow(): Modifier {
    val scheme = MaterialTheme.colorScheme
    return background(
        Brush.verticalGradient(
            0f to scheme.primary.copy(alpha = 0.18f),
            0.35f to scheme.secondary.copy(alpha = 0.08f),
            0.7f to Color.Transparent,
        ),
    )
}

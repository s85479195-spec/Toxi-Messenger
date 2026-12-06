// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import im.toxi.app.ui.theme.LocalToxiVariant

/** The app icon of the current variant; decorative (no content description). */
@Composable
fun BrandMark(modifier: Modifier = Modifier, size: Dp = 96.dp) {
    val context = LocalContext.current
    val icon = LocalToxiVariant.current.icon
    val px = with(LocalDensity.current) { size.roundToPx() }
    val bitmap = remember(context, icon, px) {
        // The launcher icons are adaptive icons (XML) from API 26, which painterResource cannot load.
        checkNotNull(ContextCompat.getDrawable(context, icon)).toBitmap(px, px).asImageBitmap()
    }
    Image(bitmap, contentDescription = null, modifier = modifier.size(size))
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

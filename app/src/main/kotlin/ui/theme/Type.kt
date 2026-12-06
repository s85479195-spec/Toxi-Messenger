// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import im.toxi.app.R

/** Inter for everything that is read (SIL OFL 1.1, bundled; see branding/make_fonts.py). */
val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
    Font(R.font.inter_semibold, FontWeight.SemiBold),
    Font(R.font.inter_bold, FontWeight.Bold),
)

/** Space Grotesk for headlines and brand moments (SIL OFL 1.1, bundled). */
val SpaceGrotesk = FontFamily(
    Font(R.font.space_grotesk_medium, FontWeight.Medium),
    Font(R.font.space_grotesk_bold, FontWeight.Bold),
)

/** Material 3 type scale with the Toxi faces; sizes and line heights stay Material's. */
val ToxiTypography: Typography = Typography().run {
    copy(
        displayLarge = displayLarge.copy(
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.02).em,
        ),
        displayMedium = displayMedium.copy(
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.02).em,
        ),
        displaySmall = displaySmall.copy(
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.01).em,
        ),
        headlineLarge = headlineLarge.copy(
            fontFamily = SpaceGrotesk,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.01).em,
        ),
        headlineMedium = headlineMedium.copy(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontFamily = SpaceGrotesk, fontWeight = FontWeight.Medium),
        titleLarge = titleLarge.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontFamily = Inter),
        bodyMedium = bodyMedium.copy(fontFamily = Inter),
        bodySmall = bodySmall.copy(fontFamily = Inter),
        labelLarge = labelLarge.copy(fontFamily = Inter, fontWeight = FontWeight.SemiBold),
        labelMedium = labelMedium.copy(fontFamily = Inter, fontWeight = FontWeight.Medium),
        labelSmall = labelSmall.copy(fontFamily = Inter, fontWeight = FontWeight.Medium),
    )
}

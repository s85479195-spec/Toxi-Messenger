// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Spacing on a 4 dp grid. */
@Immutable
object Spacing {
    val xxs: Dp = 2.dp
    val xs: Dp = 4.dp
    val s: Dp = 8.dp
    val m: Dp = 12.dp
    val l: Dp = 16.dp
    val xl: Dp = 24.dp
    val xxl: Dp = 32.dp
    val xxxl: Dp = 48.dp

    /** Minimum size of anything that can be touched. */
    val touchTarget: Dp = 48.dp
}

/** Corner radii: small controls, cards and bubbles, sheets. */
@Immutable
object Radius {
    val s: Dp = 8.dp
    val m: Dp = 16.dp
    val l: Dp = 28.dp

    /**
     * Buttons are rounded rectangles, not pills: on the concept boards the corner radius is
     * 0.29 to 0.35 of the button's height, which is 16 dp for the 52 dp buttons ...
     */
    val button: Dp = 16.dp

    /** ... and 14 dp for the square 48 dp icon buttons. */
    val iconButton: Dp = 14.dp

    /** The tighter corner of a message bubble where it joins the next one from the same sender. */
    val bubbleJoin: Dp = 4.dp
}

val ToxiShapes = Shapes(
    extraSmall = RoundedCornerShape(Radius.s / 2),
    small = RoundedCornerShape(Radius.s),
    medium = RoundedCornerShape(Radius.m),
    large = RoundedCornerShape(Radius.l),
    extraLarge = RoundedCornerShape(Radius.l),
)

/** Durations and easing. Every animation also checks [LocalReduceMotion]. */
@Immutable
object Motion {
    const val SHORT = 150
    const val MEDIUM = 250
    const val LONG = 400

    /** Decelerating curve for things entering the screen. */
    val emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Standard curve for things moving on the screen. */
    val standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)
}

/** True when the user turned animations off (system animator duration scale 0). */
val LocalReduceMotion = staticCompositionLocalOf { false }

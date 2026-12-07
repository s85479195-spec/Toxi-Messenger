// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import im.toxi.app.R

/**
 * The raster pieces of the owner's artwork, cut out of the concept board by
 * `branding/make_mascots.py` (see `branding/MASCOTS.md`). All are cutouts on
 * real transparency that sit on the night background and on white alike.
 *
 * They are small: the board gives each piece 110 to 340 pixels, so a piece
 * is never drawn larger than [maxSize]. For large art (the picture of an
 * empty, offline or error state) use [Baghead], which is drawn in code,
 * stays sharp at any size and takes the theme's accent colours. Use these
 * pieces where the owner's own drawing matters and the size is small:
 * stickers, list-sized illustrations, the logo.
 *
 * [widthPx] and [heightPx] are the pixel size of the file.
 */
enum class MascotArt(@param:DrawableRes val drawable: Int, val widthPx: Int, val heightPx: Int) {
    /** Bag and wordmark on its black plate. About screen, splash, first run. */
    LogoPrimary(R.drawable.logo_primary, 337, 291),

    /** The bag alone with a sticker outline. Brand moments where the launcher icon's tile is not wanted. */
    LogoSymbol(R.drawable.logo_symbol, 238, 207),

    /** The word TOXI alone: white letters on a black contour. Headers of brand screens. */
    LogoWordmark(R.drawable.logo_wordmark, 314, 120),

    /** Typing at a laptop. First run: creating or importing a profile. */
    Laptop(R.drawable.mascot_laptop, 189, 168),

    /** A speech bubble with dots above the bag. Empty chat list, an empty conversation. */
    Chat(R.drawable.mascot_chat, 144, 170),

    /** Asleep on a cushion. Offline, not connected to the Tox network. */
    Sleeping(R.drawable.mascot_sleeping, 158, 166),

    /** Looking out of an open box. Nothing here yet: no contacts, no files, no requests. */
    Box(R.drawable.mascot_box, 122, 166),

    /** Seen through a magnifying glass. No search result. */
    Search(R.drawable.mascot_search, 132, 138),

    /** Sticker: the plain bag. */
    StickerNeutral(R.drawable.sticker_neutral, 140, 119),

    /** Sticker: smiling eyes. Success. */
    StickerHappy(R.drawable.sticker_happy, 128, 125),

    /** Sticker: angry. */
    StickerAngry(R.drawable.sticker_angry, 124, 118),

    /** Sticker: pixel sunglasses. */
    StickerCool(R.drawable.sticker_cool, 136, 116),

    /** Sticker: heart eyes. */
    StickerLove(R.drawable.sticker_love, 123, 109),

    /** Sticker: crying. */
    StickerCrying(R.drawable.sticker_crying, 113, 110),

    /** Sticker: an exclamation mark. */
    StickerSurprised(R.drawable.sticker_surprised, 111, 118),

    /** Sticker: a question mark. Unknown, nothing found. */
    StickerThinking(R.drawable.sticker_thinking, 121, 128),

    /** Sticker: crossed eyes. An error. */
    StickerDizzy(R.drawable.sticker_dizzy, 114, 109),

    /** Sticker: star eyes. */
    StickerExcited(R.drawable.sticker_excited, 122, 119),

    /** Sticker: a sweat drop. */
    StickerSad(R.drawable.sticker_sad, 116, 118),
    ;

    /**
     * The largest size of the longer side at which the piece stays sharp:
     * 1.5 times its pixels on an xxhdpi screen (3 pixels per dp).
     */
    val maxSize: Dp get() = (maxOf(widthPx, heightPx) * MAX_UPSCALE / REFERENCE_DENSITY).dp

    /** The size the piece is drawn at when [requested] is asked for its longer side: never above [maxSize]. */
    fun sizeFor(requested: Dp): DpSize {
        val longer = minOf(requested, maxSize)
        val shorter = longer * (minOf(widthPx, heightPx).toFloat() / maxOf(widthPx, heightPx))
        return if (widthPx >= heightPx) DpSize(longer, shorter) else DpSize(shorter, longer)
    }

    private companion object {
        const val MAX_UPSCALE = 1.5f
        const val REFERENCE_DENSITY = 3f
    }
}

/**
 * Draws [art] with its longer side [size] long, but never larger than
 * [MascotArt.maxSize]: ask for more and it stays at that limit (use
 * [Baghead] where the art has to be bigger). The piece keeps its
 * proportions and is not mirrored in right-to-left layouts.
 *
 * It is decoration by default; pass [contentDescription] where the picture
 * stands alone, for example a sticker sent in a chat.
 */
@Composable
fun Mascot(art: MascotArt, modifier: Modifier = Modifier, size: Dp = art.maxSize, contentDescription: String? = null) {
    Image(
        painterResource(art.drawable),
        contentDescription = contentDescription,
        modifier = modifier.size(art.sizeFor(size)),
        contentScale = ContentScale.Fit,
    )
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import im.toxi.app.R
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors

/** The largest number a count badge spells out. */
const val BADGE_MAX = 99

/** What a count badge shows: the number, or "99+" above [BADGE_MAX]. */
fun badgeText(count: Int): String = if (count > BADGE_MAX) "$BADGE_MAX+" else count.toString()

/**
 * A count on a pill in the fill colour, e.g. unread messages. Shows
 * nothing for zero or less. It is announced as [contentDescription]; pass
 * one that says what is counted ("3 unread messages"). Without it the
 * number itself is read, and "More than 99" above the cap.
 */
@Composable
fun CountBadge(count: Int, modifier: Modifier = Modifier, contentDescription: String? = null) {
    if (count <= 0) return
    val colors = MaterialTheme.toxiColors
    val spoken = contentDescription
        ?: if (count > BADGE_MAX) stringResource(R.string.tokens_badge_more_than, BADGE_MAX) else count.toString()
    Surface(
        shape = CircleShape,
        color = colors.fill,
        contentColor = colors.onFill,
        modifier = modifier.clearAndSetSemantics { this.contentDescription = spoken },
    ) {
        Box(
            Modifier.defaultMinSize(minWidth = 22.dp, minHeight = 22.dp).padding(horizontal = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(badgeText(count), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
        }
    }
}

/** Which colour a [LabelBadge] is drawn in. The word carries the meaning, the colour only sorts. */
enum class BadgeTone { Accent, Second, Highlight, Neutral }

/**
 * A short word in an outlined pill, like "NEW" or "BETA" on the concept
 * boards. It is real text: it scales with the font size, can be
 * translated and is read out as written.
 */
@Composable
fun LabelBadge(text: String, modifier: Modifier = Modifier, tone: BadgeTone = BadgeTone.Second) {
    val color = when (tone) {
        BadgeTone.Accent -> MaterialTheme.toxiColors.accent
        BadgeTone.Second -> MaterialTheme.toxiColors.second
        BadgeTone.Highlight -> MaterialTheme.toxiColors.highlight
        BadgeTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = color,
        border = BorderStroke(1.5.dp, color),
        modifier = modifier,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.06.em,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = Spacing.s, vertical = Spacing.xxs),
        )
    }
}

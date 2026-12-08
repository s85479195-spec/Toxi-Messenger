// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import kotlin.math.max

/**
 * Shown where a list has nothing in it yet: what is missing and, if there
 * is one, the action that fills it.
 */
@Composable
fun EmptyState(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    art: @Composable (() -> Unit)? = null,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.xxl, vertical = Spacing.xxxl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        art?.invoke()
        Text(title, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            body,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        action?.let { (label, onClick) -> PrimaryButton(label, onClick, Modifier.padding(top = Spacing.s)) }
    }
}

/** What a [Banner] is about; it sets the colour of its edge. The text says what is the matter. */
enum class BannerTone { Info, Warning, Error }

/**
 * A line across the screen about the state of the app, e.g. "Not
 * connected" while Tox has no connection, with an optional [action]
 * ("Retry"). It stays as long as the state lasts; for things that happen
 * once, use a snackbar. Screen readers announce it when it appears.
 * [icon] is a decoration in front of the text. [dismiss] (what the close button does, for screen readers,
 * and what happens) puts away a note the user may decline, such as a recommendation.
 */
@Composable
fun Banner(
    text: String,
    modifier: Modifier = Modifier,
    tone: BannerTone = BannerTone.Info,
    icon: Painter? = null,
    action: Pair<String, () -> Unit>? = null,
    dismiss: Pair<String, () -> Unit>? = null,
) {
    val edge = when (tone) {
        BannerTone.Info -> MaterialTheme.toxiColors.second
        BannerTone.Warning -> MaterialTheme.toxiColors.away
        BannerTone.Error -> MaterialTheme.colorScheme.error
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(Modifier.height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.fillMaxHeight().width(Spacing.xs).background(edge))
            if (icon != null) {
                Icon(icon, contentDescription = null, modifier = Modifier.padding(start = Spacing.m).size(Spacing.xl))
            }
            val message = Modifier.padding(horizontal = Spacing.m, vertical = Spacing.m)
            if (action == null) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).then(message))
            } else {
                MessageAndAction(Modifier.weight(1f)) {
                    Text(text, style = MaterialTheme.typography.bodyMedium, modifier = message)
                    QuietButton(action.first, action.second, Modifier.padding(end = Spacing.xs))
                }
            }
            if (dismiss != null) {
                PlainIconButton(ToxiIcons.Close, dismiss.first, dismiss.second, Modifier.padding(end = Spacing.xs))
            }
        }
    }
}

/**
 * The message and the button of a [Banner] side by side while the message keeps room for its words,
 * otherwise the button under it at the end: with a large font on a narrow screen the button would leave
 * the message a column of broken words. [content] is the message, then the button.
 */
@Composable
private fun MessageAndAction(modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val (message, button) = measurables
        val buttonWidth = button.maxIntrinsicWidth(Constraints.Infinity)
        val messageWidth = message.maxIntrinsicWidth(Constraints.Infinity)
        val width = if (constraints.hasBoundedWidth) constraints.maxWidth else messageWidth + buttonWidth
        val beside = width - buttonWidth
        val sideBySide = beside >= messageWidth ||
            beside >= max(message.minIntrinsicWidth(Constraints.Infinity), width / 2)
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        fun fit(height: Int) = height.coerceIn(constraints.minHeight, constraints.maxHeight)
        if (sideBySide) {
            val buttonPlaced = button.measure(loose.copy(maxWidth = buttonWidth))
            val messagePlaced = message.measure(loose.copy(minWidth = beside, maxWidth = beside))
            val height = fit(max(messagePlaced.height, buttonPlaced.height))
            layout(width, height) {
                messagePlaced.placeRelative(0, (height - messagePlaced.height) / 2)
                buttonPlaced.placeRelative(beside, (height - buttonPlaced.height) / 2)
            }
        } else {
            val messagePlaced = message.measure(loose.copy(minWidth = width, maxWidth = width))
            val buttonPlaced = button.measure(loose.copy(maxWidth = width))
            val height = fit(messagePlaced.height + buttonPlaced.height)
            layout(width, height) {
                messagePlaced.placeRelative(0, 0)
                buttonPlaced.placeRelative(width - buttonPlaced.width, messagePlaced.height)
            }
        }
    }
}

/**
 * Placeholder block for content that is really being waited for (not for
 * local data that loads instantly). Pulses gently unless animations are off;
 * hidden from accessibility services.
 */
@Composable
fun Skeleton(modifier: Modifier, shape: Shape = MaterialTheme.shapes.small) {
    val alpha = if (LocalReduceMotion.current) {
        0.6f
    } else {
        rememberInfiniteTransition(label = "skeleton").animateFloat(
            initialValue = 0.35f,
            targetValue = 0.75f,
            animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Reverse),
            label = "skeleton-alpha",
        ).value
    }
    Box(
        modifier
            .clearAndSetSemantics {}
            .graphicsLayer { this.alpha = alpha }
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    )
}

/** A conversation row while it loads: avatar circle and two text lines. */
@Composable
fun ConversationSkeleton(modifier: Modifier = Modifier) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Skeleton(Modifier.size(48.dp), CircleShape)
        Column(
            Modifier.padding(start = Spacing.l).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Skeleton(Modifier.fillMaxWidth(0.45f).height(14.dp))
            Skeleton(Modifier.fillMaxWidth(0.8f).height(12.dp))
        }
    }
}

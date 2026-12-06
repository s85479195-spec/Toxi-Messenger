// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors

private val ButtonHeight = 52.dp
private val ButtonPadding = PaddingValues(horizontal = Spacing.xl, vertical = Spacing.m)
private val ButtonShape = RoundedCornerShape(Radius.button)
private val IconButtonShape = RoundedCornerShape(Radius.iconButton)
private val ButtonIconSize = 20.dp
private const val DISABLED_CONTAINER = 0.12f
private const val DISABLED_CONTENT = 0.38f

/**
 * The one main action of a screen: filled with the variant's fill colour,
 * like "Primary Button" on the concept boards. [icon] is a decoration in
 * front of the label; the label alone must name the action.
 */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingDescription: String? = null,
    icon: Painter? = null,
) {
    val colors = MaterialTheme.toxiColors
    val onSurface = MaterialTheme.colorScheme.onSurface
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = colors.fill,
            contentColor = colors.onFill,
            // While loading the button cannot be pressed but keeps its colour, so it does not look unavailable.
            disabledContainerColor = if (loading) colors.fill else onSurface.copy(alpha = DISABLED_CONTAINER),
            disabledContentColor = if (loading) colors.onFill else onSurface.copy(alpha = DISABLED_CONTENT),
        ),
        contentPadding = ButtonPadding,
        modifier = modifier
            .defaultMinSize(minHeight = ButtonHeight)
            .semantics { if (loading && loadingDescription != null) stateDescription = loadingDescription },
    ) { ButtonContent(text, icon, loading) }
}

/**
 * Secondary actions next to a primary one: an outline in the accent on
 * whatever surface it stands on, like "Secondary" on the concept boards.
 */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    icon: Painter? = null,
) {
    val active = enabled && !loading
    val onSurface = MaterialTheme.colorScheme.onSurface
    OutlinedButton(
        onClick = onClick,
        enabled = active,
        shape = ButtonShape,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = onSurface,
            disabledContentColor = onSurface.copy(alpha = if (loading) 1f else DISABLED_CONTENT),
        ),
        border = BorderStroke(
            1.5.dp,
            if (enabled) MaterialTheme.toxiColors.accent else onSurface.copy(alpha = DISABLED_CONTAINER),
        ),
        contentPadding = ButtonPadding,
        modifier = modifier.defaultMinSize(minHeight = ButtonHeight),
    ) { ButtonContent(text, icon, loading) }
}

/**
 * A neutral action on a raised surface, like "Ghost" on the concept
 * boards: for actions that should be buttons but not compete with the
 * primary and secondary ones, e.g. "Copy" next to a Tox ID.
 */
@Composable
fun GhostButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    val scheme = MaterialTheme.colorScheme
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = scheme.surfaceContainerHighest,
            contentColor = scheme.onSurface,
            disabledContainerColor = scheme.onSurface.copy(alpha = DISABLED_CONTAINER),
            disabledContentColor = scheme.onSurface.copy(alpha = DISABLED_CONTENT),
        ),
        // The hairline keeps the button visible on a surface of its own colour.
        border = BorderStroke(1.dp, scheme.outlineVariant),
        contentPadding = ButtonPadding,
        modifier = modifier.defaultMinSize(minHeight = ButtonHeight),
    ) { ButtonContent(text, icon, loading = false) }
}

/** Low-emphasis actions, e.g. "Skip" or "Learn more": text in the accent, no container. */
@Composable
fun QuietButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: Painter? = null,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = ButtonShape,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.toxiColors.accent),
        modifier = modifier.defaultMinSize(minHeight = Spacing.touchTarget),
    ) { ButtonContent(text, icon, loading = false) }
}

/**
 * A square button with only an icon, filled with the fill colour: the
 * send button of the concept boards. 48 dp, so it is its own touch target.
 * [contentDescription] names the action for screen readers.
 */
@Composable
fun PrimaryIconButton(
    icon: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.toxiColors
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        shape = IconButtonShape,
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = colors.fill, contentColor = colors.onFill),
        modifier = modifier.size(Spacing.touchTarget),
    ) { Icon(icon, contentDescription, Modifier.size(Spacing.xl)) }
}

/**
 * An icon that can be pressed, drawn plain: no tile behind it, in the
 * colour of the text around it. The touch target is 48 dp all the same.
 * With [tile] it stands on a raised square like the plus button of the
 * concept boards; use that only where the icon would otherwise float
 * without context, e.g. next to a text input.
 */
@Composable
fun PlainIconButton(
    icon: Painter,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    tile: Boolean = false,
    tint: Color = LocalContentColor.current,
) {
    val scheme = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        enabled = enabled,
        shape = IconButtonShape,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (tile) scheme.surfaceContainerHighest else Color.Transparent,
            contentColor = tint,
            disabledContainerColor = if (tile) scheme.onSurface.copy(alpha = DISABLED_CONTAINER) else Color.Transparent,
        ),
        modifier = modifier.size(Spacing.touchTarget),
    ) { Icon(icon, contentDescription, Modifier.size(Spacing.xl)) }
}

/**
 * Icon and label of a button. While loading both stay in place but
 * invisible under the spinner, so the button keeps its size.
 */
@Composable
private fun ButtonContent(text: String, icon: Painter?, loading: Boolean) {
    Box(contentAlignment = Alignment.Center) {
        Row(
            Modifier.alpha(if (loading) 0f else 1f),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonIconSize))
            Text(text, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
        if (loading) {
            // In the colour of the label: the brand gradient would vanish on a button filled with it.
            val content = LocalContentColor.current
            LoadingRing(size = 22.dp, contentDescription = null, colors = listOf(content, content))
        }
    }
}

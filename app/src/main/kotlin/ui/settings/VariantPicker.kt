// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.brandMarkOf
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing

private val MarkSize = 56.dp
private val SwatchSize = 40.dp
private val MinItemWidth = 104.dp
private val CheckSize = 16.dp

/**
 * The nine variants to choose one from, each as [mark] over its colour
 * name, in as many columns as fit. The whole item is the touch target and
 * is announced as a radio button. The selected one has a tick in front of
 * its name, which is also set in a heavier weight; [mark] gets told as
 * well. Selecting the one that is selected already does nothing.
 */
@Composable
internal fun VariantPicker(
    selected: ToxiVariant,
    onSelect: (ToxiVariant) -> Unit,
    tagPrefix: String,
    modifier: Modifier = Modifier,
    mark: @Composable (variant: ToxiVariant, selected: Boolean) -> Unit,
) {
    val haptics = rememberHaptics()
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = Spacing.s).padding(bottom = Spacing.m)) {
        // Wider items for larger fonts, so that the names keep their room; half as fast as
        // the font grows, as the names may then take a second line.
        val minWidth = MinItemWidth * (1f + (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f) / 2)
        val columns = (maxWidth / minWidth).toInt().coerceIn(1, ToxiVariant.entries.size)
        val itemWidth = maxWidth / columns
        Column(Modifier.selectableGroup()) {
            for (row in ToxiVariant.entries.chunked(columns)) {
                Row {
                    for (variant in row) {
                        val isSelected = variant == selected
                        Column(
                            Modifier
                                .width(itemWidth)
                                .clip(MaterialTheme.shapes.small)
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        if (!isSelected) {
                                            haptics.toggle(true)
                                            onSelect(variant)
                                        }
                                    },
                                )
                                .testTag(tagPrefix + variant.key)
                                .padding(horizontal = Spacing.xs, vertical = Spacing.s),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            Box(Modifier.size(MarkSize), contentAlignment = Alignment.Center) {
                                mark(variant, isSelected)
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(Spacing.xxs),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (isSelected) {
                                    Icon(
                                        ToxiIcons.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(CheckSize),
                                    )
                                }
                                Text(
                                    variantLabel(variant),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.onSurface
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The colour name of [variant] as the pickers show it: a name with a hyphen
 * ("Cyan-magenta") may break after the hyphen instead of inside a word.
 */
@Composable
internal fun variantLabel(variant: ToxiVariant): String = stringResource(variant.label).replace("-", "-\u200B")

/**
 * A variant as a colour: a disc in what the variant fills buttons with,
 * running in from its second colour where it has one. The selected one has
 * a ring around it.
 */
@Composable
internal fun AccentSwatch(variant: ToxiVariant, selected: Boolean) {
    val fill = colorResource(variant.fillColor)
    val second = colorResource(variant.secondaryColor)
    val two = variant.secondaryColor != variant.accentColor
    Box(
        Modifier
            .size(MarkSize)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                } else {
                    Modifier
                },
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(SwatchSize)
                .background(Brush.linearGradient(listOf(if (two) second else fill, fill)), CircleShape)
                // Keeps a swatch visible that is close to the colour of the surface.
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
    }
}

/** A variant as the launcher icon's artwork: the brand mark, plain, at a size where the bag and its colours read. */
@Composable
internal fun IconMark(variant: ToxiVariant, @Suppress("UNUSED_PARAMETER") selected: Boolean) {
    Image(painterResource(brandMarkOf(variant)), contentDescription = null, modifier = Modifier.size(MarkSize))
}

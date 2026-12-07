// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection

/** [value] in groups of [groupSize] characters with a space between them, for reading and comparing. */
fun groupKey(value: String, groupSize: Int = 4): String = value.chunked(groupSize).joinToString(" ")

/**
 * A Tox ID or a public key: hexadecimal text in groups of four, in a
 * monospace face, so the groups stand below each other and two keys can
 * be compared by eye. Lines break only between groups. Hex runs from left
 * to right in every language.
 *
 * The groups are for reading only: copy and share the plain [value].
 */
@Composable
fun KeyText(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodyLarge,
    color: Color = MaterialTheme.colorScheme.onSurface,
) {
    Text(
        groupKey(value),
        modifier = modifier,
        color = color,
        style = style.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
    )
}

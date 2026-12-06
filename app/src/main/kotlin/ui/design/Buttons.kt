// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import im.toxi.app.ui.theme.Spacing

private val ButtonHeight = 52.dp
private val ButtonPadding = PaddingValues(horizontal = Spacing.xl, vertical = Spacing.m)

/** The one main action of a screen: filled with the accent colour. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    loadingDescription: String? = null,
) {
    // While loading the button cannot be pressed but keeps its colour, so it does not look unavailable.
    val colors = if (loading) {
        ButtonDefaults.buttonColors(
            disabledContainerColor = MaterialTheme.colorScheme.primary,
            disabledContentColor = MaterialTheme.colorScheme.onPrimary,
        )
    } else {
        ButtonDefaults.buttonColors()
    }
    Button(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.medium,
        colors = colors,
        contentPadding = ButtonPadding,
        modifier = modifier
            .defaultMinSize(minHeight = ButtonHeight)
            .semantics { if (loading && loadingDescription != null) stateDescription = loadingDescription },
    ) { ButtonContent(text, loading, MaterialTheme.colorScheme.onPrimary) }
}

/** Secondary actions next to a primary one. */
@Composable
fun SecondaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    FilledTonalButton(
        onClick = onClick,
        enabled = enabled && !loading,
        shape = MaterialTheme.shapes.medium,
        contentPadding = ButtonPadding,
        modifier = modifier.defaultMinSize(minHeight = ButtonHeight),
    ) { ButtonContent(text, loading, MaterialTheme.colorScheme.onSecondaryContainer) }
}

/** Low-emphasis actions, e.g. "Skip" or "Learn more". */
@Composable
fun QuietButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.defaultMinSize(minHeight = Spacing.touchTarget),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** Keeps the button's size while loading by drawing the label invisibly under the spinner. */
@Composable
private fun ButtonContent(text: String, loading: Boolean, spinner: Color) {
    Box(contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, modifier = Modifier.alpha(if (loading) 0f else 1f))
        if (loading) CircularProgressIndicator(color = spinner, strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
    }
}

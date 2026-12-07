// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import im.toxi.app.ui.theme.toxiColors

/**
 * Switch in the fill colour with the thumb in the colour for content on
 * it, as on the concept boards. On and off also differ by the position
 * and size of the thumb. Changing it gives the toggle haptic.
 *
 * Pass `null` as [onCheckedChange] when a whole row does the toggling
 * (see [SwitchRow]); then the switch only shows the state.
 */
@Composable
fun ToxiSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.toxiColors
    val haptics = rememberHaptics()
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change ->
            {
                haptics.toggle(it)
                change(it)
            }
        },
        enabled = enabled,
        colors = SwitchDefaults.colors(
            checkedThumbColor = colors.onFill,
            checkedTrackColor = colors.fill,
            checkedBorderColor = Color.Transparent,
            uncheckedThumbColor = MaterialTheme.colorScheme.outline,
            uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            uncheckedBorderColor = MaterialTheme.colorScheme.outline,
        ),
        modifier = modifier,
    )
}

/** Checkbox in the fill colour; the tick, not the colour, shows that it is checked. */
@Composable
fun ToxiCheckbox(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.toxiColors
    val haptics = rememberHaptics()
    Checkbox(
        checked = checked,
        onCheckedChange = onCheckedChange?.let { change ->
            {
                haptics.toggle(it)
                change(it)
            }
        },
        enabled = enabled,
        colors = CheckboxDefaults.colors(
            checkedColor = colors.fill,
            checkmarkColor = colors.onFill,
            uncheckedColor = MaterialTheme.colorScheme.outline,
        ),
        modifier = modifier,
    )
}

/** Radio button in the fill colour; the dot, not the colour, shows which one is selected. */
@Composable
fun ToxiRadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true) {
    RadioButton(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        colors = RadioButtonDefaults.colors(
            selectedColor = MaterialTheme.toxiColors.fill,
            unselectedColor = MaterialTheme.colorScheme.outline,
        ),
        modifier = modifier,
    )
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import im.toxi.app.R
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors

/** A titled group of rows on its own surface, e.g. a settings section. The title is a heading. */
@Composable
fun Section(title: String?, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.s)) {
        if (title != null) {
            Text(
                title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.toxiColors.accent,
                modifier = Modifier.padding(start = Spacing.l, bottom = Spacing.s).semantics { heading() },
            )
        }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(content = content)
        }
    }
}

/**
 * One line of a list or section: title, optional supporting text, optional
 * leading and trailing content. Clickable rows are announced as buttons.
 * A row that is not [enabled] is dimmed and does not react.
 */
@Composable
fun ListRow(
    title: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    leading: @Composable (() -> Unit)? = null,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
) {
    Row(
        modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = Spacing.touchTarget + Spacing.s)
            .then(
                if (onClick != null) {
                    Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(horizontal = Spacing.l, vertical = Spacing.m)
            .alpha(if (enabled) 1f else DISABLED_ROW_ALPHA),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.l),
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) {
                Text(
                    supporting,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        trailing?.invoke(this)
    }
}

private const val DISABLED_ROW_ALPHA = 0.38f

/**
 * A setting that is on or off. The whole row is the switch: it toggles
 * wherever it is touched, gives the toggle haptic and is announced once,
 * as a switch with its title, supporting text and state.
 */
@Composable
fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    leading: @Composable (() -> Unit)? = null,
) {
    val haptics = rememberHaptics()
    ListRow(
        title = title,
        modifier = modifier.toggleable(
            value = checked,
            enabled = enabled,
            role = Role.Switch,
            onValueChange = {
                haptics.toggle(it)
                onCheckedChange(it)
            },
        ),
        supporting = supporting,
        leading = leading,
        trailing = { ToxiSwitch(checked, onCheckedChange = null, enabled = enabled) },
        enabled = enabled,
    )
}

/**
 * One choice out of several. The whole row selects it and is announced as
 * a radio button. Put the rows of one question into a parent with
 * `Modifier.selectableGroup()`, so they are announced as a group.
 * [leading] is a decoration between the radio button and the title, e.g.
 * an icon or a colour swatch of the choice.
 */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    enabled: Boolean = true,
    leading: @Composable (() -> Unit)? = null,
) {
    val haptics = rememberHaptics()
    ListRow(
        title = title,
        modifier = modifier.selectable(
            selected = selected,
            enabled = enabled,
            role = Role.RadioButton,
            onClick = {
                if (!selected) haptics.toggle(true)
                onClick()
            },
        ),
        supporting = supporting,
        leading = {
            ToxiRadioButton(selected, onClick = null, enabled = enabled)
            leading?.invoke()
        },
        enabled = enabled,
    )
}

/**
 * Text input with a visible label and an optional error that replaces the
 * hint. Holds its text in a [TextFieldState], so the caller reads
 * `state.text` instead of tracking every change. With [onSubmit] the
 * keyboard's action key (Done, unless [keyboardOptions] names another
 * action) calls it instead of doing its default.
 */
@Composable
fun ToxiTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    inputTransformation: InputTransformation? = null,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    onSubmit: (() -> Unit)? = null,
) {
    OutlinedTextField(
        state = state,
        enabled = enabled,
        inputTransformation = inputTransformation,
        label = { Text(label) },
        supportingText = (error ?: hint)?.let { { Text(it) } },
        isError = error != null,
        lineLimits = lineLimits,
        keyboardOptions = if (onSubmit != null && keyboardOptions.imeAction == ImeAction.Unspecified) {
            keyboardOptions.copy(imeAction = ImeAction.Done)
        } else {
            keyboardOptions
        },
        onKeyboardAction = onSubmit?.let { submit -> KeyboardActionHandler { submit() } },
        shape = MaterialTheme.shapes.medium,
        colors = toxiTextFieldColors(),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Password input. The text is hidden and cannot be copied or cut out of the
 * field, and the keyboard is asked not to learn from it. With [onSubmit] the
 * keyboard's action key is "done" and calls it.
 */
@Composable
fun ToxiPasswordField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    hint: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    onSubmit: (() -> Unit)? = null,
) {
    OutlinedSecureTextField(
        state = state,
        enabled = enabled,
        label = { Text(label) },
        supportingText = (error ?: hint)?.let { { Text(it) } },
        isError = error != null,
        keyboardOptions = KeyboardOptions(
            keyboardType = KeyboardType.Password,
            autoCorrectEnabled = false,
            imeAction = if (onSubmit != null) ImeAction.Done else ImeAction.Unspecified,
        ),
        onKeyboardAction = onSubmit?.let { submit -> KeyboardActionHandler { submit() } },
        shape = MaterialTheme.shapes.medium,
        colors = toxiTextFieldColors(),
        modifier = modifier.fillMaxWidth(),
    )
}

/**
 * Text fields show focus in the second accent (cyan in the default
 * variant), with a thicker outline: focus is not shown by colour alone.
 */
@Composable
private fun toxiTextFieldColors(container: Color = Color.Transparent): TextFieldColors {
    val second = MaterialTheme.toxiColors.second
    return OutlinedTextFieldDefaults.colors(
        focusedBorderColor = second,
        focusedLabelColor = second,
        cursorColor = second,
        selectionColors = TextSelectionColors(handleColor = second, backgroundColor = second.copy(alpha = 0.35f)),
        focusedContainerColor = container,
        unfocusedContainerColor = container,
        disabledContainerColor = container,
        errorContainerColor = container,
    )
}

/**
 * The field a list is searched with: one line on a raised surface, with
 * the search action on the keyboard. [placeholder] says what is searched
 * ("Search contacts") and stays the field's name for screen readers when
 * text has been entered. [icon] is a decoration in front. Once there is
 * text, a button to clear it appears; [clearIcon] replaces the cross that
 * is drawn for it by default. [onSearch] is called for the keyboard's
 * search key; filter while typing by observing `state.text`.
 */
@Composable
fun SearchField(
    state: TextFieldState,
    placeholder: String,
    modifier: Modifier = Modifier,
    icon: Painter? = null,
    clearIcon: Painter? = null,
    onSearch: (() -> Unit)? = null,
) {
    OutlinedTextField(
        state = state,
        placeholder = { Text(placeholder) },
        leadingIcon = icon?.let { { Icon(it, contentDescription = null) } },
        trailingIcon = if (state.text.isNotEmpty()) {
            {
                PlainIconButton(
                    icon = clearIcon ?: rememberCrossPainter(),
                    contentDescription = stringResource(R.string.tokens_clear_text),
                    onClick = { state.clearText() },
                )
            }
        } else {
            null
        },
        lineLimits = TextFieldLineLimits.SingleLine,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        onKeyboardAction = { onSearch?.invoke() },
        shape = MaterialTheme.shapes.medium,
        colors = toxiTextFieldColors(MaterialTheme.colorScheme.surfaceContainer),
        modifier = modifier.fillMaxWidth().semantics { contentDescription = placeholder },
    )
}

/** A plain cross, drawn here so the search field needs no drawable of its own. */
@Composable
private fun rememberCrossPainter(): Painter = remember {
    object : Painter() {
        override val intrinsicSize = Size.Unspecified

        override fun DrawScope.onDraw() {
            val inset = size.minDimension * 0.25f
            val stroke = size.minDimension / 12
            // Black is replaced by the tint of the Icon that shows this painter.
            drawLine(Color.Black, Offset(inset, inset), Offset(size.width - inset, size.height - inset), stroke)
            drawLine(Color.Black, Offset(inset, size.height - inset), Offset(size.width - inset, inset), stroke)
        }
    }
}

/**
 * Keeps a text within [maxBytes] of UTF-8, the unit of Tox's length limits
 * (names, status messages, messages). Input beyond the limit is cut at a
 * whole character.
 */
fun maxUtf8Bytes(maxBytes: Int): InputTransformation = InputTransformation {
    val text = asCharSequence()
    var bytes = 0
    var end = 0
    while (end < text.length) {
        val codePoint = Character.codePointAt(text, end)
        val size = when {
            codePoint < 0x80 -> 1
            codePoint < 0x800 -> 2
            codePoint < 0x10000 -> 3
            else -> 4
        }
        if (bytes + size > maxBytes) break
        bytes += size
        end += Character.charCount(codePoint)
    }
    if (end < length) delete(end, length)
}

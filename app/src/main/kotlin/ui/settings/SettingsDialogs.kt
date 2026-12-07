// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import im.toxi.app.R
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.theme.Spacing

/**
 * Sets, changes or removes the password of the profile. It can be
 * confirmed when the current password is right (with no password there is
 * nothing to enter) and the new one was typed the same twice. Two empty
 * fields remove the password, which the confirm button then says.
 */
@Composable
internal fun PasswordDialog(
    hasPassword: Boolean,
    isCurrentPassword: (String) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (newPassword: String) -> Unit,
) {
    val current = rememberTextFieldState()
    val new = rememberTextFieldState()
    val repeated = rememberTextFieldState()
    val currentRight = isCurrentPassword(current.text.toString())
    val same = new.text.toString() == repeated.text.toString()
    val removing = hasPassword && new.text.isEmpty() && repeated.text.isEmpty()
    ToxiDialog(
        title = stringResource(
            if (hasPassword) R.string.pref_heading_change_password else R.string.settings_set_password,
        ),
        confirmText = stringResource(if (removing) R.string.settings_remove_password else R.string.confirm),
        onConfirm = { onConfirm(repeated.text.toString()) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
        confirmEnabled = currentRight && same && (hasPassword || new.text.isNotEmpty()),
        destructive = removing,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (hasPassword) {
                ToxiPasswordField(
                    current,
                    label = stringResource(R.string.pref_current_password),
                    error = if (!currentRight && current.text.isNotEmpty()) {
                        stringResource(R.string.incorrect_password)
                    } else {
                        null
                    },
                )
            }
            ToxiPasswordField(
                new,
                label = stringResource(R.string.pref_new_password),
                hint = if (hasPassword) stringResource(R.string.settings_password_remove_hint) else null,
            )
            ToxiPasswordField(
                repeated,
                label = stringResource(R.string.pref_confirm_password),
                error = if (!same && repeated.text.isNotEmpty()) {
                    stringResource(R.string.passwords_must_match)
                } else {
                    null
                },
            )
            if (removing && currentRight) {
                Text(
                    stringResource(R.string.settings_password_remove_warning),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private const val NOSPAM_DIGITS = 8
private const val HEX = 16

/** Upper-case hex digits only, eight at most. */
private val nospamInput = InputTransformation {
    val text = asCharSequence().toString()
    val upper = text.uppercase()
    when {
        upper.length > NOSPAM_DIGITS || upper.any { it !in '0'..'9' && it !in 'A'..'F' } -> revertAllChanges()
        upper != text -> replace(0, length, upper)
    }
}

/**
 * Changes the NoSpam, the part of the Tox ID that can be replaced. It can
 * be saved once it has eight hex digits and differs from the current one.
 */
@Composable
internal fun NospamDialog(current: Int, onDismiss: () -> Unit, onSave: (Int) -> Unit) {
    val text = rememberTextFieldState(nospamText(current))
    val value = text.text.toString().takeIf { it.length == NOSPAM_DIGITS }?.toUIntOrNull(HEX)?.toInt()
    val canSave = value != null && value != current
    ToxiDialog(
        title = stringResource(R.string.pref_nospam),
        confirmText = stringResource(R.string.save),
        onConfirm = { value?.let(onSave) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
        confirmEnabled = canSave,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text(
                stringResource(R.string.pref_nospam_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            ToxiTextField(
                text,
                label = stringResource(R.string.pref_nospam),
                hint = stringResource(R.string.settings_nospam_format),
                inputTransformation = remember { nospamInput },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.Characters,
                    autoCorrectEnabled = false,
                ),
                onSubmit = { if (canSave) value?.let(onSave) },
            )
        }
    }
}

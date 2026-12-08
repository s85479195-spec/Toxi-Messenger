// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import im.toxi.app.R
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.theme.Spacing

/**
 * Asks how the exported profile is protected before the file is picked: with a password chosen for the
 * file (toxencryptsave, which Toxi and other Tox clients open with it), or, after a second, explicit
 * warning, not at all. [onExport] gets the password, or null for the unencrypted export.
 */
@Composable
fun ExportProfileDialog(onExport: (password: String?) -> Unit, onDismiss: () -> Unit) {
    // Not saveable on purpose: a password must not end up in the saved instance state.
    val password = remember { TextFieldState() }
    val repeated = remember { TextFieldState() }
    var confirmUnencrypted by remember { mutableStateOf(false) }
    val same = password.text.toString() == repeated.text.toString()
    if (confirmUnencrypted) {
        ToxiDialog(
            title = stringResource(R.string.profile_export_unencrypted_title),
            confirmText = stringResource(R.string.profile_export_unencrypted_confirm),
            onConfirm = { onExport(null) },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { confirmUnencrypted = false },
            destructive = true,
        ) { Text(stringResource(R.string.profile_export_unencrypted_text)) }
    } else {
        ToxiDialog(
            title = stringResource(R.string.profile_export_title),
            confirmText = stringResource(R.string.profile_export_confirm),
            onConfirm = { onExport(password.text.toString()) },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = onDismiss,
            confirmEnabled = password.text.isNotEmpty() && same,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Text(stringResource(R.string.profile_export_text), style = MaterialTheme.typography.bodyMedium)
                ToxiPasswordField(password, label = stringResource(R.string.profile_export_password))
                ToxiPasswordField(
                    repeated,
                    label = stringResource(R.string.profile_export_repeat),
                    error = if (!same && repeated.text.isNotEmpty()) {
                        stringResource(R.string.passwords_must_match)
                    } else {
                        null
                    },
                )
                QuietButton(stringResource(R.string.profile_export_unencrypted), { confirmUnencrypted = true })
            }
        }
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.createprofile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.BrandMark
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.brandGlow
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing

/** What the first-run screen shows besides its form. */
@Immutable
data class CreateProfileState(
    /** The profile is being created; the form is locked. */
    val creating: Boolean = false,
    /** Why the last import failed, as reported by toxcore or the file system. */
    val importError: String? = null,
    /** The imported profile is encrypted and needs its password. */
    val askPassword: Boolean = false,
    /** The password that was tried did not open the profile. */
    val wrongPassword: Boolean = false,
)

/**
 * First run: create a new Tox profile or import an existing one. A profile
 * is a key pair in a file on this device; there is no account and no
 * server, which is what the introduction says.
 */
@Composable
fun CreateProfileScreen(
    state: CreateProfileState,
    onCreate: (name: String) -> Unit,
    onImport: () -> Unit,
    onUnlock: (password: String) -> Unit,
    onDismissUnlock: () -> Unit,
    modifier: Modifier = Modifier,
    name: TextFieldState = rememberTextFieldState(),
) {
    val maxNameBytes = integerResource(R.integer.toxMaxNameLength)
    ToxiScaffold(modifier) { padding ->
        Box(Modifier.fillMaxSize().brandGlow(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .padding(horizontal = Spacing.xl, vertical = Spacing.xxl)
                    .widthIn(max = 480.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                Spacer(Modifier.height(Spacing.xl))
                BrandMark()
                Text(
                    stringResource(R.string.create_a_tox_profile),
                    style = MaterialTheme.typography.headlineMedium,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    stringResource(R.string.create_profile_intro),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(Spacing.s))
                ToxiTextField(
                    name,
                    label = stringResource(R.string.name),
                    hint = stringResource(R.string.create_profile_name_hint),
                    enabled = !state.creating,
                    inputTransformation = remember(maxNameBytes) { maxUtf8Bytes(maxNameBytes) },
                )
                PrimaryButton(
                    stringResource(R.string.create),
                    onClick = { onCreate(name.text.toString().trim()) },
                    loading = state.creating,
                    loadingDescription = stringResource(R.string.create_profile_creating),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(Spacing.s))
                Text(
                    stringResource(R.string.or_import_existing_save),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                SecondaryButton(
                    stringResource(R.string.import_tox_save),
                    onClick = onImport,
                    enabled = !state.creating,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (state.importError != null) {
                    Text(
                        stringResource(R.string.import_tox_save_failed, state.importError),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                        // Announced when it appears: the file picker has just closed.
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
    }

    if (state.askPassword) UnlockDialog(state.wrongPassword, onUnlock, onDismissUnlock)
}

@Composable
private fun UnlockDialog(wrongPassword: Boolean, onUnlock: (String) -> Unit, onDismiss: () -> Unit) {
    val password = rememberTextFieldState()
    ToxiDialog(
        title = stringResource(R.string.unlock_profile),
        confirmText = stringResource(android.R.string.ok),
        onConfirm = { onUnlock(password.text.toString()) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
        confirmEnabled = password.text.isNotEmpty(),
    ) {
        ToxiPasswordField(
            password,
            label = stringResource(R.string.password),
            error = if (wrongPassword) stringResource(R.string.incorrect_password) else null,
        )
    }
}

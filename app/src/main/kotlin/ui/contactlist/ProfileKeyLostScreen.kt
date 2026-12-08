// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.theme.Spacing
import im.toxi.domain.tox.DeviceKeyProblem

const val PROFILE_KEY_LOST_TITLE_TAG = "profile-key-lost-title"

/**
 * Shown instead of the chats when the profile has no password and this device's keystore cannot open
 * it. It says that this is not about a password, that nothing was changed, and how to get back to the
 * identity: from an export, after setting this profile aside. Setting aside renames, it deletes nothing,
 * and takes a second confirmation. If the key file cannot be read, Toxi cannot tell whether the profile
 * file is the device's or has a password: then it says so and offers the password too.
 *
 * @param problem why the profile does not open; null if that is not known (it is shown as a code).
 * @param setAsideFailed the user chose to set the profile aside and that failed.
 * @param onEnterPassword asks for the password instead; offered only when the key file cannot be read.
 */
@Composable
fun ProfileKeyLostScreen(
    problem: DeviceKeyProblem?,
    setAsideFailed: Boolean,
    onRetry: () -> Unit,
    onSetAside: () -> Unit,
    onQuit: () -> Unit,
    onEnterPassword: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmSetAside by rememberSaveable { mutableStateOf(false) }
    ToxiScaffold(modifier) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xl, vertical = Spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                Icon(ToxiIcons.Alert, contentDescription = null, modifier = Modifier.size(Spacing.xxl))
                Text(
                    stringResource(R.string.profile_key_lost_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier
                        .testTag(PROFILE_KEY_LOST_TITLE_TAG)
                        .semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                )
                Body(stringResource(bodyFor(problem)))
                Body(stringResource(R.string.profile_key_lost_untouched))
                Body(stringResource(R.string.profile_key_lost_retry_hint))
                Body(stringResource(R.string.profile_key_lost_restore))
                if (setAsideFailed) {
                    Text(
                        stringResource(R.string.profile_key_lost_set_aside_failed),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                Text(
                    stringResource(R.string.database_details, problem?.name ?: "DeviceKeyUnavailable"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                PrimaryButton(stringResource(R.string.profile_key_lost_retry), onRetry, Modifier.fillMaxWidth())
                if (problem == DeviceKeyProblem.KeyFileUnreadable) {
                    SecondaryButton(
                        stringResource(R.string.profile_key_lost_enter_password),
                        onEnterPassword,
                        Modifier.fillMaxWidth(),
                    )
                }
                SecondaryButton(
                    stringResource(R.string.profile_key_lost_set_aside),
                    { confirmSetAside = true },
                    Modifier.fillMaxWidth(),
                )
                QuietButton(stringResource(R.string.quit), onQuit, Modifier.align(Alignment.CenterHorizontally))
            }
        }
    }
    if (confirmSetAside) {
        ToxiDialog(
            title = stringResource(R.string.profile_key_lost_set_aside_title),
            confirmText = stringResource(R.string.profile_key_lost_set_aside_confirm),
            onConfirm = {
                confirmSetAside = false
                onSetAside()
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { confirmSetAside = false },
            destructive = true,
        ) { Text(stringResource(R.string.profile_key_lost_set_aside_text)) }
    }
}

/** What happened, as far as Toxi can tell: the key is gone or does not fit, the keystore failed, or the file is bad. */
private fun bodyFor(problem: DeviceKeyProblem?): Int = when (problem) {
    DeviceKeyProblem.KeystoreError, DeviceKeyProblem.KeyDerivationFailed -> R.string.profile_key_error_body
    DeviceKeyProblem.ProfileRejected -> R.string.profile_damaged_body

    // A file whose record is unreadable may have a password: nothing here says it has none.
    DeviceKeyProblem.KeyFileUnreadable -> R.string.profile_key_file_unreadable_body
    DeviceKeyProblem.WrappingKeyMissing, DeviceKeyProblem.WrappingKeyInvalid, DeviceKeyProblem.KeyRejected, null,
    -> R.string.profile_key_lost_body
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

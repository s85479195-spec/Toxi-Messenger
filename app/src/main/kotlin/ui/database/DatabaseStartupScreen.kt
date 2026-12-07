// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.database

import androidx.compose.foundation.background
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.DestructiveButton
import im.toxi.app.ui.design.LoadingRing
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.theme.Spacing
import kotlinx.coroutines.delay

/** What stands between the start of the app and its database. */
@Immutable
sealed interface DatabaseStartupState {
    /** The database is being prepared; [migrating] while an existing plaintext database is converted. */
    data class Working(val migrating: Boolean) : DatabaseStartupState

    /**
     * An encrypted database is there and cannot be read.
     *
     * @property deleteFailed the user asked to delete it and that stopped half way.
     */
    data class Unreadable(val code: String, val deleteFailed: Boolean = false) : DatabaseStartupState

    /** The encryption could not be set up. */
    data class NotEncrypted(val code: String) : DatabaseStartupState
}

const val DATABASE_STARTUP_TITLE_TAG = "database-startup-title"

/**
 * How long opening the database may take before the screen says that it is being opened. Until then
 * the start screen stays in front of it (ui/splash/StartScreen.kt).
 */
internal const val OPENING_NOTICE_DELAY_MS = 500L

/**
 * [DatabaseStartupScreen] as the activity shows it. Opening an encrypted
 * database is decided off the main thread and normally done within a
 * moment: for that long only the background is shown, so that an ordinary
 * start does not flash a notice.
 */
@Composable
fun DatabaseGate(
    state: DatabaseStartupState,
    onRetry: () -> Unit,
    onContinueUnencrypted: () -> Unit,
    onDeleteHistory: () -> Unit,
) {
    val opening = state is DatabaseStartupState.Working && !state.migrating
    var showNotice by remember { mutableStateOf(false) }
    LaunchedEffect(opening) {
        showNotice = false
        if (opening) {
            delay(OPENING_NOTICE_DELAY_MS)
            showNotice = true
        }
    }
    if (opening && !showNotice) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
    } else {
        DatabaseStartupScreen(state, onRetry, onContinueUnencrypted, onDeleteHistory)
    }
}

/**
 * Shown instead of the app while its database is being encrypted, or
 * when it cannot be opened. It says what is the case and what each choice
 * does; nothing is deleted without the user choosing that here.
 */
@Composable
fun DatabaseStartupScreen(
    state: DatabaseStartupState,
    onRetry: () -> Unit,
    onContinueUnencrypted: () -> Unit,
    onDeleteHistory: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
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
                when (state) {
                    is DatabaseStartupState.Working -> Working(state.migrating)
                    is DatabaseStartupState.Unreadable -> Unreadable(state, onRetry) { confirmDelete = true }
                    is DatabaseStartupState.NotEncrypted -> NotEncrypted(state, onRetry, onContinueUnencrypted)
                }
            }
        }
    }
    if (confirmDelete && state is DatabaseStartupState.Unreadable) {
        ToxiDialog(
            title = stringResource(R.string.database_delete_history_title),
            confirmText = stringResource(R.string.database_delete_history),
            onConfirm = {
                confirmDelete = false
                onDeleteHistory()
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { confirmDelete = false },
            destructive = true,
        ) { Text(stringResource(R.string.database_delete_history_text)) }
    }
}

@Composable
private fun Working(migrating: Boolean) {
    LoadingRing(contentDescription = null)
    Title(
        stringResource(
            if (migrating) R.string.database_working_migrating_title else R.string.database_working_title,
        ),
    )
    if (migrating) Body(stringResource(R.string.database_working_migrating_body))
}

@Composable
private fun Unreadable(state: DatabaseStartupState.Unreadable, onRetry: () -> Unit, onDelete: () -> Unit) {
    Mark(ToxiIcons.Alert)
    Title(stringResource(R.string.database_unreadable_title))
    Body(stringResource(R.string.database_unreadable_body))
    // Only while it is true.
    if (!state.deleteFailed) Body(stringResource(R.string.database_unreadable_untouched))
    Body(stringResource(R.string.database_unreadable_profile))
    Body(stringResource(R.string.database_unreadable_options))
    if (state.deleteFailed) {
        Text(
            stringResource(R.string.database_delete_failed),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    Details(state.code)
    PrimaryButton(stringResource(R.string.database_try_again), onRetry, Modifier.fillMaxWidth())
    DestructiveButton(stringResource(R.string.database_delete_history), onDelete, Modifier.fillMaxWidth())
}

@Composable
private fun NotEncrypted(state: DatabaseStartupState.NotEncrypted, onRetry: () -> Unit, onContinue: () -> Unit) {
    Mark(ToxiIcons.Alert)
    Title(stringResource(R.string.database_not_encrypted_title))
    Body(stringResource(R.string.database_not_encrypted_body))
    Body(stringResource(R.string.database_not_encrypted_options))
    Details(state.code)
    PrimaryButton(stringResource(R.string.database_try_again), onRetry, Modifier.fillMaxWidth())
    SecondaryButton(stringResource(R.string.database_continue_unencrypted), onContinue, Modifier.fillMaxWidth())
}

@Composable
private fun Mark(icon: Painter) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(Spacing.xxl))
}

@Composable
private fun Title(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        modifier = Modifier
            .testTag(DATABASE_STARTUP_TITLE_TAG)
            .semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
    )
}

@Composable
private fun Body(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

@Composable
private fun Details(code: String) {
    Text(
        stringResource(R.string.database_details, code),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

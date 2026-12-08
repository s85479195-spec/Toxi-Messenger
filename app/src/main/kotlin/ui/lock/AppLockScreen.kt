// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.lock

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.theme.Spacing

/** What the lock screen says. */
@Immutable
sealed interface LockScreenState {
    /** Waiting for the user; [error] is Android's own text for why the last prompt failed. */
    data class Locked(val error: String? = null) : LockScreenState

    /** The device has no screen lock any more: there is nothing Android could ask for. */
    data object NoScreenLock : LockScreenState
}

const val APP_LOCK_SCREEN_TAG = "app-lock-screen"

/**
 * Shown instead of Toxi while the app lock is closed. Nothing of the app is behind it: the screens are not
 * created until Android confirmed the screen lock or biometrics (MainActivity). The screen takes every touch.
 */
@Composable
fun AppLockScreen(state: LockScreenState, onUnlock: () -> Unit, onTurnOff: () -> Unit, modifier: Modifier = Modifier) {
    ToxiScaffold(
        modifier
            .testTag(APP_LOCK_SCREEN_TAG)
            // Nothing that lies under the lock screen can be touched through it.
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.xl, vertical = Spacing.xxl),
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(ToxiIcons.Lock, contentDescription = null, modifier = Modifier.size(Spacing.xxl))
                Text(
                    stringResource(R.string.app_lock_locked_title),
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.semantics { heading() },
                )
                when (state) {
                    is LockScreenState.Locked -> Locked(state, onUnlock)
                    LockScreenState.NoScreenLock -> NoScreenLock(onTurnOff)
                }
            }
        }
    }
}

@Composable
private fun Locked(state: LockScreenState.Locked, onUnlock: () -> Unit) {
    Text(stringResource(R.string.app_lock_locked_body), style = MaterialTheme.typography.bodyLarge)
    if (state.error != null) {
        Text(
            state.error,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    PrimaryButton(stringResource(R.string.app_lock_unlock), onUnlock, Modifier.fillMaxWidth(), icon = ToxiIcons.Lock)
    Text(
        stringResource(R.string.app_lock_locked_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun NoScreenLock(onTurnOff: () -> Unit) {
    Text(
        stringResource(R.string.app_lock_locked_no_screen_lock),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
    PrimaryButton(stringResource(R.string.app_lock_turn_off_and_open), onTurnOff, Modifier.fillMaxWidth())
}

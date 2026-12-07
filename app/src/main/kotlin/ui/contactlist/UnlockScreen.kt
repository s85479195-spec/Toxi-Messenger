// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.BrandMark
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.theme.Spacing

/**
 * Shown instead of the chats while the saved profile is encrypted and
 * waits for its password. A wrong password can be tried again.
 */
@Composable
fun UnlockScreen(error: String?, onUnlock: (password: String) -> Unit, onQuit: () -> Unit, failedAttempts: Int = 0) {
    // Not saveable on purpose: the password must not end up in the saved instance state.
    val password = remember { TextFieldState() }
    // Every failed attempt empties the field: that is also what shows that a second one was made at all.
    LaunchedEffect(failedAttempts) { if (failedAttempts > 0) password.clearText() }
    val unlock = { if (password.text.isNotEmpty()) onUnlock(password.text.toString()) }
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 480.dp).padding(Spacing.xl),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.l),
            ) {
                BrandMark()
                Text(
                    stringResource(R.string.toxi_profile_locked),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { heading() },
                )
                ToxiPasswordField(
                    password,
                    label = stringResource(R.string.password),
                    error = error,
                    onSubmit = unlock,
                )
                PrimaryButton(
                    stringResource(R.string.unlock_profile),
                    onClick = unlock,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = password.text.isNotEmpty(),
                )
                QuietButton(stringResource(R.string.quit), onQuit)
            }
        }
    }
}

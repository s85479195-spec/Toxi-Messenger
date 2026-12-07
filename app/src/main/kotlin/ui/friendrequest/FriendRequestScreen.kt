// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.friendrequest

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.FriendRequest

/**
 * One friend request in full: who it is from (all Tox tells is the
 * public key), the message, and the two answers. [request] is null until
 * it is loaded; the answers wait for it.
 */
@Composable
fun FriendRequestScreen(
    request: FriendRequest?,
    onAccept: (FriendRequest) -> Unit,
    onReject: (FriendRequest) -> Unit,
    onBack: () -> Unit,
) {
    val haptics = rememberHaptics()
    ToxiScaffold(title = stringResource(R.string.friend_request), onBack = onBack) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(vertical = Spacing.s),
            ) {
                Text(
                    stringResource(R.string.home_request_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.xxl, vertical = Spacing.s),
                )
                Section(stringResource(R.string.from)) {
                    SelectionContainer {
                        Text(
                            request?.publicKey.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.fillMaxWidth().padding(Spacing.l),
                        )
                    }
                }
                Section(stringResource(R.string.message)) {
                    SelectionContainer {
                        Text(
                            request?.message.orEmpty(),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.fillMaxWidth().padding(Spacing.l),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.l),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    SecondaryButton(
                        stringResource(R.string.reject),
                        onClick = { request?.let(onReject) },
                        modifier = Modifier.weight(1f),
                        enabled = request != null,
                    )
                    PrimaryButton(
                        stringResource(R.string.accept),
                        onClick = {
                            haptics.confirm()
                            request?.let(onAccept)
                        },
                        modifier = Modifier.weight(1f),
                        enabled = request != null,
                    )
                }
            }
        }
    }
}

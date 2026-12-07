// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.truncated
import im.toxi.app.ui.design.Baghead
import im.toxi.app.ui.design.BagheadExpression
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.DestructiveButton
import im.toxi.app.ui.design.EmptyState
import im.toxi.app.ui.design.KeyText
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.ProfileHero
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.UserStatus

/** What the contact-profile screen shows. */
sealed interface ContactProfileState {
    /** The contact has not been read yet. */
    data object Loading : ContactProfileState

    /** There is no such contact (any more), e.g. it was deleted while the screen was open. */
    data object NotFound : ContactProfileState

    @Immutable
    data class Found(
        /** As the contact set it; may be empty. */
        val name: String,
        val statusMessage: String,
        /** Meaningful only while the contact is connected. */
        val status: UserStatus,
        val connection: ConnectionStatus,
        /** 64 hexadecimal characters. This is not a Tox ID: it cannot be used to add the contact elsewhere. */
        val publicKey: String,
        /** The avatar the contact sent, if any. */
        val picture: ImageBitmap? = null,
        /** Whether Toxi itself is connected; if not, every contact is reported offline. */
        val selfConnected: Boolean = true,
    ) : ContactProfileState
}

private const val MAX_CONFIRM_DELETE_NAME_LENGTH = 32

/**
 * A contact: who it is, whether it can be reached, its public key, and
 * the two things that can be done with it from here, write to it or
 * delete it. Deleting is kept apart at the end and [onDelete] is only
 * called after the question was confirmed.
 */
@Composable
fun ContactProfileScreen(
    state: ContactProfileState,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onCopyKey: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }

    ToxiScaffold(
        modifier,
        title = stringResource(R.string.profile),
        onBack = onBack,
        snackbarState = snackbarState,
    ) { padding ->
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(bottom = Spacing.xl),
            ) {
                when (state) {
                    ContactProfileState.Loading -> Unit

                    ContactProfileState.NotFound -> EmptyState(
                        title = stringResource(R.string.profiles_contact_not_found_title),
                        body = stringResource(R.string.profiles_contact_not_found_body),
                        art = { Baghead(BagheadExpression.Thinking, size = 120.dp) },
                        action = stringResource(R.string.navigate_back) to onBack,
                    )

                    is ContactProfileState.Found -> ContactContent(state, onMessage, onCopyKey) { confirmDelete = true }
                }
            }
        }
    }

    if (confirmDelete && state is ContactProfileState.Found) {
        ToxiDialog(
            title = stringResource(R.string.delete_contact),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                confirmDelete = false
                onDelete()
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { confirmDelete = false },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(
                    stringResource(
                        R.string.contact_list_delete_contact_confirm,
                        displayName(state).truncated(MAX_CONFIRM_DELETE_NAME_LENGTH),
                    ),
                )
                Text(stringResource(R.string.profiles_delete_consequence))
            }
        }
    }
}

@Composable
private fun displayName(contact: ContactProfileState.Found): String =
    contact.name.ifEmpty { stringResource(R.string.contact_default_name) }

@Composable
private fun ContactContent(
    contact: ContactProfileState.Found,
    onMessage: () -> Unit,
    onCopyKey: () -> Unit,
    onAskDelete: () -> Unit,
) {
    val connected = contact.connection != ConnectionStatus.None
    if (!contact.selfConnected) {
        Banner(stringResource(R.string.profiles_contact_offline_hint), icon = ToxiIcons.WifiOff)
    }
    ProfileHero(
        name = displayName(contact),
        avatarKey = contact.publicKey,
        presence = when {
            !connected -> Presence.Offline
            contact.status == UserStatus.Away -> Presence.Away
            contact.status == UserStatus.Busy -> Presence.Busy
            else -> Presence.Available
        },
        picture = contact.picture,
        statusMessage = contact.statusMessage,
        placeholder = contact.name.isEmpty(),
        selectable = true,
    )
    PrimaryButton(
        stringResource(R.string.message),
        onClick = onMessage,
        icon = ToxiIcons.Chat,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(bottom = Spacing.m),
    )
    Section(stringResource(R.string.info)) {
        ListRow(
            title = stringResource(
                when (contact.connection) {
                    ConnectionStatus.None -> R.string.toxi_offline
                    ConnectionStatus.TCP -> R.string.toxi_connected_with_tcp
                    ConnectionStatus.UDP -> R.string.toxi_connected_with_udp
                },
            ),
            supporting = when (contact.connection) {
                ConnectionStatus.None -> null
                ConnectionStatus.TCP -> stringResource(R.string.profiles_connection_relayed)
                ConnectionStatus.UDP -> stringResource(R.string.profiles_connection_direct)
            },
            leading = {
                Icon(
                    if (connected) ToxiIcons.Wifi else ToxiIcons.WifiOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(Spacing.xl),
                )
            },
        )
        PublicKeyBlock(contact.publicKey, onCopyKey)
    }
    // Apart from everything else: this cannot be undone.
    DestructiveButton(
        stringResource(R.string.delete_contact),
        onClick = onAskDelete,
        icon = ToxiIcons.Trash,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(top = Spacing.xxl),
    )
}

@Composable
private fun PublicKeyBlock(publicKey: String, onCopy: () -> Unit) {
    val haptics = rememberHaptics()
    Column(
        Modifier.padding(start = Spacing.l, end = Spacing.xs, top = Spacing.s, bottom = Spacing.l),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.profiles_public_key),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            PlainIconButton(
                ToxiIcons.Copy,
                contentDescription = stringResource(R.string.profiles_copy_public_key),
                onClick = {
                    haptics.confirm()
                    onCopy()
                },
            )
        }
        KeyText(publicKey, Modifier.padding(end = Spacing.m))
        Text(
            stringResource(R.string.profiles_public_key_explanation),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.s, end = Spacing.m),
        )
    }
}

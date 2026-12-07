// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.userprofile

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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.integerResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.GhostButton
import im.toxi.app.ui.design.KeyText
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.ProfileHero
import im.toxi.app.ui.design.QrCodeImage
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.RadioRow
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.UserStatus

/** What the own-profile screen shows. */
@Immutable
data class UserProfileState(
    val name: String,
    val statusMessage: String,
    /** The status the user chose; `None` is "available". */
    val status: UserStatus,
    /** Whether Toxi is connected to the Tox network right now. */
    val connected: Boolean,
    /** The Tox ID, 76 hexadecimal characters. */
    val toxId: String,
)

/** What a QR code of [toxId] holds: the form every Tox client scans. */
fun toxUri(toxId: String): String = "tox:$toxId"

private enum class Overlay { None, Name, StatusMessage, Qr }

/**
 * The own profile: how contacts see the user (name, status message,
 * status), the Tox ID with every way of handing it to someone (share as
 * text, copy, QR code, share the QR code as a picture), and the controls
 * that change name, status message and status.
 *
 * [state] is null until the profile has been read; the screen is empty
 * for that moment. [onSetName] and [onSetStatusMessage] get texts that
 * fit the byte limits of the Tox protocol.
 */
@Composable
fun UserProfileScreen(
    state: UserProfileState?,
    onBack: () -> Unit,
    onSetName: (String) -> Unit,
    onSetStatusMessage: (String) -> Unit,
    onSetStatus: (UserStatus) -> Unit,
    onShareId: () -> Unit,
    onCopyId: () -> Unit,
    onShareQr: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var overlay by rememberSaveable { mutableStateOf(Overlay.None) }
    val haptics = rememberHaptics()
    val copy = {
        haptics.confirm()
        onCopyId()
    }

    ToxiScaffold(
        modifier,
        title = stringResource(R.string.profile),
        onBack = onBack,
        snackbarState = snackbarState,
    ) { padding ->
        if (state == null) return@ToxiScaffold
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(padding)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(bottom = Spacing.xl),
            ) {
                if (!state.connected) {
                    Banner(stringResource(R.string.profiles_offline_hint), icon = ToxiIcons.WifiOff)
                }
                ProfileHero(
                    name = state.name.ifBlank { stringResource(R.string.profiles_name_empty) },
                    // The colour contacts see: theirs is derived from the public key, the head of the ID.
                    avatarKey = state.toxId.dropLast(TOX_ID_SUFFIX_LENGTH),
                    presence = if (state.connected) state.status.toPresence() else Presence.Offline,
                    presenceText = if (state.connected) {
                        statusLabel(
                            state.status,
                        )
                    } else {
                        stringResource(R.string.connecting)
                    },
                    statusMessage = state.statusMessage,
                    placeholder = state.name.isBlank(),
                )
                ToxIdSection(state.toxId, onShareId, copy, onShowQr = { overlay = Overlay.Qr })
                Section(stringResource(R.string.profile_settings)) {
                    ListRow(
                        stringResource(R.string.profile_nickname),
                        leading = { RowIcon(ToxiIcons.User) },
                        trailing = { RowIcon(ToxiIcons.ChevronRight) },
                        onClick = { overlay = Overlay.Name },
                    )
                    ListRow(
                        stringResource(R.string.profile_status_message),
                        leading = { RowIcon(ToxiIcons.Edit) },
                        trailing = { RowIcon(ToxiIcons.ChevronRight) },
                        onClick = { overlay = Overlay.StatusMessage },
                    )
                }
                Section(stringResource(R.string.profile_status)) {
                    Column(Modifier.selectableGroup()) {
                        for (status in listOf(UserStatus.None, UserStatus.Away, UserStatus.Busy)) {
                            RadioRow(
                                statusLabel(status),
                                selected = state.status == status,
                                onClick = { if (state.status != status) onSetStatus(status) },
                                supporting = if (status == UserStatus.Busy) {
                                    stringResource(R.string.profiles_busy_hint)
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (state == null) return
    val close = { overlay = Overlay.None }
    when (overlay) {
        Overlay.None -> Unit

        Overlay.Name -> EditDialog(
            title = stringResource(R.string.profile_nickname),
            label = stringResource(R.string.name),
            initial = state.name,
            maxBytes = integerResource(R.integer.toxMaxNameLength),
            lineLimits = TextFieldLineLimits.SingleLine,
            onSave = {
                close()
                onSetName(it)
            },
            onDismiss = close,
        )

        Overlay.StatusMessage -> EditDialog(
            title = stringResource(R.string.profile_status_message),
            label = stringResource(R.string.status_message),
            initial = state.statusMessage,
            maxBytes = integerResource(R.integer.toxMaxStatusMessageLength),
            lineLimits = TextFieldLineLimits.MultiLine(1, 5),
            onSave = {
                close()
                onSetStatusMessage(it)
            },
            onDismiss = close,
        )

        Overlay.Qr -> QrSheet(state.toxId, onShareQr, onDismiss = close)
    }
}

@Composable
private fun ToxIdSection(toxId: String, onShare: () -> Unit, onCopy: () -> Unit, onShowQr: () -> Unit) {
    Section(stringResource(R.string.tox_id)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Text(
                stringResource(R.string.profiles_tox_id_explanation),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            KeyText(toxId)
            PrimaryButton(
                stringResource(R.string.tox_id_share),
                onClick = onShare,
                icon = ToxiIcons.Share,
                modifier = Modifier.fillMaxWidth(),
            )
            val copyLabel = stringResource(R.string.action_copy)
            val qrLabel = stringResource(R.string.profiles_qr_code)
            // Side by side, unless the text is so large that the labels would break inside the buttons.
            if (LocalDensity.current.fontScale > 1.3f) {
                GhostButton(copyLabel, onCopy, Modifier.fillMaxWidth(), icon = ToxiIcons.Copy)
                GhostButton(qrLabel, onShowQr, Modifier.fillMaxWidth(), icon = ToxiIcons.QrCode)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                    GhostButton(copyLabel, onCopy, Modifier.weight(1f), icon = ToxiIcons.Copy)
                    GhostButton(qrLabel, onShowQr, Modifier.weight(1f), icon = ToxiIcons.QrCode)
                }
            }
        }
    }
}

/** The Tox ID as a QR code, with the action that shares the code as a picture. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun QrSheet(toxId: String, onShare: () -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.tox_id),
        // Opens at its full height: a half-open sheet would hide the actions below the code.
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            QrCodeImage(toxUri(toxId), stringResource(R.string.profiles_qr_description), size = 264.dp)
            Text(
                stringResource(R.string.profiles_qr_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            PrimaryButton(
                stringResource(R.string.share),
                onClick = onShare,
                icon = ToxiIcons.Share,
                modifier = Modifier.fillMaxWidth(),
            )
            QuietButton(stringResource(android.R.string.cancel), onDismiss)
        }
    }
}

/**
 * Edits one text of the profile. The field never holds more than
 * [maxBytes] of UTF-8, the unit of Tox's limits, and says so when it is
 * full, because input beyond the limit is dropped silently.
 */
@Composable
private fun EditDialog(
    title: String,
    label: String,
    initial: String,
    maxBytes: Int,
    lineLimits: TextFieldLineLimits,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val field = rememberTextFieldState(initialText = initial)
    val focus = remember { FocusRequester() }
    // A character takes up to four bytes: the field is full when the largest one no longer fits.
    val full = field.text.toString().toByteArray().size > maxBytes - MAX_BYTES_PER_CHARACTER
    ToxiDialog(
        title = title,
        confirmText = stringResource(R.string.update),
        onConfirm = { onSave(field.text.toString().trim()) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
    ) {
        ToxiTextField(
            field,
            label = label,
            hint = if (full) stringResource(R.string.profiles_limit_reached) else null,
            inputTransformation = remember(maxBytes) { maxUtf8Bytes(maxBytes) },
            lineLimits = lineLimits,
            modifier = Modifier.focusRequester(focus),
        )
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
}

private const val MAX_BYTES_PER_CHARACTER = 4

/** NoSpam and checksum, the hexadecimal characters of a Tox ID after the public key. */
private const val TOX_ID_SUFFIX_LENGTH = 12

@Composable
private fun RowIcon(icon: Painter) {
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(Spacing.xl),
    )
}

private fun UserStatus.toPresence(): Presence = when (this) {
    UserStatus.None -> Presence.Available
    UserStatus.Away -> Presence.Away
    UserStatus.Busy -> Presence.Busy
}

@Composable
private fun statusLabel(status: UserStatus): String = stringResource(
    when (status) {
        UserStatus.None -> R.string.status_available
        UserStatus.Away -> R.string.status_away
        UserStatus.Busy -> R.string.status_busy
    },
)

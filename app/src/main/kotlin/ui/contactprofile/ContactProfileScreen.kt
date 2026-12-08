// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.truncated
import im.toxi.app.ui.design.Baghead
import im.toxi.app.ui.design.BagheadExpression
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.BannerTone
import im.toxi.app.ui.design.DestructiveButton
import im.toxi.app.ui.design.EmptyState
import im.toxi.app.ui.design.KeyText
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.ProfileHero
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification
import java.text.DateFormat
import java.util.Date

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
        /** A push URL the contact sent that the user has not agreed to yet (GEMP, lossless packet 181). */
        val pushUrlOffered: String? = null,
        /** The push URL the user agreed to: Toxi calls it to wake the contact while they are offline. */
        val pushUrlApproved: String? = null,
        /** The push URL the user declined (or removed); it is not offered again when the contact resends it. */
        val pushUrlDeclined: String? = null,
        /** The user's own public key, shown for comparing next to the contact's; empty hides it. */
        val ownPublicKey: String = "",
        /** Whether and how the user checked the contact's key (only on this device). */
        val verification: Verification = Verification.None,
        /** When that was, in milliseconds since 1970. */
        val verifiedAt: Long? = null,
        /** What the last QR code scanned here said, until the user closes it. */
        val scanResult: ScanResult? = null,
    ) : ContactProfileState
}

/** What the user can do about the verification of the contact's key. */
class VerificationActions(
    /** The user confirmed in the dialog that the keys they compared match. */
    val onConfirm: () -> Unit = {},
    /** Scan the contact's QR code; null where there is no camera. */
    val onScan: (() -> Unit)? = null,
    val onRemove: () -> Unit = {},
    val onDismissScanResult: () -> Unit = {},
)

/** What the user can do with the push URL of a contact. Each gets the address that was shown. */
class PushUrlActions(
    val onAgree: (shownUrl: String) -> Unit = {},
    val onDecline: (shownUrl: String) -> Unit = {},
    val onRemove: (shownUrl: String) -> Unit = {},
    /** Take back declining: the user is asked again the next time the contact sends the URL. */
    val onAskAgain: (shownUrl: String) -> Unit = {},
)

private const val MAX_CONFIRM_DELETE_NAME_LENGTH = 32

/**
 * A contact: who it is, whether it can be reached, its public key, and
 * the two things that can be done with it from here, write to it or
 * delete it. Deleting is kept apart at the end and [onDelete] is only
 * called after the question was confirmed. If the contact sent a push URL
 * to be woken with, the full address and what agreeing to it means are
 * shown with [pushUrlActions].
 *
 * The contact's key and the user's own are shown in lines of four groups
 * for comparing them with the contact; [verificationActions] mark the key
 * as compared (after a question), scan the contact's QR code or take the
 * mark back. The texts say what was compared and nothing more.
 */
@Composable
fun ContactProfileScreen(
    state: ContactProfileState,
    onBack: () -> Unit,
    onMessage: () -> Unit,
    onCopyKey: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    pushUrlActions: PushUrlActions = PushUrlActions(),
    verificationActions: VerificationActions = VerificationActions(),
    snackbarState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var confirmVerified by rememberSaveable { mutableStateOf(false) }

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

                    is ContactProfileState.Found -> ContactContent(
                        state,
                        onMessage,
                        onCopyKey,
                        pushUrlActions,
                        verificationActions,
                        onAskVerified = { confirmVerified = true },
                    ) {
                        confirmDelete = true
                    }
                }
            }
        }
    }

    if (confirmVerified && state is ContactProfileState.Found && state.verification == Verification.None) {
        ToxiDialog(
            title = stringResource(R.string.verify_dialog_title),
            confirmText = stringResource(R.string.verify_dialog_confirm),
            onConfirm = {
                confirmVerified = false
                verificationActions.onConfirm()
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { confirmVerified = false },
        ) {
            val name = displayName(state).truncated(MAX_CONFIRM_DELETE_NAME_LENGTH)
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Text(stringResource(R.string.verify_dialog_body, name))
                Text(stringResource(R.string.verify_local_hint, name))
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
    pushUrlActions: PushUrlActions,
    verificationActions: VerificationActions,
    onAskVerified: () -> Unit,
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
    }
    VerificationSection(contact, onCopyKey, verificationActions, onAskVerified)
    // Only for a contact whose client offered a way to wake it: most never do. A declined URL is shown only
    // while there is nothing newer: once the contact sends another one, that is what counts.
    val declined = contact.pushUrlDeclined.takeIf { contact.pushUrlOffered == null && contact.pushUrlApproved == null }
    if (contact.pushUrlOffered != null || contact.pushUrlApproved != null || declined != null) {
        Section(stringResource(R.string.wake_section)) {
            contact.pushUrlApproved?.let { ApprovedPushUrl(displayName(contact), it, pushUrlActions.onRemove) }
            contact.pushUrlOffered?.let { OfferedPushUrl(displayName(contact), it, pushUrlActions) }
            declined?.let { DeclinedPushUrl(displayName(contact), it, pushUrlActions.onAskAgain) }
        }
    }
    // Apart from everything else: this cannot be undone.
    DestructiveButton(
        stringResource(R.string.delete_contact),
        onClick = onAskDelete,
        icon = ToxiIcons.Trash,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(top = Spacing.xxl),
    )
}

/**
 * Whether the user compared the contact's key, both keys for comparing, what comparing does and does not tell, and
 * the ways to mark it: confirm after comparing, or scan the contact's QR code.
 */
@Composable
private fun VerificationSection(
    contact: ContactProfileState.Found,
    onCopyKey: () -> Unit,
    actions: VerificationActions,
    onAskVerified: () -> Unit,
) {
    val name = displayName(contact)
    val verified = contact.verification != Verification.None
    Section(stringResource(R.string.verify_section)) {
        val date = contact.verifiedAt?.let { verifiedDate(it) }.orEmpty()
        ListRow(
            title = stringResource(if (verified) R.string.verify_state_done else R.string.verify_state_none),
            supporting = when (contact.verification) {
                Verification.None -> stringResource(R.string.verify_state_none_hint, name)
                Verification.Compared -> stringResource(R.string.verify_state_compared_hint, name, date)
                Verification.Scanned -> stringResource(R.string.verify_state_scanned_hint, name, date)
            } + if (verified) "\n" + stringResource(R.string.verify_local_hint, name) else "",
            leading = { RowIcon(if (verified) ToxiIcons.CircleCheck else ToxiIcons.Key) },
        )
        KeyBlock(stringResource(R.string.verify_contact_key), contact.publicKey, onCopyKey)
        if (contact.ownPublicKey.isNotEmpty()) KeyBlock(stringResource(R.string.verify_own_key), contact.ownPublicKey)
        Column(
            Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            for (text in listOf(R.string.verify_what, R.string.verify_how)) {
                Text(
                    stringResource(text, name),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        contact.scanResult?.let { result ->
            Banner(
                scanResultText(result, name),
                modifier = Modifier.padding(vertical = Spacing.s),
                tone = when (result) {
                    ScanResult.Matches -> BannerTone.Info
                    ScanResult.DoesNotMatch -> BannerTone.Error
                    ScanResult.OwnId, ScanResult.Checksum, ScanResult.NotToxId -> BannerTone.Warning
                },
                icon = if (result == ScanResult.Matches) ToxiIcons.CircleCheck else ToxiIcons.Alert,
                dismiss = stringResource(R.string.verify_scan_dismiss) to actions.onDismissScanResult,
            )
        }
        FlowRow(
            Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            if (verified) {
                QuietButton(stringResource(R.string.verify_remove), onClick = actions.onRemove)
            } else {
                SecondaryButton(stringResource(R.string.verify_mark), onClick = onAskVerified, icon = ToxiIcons.Check)
                actions.onScan?.let {
                    SecondaryButton(stringResource(R.string.verify_scan), onClick = it, icon = ToxiIcons.QrScan)
                }
            }
        }
    }
}

@Composable
private fun scanResultText(result: ScanResult, name: String): String = when (result) {
    ScanResult.Matches -> stringResource(R.string.verify_scan_matches, name)
    ScanResult.DoesNotMatch -> stringResource(R.string.verify_scan_mismatch, name)
    ScanResult.OwnId -> stringResource(R.string.verify_scan_own, name)
    ScanResult.Checksum -> stringResource(R.string.verify_scan_checksum)
    ScanResult.NotToxId -> stringResource(R.string.verify_scan_not_tox_id)
}

/** The day of [millis] in the user's language, such as "8 Dec 2026". */
@Composable
private fun verifiedDate(millis: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    return remember(millis, locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(millis)) }
}

/** A public key in four lines of four groups, under [label]; with a copy button where [onCopy] is given. */
@Composable
private fun KeyBlock(label: String, publicKey: String, onCopy: (() -> Unit)? = null) {
    val haptics = rememberHaptics()
    Column(
        Modifier.padding(start = Spacing.l, end = Spacing.xs, top = Spacing.s, bottom = Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(
            Modifier.defaultMinSize(minHeight = Spacing.touchTarget),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            if (onCopy != null) {
                PlainIconButton(
                    ToxiIcons.Copy,
                    contentDescription = stringResource(R.string.profiles_copy_public_key),
                    onClick = {
                        haptics.confirm()
                        onCopy()
                    },
                )
            }
        }
        KeyText(publicKey, Modifier.padding(end = Spacing.m), groupsPerLine = 4)
    }
}

@Composable
private fun RowIcon(icon: Painter) {
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(Spacing.xl),
    )
}

/**
 * The address a contact offered, in full, with what agreeing means. Nothing is called before the user agrees.
 */
@Composable
private fun OfferedPushUrl(name: String, url: String, actions: PushUrlActions) {
    PushUrlBlock(
        intro = stringResource(R.string.wake_offered_intro, name),
        url = url,
        consequence = stringResource(R.string.wake_offered_consequence, name),
    ) {
        PrimaryButton(stringResource(R.string.wake_agree), onClick = { actions.onAgree(url) })
        SecondaryButton(stringResource(R.string.wake_decline), onClick = { actions.onDecline(url) })
    }
}

/** The address the user agreed to, and the way to take that back. */
@Composable
private fun ApprovedPushUrl(name: String, url: String, onRemove: (String) -> Unit) {
    PushUrlBlock(
        intro = stringResource(R.string.wake_approved_intro, name),
        url = url,
        consequence = stringResource(R.string.wake_approved_consequence, name),
    ) {
        SecondaryButton(stringResource(R.string.wake_remove), onClick = { onRemove(url) })
    }
}

/**
 * The address the user declined or removed. Taking that back offers and calls nothing: the user is asked
 * again the next time the contact sends it.
 */
@Composable
private fun DeclinedPushUrl(name: String, url: String, onAskAgain: (String) -> Unit) {
    PushUrlBlock(
        intro = stringResource(R.string.wake_declined_intro, name),
        url = url,
        consequence = stringResource(R.string.wake_declined_consequence, name),
    ) {
        QuietButton(stringResource(R.string.wake_ask_again), onClick = { onAskAgain(url) })
    }
}

@Composable
private fun PushUrlBlock(intro: String, url: String, consequence: String, actions: @Composable () -> Unit) {
    Column(
        Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(intro, style = MaterialTheme.typography.bodyMedium)
        // The whole address, as it will be called: it can be selected and checked character by character.
        SelectionContainer {
            Text(
                url,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    textDirection = TextDirection.Ltr,
                ),
            )
        }
        Text(
            consequence,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(
            Modifier.padding(top = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) { actions() }
    }
}

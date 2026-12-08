// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.contactlist.formatLastActivity
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.CountBadge
import im.toxi.app.ui.design.GhostButton
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors

/** The status of a group in a few words, as the list and the chat's top bar say it. */
@Composable
fun statusLabel(status: GroupStatus): String = stringResource(
    when (status) {
        GroupStatus.Connected -> R.string.group_status_connected
        GroupStatus.Connecting -> R.string.group_status_connecting
        GroupStatus.Disconnected -> R.string.group_status_disconnected
        GroupStatus.WrongPassword -> R.string.group_status_wrong_password
        GroupStatus.Full -> R.string.group_status_full
        GroupStatus.NotFound -> R.string.group_status_not_found
        GroupStatus.Kicked -> R.string.group_status_kicked
        GroupStatus.Left -> R.string.group_status_left
        GroupStatus.Missing -> R.string.group_status_missing
    },
)

/** The text of the last message as the list shows it: "Ada: hello", "You: hello", "* Ada waves". */
@Composable
private fun lineText(line: GroupLine.Message): String {
    val author = line.author ?: stringResource(R.string.chat_from_you)
    val text = if (line.action) "* $author ${line.text}" else "$author: ${line.text}"
    return if (line.private) stringResource(R.string.group_line_private, text) else text
}

/**
 * A group in the chat list: its name with the group sign, the time of the last message, then the last
 * message or the topic, prefixed with the status while the group is not connected, the muted sign and the
 * number of unread messages. A long press opens [onLongClick]'s menu.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GroupRowItem(row: GroupRow, onClick: () -> Unit, onLongClick: () -> Unit, onInfo: () -> Unit) {
    val context = LocalContext.current
    val time = remember(row.lastActivity) {
        if (row.lastActivity != 0L) formatLastActivity(context, row.lastActivity) else null
    }
    val status = statusLabel(row.status)
    val unread = if (row.unread > 0) {
        pluralStringResource(R.plurals.group_unread, row.unread, row.unread)
    } else {
        null
    }
    val muted = if (row.muted) stringResource(R.string.group_muted) else null
    val info = stringResource(R.string.group_info)
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics {
                stateDescription = listOfNotNull(status, muted, unread).joinToString(", ")
                customActions = listOf(
                    CustomAccessibilityAction(info) {
                        onInfo()
                        true
                    },
                )
            }
            .defaultMinSize(minHeight = 72.dp)
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        Box(Modifier.clearAndSetSemantics {}) { Avatar(row.name, row.chatId) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    ToxiIcons.Users,
                    contentDescription = stringResource(R.string.group),
                    tint = MaterialTheme.toxiColors.second,
                    modifier = Modifier.padding(end = Spacing.xs).size(16.dp),
                )
                Text(
                    row.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (row.unread > 0) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (time != null) {
                    Text(
                        time,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = Spacing.s),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val text = when (val line = row.line) {
                    GroupLine.None -> null
                    is GroupLine.Topic -> line.text
                    is GroupLine.Message -> lineText(line)
                }
                val connected = row.status == GroupStatus.Connected
                Text(
                    when {
                        connected -> text.orEmpty()
                        text == null -> status
                        else -> "$status · $text"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (connected) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.toxiColors.away
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (row.muted) {
                    Icon(
                        ToxiIcons.BellOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = Spacing.s).size(16.dp),
                    )
                }
                CountBadge(row.unread, Modifier.padding(start = Spacing.s), contentDescription = unread)
            }
        }
    }
}

/**
 * A friend's invite to a group, with its two answers. Declining only forgets the invite: NGC has no answer
 * for it, so the friend does not learn of it.
 */
@Composable
fun GroupInviteCard(invite: GroupInviteRow, onAccept: () -> Unit, onDecline: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Icon(
                    ToxiIcons.Users,
                    contentDescription = null,
                    tint = MaterialTheme.toxiColors.accent,
                    modifier = Modifier.padding(top = Spacing.xxs),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                    Text(
                        invite.groupName.ifBlank { stringResource(R.string.group_invite_unnamed) },
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.group_invite_from, invite.friend),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
            ) {
                GhostButton(stringResource(R.string.group_invite_decline), onDecline)
                PrimaryButton(stringResource(R.string.accept), onAccept)
            }
        }
    }
}

/**
 * Asks for the user's name in the group and, if the group has one, its password before accepting [invite].
 * The invite does not say whether a password is needed; the members' clients check it.
 */
@Composable
fun AcceptInviteDialog(
    invite: GroupInviteRow,
    defaultName: String,
    onAccept: (selfName: String, password: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val name = rememberTextFieldState(defaultName)
    val password = rememberTextFieldState()
    val passwordError = passwordError(password)
    ToxiDialog(
        title = stringResource(R.string.group_invite_accept_title, invite.groupName),
        confirmText = stringResource(R.string.group_join),
        onConfirm = { onAccept(name.text.toString().trim(), password.text.toString()) },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
        confirmEnabled = name.text.isNotBlank() && passwordError == null,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.group_invite_accept_body, invite.friend))
            SelfNameField(name)
            ToxiPasswordField(
                password,
                stringResource(R.string.group_password_optional),
                hint = stringResource(R.string.group_invite_password_hint),
                error = passwordError,
            )
        }
    }
}

/** The user's name in one group: toxcore takes up to 128 bytes. */
@Composable
fun SelfNameField(state: TextFieldState, modifier: Modifier = Modifier) {
    ToxiTextField(
        state,
        stringResource(R.string.group_self_name),
        modifier = modifier,
        hint = stringResource(R.string.group_self_name_hint),
        inputTransformation = maxUtf8Bytes(GroupLimits.SELF_NAME),
        error = if (state.text.isBlank()) stringResource(R.string.group_self_name_empty) else null,
    )
}

/** A group password is at most 32 bytes (toxcore); the field cannot cut it, so it says so. */
@Composable
fun passwordError(state: TextFieldState): String? =
    if (state.text.toString().toByteArray().size > GroupLimits.PASSWORD) {
        stringResource(R.string.group_password_too_long, GroupLimits.PASSWORD)
    } else {
        null
    }

/** The long press on a group in the list: its info, and muting it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupSheet(row: GroupRow, onInfo: () -> Unit, onMute: (Boolean) -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = row.name) {
        ListRow(
            stringResource(R.string.group_info),
            leading = { Icon(ToxiIcons.Info, contentDescription = null) },
            onClick = onInfo,
        )
        ListRow(
            stringResource(if (row.muted) R.string.group_unmute else R.string.group_mute),
            leading = { Icon(if (row.muted) ToxiIcons.Bell else ToxiIcons.BellOff, contentDescription = null) },
            onClick = { onMute(!row.muted) },
        )
    }
}

/** What the group button of the home screen offers: a new group, or joining one by its chat ID. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewGroupSheet(onCreate: () -> Unit, onJoin: () -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.group_new)) {
        ListRow(
            stringResource(R.string.group_create),
            supporting = stringResource(R.string.group_create_summary),
            leading = { Icon(ToxiIcons.Plus, contentDescription = null) },
            onClick = onCreate,
        )
        ListRow(
            stringResource(R.string.group_join_by_id),
            supporting = stringResource(R.string.group_join_summary),
            leading = { Icon(ToxiIcons.Link, contentDescription = null) },
            onClick = onJoin,
        )
        Spacer(Modifier.size(Spacing.s))
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.KeyText
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.SwitchRow
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice

/** What the info screen of a group shows. */
@Immutable
data class GroupInfoState(
    val chatId: String,
    val name: String,
    val topic: String = "",
    val status: GroupStatus = GroupStatus.Connected,
    val privacy: GroupPrivacy = GroupPrivacy.Private,
    val hasPassword: Boolean = false,
    val voice: GroupVoice = GroupVoice.All,
    val selfName: String = "",
    val selfRole: GroupRole = GroupRole.User,
    /** toxcore has the group; false once left, or missing from the profile. */
    val member: Boolean = true,
    val muted: Boolean = false,
    /** The user first, then the members Toxi saw join since the start. */
    val members: List<MemberRow> = emptyList(),
    /** The role allows private messages and the group is connected. */
    val canWritePrivately: Boolean = false,
    /** toxcore is connected or connecting to the group, which an invite needs. */
    val canInvite: Boolean = false,
    /** The friends online now. */
    val friends: List<InviteFriendRow> = emptyList(),
)

/** What the user can do on the info screen. */
class GroupInfoActions(
    val onBack: () -> Unit = {},
    val onCopyChatId: () -> Unit = {},
    val onShareChatId: () -> Unit = {},
    val onSetSelfName: (name: String) -> Unit = {},
    val onMute: (muted: Boolean) -> Unit = {},
    val onWritePrivately: (peerKey: String) -> Unit = {},
    val onInvite: (friendKey: String) -> Unit = {},
    /** After the confirmation, with the parting message (empty for none). */
    val onLeave: (partMessage: String) -> Unit = {},
    /** After the confirmation. */
    val onDelete: () -> Unit = {},
)

private enum class InfoOverlay { Rename, Invite, Leave, Delete }

/**
 * Everything Toxi knows about a group: its chat ID (to pass on), who may join and how, the user's name and
 * role in it, muting, and the members with their roles. Only what the user can do is offered: writing
 * privately to a member who is there (if the role allows it), inviting friends who are online, leaving, and
 * deleting the chat once left. Roles and the group's settings are only shown here.
 */
@Composable
fun GroupInfoScreen(
    state: GroupInfoState,
    actions: GroupInfoActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var overlay by rememberSaveable { mutableStateOf<InfoOverlay?>(null) }
    ToxiScaffold(
        title = stringResource(R.string.group_info),
        onBack = actions.onBack,
        snackbarState = snackbar,
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Header(state)
                ChatIdSection(state, actions)
                AboutSection(state)
                YouSection(state, actions, onRename = { overlay = InfoOverlay.Rename })
                MembersSection(state, actions, onInvite = { overlay = InfoOverlay.Invite })
                Section(null) {
                    if (state.member) {
                        ListRow(
                            stringResource(R.string.group_leave),
                            leading = { Icon(ToxiIcons.LogOut, contentDescription = null) },
                            onClick = { overlay = InfoOverlay.Leave },
                        )
                    } else {
                        ListRow(
                            stringResource(R.string.group_delete_chat),
                            leading = { Icon(ToxiIcons.Trash, contentDescription = null) },
                            onClick = { overlay = InfoOverlay.Delete },
                        )
                    }
                }
            }
        }
    }

    val cancel = stringResource(android.R.string.cancel)
    when (overlay) {
        null -> {}

        InfoOverlay.Rename -> {
            val name = rememberTextFieldState(state.selfName)
            ToxiDialog(
                title = stringResource(R.string.group_self_name),
                confirmText = stringResource(R.string.group_save),
                onConfirm = {
                    overlay = null
                    actions.onSetSelfName(name.text.toString().trim())
                },
                dismissText = cancel,
                onDismiss = { overlay = null },
                confirmEnabled = name.text.isNotBlank(),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.group_self_name_body))
                    SelfNameField(name)
                }
            }
        }

        InfoOverlay.Invite -> InviteSheet(
            friends = state.friends,
            onInvite = {
                overlay = null
                actions.onInvite(it)
            },
            onDismiss = { overlay = null },
        )

        InfoOverlay.Leave -> {
            val part = rememberTextFieldState()
            ToxiDialog(
                title = stringResource(R.string.group_leave_title, state.name),
                confirmText = stringResource(R.string.group_leave),
                onConfirm = {
                    overlay = null
                    actions.onLeave(part.text.toString().trim())
                },
                dismissText = cancel,
                onDismiss = { overlay = null },
                destructive = true,
            ) {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    Text(stringResource(R.string.group_leave_body))
                    ToxiTextField(
                        part,
                        stringResource(R.string.group_part_message),
                        hint = stringResource(R.string.group_part_message_hint),
                        inputTransformation = maxUtf8Bytes(GroupLimits.PART_MESSAGE),
                        lineLimits = TextFieldLineLimits.MultiLine(1, 3),
                    )
                }
            }
        }

        InfoOverlay.Delete -> ToxiDialog(
            title = stringResource(R.string.group_delete_chat_title),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                overlay = null
                actions.onDelete()
            },
            dismissText = cancel,
            onDismiss = { overlay = null },
            destructive = true,
        ) { Text(stringResource(R.string.group_delete_chat_body, state.name)) }
    }
}

@Composable
private fun Header(state: GroupInfoState) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.m),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Avatar(state.name, state.chatId, size = 72.dp)
        Text(state.name, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text(
            statusLabel(state.status),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (state.topic.isNotBlank()) {
            Text(state.topic, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
    }
}

/** The chat ID with copy and share, and what someone can do with it, which depends on the privacy state. */
@Composable
private fun ChatIdSection(state: GroupInfoState, actions: GroupInfoActions) {
    Section(stringResource(R.string.group_chat_id)) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            KeyText(state.chatId)
            Text(
                stringResource(
                    if (state.privacy == GroupPrivacy.Public) {
                        R.string.group_chat_id_public
                    } else {
                        R.string.group_chat_id_private
                    },
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                QuietButton(stringResource(R.string.action_copy), actions.onCopyChatId, icon = ToxiIcons.Copy)
                QuietButton(stringResource(R.string.share), actions.onShareChatId, icon = ToxiIcons.Share)
            }
        }
    }
}

/** The group's settings as toxcore reported them; the founder's controls for them are not part of Toxi yet. */
@Composable
private fun AboutSection(state: GroupInfoState) {
    Section(stringResource(R.string.group_about)) {
        val public = state.privacy == GroupPrivacy.Public
        ListRow(
            stringResource(if (public) R.string.group_privacy_public else R.string.group_privacy_private),
            supporting = stringResource(
                if (public) R.string.group_privacy_public_summary else R.string.group_privacy_private_summary,
            ),
            leading = { Icon(if (public) ToxiIcons.Globe else ToxiIcons.Lock, contentDescription = null) },
        )
        ListRow(
            stringResource(if (state.hasPassword) R.string.group_has_password else R.string.group_no_password),
            supporting = stringResource(R.string.group_password_summary),
            leading = { Icon(ToxiIcons.Key, contentDescription = null) },
        )
        ListRow(
            stringResource(R.string.group_voice),
            supporting = stringResource(
                when (state.voice) {
                    GroupVoice.All -> R.string.group_voice_all
                    GroupVoice.Moderators -> R.string.group_voice_moderators
                    GroupVoice.Founder -> R.string.group_voice_founder
                },
            ),
            leading = { Icon(ToxiIcons.Chat, contentDescription = null) },
        )
    }
}

@Composable
private fun YouSection(state: GroupInfoState, actions: GroupInfoActions, onRename: () -> Unit) {
    Section(stringResource(R.string.group_you)) {
        ListRow(
            stringResource(R.string.group_self_name),
            supporting = state.selfName,
            leading = { Icon(ToxiIcons.User, contentDescription = null) },
            trailing = if (state.member) {
                { Icon(ToxiIcons.Edit, contentDescription = null) }
            } else {
                null
            },
            onClick = if (state.member) onRename else null,
        )
        ListRow(
            stringResource(R.string.group_your_role),
            supporting = roleLabel(state.selfRole),
            leading = { Icon(ToxiIcons.ShieldCheck, contentDescription = null) },
        )
        SwitchRow(
            stringResource(R.string.group_mute_notifications),
            checked = state.muted,
            onCheckedChange = actions.onMute,
            supporting = stringResource(R.string.group_mute_summary),
            leading = { Icon(ToxiIcons.BellOff, contentDescription = null) },
        )
    }
}

/**
 * Inviting friends (while toxcore can send an invite), then the members with their roles and whether they
 * are there. A member who is there can be written to privately, if the user's role allows it.
 */
@Composable
private fun MembersSection(state: GroupInfoState, actions: GroupInfoActions, onInvite: () -> Unit) {
    val here = state.members.count { it.online }
    Section(pluralStringResource(R.plurals.group_members_here, here, here)) {
        if (state.canInvite) {
            ListRow(
                stringResource(R.string.group_invite_friends),
                leading = { Icon(ToxiIcons.UserPlus, contentDescription = null) },
                onClick = onInvite,
            )
        }
        for (member in state.members) {
            val canWrite = state.canWritePrivately && !member.self && member.online
            val name = if (member.self) stringResource(R.string.group_member_you, member.name) else member.name
            ListRow(
                name,
                supporting = listOf(
                    roleLabel(member.role),
                    stringResource(if (member.online) R.string.group_member_here else R.string.group_member_away),
                ).joinToString(" · "),
                leading = { Avatar(member.name, member.publicKey, size = 40.dp) },
                trailing = if (canWrite) {
                    {
                        Icon(
                            ToxiIcons.Chat,
                            contentDescription = stringResource(R.string.group_write_privately, member.name),
                        )
                    }
                } else {
                    null
                },
                onClick = if (canWrite) {
                    { actions.onWritePrivately(member.publicKey) }
                } else {
                    null
                },
            )
        }
    }
    Text(
        stringResource(R.string.group_members_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.l),
    )
}

/** The friends who are online, to invite one; if none is, it says that an invite needs them online. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InviteSheet(friends: List<InviteFriendRow>, onInvite: (String) -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.group_invite_friends)) {
        Text(
            stringResource(if (friends.isEmpty()) R.string.group_invite_none_online else R.string.group_invite_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
        )
        for (friend in friends) {
            ListRow(
                friend.name,
                leading = { Avatar(friend.name, friend.publicKey, size = 40.dp) },
                trailing = { Icon(ToxiIcons.Send, contentDescription = null) },
                onClick = { onInvite(friend.publicKey) },
            )
        }
    }
}

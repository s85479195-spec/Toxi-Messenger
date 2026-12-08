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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.KeyText
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.QuietButton
import im.toxi.app.ui.design.RadioRow
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.SwitchRow
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.domain.tox.MAX_GROUP_PEER_LIMIT

/** What the info screen of a group shows; made by [groupInfoState]. */
@Immutable
data class GroupInfoState(
    val chatId: String,
    val name: String,
    val topic: String = "",
    val status: GroupStatus = GroupStatus.Connected,
    val privacy: GroupPrivacy = GroupPrivacy.Private,
    val hasPassword: Boolean = false,
    val voice: GroupVoice = GroupVoice.All,
    /** With the lock only moderators and the founder may set the topic. */
    val topicLocked: Boolean = true,
    /** 0 while toxcore does not know it: the group has not synced yet. */
    val peerLimit: Int = 0,
    val selfName: String = "",
    val selfRole: GroupRole = GroupRole.User,
    /** toxcore has the group; false once left, or missing from the profile. */
    val member: Boolean = true,
    val muted: Boolean = false,
    /** The user first, then the members Toxi saw join since the start, each with what the user may do. */
    val members: List<MemberRow> = emptyList(),
    /** toxcore is connected or connecting to the group, which an invite needs. */
    val canInvite: Boolean = false,
    /** The role and the topic lock let the user set the topic, and the group is not disconnected. */
    val canSetTopic: Boolean = false,
    /** The founder's controls: topic lock, who can write, privacy, password and member limit. */
    val canChangeSettings: Boolean = false,
    /** The user is the founder, but the controls need the group connected. */
    val settingsNeedConnection: Boolean = false,
    val canDisconnect: Boolean = false,
    val canReconnect: Boolean = false,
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
    val onSetRole: (peerKey: String, role: GroupRole) -> Unit = { _, _ -> },
    /** After the confirmation. */
    val onKick: (peerKey: String) -> Unit = {},
    val onSetIgnored: (peerKey: String, ignored: Boolean) -> Unit = { _, _ -> },
    /** The trimmed topic; empty removes it. */
    val onSetTopic: (topic: String) -> Unit = {},
    val onSetTopicLock: (locked: Boolean) -> Unit = {},
    val onSetVoice: (voice: GroupVoice) -> Unit = {},
    /** After the confirmation. */
    val onSetPrivacy: (privacy: GroupPrivacy) -> Unit = {},
    /** A new password, or null to remove it after the confirmation. */
    val onSetPassword: (password: String?) -> Unit = {},
    val onSetPeerLimit: (limit: Int) -> Unit = {},
    /** After the confirmation. */
    val onDisconnect: () -> Unit = {},
    val onReconnect: () -> Unit = {},
)

private enum class InfoOverlay {
    Rename,
    Invite,
    Leave,
    Delete,
    Member,
    Kick,
    Topic,
    Voice,
    Privacy,
    Password,
    RemovePassword,
    PeerLimit,
    Disconnect,
}

/**
 * Everything Toxi knows about a group: its chat ID (to pass on), its settings, the user's name and role in
 * it, muting, and the members with their roles. Everyone sees the settings; only who may change them gets the
 * controls, as toxcore checks the roles (GroupCapabilities). A member opens what the user may do with them:
 * write privately, give a role, remove them, ignore them on this device. Nothing is offered that the role does
 * not allow. Then disconnecting or connecting again, leaving, and deleting the chat once left.
 */
@Composable
fun GroupInfoScreen(
    state: GroupInfoState,
    actions: GroupInfoActions,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
) {
    var overlay by rememberSaveable { mutableStateOf<InfoOverlay?>(null) }
    var memberKey by rememberSaveable { mutableStateOf<String?>(null) }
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
                SettingsSection(state, actions, open = { overlay = it })
                YouSection(state, actions, onRename = { overlay = InfoOverlay.Rename })
                MembersSection(
                    state,
                    onInvite = { overlay = InfoOverlay.Invite },
                    onMember = {
                        memberKey = it
                        overlay = InfoOverlay.Member
                    },
                )
                ConnectionSection(state, actions, onDisconnect = { overlay = InfoOverlay.Disconnect })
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

    val close = { overlay = null }
    val member = state.members.find { it.publicKey == memberKey && !it.self }
    when (overlay) {
        null -> {}
        InfoOverlay.Rename -> RenameDialog(state, actions, close)
        InfoOverlay.Invite -> InviteSheet(
            friends = state.friends,
            onInvite = {
                close()
                actions.onInvite(it)
            },
            onDismiss = close,
        )
        InfoOverlay.Leave -> LeaveDialog(state, actions, close)
        InfoOverlay.Delete -> ConfirmDialog(
            title = stringResource(R.string.group_delete_chat_title),
            body = stringResource(R.string.group_delete_chat_body, state.name),
            confirm = stringResource(R.string.delete),
            destructive = true,
            onConfirm = actions.onDelete,
            onClose = close,
        )
        // A member who is no longer listed (the list changed under the sheet) has nothing to offer.
        InfoOverlay.Member -> if (member != null) {
            MemberSheet(member, actions, onKick = { overlay = InfoOverlay.Kick }, onClose = close)
        }
        InfoOverlay.Kick -> if (member != null) {
            ConfirmDialog(
                title = stringResource(R.string.group_kick_title, member.name),
                body = stringResource(R.string.group_kick_body, member.name),
                confirm = stringResource(R.string.group_kick_confirm),
                destructive = true,
                onConfirm = { actions.onKick(member.publicKey) },
                onClose = close,
            )
        }
        InfoOverlay.Topic -> TopicDialog(state, actions, close)
        InfoOverlay.Voice -> VoiceDialog(state, actions, close)
        InfoOverlay.Privacy -> {
            val toPublic = state.privacy == GroupPrivacy.Private
            ConfirmDialog(
                title = stringResource(
                    if (toPublic) R.string.group_make_public_title else R.string.group_make_private_title,
                    state.name,
                ),
                body = stringResource(
                    if (toPublic) R.string.group_make_public_body else R.string.group_make_private_body,
                ),
                confirm = stringResource(if (toPublic) R.string.group_make_public else R.string.group_make_private),
                // Announcing the group in the DHT cannot be taken back.
                destructive = toPublic,
                onConfirm = { actions.onSetPrivacy(if (toPublic) GroupPrivacy.Public else GroupPrivacy.Private) },
                onClose = close,
            )
        }
        InfoOverlay.Password -> PasswordDialog(
            state,
            actions,
            onRemove = { overlay = InfoOverlay.RemovePassword },
            onClose = close,
        )
        InfoOverlay.RemovePassword -> ConfirmDialog(
            title = stringResource(R.string.group_password_remove_title),
            body = stringResource(R.string.group_password_remove_body),
            confirm = stringResource(R.string.group_password_remove),
            destructive = true,
            onConfirm = { actions.onSetPassword(null) },
            onClose = close,
        )
        InfoOverlay.PeerLimit -> PeerLimitDialog(state, actions, close)
        InfoOverlay.Disconnect -> ConfirmDialog(
            title = stringResource(R.string.group_disconnect_title, state.name),
            body = stringResource(R.string.group_disconnect_body),
            confirm = stringResource(R.string.group_disconnect),
            onConfirm = actions.onDisconnect,
            onClose = close,
        )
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

/** A row that opens its control only for who may use it; for everyone else it only says how things are. */
@Composable
private fun SettingRow(title: String, supporting: String, icon: Painter, onEdit: (() -> Unit)?) {
    ListRow(
        title,
        supporting = supporting,
        leading = { Icon(icon, contentDescription = null) },
        trailing = if (onEdit != null) {
            { Icon(ToxiIcons.Edit, contentDescription = null) }
        } else {
            null
        },
        onClick = onEdit,
    )
}

/**
 * The group's settings as toxcore reported them, for everyone. The topic can be edited where the role and the
 * topic lock allow it; the founder's controls (topic lock, who can write, privacy, password, member limit) are
 * there only for the founder, and only while the group is not disconnected.
 */
@Composable
private fun SettingsSection(state: GroupInfoState, actions: GroupInfoActions, open: (InfoOverlay) -> Unit) {
    val founder = state.canChangeSettings
    fun edit(overlay: InfoOverlay): (() -> Unit)? = if (founder) {
        { open(overlay) }
    } else {
        null
    }
    Section(stringResource(R.string.group_about)) {
        SettingRow(
            stringResource(R.string.group_topic),
            state.topic.ifBlank { stringResource(R.string.group_topic_none) },
            ToxiIcons.Info,
            if (state.canSetTopic) {
                { open(InfoOverlay.Topic) }
            } else {
                null
            },
        )
        if (founder) {
            SwitchRow(
                stringResource(R.string.group_topic_lock_switch),
                checked = state.topicLocked,
                onCheckedChange = actions.onSetTopicLock,
                supporting = stringResource(R.string.group_topic_lock_switch_summary),
                leading = { Icon(ToxiIcons.Lock, contentDescription = null) },
            )
        } else {
            SettingRow(
                stringResource(R.string.group_topic_lock_title),
                stringResource(if (state.topicLocked) R.string.group_topic_lock_on else R.string.group_topic_lock_off),
                ToxiIcons.Lock,
                null,
            )
        }
        SettingRow(
            stringResource(R.string.group_voice),
            voiceLabel(state.voice),
            ToxiIcons.Chat,
            edit(InfoOverlay.Voice),
        )
        val public = state.privacy == GroupPrivacy.Public
        SettingRow(
            stringResource(if (public) R.string.group_privacy_public else R.string.group_privacy_private),
            stringResource(
                if (public) R.string.group_privacy_public_summary else R.string.group_privacy_private_summary,
            ),
            if (public) ToxiIcons.Globe else ToxiIcons.Lock,
            edit(InfoOverlay.Privacy),
        )
        SettingRow(
            stringResource(if (state.hasPassword) R.string.group_has_password else R.string.group_no_password),
            stringResource(R.string.group_password_summary),
            ToxiIcons.Key,
            edit(InfoOverlay.Password),
        )
        if (state.peerLimit > 0) {
            SettingRow(
                stringResource(R.string.group_peer_limit),
                pluralStringResource(R.plurals.group_peer_limit_value, state.peerLimit, state.peerLimit),
                ToxiIcons.Users,
                edit(InfoOverlay.PeerLimit),
            )
        }
    }
    if (state.settingsNeedConnection) Note(stringResource(R.string.group_settings_need_connection))
}

@Composable
private fun voiceLabel(voice: GroupVoice) = stringResource(
    when (voice) {
        GroupVoice.All -> R.string.group_voice_all
        GroupVoice.Moderators -> R.string.group_voice_moderators
        GroupVoice.Founder -> R.string.group_voice_founder
    },
)

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.l),
    )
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

/** Role, whether the member is there, and whether the user ignores them. */
@Composable
private fun memberSummary(member: MemberRow): String = buildList {
    add(roleLabel(member.role))
    add(stringResource(if (member.online) R.string.group_member_here else R.string.group_member_away))
    if (member.ignored) add(stringResource(R.string.group_member_ignored))
}.joinToString(" · ")

/**
 * Inviting friends (while toxcore can send an invite), then the members with their roles, whether they are
 * there and whether the user ignores them. A member with something the user may do opens it.
 */
@Composable
private fun MembersSection(state: GroupInfoState, onInvite: () -> Unit, onMember: (String) -> Unit) {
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
            val name = if (member.self) stringResource(R.string.group_member_you, member.name) else member.name
            val open = !member.self && member.hasActions
            ListRow(
                name,
                supporting = memberSummary(member),
                leading = { Avatar(member.name, member.publicKey, size = 40.dp) },
                trailing = if (open) {
                    { Icon(ToxiIcons.ChevronRight, contentDescription = null) }
                } else {
                    null
                },
                onClick = if (open) {
                    { onMember(member.publicKey) }
                } else {
                    null
                },
            )
        }
    }
    Note(stringResource(R.string.group_members_note))
}

/**
 * What the user may do with one member, and nothing else: write privately, give one of the roles the user's
 * role allows (each said in a line), remove them (asked first), ignore them or no longer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MemberSheet(member: MemberRow, actions: GroupInfoActions, onKick: () -> Unit, onClose: () -> Unit) {
    fun closing(action: () -> Unit): () -> Unit = {
        onClose()
        action()
    }
    // Opened all the way, so that every action and what it does can be seen at once.
    ToxiBottomSheet(
        onDismiss = onClose,
        title = member.name,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                memberSummary(member),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
            )
            if (member.canWritePrivately) {
                ListRow(
                    stringResource(R.string.group_member_write_privately),
                    leading = { Icon(ToxiIcons.Chat, contentDescription = null) },
                    onClick = closing { actions.onWritePrivately(member.publicKey) },
                )
            }
            for (role in member.roles) {
                // Nobody can be made founder; GroupPermissions never offers it.
                val (action, summary) = roleChange(role) ?: continue
                ListRow(
                    stringResource(action),
                    supporting = stringResource(summary),
                    leading = { Icon(ToxiIcons.ShieldCheck, contentDescription = null) },
                    onClick = closing { actions.onSetRole(member.publicKey, role) },
                )
            }
            if (member.canKick) {
                ListRow(
                    stringResource(R.string.group_kick),
                    supporting = stringResource(R.string.group_kick_summary),
                    leading = { Icon(ToxiIcons.Ban, contentDescription = null) },
                    onClick = onKick,
                )
            }
            if (member.canIgnore) {
                ListRow(
                    stringResource(if (member.ignored) R.string.group_unignore else R.string.group_ignore),
                    supporting = stringResource(
                        if (member.ignored) R.string.group_unignore_summary else R.string.group_ignore_summary,
                    ),
                    leading = {
                        Icon(if (member.ignored) ToxiIcons.Eye else ToxiIcons.EyeOff, contentDescription = null)
                    },
                    onClick = closing { actions.onSetIgnored(member.publicKey, !member.ignored) },
                )
                Text(
                    stringResource(R.string.group_ignore_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
                )
            }
        }
    }
}

/** What giving [role] is called, and what the role may do; null for founder, which nobody can be made. */
private fun roleChange(role: GroupRole): Pair<Int, Int>? = when (role) {
    GroupRole.Moderator -> R.string.group_make_moderator to R.string.group_make_moderator_summary
    GroupRole.User -> R.string.group_make_member to R.string.group_make_member_summary
    GroupRole.Observer -> R.string.group_make_observer to R.string.group_make_observer_summary
    GroupRole.Founder -> null
}

/** Disconnecting while the group is reachable, connecting again after that. */
@Composable
private fun ConnectionSection(state: GroupInfoState, actions: GroupInfoActions, onDisconnect: () -> Unit) {
    if (!state.canDisconnect && !state.canReconnect) return
    Section(stringResource(R.string.group_connection)) {
        if (state.canDisconnect) {
            ListRow(
                stringResource(R.string.group_disconnect),
                supporting = stringResource(R.string.group_disconnect_summary),
                leading = { Icon(ToxiIcons.WifiOff, contentDescription = null) },
                onClick = onDisconnect,
            )
        }
        if (state.canReconnect) {
            ListRow(
                stringResource(R.string.group_reconnect),
                supporting = stringResource(R.string.group_reconnect_summary),
                leading = { Icon(ToxiIcons.Refresh, contentDescription = null) },
                onClick = actions.onReconnect,
            )
        }
    }
}

/** A question with one answer that acts; [onConfirm] runs after the dialog is gone. */
@Composable
private fun ConfirmDialog(
    title: String,
    body: String,
    confirm: String,
    onConfirm: () -> Unit,
    onClose: () -> Unit,
    destructive: Boolean = false,
) {
    ToxiDialog(
        title = title,
        confirmText = confirm,
        onConfirm = {
            onClose()
            onConfirm()
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        destructive = destructive,
    ) {
        Text(body, modifier = Modifier.verticalScroll(rememberScrollState()))
    }
}

@Composable
private fun RenameDialog(state: GroupInfoState, actions: GroupInfoActions, onClose: () -> Unit) {
    val name = rememberTextFieldState(state.selfName)
    ToxiDialog(
        title = stringResource(R.string.group_self_name),
        confirmText = stringResource(R.string.group_save),
        onConfirm = {
            onClose()
            actions.onSetSelfName(name.text.toString().trim())
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        confirmEnabled = name.text.isNotBlank(),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(stringResource(R.string.group_self_name_body))
            SelfNameField(name)
        }
    }
}

@Composable
private fun LeaveDialog(state: GroupInfoState, actions: GroupInfoActions, onClose: () -> Unit) {
    val part = rememberTextFieldState()
    ToxiDialog(
        title = stringResource(R.string.group_leave_title, state.name),
        confirmText = stringResource(R.string.group_leave),
        onConfirm = {
            onClose()
            actions.onLeave(part.text.toString().trim())
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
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

/** The topic, at most toxcore's limit; an empty one removes it. Saved only if it changed. */
@Composable
private fun TopicDialog(state: GroupInfoState, actions: GroupInfoActions, onClose: () -> Unit) {
    val topic = rememberTextFieldState(state.topic)
    val text = topic.text.toString().trim()
    ToxiDialog(
        title = stringResource(R.string.group_topic),
        confirmText = stringResource(R.string.group_save),
        onConfirm = {
            onClose()
            actions.onSetTopic(text)
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        confirmEnabled = text != state.topic,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(
                stringResource(
                    if (state.topicLocked) R.string.group_topic_body_locked else R.string.group_topic_body_unlocked,
                ),
            )
            ToxiTextField(
                topic,
                stringResource(R.string.group_topic),
                hint = stringResource(R.string.group_topic_hint),
                inputTransformation = maxUtf8Bytes(GroupLimits.TOPIC),
                lineLimits = TextFieldLineLimits.MultiLine(1, 4),
            )
        }
    }
}

@Composable
private fun VoiceDialog(state: GroupInfoState, actions: GroupInfoActions, onClose: () -> Unit) {
    var choice by rememberSaveable { mutableStateOf(state.voice) }
    ToxiDialog(
        title = stringResource(R.string.group_voice),
        confirmText = stringResource(R.string.group_save),
        onConfirm = {
            onClose()
            actions.onSetVoice(choice)
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        confirmEnabled = choice != state.voice,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.group_voice_body), modifier = Modifier.padding(bottom = Spacing.s))
            Column(Modifier.selectableGroup()) {
                for (voice in GroupVoice.entries) {
                    RadioRow(voiceLabel(voice), selected = choice == voice, onClick = { choice = voice })
                }
            }
        }
    }
}

/** Sets or changes the password; with one set, removing it is offered too (asked first). */
@Composable
private fun PasswordDialog(
    state: GroupInfoState,
    actions: GroupInfoActions,
    onRemove: () -> Unit,
    onClose: () -> Unit,
) {
    val password = rememberTextFieldState()
    val error = passwordError(password)
    ToxiDialog(
        title = stringResource(
            if (state.hasPassword) R.string.group_password_change_title else R.string.group_password_set_title,
        ),
        confirmText = stringResource(R.string.group_save),
        onConfirm = {
            onClose()
            actions.onSetPassword(password.text.toString())
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        confirmEnabled = password.text.isNotEmpty() && error == null,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.group_password_dialog_body))
            ToxiPasswordField(password, stringResource(R.string.group_password_new), error = error)
            if (state.hasPassword) {
                QuietButton(stringResource(R.string.group_password_remove), onRemove, icon = ToxiIcons.Trash)
            }
        }
    }
}

/** The member limit, from 1 to what toxcore keeps (16 bits). */
@Composable
private fun PeerLimitDialog(state: GroupInfoState, actions: GroupInfoActions, onClose: () -> Unit) {
    val field = rememberTextFieldState(state.peerLimit.takeIf { it > 0 }?.toString().orEmpty())
    val limit = field.text.toString().trim().toIntOrNull()?.takeIf { it in 1..MAX_GROUP_PEER_LIMIT }
    ToxiDialog(
        title = stringResource(R.string.group_peer_limit),
        confirmText = stringResource(R.string.group_save),
        onConfirm = {
            onClose()
            limit?.let(actions.onSetPeerLimit)
        },
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onClose,
        confirmEnabled = limit != null && limit != state.peerLimit,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            Text(stringResource(R.string.group_peer_limit_body))
            ToxiTextField(
                field,
                stringResource(R.string.group_peer_limit_field),
                error = if (limit == null && field.text.isNotEmpty()) {
                    stringResource(R.string.group_peer_limit_error, MAX_GROUP_PEER_LIMIT)
                } else {
                    null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
        }
    }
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

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.truncated
import im.toxi.app.ui.chat.dayLabel
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.BannerTone
import im.toxi.app.ui.design.DateSeparator
import im.toxi.app.ui.design.EmptyState
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.Mascot
import im.toxi.app.ui.design.MascotArt
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiSnackbarHost
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.MessageType
import kotlinx.coroutines.launch

private const val MAX_CONFIRM_DELETE_STRING_LENGTH = 20
private const val INPUT_MAX_LINES = 5
private const val DISABLED_CONTAINER = 0.12f
private const val DISABLED_CONTENT = 0.38f
private const val END_SLOP_PX = 48

/** Test tags of the parts of the screen that have no text of their own. */
object GroupChatTags {
    const val INPUT = "group-input"
    const val LIST = "group-list"
}

/** The member a message goes to privately. */
@Immutable
data class PrivateTarget(val publicKey: String, val name: String)

/** What the group chat shows besides the text being written. */
@Immutable
data class GroupChatState(
    val chatId: String,
    val name: String,
    val status: GroupStatus,
    val privacy: GroupPrivacy = GroupPrivacy.Private,
    /** How many other members are there now, as far as Toxi saw them join since the start. */
    val othersHere: Int = 0,
    /** The chat, oldest first; null until it is loaded. */
    val items: List<GroupItem>? = null,
    val privateTo: PrivateTarget? = null,
    /** Why nothing can be sent now, null if it can. */
    val sendBlock: SendBlock? = null,
    /** The user's role allows private messages, so a received message offers to answer privately. */
    val canWritePrivately: Boolean = false,
    /** The user has a name in the group, which toxcore needs to connect again. */
    val canReconnect: Boolean = false,
)

/** What the user can do in the group chat. */
class GroupChatActions(
    val onBack: () -> Unit = {},
    val onOpenInfo: () -> Unit = {},
    /** The trimmed, non-blank text; the field has been cleared. */
    val onSend: (text: String, type: MessageType) -> Unit = { _, _ -> },
    val onWritePrivately: (peerKey: String) -> Unit = {},
    val onWriteToAll: () -> Unit = {},
    /** Connect to the group again; with a password if the user typed one. */
    val onReconnect: (password: String?) -> Unit = {},
    val onCopy: (text: String) -> Unit = {},
    /** After the confirmation: deletes the message on this device. */
    val onDelete: (messageId: Long) -> Unit = {},
    val onOpenLink: (uri: String) -> Unit = {},
)

private sealed interface Overlay {
    data class Menu(val key: Long) : Overlay
    data class ConfirmDelete(val key: Long) : Overlay
    data object Password : Overlay
}

/**
 * The chat of a group: its name and how it stands, what toxcore reported if it is not connected (with what
 * can be done about it), the messages, and the bar to write in. Sending works only while the group is
 * connected: NGC delivers to the members who are there at that moment, and Toxi keeps nothing for later; the
 * bar says why it cannot send otherwise. [snackbar] shows what went wrong when sending.
 */
@Composable
fun GroupChatScreen(
    state: GroupChatState,
    input: TextFieldState,
    actions: GroupChatActions,
    modifier: Modifier = Modifier,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    listState: LazyListState = rememberLazyListState(),
    now: () -> Long = System::currentTimeMillis,
) {
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    Scaffold(
        modifier = modifier,
        topBar = { GroupTopBar(state, actions.onBack, actions.onOpenInfo) },
        snackbarHost = { ToxiSnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            StatusBanner(state, actions, onPassword = { overlay = Overlay.Password })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val items = state.items
                when {
                    items == null -> {}

                    items.isEmpty() -> EmptyState(
                        title = stringResource(R.string.group_chat_empty_title),
                        body = stringResource(R.string.group_chat_empty_body),
                        art = { Mascot(MascotArt.Chat) },
                        modifier = Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()),
                    )

                    else -> MessageList(items, listState, now, actions.onOpenLink) { overlay = Overlay.Menu(it) }
                }
            }
            InputArea(state, input, actions)
        }
    }

    val cancel = stringResource(android.R.string.cancel)
    when (val shown = overlay) {
        null -> {}

        is Overlay.Menu -> {
            val item = state.items?.find { it.key == shown.key } as? GroupTextItem
            if (item == null) {
                SideEffect { overlay = null }
            } else {
                MessageMenu(
                    item = item,
                    canWritePrivately = state.canWritePrivately,
                    onDismiss = { overlay = null },
                    onCopy = {
                        overlay = null
                        actions.onCopy(item.text)
                    },
                    onWritePrivately = { key ->
                        overlay = null
                        actions.onWritePrivately(key)
                    },
                    onDelete = { overlay = Overlay.ConfirmDelete(shown.key) },
                )
            }
        }

        is Overlay.ConfirmDelete -> {
            val item = state.items?.find { it.key == shown.key } as? GroupTextItem
            if (item == null) {
                SideEffect { overlay = null }
            } else {
                ToxiDialog(
                    title = stringResource(R.string.delete_message),
                    confirmText = stringResource(R.string.delete),
                    onConfirm = {
                        overlay = null
                        actions.onDelete(shown.key)
                    },
                    dismissText = cancel,
                    onDismiss = { overlay = null },
                ) {
                    Text(
                        stringResource(
                            R.string.group_delete_message_confirm,
                            item.text.truncated(MAX_CONFIRM_DELETE_STRING_LENGTH),
                        ),
                    )
                }
            }
        }

        Overlay.Password -> {
            val password = rememberTextFieldState()
            val error = passwordError(password)
            ToxiDialog(
                title = stringResource(R.string.group_password_retry_title),
                confirmText = stringResource(R.string.group_reconnect),
                onConfirm = {
                    overlay = null
                    actions.onReconnect(password.text.toString())
                },
                dismissText = cancel,
                onDismiss = { overlay = null },
                confirmEnabled = password.text.isNotEmpty() && error == null,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    Text(stringResource(R.string.group_password_retry_body))
                    ToxiPasswordField(password, stringResource(R.string.group_password), error = error)
                }
            }
        }
    }
}

/**
 * Back, the group (its avatar, name and how it stands: connected with how many others are there, or what
 * toxcore reported), and the info button. The group opens its info too.
 */
@Composable
private fun GroupTopBar(state: GroupChatState, onBack: () -> Unit, onOpenInfo: () -> Unit) {
    val status = when {
        state.status != GroupStatus.Connected -> statusLabel(state.status)
        state.othersHere == 0 -> stringResource(R.string.group_alone)
        else -> pluralStringResource(R.plurals.group_others_here, state.othersHere, state.othersHere)
    }
    val info = stringResource(R.string.group_info)
    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .heightIn(min = 64.dp)
                .padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlainIconButton(ToxiIcons.Back, stringResource(R.string.navigate_back), onBack)
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = Spacing.touchTarget)
                    .clickable(onClick = onOpenInfo)
                    .clearAndSetSemantics {
                        contentDescription = "${state.name}, $status"
                        role = Role.Button
                        onClick(info) {
                            onOpenInfo()
                            true
                        }
                    }
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Avatar(state.name, state.chatId, size = 40.dp)
                Column {
                    Text(
                        state.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        status,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (state.status == GroupStatus.Connected) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.toxiColors.away
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PlainIconButton(ToxiIcons.Info, info, onOpenInfo)
        }
    }
}

/**
 * What toxcore reported about the group while it is not connected, and what can be done: connect again
 * (with another password if the members did not take it). While connected and alone, that nobody gets what
 * is sent now.
 */
@Composable
private fun StatusBanner(state: GroupChatState, actions: GroupChatActions, onPassword: () -> Unit) {
    val reconnect = stringResource(R.string.group_reconnect) to { actions.onReconnect(null) }
    val retry = if (state.canReconnect) reconnect else null
    val openInfo = stringResource(R.string.group_info) to actions.onOpenInfo
    // A public group toxcore looks up again in the DHT. A private one it reaches only through peers it saved,
    // and after a join was refused it has none: there, connecting again would wait in vain (GROUPS_DESIGN §10).
    val public = state.privacy == GroupPrivacy.Public
    val lookUp = if (public) retry else null
    when (state.status) {
        GroupStatus.Connected -> if (state.othersHere == 0) {
            Banner(
                stringResource(R.string.group_banner_alone),
                icon = ToxiIcons.Users,
                action = stringResource(R.string.group_invite_friends) to actions.onOpenInfo,
            )
        }

        GroupStatus.Connecting -> Banner(stringResource(R.string.group_banner_connecting), icon = ToxiIcons.Clock)

        GroupStatus.Disconnected ->
            Banner(stringResource(R.string.group_banner_disconnected), tone = BannerTone.Warning, action = retry)

        GroupStatus.WrongPassword -> if (public) {
            Banner(
                stringResource(R.string.group_banner_wrong_password),
                tone = BannerTone.Error,
                icon = ToxiIcons.Key,
                action = if (state.canReconnect) stringResource(R.string.group_password_enter) to onPassword else null,
            )
        } else {
            Banner(
                stringResource(R.string.group_banner_wrong_password_private),
                tone = BannerTone.Error,
                icon = ToxiIcons.Key,
                action = openInfo,
            )
        }

        GroupStatus.Full ->
            Banner(stringResource(R.string.group_banner_full), tone = BannerTone.Warning, action = lookUp)

        GroupStatus.NotFound ->
            Banner(stringResource(R.string.group_banner_not_found), tone = BannerTone.Warning, action = lookUp)

        // toxcore keeps the group after a kick, and drops invites to it until it is left. Tox has no ban: toxcore
        // takes back whoever connects again, also to a private group through the peers it saved
        // (GroupModerationFlowTest); without those, only a new invite helps, which the banner says.
        GroupStatus.Kicked -> Banner(
            stringResource(if (public) R.string.group_banner_kicked_public else R.string.group_banner_kicked_private),
            tone = BannerTone.Error,
            action = retry,
        )

        GroupStatus.Left -> Banner(stringResource(R.string.group_banner_left), icon = ToxiIcons.LogOut)

        GroupStatus.Missing -> Banner(stringResource(R.string.group_banner_missing), tone = BannerTone.Warning)
    }
}

/** What was at the bottom of the list when it was last composed. */
private class Followed {
    var newestKey: Long? = null
    var started = false
}

/**
 * The messages, newest at the bottom, laid out from there. The list follows a new message only if its end
 * was in view, or if the user sent it.
 */
@Composable
private fun MessageList(
    items: List<GroupItem>,
    listState: LazyListState,
    now: () -> Long,
    onOpenLink: (String) -> Unit,
    onMenu: (Long) -> Unit,
) {
    val newest = items.lastOrNull()
    val followed = remember { Followed() }
    SideEffect {
        if (followed.newestKey != newest?.key) {
            // Still the layout from before the change: the next measure pass applies the new rows.
            val atEnd = Snapshot.withoutReadObservation { listState.isAtEnd() }
            val ownNew = (newest as? GroupTextItem)?.outgoing == true
            if (followed.started && (atEnd || ownNew)) listState.requestScrollToItem(0)
            followed.newestKey = newest?.key
        }
        followed.started = true
    }

    val today = now()
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.s),
            modifier = Modifier.fillMaxSize().testTag(GroupChatTags.LIST),
        ) {
            items(
                count = items.size,
                key = { items[items.lastIndex - it].key },
                contentType = { items[items.lastIndex - it]::class },
            ) { index ->
                when (val item = items[items.lastIndex - index]) {
                    is GroupDayItem -> DateSeparator(dayLabel(item.time, today))
                    is GroupTextItem -> GroupTextMessage(item, { onMenu(item.key) }, onOpenLink)
                }
            }
        }

        val away by remember(listState) { derivedStateOf { !listState.isAtEnd() } }
        val scope = rememberCoroutineScope()
        if (away) {
            val still = LocalReduceMotion.current
            PlainIconButton(
                icon = ToxiIcons.ChevronDown,
                contentDescription = stringResource(R.string.chat_jump_to_newest),
                onClick = {
                    scope.launch { if (still) listState.scrollToItem(0) else listState.animateScrollToItem(0) }
                },
                tile = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.m),
            )
        }
    }
}

private fun LazyListState.isAtEnd(): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset < END_SLOP_PX

/** Copy, answer privately (received messages, where the role allows it) and delete on this device. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageMenu(
    item: GroupTextItem,
    canWritePrivately: Boolean,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    onWritePrivately: (String) -> Unit,
    onDelete: () -> Unit,
) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.message)) {
        ListRow(
            stringResource(R.string.action_copy),
            leading = { Icon(ToxiIcons.Copy, contentDescription = null) },
            onClick = onCopy,
        )
        val peer = item.peerKey
        if (!item.outgoing && peer != null && canWritePrivately) {
            ListRow(
                stringResource(
                    R.string.group_reply_privately,
                    item.peerName.ifBlank { stringResource(R.string.group_member_unnamed) },
                ),
                leading = { Icon(ToxiIcons.Reply, contentDescription = null) },
                onClick = { onWritePrivately(peer) },
            )
        }
        ListRow(
            stringResource(R.string.delete),
            supporting = stringResource(R.string.group_delete_message_local),
            leading = { Icon(ToxiIcons.Trash, contentDescription = null) },
            onClick = onDelete,
        )
    }
}

/**
 * Above the field: whom a private message goes to (with the way back to the whole group), and why nothing
 * can be sent now. Then the field and the send button; a long press on it sends an action.
 */
@Composable
private fun InputArea(state: GroupChatState, input: TextFieldState, actions: GroupChatActions) {
    val target = state.privateTo
    if (target != null) {
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
            Row(
                Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Icon(
                    ToxiIcons.User,
                    contentDescription = null,
                    tint = MaterialTheme.toxiColors.highlight,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    stringResource(R.string.group_private_to, target.name),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.toxiColors.highlight,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                PlainIconButton(ToxiIcons.Close, stringResource(R.string.group_write_to_all), actions.onWriteToAll)
            }
        }
    }
    val block = state.sendBlock
    if (block != null) {
        Text(
            sendBlockText(block, target?.name.orEmpty()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
        )
    }
    InputBar(
        input,
        canSend = block == null,
        placeholder = if (target != null) {
            stringResource(R.string.group_private_message)
        } else {
            stringResource(R.string.group_message_to_all)
        },
        onSend = actions.onSend,
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InputBar(
    input: TextFieldState,
    canSend: Boolean,
    placeholder: String,
    onSend: (String, MessageType) -> Unit,
) {
    val hasText by remember(input) { derivedStateOf { input.text.isNotBlank() } }
    val enabled = canSend && hasText
    val send = { type: MessageType ->
        val text = input.text.toString().trim()
        if (canSend && text.isNotEmpty()) {
            input.clearText()
            onSend(text, type)
        }
    }
    val second = MaterialTheme.toxiColors.second
    val container = MaterialTheme.colorScheme.surfaceContainer
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        OutlinedTextField(
            state = input,
            placeholder = { Text(placeholder) },
            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = INPUT_MAX_LINES),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            shape = MaterialTheme.shapes.medium,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = second,
                cursorColor = second,
                selectionColors = TextSelectionColors(
                    handleColor = second,
                    backgroundColor = second.copy(alpha = 0.35f),
                ),
                focusedContainerColor = container,
                unfocusedContainerColor = container,
            ),
            modifier = Modifier
                .weight(1f)
                .testTag(GroupChatTags.INPUT)
                .semantics { contentDescription = placeholder },
        )
        Box(Modifier.heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
            var menu by rememberSaveable { mutableStateOf(false) }
            val haptics = rememberHaptics()
            val colors = MaterialTheme.toxiColors
            val onSurface = MaterialTheme.colorScheme.onSurface
            val shape = RoundedCornerShape(Radius.iconButton)
            // The filled send button of the design system, built here because it also takes a long press.
            Box(
                Modifier
                    .size(Spacing.touchTarget)
                    .clip(shape)
                    .background(if (enabled) colors.fill else onSurface.copy(alpha = DISABLED_CONTAINER), shape)
                    .combinedClickable(
                        enabled = enabled,
                        role = Role.Button,
                        onLongClickLabel = stringResource(R.string.send_as_action),
                        onLongClick = {
                            // Accessibility services can run the action of a disabled button.
                            if (enabled) {
                                haptics.longPress()
                                menu = true
                            }
                        },
                        onClick = { send(MessageType.Normal) },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ToxiIcons.Send,
                    contentDescription = stringResource(R.string.send),
                    tint = if (enabled) colors.onFill else onSurface.copy(alpha = DISABLED_CONTENT),
                    modifier = Modifier.size(Spacing.xl),
                )
            }
            DropdownMenu(
                expanded = menu,
                onDismissRequest = { menu = false },
                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.send_as_action)) },
                    onClick = {
                        menu = false
                        send(MessageType.Action)
                    },
                )
            }
        }
    }
}

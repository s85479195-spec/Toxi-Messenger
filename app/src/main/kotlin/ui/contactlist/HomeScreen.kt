// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.truncated
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.Baghead
import im.toxi.app.ui.design.BagheadExpression
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.BannerTone
import im.toxi.app.ui.design.GhostButton
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.PresenceBadge
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiSnackbarHost
import im.toxi.app.ui.design.presenceLabel
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.group.AcceptInviteDialog
import im.toxi.app.ui.group.GroupInviteCard
import im.toxi.app.ui.group.GroupRowItem
import im.toxi.app.ui.group.GroupSheet
import im.toxi.app.ui.group.NewGroupSheet
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import kotlinx.coroutines.launch

private const val MAX_CONFIRM_DELETE_STRING_LENGTH = 32
private const val SHARE_TEXT_PREVIEW_LENGTH = 128
private val ContentMaxWidth = 640.dp

/** Everything the home screen can ask for. The defaults do nothing, so a test names only what it looks at. */
class HomeActions(
    val onOpenChat: (publicKey: String) -> Unit = {},
    val onOpenContactProfile: (publicKey: String) -> Unit = {},
    val onDeleteContact: (publicKey: String) -> Unit = {},
    val onOpenRequest: (publicKey: String) -> Unit = {},
    val onAcceptRequest: (RequestRow) -> Unit = {},
    val onRejectRequest: (RequestRow) -> Unit = {},
    /** Brings back a request that was rejected a moment ago. */
    val onRestoreRequest: (RequestRow) -> Unit = {},
    val onShareTo: (publicKey: String) -> Unit = {},
    val onDismissShare: () -> Unit = {},
    val onProfile: () -> Unit = {},
    val onAddContact: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onQuit: () -> Unit = {},
    /** Asks OpenVPN for Android to connect the chosen profile. */
    val onVpnConnect: () -> Unit = {},
    val onVpnSettings: () -> Unit = {},
    val onOpenGroup: (chatId: String) -> Unit = {},
    val onOpenGroupInfo: (chatId: String) -> Unit = {},
    val onMuteGroup: (chatId: String, muted: Boolean) -> Unit = { _, _ -> },
    val onCreateGroup: () -> Unit = {},
    val onJoinGroup: () -> Unit = {},
    /** After the user gave their name in the group and, if needed, the password (empty for none). */
    val onAcceptGroupInvite: (inviteId: Long, selfName: String, password: String) -> Unit = { _, _, _ -> },
    val onDeclineGroupInvite: (inviteId: Long) -> Unit = {},
)

/**
 * Home: the chats with the friend requests on top, the drawer with the
 * rest of the app, and a banner while Tox has no connection.
 * [confirmQuit] is the setting "confirm quitting".
 */
@Composable
fun HomeScreen(state: HomeState, actions: HomeActions, confirmQuit: Boolean = true) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var askQuit by rememberSaveable { mutableStateOf(false) }
    var menuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by rememberSaveable { mutableStateOf<String?>(null) }
    var groupMenuFor by rememberSaveable { mutableStateOf<String?>(null) }
    var accepting by rememberSaveable { mutableStateOf<Long?>(null) }
    var newGroup by rememberSaveable { mutableStateOf(false) }
    val rejected = stringResource(R.string.home_request_rejected)
    val undo = stringResource(R.string.home_undo)

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    // Every drawer entry closes the drawer and then acts.
    fun fromDrawer(action: () -> Unit): () -> Unit = {
        scope.launch { drawer.close() }
        action()
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            HomeDrawer(
                self = state.self,
                onProfile = fromDrawer(actions.onProfile),
                onAddContact = fromDrawer(actions.onAddContact),
                onCreateGroup = fromDrawer(actions.onCreateGroup),
                onJoinGroup = fromDrawer(actions.onJoinGroup),
                onSettings = fromDrawer(actions.onSettings),
                onExport = fromDrawer(actions.onExport),
                onQuit = fromDrawer { if (confirmQuit) askQuit = true else actions.onQuit() },
            )
        },
    ) {
        Scaffold(
            topBar = {
                HomeTopBar(
                    self = state.self,
                    onMenu = { scope.launch { drawer.open() } },
                    onAddContact = actions.onAddContact,
                    onNewGroup = { newGroup = true },
                )
            },
            snackbarHost = { ToxiSnackbarHost(snackbar) },
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                if (state.vpnPause != null) {
                    // Says why there is no connection, instead of "Toxi keeps trying", which it does not.
                    Banner(
                        stringResource(R.string.vpn_paused),
                        tone = BannerTone.Warning,
                        icon = ToxiIcons.Pause,
                        action = if (state.vpnPause.canConnect) {
                            stringResource(R.string.vpn_paused_connect) to actions.onVpnConnect
                        } else {
                            stringResource(R.string.vpn_paused_settings) to actions.onVpnSettings
                        },
                    )
                } else if (state.self?.connected == false) {
                    Banner(
                        stringResource(R.string.home_not_connected),
                        tone = BannerTone.Warning,
                        icon = ToxiIcons.WifiOff,
                    )
                }
                when {
                    !state.loaded -> Unit

                    state.requests.isEmpty() && state.chats.isEmpty() &&
                        state.groups.isEmpty() && state.groupInvites.isEmpty() ->
                        HomeEmpty(
                            onAddContact = actions.onAddContact,
                            onShowToxId = actions.onProfile,
                            onNewGroup = { newGroup = true },
                        )

                    else -> HomeList(
                        state = state,
                        actions = actions,
                        onReject = { request ->
                            actions.onRejectRequest(request)
                            scope.launch {
                                snackbar.currentSnackbarData?.dismiss()
                                if (snackbar.showSnackbar(rejected, undo) == SnackbarResult.ActionPerformed) {
                                    actions.onRestoreRequest(request)
                                }
                            }
                        },
                        onMenu = { menuFor = it },
                        onDelete = { deleting = it },
                        onGroupMenu = { groupMenuFor = it },
                        onAcceptInvite = { accepting = it },
                    )
                }
            }
        }
    }

    state.chats.find { it.publicKey == menuFor }?.let { chat ->
        ContactSheet(
            chat = chat,
            onProfile = {
                menuFor = null
                actions.onOpenContactProfile(chat.publicKey)
            },
            onDelete = {
                menuFor = null
                deleting = chat.publicKey
            },
            onDismiss = { menuFor = null },
        )
    }

    state.chats.find { it.publicKey == deleting }?.let { chat ->
        ToxiDialog(
            title = stringResource(R.string.delete_contact),
            confirmText = stringResource(R.string.delete),
            onConfirm = {
                deleting = null
                actions.onDeleteContact(chat.publicKey)
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { deleting = null },
        ) {
            Text(
                stringResource(
                    R.string.contact_list_delete_contact_confirm,
                    chat.name.truncated(MAX_CONFIRM_DELETE_STRING_LENGTH),
                ),
            )
        }
    }

    state.groups.find { it.chatId == groupMenuFor }?.let { group ->
        GroupSheet(
            row = group,
            onInfo = {
                groupMenuFor = null
                actions.onOpenGroupInfo(group.chatId)
            },
            onMute = {
                groupMenuFor = null
                actions.onMuteGroup(group.chatId, it)
            },
            onDismiss = { groupMenuFor = null },
        )
    }

    state.groupInvites.find { it.id == accepting }?.let { invite ->
        AcceptInviteDialog(
            invite = invite,
            defaultName = state.self?.name.orEmpty(),
            onAccept = { name, password ->
                accepting = null
                actions.onAcceptGroupInvite(invite.id, name, password)
            },
            onDismiss = { accepting = null },
        )
    }

    if (newGroup) {
        NewGroupSheet(
            onCreate = {
                newGroup = false
                actions.onCreateGroup()
            },
            onJoin = {
                newGroup = false
                actions.onJoinGroup()
            },
            onDismiss = { newGroup = false },
        )
    }

    if (askQuit) {
        ToxiDialog(
            title = stringResource(R.string.quit),
            confirmText = stringResource(R.string.quit),
            onConfirm = {
                askQuit = false
                actions.onQuit()
            },
            dismissText = stringResource(android.R.string.cancel),
            onDismiss = { askQuit = false },
        ) { Text(stringResource(R.string.quit_confirm)) }
    }

    // Not before the contacts are read: the picker would say that there are none.
    state.share?.takeIf { state.loaded }?.let { text ->
        ShareSheet(text = text, chats = state.chats, onPick = actions.onShareTo, onDismiss = actions.onDismissShare)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTopBar(self: HomeSelf?, onMenu: () -> Unit, onAddContact: () -> Unit, onNewGroup: () -> Unit) {
    TopAppBar(
        title = {
            Column {
                Text(stringResource(R.string.app_name), maxLines = 1)
                if (self != null) {
                    // The user's own status, as the old subtitle had it.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    ) {
                        PresenceBadge(
                            if (self.connected) self.status else Presence.Offline,
                            size = 10.dp,
                            contentDescription = null,
                        )
                        Text(
                            if (self.connected) presenceLabel(self.status) else stringResource(R.string.connecting),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        },
        navigationIcon = {
            PlainIconButton(ToxiIcons.Menu, stringResource(R.string.navigation_drawer_open), onMenu)
        },
        actions = {
            PlainIconButton(ToxiIcons.Users, stringResource(R.string.group_new), onNewGroup)
            PlainIconButton(ToxiIcons.UserPlus, stringResource(R.string.add_contact), onAddContact)
        },
        // Two lines of text: the bar grows with the font size instead of clipping them.
        expandedHeight = TopAppBarDefaults.TopAppBarExpandedHeight * LocalDensity.current.fontScale.coerceIn(1f, 2f),
        colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background),
    )
}

@Composable
private fun HomeDrawer(
    self: HomeSelf?,
    onProfile: () -> Unit,
    onAddContact: () -> Unit,
    onCreateGroup: () -> Unit,
    onJoinGroup: () -> Unit,
    onSettings: () -> Unit,
    onExport: () -> Unit,
    onQuit: () -> Unit,
) {
    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer,
        drawerContentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            if (self != null) {
                val presence = if (self.connected) self.status else Presence.Offline
                Column(
                    Modifier.fillMaxWidth().padding(Spacing.l),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    Avatar(self.name, self.publicKey, size = 56.dp, presence = presence)
                    Text(
                        self.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = Spacing.s),
                    )
                    Text(
                        self.statusMessage,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
            DrawerItem(ToxiIcons.User, stringResource(R.string.profile), onProfile)
            DrawerItem(ToxiIcons.UserPlus, stringResource(R.string.add_contact), onAddContact)
            DrawerItem(ToxiIcons.Users, stringResource(R.string.group_create), onCreateGroup)
            DrawerItem(ToxiIcons.Link, stringResource(R.string.group_join_by_id), onJoinGroup)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DrawerItem(ToxiIcons.Settings, stringResource(R.string.settings), onSettings)
            DrawerItem(ToxiIcons.Upload, stringResource(R.string.export_tox_save), onExport)
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            DrawerItem(ToxiIcons.LogOut, stringResource(R.string.quit), onQuit)
        }
    }
}

@Composable
private fun DrawerItem(icon: Painter, title: String, onClick: () -> Unit) {
    ListRow(title, leading = { Icon(icon, contentDescription = null) }, onClick = onClick)
}

@Composable
private fun HomeEmpty(onAddContact: () -> Unit, onShowToxId: () -> Unit, onNewGroup: () -> Unit) {
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 480.dp).padding(horizontal = Spacing.xxl, vertical = Spacing.xl),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Baghead(BagheadExpression.Neutral, size = 160.dp)
            Text(
                stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onBackground,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
            Text(
                stringResource(R.string.no_contacts_call_to_action),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            PrimaryButton(
                stringResource(R.string.add_contact),
                onAddContact,
                Modifier.fillMaxWidth().padding(top = Spacing.s),
                icon = ToxiIcons.UserPlus,
            )
            SecondaryButton(
                stringResource(R.string.home_show_tox_id),
                onShowToxId,
                Modifier.fillMaxWidth(),
                icon = ToxiIcons.QrCode,
            )
            GhostButton(
                stringResource(R.string.group_new),
                onNewGroup,
                Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun HomeList(
    state: HomeState,
    actions: HomeActions,
    onReject: (RequestRow) -> Unit,
    onMenu: (publicKey: String) -> Unit,
    onDelete: (publicKey: String) -> Unit,
    onGroupMenu: (chatId: String) -> Unit,
    onAcceptInvite: (inviteId: Long) -> Unit,
) {
    val haptics = rememberHaptics()
    val entries = remember(state.chats, state.groups) { homeEntries(state.chats, state.groups) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = ContentMaxWidth).fillMaxSize(),
            contentPadding = PaddingValues(bottom = Spacing.l),
        ) {
            if (state.requests.isNotEmpty()) {
                item(key = "requests", contentType = "header") {
                    ListHeader(stringResource(R.string.home_friend_requests))
                }
                items(state.requests, key = { "r:${it.publicKey}" }, contentType = { "request" }) { request ->
                    RequestCard(
                        request = request,
                        onOpen = { actions.onOpenRequest(request.publicKey) },
                        onAccept = {
                            haptics.confirm()
                            actions.onAcceptRequest(request)
                        },
                        onReject = { onReject(request) },
                    )
                }
            }
            if (state.groupInvites.isNotEmpty()) {
                item(key = "invites", contentType = "header") {
                    ListHeader(stringResource(R.string.group_invites))
                }
                items(state.groupInvites, key = { "i:${it.id}" }, contentType = { "invite" }) { invite ->
                    GroupInviteCard(
                        invite = invite,
                        onAccept = { onAcceptInvite(invite.id) },
                        onDecline = { actions.onDeclineGroupInvite(invite.id) },
                    )
                }
            }
            if ((state.requests.isNotEmpty() || state.groupInvites.isNotEmpty()) && entries.isNotEmpty()) {
                item(key = "chats", contentType = "header") { ListHeader(stringResource(R.string.home_chats)) }
            }
            items(entries, key = { it.key }, contentType = { it::class }) { entry ->
                when (entry) {
                    is HomeEntry.Contact -> {
                        val chat = entry.row
                        ChatRowItem(
                            chat = chat,
                            onClick = { actions.onOpenChat(chat.publicKey) },
                            onLongClick = {
                                haptics.longPress()
                                onMenu(chat.publicKey)
                            },
                            onProfile = { actions.onOpenContactProfile(chat.publicKey) },
                            onDelete = { onDelete(chat.publicKey) },
                        )
                    }

                    is HomeEntry.Group -> {
                        val group = entry.row
                        GroupRowItem(
                            row = group,
                            onClick = { actions.onOpenGroup(group.chatId) },
                            onLongClick = {
                                haptics.longPress()
                                onGroupMenu(group.chatId)
                            },
                            onInfo = { actions.onOpenGroupInfo(group.chatId) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ListHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.toxiColors.accent,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = Spacing.l, end = Spacing.l, top = Spacing.l, bottom = Spacing.s)
            .semantics { heading() },
    )
}

/** A friend request with its two answers in sight. All Tox tells us about the sender is the key and the message. */
@Composable
private fun RequestCard(request: RequestRow, onOpen: () -> Unit, onAccept: () -> Unit, onReject: () -> Unit) {
    // The card stays until the database has dropped the request. A second tap in that time must not
    // answer again: accepting twice would put the request's message into the chat twice.
    var answered by remember(request.publicKey) { mutableStateOf(false) }
    Surface(
        onClick = onOpen,
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = Spacing.xs),
    ) {
        Column(Modifier.padding(Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                Icon(
                    ToxiIcons.UserPlus,
                    contentDescription = null,
                    tint = MaterialTheme.toxiColors.accent,
                    modifier = Modifier.padding(top = Spacing.xxs),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                    Text(
                        request.publicKey,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (request.message.isNotBlank()) {
                        Text(
                            request.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
            ) {
                GhostButton(
                    stringResource(R.string.reject),
                    onClick = {
                        answered = true
                        onReject()
                    },
                    enabled = !answered,
                )
                PrimaryButton(
                    stringResource(R.string.accept),
                    onClick = {
                        answered = true
                        onAccept()
                    },
                    enabled = !answered,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRowItem(
    chat: ChatRow,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onProfile: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val presence = presenceLabel(chat.presence)
    val unread = stringResource(R.string.home_unread)
    val profile = stringResource(R.string.profile)
    val delete = stringResource(R.string.delete_contact)
    val time = remember(chat.lastActivity) {
        if (chat.lastActivity != 0L) formatLastActivity(context, chat.lastActivity) else null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics {
                // Presence and unread are drawn as signs; say them.
                stateDescription = if (chat.unread) "$presence, $unread" else presence
                customActions = listOf(
                    CustomAccessibilityAction(profile) {
                        onProfile()
                        true
                    },
                    CustomAccessibilityAction(delete) {
                        onDelete()
                        true
                    },
                )
            }
            .defaultMinSize(minHeight = 72.dp)
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        // The name stands next to the avatar and the presence is in the row's state.
        Box(Modifier.clearAndSetSemantics {}) {
            Avatar(
                chat.name,
                chat.publicKey,
                picture = rememberAvatarPicture(chat.avatarUri),
                presence = chat.presence,
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        chat.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = if (chat.unread) FontWeight.Bold else FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (chat.fingerprint != null) {
                        Text(
                            chat.fingerprint,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            modifier = Modifier.padding(start = Spacing.s),
                        )
                    }
                }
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
                val (line, color) = when (val l = chat.line) {
                    ChatLine.None -> null to MaterialTheme.colorScheme.onSurfaceVariant
                    ChatLine.Typing -> stringResource(R.string.contact_typing) to MaterialTheme.toxiColors.second
                    is ChatLine.Draft ->
                        stringResource(R.string.draft_message, l.text) to MaterialTheme.toxiColors.accent
                    is ChatLine.Status -> l.text to MaterialTheme.colorScheme.onSurfaceVariant
                }
                if (line != null) {
                    if (chat.line is ChatLine.Draft) {
                        Icon(
                            ToxiIcons.Edit,
                            contentDescription = null,
                            tint = color,
                            modifier = Modifier.padding(end = Spacing.xs).size(16.dp),
                        )
                    }
                    Text(
                        line,
                        style = MaterialTheme.typography.bodyMedium,
                        color = color,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(Modifier.weight(1f))
                }
                if (chat.unread) {
                    Box(
                        Modifier
                            .padding(start = Spacing.s)
                            .size(10.dp)
                            .background(MaterialTheme.toxiColors.fill, CircleShape),
                    )
                }
            }
        }
    }
}

/** What the long press on a chat offers: the contact's profile and deleting the contact. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactSheet(chat: ChatRow, onProfile: () -> Unit, onDelete: () -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = chat.name) {
        Text(
            stringResource(R.string.home_public_key) + ": " + fingerprintOf(chat.publicKey) + "…",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
        )
        ListRow(
            stringResource(R.string.profile),
            leading = { Icon(ToxiIcons.User, contentDescription = null) },
            onClick = onProfile,
        )
        ListRow(
            stringResource(R.string.delete_contact),
            leading = { Icon(ToxiIcons.Trash, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            onClick = onDelete,
        )
    }
}

/** Picks the contact that gets a text another app shared with Toxi. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareSheet(text: String, chats: List<ChatRow>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.receive_share_share_to)) {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
        ) {
            Text(
                text.truncated(SHARE_TEXT_PREVIEW_LENGTH),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(Spacing.m),
            )
        }
        if (chats.isEmpty()) {
            Text(
                stringResource(R.string.no_contacts_call_to_action),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(Spacing.l),
            )
        }
        LazyColumn {
            items(chats, key = { it.publicKey }) { chat ->
                ListRow(
                    chat.name,
                    // One tap sends, so every row says whose key it is: names can be the same or missing.
                    supporting = presenceLabel(chat.presence) + " · " + fingerprintOf(chat.publicKey),
                    leading = {
                        Box(Modifier.clearAndSetSemantics {}) {
                            Avatar(
                                chat.name,
                                chat.publicKey,
                                size = 40.dp,
                                picture = rememberAvatarPicture(chat.avatarUri),
                                presence = chat.presence,
                            )
                        }
                    },
                    onClick = { onPick(chat.publicKey) },
                )
            }
        }
        Spacer(Modifier.height(Spacing.s))
    }
}

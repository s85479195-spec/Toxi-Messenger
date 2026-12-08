// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
import im.toxi.app.ui.design.CountBadge
import im.toxi.app.ui.design.GhostButton
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.PresenceBadge
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.SearchField
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiSnackbarHost
import im.toxi.app.ui.design.presenceLabel
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.group.AcceptInviteDialog
import im.toxi.app.ui.group.GroupInviteCard
import im.toxi.app.ui.group.GroupRow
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
    /** Puts away the note that recommends exporting the profile; it does not come back. */
    val onDismissExportReminder: () -> Unit = {},
    val onQuit: () -> Unit = {},
    /** Asks OpenVPN for Android to connect the chosen profile. */
    val onVpnConnect: () -> Unit = {},
    val onVpnSettings: () -> Unit = {},
    val onOpenGroup: (chatId: String) -> Unit = {},
    val onOpenGroupInfo: (chatId: String) -> Unit = {},
    val onMuteGroup: (chatId: String, muted: Boolean) -> Unit = { _, _ -> },
    val onPinGroup: (chatId: String, pinned: Boolean) -> Unit = { _, _ -> },
    val onMarkGroupRead: (chatId: String) -> Unit = {},
    val onMuteContact: (publicKey: String, muted: Boolean) -> Unit = { _, _ -> },
    val onPinContact: (publicKey: String, pinned: Boolean) -> Unit = { _, _ -> },
    val onMarkContactRead: (publicKey: String) -> Unit = {},
    val onCreateGroup: () -> Unit = {},
    val onJoinGroup: () -> Unit = {},
    /** After the user gave their name in the group and, if needed, the password (empty for none). */
    val onAcceptGroupInvite: (inviteId: Long, selfName: String, password: String) -> Unit = { _, _, _ -> },
    val onDeclineGroupInvite: (inviteId: Long) -> Unit = {},
)

/**
 * Home: the chats with the friend requests on top, the drawer with the
 * rest of the app, and a banner while Tox has no connection. The chats
 * can be searched and filtered; a long press offers the quick actions.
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
    val search = rememberTextFieldState()
    var filter by rememberSaveable { mutableStateOf(HomeFilter.All) }
    val rejected = stringResource(R.string.home_request_rejected)
    val undo = stringResource(R.string.home_undo)

    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    // Back first ends a search, then leaves.
    BackHandler(enabled = !drawer.isOpen && search.text.isNotEmpty()) { search.clearText() }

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
                if (state.exportReminder) {
                    Banner(
                        stringResource(R.string.home_export_reminder),
                        icon = ToxiIcons.Key,
                        action = stringResource(R.string.home_export_reminder_export) to actions.onExport,
                        dismiss = stringResource(R.string.home_export_reminder_dismiss) to
                            actions.onDismissExportReminder,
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
                        search = search,
                        filter = filter,
                        onFilter = { filter = it },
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
            quick = contactQuickActions(chat, actions) { menuFor = null },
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
            quick = groupQuickActions(group, actions) { groupMenuFor = null },
            onInfo = {
                groupMenuFor = null
                actions.onOpenGroupInfo(group.chatId)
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
    search: TextFieldState,
    filter: HomeFilter,
    onFilter: (HomeFilter) -> Unit,
    onReject: (RequestRow) -> Unit,
    onMenu: (publicKey: String) -> Unit,
    onDelete: (publicKey: String) -> Unit,
    onGroupMenu: (chatId: String) -> Unit,
    onAcceptInvite: (inviteId: Long) -> Unit,
) {
    val haptics = rememberHaptics()
    val entries = remember(state.chats, state.groups) { homeEntries(state.chats, state.groups) }
    val query = search.text.toString()
    val shown = remember(entries, filter, query) { filterEntries(entries, filter, query) }
    // Requests and invites wait for an answer; they stand above the chats unless the user narrowed the list down.
    val showPending = filter == HomeFilter.All && query.isBlank()
    val requests = if (showPending) state.requests else emptyList()
    val invites = if (showPending) state.groupInvites else emptyList()
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            Modifier.widthIn(max = ContentMaxWidth).fillMaxSize(),
            contentPadding = PaddingValues(bottom = Spacing.l),
        ) {
            if (entries.isNotEmpty()) {
                item(key = "search", contentType = "search") {
                    SearchField(
                        search,
                        stringResource(R.string.home_search),
                        Modifier.padding(start = Spacing.l, end = Spacing.l, top = Spacing.s),
                        icon = ToxiIcons.Search,
                    )
                }
                item(key = "filters", contentType = "filters") { FilterRow(filter, onFilter) }
            }
            if (requests.isNotEmpty()) {
                item(key = "requests", contentType = "header") {
                    ListHeader(stringResource(R.string.home_friend_requests))
                }
                items(requests, key = { "r:${it.publicKey}" }, contentType = { "request" }) { request ->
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
            if (invites.isNotEmpty()) {
                item(key = "invites", contentType = "header") {
                    ListHeader(stringResource(R.string.group_invites))
                }
                items(invites, key = { "i:${it.id}" }, contentType = { "invite" }) { invite ->
                    GroupInviteCard(
                        invite = invite,
                        onAccept = { onAcceptInvite(invite.id) },
                        onDecline = { actions.onDeclineGroupInvite(invite.id) },
                    )
                }
            }
            if ((requests.isNotEmpty() || invites.isNotEmpty()) && shown.isNotEmpty()) {
                item(key = "chats", contentType = "header") { ListHeader(stringResource(R.string.home_chats)) }
            }
            items(shown, key = { it.key }, contentType = { it::class }) { entry ->
                when (entry) {
                    is HomeEntry.Contact -> {
                        val chat = entry.row
                        ChatRowItem(
                            chat = chat,
                            quick = contactQuickActions(chat, actions),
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
                            quick = groupQuickActions(group, actions),
                        )
                    }
                }
            }
            if (entries.isNotEmpty() && shown.isEmpty()) {
                item(key = "none", contentType = "none") { NothingShown(filter, query) }
            }
        }
    }
}

/** The filters as a row of choices, one of them chosen; the row scrolls sideways where it does not fit. */
@Composable
private fun FilterRow(filter: HomeFilter, onFilter: (HomeFilter) -> Unit) {
    val name = stringResource(R.string.home_filters)
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.l, vertical = Spacing.s)
            .semantics { contentDescription = name }
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        for (choice in HomeFilter.entries) {
            FilterChoice(filterLabel(choice), selected = choice == filter, onClick = { onFilter(choice) })
        }
    }
}

@Composable
private fun filterLabel(filter: HomeFilter): String = stringResource(
    when (filter) {
        HomeFilter.All -> R.string.home_filter_all
        HomeFilter.Unread -> R.string.home_filter_unread
        HomeFilter.Contacts -> R.string.home_filter_contacts
        HomeFilter.Groups -> R.string.home_filter_groups
    },
)

/** One filter: a pill, filled while chosen. Announced as one of a group of choices, like a radio button. */
@Composable
private fun FilterChoice(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.toxiColors
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = CircleShape,
        color = if (selected) colors.fill else scheme.surfaceContainer,
        contentColor = if (selected) colors.onFill else scheme.onSurface,
        border = if (selected) null else BorderStroke(1.dp, scheme.outlineVariant),
        modifier = Modifier
            .defaultMinSize(minHeight = Spacing.touchTarget - Spacing.s)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Box(Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s), contentAlignment = Alignment.Center) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
            )
        }
    }
}

/** Why the list is empty although there are chats: the search or the filter left none. */
@Composable
private fun NothingShown(filter: HomeFilter, query: String) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text(
            when {
                query.isNotBlank() -> stringResource(R.string.home_search_none, query.trim())
                filter == HomeFilter.Unread -> stringResource(R.string.home_filter_none_unread)
                filter == HomeFilter.Contacts -> stringResource(R.string.home_filter_none_contacts)
                else -> stringResource(R.string.home_filter_none_groups)
            },
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        if (query.isNotBlank()) {
            Text(
                stringResource(R.string.home_search_scope),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

/** The quick actions of a contact; [done] runs first, e.g. to close the sheet they are in. */
private fun contactQuickActions(chat: ChatRow, actions: HomeActions, done: () -> Unit = {}) = ChatQuickActions(
    pinned = chat.pinned,
    muted = chat.muted,
    unread = chat.hasUnread,
    onPin = {
        done()
        actions.onPinContact(chat.publicKey, it)
    },
    onMute = {
        done()
        actions.onMuteContact(chat.publicKey, it)
    },
    onMarkRead = {
        done()
        actions.onMarkContactRead(chat.publicKey)
    },
)

/** The quick actions of a group; [done] runs first, e.g. to close the sheet they are in. */
private fun groupQuickActions(group: GroupRow, actions: HomeActions, done: () -> Unit = {}) = ChatQuickActions(
    pinned = group.pinned,
    muted = group.muted,
    unread = group.unread > 0,
    onPin = {
        done()
        actions.onPinGroup(group.chatId, it)
    },
    onMute = {
        done()
        actions.onMuteGroup(group.chatId, it)
    },
    onMarkRead = {
        done()
        actions.onMarkGroupRead(group.chatId)
    },
)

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

/**
 * A contact in the chat list: avatar with presence, name, the time of the last message, and the second line (typing,
 * draft, last message or status message) with the signs for muted and pinned and the unread count. A long press
 * opens [onLongClick]'s menu; screen readers reach the same actions on the row.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatRowItem(
    chat: ChatRow,
    quick: ChatQuickActions,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onProfile: () -> Unit,
    onDelete: () -> Unit,
) {
    val context = LocalContext.current
    val presence = presenceLabel(chat.presence)
    val states = chatStates(chat.pinned, chat.muted, chat.unread, chat.unreadUncounted)
    val profile = stringResource(R.string.profile)
    val delete = stringResource(R.string.delete_contact)
    val quickActions = accessibilityActions(quick)
    val time = remember(chat.lastActivity) {
        if (chat.lastActivity != 0L) formatLastActivity(context, chat.lastActivity) else null
    }
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onLongClick = onLongClick, onClick = onClick)
            .semantics {
                // Presence, pinned, muted and unread are drawn as signs; say them.
                stateDescription = (listOf(presence) + states).joinToString(", ")
                customActions = quickActions + listOf(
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
                        fontWeight = if (chat.hasUnread) FontWeight.Bold else FontWeight.Medium,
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
                        color = if (chat.unread > 0) {
                            MaterialTheme.toxiColors.accent
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                        modifier = Modifier.padding(start = Spacing.s),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (line, color) = chatLine(chat)
                val icon = when (val l = chat.line) {
                    is ChatLine.Draft -> ToxiIcons.Edit
                    is ChatLine.Message -> if (l.kind == PreviewKind.File) ToxiIcons.Paperclip else null
                    else -> null
                }
                if (line != null) {
                    if (icon != null) {
                        Icon(
                            icon,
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
                ChatSigns(muted = chat.muted, pinned = chat.pinned, unread = chat.unread, dot = chat.unreadUncounted)
            }
        }
    }
}

/** The second line of a contact's row and its colour; null for none. */
@Composable
private fun chatLine(chat: ChatRow): Pair<String?, Color> {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    return when (val l = chat.line) {
        ChatLine.None -> null to quiet
        ChatLine.Typing -> stringResource(R.string.contact_typing) to MaterialTheme.toxiColors.second
        is ChatLine.Draft -> stringResource(R.string.draft_message, l.text) to MaterialTheme.toxiColors.accent
        is ChatLine.Status -> l.text to quiet
        is ChatLine.Message -> {
            val text = when (l.kind) {
                PreviewKind.Text -> if (l.own) stringResource(R.string.home_line_own, l.text) else l.text
                PreviewKind.Action -> if (l.own) {
                    stringResource(
                        R.string.home_line_own,
                        "* ${l.text}",
                    )
                } else {
                    "* ${l.text}"
                }
                PreviewKind.File -> stringResource(
                    if (l.own) R.string.home_line_file_own else R.string.home_line_file,
                    l.text,
                )
            }
            // Unread, the preview stands out a little.
            text to if (chat.unread > 0) MaterialTheme.colorScheme.onBackground else quiet
        }
    }
}

/**
 * The signs at the end of a chat's second line: muted, pinned, and the number of unread messages, or a dot where it
 * is not known. They are said in the row's state, so the signs themselves are not read out.
 */
@Composable
fun ChatSigns(muted: Boolean, pinned: Boolean, unread: Int, dot: Boolean = false) {
    Row(
        Modifier.clearAndSetSemantics {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        val tint = MaterialTheme.colorScheme.onSurfaceVariant
        if (muted) {
            Icon(ToxiIcons.BellOff, null, tint = tint, modifier = Modifier.padding(start = Spacing.s).size(16.dp))
        }
        if (pinned) Icon(ToxiIcons.Pin, null, tint = tint, modifier = Modifier.padding(start = Spacing.s).size(16.dp))
        if (unread > 0) {
            CountBadge(unread, Modifier.padding(start = Spacing.s))
        } else if (dot) {
            Box(
                Modifier
                    .padding(start = Spacing.s)
                    .size(10.dp)
                    .background(MaterialTheme.toxiColors.fill, CircleShape),
            )
        }
    }
}

/** What the long press on a chat offers: the quick actions, the contact's profile and deleting the contact. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ContactSheet(
    chat: ChatRow,
    quick: ChatQuickActions,
    onProfile: () -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    ToxiBottomSheet(onDismiss = onDismiss, title = chat.name) {
        Text(
            stringResource(R.string.home_public_key) + ": " + fingerprintOf(chat.publicKey) + "…",
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
        )
        ChatQuickActionRows(quick, stringResource(R.string.home_mute_contact_summary))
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

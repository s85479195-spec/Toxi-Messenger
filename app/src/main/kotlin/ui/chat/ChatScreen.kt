// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import im.toxi.app.R
import im.toxi.app.truncated
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.DateSeparator
import im.toxi.app.ui.design.Delivery
import im.toxi.app.ui.design.EmptyState
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.Mascot
import im.toxi.app.ui.design.MascotArt
import im.toxi.app.ui.design.PlainIconButton
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.SearchField
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.TypingIndicator
import im.toxi.app.ui.design.deliveryLabel
import im.toxi.app.ui.design.icon
import im.toxi.app.ui.design.presenceLabel
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.group.sendBlockText
import im.toxi.app.ui.theme.LocalReduceMotion
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val MAX_CONFIRM_DELETE_STRING_LENGTH = 20
private const val INPUT_MAX_LINES = 5
private const val DISABLED_CONTAINER = 0.12f
private const val DISABLED_CONTENT = 0.38f

/** Test tags of the parts of the screen that have no text of their own. */
object ChatTags {
    const val INPUT = "chat-input"
    const val LIST = "chat-list"
}

/** What the chat screen shows besides the text being written. */
@Immutable
data class ChatState(
    /** The contact's name, already replaced by "Unknown" if they have none. */
    val name: String,
    val publicKey: String,
    val presence: Presence,
    /** The friend's client says they are typing (`Contact.typing`). */
    val typing: Boolean = false,
    val avatar: ImageBitmap? = null,
    /** The file transfers of the conversation by id; null until they are loaded. */
    val transfers: Map<Int, FileTransfer>? = emptyMap(),
    /** The transfers that send a copy without metadata. */
    val cleaned: Set<Int> = emptySet(),
    /** Own messages toxcore took and the contact's client has not confirmed; see [deliveryOf]. */
    val awaitingReceipt: Set<Long> = emptySet(),
    val call: CallAvailability = CallAvailability.Unavailable,
    /** Start of the call with this contact on the clock of `SystemClock.elapsedRealtime`; `null` without one. */
    val callStartedAt: Long? = null,
    /** The setting "confirm before calling". */
    val confirmCall: Boolean = false,
    /** Files can only be offered while the contact is online. */
    val canAttach: Boolean = false,
    /** How many picked files are being copied without their metadata before they are offered. */
    val preparingFiles: Int = 0,
    /** The names of picked files whose metadata cannot be removed: the user is asked whether to send them. */
    val uncleanable: List<String> = emptyList(),
    /**
     * The contact sent a push URL to be woken with and the user has not answered yet. The chat only points
     * to the contact profile, where the address and what agreeing means are shown; it decides nothing.
     */
    val wakeOffer: Boolean = false,
    /** The other chats a message can be forwarded to. */
    val forwardTargets: List<ForwardTarget> = emptyList(),
    /** The search in the chat; null while it is not open. */
    val search: ChatSearch? = null,
)

/** What the user can do on the chat screen. */
class ChatActions(
    val onBack: () -> Unit = {},
    val onOpenProfile: () -> Unit = {},
    /** Open the call screen: from the call button (after the confirmation, if asked for) and the ongoing-call bar. */
    val onCall: () -> Unit = {},
    /** The call button while [ChatState.call] is [CallAvailability.Wake]: wake the contact; no call is started. */
    val onWake: () -> Unit = {},
    val onEndCall: () -> Unit = {},
    val onExportHistory: () -> Unit = {},
    /** After the confirmation. */
    val onClearHistory: () -> Unit = {},
    /** The trimmed, non-blank text; the field has been cleared. */
    val onSend: (text: String, type: MessageType) -> Unit = { _, _ -> },
    val onAttach: () -> Unit = {},
    /** The answers to the question about [ChatState.uncleanable]. */
    val onSendUncleaned: () -> Unit = {},
    val onCancelUncleaned: () -> Unit = {},
    val onCopy: (text: String) -> Unit = {},
    /** After the confirmation; the id of the message. */
    val onDelete: (messageId: Long) -> Unit = {},
    val onSaveTransfer: (transferId: Int, fileName: String) -> Unit = { _, _ -> },
    /** The message with this id goes to [ForwardTarget] as a new message of the user's. */
    val onForward: (messageId: Long, target: ForwardTarget) -> Unit = { _, _ -> },
    val onOpenLink: (uri: String) -> Unit = {},
    /** The text in the search field: "" opens the search, null closes it. */
    val onSearch: (query: String?) -> Unit = {},
    /** To the next hit: 1 for the next older one, -1 for the next newer one. */
    val onSearchStep: (step: Int) -> Unit = {},
    val transfers: TransferActions = TransferActions(),
)

private sealed interface Overlay {
    data object ConfirmCall : Overlay
    data object ConfirmClear : Overlay
    data object DeliveryLegend : Overlay
    data class Menu(val key: Long) : Overlay
    data class ConfirmDelete(val key: Long) : Overlay
    data class Forward(val key: Long) : Overlay
}

/**
 * The conversation with one contact: who it is and whether they can be
 * reached, the messages and file transfers, and the bar to write in.
 * [history] is the conversation newest first, loaded page by page.
 * [input] holds the text being written; the caller keeps it (for the draft
 * and the typing notification). [focusInput] puts the cursor into it at
 * once. [now] and [elapsedRealtime] are the clocks, replaced in tests.
 */
@Composable
fun ChatScreen(
    state: ChatState,
    history: LazyPagingItems<Message>,
    input: TextFieldState,
    actions: ChatActions,
    modifier: Modifier = Modifier,
    focusInput: Boolean = false,
    listState: LazyListState = rememberLazyListState(),
    now: () -> Long = System::currentTimeMillis,
    elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) {
    var overlay by remember { mutableStateOf<Overlay?>(null) }
    // Counts the times something asked for the cursor in the field, such as a reply.
    var focusRequests by remember { mutableIntStateOf(0) }
    val search = state.search
    val searchInput = rememberTextFieldState()
    val onSearch by rememberUpdatedState(actions.onSearch)
    if (search != null) {
        LaunchedEffect(searchInput) { snapshotFlow { searchInput.text.toString() }.collect { onSearch(it) } }
        BackHandler { onSearch(null) }
    }
    // The hit shown is brought into view once it is known where it is; below the typing indicator if any.
    val typing by rememberUpdatedState(state.typing)
    LaunchedEffect(search?.currentId, search?.position) {
        val position = search?.position ?: return@LaunchedEffect
        val index = position + if (typing) 1 else 0
        listState.scrollToItem(index)
        // Rows not read yet stand in at one height. Near the oldest message the list is placed by them, and the
        // hit could end up above the screen once the rows are read; then it is scrolled to again.
        snapshotFlow { position < history.itemCount && history.peek(position) != null }.first { it }
        listState.scrollToItem(index)
    }
    Scaffold(
        modifier = modifier,
        topBar = {
            if (search != null) {
                ChatSearchBar(searchInput) { actions.onSearch(null) }
            } else {
                ChatTopBar(
                    state = state,
                    onBack = actions.onBack,
                    onOpenProfile = actions.onOpenProfile,
                    onCall = {
                        when {
                            state.call == CallAvailability.Wake -> actions.onWake()
                            state.confirmCall -> overlay = Overlay.ConfirmCall
                            else -> actions.onCall()
                        }
                    },
                    onSearch = {
                        searchInput.clearText()
                        actions.onSearch("")
                    },
                    onExportHistory = actions.onExportHistory,
                    onClearHistory = { overlay = Overlay.ConfirmClear },
                    onDeliveryLegend = { overlay = Overlay.DeliveryLegend },
                )
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            if (state.callStartedAt != null) {
                OngoingCallBar(state.name, state.callStartedAt, elapsedRealtime, actions.onCall, actions.onEndCall)
            }
            if (state.wakeOffer) {
                Banner(
                    stringResource(R.string.wake_offer_banner, state.name),
                    icon = ToxiIcons.Bell,
                    action = stringResource(R.string.wake_offer_review) to actions.onOpenProfile,
                )
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val loading = state.transfers == null ||
                    (history.itemCount == 0 && history.loadState.refresh !is LoadState.NotLoading)
                when {
                    loading -> {}

                    history.itemCount == 0 && !state.typing -> EmptyState(
                        title = stringResource(R.string.chat_empty_title),
                        body = stringResource(R.string.chat_empty_body, state.name),
                        art = { Mascot(MascotArt.Chat) },
                        modifier = Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()),
                    )

                    else -> MessageList(
                        history = history,
                        state = state,
                        listState = listState,
                        actions = actions,
                        now = now,
                        onMenu = { overlay = Overlay.Menu(it.key) },
                    )
                }
            }
            if (state.preparingFiles > 0) {
                Text(
                    stringResource(R.string.chat_removing_metadata),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.xs),
                )
            }
            if (search != null) {
                SearchSteps(search, actions.onSearchStep)
            } else {
                InputBar(input, state.canAttach, focusInput, focusRequests, actions.onAttach) { text, type ->
                    actions.onSend(text, type)
                    // What the user sends is shown, also to someone who was reading far up in the history.
                    listState.requestScrollToItem(0)
                }
            }
        }
    }

    if (state.uncleanable.isNotEmpty()) {
        UncleanableDialog(state.uncleanable, actions.onSendUncleaned, actions.onCancelUncleaned)
    }

    val cancel = stringResource(android.R.string.cancel)
    when (val shown = overlay) {
        null -> {}

        Overlay.ConfirmCall -> ToxiDialog(
            title = stringResource(R.string.call_confirm),
            confirmText = stringResource(R.string.call),
            onConfirm = {
                overlay = null
                actions.onCall()
            },
            dismissText = cancel,
            onDismiss = { overlay = null },
        ) { Text(state.name) }

        Overlay.DeliveryLegend -> DeliveryLegend(state.name) { overlay = null }

        Overlay.ConfirmClear -> ToxiDialog(
            title = stringResource(R.string.clear_history),
            confirmText = stringResource(R.string.clear_history),
            onConfirm = {
                overlay = null
                actions.onClearHistory()
            },
            dismissText = cancel,
            onDismiss = { overlay = null },
        ) { Text(stringResource(R.string.clear_history_confirm, state.name)) }

        is Overlay.Menu -> {
            // The message may have been deleted meanwhile (history cleared from a notification, say).
            val item = history.itemOf(shown.key, rowInputs(state, now()))
            if (item == null) {
                SideEffect { overlay = null }
            } else {
                MessageMenu(
                    item = item,
                    contactName = state.name,
                    onDismiss = { overlay = null },
                    onCopy = {
                        overlay = null
                        actions.onCopy(it)
                    },
                    onDelete = { overlay = Overlay.ConfirmDelete(shown.key) },
                    onSave = { id, name ->
                        overlay = null
                        actions.onSaveTransfer(id, name)
                    },
                    onForward = { overlay = Overlay.Forward(shown.key) },
                    onReply = {
                        overlay = null
                        if (item is TextItem) {
                            input.setTextAndPlaceCursorAtEnd(withReply(input.text.toString(), replyQuote(item.text)))
                            focusRequests++
                        }
                    },
                )
            }
        }

        is Overlay.Forward -> {
            val item = history.itemOf(shown.key, rowInputs(state, now()))
            if (item == null) {
                SideEffect { overlay = null }
            } else {
                ForwardSheet(
                    file = item is TransferItem,
                    targets = state.forwardTargets,
                    onDismiss = { overlay = null },
                    onPick = {
                        overlay = null
                        actions.onForward(shown.key, it)
                    },
                )
            }
        }

        is Overlay.ConfirmDelete -> {
            val text = when (val item = history.itemOf(shown.key, rowInputs(state, now()))) {
                is TextItem -> item.text
                is TransferItem -> item.fileName
                null -> null
            }
            if (text == null) {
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
                            R.string.delete_message_confirm,
                            text.truncated(MAX_CONFIRM_DELETE_STRING_LENGTH),
                        ),
                    )
                }
            }
        }
    }
}

/**
 * Back, the contact (avatar with the presence sign, name, and a status
 * line that says "Typing…" or the presence in words), the call button and
 * the menu. The contact opens the profile. The bar grows with the font.
 */
@Composable
private fun ChatTopBar(
    state: ChatState,
    onBack: () -> Unit,
    onOpenProfile: () -> Unit,
    onCall: () -> Unit,
    onSearch: () -> Unit,
    onExportHistory: () -> Unit,
    onClearHistory: () -> Unit,
    onDeliveryLegend: () -> Unit,
) {
    val status = if (state.typing) stringResource(R.string.contact_typing) else presenceLabel(state.presence)
    val openProfile = stringResource(R.string.chat_open_profile)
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
                    .clickable(onClick = onOpenProfile)
                    .clearAndSetSemantics {
                        contentDescription = "${state.name}, $status"
                        role = Role.Button
                        onClick(openProfile) {
                            onOpenProfile()
                            true
                        }
                    }
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Avatar(state.name, state.publicKey, size = 40.dp, picture = state.avatar, presence = state.presence)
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
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            PlainIconButton(
                icon = ToxiIcons.Phone,
                // During a call with this contact the button leads back to it; while they are offline with
                // an agreed push address it wakes them.
                contentDescription = when (state.call) {
                    CallAvailability.Active -> stringResource(R.string.ongoing_call)
                    CallAvailability.Wake -> stringResource(R.string.wake_for_call, state.name)
                    else -> stringResource(R.string.call)
                },
                onClick = onCall,
                enabled = state.call != CallAvailability.Unavailable,
            )
            Box {
                var open by remember { mutableStateOf(false) }
                PlainIconButton(ToxiIcons.MoreVertical, stringResource(R.string.chat_more_options), { open = true })
                DropdownMenu(
                    expanded = open,
                    onDismissRequest = { open = false },
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chat_search)) },
                        onClick = {
                            open = false
                            onSearch()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.delivery_legend_title)) },
                        onClick = {
                            open = false
                            onDeliveryLegend()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.export_history)) },
                        onClick = {
                            open = false
                            onExportHistory()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.clear_history)) },
                        onClick = {
                            open = false
                            onClearHistory()
                        },
                    )
                }
            }
        }
    }
}

/**
 * The top bar while the chat is searched: back closes the search, the
 * field has the cursor. The keyboard's search key hides the keyboard, so
 * that the hits can be seen.
 */
@Composable
private fun ChatSearchBar(input: TextFieldState, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    val keyboard = LocalSoftwareKeyboardController.current
    Surface(color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                )
                .heightIn(min = 64.dp)
                .padding(start = Spacing.xs, end = Spacing.m),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlainIconButton(ToxiIcons.Back, stringResource(R.string.chat_search_close), onClose)
            SearchField(
                input,
                stringResource(R.string.chat_search_hint),
                Modifier.weight(1f).focusRequester(focus),
                icon = ToxiIcons.Search,
                onSearch = { keyboard?.hide() },
            )
        }
    }
}

/**
 * In place of the bar to write in while the chat is searched: which hit is
 * shown of how many (read out when it changes), or that nothing was found,
 * and the buttons to the next older and newer hit. Before anything is
 * typed it says what is searched.
 */
@Composable
private fun SearchSteps(search: ChatSearch, onStep: (Int) -> Unit) {
    val query = search.query.trim()
    val hits = search.hits
    val status = when {
        query.isEmpty() -> stringResource(R.string.chat_search_scope)
        hits == null -> stringResource(R.string.chat_search_running)
        hits.isEmpty() -> stringResource(R.string.chat_search_none, query)
        else -> stringResource(R.string.chat_search_count, search.current + 1, hits.size)
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = Spacing.l, end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            status,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            // Read out once there is a result, not for every letter typed.
            modifier = Modifier.weight(1f).semantics { if (hits != null) liveRegion = LiveRegionMode.Polite },
        )
        val count = hits?.size ?: 0
        PlainIconButton(
            ToxiIcons.ChevronUp,
            stringResource(R.string.chat_search_older),
            { onStep(1) },
            enabled = search.current < count - 1,
        )
        PlainIconButton(
            ToxiIcons.ChevronDown,
            stringResource(R.string.chat_search_newer),
            { onStep(-1) },
            enabled = count > 0 && search.current > 0,
        )
    }
}

/**
 * Shown during a call with this contact: how long it has lasted, a tap
 * leads to the call screen, and the call can be ended here.
 */
@Composable
private fun OngoingCallBar(
    name: String,
    startedAt: Long,
    elapsedRealtime: () -> Long,
    onOpen: () -> Unit,
    onEnd: () -> Unit,
) {
    val seconds by produceState((elapsedRealtime() - startedAt) / 1000, startedAt) {
        while (true) {
            delay(1000)
            value = (elapsedRealtime() - startedAt) / 1000
        }
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = Spacing.touchTarget)
                        .clickable(onClickLabel = stringResource(R.string.ongoing_call), onClick = onOpen)
                        .padding(horizontal = Spacing.l, vertical = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m),
                ) {
                    Icon(ToxiIcons.Phone, contentDescription = null, modifier = Modifier.size(Spacing.xl))
                    Column {
                        Text(
                            stringResource(R.string.in_call_with, name),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            DateUtils.formatElapsedTime(seconds.coerceAtLeast(0)),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TextButton(
                    onClick = onEnd,
                    modifier = Modifier.padding(end = Spacing.xs).heightIn(min = Spacing.touchTarget),
                ) {
                    Text(
                        stringResource(R.string.end_call),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

/** "Today", "Yesterday", else the date. */
@Composable
internal fun dayLabel(time: Long, now: Long): String {
    val zone = TimeZone.getDefault()
    val today = epochDay(now, zone)
    return remember(time, today) {
        if (today - epochDay(time, zone) in 0..1) {
            DateUtils.getRelativeTimeSpanString(time, now, DateUtils.DAY_IN_MILLIS).toString()
        } else {
            DateFormat.getDateInstance(DateFormat.LONG).format(Date(time))
        }
    }
}

/** What was at the bottom of the list when it was last composed. */
private class Followed {
    var bottomKey: Long? = null
    var newestKey: Long = Long.MIN_VALUE
    var started = false
}

/** The message with this id as the list shows it; null if it is not among the loaded ones. */
private fun LazyPagingItems<Message>.itemOf(key: Long, inputs: RowInputs): ChatItem? {
    val snapshot = itemSnapshotList
    val loaded = snapshot.items.indexOfFirst { it.id == key }
    if (loaded < 0) return null
    return messageRow(snapshot.placeholdersBefore + loaded, itemCount, ::peek, inputs)?.item
}

private fun rowInputs(state: ChatState, now: Long) = RowInputs(
    transfers = state.transfers.orEmpty(),
    cleaned = state.cleaned,
    awaiting = state.awaitingReceipt,
    contactOnline = state.presence != Presence.Offline,
    now = now,
)

/** The height a message takes until it is loaded: a guess that keeps a screen from filling with them. */
private val PLACEHOLDER_HEIGHT = 56.dp

/**
 * The messages, newest at the bottom. The list is laid out from the
 * bottom, so it opens at the newest message without measuring the ones
 * above it and stays there when the keyboard opens. Only the messages near
 * what is on the screen are loaded; the others hold their place until they
 * are. Rows have stable keys: while the user reads older messages, new ones
 * do not move what is on the screen. The list follows a new message only if
 * its end was in view, or if the user sent it.
 */
@Composable
private fun MessageList(
    history: LazyPagingItems<Message>,
    state: ChatState,
    listState: LazyListState,
    actions: ChatActions,
    now: () -> Long,
    onMenu: (ChatItem) -> Unit,
) {
    val newest = if (history.itemCount > 0) history.peek(0) else null
    // Far up in a long history the newest messages are not loaded: there is no end to follow then.
    val endLoaded = history.itemCount == 0 || newest != null
    val bottomKey = if (state.typing) TYPING_KEY else newest?.id
    val followed = remember { Followed() }
    SideEffect {
        if (endLoaded && followed.bottomKey != bottomKey) {
            // Still the layout from before the change: the next measure pass applies the new rows.
            val atEnd = Snapshot.withoutReadObservation { listState.isAtEnd() }
            val newestKey = newest?.id ?: Long.MIN_VALUE
            val ownNew = newestKey > followed.newestKey && newest?.sender == Sender.Sent
            if (followed.started && (atEnd || ownNew)) listState.requestScrollToItem(0)
            followed.bottomKey = bottomKey
            followed.newestKey = newestKey
        }
        followed.started = true
    }

    val aspectRatios = remember { mutableStateMapOf<Long, Float>() }
    val today = now()
    val inputs = rowInputs(state, today)
    val query = state.search?.query?.trim().orEmpty()
    val folded = remember(query) { if (query.isEmpty()) null else fold(query) }
    val marks = folded?.let { SearchMarks(it, state.search?.currentId) }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.s),
            modifier = Modifier.fillMaxSize().testTag(ChatTags.LIST),
        ) {
            if (state.typing) {
                item(key = TYPING_KEY, contentType = "typing") { TypingIndicator() }
            }
            items(
                count = history.itemCount,
                key = history.itemKey { it.id },
                contentType = history.itemContentType { it.type },
            ) { index ->
                // Asking for it loads it and what is around it; the neighbours are only looked at.
                if (history[index] == null) {
                    Box(Modifier.fillMaxWidth().height(PLACEHOLDER_HEIGHT))
                    return@items
                }
                val row = messageRow(index, history.itemCount, history::peek, inputs) ?: return@items
                Column {
                    row.dayAbove?.let { DateSeparator(dayLabel(it, today)) }
                    when (val item = row.item) {
                        is TextItem ->
                            TextMessage(item, state.name, { onMenu(item) }, actions.onOpenLink, marks = marks)

                        is TransferItem ->
                            TransferMessage(item, state.name, actions.transfers, aspectRatios, { onMenu(item) })
                    }
                }
            }
        }

        val away by remember(listState) { derivedStateOf { !listState.isAtEnd() } }
        // Outside the condition: the button leaves before the scroll it started has finished.
        val scope = rememberCoroutineScope()
        // While searching, the arrows of the search go through the messages; a second arrow down would be confusing.
        if (away && state.search == null) {
            val still = LocalReduceMotion.current
            // Floats over the messages, so it stands on a tile.
            PlainIconButton(
                icon = ToxiIcons.ChevronDown,
                contentDescription = stringResource(R.string.chat_jump_to_newest),
                onClick = {
                    scope.launch {
                        // From far up, the messages in between are not loaded first: jump, then glide the last bit.
                        if (still || listState.firstVisibleItemIndex > JUMP_ITEMS) listState.scrollToItem(0)
                        if (!still) listState.animateScrollToItem(0)
                    }
                },
                tile = true,
                modifier = Modifier.align(Alignment.BottomEnd).padding(Spacing.m),
            )
        }
    }
}

/** Further from the end than this many rows, "jump to the newest" jumps instead of scrolling all the way. */
private const val JUMP_ITEMS = 30

/** The end of the conversation (index 0 of the reversed list) is in view. */
private fun LazyListState.isAtEnd(): Boolean = firstVisibleItemIndex == 0 && firstVisibleItemScrollOffset < END_SLOP_PX

private const val END_SLOP_PX = 48

/**
 * What can be done with a message, as a sheet: copy and delete a text, delete and save a file. Above that,
 * for an own text message, what is known about its delivery and what that means.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageMenu(
    item: ChatItem,
    contactName: String,
    onDismiss: () -> Unit,
    onCopy: (String) -> Unit,
    onDelete: () -> Unit,
    onSave: (Int, String) -> Unit,
    onForward: () -> Unit,
    onReply: () -> Unit,
) {
    val title = when (item) {
        is TransferItem -> item.fileName.truncated(40)
        else -> stringResource(R.string.message)
    }
    ToxiBottomSheet(onDismiss = onDismiss, title = title) {
        val delivery = (item as? TextItem)?.delivery
        if (item is TextItem && delivery != null) {
            val time = timeOrEmpty(item)
            DeliveryRow(
                delivery,
                contactName,
                label = listOf(time, deliveryLabel(delivery)).filter { it.isNotEmpty() }.joinToString(" · "),
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
        if (item is TextItem) {
            ListRow(
                stringResource(R.string.reply),
                supporting = stringResource(R.string.chat_reply_supporting),
                leading = { Icon(ToxiIcons.Reply, contentDescription = null) },
                onClick = onReply,
            )
            ListRow(
                stringResource(R.string.action_copy),
                leading = { Icon(ToxiIcons.Copy, contentDescription = null) },
                onClick = { onCopy(item.text) },
            )
        }
        // Only a file this device still has can go on; an offered or sent one is read where the user picked it.
        val canForward = item is TextItem || (item is TransferItem && item.stored)
        ListRow(
            stringResource(R.string.chat_forward),
            supporting = if (canForward) null else stringResource(R.string.chat_forward_file_gone),
            leading = { Icon(ToxiIcons.Forward, contentDescription = null) },
            onClick = onForward,
            enabled = canForward,
        )
        ListRow(
            stringResource(R.string.delete),
            leading = { Icon(ToxiIcons.Trash, contentDescription = null) },
            onClick = onDelete,
        )
        if (item is TransferItem && item.stored) {
            ListRow(
                stringResource(R.string.save_as),
                leading = { Icon(ToxiIcons.Download, contentDescription = null) },
                onClick = { onSave(item.transferId, item.fileName) },
            )
        }
    }
}

/** A state with its icon, [label] (the state, or the time and the state) and what it means. */
@Composable
private fun DeliveryRow(delivery: Delivery, contactName: String, label: String = deliveryLabel(delivery)) {
    ListRow(
        label,
        supporting = when (delivery) {
            Delivery.Waiting -> stringResource(R.string.delivery_waiting_explained, contactName)
            Delivery.Sent -> stringResource(R.string.delivery_sent_explained, contactName)
            Delivery.Delivered -> stringResource(R.string.delivery_delivered_explained, contactName)
            Delivery.Request -> stringResource(R.string.delivery_request_explained)
        },
        leading = { Icon(delivery.icon, contentDescription = null) },
        modifier = Modifier.semantics(mergeDescendants = true) {},
    )
}

/**
 * The chats a message can go to, with what forwarding means: the receiver gets a new message from the user,
 * with nothing that says it was forwarded. Chats that cannot take it now say why and cannot be picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ForwardSheet(
    file: Boolean,
    targets: List<ForwardTarget>,
    onDismiss: () -> Unit,
    onPick: (ForwardTarget) -> Unit,
) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.chat_forward_title)) {
        Text(
            stringResource(R.string.chat_forward_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
        )
        if (targets.isEmpty()) {
            Text(
                stringResource(R.string.chat_forward_none),
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
            )
        }
        LazyColumn {
            items(targets, key = { it.key }) { target ->
                val refusal = target.refusal(file)
                ListRow(
                    target.name,
                    supporting = when (refusal) {
                        ForwardRefusal.FileToOffline -> stringResource(R.string.chat_forward_file_offline)
                        ForwardRefusal.FileToGroup -> stringResource(R.string.chat_forward_file_group)
                        is ForwardRefusal.Group -> sendBlockText(refusal.block, "")
                        null -> if (target is ForwardTarget.Friend && target.presence == Presence.Offline) {
                            stringResource(R.string.chat_forward_offline)
                        } else {
                            null
                        }
                    },
                    leading = {
                        when (target) {
                            is ForwardTarget.Friend -> Avatar(
                                target.name,
                                target.key,
                                size = 40.dp,
                                presence = target.presence,
                            )
                            is ForwardTarget.Group -> Icon(ToxiIcons.Users, contentDescription = null)
                        }
                    },
                    onClick = { onPick(target) },
                    enabled = refusal == null,
                )
            }
        }
    }
}

/** What the states of own messages mean, all of them; and that Tox has no "read". */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeliveryLegend(contactName: String, onDismiss: () -> Unit) {
    ToxiBottomSheet(onDismiss = onDismiss, title = stringResource(R.string.delivery_legend_title)) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            for (delivery in listOf(Delivery.Waiting, Delivery.Sent, Delivery.Delivered, Delivery.Request)) {
                DeliveryRow(delivery, contactName)
            }
            Text(
                stringResource(R.string.delivery_no_read),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
            )
        }
    }
}

/**
 * Attach, the text and send. The field grows up to [INPUT_MAX_LINES]
 * lines and scrolls beyond. Send is available once there is something
 * other than blanks; it sends the trimmed text and empties the field. A
 * long press on it offers "Send as action".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun InputBar(
    input: TextFieldState,
    canAttach: Boolean,
    focus: Boolean,
    focusRequests: Int,
    onAttach: () -> Unit,
    onSend: (String, MessageType) -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(focusRequests) { if (focus || focusRequests > 0) focusRequester.requestFocus() }

    val canSend by remember(input) { derivedStateOf { input.text.isNotBlank() } }
    val send = { type: MessageType ->
        val text = input.text.toString().trim()
        if (text.isNotEmpty()) {
            input.clearText()
            onSend(text, type)
        }
    }
    val label = stringResource(R.string.message)
    val second = MaterialTheme.toxiColors.second
    val container = MaterialTheme.colorScheme.surfaceContainer
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Box(Modifier.heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
            PlainIconButton(ToxiIcons.Paperclip, stringResource(R.string.attach_file), onAttach, enabled = canAttach)
        }
        OutlinedTextField(
            state = input,
            placeholder = { Text(label) },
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
                .focusRequester(focusRequester)
                .testTag(ChatTags.INPUT)
                .semantics { contentDescription = label },
        )
        Box(Modifier.heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
            var menu by remember { mutableStateOf(false) }
            val haptics = rememberHaptics()
            val colors = MaterialTheme.toxiColors
            val onSurface = MaterialTheme.colorScheme.onSurface
            val shape = RoundedCornerShape(Radius.iconButton)
            // The filled send button of the design system, built here because it also takes a long press.
            Box(
                Modifier
                    .size(Spacing.touchTarget)
                    .clip(shape)
                    .background(if (canSend) colors.fill else onSurface.copy(alpha = DISABLED_CONTAINER), shape)
                    .combinedClickable(
                        enabled = canSend,
                        role = Role.Button,
                        onLongClickLabel = stringResource(R.string.send_as_action),
                        onLongClick = {
                            // Accessibility services can run the action of a disabled button.
                            if (canSend) {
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
                    tint = if (canSend) colors.onFill else onSurface.copy(alpha = DISABLED_CONTENT),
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

/**
 * Asks before files go out with whatever metadata they hold. Closing the dialog any other way than with
 * "Send anyway" sends nothing.
 */
@Composable
private fun UncleanableDialog(names: List<String>, onSend: () -> Unit, onCancel: () -> Unit) {
    ToxiDialog(
        title = stringResource(R.string.chat_unclean_title),
        confirmText = stringResource(R.string.chat_unclean_send),
        onConfirm = onSend,
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onCancel,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text(pluralStringResource(R.plurals.chat_unclean_body, names.size, names.size))
            for (name in names) {
                Text(
                    name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.MiddleEllipsis,
                )
            }
        }
    }
}

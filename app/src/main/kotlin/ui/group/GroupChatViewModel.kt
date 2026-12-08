// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val STOP_TIMEOUT_MS = 5_000L

/** The chat of one group: its messages, who is there, and sending to all or to one member. */
class GroupChatViewModel @Inject constructor(
    private val groupManager: GroupManager,
    private val groupRepository: GroupRepository,
    private val groupMessageRepository: GroupMessageRepository,
    private val groupNotifier: GroupNotifier,
    private val scope: CoroutineScope,
) : ViewModel() {
    private var chatId = ChatId("")

    /** The text being written; it outlasts the view. */
    val input = TextFieldState()

    private val _privateTo = MutableStateFlow<String?>(null)

    /** The group key of the member the next message goes to privately; null for the whole group. */
    val privateTo: StateFlow<String?> = _privateTo

    private val active = MutableStateFlow(false)
    private val failures = Channel<GroupFailure>(Channel.BUFFERED)
    private val sending = Mutex()

    /** Why a message or a reconnection did not go out, once per try. */
    val sendFailures: Flow<GroupFailure> = failures.receiveAsFlow()

    /** Sets the group, before anything else is read. */
    fun setGroup(chatId: ChatId, privateTo: String?) {
        if (this.chatId == chatId) return
        this.chatId = chatId
        _privateTo.value = privateTo
        // While the chat is on the screen, what arrives is read.
        viewModelScope.launch {
            combine(active, groupManager.messages(chatId).map { it.lastOrNull()?.id }, ::Pair)
                .distinctUntilChanged()
                .collect { (shown, newest) ->
                    if (!shown || newest == null) return@collect
                    withContext(Dispatchers.IO) { groupRepository.markRead(chatId.string()) }
                }
        }
    }

    // These read the chat ID when first used, which is after setGroup.

    /** Not set until loaded; null once the group was deleted. */
    val group: LiveData<GroupChat?> by lazy { groupManager.get(chatId).asLiveData() }

    val peers: StateFlow<List<GroupPeer>> by lazy {
        groupManager.peers(chatId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())
    }

    /** The rows of the chat, null until loaded; put together off the main thread. */
    val items: StateFlow<List<GroupItem>?> by lazy {
        combine(
            groupManager.messages(chatId).distinctUntilChanged(),
            groupManager.get(chatId).map { it?.selfName.orEmpty() }.distinctUntilChanged(),
            ::Pair,
        )
            .conflate()
            .map { (messages, selfName) -> buildGroupItems(messages, selfName) }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)
    }

    /** The chat is on the screen: no notifications for the group, and what arrives is read. */
    fun setActive(shown: Boolean) {
        val id = chatId.string()
        if (shown) {
            groupNotifier.activeGroup = id
            groupNotifier.dismiss(id)
        } else if (groupNotifier.activeGroup == id) {
            groupNotifier.activeGroup = ""
        }
        active.value = shown
    }

    fun writePrivatelyTo(peerKey: String?) {
        _privateTo.value = peerKey
    }

    /**
     * Sends [text] to the group, or privately to [privateTo]. Only while the group is connected: toxcore takes
     * a message while it is still connecting too, but nobody would get it. If it is not sent, the text goes
     * back into the empty field and the failure is reported: nothing is kept to be sent later. If a long message
     * went out only in part, only the rest that did not goes back: the part that went out is in the chat.
     */
    fun send(text: String, type: MessageType) {
        val target = _privateTo.value
        // One after the other, in the order they were sent: the mutex is fair, and the coroutine starts at once.
        viewModelScope.launch {
            sending.withLock { sendNow(text, type, target) }
        }
    }

    private suspend fun sendNow(text: String, type: MessageType, target: String?) {
        val stored = withContext(Dispatchers.IO) { groupRepository.find(chatId.string()) }
        val connected = stored != null && statusOf(stored) == GroupStatus.Connected
        val result = when {
            !connected -> GroupResult.Failed(GroupFailure.Disconnected)
            target == null -> groupManager.sendMessage(chatId, text, type)
            else -> groupManager.sendPrivateMessage(chatId, PublicKey(target), text, type)
        }
        if (result is GroupResult.Failed) {
            if (input.text.isEmpty()) input.setTextAndPlaceCursorAtEnd(result.unsent ?: text)
            failures.send(result.failure)
        }
    }

    /**
     * Asks toxcore to connect to the group again, under the name it has for us there, with a new [password] if
     * one is given. toxcore takes the request for a group it has; the outcome arrives as the group's state.
     */
    fun reconnect(password: String?) {
        viewModelScope.launch {
            val result = groupManager.reconnect(chatId, password?.ifEmpty { null })
            if (result is GroupResult.Failed) failures.send(result.failure)
        }
    }

    /** Deletes the message on this device only. */
    fun delete(messageId: Long) {
        scope.launch(Dispatchers.IO) { groupMessageRepository.delete(messageId) }
    }
}

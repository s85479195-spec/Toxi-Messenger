// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.runtime.Immutable
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import im.toxi.app.ui.contactlist.fingerprintOf
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private const val STOP_TIMEOUT_MS = 5_000L

/** A friend who can be invited now: one who is online. */
@Immutable
data class InviteFriendRow(val publicKey: String, val name: String)

/** The friends who are online, by name; one without a name by the start of their key. */
fun inviteFriendRows(contacts: List<Contact>): List<InviteFriendRow> = contacts
    .filter { it.connectionStatus != ConnectionStatus.None }
    .map { InviteFriendRow(it.publicKey, it.name.ifBlank { fingerprintOf(it.publicKey) }) }
    .sortedBy { it.name.lowercase() }

/** What is known about one group, and what the user can do with it from its info screen. */
class GroupInfoViewModel @Inject constructor(
    private val groupManager: GroupManager,
    private val groupRepository: GroupRepository,
    private val contactManager: ContactManager,
    private val scope: CoroutineScope,
) : ViewModel() {
    private var chatId = ChatId("")

    /** Sets the group, before anything else is read. */
    fun setGroup(chatId: ChatId) {
        this.chatId = chatId
    }

    /** Not set until loaded; null once the group was deleted. */
    val group: LiveData<GroupChat?> by lazy { groupManager.get(chatId).asLiveData() }

    val peers: StateFlow<List<GroupPeer>> by lazy {
        groupManager.peers(chatId).stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())
    }

    /** The group keys of the members the user ignores, on this device only. */
    val ignored: StateFlow<Set<String>> by lazy {
        groupManager.ignored(chatId)
            .map { keys -> keys.mapTo(HashSet()) { it.string() } }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptySet())
    }

    /** The friends who are online now; an invite can only reach those. */
    val onlineFriends: StateFlow<List<InviteFriendRow>> = contactManager
        .getAll()
        .map(::inviteFriendRows)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    suspend fun invite(friend: String): GroupResult<Unit> = groupManager.invite(chatId, PublicKey(friend))

    suspend fun setSelfName(name: String): GroupResult<Unit> = groupManager.setSelfName(chatId, name)

    /** Only on this device: no notifications for the group. */
    fun setMuted(muted: Boolean) {
        scope.launch(Dispatchers.IO) { groupRepository.setMuted(chatId.string(), muted) }
    }

    suspend fun leave(partMessage: String): GroupResult<Unit> = groupManager.leave(chatId, partMessage)

    // Moderation and the group's settings (D4). GroupManager checks the roles toxcore has now before it calls
    // toxcore; the screen offers only what GroupCapabilities allows.

    suspend fun setRole(member: String, role: GroupRole): GroupResult<Unit> =
        groupManager.setRole(chatId, PublicKey(member), role)

    suspend fun kick(member: String): GroupResult<Unit> = groupManager.kick(chatId, PublicKey(member))

    suspend fun setIgnored(member: String, ignored: Boolean): GroupResult<Unit> =
        groupManager.setIgnored(chatId, PublicKey(member), ignored)

    /** An empty topic removes it. */
    suspend fun setTopic(topic: String): GroupResult<Unit> = groupManager.setTopic(chatId, topic)

    suspend fun setTopicLock(locked: Boolean): GroupResult<Unit> = groupManager.setTopicLock(chatId, locked)

    suspend fun setVoice(voice: GroupVoice): GroupResult<Unit> = groupManager.setVoice(chatId, voice)

    suspend fun setPrivacy(privacy: GroupPrivacy): GroupResult<Unit> = groupManager.setPrivacy(chatId, privacy)

    suspend fun setPeerLimit(limit: Int): GroupResult<Unit> = groupManager.setPeerLimit(chatId, limit)

    /** Sets or changes the password; null removes it. */
    suspend fun setPassword(password: String?): GroupResult<Unit> = groupManager.setPassword(chatId, password)

    suspend fun disconnect(): GroupResult<Unit> = groupManager.disconnect(chatId)

    /** Under the name toxcore has for the user in the group, with the password it has. */
    suspend fun reconnect(): GroupResult<Unit> = groupManager.reconnect(chatId)

    suspend fun delete(): GroupResult<Unit> = groupManager.delete(chatId)
}

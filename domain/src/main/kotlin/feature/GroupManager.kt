// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import android.util.Log
import im.tox.tox4j.core.ToxCoreConstants
import im.tox.tox4j.core.exceptions.ToxFriendByPublicKeyException
import im.tox.tox4j.core.exceptions.ToxGroupDisconnectException
import im.tox.tox4j.core.exceptions.ToxGroupSelfNameSetException
import im.tox.tox4j.exceptions.ToxException
import im.toxi.core.repository.GroupInviteRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupInvite
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.tox.GroupExitType
import im.toxi.domain.tox.GroupModeration
import im.toxi.domain.tox.GroupPeerState
import im.toxi.domain.tox.GroupState
import im.toxi.domain.tox.MAX_GROUP_PEER_LIMIT
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.ToxGroups
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "GroupManager"

/** How long after we or a peer joined a group the profile is written, with the peers toxcore keeps in it. */
const val GROUP_SAVE_DELAY_MS = 2_000L

/** Why a group action did not happen, from toxcore's error codes. */
enum class GroupFailure {
    /** toxcore does not have the group: it was left, or is missing from the profile. */
    NotMember,

    /** The peer is not in the group right now. */
    PeerNotThere,
    FriendNotFound,
    TooLong,
    Empty,
    NoPermission,

    /** Not connected to the group (yet). */
    Disconnected,

    /** toxcore could not send the packet, e.g. an invite to a friend who is offline. */
    SendFailed,

    /** toxcore did not take the password, usually because it is longer than 32 bytes. */
    BadPassword,
    BadInvite,
    BadChatId,
    NoSuchInvite,

    /** The peer has the role already. */
    SameRole,

    /** A peer limit outside 1 to MAX_GROUP_PEER_LIMIT. */
    BadPeerLimit,

    /**
     * One of the founder's settings: toxcore made the change but could not pass it on to any member yet. The
     * members get it when their apps next sync with ours; Toxi stored it.
     */
    NotPassedOn,

    /** Any other failure of toxcore, or Tox is not running. */
    Failed,
}

sealed class GroupResult<out T> {
    data class Done<out T>(val value: T) : GroupResult<T>()

    /**
     * [unsent]: when only the first parts of a long message went out, the rest that did not (the parts that went
     * out are stored as a message); null otherwise.
     */
    data class Failed(val failure: GroupFailure, val unsent: String? = null) : GroupResult<Nothing>()
}

/**
 * Keeps Toxi's group tables in step with toxcore and carries out what the user does with groups. See
 * docs/modernization/GROUPS_DESIGN.md, sections 3, 4 and 6.
 *
 * Events name groups and peers by numbers that belong to the running instance, and peer IDs are handed to the
 * next peer as soon as one leaves. The handlers therefore ask toxcore while the event is current, on the thread
 * that iterates toxcore, and queue only what goes into the database. Actions do the same around their call to
 * toxcore, under the same lock, so that the database sees events and actions in the order toxcore saw them.
 * One coroutine at a time writes the queue to the database, one entry after the other, while it is not empty.
 *
 * Groups whose row is not [GroupMembership.Member] ignore events: they were left, and toxcore may still report
 * something for them until it has removed them.
 */
@Singleton
class GroupManager @Inject constructor(
    private val scope: CoroutineScope,
    private val groupRepository: GroupRepository,
    private val messageRepository: GroupMessageRepository,
    private val inviteRepository: GroupInviteRepository,
    private val tox: ToxGroups,
) {
    private val lock = Any()

    // Per group, the peer ID -> group key of each peer toxcore reported in the running instance. Under lock.
    private val peerIds = HashMap<ChatId, MutableMap<Int, PublicKey>>()

    // Under lock.
    private var pendingSave: Job? = null

    // Per group, whom the user ignores (setIgnored), as stored in the database; read from it when first needed, then
    // kept in step with it. Under lock.
    private var ignoredPeers: MutableMap<ChatId, MutableSet<PublicKey>>? = null

    // The writes not yet done, in order, and whether a coroutine is writing them. Under writesLock.
    private val writesLock = Any()
    private val writes = ArrayDeque<() -> Unit>()
    private var writing = false

    /**
     * Told of each message received in a group we are a member of, with the group as stored then, once the
     * message is stored. Called on the coroutine that writes the database: it must not wait for long.
     */
    @Volatile
    var onReceived: ((group: GroupChat, message: GroupMessage) -> Unit)? = null

    fun getAll(): Flow<List<GroupChat>> = groupRepository.getAll()

    /** The group, or null once it was deleted. */
    fun get(chatId: ChatId): Flow<GroupChat?> = groupRepository.get(chatId.string())
    fun peers(chatId: ChatId): Flow<List<GroupPeer>> = groupRepository.getPeers(chatId.string())
    fun messages(chatId: ChatId): Flow<List<GroupMessage>> = messageRepository.get(chatId.string())
    fun invites(): Flow<List<GroupInvite>> = inviteRepository.getAll()

    /** Returns once everything toxcore reported and the actions did until now is in the database. */
    suspend fun awaitWrites() = write {}.await()

    /** Lets the group events of [listener] reach this manager. Once, before Tox starts. */
    fun attach(listener: ToxEventListener) {
        listener.groupListHandler = ::onGroupList
        listener.groupInviteHandler = ::onInvite
        listener.groupSelfJoinHandler = ::onSelfJoin
        listener.groupJoinFailHandler = { group, reason ->
            update(group) { setConnection(it, GroupConnection.Disconnected, reason) }
        }
        listener.groupPeerJoinHandler = ::onPeerJoin
        listener.groupPeerExitHandler = { group, peerId, exitType, _ -> onPeerExit(group, peerId, exitType) }
        listener.groupPeerNameHandler = { group, peerId, name ->
            updatePeer(group, peerId) { chatId, key -> setPeerName(chatId, key, name) }
        }
        listener.groupPeerStatusHandler = { group, peerId, status ->
            updatePeer(group, peerId) { chatId, key -> setPeerStatus(chatId, key, status) }
        }
        listener.groupModerationHandler = { group, _, target, event -> onModeration(group, target, event) }
        listener.groupTopicHandler = { group, topic -> update(group) { setTopic(it, topic) } }
        listener.groupPrivacyHandler = { group, privacy -> update(group) { setPrivacy(it, privacy) } }
        listener.groupVoiceHandler = { group, voice -> update(group) { setVoice(it, voice) } }
        listener.groupTopicLockHandler = { group, locked -> update(group) { setTopicLocked(it, locked) } }
        listener.groupPeerLimitHandler = { group, limit -> update(group) { setPeerLimit(it, limit) } }
        listener.groupPasswordHandler = { group, hasPassword -> update(group) { setHasPassword(it, hasPassword) } }
        listener.groupMessageHandler = { group, peerId, type, message, messageId ->
            onMessage(group, peerId, type, message, messageId, private = false)
        }
        listener.groupPrivateMessageHandler = { group, peerId, type, message, messageId ->
            onMessage(group, peerId, type, message, messageId, private = true)
        }
    }

    /**
     * A new group with us as its founder. A [password] is set right after (tox_group_new takes none); if
     * toxcore does not take it, there is no new group. Toxi does not keep it: toxcore keeps it with the group.
     */
    suspend fun create(
        name: String,
        privacy: GroupPrivacy,
        selfName: String,
        password: String? = null,
    ): GroupResult<ChatId> = act {
        val state = tox.createGroup(privacy, name, selfName, password)
        done(state.chatId, write { groupRepository.put(row(null, state, GroupConnection.Connected, null)) })
    }

    /**
     * Joins the group with [chatId], which works without an invite for public groups only; for a group toxcore
     * has already, it reconnects. Toxi does not keep [password]: toxcore keeps it with the group.
     */
    suspend fun join(chatId: ChatId, selfName: String, password: String? = null): GroupResult<ChatId> = act {
        val state = tox.joinGroup(chatId, selfName, password)
        done(state.chatId, write { put(state) })
    }

    suspend fun acceptInvite(inviteId: Long, selfName: String, password: String? = null): GroupResult<ChatId> {
        val invite = withContext(Dispatchers.Default) { inviteRepository.find(inviteId) }
            ?: return GroupResult.Failed(GroupFailure.NoSuchInvite)
        return act {
            val friend = PublicKey(invite.friendPublicKey)
            val state = tox.acceptGroupInvite(friend, invite.inviteData, selfName, password)
            val written = write {
                put(state)
                inviteRepository.delete(inviteId)
            }
            done(state.chatId, written)
        }
    }

    /** Forgets the invite. NGC has no answer for it: the friend does not learn of this. */
    suspend fun declineInvite(inviteId: Long) {
        write { inviteRepository.delete(inviteId) }.await()
    }

    /** Invites a friend, who has to be online: the invite goes over the connection to them. */
    suspend fun invite(chatId: ChatId, friend: PublicKey): GroupResult<Unit> = act {
        tox.inviteToGroup(chatId, friend)
        done(Unit)
    }

    /**
     * Leaves the group for good: toxcore deletes it with our keys and role. Toxi keeps the chat and its messages
     * as [GroupMembership.Left] until [delete]. A group toxcore does not have (any more) is only marked so.
     */
    suspend fun leave(chatId: ChatId, partMessage: String = ""): GroupResult<Unit> = act {
        try {
            tox.leaveGroup(chatId, partMessage)
        } catch (e: ToxException) {
            if (e.toGroupFailure() != GroupFailure.NotMember) throw e
        }
        peerIds.remove(chatId)
        val written = write {
            val id = chatId.string()
            groupRepository.setMembership(id, GroupMembership.Left)
            groupRepository.setConnection(id, GroupConnection.Disconnected)
            groupRepository.setAllPeersOffline(id)
        }
        done(Unit, written)
    }

    /** Deletes the chat with its peers and messages, leaving the group first if we are a member. */
    suspend fun delete(chatId: ChatId): GroupResult<Unit> {
        val stored = withContext(Dispatchers.Default) { groupRepository.find(chatId.string()) }
        if (stored?.membership == GroupMembership.Member) {
            val left = leave(chatId)
            if (left is GroupResult.Failed) return left
        }
        write { groupRepository.delete(chatId.string()) }.await()
        // The database lost whom the user ignored in the group with it.
        synchronized(lock) { ignoredPeers?.remove(chatId) }
        return GroupResult.Done(Unit)
    }

    /**
     * Sends [message] to everyone in the group who is connected right now; nobody else ever gets it. A message
     * longer than toxcore takes goes in parts. Nothing is stored if nothing could be sent; if a later part fails,
     * what was sent is stored and the failure returned.
     */
    suspend fun sendMessage(
        chatId: ChatId,
        message: String,
        type: MessageType = MessageType.Normal,
    ): GroupResult<Unit> = act {
        val sent = send(chatId, message) { part -> tox.sendGroupMessage(chatId, type, part) }
        sent.store { text, messageId ->
            GroupMessage(chatId.string(), Sender.Sent, null, "", false, type, text, messageId, now())
        }
    }

    /** Sends [message] to one peer of the group, who has to be there right now. */
    suspend fun sendPrivateMessage(
        chatId: ChatId,
        peer: PublicKey,
        message: String,
        type: MessageType = MessageType.Normal,
    ): GroupResult<Unit> = act {
        val peerId = peerIds[chatId]?.entries?.firstOrNull { it.value == peer }?.key
            ?: return@act failed(GroupFailure.PeerNotThere)
        val sent = send(chatId, message) { part -> tox.sendGroupPrivateMessage(chatId, peerId, peer, type, part) }
        sent.store { text, messageId ->
            val name = groupRepository.findPeer(chatId.string(), peer.string())?.name.orEmpty()
            GroupMessage(chatId.string(), Sender.Sent, peer.string(), name, true, type, text, messageId, now())
        }
    }

    suspend fun setTopic(chatId: ChatId, topic: String): GroupResult<Unit> = act {
        tox.setGroupTopic(chatId, topic)
        done(Unit, write { groupRepository.setTopic(chatId.string(), topic) })
    }

    /** Our name in this group only. */
    suspend fun setSelfName(chatId: ChatId, name: String): GroupResult<Unit> = act {
        // toxcore keeps the new name even if it could not tell the group (gc_set_self_nick).
        val failure = try {
            tox.setGroupSelfName(chatId, name)
            null
        } catch (e: ToxGroupSelfNameSetException) {
            if (e.code != ToxGroupSelfNameSetException.Code.FAIL_SEND) throw e
            GroupFailure.SendFailed
        }
        val written = write { groupRepository.setSelfName(chatId.string(), name) }
        if (failure == null) done(Unit, written) else failed(failure, written)
    }

    // Moderation and the founder's controls (D4). Each action checks GroupPermissions against the roles toxcore
    // has right now, then calls toxcore, which checks again. toxcore reports these changes only to the other
    // members, so what changed is written here. GroupCapabilities says what the user interface offers.

    /** Gives [peer], who has to be there, the [role]; see GroupPermissions.canSetRole. */
    suspend fun setRole(chatId: ChatId, peer: PublicKey, role: GroupRole): GroupResult<Unit> = act {
        val self = tox.groupStateOf(chatId)?.selfRole ?: return@act failed(GroupFailure.NotMember)
        val (peerId, target) = peerThere(chatId, peer) ?: return@act failed(GroupFailure.PeerNotThere)
        if (role == target.role) return@act failed(GroupFailure.SameRole)
        if (!GroupPermissions.canSetRole(self, target.role, role)) return@act failed(GroupFailure.NoPermission)
        tox.setGroupPeerRole(chatId, peerId, peer, role)
        done(Unit, write { groupRepository.setPeerRole(chatId.string(), peer.string(), role) })
    }

    /**
     * Removes [peer], who has to be there, from the group for everyone. A kick is no ban: the peer can join a
     * public group again, and toxcore takes them back into a private one too when their client connects again
     * to a member it saved (GroupModerationFlowTest). toxcore makes a moderator or an observer a user before
     * kicking them, so an observer who comes back may speak again.
     */
    suspend fun kick(chatId: ChatId, peer: PublicKey): GroupResult<Unit> = act {
        val self = tox.groupStateOf(chatId)?.selfRole ?: return@act failed(GroupFailure.NotMember)
        val (peerId, target) = peerThere(chatId, peer) ?: return@act failed(GroupFailure.PeerNotThere)
        if (!GroupPermissions.canKick(self, target.role)) return@act failed(GroupFailure.NoPermission)
        tox.kickGroupPeer(chatId, peerId, peer)
        // toxcore reports no exit to whoever kicked.
        peerIds[chatId]?.remove(peerId)
        val demoted = target.role == GroupRole.Moderator || target.role == GroupRole.Observer
        val written = write {
            groupRepository.setPeerOnline(chatId.string(), peer.string(), false)
            if (demoted) groupRepository.setPeerRole(chatId.string(), peer.string(), GroupRole.User)
        }
        done(Unit, written)
    }

    /**
     * Ignores [peer] on this device, or no longer: their messages and private messages are dropped; nobody
     * learns of it. toxcore forgets it once the peer leaves or reconnects, and keeps it in no profile, so Toxi
     * stores it and tells toxcore again whenever toxcore reports the peer, also after a restart and if they are
     * away now. It holds for the peer's key in the group: one who leaves the group and joins again has a new key.
     * Deleting the chat forgets it.
     */
    suspend fun setIgnored(chatId: ChatId, peer: PublicKey, ignored: Boolean): GroupResult<Unit> = act {
        val group = tox.groupStateOf(chatId) ?: return@act failed(GroupFailure.NotMember)
        // Nobody can ignore themselves (toxcore: SELF).
        if (peer == group.selfPublicKey) return@act failed(GroupFailure.NoPermission)
        val keys = ignores().getOrPut(chatId) { HashSet() }
        peerIdOf(chatId, peer)?.let { tox.setGroupPeerIgnored(chatId, it, peer, ignored) }
        if (ignored) keys += peer else keys -= peer
        done(Unit, write { groupRepository.setPeerIgnored(chatId.string(), peer.string(), ignored) })
    }

    /** The peers of the group that [setIgnored] ignores, as stored. */
    fun ignored(chatId: ChatId): Flow<Set<PublicKey>> = groupRepository.getIgnoredPeers(chatId.string())
        .map { keys -> keys.mapTo(HashSet(), ::PublicKey) }
        .distinctUntilChanged()

    /** With the lock, only the founder and moderators may set the topic. */
    suspend fun setTopicLock(chatId: ChatId, locked: Boolean): GroupResult<Unit> = changeSetting(
        chatId,
        { tox.setGroupTopicLock(chatId, locked) },
        { it.topicLocked == locked },
    ) { setTopicLocked(it, locked) }

    /** Who may send messages to the whole group. Private messages are not affected. */
    suspend fun setVoice(chatId: ChatId, voice: GroupVoice): GroupResult<Unit> = changeSetting(
        chatId,
        { tox.setGroupVoice(chatId, voice) },
        { it.voice == voice },
    ) { setVoice(it, voice) }

    /** Public: announced in the DHT, anyone with the chat ID may join. Private: by invite only. */
    suspend fun setPrivacy(chatId: ChatId, privacy: GroupPrivacy): GroupResult<Unit> = changeSetting(
        chatId,
        { tox.setGroupPrivacy(chatId, privacy) },
        { it.privacy == privacy },
    ) { setPrivacy(it, privacy) }

    /** How many peers may be in the group; who is in already stays when the limit is lower. */
    suspend fun setPeerLimit(chatId: ChatId, limit: Int): GroupResult<Unit> {
        if (limit !in 1..MAX_GROUP_PEER_LIMIT) return GroupResult.Failed(GroupFailure.BadPeerLimit)
        return changeSetting(
            chatId,
            { tox.setGroupPeerLimit(chatId, limit) },
            { it.peerLimit == limit },
        ) { setPeerLimit(it, limit) }
    }

    /**
     * Sets or changes the password, or removes it if [password] is null or empty. It guards only joining: every
     * member gets it with the group's shared state. Toxi stores only whether there is one.
     */
    suspend fun setPassword(chatId: ChatId, password: String?): GroupResult<Unit> {
        val hasPassword = !password.isNullOrEmpty()
        return changeSetting(
            chatId,
            { tox.changeGroupPassword(chatId, password) },
            { it.hasPassword == hasPassword },
        ) { setHasPassword(it, hasPassword) }
    }

    /** The group's password as toxcore has it, empty if there is none; read when asked for, never stored. */
    suspend fun password(chatId: ChatId): GroupResult<String> = act { done(tox.groupPassword(chatId)) }

    /**
     * Ends the connections to the group, but stays a member with keys and role; toxcore keeps the group
     * disconnected after a restart too, until [reconnect].
     */
    suspend fun disconnect(chatId: ChatId): GroupResult<Unit> = act {
        try {
            tox.disconnectGroup(chatId)
        } catch (e: ToxGroupDisconnectException) {
            if (e.code != ToxGroupDisconnectException.Code.ALREADY_DISCONNECTED) throw e
            return@act done(Unit)
        }
        // The peers leave by toxcore's events.
        done(Unit, write { groupRepository.setConnection(chatId.string(), GroupConnection.Disconnected) })
    }

    /**
     * Lets toxcore try again to reach a group it has, e.g. after [disconnect], a kick or a failed join, with our
     * keys and role ([join] would make a new member of a group toxcore does not have). [password] replaces the
     * one toxcore has for joining, if given. Whether a private group is found again depends on the addresses of
     * peers toxcore kept.
     */
    suspend fun reconnect(chatId: ChatId, password: String? = null): GroupResult<Unit> = act {
        val group = tox.groupStateOf(chatId) ?: return@act failed(GroupFailure.NotMember)
        val state = tox.joinGroup(chatId, group.selfName, password)
        done(Unit, write { put(state) })
    }

    // Called under lock. The peer's ID, if toxcore reported them in this instance and they did not leave since.
    private fun peerIdOf(chatId: ChatId, key: PublicKey): Int? =
        peerIds[chatId]?.entries?.firstOrNull { it.value == key }?.key

    // Called under lock. The peer's ID and their state, as toxcore has them now.
    private fun peerThere(chatId: ChatId, key: PublicKey): Pair<Int, GroupPeerState>? {
        val peerId = peerIdOf(chatId, key) ?: return null
        val peer = tox.groupPeerOf(chatId, peerId)?.takeIf { it.publicKey == key } ?: return null
        return peerId to peer
    }

    // [kept]: whether toxcore has the change, asked after FAIL_SEND.
    private suspend fun changeSetting(
        chatId: ChatId,
        change: () -> Unit,
        kept: (GroupState) -> Boolean,
        store: GroupRepository.(chatId: String) -> Unit,
    ): GroupResult<Unit> = act {
        val self = tox.groupStateOf(chatId)?.selfRole ?: return@act failed(GroupFailure.NotMember)
        if (!GroupPermissions.canChangeGroupSettings(self)) return@act failed(GroupFailure.NoPermission)
        try {
            change()
        } catch (e: ToxException) {
            // FAIL_SEND: no member could be sent the change right now. toxcore mostly keeps it all the same
            // (gc_founder_set_*: signed, then broadcast), and the members get it when their apps next sync with
            // ours. Locking the topic signs the topic first and takes nothing back if that cannot be sent.
            if (e.code.name != "FAIL_SEND") throw e
            val now = tox.groupStateOf(chatId)
            if (now == null || !kept(now)) return@act failed(GroupFailure.SendFailed)
            return@act failed(GroupFailure.NotPassedOn, write { groupRepository.store(chatId.string()) })
        }
        done(Unit, write { groupRepository.store(chatId.string()) })
    }

    // Called under lock, on the thread that iterates toxcore, when a peer joins: toxcore's mark is gone with the
    // peer's last connection, also after a restart. A message of the same iteration can have come before this;
    // onMessage drops it.
    private fun ignoreAgain(chatId: ChatId, peerId: Int, key: PublicKey) {
        if (!isIgnored(chatId, key)) return
        try {
            tox.setGroupPeerIgnored(chatId, peerId, key, true)
        } catch (e: ToxException) {
            Log.w(TAG, "Could not ignore a peer in group ${chatId.fingerprint()} again: ${e.code}")
        }
    }

    // Called under lock.
    private fun isIgnored(chatId: ChatId, key: PublicKey) = key in ignores()[chatId].orEmpty()

    // Called under lock. Whom the user ignores, read once from the database: before it, setIgnored queues no write
    // of its own, so the database has all of them; after it, setIgnored and delete keep both in step.
    private fun ignores(): MutableMap<ChatId, MutableSet<PublicKey>> {
        ignoredPeers?.let { return it }
        val loaded = HashMap<ChatId, MutableSet<PublicKey>>()
        for (row in groupRepository.findAllIgnoredPeers()) {
            loaded.getOrPut(ChatId(row.chatId)) { HashSet() } += PublicKey(row.publicKey)
        }
        ignoredPeers = loaded
        return loaded
    }

    // Events

    private fun onGroupList(groups: List<GroupState>): Unit = synchronized(lock) {
        // A new instance: its peer IDs start anew, and no peer is there until toxcore reports it.
        peerIds.clear()
        record {
            // Tox reads the list when the instance starts and hands it over from another coroutine: a group made or
            // joined in between is not in it, while toxcore has it and what is stored for it is newer than the list.
            // It keeps that, instead of being set not connected and missing. (Events of the instance come later:
            // it reports the list before its first iteration.)
            val reported = groups.mapTo(HashSet()) { it.chatId.string() }
            val later = groupRepository.findMembers().filter { it.chatId !in reported && hasNow(ChatId(it.chatId)) }
            groupRepository.resetTransientData()
            for (group in groups) {
                val stored = groupRepository.find(group.chatId.string())
                if (stored?.membership == GroupMembership.Left) {
                    leaveAgain(group.chatId)
                    continue
                }
                val connection = if (group.connecting) GroupConnection.Connecting else GroupConnection.Disconnected
                val reason = if (group.connecting) null else stored?.disconnectReason
                groupRepository.put(row(stored, group, connection, reason))
            }
            groupRepository.markMissing((reported + later.map { it.chatId }).toList())
            for (group in later) groupRepository.setConnection(group.chatId, group.connection, group.disconnectReason)
        }
    }

    // Asks toxcore on the writer, as leaveAgain does.
    private fun hasNow(chatId: ChatId): Boolean = try {
        tox.groupStateOf(chatId) != null
    } catch (e: ToxException) {
        Log.w(TAG, "Could not look up group ${chatId.fingerprint()}: ${e.code}")
        false
    }

    // The user left the group, but the profile was written before toxcore had removed it, e.g. by a profile
    // write right after leaving and then no other before the app ended. The user's decision stands.
    private fun leaveAgain(chatId: ChatId) {
        Log.i(TAG, "Leaving group ${chatId.fingerprint()} again, which the profile still had")
        try {
            tox.leaveGroup(chatId, "")
        } catch (e: ToxException) {
            Log.w(TAG, "Could not leave group ${chatId.fingerprint()} again: ${e.code}")
        }
    }

    private fun onInvite(friend: String, inviteData: ByteArray, groupName: String) {
        val received = now()
        record { inviteRepository.add(GroupInvite(friend, inviteData, groupName, received)) }
    }

    private fun onSelfJoin(groupNumber: Int): Unit = synchronized(lock) {
        val state = tox.groupState(groupNumber) ?: return
        record {
            member(state.chatId) { stored -> groupRepository.put(row(stored, state, GroupConnection.Connected, null)) }
        }
        saveSoon()
    }

    private fun onPeerJoin(groupNumber: Int, peerId: Int): Unit = synchronized(lock) {
        val chatId = tox.groupChatId(groupNumber) ?: return
        val peer = tox.groupPeer(groupNumber, peerId) ?: return
        peerIds.getOrPut(chatId) { HashMap() }[peerId] = peer.publicKey
        ignoreAgain(chatId, peerId, peer.publicKey)
        record {
            member(chatId) { stored ->
                // We are not one of our own peers; toxcore does not report us, but should it ever.
                if (peer.publicKey.string() == stored.selfPublicKey) return@member
                groupRepository.putPeer(
                    GroupPeer(stored.chatId, peer.publicKey.string(), peer.name, peer.role, peer.status, online = true),
                )
                groupRepository.setConnection(stored.chatId, GroupConnection.Connected)
            }
        }
        saveSoon()
    }

    private fun onPeerExit(groupNumber: Int, peerId: Int, exitType: GroupExitType): Unit = synchronized(lock) {
        val chatId = tox.groupChatId(groupNumber) ?: return
        val key = peerIds[chatId]?.remove(peerId)
        // Every peer leaves this way when our connection to the group ended: kicked, or reconnecting.
        val selfDisconnected = exitType == GroupExitType.SelfDisconnected
        val connecting = if (selfDisconnected) tox.groupState(groupNumber)?.connecting else null
        record {
            member(chatId) { stored ->
                if (key != null) groupRepository.setPeerOnline(stored.chatId, key.string(), false)
                when {
                    connecting == true -> groupRepository.setConnection(stored.chatId, GroupConnection.Connecting)
                    // Keeps the reason a kick (moderation event) gave.
                    connecting == false && stored.connection != GroupConnection.Disconnected ->
                        groupRepository.setConnection(stored.chatId, GroupConnection.Disconnected)
                }
            }
        }
    }

    // tox.h: the IDs may not name a peer the client knows, which should then update all roles. Toxi always does.
    private fun onModeration(groupNumber: Int, targetPeerId: Int, event: GroupModeration): Unit = synchronized(lock) {
        val state = tox.groupState(groupNumber) ?: return
        val roles = peerIds[state.chatId].orEmpty().mapNotNull { (peerId, key) ->
            tox.groupPeer(groupNumber, peerId)?.takeIf { it.publicKey == key }
        }
        val kickedSelf = event == GroupModeration.Kick &&
            tox.groupPeer(groupNumber, targetPeerId)?.publicKey == state.selfPublicKey
        record {
            member(state.chatId) { stored ->
                groupRepository.setSelfRole(stored.chatId, state.selfRole)
                for (peer in roles) groupRepository.setPeerRole(stored.chatId, peer.publicKey.string(), peer.role)
                if (kickedSelf) {
                    val kicked = GroupDisconnectReason.Kicked
                    groupRepository.setConnection(stored.chatId, GroupConnection.Disconnected, kicked)
                    groupRepository.setAllPeersOffline(stored.chatId)
                }
            }
        }
    }

    @Suppress("LongParameterList")
    private fun onMessage(
        groupNumber: Int,
        peerId: Int,
        type: MessageType,
        message: String,
        messageId: Int,
        private: Boolean,
    ): Unit = synchronized(lock) {
        val chatId = tox.groupChatId(groupNumber) ?: return
        val peer = tox.groupPeer(groupNumber, peerId)
        val key = peerIds[chatId]?.get(peerId) ?: peer?.publicKey
        if (key == null) {
            Log.w(TAG, "Dropping a message in group ${chatId.fingerprint()} from a peer that is gone")
            return
        }
        if (isIgnored(chatId, key)) return
        // The name now, if peer ID and key still go together; else the last one stored.
        val name = peer?.takeIf { it.publicKey == key }?.name
        val received = now()
        record {
            member(chatId) { stored ->
                val peerName = name ?: groupRepository.findPeer(stored.chatId, key.string())?.name.orEmpty()
                val row = GroupMessage(
                    stored.chatId,
                    Sender.Received,
                    key.string(),
                    peerName,
                    private,
                    type,
                    message,
                    messageId,
                    received,
                )
                messageRepository.add(row)
                onReceived?.invoke(stored, row)
            }
        }
    }

    private fun update(groupNumber: Int, change: GroupRepository.(chatId: String) -> Unit): Unit = synchronized(lock) {
        val chatId = tox.groupChatId(groupNumber) ?: return
        record { member(chatId) { groupRepository.change(it.chatId) } }
    }

    private fun updatePeer(
        groupNumber: Int,
        peerId: Int,
        change: GroupRepository.(chatId: String, key: String) -> Unit,
    ): Unit = synchronized(lock) {
        val chatId = tox.groupChatId(groupNumber) ?: return
        val key = peerIds[chatId]?.get(peerId) ?: tox.groupPeer(groupNumber, peerId)?.publicKey ?: return
        record { member(chatId) { groupRepository.change(it.chatId, key.string()) } }
    }

    // Called under lock. Writes the profile at most once per GROUP_SAVE_DELAY_MS while peers come and go.
    private fun saveSoon() {
        if (pendingSave?.isActive == true) return
        pendingSave = scope.launch {
            delay(GROUP_SAVE_DELAY_MS)
            tox.saveGroups()
        }
    }

    // Database

    private fun <T> write(block: () -> T): Deferred<T> {
        val done = CompletableDeferred<T>()
        val start = synchronized(writesLock) {
            writes.addLast {
                try {
                    done.complete(block())
                } catch (e: Exception) {
                    // Handed to whoever waits for the write; the writing coroutine goes on with the next.
                    done.completeExceptionally(e)
                }
            }
            val idle = !writing
            writing = true
            idle
        }
        if (start) scope.launch { writeQueued() }
        return done
    }

    // One coroutine at a time, and only while there is something to write: none is left running once the queue
    // is empty, so nothing of this manager outlives Tox in the app's scope.
    private fun writeQueued() {
        while (true) {
            val next = synchronized(writesLock) {
                writes.removeFirstOrNull().also { if (it == null) writing = false }
            } ?: return
            next()
        }
    }

    // For events: nobody waits for these, so a failure is only logged.
    private fun record(block: () -> Unit) {
        write(block).invokeOnCompletion { e ->
            if (e != null) Log.e(TAG, "Could not store a group event: ${e.javaClass.simpleName}")
        }
    }

    private inline fun member(chatId: ChatId, block: (GroupChat) -> Unit) {
        val stored = groupRepository.find(chatId.string()) ?: return
        if (stored.membership == GroupMembership.Member) block(stored)
    }

    // After join or accept: toxcore has the group, whatever Toxi had of it before (left, missing or nothing).
    private fun put(state: GroupState) {
        val stored = groupRepository.find(state.chatId.string())
        val connection = if (state.connecting) GroupConnection.Connecting else GroupConnection.Disconnected
        groupRepository.put(row(stored, state, connection, null))
    }

    // A group toxcore has not synced with has toxcore's defaults and no name (none can be made without one):
    // what Toxi stored of it before stays until the group has synced.
    private fun row(
        stored: GroupChat?,
        state: GroupState,
        connection: GroupConnection,
        reason: GroupDisconnectReason?,
    ): GroupChat {
        val shared = if (state.name.isEmpty() && stored != null) {
            stored
        } else {
            GroupChat(
                chatId = state.chatId.string(),
                name = state.name,
                topic = state.topic,
                privacy = state.privacy,
                voice = state.voice,
                topicLocked = state.topicLocked,
                peerLimit = state.peerLimit,
                hasPassword = state.hasPassword,
            )
        }
        return shared.copy(
            selfPublicKey = state.selfPublicKey.string(),
            selfName = state.selfName,
            selfRole = state.selfRole,
            membership = GroupMembership.Member,
            connection = connection,
            disconnectReason = reason,
        )
    }

    // Actions

    /** What an action did: its result, and what it queued for the database, which the caller waits for. */
    private class Outcome<out T>(val result: GroupResult<T>, val written: Deferred<*>?)

    private fun <T> done(value: T, written: Deferred<*>? = null) = Outcome(GroupResult.Done(value), written)
    private fun failed(failure: GroupFailure, written: Deferred<*>? = null, unsent: String? = null) =
        Outcome(GroupResult.Failed(failure, unsent), written)

    /**
     * Runs an action off the caller's thread: [block] calls toxcore and queues its writes under the lock; the
     * writes are awaited outside it. Failures of toxcore become [GroupFailure]s.
     */
    private suspend fun <T> act(block: () -> Outcome<T>): GroupResult<T> = withContext(Dispatchers.Default) {
        val outcome = try {
            synchronized(lock) { block() }
        } catch (e: ToxException) {
            Log.w(TAG, "Group action failed: ${e.code}")
            failed(e.toGroupFailure())
        } catch (e: IllegalStateException) {
            // The instance was stopped under us.
            Log.w(TAG, "Group action failed: ${e.javaClass.simpleName}")
            failed(GroupFailure.Failed)
        } catch (e: UninitializedPropertyAccessException) {
            // Tox has not been started.
            Log.w(TAG, "Group action failed: ${e.javaClass.simpleName}")
            failed(GroupFailure.Failed)
        }
        outcome.written?.await()
        outcome.result
    }

    private class Sent(val text: String, val messageId: Int, val failure: GroupFailure?, val unsent: String? = null)

    // Sends the parts of [message] until one fails; a failure of the first is thrown. Called under lock.
    private inline fun send(chatId: ChatId, message: String, sendPart: (String) -> Int): Sent {
        val sent = StringBuilder()
        var messageId = 0
        for (part in message.splitUtf8(ToxCoreConstants.GROUP_MAX_MESSAGE_LENGTH)) {
            try {
                messageId = sendPart(part)
            } catch (e: ToxException) {
                if (sent.isEmpty()) throw e
                Log.w(TAG, "Group ${chatId.fingerprint()}: a later part of a message failed: ${e.code}")
                return Sent(sent.toString(), messageId, e.toGroupFailure(), message.substring(sent.length))
            }
            sent.append(part)
        }
        return Sent(sent.toString(), messageId, null)
    }

    // Called under lock.
    private fun Sent.store(message: (text: String, messageId: Int) -> GroupMessage): Outcome<Unit> {
        val written = write { messageRepository.add(message(text, messageId)) }
        return if (failure == null) done(Unit, written) else failed(failure, written, unsent)
    }
}

private fun now() = System.currentTimeMillis()

private fun ToxException.toGroupFailure(): GroupFailure = when {
    this is ToxFriendByPublicKeyException -> GroupFailure.FriendNotFound
    else -> when (code.name) {
        "GROUP_NOT_FOUND" -> GroupFailure.NotMember
        "PEER_NOT_FOUND" -> GroupFailure.PeerNotThere
        "FRIEND_NOT_FOUND" -> GroupFailure.FriendNotFound
        "TOO_LONG" -> GroupFailure.TooLong
        "EMPTY", "INVALID" -> GroupFailure.Empty
        "PERMISSIONS" -> GroupFailure.NoPermission
        "DISCONNECTED" -> GroupFailure.Disconnected
        "FAIL_SEND", "INVITE_FAIL" -> GroupFailure.SendFailed
        "PASSWORD" -> GroupFailure.BadPassword
        "BAD_INVITE" -> GroupFailure.BadInvite
        "BAD_CHAT_ID" -> GroupFailure.BadChatId
        "ASSIGNMENT" -> GroupFailure.SameRole
        else -> GroupFailure.Failed
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.group

import im.tox.tox4j.core.exceptions.ToxGroupDisconnectException
import im.tox.tox4j.core.exceptions.ToxGroupKickPeerException
import im.tox.tox4j.core.exceptions.ToxGroupLeaveException
import im.tox.tox4j.core.exceptions.ToxGroupSendMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSendPrivateMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSetIgnoreException
import im.tox.tox4j.core.exceptions.ToxGroupSetRoleException
import im.tox.tox4j.core.exceptions.ToxGroupStateQueryException
import im.tox.tox4j.exceptions.ToxException
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import im.toxi.domain.tox.GroupPeerState
import im.toxi.domain.tox.GroupState
import im.toxi.domain.tox.ToxGroups
import im.toxi.domain.tox.chatIdOfInvite
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

fun randomChatId() = ChatId.fromBytes(Random.nextBytes(ChatId.SIZE))
fun randomKey() = PublicKey.fromBytes(Random.nextBytes(32))

/** A group as toxcore has it right after loading or creating it; [name] empty for one that has not synced. */
fun groupState(number: Int, chatId: ChatId = randomChatId(), name: String = "Gruppe", connecting: Boolean = true) =
    GroupState(
        number = number,
        chatId = chatId,
        name = name,
        topic = "",
        privacy = GroupPrivacy.Private,
        voice = GroupVoice.All,
        topicLocked = true,
        peerLimit = 100,
        hasPassword = false,
        selfPublicKey = randomKey(),
        selfName = "Ich",
        selfRole = GroupRole.User,
        connecting = connecting,
    )

fun peerState(peerId: Int, name: String = "Peer $peerId", role: GroupRole = GroupRole.User) =
    GroupPeerState(peerId, randomKey(), name, role, UserStatus.None)

/**
 * toxcore's group side as the tests set it up: [groups] by number and [peers] by group number and peer ID, as
 * the getters return them. The calls that act are written down; [fail] decides which of them throw.
 */
class FakeToxGroups : ToxGroups {
    val groups = ConcurrentHashMap<Int, GroupState>()
    val peers = ConcurrentHashMap<Pair<Int, Int>, GroupPeerState>()

    /** Called with the name of each call that acts, once per message part; what it returns is thrown. */
    @Volatile
    var fail: (call: String) -> ToxException? = { null }

    val left = CopyOnWriteArrayList<ChatId>()
    val invited = CopyOnWriteArrayList<Pair<ChatId, PublicKey>>()
    val accepted = CopyOnWriteArrayList<Pair<PublicKey, ByteArray>>()

    /** Every message part sent; [Sent.peerId] only for private messages. */
    val sent = CopyOnWriteArrayList<Sent>()
    val saves = AtomicInteger()

    data class Sent(val chatId: ChatId, val peerId: Int?, val type: MessageType, val text: String, val messageId: Int)

    private val nextNumber = AtomicInteger(0)
    private val nextMessageId = AtomicInteger(1000)

    fun add(state: GroupState): GroupState = state.also { groups[it.number] = it }

    fun numberOf(chatId: ChatId): Int? = groups.values.firstOrNull { it.chatId == chatId }?.number

    private fun check(call: String) {
        fail(call)?.let { throw it }
    }

    private fun groupOf(chatId: ChatId): Int = numberOf(chatId)
        ?: throw ToxGroupStateQueryException(ToxGroupStateQueryException.Code.GROUP_NOT_FOUND)

    private fun newNumber(): Int {
        while (true) {
            val number = nextNumber.getAndIncrement()
            if (!groups.containsKey(number)) return number
        }
    }

    override fun groupChatId(groupNumber: Int): ChatId? = groups[groupNumber]?.chatId
    override fun groupState(groupNumber: Int): GroupState? = groups[groupNumber]
    override fun groupPeer(groupNumber: Int, peerId: Int): GroupPeerState? = peers[groupNumber to peerId]

    // Like ToxWrapper: a password toxcore does not take leaves no group behind.
    override fun createGroup(privacy: GroupPrivacy, name: String, selfName: String, password: String?): GroupState {
        check("create")
        if (!password.isNullOrEmpty()) check("password")
        val state = groupState(newNumber(), name = name)
        val founder = state.copy(privacy = privacy, selfName = selfName, selfRole = GroupRole.Founder)
        return add(founder.copy(hasPassword = !password.isNullOrEmpty()))
    }

    override fun joinGroup(chatId: ChatId, selfName: String, password: String?): GroupState {
        check("join")
        // A group toxcore has already: it reconnects.
        numberOf(chatId)?.let { return add(groups.getValue(it).copy(connecting = true)) }
        return add(groupState(newNumber(), chatId, name = "").copy(selfName = selfName, hasPassword = password != null))
    }

    override fun acceptGroupInvite(
        friend: PublicKey,
        inviteData: ByteArray,
        selfName: String,
        password: String?,
    ): GroupState {
        check("accept")
        accepted.add(friend to inviteData)
        return add(groupState(newNumber(), chatIdOfInvite(inviteData)!!, name = "").copy(selfName = selfName))
    }

    override fun inviteToGroup(chatId: ChatId, friend: PublicKey) {
        check("invite")
        groupOf(chatId)
        invited.add(chatId to friend)
    }

    override fun leaveGroup(chatId: ChatId, partMessage: String) {
        check("leave")
        val number = numberOf(chatId)
            ?: throw ToxGroupLeaveException(ToxGroupLeaveException.Code.GROUP_NOT_FOUND)
        groups.remove(number)
        left.add(chatId)
    }

    override fun sendGroupMessage(chatId: ChatId, type: MessageType, message: String): Int {
        check("send")
        if (numberOf(chatId) == null) {
            throw ToxGroupSendMessageException(ToxGroupSendMessageException.Code.GROUP_NOT_FOUND)
        }
        return nextMessageId.incrementAndGet().also { sent.add(Sent(chatId, null, type, message, it)) }
    }

    override fun sendGroupPrivateMessage(
        chatId: ChatId,
        peerId: Int,
        peerKey: PublicKey,
        type: MessageType,
        message: String,
    ): Int {
        check("private")
        if (peers[groupOf(chatId) to peerId]?.publicKey != peerKey) {
            throw ToxGroupSendPrivateMessageException(ToxGroupSendPrivateMessageException.Code.PEER_NOT_FOUND)
        }
        return nextMessageId.incrementAndGet().also { sent.add(Sent(chatId, peerId, type, message, it)) }
    }

    override fun setGroupTopic(chatId: ChatId, topic: String) {
        check("topic")
        val number = groupOf(chatId)
        groups[number] = groups.getValue(number).copy(topic = topic)
    }

    // Like toxcore, keeps the name even when telling the group fails.
    override fun setGroupSelfName(chatId: ChatId, name: String) {
        val number = groupOf(chatId)
        groups[number] = groups.getValue(number).copy(selfName = name)
        check("name")
    }

    override fun saveGroups() {
        saves.incrementAndGet()
    }

    // Moderation and the founder's controls (D4). Like toxcore, a call about a peer needs the peer ID to belong
    // to the key; the roles are not checked here, GroupManager does that before calling.

    /** Every call about a peer that went through: the call, the group, the peer ID and what it set. */
    val peerCalls = CopyOnWriteArrayList<PeerCall>()
    val passwords = ConcurrentHashMap<ChatId, String>()

    data class PeerCall(val call: String, val chatId: ChatId, val peerId: Int, val value: Any?)

    private fun peerOf(chatId: ChatId, peerId: Int, peerKey: PublicKey, notFound: () -> ToxException): Int {
        val number = groupOf(chatId)
        if (peers[number to peerId]?.publicKey != peerKey) throw notFound()
        return number
    }

    // Like toxcore (gc_founder_set_*), a setting it could not pass on to anyone (FAIL_SEND) is kept all the
    // same, unless [keptOnFailSend] is false.
    private fun changeGroup(
        chatId: ChatId,
        call: String,
        keptOnFailSend: Boolean = true,
        change: (GroupState) -> GroupState,
    ) {
        val failure = fail(call)
        if (failure != null && (failure.code.name != "FAIL_SEND" || !keptOnFailSend)) throw failure
        val number = groupOf(chatId)
        groups[number] = change(groups.getValue(number))
        failure?.let { throw it }
    }

    override fun groupStateOf(chatId: ChatId): GroupState? = numberOf(chatId)?.let { groups[it] }
    override fun groupPeerOf(chatId: ChatId, peerId: Int): GroupPeerState? =
        numberOf(chatId)?.let { peers[it to peerId] }

    override fun setGroupPeerRole(chatId: ChatId, peerId: Int, peerKey: PublicKey, role: GroupRole) {
        check("role")
        val number = peerOf(chatId, peerId, peerKey) {
            ToxGroupSetRoleException(ToxGroupSetRoleException.Code.PEER_NOT_FOUND)
        }
        peers[number to peerId] = peers.getValue(number to peerId).copy(role = role)
        peerCalls.add(PeerCall("role", chatId, peerId, role))
    }

    override fun kickGroupPeer(chatId: ChatId, peerId: Int, peerKey: PublicKey) {
        check("kick")
        val number = peerOf(chatId, peerId, peerKey) {
            ToxGroupKickPeerException(ToxGroupKickPeerException.Code.PEER_NOT_FOUND)
        }
        peers.remove(number to peerId)
        peerCalls.add(PeerCall("kick", chatId, peerId, null))
    }

    override fun setGroupPeerIgnored(chatId: ChatId, peerId: Int, peerKey: PublicKey, ignored: Boolean) {
        check("ignore")
        peerOf(chatId, peerId, peerKey) { ToxGroupSetIgnoreException(ToxGroupSetIgnoreException.Code.PEER_NOT_FOUND) }
        peerCalls.add(PeerCall("ignore", chatId, peerId, ignored))
    }

    override fun setGroupTopicLock(chatId: ChatId, locked: Boolean) =
        // Locking sends the topic again first; if that cannot be sent, toxcore leaves the lock as it was.
        changeGroup(chatId, "topicLock", keptOnFailSend = !locked) { it.copy(topicLocked = locked) }

    override fun setGroupVoice(chatId: ChatId, voice: GroupVoice) =
        changeGroup(chatId, "voice") { it.copy(voice = voice) }

    override fun setGroupPrivacy(chatId: ChatId, privacy: GroupPrivacy) =
        changeGroup(chatId, "privacy") { it.copy(privacy = privacy) }

    override fun setGroupPeerLimit(chatId: ChatId, limit: Int) =
        changeGroup(chatId, "peerLimit") { it.copy(peerLimit = limit) }

    override fun changeGroupPassword(chatId: ChatId, password: String?) = changeGroup(chatId, "password") {
        passwords[chatId] = password.orEmpty()
        it.copy(hasPassword = !password.isNullOrEmpty())
    }

    override fun groupPassword(chatId: ChatId): String {
        groupOf(chatId)
        return passwords[chatId].orEmpty()
    }

    override fun disconnectGroup(chatId: ChatId) = changeGroup(chatId, "disconnect") {
        if (!it.connecting) {
            throw ToxGroupDisconnectException(ToxGroupDisconnectException.Code.ALREADY_DISCONNECTED)
        }
        it.copy(connecting = false)
    }
}

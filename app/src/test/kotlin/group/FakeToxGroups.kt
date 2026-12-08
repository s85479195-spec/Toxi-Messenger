// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.group

import im.tox.tox4j.core.exceptions.ToxGroupLeaveException
import im.tox.tox4j.core.exceptions.ToxGroupSendMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSendPrivateMessageException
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
        numberOf(chatId)?.let { return groups.getValue(it) }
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
}

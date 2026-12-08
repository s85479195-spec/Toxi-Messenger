// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.util.Log
import im.tox.tox4j.av.data.ToxAvBitRate
import im.tox.tox4j.av.data.ToxAvChannels
import im.tox.tox4j.av.data.ToxAvSamplingRate
import im.tox.tox4j.av.enums.ToxAvCallControl
import im.tox.tox4j.core.data.ToxAddress
import im.tox.tox4j.core.data.ToxDhtId
import im.tox.tox4j.core.data.ToxFileId
import im.tox.tox4j.core.data.ToxFileNumber
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.data.ToxGroupChatId
import im.tox.tox4j.core.data.ToxGroupNumber
import im.tox.tox4j.core.data.ToxGroupPeerNumber
import im.tox.tox4j.core.data.ToxPort
import im.tox.tox4j.core.data.ToxPublicKey
import im.tox.tox4j.core.enums.ToxFileControl
import im.tox.tox4j.core.enums.ToxGroupTopicLock
import im.tox.tox4j.core.exceptions.ToxBootstrapException
import im.tox.tox4j.core.exceptions.ToxFileControlException
import im.tox.tox4j.core.exceptions.ToxFileSendChunkException
import im.tox.tox4j.core.exceptions.ToxFriendAddException
import im.tox.tox4j.core.exceptions.ToxFriendCustomPacketException
import im.tox.tox4j.core.exceptions.ToxGroupKickPeerException
import im.tox.tox4j.core.exceptions.ToxGroupLeaveException
import im.tox.tox4j.core.exceptions.ToxGroupSendPrivateMessageException
import im.tox.tox4j.core.exceptions.ToxGroupSetIgnoreException
import im.tox.tox4j.core.exceptions.ToxGroupSetPasswordException
import im.tox.tox4j.core.exceptions.ToxGroupSetRoleException
import im.tox.tox4j.core.exceptions.ToxGroupStateQueryException
import im.tox.tox4j.exceptions.ToxException
import im.tox.tox4j.impl.jni.ToxAvImpl
import im.tox.tox4j.impl.jni.ToxCoreImpl
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

private const val TAG = "ToxWrapper"

// TODO(robinlinden) Make configurable.
// https://wiki.xiph.org/Opus_Recommended_Settings
// 32 should be good enough for fullband stereo.
private const val AUDIO_BIT_RATE = 32

enum class CustomPacketError {
    Success,
    Empty,
    FriendNotConnected,
    FriendNotFound,
    Invalid,
    Null,
    Sendq,
    TooLong,
}

class ToxWrapper(
    private val eventListener: ToxEventListener,
    private val avEventListener: ToxAvEventListener,
    options: SaveOptions,
) {
    private val tox: ToxCoreImpl =
        ToxCoreImpl(
            options.toToxOptions()
                .also { Log.i(TAG, "Starting Tox with options $it") },
        )
    private val av: ToxAvImpl = ToxAvImpl(tox)

    init {
        updateContactMapping()
    }

    private fun updateContactMapping() {
        val contacts = getContacts()
        eventListener.contactMapping = contacts
        avEventListener.contactMapping = contacts
    }

    fun bootstrap(address: String, port: Int, publicKey: ByteArray) {
        // An out-of-range port is reported like toxcore reports a port of 0.
        if (port !in 1..0xFFFF) throw ToxBootstrapException(ToxBootstrapException.Code.BAD_PORT)
        val toxPort = ToxPort(port)
        val dhtId = ToxDhtId(publicKey)
        tox.bootstrap(address, toxPort, dhtId)
        tox.addTcpRelay(address, toxPort, dhtId)
    }

    fun stop() {
        av.close()
        tox.close()
        Log.i(TAG, "Killed Tox")
    }

    fun iterate(): Unit = tox.iterate(eventListener, Unit)
    fun iterateAv(): Unit = av.iterate(avEventListener, Unit)
    fun iterationInterval(): Long = tox.iterationInterval.toLong()
    fun iterationIntervalAv(): Long = av.iterationInterval.toLong()

    fun getName(): String = String(tox.name)
    fun setName(name: String) {
        tox.setName(name.toByteArray())
    }

    fun getStatusMessage(): String = String(tox.statusMessage)
    fun setStatusMessage(statusMessage: String) {
        tox.setStatusMessage(statusMessage.toByteArray())
    }

    fun getToxId() = ToxID.fromBytes(tox.address.value)
    fun getPublicKey() = PublicKey.fromBytes(tox.publicKey.value)
    fun getNospam(): Int = tox.nospam
    fun setNospam(value: Int) {
        tox.setNospam(value)
    }

    fun getSaveData() = tox.savedata

    // Where this instance can be bootstrapped from, e.g. by another instance on the same network.
    fun getDhtId(): ByteArray = tox.dhtId.value
    fun getUdpPort(): Int = tox.udpPort.value

    fun addContact(toxId: ToxID, message: String) {
        tox.friendAdd(ToxAddress(toxId.bytes()), message.toByteArray())
        updateContactMapping()
    }

    fun deleteContact(pk: PublicKey) {
        Log.i(TAG, "Deleting ${pk.fingerprint()}")
        tox.friendList.find { PublicKey.fromBytes(tox.friendGetPublicKey(it).value) == pk }?.let { friend ->
            tox.friendDelete(friend)
        } ?: Log.e(
            TAG,
            "Tried to delete nonexistent contact, this can happen if the database is out of sync with the Tox save",
        )

        updateContactMapping()
    }

    fun getContacts(): List<Pair<PublicKey, Int>> {
        val friendNumbers = tox.friendList
        Log.i(TAG, "Loading ${friendNumbers.size} friends")
        return friendNumbers.map { PublicKey.fromBytes(tox.friendGetPublicKey(it).value) to it.value }
    }

    fun sendMessage(publicKey: PublicKey, message: String, type: MessageType): Int = tox.friendSendMessage(
        contactByKey(publicKey),
        type.toToxType(),
        message.toByteArray(),
    ).value

    fun acceptFriendRequest(pk: PublicKey) = try {
        tox.friendAddNorequest(ToxPublicKey(pk.bytes()))
        updateContactMapping()
    } catch (e: ToxFriendAddException) {
        Log.e(TAG, "Exception while accepting friend request ${pk.fingerprint()}: ${e.code}")
    }

    fun startFileTransfer(pk: PublicKey, fileNumber: Int) = try {
        tox.fileControl(contactByKey(pk), ToxFileNumber(fileNumber), ToxFileControl.RESUME)
    } catch (e: ToxFileControlException) {
        Log.e(TAG, "Error starting ft ${pk.fingerprint()} $fileNumber\n$e")
    }

    fun stopFileTransfer(pk: PublicKey, fileNumber: Int) = try {
        tox.fileControl(contactByKey(pk), ToxFileNumber(fileNumber), ToxFileControl.CANCEL)
    } catch (e: ToxFileControlException) {
        Log.e(TAG, "Error stopping ft ${pk.fingerprint()} $fileNumber\n$e")
    }

    // Throws ToxFileSendException, as before: the old catch of ToxFileControlException never matched.
    fun sendFile(pk: PublicKey, fileKind: FileKind, fileSize: Long, fileName: String): Int = tox.fileSend(
        contactByKey(pk),
        fileKind.toToxtype(),
        fileSize,
        ToxFileId(Random.nextBytes(32)),
        fileName.toByteArray(),
    ).value

    fun sendFileChunk(pk: PublicKey, fileNo: Int, pos: Long, data: ByteArray): Result<Unit> = try {
        tox.fileSendChunk(contactByKey(pk), ToxFileNumber(fileNo), pos, data)
        Result.success(Unit)
    } catch (e: ToxFileSendChunkException) {
        Log.e(TAG, "Error sending chunk $pos:${data.size} to ${pk.fingerprint()} $fileNo\n$e")
        Result.failure(e)
    }

    fun setTyping(publicKey: PublicKey, typing: Boolean) = tox.setTyping(contactByKey(publicKey), typing)

    fun getStatus() = tox.status.toUserStatus()
    fun setStatus(status: UserStatus) {
        tox.setStatus(status.toToxType())
    }

    fun sendLosslessPacket(pk: PublicKey, packet: ByteArray): CustomPacketError = try {
        tox.friendSendLosslessPacket(contactByKey(pk), packet)
        CustomPacketError.Success
    } catch (e: ToxFriendCustomPacketException) {
        when (e.code as ToxFriendCustomPacketException.Code) {
            ToxFriendCustomPacketException.Code.EMPTY -> CustomPacketError.Empty
            ToxFriendCustomPacketException.Code.FRIEND_NOT_CONNECTED -> CustomPacketError.FriendNotConnected
            ToxFriendCustomPacketException.Code.FRIEND_NOT_FOUND -> CustomPacketError.FriendNotFound
            ToxFriendCustomPacketException.Code.INVALID -> CustomPacketError.Invalid
            ToxFriendCustomPacketException.Code.NULL -> CustomPacketError.Null
            ToxFriendCustomPacketException.Code.SENDQ -> CustomPacketError.Sendq
            ToxFriendCustomPacketException.Code.TOO_LONG -> CustomPacketError.TooLong
        }
    }

    private fun contactByKey(pk: PublicKey): ToxFriendNumber = tox.friendByPublicKey(ToxPublicKey(pk.bytes()))

    // Groups (NGC). Toxi names a group by its chat ID; the group numbers belong to this instance. The bindings
    // have no tox_group_by_id, so the number is looked up among the groups toxcore lists. That list leaves out
    // the groups that have not synced yet (gc_get_group_list lists only groups with shared state), so the
    // numbers this instance handed out are kept as well, and checked before use: toxcore reuses them.
    private val groupNumbers = ConcurrentHashMap<ChatId, Int>()

    /** The groups this instance has, e.g. from the profile it was made with. */
    fun getGroups(): List<GroupState> = tox.groupList.mapNotNull { groupState(it.value) }

    fun groupChatId(groupNumber: Int): ChatId? = try {
        ChatId.fromBytes(tox.groupGetChatId(ToxGroupNumber(groupNumber)).value)
    } catch (_: ToxException) {
        null
    }

    fun groupState(groupNumber: Int): GroupState? = try {
        val group = ToxGroupNumber(groupNumber)
        GroupState(
            number = groupNumber,
            chatId = ChatId.fromBytes(tox.groupGetChatId(group).value),
            name = tox.groupGetName(group).decodeToString(),
            topic = tox.groupGetTopic(group).decodeToString(),
            privacy = tox.groupGetPrivacyState(group).toGroupPrivacy(),
            voice = tox.groupGetVoiceState(group).toGroupVoice(),
            topicLocked = tox.groupGetTopicLock(group) == ToxGroupTopicLock.ENABLED,
            peerLimit = tox.groupGetPeerLimit(group),
            hasPassword = tox.groupGetPassword(group).isNotEmpty(),
            selfPublicKey = PublicKey.fromBytes(tox.groupSelfGetPublicKey(group).value),
            selfName = tox.groupSelfGetName(group).decodeToString(),
            selfRole = tox.groupSelfGetRole(group).toGroupRole(),
            connecting = tox.groupIsConnected(group),
        )
    } catch (_: ToxException) {
        null
    }

    fun groupPeer(groupNumber: Int, peerId: Int): GroupPeerState? = try {
        val group = ToxGroupNumber(groupNumber)
        val peer = ToxGroupPeerNumber(peerId)
        GroupPeerState(
            peerId = peerId,
            publicKey = PublicKey.fromBytes(tox.groupPeerGetPublicKey(group, peer).value),
            name = tox.groupPeerGetName(group, peer).decodeToString(),
            role = tox.groupPeerGetRole(group, peer).toGroupRole(),
            status = tox.groupPeerGetStatus(group, peer).toUserStatus(),
        )
    } catch (_: ToxException) {
        null
    }

    /**
     * tox_group_new takes no password: the founder sets it right after. If toxcore does not take it, the new
     * group is left again and the failure thrown, so that there is no group without the password asked for.
     */
    fun createGroup(privacy: GroupPrivacy, name: String, selfName: String, password: String?): GroupState {
        val group = tox.groupNew(privacy.toToxType(), name.toByteArray(), selfName.toByteArray())
        if (!password.isNullOrEmpty()) {
            try {
                tox.groupSetPassword(group, password.toByteArray())
            } catch (e: ToxGroupSetPasswordException) {
                try {
                    tox.groupLeave(group, ByteArray(0))
                } catch (_: ToxGroupLeaveException) {
                    // tox.h: the group is left even if the parting message could not be sent.
                }
                throw e
            }
        }
        return stateOfNew(group)
    }

    fun joinGroup(chatId: ChatId, selfName: String, password: String?): GroupState {
        val existing = findGroup(chatId)
        val number =
            tox.groupJoin(ToxGroupChatId(chatId.bytes()), selfName.toByteArray(), password.orEmpty().toByteArray())
        // For a group it has already, toxcore reconnects and returns 0 instead of its number (gc_group_join).
        return stateOfNew(existing ?: number)
    }

    fun acceptGroupInvite(friend: PublicKey, inviteData: ByteArray, selfName: String, password: String?): GroupState {
        // For a group it has already, toxcore would make a second one with the same chat ID (gc_accept_invite).
        chatIdOfInvite(inviteData)?.let(::findGroup)?.let { return stateOfNew(it) }
        return stateOfNew(
            tox.groupInviteAccept(
                contactByKey(friend),
                inviteData,
                selfName.toByteArray(),
                password.orEmpty().toByteArray(),
            ),
        )
    }

    fun inviteToGroup(chatId: ChatId, friend: PublicKey) =
        tox.groupInviteFriend(groupByChatId(chatId), contactByKey(friend))

    // toxcore removes the group on its next iteration.
    fun leaveGroup(chatId: ChatId, partMessage: String) {
        try {
            tox.groupLeave(groupByChatId(chatId), partMessage.toByteArray())
        } catch (e: ToxGroupLeaveException) {
            // tox.h: the group is left even if the parting message could not be sent.
            if (e.code != ToxGroupLeaveException.Code.FAIL_SEND) throw e
        }
        groupNumbers.remove(chatId)
    }

    fun sendGroupMessage(chatId: ChatId, type: MessageType, message: String): Int =
        tox.groupSendMessage(groupByChatId(chatId), type.toToxType(), message.toByteArray()).value

    /**
     * Peer IDs are handed to the next peer once one leaves: the message goes out only if [peerId] still
     * belongs to [peerKey].
     */
    fun sendGroupPrivateMessage(
        chatId: ChatId,
        peerId: Int,
        peerKey: PublicKey,
        type: MessageType,
        message: String,
    ): Int {
        val group = groupByChatId(chatId)
        val peer = ToxGroupPeerNumber(peerId)
        val current = try {
            PublicKey.fromBytes(tox.groupPeerGetPublicKey(group, peer).value)
        } catch (_: ToxException) {
            null
        }
        if (current != peerKey) {
            throw ToxGroupSendPrivateMessageException(ToxGroupSendPrivateMessageException.Code.PEER_NOT_FOUND)
        }
        return tox.groupSendPrivateMessage(group, peer, type.toToxType(), message.toByteArray()).value
    }

    fun setGroupTopic(chatId: ChatId, topic: String) = tox.groupSetTopic(groupByChatId(chatId), topic.toByteArray())

    fun setGroupSelfName(chatId: ChatId, name: String) = tox.groupSelfSetName(groupByChatId(chatId), name.toByteArray())

    // A group toxcore just made or found can be queried at once; if it cannot, that is a failure of toxcore.
    private fun stateOfNew(group: ToxGroupNumber): GroupState {
        val state = groupState(group.value)
            ?: throw ToxGroupStateQueryException(ToxGroupStateQueryException.Code.GROUP_NOT_FOUND)
        groupNumbers[state.chatId] = group.value
        return state
    }

    private fun findGroup(chatId: ChatId): ToxGroupNumber? {
        val wanted = ToxGroupChatId(chatId.bytes())

        // A group left a moment ago can vanish between listing and asking: it is then not the one wanted.
        fun isWanted(group: ToxGroupNumber) = runCatching { tox.groupGetChatId(group) }.getOrNull() == wanted
        return tox.groupList.firstOrNull(::isWanted)
            ?: groupNumbers[chatId]?.let(::ToxGroupNumber)?.takeIf(::isWanted)
    }

    private fun groupByChatId(chatId: ChatId): ToxGroupNumber = findGroup(chatId)
        ?: throw ToxGroupStateQueryException(ToxGroupStateQueryException.Code.GROUP_NOT_FOUND)

    // Moderation and the founder's controls (D4). toxcore checks the roles again (group_chats.c).

    fun groupStateOf(chatId: ChatId): GroupState? = findGroup(chatId)?.let { groupState(it.value) }

    fun groupPeerOf(chatId: ChatId, peerId: Int): GroupPeerState? =
        findGroup(chatId)?.let { groupPeer(it.value, peerId) }

    fun setGroupPeerRole(chatId: ChatId, peerId: Int, peerKey: PublicKey, role: GroupRole) {
        val group = groupByChatId(chatId)
        val peer = peerWithKey(group, peerId, peerKey)
            ?: throw ToxGroupSetRoleException(ToxGroupSetRoleException.Code.PEER_NOT_FOUND)
        tox.groupSetRole(group, peer, role.toToxType())
    }

    fun kickGroupPeer(chatId: ChatId, peerId: Int, peerKey: PublicKey) {
        val group = groupByChatId(chatId)
        val peer = peerWithKey(group, peerId, peerKey)
            ?: throw ToxGroupKickPeerException(ToxGroupKickPeerException.Code.PEER_NOT_FOUND)
        tox.groupKickPeer(group, peer)
    }

    fun setGroupPeerIgnored(chatId: ChatId, peerId: Int, peerKey: PublicKey, ignored: Boolean) {
        val group = groupByChatId(chatId)
        val peer = peerWithKey(group, peerId, peerKey)
            ?: throw ToxGroupSetIgnoreException(ToxGroupSetIgnoreException.Code.PEER_NOT_FOUND)
        tox.groupSetIgnore(group, peer, ignored)
    }

    fun setGroupTopicLock(chatId: ChatId, locked: Boolean) = tox.groupSetTopicLock(
        groupByChatId(chatId),
        if (locked) ToxGroupTopicLock.ENABLED else ToxGroupTopicLock.DISABLED,
    )

    fun setGroupVoice(chatId: ChatId, voice: GroupVoice) =
        tox.groupSetVoiceState(groupByChatId(chatId), voice.toToxType())

    fun setGroupPrivacy(chatId: ChatId, privacy: GroupPrivacy) =
        tox.groupSetPrivacyState(groupByChatId(chatId), privacy.toToxType())

    // The bindings hand the limit on as an int to toxcore's 16 bits, which would cut off a larger one.
    fun setGroupPeerLimit(chatId: ChatId, limit: Int) {
        require(limit in 1..MAX_GROUP_PEER_LIMIT) { "A peer limit from 1 to $MAX_GROUP_PEER_LIMIT" }
        tox.groupSetPeerLimit(groupByChatId(chatId), limit)
    }

    // An empty password removes it (group_chats.c: set_gc_password_local).
    fun changeGroupPassword(chatId: ChatId, password: String?) =
        tox.groupSetPassword(groupByChatId(chatId), password.orEmpty().toByteArray())

    fun groupPassword(chatId: ChatId): String = tox.groupGetPassword(groupByChatId(chatId)).decodeToString()

    fun disconnectGroup(chatId: ChatId) = tox.groupDisconnect(groupByChatId(chatId))

    // Peer IDs go to the next peer once one leaves: [peerId] counts only while it belongs to [peerKey].
    private fun peerWithKey(group: ToxGroupNumber, peerId: Int, peerKey: PublicKey): ToxGroupPeerNumber? {
        val peer = ToxGroupPeerNumber(peerId)
        val current = try {
            PublicKey.fromBytes(tox.groupPeerGetPublicKey(group, peer).value)
        } catch (_: ToxException) {
            null
        }
        return peer.takeIf { current == peerKey }
    }

    // ToxAv, probably move these.
    fun startCall(pk: PublicKey) = av.call(contactByKey(pk), ToxAvBitRate(AUDIO_BIT_RATE), ToxAvBitRate(0))
    fun answerCall(pk: PublicKey) = av.answer(contactByKey(pk), ToxAvBitRate(AUDIO_BIT_RATE), ToxAvBitRate(0))
    fun endCall(pk: PublicKey) = av.callControl(contactByKey(pk), ToxAvCallControl.CANCEL)

    // toxav counts samples per channel; pcm holds them interleaved.
    fun sendAudio(pk: PublicKey, pcm: ShortArray, channels: Int, samplingRate: Int) = av.audioSendFrame(
        contactByKey(pk),
        pcm,
        (pcm.size / channels).toLong(),
        ToxAvChannels(channels.toByte()),
        ToxAvSamplingRate(samplingRate),
    )
}

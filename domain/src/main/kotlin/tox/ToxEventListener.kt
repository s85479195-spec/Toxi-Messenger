// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import android.util.Log
import im.tox.tox4j.core.callbacks.ToxCoreEventListener
import im.tox.tox4j.core.data.ToxFileNumber
import im.tox.tox4j.core.data.ToxFriendMessageId
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.data.ToxGroupMessageId
import im.tox.tox4j.core.data.ToxGroupNumber
import im.tox.tox4j.core.data.ToxGroupPeerNumber
import im.tox.tox4j.core.data.ToxPublicKey
import im.tox.tox4j.core.enums.ToxConnection
import im.tox.tox4j.core.enums.ToxFileControl
import im.tox.tox4j.core.enums.ToxGroupExitType
import im.tox.tox4j.core.enums.ToxGroupJoinFail
import im.tox.tox4j.core.enums.ToxGroupModEvent
import im.tox.tox4j.core.enums.ToxGroupPrivacyState
import im.tox.tox4j.core.enums.ToxGroupTopicLock
import im.tox.tox4j.core.enums.ToxGroupVoiceState
import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.enums.ToxUserStatus
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import javax.inject.Inject

typealias FriendLosslessPacketHandler = (publicKey: String, data: ByteArray) -> Unit
typealias FileRecvControlHandler = (publicKey: String, fileNo: Int, control: ToxFileControl) -> Unit
typealias FriendStatusMessageHandler = (publicKey: String, message: String) -> Unit
typealias FriendReadReceiptHandler = (publicKey: String, messageId: Int) -> Unit
typealias FriendStatusHandler = (publicKey: String, status: UserStatus) -> Unit
typealias FriendConnectionStatusHandler = (publicKey: String, status: ConnectionStatus) -> Unit
typealias FriendRequestHandler = (publicKey: String, message: String) -> Unit
typealias FriendMessageHandler = (publicKey: String, messageType: ToxMessageType, message: String) -> Unit
typealias FriendNameHandler = (publicKey: String, newName: String) -> Unit
typealias FileRecvChunkHandler = (publicKey: String, fileNo: Int, position: Long, data: ByteArray) -> Unit
typealias FileRecvHandler = (publicKey: String, fileNo: Int, kind: Int, size: Long, name: String) -> Unit
typealias FriendLossyPacketHandler = (publicKey: String, data: ByteArray) -> Unit
typealias SelfConnectionStatusHandler = (status: ConnectionStatus) -> Unit
typealias FriendTypingHandler = (publicKey: String, isTyping: Boolean) -> Unit
typealias FileChunkRequestHandler = (publicKey: String, fileNo: Int, position: Long, length: Int) -> Unit
typealias UnknownFriendHandler = (friendNo: Int) -> Unit

// Groups (NGC). Group numbers and peer IDs are those of the running instance; see ToxGroups.
typealias GroupListHandler = (groups: List<GroupState>) -> Unit
typealias GroupInviteHandler = (publicKey: String, inviteData: ByteArray, groupName: String) -> Unit
typealias GroupSelfJoinHandler = (groupNumber: Int) -> Unit
typealias GroupJoinFailHandler = (groupNumber: Int, reason: GroupDisconnectReason) -> Unit
typealias GroupPeerJoinHandler = (groupNumber: Int, peerId: Int) -> Unit
typealias GroupPeerExitHandler = (groupNumber: Int, peerId: Int, exitType: GroupExitType, name: String) -> Unit
typealias GroupPeerNameHandler = (groupNumber: Int, peerId: Int, name: String) -> Unit
typealias GroupPeerStatusHandler = (groupNumber: Int, peerId: Int, status: UserStatus) -> Unit
typealias GroupModerationHandler =
    (groupNumber: Int, sourcePeerId: Int, targetPeerId: Int, event: GroupModeration) -> Unit
typealias GroupTopicHandler = (groupNumber: Int, topic: String) -> Unit
typealias GroupPrivacyHandler = (groupNumber: Int, privacy: GroupPrivacy) -> Unit
typealias GroupVoiceHandler = (groupNumber: Int, voice: GroupVoice) -> Unit
typealias GroupTopicLockHandler = (groupNumber: Int, locked: Boolean) -> Unit
typealias GroupPeerLimitHandler = (groupNumber: Int, limit: Int) -> Unit
typealias GroupPasswordHandler = (groupNumber: Int, hasPassword: Boolean) -> Unit
typealias GroupMessageHandler =
    (groupNumber: Int, peerId: Int, type: MessageType, message: String, messageId: Int) -> Unit

private const val TAG = "ToxEventListener"

class ToxEventListener @Inject constructor() : ToxCoreEventListener<Unit> {
    private val friendKeys = FriendKeyMapping()

    var contactMapping: List<Pair<PublicKey, Int>> = listOf()
        set(value) {
            field = value
            friendKeys.update(value)
        }

    /** Called instead of crashing when toxcore reports an event for a friend number we don't know. */
    var unknownFriendHandler: UnknownFriendHandler = { friendNo ->
        Log.w(TAG, "Dropping event for unknown friend number $friendNo")
    }

    var friendLosslessPacketHandler: FriendLosslessPacketHandler = { _, _ -> }
    var fileRecvControlHandler: FileRecvControlHandler = { _, _, _ -> }
    var friendStatusMessageHandler: FriendStatusMessageHandler = { _, _ -> }
    var friendReadReceiptHandler: FriendReadReceiptHandler = { _, _ -> }
    var friendStatusHandler: FriendStatusHandler = { _, _ -> }
    var friendConnectionStatusHandler: FriendConnectionStatusHandler = { _, _ -> }
    var friendRequestHandler: FriendRequestHandler = { _, _ -> }
    var friendMessageHandler: FriendMessageHandler = { _, _, _ -> }
    var friendNameHandler: FriendNameHandler = { _, _ -> }
    var fileRecvChunkHandler: FileRecvChunkHandler = { _, _, _, _ -> }
    var fileRecvHandler: FileRecvHandler = { _, _, _, _, _ -> }
    var friendLossyPacketHandler: FriendLossyPacketHandler = { _, _ -> }
    var selfConnectionStatusHandler: SelfConnectionStatusHandler = { _ -> }
    var friendTypingHandler: FriendTypingHandler = { _, _ -> }
    var fileChunkRequestHandler: FileChunkRequestHandler = { _, _, _, _ -> }

    /**
     * Not an event of toxcore: Tox calls it with the groups of every new instance (start, change of network)
     * before that instance is iterated, so before any of its group events.
     */
    var groupListHandler: GroupListHandler = { _ -> }
    var groupInviteHandler: GroupInviteHandler = { _, _, _ -> }
    var groupSelfJoinHandler: GroupSelfJoinHandler = { _ -> }
    var groupJoinFailHandler: GroupJoinFailHandler = { _, _ -> }
    var groupPeerJoinHandler: GroupPeerJoinHandler = { _, _ -> }
    var groupPeerExitHandler: GroupPeerExitHandler = { _, _, _, _ -> }
    var groupPeerNameHandler: GroupPeerNameHandler = { _, _, _ -> }
    var groupPeerStatusHandler: GroupPeerStatusHandler = { _, _, _ -> }
    var groupModerationHandler: GroupModerationHandler = { _, _, _, _ -> }
    var groupTopicHandler: GroupTopicHandler = { _, _ -> }
    var groupPrivacyHandler: GroupPrivacyHandler = { _, _ -> }
    var groupVoiceHandler: GroupVoiceHandler = { _, _ -> }
    var groupTopicLockHandler: GroupTopicLockHandler = { _, _ -> }
    var groupPeerLimitHandler: GroupPeerLimitHandler = { _, _ -> }

    /** Only whether the group has a password: the password itself is not handed on. */
    var groupPasswordHandler: GroupPasswordHandler = { _, _ -> }
    var groupMessageHandler: GroupMessageHandler = { _, _, _, _, _ -> }
    var groupPrivateMessageHandler: GroupMessageHandler = { _, _, _, _, _ -> }

    private inline fun withKey(friend: ToxFriendNumber, dispatch: (publicKey: String) -> Unit) {
        val publicKey = friendKeys.keyFor(friend.value)
        if (publicKey == null) {
            unknownFriendHandler(friend.value)
        } else {
            dispatch(publicKey)
        }
    }

    override fun friendLosslessPacket(friendNumber: ToxFriendNumber, data: ByteArray, state: Unit) =
        withKey(friendNumber) { friendLosslessPacketHandler(it, data) }

    override fun fileRecvControl(
        friendNumber: ToxFriendNumber,
        fileNumber: ToxFileNumber,
        control: ToxFileControl,
        state: Unit,
    ) = withKey(friendNumber) { fileRecvControlHandler(it, fileNumber.value, control) }

    override fun friendStatusMessage(friendNumber: ToxFriendNumber, message: ByteArray, state: Unit) =
        withKey(friendNumber) { friendStatusMessageHandler(it, String(message)) }

    override fun friendReadReceipt(friendNumber: ToxFriendNumber, messageId: ToxFriendMessageId, state: Unit) =
        withKey(friendNumber) { friendReadReceiptHandler(it, messageId.value) }

    override fun friendStatus(friendNumber: ToxFriendNumber, status: ToxUserStatus, state: Unit) =
        withKey(friendNumber) { friendStatusHandler(it, status.toUserStatus()) }

    override fun friendConnectionStatus(friendNumber: ToxFriendNumber, connectionStatus: ToxConnection, state: Unit) =
        withKey(friendNumber) { friendConnectionStatusHandler(it, connectionStatus.toConnectionStatus()) }

    override fun friendRequest(publicKey: ToxPublicKey, message: ByteArray, state: Unit) =
        friendRequestHandler(publicKey.value.bytesToHex(), String(message))

    override fun friendMessage(friendNumber: ToxFriendNumber, type: ToxMessageType, message: ByteArray, state: Unit) =
        withKey(friendNumber) { friendMessageHandler(it, type, String(message)) }

    override fun friendName(friendNumber: ToxFriendNumber, name: ByteArray, state: Unit) =
        withKey(friendNumber) { friendNameHandler(it, String(name)) }

    override fun fileRecvChunk(
        friendNumber: ToxFriendNumber,
        fileNumber: ToxFileNumber,
        position: Long,
        data: ByteArray,
        state: Unit,
    ) = withKey(friendNumber) { fileRecvChunkHandler(it, fileNumber.value, position, data) }

    override fun fileRecv(
        friendNumber: ToxFriendNumber,
        fileNumber: ToxFileNumber,
        kind: Int,
        fileSize: Long,
        filename: ByteArray,
        state: Unit,
    ) = withKey(friendNumber) { fileRecvHandler(it, fileNumber.value, kind, fileSize, String(filename)) }

    override fun friendLossyPacket(friendNumber: ToxFriendNumber, data: ByteArray, state: Unit) =
        withKey(friendNumber) { friendLossyPacketHandler(it, data) }

    override fun selfConnectionStatus(connectionStatus: ToxConnection, state: Unit) =
        selfConnectionStatusHandler(connectionStatus.toConnectionStatus())

    override fun friendTyping(friendNumber: ToxFriendNumber, typing: Boolean, state: Unit) =
        withKey(friendNumber) { friendTypingHandler(it, typing) }

    // A group invite comes from a friend; one from a friend number we do not know is dropped like other events.
    override fun groupInvite(friendNumber: ToxFriendNumber, inviteData: ByteArray, groupName: ByteArray, state: Unit) =
        withKey(friendNumber) { groupInviteHandler(it, inviteData, groupName.decodeToString()) }

    override fun groupSelfJoin(groupNumber: ToxGroupNumber, state: Unit) = groupSelfJoinHandler(groupNumber.value)

    override fun groupJoinFail(groupNumber: ToxGroupNumber, failType: ToxGroupJoinFail, state: Unit) =
        groupJoinFailHandler(groupNumber.value, failType.toDisconnectReason())

    override fun groupPeerJoin(groupNumber: ToxGroupNumber, peerId: ToxGroupPeerNumber, state: Unit) =
        groupPeerJoinHandler(groupNumber.value, peerId.value)

    // The parting message is not handed on: Toxi does not show it.
    override fun groupPeerExit(
        groupNumber: ToxGroupNumber,
        peerId: ToxGroupPeerNumber,
        exitType: ToxGroupExitType,
        name: ByteArray,
        partMessage: ByteArray,
        state: Unit,
    ) = groupPeerExitHandler(groupNumber.value, peerId.value, exitType.toGroupExitType(), name.decodeToString())

    override fun groupPeerName(groupNumber: ToxGroupNumber, peerId: ToxGroupPeerNumber, name: ByteArray, state: Unit) =
        groupPeerNameHandler(groupNumber.value, peerId.value, name.decodeToString())

    override fun groupPeerStatus(
        groupNumber: ToxGroupNumber,
        peerId: ToxGroupPeerNumber,
        status: ToxUserStatus,
        state: Unit,
    ) = groupPeerStatusHandler(groupNumber.value, peerId.value, status.toUserStatus())

    override fun groupModeration(
        groupNumber: ToxGroupNumber,
        sourcePeerId: ToxGroupPeerNumber,
        targetPeerId: ToxGroupPeerNumber,
        modType: ToxGroupModEvent,
        state: Unit,
    ) = groupModerationHandler(groupNumber.value, sourcePeerId.value, targetPeerId.value, modType.toGroupModeration())

    // Who set the topic is not handed on: toxcore reports 0 for "unknown", which is also our own usual peer ID.
    override fun groupTopic(groupNumber: ToxGroupNumber, peerId: ToxGroupPeerNumber, topic: ByteArray, state: Unit) =
        groupTopicHandler(groupNumber.value, topic.decodeToString())

    override fun groupPrivacyState(groupNumber: ToxGroupNumber, privacyState: ToxGroupPrivacyState, state: Unit) =
        groupPrivacyHandler(groupNumber.value, privacyState.toGroupPrivacy())

    override fun groupVoiceState(groupNumber: ToxGroupNumber, voiceState: ToxGroupVoiceState, state: Unit) =
        groupVoiceHandler(groupNumber.value, voiceState.toGroupVoice())

    override fun groupTopicLock(groupNumber: ToxGroupNumber, topicLock: ToxGroupTopicLock, state: Unit) =
        groupTopicLockHandler(groupNumber.value, topicLock == ToxGroupTopicLock.ENABLED)

    override fun groupPeerLimit(groupNumber: ToxGroupNumber, peerLimit: Int, state: Unit) =
        groupPeerLimitHandler(groupNumber.value, peerLimit)

    override fun groupPassword(groupNumber: ToxGroupNumber, password: ByteArray, state: Unit) =
        groupPasswordHandler(groupNumber.value, password.isNotEmpty())

    override fun groupMessage(
        groupNumber: ToxGroupNumber,
        peerId: ToxGroupPeerNumber,
        messageType: ToxMessageType,
        message: ByteArray,
        messageId: ToxGroupMessageId,
        state: Unit,
    ) = groupMessageHandler(
        groupNumber.value,
        peerId.value,
        messageType.toMessageType(),
        message.decodeToString(),
        messageId.value,
    )

    override fun groupPrivateMessage(
        groupNumber: ToxGroupNumber,
        peerId: ToxGroupPeerNumber,
        messageType: ToxMessageType,
        message: ByteArray,
        messageId: ToxGroupMessageId,
        state: Unit,
    ) = groupPrivateMessageHandler(
        groupNumber.value,
        peerId.value,
        messageType.toMessageType(),
        message.decodeToString(),
        messageId.value,
    )

    // toxcore requests at most one file data packet (a bit over 1 KiB) per chunk, so the length fits an Int.
    override fun fileChunkRequest(
        friendNumber: ToxFriendNumber,
        fileNumber: ToxFileNumber,
        position: Long,
        length: Long,
        state: Unit,
    ) = withKey(friendNumber) { fileChunkRequestHandler(it, fileNumber.value, position, length.toInt()) }
}

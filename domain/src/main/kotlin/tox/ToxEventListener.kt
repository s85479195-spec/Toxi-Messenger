// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import android.util.Log
import im.tox.tox4j.core.callbacks.ToxCoreEventListener
import im.tox.tox4j.core.data.ToxFileNumber
import im.tox.tox4j.core.data.ToxFriendMessageId
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.data.ToxPublicKey
import im.tox.tox4j.core.enums.ToxConnection
import im.tox.tox4j.core.enums.ToxFileControl
import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.enums.ToxUserStatus
import javax.inject.Inject
import ltd.evilcorp.core.vo.ConnectionStatus
import ltd.evilcorp.core.vo.PublicKey
import ltd.evilcorp.core.vo.UserStatus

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

    // toxcore requests at most one file data packet (a bit over 1 KiB) per chunk, so the length fits an Int.
    override fun fileChunkRequest(
        friendNumber: ToxFriendNumber,
        fileNumber: ToxFileNumber,
        position: Long,
        length: Long,
        state: Unit,
    ) = withKey(friendNumber) { fileChunkRequestHandler(it, fileNumber.value, position, length.toInt()) }
}

// SPDX-FileCopyrightText: 2019 aTox contributors
// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import android.util.Log
import im.tox.tox4j.core.callbacks.ToxCoreEventListener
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
typealias FriendRequestHandler = (publicKey: String, timeDelta: Int, message: String) -> Unit
typealias FriendMessageHandler = (
    publicKey: String,
    messageType: ToxMessageType,
    timeDelta: Int,
    message: String,
) -> Unit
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
    var friendRequestHandler: FriendRequestHandler = { _, _, _ -> }
    var friendMessageHandler: FriendMessageHandler = { _, _, _, _ -> }
    var friendNameHandler: FriendNameHandler = { _, _ -> }
    var fileRecvChunkHandler: FileRecvChunkHandler = { _, _, _, _ -> }
    var fileRecvHandler: FileRecvHandler = { _, _, _, _, _ -> }
    var friendLossyPacketHandler: FriendLossyPacketHandler = { _, _ -> }
    var selfConnectionStatusHandler: SelfConnectionStatusHandler = { _ -> }
    var friendTypingHandler: FriendTypingHandler = { _, _ -> }
    var fileChunkRequestHandler: FileChunkRequestHandler = { _, _, _, _ -> }

    private inline fun withKey(friendNo: Int, dispatch: (publicKey: String) -> Unit) {
        val publicKey = friendKeys.keyFor(friendNo)
        if (publicKey == null) {
            unknownFriendHandler(friendNo)
        } else {
            dispatch(publicKey)
        }
    }

    override fun friendLosslessPacket(friendNo: Int, data: ByteArray, s: Unit?) =
        withKey(friendNo) { friendLosslessPacketHandler(it, data) }

    override fun fileRecvControl(friendNo: Int, fileNo: Int, control: ToxFileControl, s: Unit?) =
        withKey(friendNo) { fileRecvControlHandler(it, fileNo, control) }

    override fun friendStatusMessage(friendNo: Int, message: ByteArray, s: Unit?) =
        withKey(friendNo) { friendStatusMessageHandler(it, String(message)) }

    override fun friendReadReceipt(friendNo: Int, messageId: Int, s: Unit?): Unit =
        withKey(friendNo) { friendReadReceiptHandler(it, messageId) }

    override fun friendStatus(friendNo: Int, status: ToxUserStatus, s: Unit?) =
        withKey(friendNo) { friendStatusHandler(it, status.toUserStatus()) }

    override fun friendConnectionStatus(friendNo: Int, status: ToxConnection, s: Unit?) =
        withKey(friendNo) { friendConnectionStatusHandler(it, status.toConnectionStatus()) }

    override fun friendRequest(publicKey: ByteArray, timeDelta: Int, message: ByteArray, s: Unit?) =
        friendRequestHandler(publicKey.bytesToHex(), timeDelta, String(message))

    override fun friendMessage(friendNo: Int, type: ToxMessageType, timeDelta: Int, message: ByteArray, s: Unit?) =
        withKey(friendNo) { friendMessageHandler(it, type, timeDelta, String(message)) }

    override fun friendName(friendNo: Int, newName: ByteArray, s: Unit?) =
        withKey(friendNo) { friendNameHandler(it, String(newName)) }

    override fun fileRecvChunk(friendNo: Int, fileNo: Int, position: Long, data: ByteArray, s: Unit?) =
        withKey(friendNo) { fileRecvChunkHandler(it, fileNo, position, data) }

    override fun fileRecv(friendNo: Int, fileNo: Int, kind: Int, fileSize: Long, filename: ByteArray, s: Unit?) =
        withKey(friendNo) { fileRecvHandler(it, fileNo, kind, fileSize, String(filename)) }

    override fun friendLossyPacket(friendNo: Int, data: ByteArray, s: Unit?) =
        withKey(friendNo) { friendLossyPacketHandler(it, data) }

    override fun selfConnectionStatus(connectionStatus: ToxConnection, s: Unit?) =
        selfConnectionStatusHandler(connectionStatus.toConnectionStatus())

    override fun friendTyping(friendNo: Int, isTyping: Boolean, s: Unit?) =
        withKey(friendNo) { friendTypingHandler(it, isTyping) }

    override fun fileChunkRequest(friendNo: Int, fileNo: Int, position: Long, length: Int, s: Unit?) =
        withKey(friendNo) { fileChunkRequestHandler(it, fileNo, position, length) }
}

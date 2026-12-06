// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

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
import im.tox.tox4j.core.data.ToxPort
import im.tox.tox4j.core.data.ToxPublicKey
import im.tox.tox4j.core.enums.ToxFileControl
import im.tox.tox4j.core.exceptions.ToxBootstrapException
import im.tox.tox4j.core.exceptions.ToxFileControlException
import im.tox.tox4j.core.exceptions.ToxFileSendChunkException
import im.tox.tox4j.core.exceptions.ToxFriendAddException
import im.tox.tox4j.core.exceptions.ToxFriendCustomPacketException
import im.tox.tox4j.impl.jni.ToxAvImpl
import im.tox.tox4j.impl.jni.ToxCoreImpl
import kotlin.random.Random
import ltd.evilcorp.core.vo.FileKind
import ltd.evilcorp.core.vo.MessageType
import ltd.evilcorp.core.vo.PublicKey
import ltd.evilcorp.core.vo.UserStatus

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
        Log.e(TAG, "Exception while accepting friend request $pk: $e")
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

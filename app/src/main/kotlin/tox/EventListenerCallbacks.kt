// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.tox

import android.content.Context
import android.util.Log
import im.tox.tox4j.av.enums.ToxAvFriendCallState
import im.tox.tox4j.core.enums.ToxFileControl
import im.toxi.app.R
import im.toxi.app.settings.FtAutoAccept
import im.toxi.app.settings.Settings
import im.toxi.app.ui.NotificationHelper
import im.toxi.app.wake.PushAddressSharer
import im.toxi.app.wake.WakeKeeper
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.FriendRequestRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.repository.UserRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.Message
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import im.toxi.domain.av.AudioPlayer
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxAvEventListener
import im.toxi.domain.tox.ToxEventListener
import im.toxi.domain.tox.toMessageType
import im.toxi.domain.wake.PushUrlPacket
import im.toxi.domain.wake.readPushUrlPacket
import java.net.URLConnection
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

private const val MAX_ACTIVE_FRIEND_REQUESTS = 32
private const val TAG = "EventListenerCallbacks"

private fun isImage(filename: String) = try {
    URLConnection.guessContentTypeFromName(filename).startsWith("image/")
} catch (e: Exception) {
    Log.e(TAG, e.toString())
    false
}

private const val FINGERPRINT_LEN = 8
private fun String.fingerprint() = this.take(FINGERPRINT_LEN)

@Singleton
class EventListenerCallbacks @Inject constructor(
    private val ctx: Context,
    private val contactRepository: ContactRepository,
    private val friendRequestRepository: FriendRequestRepository,
    private val messageRepository: MessageRepository,
    private val userRepository: UserRepository,
    private val callManager: CallManager,
    private val chatManager: ChatManager,
    private val fileTransferManager: FileTransferManager,
    private val notificationHelper: NotificationHelper,
    private val tox: Tox,
    private val settings: Settings,
    private val pushAddressSharer: PushAddressSharer,
    private val wakeKeeper: WakeKeeper,
) {
    private var maxFriendRequestsWarningActive = false
    private var audioPlayer: AudioPlayer? = null
    private val scope = CoroutineScope(Dispatchers.Default)

    private suspend fun tryGetContact(pk: String, tag: String) = contactRepository.get(pk).firstOrNull().let {
        if (it == null) Log.e(TAG, "$tag -> unable to get contact for ${pk.fingerprint()}")
        it
    }

    private fun notifyMessage(contact: Contact, message: String) =
        notificationHelper.showMessageNotification(contact, message, silent = tox.getStatus() == UserStatus.Busy)

    /**
     * What came from [publicKey] has been stored. In the chat that is on the screen it is read at once;
     * otherwise it is unread and notified, unless the user muted the contact.
     */
    private fun received(publicKey: String, tag: String, text: () -> String) {
        if (chatManager.activeChat == publicKey) {
            contactRepository.markRead(publicKey)
            return
        }
        scope.launch {
            val contact = tryGetContact(publicKey, tag) ?: return@launch
            if (!contact.muted) notifyMessage(contact, text())
        }
    }

    fun setUp(listener: ToxEventListener) = with(listener) {
        friendStatusMessageHandler = { publicKey, message ->
            contactRepository.setStatusMessage(publicKey, message)
        }

        // Tox calls it a read receipt, but it only says that the friend's client received the message.
        friendReadReceiptHandler = { publicKey, messageId ->
            chatManager.onReceipt(publicKey, messageId)
        }

        friendStatusHandler = { publicKey, status ->
            contactRepository.setUserStatus(publicKey, status)
        }

        friendConnectionStatusHandler = { publicKey, status ->
            // First: what toxcore held unconfirmed for the friend is gone, before the chat sees the change.
            // Then, if the friend is online, what waits is sent.
            chatManager.onFriendConnection(publicKey, status)
            contactRepository.setConnectionStatus(publicKey, status)
            // This device's push address (wake-up via UnifiedPush), or the request to forget it.
            pushAddressSharer.onFriendConnection(publicKey, status)
            if (status == ConnectionStatus.None) {
                fileTransferManager.resetForContact(publicKey)
            }
        }

        friendRequestHandler = handler@{ publicKey, message ->
            if (friendRequestRepository.count() > MAX_ACTIVE_FRIEND_REQUESTS) {
                if (!maxFriendRequestsWarningActive) {
                    Log.w(TAG, "Ignoring friend requests w/ $MAX_ACTIVE_FRIEND_REQUESTS already active")
                    maxFriendRequestsWarningActive = true
                }

                return@handler
            }

            maxFriendRequestsWarningActive = false
            wakeKeeper.markActive()
            val request = FriendRequest(publicKey, message)
            friendRequestRepository.add(request)
            notificationHelper.showFriendRequestNotification(request, silent = tox.getStatus() == UserStatus.Busy)
        }

        friendMessageHandler = { publicKey, type, msg ->
            // In wake-up mode Toxi stays online for another window: the contact may write again.
            wakeKeeper.markActive()
            messageRepository.add(
                Message(publicKey, msg, Sender.Received, type.toMessageType(), Int.MIN_VALUE, Date().time),
            )

            received(publicKey, "Message") { msg }
        }

        friendNameHandler = { publicKey, newName ->
            contactRepository.setName(publicKey, newName)
        }

        fileRecvChunkHandler = { publicKey, fileNumber, position, data ->
            fileTransferManager.addDataToTransfer(publicKey, fileNumber, position, data)
        }

        fileRecvHandler = { publicKey, fileNo, kind, fileSize, filename ->
            wakeKeeper.markActive()
            val name = if (kind == FileKind.Avatar.ordinal) publicKey else filename

            val id = fileTransferManager.add(FileTransfer(publicKey, fileNo, kind, fileSize, name, outgoing = false))

            if (kind == FileKind.Data.ordinal) {
                received(publicKey, "FileRecv") { ctx.getString(R.string.notification_file_transfer, name) }

                val autoAccept = settings.ftAutoAccept
                if (autoAccept == FtAutoAccept.All || autoAccept == FtAutoAccept.Images && isImage(filename)) {
                    fileTransferManager.accept(id)
                }
            }
        }

        fileRecvControlHandler = { publicKey: String, fileNo: Int, control: ToxFileControl ->
            fileTransferManager.setStatus(publicKey, fileNo, control)
        }

        fileChunkRequestHandler = { publicKey: String, fileNo: Int, position: Long, length: Int ->
            fileTransferManager.sendChunk(publicKey, fileNo, position, length)
        }

        selfConnectionStatusHandler = { status ->
            userRepository.updateConnection(tox.publicKey.string(), status)
        }

        friendTypingHandler = { publicKey, isTyping ->
            contactRepository.setTyping(publicKey, isTyping)
        }

        // The push URL of the contact (packet 181, TRIfA's GEMP). It is stored for the user to decide on and
        // never logged: whoever has it can wake the contact's device.
        friendLosslessPacketHandler = { publicKey, data ->
            when (val packet = readPushUrlPacket(data)) {
                null -> Unit
                is PushUrlPacket.Offered -> contactRepository.offerPushUrl(publicKey, packet.url)
                PushUrlPacket.Withdrawn -> contactRepository.withdrawPushUrl(publicKey)
                is PushUrlPacket.Rejected ->
                    Log.w(TAG, "Ignoring a push URL from ${publicKey.fingerprint()}: ${packet.problem}")
            }
        }
    }

    fun setUp(listener: ToxAvEventListener) = with(listener) {
        callHandler = { pk, audioEnabled, videoEnabled ->
            Log.e(TAG, "call ${pk.fingerprint()} $audioEnabled $videoEnabled")
            wakeKeeper.markActive()
            scope.launch {
                val contact = tryGetContact(pk, "Call") ?: return@launch
                notificationHelper.showPendingCallNotification(tox.getStatus(), contact)
                callManager.addPendingCall(contact)
            }
        }

        callStateHandler = { pk, callState ->
            Log.e(TAG, "callState ${pk.fingerprint()} $callState")
            if (callState and (ToxAvFriendCallState.FINISHED or ToxAvFriendCallState.ERROR) != 0) {
                audioPlayer?.stop()
                audioPlayer?.release()
                audioPlayer = null
                notificationHelper.dismissCallNotification(PublicKey(pk))
                callManager.endCall(PublicKey(pk))
            }
        }

        videoBitRateHandler = { pk, bitRate ->
            Log.e(TAG, "videoBitRate ${pk.fingerprint()} $bitRate")
        }

        videoReceiveFrameHandler = {
                pk,
                width,
                height,
                y,
                u,
                v,
                yStride,
                uStride,
                vStride,
            ->
            Log.v(
                TAG,
                "videoReceiveFrame ${pk.fingerprint()}" +
                    "$width $height" +
                    "${y.size} ${u.size} ${v.size}" +
                    "$yStride $uStride $vStride",
            )
        }

        audioBitRateHandler = { pk, bitRate ->
            Log.e(TAG, "audioBitRate ${pk.fingerprint()} $bitRate")
        }

        audioReceiveFrameHandler = { _, pcm, channels, samplingRate ->
            if (audioPlayer == null) {
                audioPlayer = AudioPlayer(samplingRate, channels)
                audioPlayer?.start()
            }
            audioPlayer?.buffer(pcm)
        }
    }
}

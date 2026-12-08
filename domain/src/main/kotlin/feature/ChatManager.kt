// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import android.util.Log
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.tox.MAX_MESSAGE_LENGTH
import im.toxi.domain.tox.Tox
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "ChatManager"

@Singleton
class ChatManager @Inject constructor(
    private val scope: CoroutineScope,
    private val contactRepository: ContactRepository,
    private val messageRepository: MessageRepository,
    private val tox: Tox,
) {
    /** The key of the contact whose chat is on the screen, empty while none is. What it has counts as read. */
    var activeChat = ""
        set(value) {
            field = value
            if (value.isNotEmpty()) {
                scope.launch {
                    contactRepository.markRead(value)
                }
            }
        }

    fun messagesFor(publicKey: PublicKey) = messageRepository.get(publicKey.string())

    /** The newest message of each chat, for the chat list. */
    fun latestMessages(): Flow<List<Message>> = messageRepository.getLatest()

    /** Per contact, how many received messages came after the one the user saw last. */
    fun unreadCounts(): Flow<List<ContactUnread>> = messageRepository.getUnread()

    /** Everything in the chat with [publicKey] until now counts as seen. */
    fun markRead(publicKey: PublicKey) = scope.launch { contactRepository.markRead(publicKey.string()) }

    fun sendMessage(publicKey: PublicKey, message: String, type: MessageType = MessageType.Normal) = scope.launch {
        val contact = contactRepository.get(publicKey.string()).first()
        if (contact == null) {
            // Deleted between writing and sending: Tox has no friend to send this to.
            Log.e(TAG, "Not sending a message to ${publicKey.fingerprint()}, who is not a contact")
            return@launch
        }

        if (contact.connectionStatus == ConnectionStatus.None) {
            queueMessage(publicKey, message, type)
            return@launch
        }

        val msgs = message.splitUtf8(MAX_MESSAGE_LENGTH)
        while (msgs.size > 1) {
            tox.sendMessage(publicKey, msgs.removeAt(0), type)
        }

        messageRepository.add(
            Message(
                publicKey.string(),
                message,
                Sender.Sent,
                type,
                tox.sendMessage(publicKey, msgs.first(), type),
            ),
        )
    }

    private fun queueMessage(publicKey: PublicKey, message: String, type: MessageType) =
        messageRepository.add(Message(publicKey.string(), message, Sender.Sent, type, Int.MIN_VALUE))

    fun resend(messages: List<Message>) = scope.launch {
        for (message in messages) {
            val msgs = message.message.splitUtf8(MAX_MESSAGE_LENGTH)

            while (msgs.size > 1) {
                tox.sendMessage(PublicKey(message.publicKey), msgs.removeAt(0), message.type)
            }

            messageRepository.setCorrelationId(
                message.id,
                tox.sendMessage(PublicKey(message.publicKey), msgs.first(), message.type),
            )
        }
    }

    fun deleteMessage(id: Long) = scope.launch {
        messageRepository.deleteMessage(id)
    }

    fun clearHistory(publicKey: PublicKey) = scope.launch {
        messageRepository.delete(publicKey.string())
        contactRepository.setLastMessage(publicKey.string(), 0)
    }

    /**
     * Tells [publicKey] whether we are typing. The notifications go out one after the other, in the order
     * they were given: launched one by one on the app's multi-threaded scope, a "not typing" could
     * overtake the "typing" before it and leave the contact seeing us type.
     */
    fun setTyping(publicKey: PublicKey, typing: Boolean) {
        typingUpdates.add(publicKey to typing)
        sendTypingUpdates()
    }

    private val typingUpdates = ConcurrentLinkedQueue<Pair<PublicKey, Boolean>>()
    private val sendingTypingUpdates = AtomicBoolean(false)

    /**
     * At most one coroutine sends, and only while there is something to send: it takes the queue in order
     * and ends when it is empty. What arrives while it ends is picked up by whichever side sees it last.
     */
    private fun sendTypingUpdates() {
        if (!sendingTypingUpdates.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val (publicKey, typing) = typingUpdates.poll() ?: break
                    try {
                        tox.setTyping(publicKey, typing)
                    } catch (e: Exception) {
                        // A contact that is gone or a Tox that is not running: nothing to tell. Names no key.
                        Log.w(TAG, "Typing notification not sent: ${e.javaClass.simpleName}")
                    }
                }
            } finally {
                sendingTypingUpdates.set(false)
                if (typingUpdates.isNotEmpty()) sendTypingUpdates()
            }
        }
    }
}

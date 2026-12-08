// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import android.util.Log
import androidx.paging.PagingSource
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageText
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val TAG = "ChatManager"

/** The correlation id of a message toxcore has not taken (yet). */
private const val NOT_HANDED_OVER = Int.MIN_VALUE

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

    /** The chat with [publicKey] newest first, page by page. */
    fun messagePages(publicKey: PublicKey): PagingSource<Int, Message> = messageRepository.pages(publicKey.string())

    /** The message with this id, if it still exists. Reads the database: not on the main thread. */
    fun message(id: Long): Message? = messageRepository.find(id)

    /**
     * Up to [limit] text messages of the chat with [publicKey] older than the one with id [before], newest
     * first, id and text only: a search goes through them a part at a time. Not on the main thread.
     */
    fun messageTexts(publicKey: PublicKey, before: Long, limit: Int): List<MessageText> =
        messageRepository.texts(publicKey.string(), before, limit)

    /** Where the message with [id] is in the chat with [publicKey]: 0 for the newest. Not on the main thread. */
    fun positionOf(publicKey: PublicKey, id: Long): Int = messageRepository.positionOf(publicKey.string(), id)

    /** The newest message of each chat, for the chat list. */
    fun latestMessages(): Flow<List<Message>> = messageRepository.getLatest()

    /** Per contact, how many received messages came after the one the user saw last. */
    fun unreadCounts(): Flow<List<ContactUnread>> = messageRepository.getUnread()

    /** Everything in the chat with [publicKey] until now counts as seen. */
    fun markRead(publicKey: PublicKey) = scope.launch { contactRepository.markRead(publicKey.string()) }

    /**
     * Stores [message] and hands it to toxcore if the contact is online; otherwise it waits and is sent when the
     * contact comes online ([onFriendConnection]). Messages are stored and handed over in the order of the calls.
     */
    fun sendMessage(publicKey: PublicKey, message: String, type: MessageType = MessageType.Normal) =
        // Started at once, so that the calls queue up for the mutex (which is fair) in the order they were made.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            sending.withLock {
                val contact = contactRepository.get(publicKey.string()).first()
                if (contact == null) {
                    // Deleted between writing and sending: Tox has no friend to send this to.
                    Log.e(TAG, "Not sending a message to ${publicKey.fingerprint()}, who is not a contact")
                    return@withLock
                }
                // Stored as waiting first: the row is there before any receipt for it can arrive.
                val row = Message(publicKey.string(), message, Sender.Sent, type, NOT_HANDED_OVER)
                row.id = messageRepository.add(row)
                if (contact.connectionStatus != ConnectionStatus.None) handOver(row)
            }
        }

    // What toxcore took and has not confirmed yet: per contact, toxcore's message id of the (last part of the)
    // message and the id of its row. toxcore forgets these when the friend goes offline and when the instance
    // ends, and numbers messages anew in every instance; so does this map, see onFriendConnection.
    private val handedOver = HashMap<String, HashMap<Int, Long>>()

    // Guards handedOver: a message is handed over and noted, a receipt looked up, or a connection change
    // applied, one at a time. The Tox event callbacks take it on toxcore's thread, outside toxcore itself.
    private val lock = Any()
    private val sending = Mutex()
    private val awaiting = MutableStateFlow<Map<String, Set<Long>>>(emptyMap())

    /**
     * The ids of the messages to [publicKey] that toxcore took while the contact is online and the contact's
     * client has not confirmed yet ("sent"). Own messages that are neither in here nor confirmed are waiting:
     * they go out when the contact is online again.
     */
    fun awaitingReceipt(publicKey: PublicKey): Flow<Set<Long>> =
        awaiting.map { it[publicKey.string()].orEmpty() }.distinctUntilChanged()

    /**
     * Gives [message] to toxcore, in parts if it is too long, and notes it as sent. If toxcore does not take it
     * (the friend went offline a moment ago, its queue is full), it stays waiting. Returns whether it was taken.
     */
    private fun handOver(message: Message): Boolean = synchronized(lock) {
        val publicKey = PublicKey(message.publicKey)
        val parts = message.message.splitUtf8(MAX_MESSAGE_LENGTH)
        val messageId = try {
            var last = 0
            // A part that went out before a later one failed goes out again with the whole message.
            for (part in parts) last = tox.sendMessage(publicKey, part, message.type)
            last
        } catch (e: Exception) {
            // Names no key and no text.
            Log.w(TAG, "toxcore did not take a message, it waits: ${e.javaClass.simpleName}")
            return false
        }
        messageRepository.setCorrelationId(message.id, messageId)
        handedOver.getOrPut(message.publicKey) { HashMap() }[messageId] = message.id
        publish()
        true
    }

    /** The receipt of toxcore for message [messageId] to [publicKey]: the friend's client has the message. */
    fun onReceipt(publicKey: String, messageId: Int, time: Long = System.currentTimeMillis()) = synchronized(lock) {
        val rows = handedOver[publicKey] ?: return
        val id = rows[messageId] ?: return
        messageRepository.setDelivered(id, time)
        rows.remove(messageId)
        publish()
    }

    /**
     * The friend's connection changed. When it goes offline toxcore drops what it had not confirmed, so all of
     * that waits again. When it comes online, nothing toxcore holds for the friend can predate this moment (the
     * last offline, or a new instance, emptied it), so the same applies; then everything waiting is handed over,
     * by the job returned.
     */
    fun onFriendConnection(publicKey: String, status: ConnectionStatus): Job? {
        synchronized(lock) {
            if (handedOver.remove(publicKey) != null) publish()
        }
        if (status == ConnectionStatus.None) return null
        return scope.launch {
            sending.withLock {
                for (message in messageRepository.getUndelivered(publicKey)) {
                    if (!handOver(message)) break
                }
            }
        }
    }

    // Call with lock held.
    private fun publish() {
        awaiting.value = handedOver.mapValues { (_, rows) -> rows.values.toSet() }.filterValues { it.isNotEmpty() }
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

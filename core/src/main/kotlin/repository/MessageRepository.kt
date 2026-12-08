// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import androidx.paging.PagingSource
import im.toxi.core.db.MessageDao
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageText
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class MessageRepository @Inject internal constructor(
    private val messageDao: MessageDao,
    private val contactRepository: ContactRepository,
) {
    /** Stores [message] and returns its id. */
    fun add(message: Message): Long {
        val id = messageDao.save(message)
        contactRepository.setLastMessage(message.publicKey, Date().time)
        return id
    }

    fun get(conversation: String): Flow<List<Message>> = messageDao.load(conversation)

    /** The conversation newest first, page by page; a new source after every change to the messages. */
    fun pages(conversation: String): PagingSource<Int, Message> = messageDao.pages(conversation)

    fun find(id: Long): Message? = messageDao.find(id)

    /** Text messages of [conversation] older than [before], newest first, [limit] at most; see MessageDao.texts. */
    fun texts(conversation: String, before: Long, limit: Int): List<MessageText> =
        messageDao.texts(conversation, before, limit)

    /** The place of the message with [id] in [conversation], counted from the newest, which is 0. */
    fun positionOf(conversation: String, id: Long): Int = messageDao.countNewer(conversation, id)

    /** The user's own text messages that the friend's client has not confirmed, oldest first. */
    fun getUndelivered(conversation: String): List<Message> = messageDao.loadUndelivered(conversation)

    fun setCorrelationId(id: Long, correlationId: Int) = messageDao.setCorrelationId(id, correlationId)

    fun delete(conversation: String) = messageDao.delete(conversation)

    fun deleteMessage(id: Long) = messageDao.deleteMessage(id)

    /** The friend's client confirmed the message with this id at [timestamp]. */
    fun setDelivered(id: Long, timestamp: Long) = messageDao.setDelivered(id, timestamp)

    /** The newest message of each conversation. */
    fun getLatest(): Flow<List<Message>> = messageDao.loadLatest()

    /** Per contact, the received messages after the one the user saw last; contacts without any are left out. */
    fun getUnread(): Flow<List<ContactUnread>> = messageDao.loadUnread()
}

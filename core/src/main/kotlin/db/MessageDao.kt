// SPDX-FileCopyrightText: 2019-2021 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageText
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    /** Stores [message] and returns its id. */
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun save(message: Message): Long

    @Query("SELECT * FROM messages WHERE conversation == :conversation")
    fun load(conversation: String): Flow<List<Message>>

    /**
     * The conversation newest first, a page at a time. It walks the index on `conversation` backwards (its
     * entries end in the id), so neither the first page nor the count needs the whole conversation sorted.
     */
    @Query("SELECT * FROM messages WHERE conversation == :conversation ORDER BY id DESC")
    fun pages(conversation: String): PagingSource<Int, Message>

    @Query("SELECT * FROM messages WHERE id == :id")
    fun find(id: Long): Message?

    /**
     * The id and text of up to [limit] text and action messages of [conversation] older than [before], newest
     * first: what a search in the chat goes through, a part at a time, along the index on the conversation.
     */
    @Query(
        "SELECT id, message FROM messages WHERE conversation == :conversation AND id < :before AND type != :file " +
            "ORDER BY id DESC LIMIT :limit",
    )
    fun texts(
        conversation: String,
        before: Long,
        limit: Int,
        file: MessageType = MessageType.FileTransfer,
    ): List<MessageText>

    /** How many messages of [conversation] are newer than the one with [id]: its place in the chat, newest first. */
    @Query("SELECT COUNT(*) FROM messages WHERE conversation == :conversation AND id > :id")
    fun countNewer(conversation: String, id: Long): Int

    /**
     * The user's own text and action messages in [conversation] that the friend's client has not confirmed,
     * oldest first. Files are not among them: a transfer has its own state.
     */
    @Query(
        "SELECT * FROM messages WHERE conversation == :conversation AND sender == :sent AND timestamp == 0 " +
            "AND type != :file ORDER BY id",
    )
    fun loadUndelivered(
        conversation: String,
        sent: Sender = Sender.Sent,
        file: MessageType = MessageType.FileTransfer,
    ): List<Message>

    @Query("UPDATE messages SET correlation_id = :correlationId WHERE id == :id")
    fun setCorrelationId(id: Long, correlationId: Int)

    @Query("DELETE FROM messages WHERE conversation == :conversation")
    fun delete(conversation: String)

    /** The friend's client confirmed the message with this id at [timestamp]; only the first confirmation counts. */
    @Query("UPDATE messages SET timestamp = :timestamp WHERE id == :id AND timestamp == 0")
    fun setDelivered(id: Long, timestamp: Long)

    @Query("DELETE FROM messages WHERE id = :id")
    fun deleteMessage(id: Long)

    /** The newest message of each conversation that has one. */
    @Query("SELECT * FROM messages WHERE id IN (SELECT MAX(id) FROM messages GROUP BY conversation)")
    fun loadLatest(): Flow<List<Message>>

    /** The contacts with received messages after the one the user saw last, and how many. */
    @Query(
        "SELECT m.conversation AS public_key, COUNT(*) AS unread FROM messages m " +
            "JOIN contacts c ON c.public_key = m.conversation " +
            "WHERE m.sender = :received AND m.id > c.last_read_id GROUP BY m.conversation",
    )
    fun loadUnread(received: Sender = Sender.Received): Flow<List<ContactUnread>>
}

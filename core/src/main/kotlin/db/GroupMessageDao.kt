// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupUnread
import im.toxi.core.vo.Sender
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupMessageDao {
    /** Returns the id of the new row. */
    @Insert
    fun insert(message: GroupMessage): Long

    @Query("SELECT * FROM group_messages WHERE chat_id = :chatId ORDER BY id")
    fun load(chatId: String): Flow<List<GroupMessage>>

    /** The newest message of each group that has one. */
    @Query("SELECT * FROM group_messages WHERE id IN (SELECT MAX(id) FROM group_messages GROUP BY chat_id)")
    fun loadLatest(): Flow<List<GroupMessage>>

    /** The groups with received messages after the one the user saw last, and how many. */
    @Query(
        "SELECT m.chat_id AS chat_id, COUNT(*) AS unread FROM group_messages m " +
            "JOIN group_chats g ON g.chat_id = m.chat_id " +
            "WHERE m.sender = :received AND m.id > g.last_read_id GROUP BY m.chat_id",
    )
    fun loadUnread(received: Sender = Sender.Received): Flow<List<GroupUnread>>

    @Query("DELETE FROM group_messages WHERE chat_id = :chatId")
    fun deleteAll(chatId: String)

    @Query("DELETE FROM group_messages WHERE id = :id")
    fun delete(id: Long)
}

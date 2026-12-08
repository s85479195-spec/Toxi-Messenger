// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import im.toxi.core.vo.GroupMessage
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupMessageDao {
    /** Returns the id of the new row. */
    @Insert
    fun insert(message: GroupMessage): Long

    @Query("SELECT * FROM group_messages WHERE chat_id = :chatId ORDER BY id")
    fun load(chatId: String): Flow<List<GroupMessage>>

    @Query("DELETE FROM group_messages WHERE chat_id = :chatId")
    fun deleteAll(chatId: String)

    @Query("DELETE FROM group_messages WHERE id = :id")
    fun delete(id: Long)
}

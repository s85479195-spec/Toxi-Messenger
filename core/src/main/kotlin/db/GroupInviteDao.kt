// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import im.toxi.core.vo.GroupInvite
import kotlinx.coroutines.flow.Flow

@Dao
interface GroupInviteDao {
    /** The same invite from the same friend is kept once. Returns the id of the new row, or -1 if it was there. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    fun insert(invite: GroupInvite): Long

    @Query("SELECT * FROM group_invites ORDER BY received_at")
    fun loadAll(): Flow<List<GroupInvite>>

    @Query("SELECT * FROM group_invites WHERE id = :id")
    fun get(id: Long): GroupInvite?

    @Query("DELETE FROM group_invites WHERE id = :id")
    fun delete(id: Long)
}

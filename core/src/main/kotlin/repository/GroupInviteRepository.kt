// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.GroupInviteDao
import im.toxi.core.vo.GroupInvite
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class GroupInviteRepository @Inject constructor(private val dao: GroupInviteDao) {
    /** Returns whether the invite is new; the same invite from the same friend is kept once. */
    fun add(invite: GroupInvite): Boolean = dao.insert(invite) != -1L
    fun getAll(): Flow<List<GroupInvite>> = dao.loadAll()
    fun find(id: Long): GroupInvite? = dao.get(id)
    fun delete(id: Long) = dao.delete(id)
}

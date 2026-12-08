// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.GroupMessageDao
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupUnread
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class GroupMessageRepository @Inject constructor(private val dao: GroupMessageDao) {
    /** Returns the id of the stored message. */
    fun add(message: GroupMessage): Long = dao.insert(message)
    fun get(chatId: String): Flow<List<GroupMessage>> = dao.load(chatId)

    /** The newest message of each group that has one. */
    fun getLatest(): Flow<List<GroupMessage>> = dao.loadLatest()

    /** The groups with unread received messages, and how many. */
    fun getUnread(): Flow<List<GroupUnread>> = dao.loadUnread()
    fun deleteAll(chatId: String) = dao.deleteAll(chatId)
    fun delete(id: Long) = dao.delete(id)
}

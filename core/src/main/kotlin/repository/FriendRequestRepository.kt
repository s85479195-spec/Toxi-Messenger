// SPDX-FileCopyrightText: 2019-2024 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.FriendRequestDao
import im.toxi.core.vo.FriendRequest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class FriendRequestRepository @Inject internal constructor(private val friendRequestDao: FriendRequestDao) {
    fun add(friendRequest: FriendRequest) = friendRequestDao.save(friendRequest)

    fun delete(friendRequest: FriendRequest) = friendRequestDao.delete(friendRequest)

    fun getAll(): Flow<List<FriendRequest>> = friendRequestDao.loadAll()

    fun get(publicKey: String): Flow<FriendRequest?> = friendRequestDao.load(publicKey)

    fun count(): Int = friendRequestDao.count()
}

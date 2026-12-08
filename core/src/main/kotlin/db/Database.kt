// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupIgnoredPeer
import im.toxi.core.vo.GroupInvite
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.Message
import im.toxi.core.vo.User

@Database(
    entities = [
        Contact::class,
        FileTransfer::class,
        FriendRequest::class,
        Message::class,
        User::class,
        GroupChat::class,
        GroupPeer::class,
        GroupMessage::class,
        GroupInvite::class,
        GroupIgnoredPeer::class,
    ],
    version = 10,
)
@TypeConverters(Converters::class)
abstract class Database : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun fileTransferDao(): FileTransferDao
    abstract fun friendRequestDao(): FriendRequestDao
    abstract fun messageDao(): MessageDao
    abstract fun userDao(): UserDao
    abstract fun groupDao(): GroupDao
    abstract fun groupMessageDao(): GroupMessageDao
    abstract fun groupInviteDao(): GroupInviteDao
}

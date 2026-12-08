// SPDX-FileCopyrightText: 2019-2024 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.di

import android.content.Context
import androidx.room.Room
import dagger.Module
import dagger.Provides
import im.toxi.app.App
import im.toxi.app.db.DatabaseStartup
import im.toxi.app.db.DatabaseStatus
import im.toxi.core.db.ALL_MIGRATIONS
import im.toxi.core.db.ContactDao
import im.toxi.core.db.Database
import im.toxi.core.db.FileTransferDao
import im.toxi.core.db.FriendRequestDao
import im.toxi.core.db.GroupDao
import im.toxi.core.db.GroupInviteDao
import im.toxi.core.db.GroupMessageDao
import im.toxi.core.db.MessageDao
import im.toxi.core.db.UserDao
import javax.inject.Singleton

@Module
class DatabaseModule {
    @Singleton
    @Provides
    fun provideDatabaseStartup(appContext: Context): DatabaseStartup =
        (appContext.applicationContext as App).databaseStartup

    @Singleton
    @Provides
    fun provideDatabase(appContext: Context, startup: DatabaseStartup): Database {
        // Whoever gets here has asked DatabaseStartup and was told "ready"; see its documentation.
        val ready = startup.decided as? DatabaseStatus.Ready
            ?: error("The database was asked for although it is not ready")
        val builder = Room.databaseBuilder(appContext, Database::class.java, ready.name)
        ready.openHelperFactory?.let { builder.openHelperFactory(it) }
        return builder.addMigrations(*ALL_MIGRATIONS).build()
    }
}

@Module
class DaoModule {
    @Singleton
    @Provides
    internal fun provideContactDao(db: Database): ContactDao = db.contactDao()

    @Singleton
    @Provides
    internal fun provideFileTransferDao(db: Database): FileTransferDao = db.fileTransferDao()

    @Singleton
    @Provides
    internal fun provideFriendRequestDao(db: Database): FriendRequestDao = db.friendRequestDao()

    @Singleton
    @Provides
    internal fun provideMessageDao(db: Database): MessageDao = db.messageDao()

    @Singleton
    @Provides
    internal fun provideUserDao(db: Database): UserDao = db.userDao()

    @Singleton
    @Provides
    internal fun provideGroupDao(db: Database): GroupDao = db.groupDao()

    @Singleton
    @Provides
    internal fun provideGroupMessageDao(db: Database): GroupMessageDao = db.groupMessageDao()

    @Singleton
    @Provides
    internal fun provideGroupInviteDao(db: Database): GroupInviteDao = db.groupInviteDao()
}

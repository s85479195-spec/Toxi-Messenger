// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "ALTER TABLE contacts ADD COLUMN has_unread_messages INTEGER NOT NULL DEFAULT 0",
    )
}

val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "ALTER TABLE messages ADD COLUMN type INTEGER NOT NULL DEFAULT 0",
    )
}

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS 'file_transfers'")
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS 'file_transfers' (
                'id' INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                'public_key' TEXT NOT NULL,
                'file_number' INTEGER NOT NULL,
                'file_kind' INTEGER NOT NULL,
                'file_size' INTEGER NOT NULL,
                'file_name' TEXT NOT NULL,
                'destination' TEXT NOT NULL,
                'outgoing' INTEGER NOT NULL,
                'progress' INTEGER NOT NULL)
            """.trimIndent(),
        )
    }
}

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "ALTER TABLE contacts ADD COLUMN draft_message TEXT NOT NULL DEFAULT ''",
    )
}

// The push URL a contact offered for waking their device, the one the user agreed to, and the one the user
// declined (or agreed to and removed), which is not offered again.
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN push_url_offered TEXT")
        db.execSQL("ALTER TABLE contacts ADD COLUMN push_url_approved TEXT")
        db.execSQL("ALTER TABLE contacts ADD COLUMN push_url_declined TEXT")
    }
}

// Group chats (toxcore's NGC groups): the groups, their peers, their messages and friends' invites. New tables
// only; nothing that was there changes. The statements are the ones Room exported for version 7.
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `group_chats` (`chat_id` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`topic` TEXT NOT NULL, `privacy` INTEGER NOT NULL, `voice` INTEGER NOT NULL, " +
                "`topic_locked` INTEGER NOT NULL, `peer_limit` INTEGER NOT NULL, `has_password` INTEGER NOT NULL, " +
                "`self_public_key` TEXT NOT NULL, `self_name` TEXT NOT NULL, `self_role` INTEGER NOT NULL, " +
                "`membership` INTEGER NOT NULL, `connection` INTEGER NOT NULL, `disconnect_reason` INTEGER, " +
                "PRIMARY KEY(`chat_id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `group_peers` (`chat_id` TEXT NOT NULL, `public_key` TEXT NOT NULL, " +
                "`name` TEXT NOT NULL, `role` INTEGER NOT NULL, `status` INTEGER NOT NULL, " +
                "`online` INTEGER NOT NULL, PRIMARY KEY(`chat_id`, `public_key`), " +
                "FOREIGN KEY(`chat_id`) REFERENCES `group_chats`(`chat_id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `group_messages` (`chat_id` TEXT NOT NULL, `sender` INTEGER NOT NULL, " +
                "`peer_public_key` TEXT, `peer_name` TEXT NOT NULL, `is_private` INTEGER NOT NULL, " +
                "`type` INTEGER NOT NULL, `message` TEXT NOT NULL, `message_id` INTEGER NOT NULL, " +
                "`timestamp` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                "FOREIGN KEY(`chat_id`) REFERENCES `group_chats`(`chat_id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_messages_chat_id` ON `group_messages` (`chat_id`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `group_invites` (`friend_public_key` TEXT NOT NULL, " +
                "`invite_data` BLOB NOT NULL, `group_name` TEXT NOT NULL, `received_at` INTEGER NOT NULL, " +
                "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)",
        )
        db.execSQL(
            "CREATE UNIQUE INDEX IF NOT EXISTS `index_group_invites_friend_public_key_invite_data` " +
                "ON `group_invites` (`friend_public_key`, `invite_data`)",
        )
    }
}

// Per group: muted (no notifications) and the newest message the user has seen, for the unread count. Only new
// columns of group_chats. Messages that came before this version count as unread: nobody has seen them, D1 had no
// screen for groups.
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE group_chats ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE group_chats ADD COLUMN last_read_id INTEGER NOT NULL DEFAULT 0")
    }
}

// Whom the user ignores in a group, on this device only (D4): a new table, empty. Ignoring was kept only in memory
// before, so there is nothing to carry over. The statement is the one Room exported for version 9.
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) = db.execSQL(
        "CREATE TABLE IF NOT EXISTS `group_ignored_peers` (`chat_id` TEXT NOT NULL, `public_key` TEXT NOT NULL, " +
            "PRIMARY KEY(`chat_id`, `public_key`), " +
            "FOREIGN KEY(`chat_id`) REFERENCES `group_chats`(`chat_id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
    )
}

// The chat list (C3): per contact the newest message the user has seen, for the unread count as groups have it
// since version 8, muted and pinned (only on this device); pinned per group; an index on messages.conversation for
// the last message and the count per contact. All messages from before count as seen: the flag has_unread_messages
// kept no number. A contact that had the flag keeps it, and so stays unread (without a number) until its chat is
// read. The index statement is the one Room exported for version 10.
val MIGRATION_9_10 = object : Migration(9, 10) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN last_read_id INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE contacts ADD COLUMN muted INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE contacts ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE group_chats ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_conversation` ON `messages` (`conversation`)")
        db.execSQL(
            "UPDATE contacts SET last_read_id = " +
                "IFNULL((SELECT MAX(id) FROM messages WHERE messages.conversation = contacts.public_key), 0)",
        )
    }
}

// Contact verification (C5): whether and how the user checked a contact's key, and when. Only new columns of
// contacts; nobody has checked a key before this version.
val MIGRATION_10_11 = object : Migration(10, 11) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE contacts ADD COLUMN verified INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE contacts ADD COLUMN verified_at INTEGER")
    }
}

val ALL_MIGRATIONS = arrayOf(
    MIGRATION_1_2,
    MIGRATION_2_3,
    MIGRATION_3_4,
    MIGRATION_4_5,
    MIGRATION_5_6,
    MIGRATION_6_7,
    MIGRATION_7_8,
    MIGRATION_8_9,
    MIGRATION_9_10,
    MIGRATION_10_11,
)

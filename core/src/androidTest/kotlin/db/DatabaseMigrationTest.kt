// SPDX-FileCopyrightText: 2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FT_NOT_STARTED
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.runner.RunWith

fun Boolean.toInt() = if (this) 1 else 0

private const val TEST_DB = "migration-test"
private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val PEER = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER_PEER = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @Rule
    @JvmField
    val helper: MigrationTestHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        Database::class.java.canonicalName,
        FrameworkSQLiteOpenHelperFactory(),
    )

    private val ft = FileTransfer(
        "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39",
        123,
        FileKind.Avatar.ordinal,
        9876,
        "bird.png2",
        false,
        FT_NOT_STARTED,
    )

    private val msg = Message(
        "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39",
        "hello i am robot beep beep boop",
        Sender.Sent,
        MessageType.Normal,
        99,
        12L,
    )

    private val contact = Contact(
        "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39",
        "robinli",
        "Hello I am robot beep beep boop",
        100,
        UserStatus.Busy,
        ConnectionStatus.TCP,
        true,
        "file:///home/robin/fantastic_bird.png",
    )

    @Test
    fun migrate_1_to_2() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            with(contact) {
                db.execSQL(
                    """INSERT INTO contacts VALUES (
                        '$publicKey',
                        '$name',
                        '$statusMessage',
                        $lastMessage,
                        ${status.ordinal},
                        ${connectionStatus.ordinal},
                        ${typing.toInt()},
                        '$avatarUri')
                    """.trimIndent(),
                )
            }

            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(cursor.columnCount, 8)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals(statusMessage, cursor.getString(2))
                assertEquals(lastMessage, cursor.getLong(3))
                assertEquals(status.ordinal, cursor.getInt(4))
                assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                assertEquals(typing.toInt(), cursor.getInt(6))
                assertEquals(avatarUri, cursor.getString(7))
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 2, true, MIGRATION_1_2).use { db ->
            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(cursor.columnCount, 9)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals(statusMessage, cursor.getString(2))
                assertEquals(lastMessage, cursor.getLong(3))
                assertEquals(status.ordinal, cursor.getInt(4))
                assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                assertEquals(typing.toInt(), cursor.getInt(6))
                assertEquals(avatarUri, cursor.getString(7))
                assertEquals(hasUnreadMessages.toInt(), cursor.getInt(8))
            }
        }
    }

    @Test
    fun migrate_2_to_3() {
        helper.createDatabase(TEST_DB, 2).use { db ->
            with(msg) {
                db.execSQL(
                    """INSERT INTO messages VALUES (
                        $id,
                        '$publicKey',
                        '$message',
                        ${sender.ordinal},
                        $correlationId,
                        $timestamp)
                    """.trimIndent(),
                )
            }

            db.query("SELECT * FROM messages").let { cursor ->
                assertEquals(cursor.columnCount, 6)
                with(msg) {
                    cursor.moveToFirst()
                    assertEquals(id, cursor.getLong(0))
                    assertEquals(publicKey, cursor.getString(1))
                    assertEquals(message, cursor.getString(2))
                    assertEquals(sender.ordinal, cursor.getInt(3))
                    assertEquals(correlationId, cursor.getInt(4))
                    assertEquals(timestamp, cursor.getLong(5))
                }
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 3, true, MIGRATION_2_3).use { db ->
            db.query("SELECT * FROM messages").let { cursor ->
                assertEquals(cursor.columnCount, 7)
                with(msg) {
                    cursor.moveToFirst()
                    assertEquals(id, cursor.getLong(0))
                    assertEquals(publicKey, cursor.getString(1))
                    assertEquals(message, cursor.getString(2))
                    assertEquals(sender.ordinal, cursor.getInt(3))
                    assertEquals(correlationId, cursor.getInt(4))
                    assertEquals(timestamp, cursor.getLong(5))
                    assertEquals(type.ordinal, cursor.getInt(6))
                }
            }
        }
    }

    @Test
    fun migrate_3_to_4() {
        helper.createDatabase(TEST_DB, 3).use { db ->
            with(ft) {
                db.execSQL(
                    """INSERT INTO file_transfers VALUES (
                        '$publicKey',
                        $fileNumber,
                        $fileKind,
                        $fileSize,
                        '$fileName',
                        ${outgoing.toInt()},
                        $progress)
                    """.trimIndent(),
                )
            }

            db.query("SELECT * FROM file_transfers").let { cursor ->
                assertEquals(7, cursor.columnCount)
                with(ft) {
                    cursor.moveToFirst()
                    assertEquals(publicKey, cursor.getString(0))
                    assertEquals(fileNumber, cursor.getInt(1))
                    assertEquals(fileKind, cursor.getInt(2))
                    assertEquals(fileSize, cursor.getLong(3))
                    assertEquals(fileName, cursor.getString(4))
                    assertEquals(outgoing.toInt(), cursor.getInt(5))
                    assertEquals(progress, cursor.getLong(6))
                }
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 4, true, MIGRATION_3_4).use { db ->
            // The table is nuked during the migration because it was useless before.
            assertEquals(db.query("SELECT * FROM file_transfers").count, 0)
        }
    }

    @Test
    fun migrate_4_to_5() {
        helper.createDatabase(TEST_DB, 4).use { db ->
            with(contact) {
                db.execSQL(
                    """INSERT INTO contacts VALUES (
                        '$publicKey',
                        '$name',
                        '$statusMessage',
                        $lastMessage,
                        ${status.ordinal},
                        ${connectionStatus.ordinal},
                        ${typing.toInt()},
                        '$avatarUri',
                        ${hasUnreadMessages.toInt()})
                    """.trimIndent(),
                )
            }

            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(9, cursor.columnCount)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals(statusMessage, cursor.getString(2))
                assertEquals(lastMessage, cursor.getLong(3))
                assertEquals(status.ordinal, cursor.getInt(4))
                assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                assertEquals(typing.toInt(), cursor.getInt(6))
                assertEquals(avatarUri, cursor.getString(7))
                assertEquals(hasUnreadMessages.toInt(), cursor.getInt(8))
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 5, true, MIGRATION_4_5).use { db ->
            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(10, cursor.columnCount)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals(statusMessage, cursor.getString(2))
                assertEquals(lastMessage, cursor.getLong(3))
                assertEquals(status.ordinal, cursor.getInt(4))
                assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                assertEquals(typing.toInt(), cursor.getInt(6))
                assertEquals(avatarUri, cursor.getString(7))
                assertEquals(hasUnreadMessages.toInt(), cursor.getInt(8))
                assertEquals(draftMessage, cursor.getString(9))
            }
        }
    }

    @Test
    fun migrate_5_to_6() {
        helper.createDatabase(TEST_DB, 5).use { db ->
            with(contact) {
                db.execSQL(
                    """INSERT INTO contacts VALUES (
                        '$publicKey',
                        '$name',
                        '$statusMessage',
                        $lastMessage,
                        ${status.ordinal},
                        ${connectionStatus.ordinal},
                        ${typing.toInt()},
                        '$avatarUri',
                        ${hasUnreadMessages.toInt()},
                        'a draft')
                    """.trimIndent(),
                )
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 6, true, MIGRATION_5_6).use { db ->
            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(13, cursor.columnCount)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals(statusMessage, cursor.getString(2))
                assertEquals(lastMessage, cursor.getLong(3))
                assertEquals(status.ordinal, cursor.getInt(4))
                assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                assertEquals(typing.toInt(), cursor.getInt(6))
                assertEquals(avatarUri, cursor.getString(7))
                assertEquals(hasUnreadMessages.toInt(), cursor.getInt(8))
                assertEquals("a draft", cursor.getString(9))
            }
            // No contact has offered a push URL yet, none is agreed to and none declined.
            assertEquals("push_url_offered", cursor.getColumnName(10))
            assertEquals("push_url_approved", cursor.getColumnName(11))
            assertEquals("push_url_declined", cursor.getColumnName(12))
            assertTrue(cursor.isNull(10))
            assertTrue(cursor.isNull(11))
            assertTrue(cursor.isNull(12))
        }
    }

    @Test
    fun migrate_6_to_7() {
        helper.createDatabase(TEST_DB, 6).use { db ->
            with(contact) {
                db.execSQL(
                    """INSERT INTO contacts VALUES (
                        '$publicKey',
                        '$name',
                        '$statusMessage',
                        $lastMessage,
                        ${status.ordinal},
                        ${connectionStatus.ordinal},
                        ${typing.toInt()},
                        '$avatarUri',
                        ${hasUnreadMessages.toInt()},
                        'a draft',
                        NULL,
                        'https://push.example/up',
                        NULL)
                    """.trimIndent(),
                )
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 7, true, MIGRATION_6_7).use { db ->
            val cursor = db.query("SELECT * FROM contacts").apply { moveToFirst() }
            assertEquals(13, cursor.columnCount)
            with(contact) {
                assertEquals(publicKey, cursor.getString(0))
                assertEquals(name, cursor.getString(1))
                assertEquals("a draft", cursor.getString(9))
                assertTrue(cursor.isNull(10))
                assertEquals("https://push.example/up", cursor.getString(11))
            }
            // The group tables are new and empty.
            for (table in listOf("group_chats", "group_peers", "group_messages", "group_invites")) {
                db.query("SELECT COUNT(*) FROM $table").use {
                    it.moveToFirst()
                    assertEquals(0, it.getInt(0), table)
                }
            }
        }
    }

    @Test
    fun migrate_7_to_8() {
        helper.createDatabase(TEST_DB, 7).use { db ->
            db.execSQL(
                "INSERT INTO group_chats (chat_id, name, topic, privacy, voice, topic_locked, peer_limit, " +
                    "has_password, self_public_key, self_name, self_role, membership, connection, " +
                    "disconnect_reason) VALUES ('$CHAT_ID', 'Birds', 'Tweets', 1, 0, 1, 100, 1, '$PEER', 'robin', " +
                    "0, 0, 2, NULL)",
            )
            db.execSQL(
                "INSERT INTO group_messages (chat_id, sender, peer_public_key, peer_name, is_private, type, " +
                    "message, message_id, timestamp, id) VALUES ('$CHAT_ID', 1, '$PEER', 'ada', 0, 0, 'hi', 7, 1, 3)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 8, true, MIGRATION_7_8).use { db ->
            db.query("SELECT name, topic, has_password, self_name, muted, last_read_id FROM group_chats").use {
                assertTrue(it.moveToFirst())
                assertEquals("Birds", it.getString(0))
                assertEquals("Tweets", it.getString(1))
                assertEquals(1, it.getInt(2))
                assertEquals("robin", it.getString(3))
                // Not muted, and the message from before is unread: nobody has seen it.
                assertEquals(0, it.getInt(4))
                assertEquals(0L, it.getLong(5))
            }
            db.query("SELECT COUNT(*) FROM group_messages WHERE chat_id = '$CHAT_ID'").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        }
    }

    @Test
    fun migrate_8_to_9() {
        helper.createDatabase(TEST_DB, 8).use { db ->
            db.execSQL(
                "INSERT INTO group_chats (chat_id, name, topic, privacy, voice, topic_locked, peer_limit, " +
                    "has_password, self_public_key, self_name, self_role, membership, connection, " +
                    "disconnect_reason, muted, last_read_id) VALUES ('$CHAT_ID', 'Birds', '', 1, 0, 1, 100, 0, " +
                    "'$PEER', 'robin', 0, 0, 0, NULL, 1, 4)",
            )
            db.execSQL(
                "INSERT INTO group_peers (chat_id, public_key, name, role, status, online) " +
                    "VALUES ('$CHAT_ID', '$OTHER_PEER', 'ada', 2, 0, 0)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 9, true, MIGRATION_8_9).use { db ->
            db.query("SELECT name, muted, last_read_id FROM group_chats").use {
                assertTrue(it.moveToFirst())
                assertEquals("Birds", it.getString(0))
                assertEquals(1, it.getInt(1))
                assertEquals(4L, it.getLong(2))
            }
            db.query("SELECT name FROM group_peers WHERE public_key = '$OTHER_PEER'").use {
                assertTrue(it.moveToFirst())
                assertEquals("ada", it.getString(0))
            }
            // Nobody was ignored for good before: the table is new and empty, and it takes an ignored peer.
            db.query("SELECT COUNT(*) FROM group_ignored_peers").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
            db.execSQL("INSERT INTO group_ignored_peers (chat_id, public_key) VALUES ('$CHAT_ID', '$OTHER_PEER')")
            db.query("SELECT public_key FROM group_ignored_peers WHERE chat_id = '$CHAT_ID'").use {
                assertTrue(it.moveToFirst())
                assertEquals(OTHER_PEER, it.getString(0))
            }
        }
    }

    @Test
    fun migrate_9_to_10() {
        helper.createDatabase(TEST_DB, 9).use { db ->
            for ((key, unread) in listOf(PEER to 1, OTHER_PEER to 0)) {
                db.execSQL(
                    "INSERT INTO contacts (public_key, name, status_message, last_message, status, " +
                        "connection_status, typing, avatar_uri, has_unread_messages, draft_message) " +
                        "VALUES ('$key', 'robin', '', 7, 0, 0, 0, '', $unread, 'a draft')",
                )
            }
            for ((id, sender) in listOf(3 to 1, 6 to 0)) {
                db.execSQL(
                    "INSERT INTO messages (id, conversation, message, sender, type, correlation_id, timestamp) " +
                        "VALUES ($id, '$PEER', 'hi', $sender, 0, 0, 1)",
                )
            }
            db.execSQL(
                "INSERT INTO group_chats (chat_id, name, topic, privacy, voice, topic_locked, peer_limit, " +
                    "has_password, self_public_key, self_name, self_role, membership, connection, " +
                    "disconnect_reason, muted, last_read_id) VALUES ('$CHAT_ID', 'Birds', '', 1, 0, 1, 100, 0, " +
                    "'$PEER', 'robin', 0, 0, 0, NULL, 1, 4)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 10, true, MIGRATION_9_10).use { db ->
            db.query(
                "SELECT public_key, draft_message, has_unread_messages, last_read_id, muted, pinned FROM contacts " +
                    "ORDER BY public_key",
            ).use {
                // Everything so far counts as read; the old mark stays until the chat is read.
                assertTrue(it.moveToFirst())
                assertEquals(PEER, it.getString(0))
                assertEquals("a draft", it.getString(1))
                assertEquals(1, it.getInt(2))
                assertEquals(6L, it.getLong(3))
                assertEquals(0, it.getInt(4))
                assertEquals(0, it.getInt(5))
                assertTrue(it.moveToNext())
                assertEquals(OTHER_PEER, it.getString(0))
                assertEquals(0, it.getInt(2))
                assertEquals(0L, it.getLong(3))
            }
            db.query("SELECT muted, last_read_id, pinned FROM group_chats").use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
                assertEquals(4L, it.getLong(1))
                assertEquals(0, it.getInt(2))
            }
            db.query("SELECT COUNT(*) FROM messages").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
            }
        }
    }

    @Test
    fun migrate_10_to_11() {
        helper.createDatabase(TEST_DB, 10).use { db ->
            db.execSQL(
                "INSERT INTO contacts (public_key, name, status_message, last_message, status, connection_status, " +
                    "typing, avatar_uri, has_unread_messages, draft_message, last_read_id, muted, pinned) " +
                    "VALUES ('$PEER', 'robin', '', 7, 0, 0, 0, '', 0, 'a draft', 3, 1, 1)",
            )
        }

        helper.runMigrationsAndValidate(TEST_DB, 11, true, MIGRATION_10_11).use { db ->
            db.query("SELECT name, draft_message, last_read_id, muted, pinned, verified, verified_at FROM contacts")
                .use {
                    // Kept as it was; nobody had checked a key before.
                    assertTrue(it.moveToFirst())
                    assertEquals("robin", it.getString(0))
                    assertEquals("a draft", it.getString(1))
                    assertEquals(3L, it.getLong(2))
                    assertEquals(1, it.getInt(3))
                    assertEquals(1, it.getInt(4))
                    assertEquals(0, it.getInt(5))
                    assertTrue(it.isNull(6))
                }
            db.execSQL("UPDATE contacts SET verified = 2, verified_at = 99 WHERE public_key = '$PEER'")
            db.query("SELECT verified, verified_at FROM contacts").use {
                assertTrue(it.moveToFirst())
                assertEquals(2, it.getInt(0))
                assertEquals(99L, it.getLong(1))
            }
        }
    }

    @Test
    fun run_all_migrations() {
        helper.createDatabase(TEST_DB, 1).use { db ->
            with(contact) {
                db.execSQL(
                    """INSERT INTO contacts VALUES (
                        '$publicKey',
                        '$name',
                        '$statusMessage',
                        $lastMessage,
                        ${status.ordinal},
                        ${connectionStatus.ordinal},
                        ${typing.toInt()},
                        '$avatarUri')
                    """.trimIndent(),
                )
            }
            with(msg) {
                db.execSQL(
                    """INSERT INTO messages VALUES (
                        $id,
                        '$publicKey',
                        '$message',
                        ${sender.ordinal},
                        $correlationId,
                        $timestamp)
                    """.trimIndent(),
                )
            }
            with(ft) {
                db.execSQL(
                    """INSERT INTO file_transfers VALUES (
                        '$publicKey',
                        $fileNumber,
                        $fileKind,
                        $fileSize,
                        '$fileName',
                        ${outgoing.toInt()},
                        $progress)
                    """.trimIndent(),
                )
            }

            db.query("SELECT * FROM contacts").let { cursor ->
                assertEquals(cursor.columnCount, 8)
                with(contact) {
                    cursor.moveToFirst()
                    assertEquals(publicKey, cursor.getString(0))
                    assertEquals(name, cursor.getString(1))
                    assertEquals(statusMessage, cursor.getString(2))
                    assertEquals(lastMessage, cursor.getLong(3))
                    assertEquals(status.ordinal, cursor.getInt(4))
                    assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                    assertEquals(typing.toInt(), cursor.getInt(6))
                    assertEquals(avatarUri, cursor.getString(7))
                }
            }
            db.query("SELECT * FROM messages").let { cursor ->
                assertEquals(cursor.columnCount, 6)
                with(msg) {
                    cursor.moveToFirst()
                    assertEquals(id, cursor.getLong(0))
                    assertEquals(publicKey, cursor.getString(1))
                    assertEquals(message, cursor.getString(2))
                    assertEquals(sender.ordinal, cursor.getInt(3))
                    assertEquals(correlationId, cursor.getInt(4))
                    assertEquals(timestamp, cursor.getLong(5))
                }
            }
            db.query("SELECT * FROM file_transfers").let { cursor ->
                assertEquals(7, cursor.columnCount)
                with(ft) {
                    cursor.moveToFirst()
                    assertEquals(publicKey, cursor.getString(0))
                    assertEquals(fileNumber, cursor.getInt(1))
                    assertEquals(fileKind, cursor.getInt(2))
                    assertEquals(fileSize, cursor.getLong(3))
                    assertEquals(fileName, cursor.getString(4))
                    assertEquals(outgoing.toInt(), cursor.getInt(5))
                    assertEquals(progress, cursor.getLong(6))
                }
            }
        }

        helper.runMigrationsAndValidate(TEST_DB, 11, true, *ALL_MIGRATIONS).use { db ->
            db.query("SELECT * FROM contacts").let { cursor ->
                assertEquals(cursor.columnCount, 18)
                with(contact) {
                    cursor.moveToFirst()
                    assertEquals(publicKey, cursor.getString(0))
                    assertEquals(name, cursor.getString(1))
                    assertEquals(statusMessage, cursor.getString(2))
                    assertEquals(lastMessage, cursor.getLong(3))
                    assertEquals(status.ordinal, cursor.getInt(4))
                    assertEquals(connectionStatus.ordinal, cursor.getInt(5))
                    assertEquals(typing.toInt(), cursor.getInt(6))
                    assertEquals(avatarUri, cursor.getString(7))
                    assertEquals(hasUnreadMessages.toInt(), cursor.getInt(8))
                    assertEquals(draftMessage, cursor.getString(9))
                    assertTrue(cursor.isNull(10))
                    assertTrue(cursor.isNull(11))
                    assertTrue(cursor.isNull(12))
                    // Version 10: the message from before counts as read; not muted, not pinned.
                    assertEquals(msg.id, cursor.getLong(13))
                    assertEquals(0, cursor.getInt(14))
                    assertEquals(0, cursor.getInt(15))
                    // Version 11: not verified.
                    assertEquals(0, cursor.getInt(16))
                    assertTrue(cursor.isNull(17))
                }
            }
            db.query("SELECT * FROM messages").let { cursor ->
                assertEquals(cursor.columnCount, 7)
                with(msg) {
                    cursor.moveToFirst()
                    assertEquals(id, cursor.getLong(0))
                    assertEquals(publicKey, cursor.getString(1))
                    assertEquals(message, cursor.getString(2))
                    assertEquals(sender.ordinal, cursor.getInt(3))
                    assertEquals(correlationId, cursor.getInt(4))
                    assertEquals(timestamp, cursor.getLong(5))
                    assertEquals(type.ordinal, cursor.getInt(6))
                }
            }
        }
    }
}

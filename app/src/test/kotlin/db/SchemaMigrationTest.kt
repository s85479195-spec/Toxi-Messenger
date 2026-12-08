// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.core.db.ALL_MIGRATIONS
import im.toxi.core.db.Database
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupIgnoredPeer
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupUnread
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.Verification
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.runner.RunWith

private const val NAME = "schema-migration-test"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val CHAT_ID = "10C00EB250C3233E343E2AEBA07115A5C28920E9C8D29492F6D00B29049EDC7E"
private const val PEER = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OTHER = "A6518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A31"
private const val SILENT = "C0518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A32"
private const val LATEST = 11

/**
 * The migrations on SQLite, without a device: a database of an older version is built from the schema Room
 * exported for it (core/schemas), then opened by Room with [ALL_MIGRATIONS]. Room itself compares the
 * tables after the migration with the entities of this build and refuses to open a database that differs.
 * The instrumented DatabaseMigrationTest does the same with Room's MigrationTestHelper on a device.
 */
@RunWith(AndroidJUnit4::class)
class SchemaMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file: File = context.getDatabasePath(NAME)

    @AfterTest
    fun tearDown() {
        SQLiteDatabase.deleteDatabase(file)
    }

    /** Writes the database of [version] the way Room created it, with one contact. */
    private fun createFromExportedSchema(version: Int, contact: ContentValues) {
        val dir = checkNotNull(System.getProperty("toxi.roomSchemaDir")) { "toxi.roomSchemaDir is not set" }
        val schema = JSONObject(File(dir, "${Database::class.java.name}/$version.json").readText())
            .getJSONObject("database")
        file.parentFile?.mkdirs()
        SQLiteDatabase.deleteDatabase(file)
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            val entities = schema.getJSONArray("entities")
            for (i in 0 until entities.length()) {
                val entity = entities.getJSONObject(i)
                val table = entity.getString("tableName")
                db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
                val indices = entity.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
            db.version = version
            db.insertOrThrow("contacts", null, contact)
        }
    }

    private fun openWithMigrations() = Room.databaseBuilder(context, Database::class.java, file.path)
        .addMigrations(*ALL_MIGRATIONS)
        .allowMainThreadQueries()
        .build()

    @Test
    fun `version 5 opens as the latest version, the contact kept and no push URL set`() {
        createFromExportedSchema(
            5,
            ContentValues().apply {
                put("public_key", PK)
                put("name", "robinli")
                put("status_message", "beep boop")
                put("last_message", 100L)
                put("status", 2)
                put("connection_status", 1)
                put("typing", 1)
                put("avatar_uri", "file:///bird.png")
                put("has_unread_messages", 1)
                put("draft_message", "a draft")
            },
        )

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            val contact = checkNotNull(runBlocking { room.contactDao().load(PK).first() })
            assertEquals("robinli", contact.name)
            assertEquals("beep boop", contact.statusMessage)
            assertEquals(100L, contact.lastMessage)
            assertEquals(true, contact.hasUnreadMessages)
            assertEquals("a draft", contact.draftMessage)
            assertNull(contact.pushUrlOffered)
            assertNull(contact.pushUrlApproved)
        } finally {
            room.close()
        }
    }

    @Test
    fun `version 6 opens as the latest version with the contact kept and empty group tables that work`() {
        createFromExportedSchema(
            6,
            ContentValues().apply {
                put("public_key", PK)
                put("name", "robinli")
                put("status_message", "beep boop")
                put("last_message", 100L)
                put("status", 2)
                put("connection_status", 1)
                put("typing", 1)
                put("avatar_uri", "file:///bird.png")
                put("has_unread_messages", 1)
                put("draft_message", "a draft")
                put("push_url_approved", "https://push.example/up")
                put("push_url_declined", "https://push.example/old")
            },
        )

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            val contact = checkNotNull(runBlocking { room.contactDao().load(PK).first() })
            assertEquals("robinli", contact.name)
            assertEquals("a draft", contact.draftMessage)
            assertNull(contact.pushUrlOffered)
            assertEquals("https://push.example/up", contact.pushUrlApproved)
            assertEquals("https://push.example/old", contact.pushUrlDeclined)
            assertEquals(emptyList(), runBlocking { room.groupDao().loadAll().first() })

            // The migrated tables take a group with a peer and a message, and deleting the group deletes both:
            // the foreign keys of the migration are those of the entities, and Room turns them on.
            room.groupDao().put(GroupChat(CHAT_ID, name = "Birds"))
            room.groupDao().putPeer(GroupPeer(CHAT_ID, PK, name = "robin"))
            room.groupMessageDao().insert(
                GroupMessage(CHAT_ID, Sender.Received, PK, "robin", false, MessageType.Normal, "tweet", 7, 1L),
            )
            assertEquals(1, runBlocking { room.groupMessageDao().load(CHAT_ID).first() }.size)
            room.groupDao().delete(CHAT_ID)
            assertNull(room.groupDao().getPeer(CHAT_ID, PK))
            assertTrue(runBlocking { room.groupMessageDao().load(CHAT_ID).first() }.isEmpty())
        } finally {
            room.close()
        }
    }

    @Test
    fun `version 7 opens as the latest version with its groups kept, not muted, and their messages unread`() {
        createFromExportedSchema(7, ContentValues().apply { put("public_key", PK) }.withContactDefaults())
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.insertOrThrow(
                "group_chats",
                null,
                ContentValues().apply {
                    put("chat_id", CHAT_ID)
                    put("name", "Birds")
                    put("topic", "Tweets")
                    put("privacy", 1)
                    put("voice", 0)
                    put("topic_locked", 1)
                    put("peer_limit", 100)
                    put("has_password", 1)
                    put("self_public_key", PK)
                    put("self_name", "robin")
                    put("self_role", 0)
                    put("membership", 0)
                    put("connection", 2)
                },
            )
            for (text in listOf("one", "two")) {
                db.insertOrThrow(
                    "group_messages",
                    null,
                    ContentValues().apply {
                        put("chat_id", CHAT_ID)
                        put("sender", Sender.Received.ordinal)
                        put("peer_public_key", PK)
                        put("peer_name", "ada")
                        put("is_private", 0)
                        put("type", 0)
                        put("message", text)
                        put("message_id", 1)
                        put("timestamp", 1L)
                    },
                )
            }
        }

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            val group = checkNotNull(room.groupDao().get(CHAT_ID))
            assertEquals("Birds" to "Tweets", group.name to group.topic)
            assertEquals(true, group.hasPassword)
            assertEquals(false, group.muted)
            assertEquals(0L, group.lastReadId)
            assertEquals(
                listOf(GroupUnread(CHAT_ID, 2)),
                runBlocking { room.groupMessageDao().loadUnread().first() },
            )

            room.groupDao().setMuted(CHAT_ID, true)
            room.groupDao().markRead(CHAT_ID)
            assertEquals(true, room.groupDao().get(CHAT_ID)?.muted)
            assertEquals(emptyList(), runBlocking { room.groupMessageDao().loadUnread().first() })
        } finally {
            room.close()
        }
    }

    @Test
    fun `version 8 opens as the latest version with groups and peers kept and nobody ignored, and ignoring works`() {
        createFromExportedSchema(8, ContentValues().apply { put("public_key", PK) }.withContactDefaults())
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.insertOrThrow(
                "group_chats",
                null,
                ContentValues().apply {
                    put("chat_id", CHAT_ID)
                    put("name", "Birds")
                    put("topic", "")
                    put("privacy", 1)
                    put("voice", 0)
                    put("topic_locked", 1)
                    put("peer_limit", 100)
                    put("has_password", 0)
                    put("self_public_key", PK)
                    put("self_name", "robin")
                    put("self_role", 0)
                    put("membership", 0)
                    put("connection", 0)
                    put("muted", 1)
                    put("last_read_id", 4)
                },
            )
            db.insertOrThrow(
                "group_peers",
                null,
                ContentValues().apply {
                    put("chat_id", CHAT_ID)
                    put("public_key", PEER)
                    put("name", "ada")
                    put("role", 2)
                    put("status", 0)
                    put("online", 0)
                },
            )
        }

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            assertEquals(true to 4L, checkNotNull(room.groupDao().get(CHAT_ID)).let { it.muted to it.lastReadId })
            assertEquals("ada", room.groupDao().getPeer(CHAT_ID, PEER)?.name)
            assertEquals(emptyList(), room.groupDao().getAllIgnored())

            // The new table takes an ignored peer, only for a stored group, and loses it with the group.
            room.groupDao().insertIgnored(CHAT_ID, PEER)
            room.groupDao().insertIgnored(CHAT_ID, PEER)
            room.groupDao().insertIgnored("00$CHAT_ID".take(CHAT_ID.length), PEER)
            assertEquals(listOf(GroupIgnoredPeer(CHAT_ID, PEER)), room.groupDao().getAllIgnored())
            assertEquals(listOf(PEER), runBlocking { room.groupDao().loadIgnored(CHAT_ID).first() })
            room.groupDao().delete(CHAT_ID)
            assertEquals(emptyList(), room.groupDao().getAllIgnored())
        } finally {
            room.close()
        }
    }

    @Test
    fun `version 9 opens as the latest version with everything read so far, nothing muted or pinned, old marks kept`() {
        // PK had the old unread mark, OTHER not; SILENT has no messages.
        createFromExportedSchema(
            9,
            ContentValues().apply { put("public_key", PK) }.withContactDefaults().apply {
                put("has_unread_messages", 1)
                put("draft_message", "a draft")
                put("push_url_approved", "https://push.example/up")
            },
        )
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            for (key in listOf(OTHER, SILENT)) {
                db.insertOrThrow(
                    "contacts",
                    null,
                    ContentValues().apply {
                        put("public_key", key)
                    }.withContactDefaults(),
                )
            }
            fun message(id: Long, key: String, sender: Sender, text: String) = db.insertOrThrow(
                "messages",
                null,
                ContentValues().apply {
                    put("id", id)
                    put("conversation", key)
                    put("message", text)
                    put("sender", sender.ordinal)
                    put("type", MessageType.Normal.ordinal)
                    put("correlation_id", 0)
                    put("timestamp", id)
                },
            )
            message(3, PK, Sender.Received, "hi")
            message(5, OTHER, Sender.Sent, "hello")
            message(8, PK, Sender.Received, "are you there?")
            message(9, OTHER, Sender.Received, "yes")
            db.insertOrThrow(
                "group_chats",
                null,
                ContentValues().apply {
                    put("chat_id", CHAT_ID)
                    put("name", "Birds")
                    put("topic", "")
                    put("privacy", 1)
                    put("voice", 0)
                    put("topic_locked", 1)
                    put("peer_limit", 100)
                    put("has_password", 0)
                    put("self_public_key", PK)
                    put("self_name", "robin")
                    put("self_role", 0)
                    put("membership", 0)
                    put("connection", 0)
                    put("muted", 1)
                    put("last_read_id", 4)
                },
            )
        }

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            val dao = room.contactDao()
            fun contact(key: String) = checkNotNull(runBlocking { dao.load(key).first() })
            fun unread() = runBlocking { room.messageDao().loadUnread().first() }

            // Kept as they were; read up to each chat's newest message; not muted, not pinned.
            with(contact(PK)) {
                assertEquals("robinli" to "a draft", name to draftMessage)
                assertEquals("https://push.example/up", pushUrlApproved)
                assertEquals(8L, lastReadId)
                assertEquals(false to false, muted to pinned)
                // The old mark had no number: it stays until the chat is read.
                assertTrue(hasUnreadMessages)
            }
            assertEquals(9L to false, contact(OTHER).let { it.lastReadId to it.hasUnreadMessages })
            assertEquals(0L, contact(SILENT).lastReadId)
            assertEquals(emptyList(), unread())
            assertEquals(listOf(8L, 9L), runBlocking { room.messageDao().loadLatest().first() }.map { it.id }.sorted())
            // The group keeps mute and read position and is not pinned.
            with(checkNotNull(room.groupDao().get(CHAT_ID))) {
                assertEquals(Triple(true, 4L, false), Triple(muted, lastReadId, pinned))
            }
            room.openHelper.writableDatabase
                .query("SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'messages'").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("index_messages_conversation", it.getString(0))
                }

            // New messages count from there on; reading clears the count and the old mark.
            room.messageDao().save(Message(PK, "hello?", Sender.Received, MessageType.Normal, 0, 10))
            room.messageDao().save(Message(PK, "mine", Sender.Sent, MessageType.Normal, 0, 11))
            assertEquals(listOf(ContactUnread(PK, 1)), unread())
            dao.markRead(PK)
            assertEquals(emptyList(), unread())
            assertFalse(contact(PK).hasUnreadMessages)

            dao.setMuted(SILENT, true)
            dao.setPinned(SILENT, true)
            room.groupDao().setPinned(CHAT_ID, true)
            assertEquals(true to true, contact(SILENT).let { it.muted to it.pinned })
            assertEquals(true, room.groupDao().get(CHAT_ID)?.pinned)
        } finally {
            room.close()
        }
    }

    @Test
    fun `version 10 opens as the latest version with every contact kept and none verified, and verifying works`() {
        createFromExportedSchema(
            10,
            ContentValues().apply { put("public_key", PK) }.withContactDefaults().apply {
                put("draft_message", "a draft")
                put("last_read_id", 8)
                put("muted", 1)
                put("pinned", 1)
            },
        )
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.insertOrThrow("contacts", null, ContentValues().apply { put("public_key", OTHER) }.withContactDefaults())
        }

        val room = openWithMigrations()
        try {
            assertEquals(LATEST, room.openHelper.writableDatabase.version)
            val dao = room.contactDao()
            fun contact(key: String) = checkNotNull(runBlocking { dao.load(key).first() })

            // Kept as it was; nobody had checked a key before.
            with(contact(PK)) {
                assertEquals("robinli" to "a draft", name to draftMessage)
                assertEquals(Triple(8L, true, true), Triple(lastReadId, muted, pinned))
                assertEquals(Verification.None, verified)
                assertNull(verifiedAt)
            }
            assertEquals(Verification.None, contact(OTHER).verified)

            // The new columns take a verification for the one contact, and lose it again.
            dao.setVerified(PK, Verification.Scanned, 1_700_000_000_000)
            assertEquals(Verification.Scanned to 1_700_000_000_000, contact(PK).let { it.verified to it.verifiedAt })
            assertEquals(Verification.None, contact(OTHER).verified)
            dao.setVerified(PK, Verification.None, null)
            assertEquals(Verification.None to null, contact(PK).let { it.verified to it.verifiedAt })
        } finally {
            room.close()
        }
    }

    // What a contact row of versions 5 and later needs besides its key.
    private fun ContentValues.withContactDefaults() = apply {
        put("name", "robinli")
        put("status_message", "")
        put("last_message", 0L)
        put("status", 0)
        put("connection_status", 0)
        put("typing", 0)
        put("avatar_uri", "")
        put("has_unread_messages", 0)
        put("draft_message", "")
    }

    @Test
    fun `the exported schema of the latest version is the one this build creates`() {
        val dir = checkNotNull(System.getProperty("toxi.roomSchemaDir"))
        val exported = JSONObject(File(dir, "${Database::class.java.name}/$LATEST.json").readText())
            .getJSONObject("database")
        val room = Room.databaseBuilder(context, Database::class.java, file.path).allowMainThreadQueries().build()
        try {
            room.openHelper.writableDatabase.query("SELECT identity_hash FROM room_master_table").use {
                it.moveToFirst()
                assertEquals(exported.getString("identityHash"), it.getString(0))
            }
        } finally {
            room.close()
        }
    }
}

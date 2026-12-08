// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.vo

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

// Group chats are toxcore's NGC groups; see docs/modernization/GROUPS_DESIGN.md.
// The enums below are stored by their ordinal: append only, never reorder.

/** Who may join: anyone with the chat ID (the group is announced in the DHT), or only by a friend's invite. */
enum class GroupPrivacy {
    Public,
    Private,
}

/** Which roles may send messages to the whole group. Private messages and the topic do not depend on it. */
enum class GroupVoice {
    All,
    Moderators,
    Founder,
}

/** Roles from the most to the least privileged; see GroupPermissions in the domain module. */
enum class GroupRole {
    Founder,
    Moderator,
    User,
    Observer,
}

/** Whether the profile (toxcore) has the group. */
enum class GroupMembership {
    /** toxcore has the group. */
    Member,

    /** The user left it through Toxi: toxcore deleted it, with its keys. The chat and its messages stay. */
    Left,

    /** The user did not leave it, but the profile toxcore started with does not have it (any more). */
    Missing,
}

/** How far this session got with the group. */
enum class GroupConnection {
    /** toxcore is not trying to reach the group: not a member, disconnected, kicked or the join failed. */
    Disconnected,

    /** toxcore is trying, and nothing has been exchanged with the group since the start. */
    Connecting,

    /**
     * Toxi created the group, synced with it (self join) or saw a peer join since the start. Which peers are
     * there right now is [GroupPeer.online].
     */
    Connected,
}

/** Why the group is [GroupConnection.Disconnected], where toxcore said so. */
enum class GroupDisconnectReason {
    PeerLimit,
    InvalidPassword,

    /** toxcore's "unknown" join failure; it "often occurs when the group is not found in the DHT". */
    JoinFailed,

    /** A moderator or the founder removed us. NGC has no ban: a public group can be joined again. */
    Kicked,
}

/** A group's chat ID: 32 bytes, the group's identity for as long as it exists. Upper-case hex. */
@JvmInline
value class ChatId(private val value: String) {
    fun bytes() = value.chunked(2).map { it.toInt(radix = 16).toByte() }.toByteArray()
    fun string() = value
    fun fingerprint() = value.take(8)

    companion object {
        const val SIZE = 32
        private val HEX = Regex("[0-9A-Fa-f]{${SIZE * 2}}")

        fun fromBytes(chatId: ByteArray) = ChatId(chatId.joinToString(separator = "") { "%02X".format(it) })

        /** A chat ID as people pass it around: 64 hex digits, either case, spaces around it ignored. */
        fun parse(text: String): ChatId? = text.trim().takeIf { HEX.matches(it) }?.let { ChatId(it.uppercase()) }
    }
}

@Entity(tableName = "group_chats")
data class GroupChat(
    @PrimaryKey
    @ColumnInfo(name = "chat_id")
    val chatId: String,

    /** Set by the founder when creating the group; nobody can change it. Empty until a joined group synced. */
    @ColumnInfo(name = "name")
    val name: String = "",

    @ColumnInfo(name = "topic")
    val topic: String = "",

    @ColumnInfo(name = "privacy")
    val privacy: GroupPrivacy = GroupPrivacy.Private,

    @ColumnInfo(name = "voice")
    val voice: GroupVoice = GroupVoice.All,

    /** With the lock only the founder and moderators may set the topic. toxcore's default is locked. */
    @ColumnInfo(name = "topic_locked")
    val topicLocked: Boolean = true,

    @ColumnInfo(name = "peer_limit")
    val peerLimit: Int = 0,

    /** Only whether there is a password; the password itself stays with toxcore. */
    @ColumnInfo(name = "has_password")
    val hasPassword: Boolean = false,

    /** Our key in this group, not our Tox key. It stays the same until we leave the group. */
    @ColumnInfo(name = "self_public_key")
    val selfPublicKey: String = "",

    @ColumnInfo(name = "self_name")
    val selfName: String = "",

    @ColumnInfo(name = "self_role")
    val selfRole: GroupRole = GroupRole.User,

    @ColumnInfo(name = "membership")
    val membership: GroupMembership = GroupMembership.Member,

    /** Only meaningful while Tox runs; set again at every start. */
    @ColumnInfo(name = "connection")
    val connection: GroupConnection = GroupConnection.Disconnected,

    @ColumnInfo(name = "disconnect_reason")
    val disconnectReason: GroupDisconnectReason? = null,

    /** No notifications for this group; only on this device. Since version 8. */
    @ColumnInfo(name = "muted", defaultValue = "0")
    val muted: Boolean = false,

    /**
     * The newest message (its `id` in group_messages) the user has seen in this group; received messages after
     * it are unread. Since version 8.
     */
    @ColumnInfo(name = "last_read_id", defaultValue = "0")
    val lastReadId: Long = 0,

    /** Pinned to the top of the chat list; only on this device. Since version 10. */
    @ColumnInfo(name = "pinned", defaultValue = "0")
    val pinned: Boolean = false,
)

/** Another member of a group (we are not one of our own peers). The row stays when the peer goes. */
@Entity(
    tableName = "group_peers",
    primaryKeys = ["chat_id", "public_key"],
    foreignKeys = [
        ForeignKey(
            entity = GroupChat::class,
            parentColumns = ["chat_id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GroupPeer(
    @ColumnInfo(name = "chat_id")
    val chatId: String,

    /** The peer's key in this group (not their Tox key): who they are until they leave the group. */
    @ColumnInfo(name = "public_key")
    val publicKey: String,

    @ColumnInfo(name = "name")
    val name: String = "",

    @ColumnInfo(name = "role")
    val role: GroupRole = GroupRole.User,

    @ColumnInfo(name = "status")
    val status: UserStatus = UserStatus.None,

    /** toxcore reported the peer in the group in this session and not gone since. */
    @ColumnInfo(name = "online")
    val online: Boolean = false,
)

/**
 * A peer of a group whom the user ignores, on this device only: toxcore drops their messages and private
 * messages once Toxi tells it, which Toxi does again whenever toxcore reports the peer. Nobody else learns of it.
 * The peer is named by their key in the group, which they keep until they leave the group; one who leaves and
 * joins again has a new key and is not ignored. Since version 9.
 */
@Entity(
    tableName = "group_ignored_peers",
    primaryKeys = ["chat_id", "public_key"],
    foreignKeys = [
        ForeignKey(
            entity = GroupChat::class,
            parentColumns = ["chat_id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class GroupIgnoredPeer(
    @ColumnInfo(name = "chat_id")
    val chatId: String,

    @ColumnInfo(name = "public_key")
    val publicKey: String,
)

@Entity(
    tableName = "group_messages",
    foreignKeys = [
        ForeignKey(
            entity = GroupChat::class,
            parentColumns = ["chat_id"],
            childColumns = ["chat_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("chat_id")],
)
data class GroupMessage(
    @ColumnInfo(name = "chat_id")
    val chatId: String,

    @ColumnInfo(name = "sender")
    val sender: Sender,

    /**
     * The author of a received message, or who a private message went to. Null for our own messages to the
     * whole group.
     */
    @ColumnInfo(name = "peer_public_key")
    val peerPublicKey: String?,

    /** The peer's name when the message came or went; peers change names and leave. */
    @ColumnInfo(name = "peer_name")
    val peerName: String,

    @ColumnInfo(name = "is_private")
    val isPrivate: Boolean,

    @ColumnInfo(name = "type")
    val type: MessageType,

    @ColumnInfo(name = "message")
    val message: String,

    /**
     * toxcore's ID of the message: a random number the sender picks and sends along, the same for every
     * receiver, but not unique.
     */
    @ColumnInfo(name = "message_id")
    val messageId: Int,

    /** When it was sent or received on this device; NGC carries no time. */
    @ColumnInfo(name = "timestamp")
    val timestamp: Long,
) {
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    var id: Long = 0
}

/** A friend's invite to a group, kept until the user answers it. Valid only while the friend is in the group. */
@Suppress("ArrayInDataClass")
@Entity(
    tableName = "group_invites",
    indices = [Index(value = ["friend_public_key", "invite_data"], unique = true)],
)
data class GroupInvite(
    @ColumnInfo(name = "friend_public_key")
    val friendPublicKey: String,

    /** What toxcore handed over with the invite, unchanged: toxcore needs it to accept. */
    @ColumnInfo(name = "invite_data")
    val inviteData: ByteArray,

    @ColumnInfo(name = "group_name")
    val groupName: String,

    @ColumnInfo(name = "received_at")
    val receivedAt: Long,
) {
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    var id: Long = 0
}

/** How many received messages of a group come after the last one the user has seen. */
data class GroupUnread(
    @ColumnInfo(name = "chat_id")
    val chatId: String,

    @ColumnInfo(name = "unread")
    val unread: Int,
)

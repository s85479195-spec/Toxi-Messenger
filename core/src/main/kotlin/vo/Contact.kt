// SPDX-FileCopyrightText: 2019-2021 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.vo

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

// These enums are 1:1 mappings of the enums in tox4j.
enum class ConnectionStatus {
    None,
    TCP,
    UDP,
}

enum class UserStatus {
    None,
    Away,
    Busy,
}

/**
 * Whether and how the user checked that a contact's public key is really the key of the person they mean. Tox has
 * no server that could vouch for a key, and a contact is its key: this only records what the user compared. It is
 * kept on this device; the contact is not told. Stored by its ordinal: do not reorder.
 */
enum class Verification {
    /** Not checked. Nothing is known either way. */
    None,

    /** The user compared the keys with the contact (in person or over another channel) and confirmed they match. */
    Compared,

    /** The user scanned the contact's QR code, and the public key in its Tox ID was this contact's key. */
    Scanned,
}

@Entity(tableName = "contacts")
data class Contact(
    @PrimaryKey
    @ColumnInfo(name = "public_key")
    val publicKey: String,

    @ColumnInfo(name = "name")
    var name: String = "",

    @ColumnInfo(name = "status_message")
    var statusMessage: String = "...",

    @ColumnInfo(name = "last_message")
    var lastMessage: Long = 0,

    @ColumnInfo(name = "status")
    var status: UserStatus = UserStatus.None,

    @ColumnInfo(name = "connection_status")
    var connectionStatus: ConnectionStatus = ConnectionStatus.None,

    @ColumnInfo(name = "typing")
    var typing: Boolean = false,

    @ColumnInfo(name = "avatar_uri")
    var avatarUri: String = "",

    /**
     * Unread without a number: until version 9 this flag was all Toxi kept about unread messages. Since
     * version 10 the number comes from [lastReadId]; the flag is no longer set, and cleared when the chat is
     * read. A contact that had it at the migration stays unread until then.
     */
    @ColumnInfo(name = "has_unread_messages")
    var hasUnreadMessages: Boolean = false,

    @ColumnInfo(name = "draft_message")
    var draftMessage: String = "",

    /**
     * The push URL the contact sent to wake their device (TRIfA's packet 181), waiting for the user's
     * answer. Never called. At most one of this and [pushUrlApproved] is set.
     */
    @ColumnInfo(name = "push_url_offered")
    var pushUrlOffered: String? = null,

    /** The push URL the user agreed to: Toxi calls it to wake the contact. Only ever the one that was shown. */
    @ColumnInfo(name = "push_url_approved")
    var pushUrlApproved: String? = null,

    /**
     * The push URL the user declined, or agreed to and then removed. When the contact sends it again (TRIfA
     * does at every connection), it is not offered again. Never called.
     */
    @ColumnInfo(name = "push_url_declined")
    var pushUrlDeclined: String? = null,

    /**
     * The newest message (its `id` in messages) the user has seen in this chat; received messages after it
     * are unread. Ids are never reused, so deleting messages keeps the count right. Since version 10.
     */
    @ColumnInfo(name = "last_read_id", defaultValue = "0")
    var lastReadId: Long = 0,

    /** No notifications for this contact's messages and files; only on this device. Since version 10. */
    @ColumnInfo(name = "muted", defaultValue = "0")
    var muted: Boolean = false,

    /** Pinned to the top of the chat list; only on this device. Since version 10. */
    @ColumnInfo(name = "pinned", defaultValue = "0")
    var pinned: Boolean = false,

    /** Whether and how the user checked this contact's key; only on this device. Since version 11. */
    @ColumnInfo(name = "verified", defaultValue = "0")
    var verified: Verification = Verification.None,

    /** When the user checked the key (milliseconds since 1970); null while [verified] is none. Since version 11. */
    @ColumnInfo(name = "verified_at")
    var verifiedAt: Long? = null,
)

/** How many received messages of a contact came after the one the user saw last. */
data class ContactUnread(
    @ColumnInfo(name = "public_key")
    val publicKey: String,

    @ColumnInfo(name = "unread")
    val unread: Int,
)

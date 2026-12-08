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
)

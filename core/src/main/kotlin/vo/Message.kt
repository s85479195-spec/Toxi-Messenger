// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.vo

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class Sender {
    Sent,
    Received,
}

enum class MessageType {
    Normal,
    Action,
    FileTransfer,
}

/**
 * The correlation id of the user's text that went out with a contact request. toxcore numbers the messages
 * it takes from 1 on, and Tox confirms no request, so such a message never has a receipt.
 */
const val CONTACT_REQUEST_CORRELATION = 0

// The index serves the chat (its messages), and the chat list (the last message and the unread count per
// contact). Since version 10.
@Entity(tableName = "messages", indices = [Index("conversation")])
data class Message(
    @ColumnInfo(name = "conversation")
    val publicKey: String,

    @ColumnInfo(name = "message")
    val message: String,

    @ColumnInfo(name = "sender")
    val sender: Sender,

    @ColumnInfo(name = "type")
    val type: MessageType,

    @ColumnInfo(name = "correlation_id")
    var correlationId: Int,

    @ColumnInfo(name = "timestamp")
    var timestamp: Long = 0,
) {
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    var id: Long = 0
}

/** The id and the text of a message, without the rest: what a search in the chat reads. */
data class MessageText(
    @ColumnInfo(name = "id")
    val id: Long,

    @ColumnInfo(name = "message")
    val message: String,
)

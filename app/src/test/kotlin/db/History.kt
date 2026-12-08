// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import im.toxi.core.db.Database
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender

/** Five minutes between the messages of a generated history. */
const val HISTORY_STEP_MS = 5 * 60_000L

/**
 * Writes a history of [count] delivered text messages into [conversation] in one statement, oldest first:
 * "Message 1" to "Message [count]", [HISTORY_STEP_MS] apart, the last at [newest], every third one the
 * user's. Before anything observes the table: the statement goes past Room's invalidation.
 */
internal fun Database.fillHistory(conversation: String, count: Int, newest: Long) {
    openHelper.writableDatabase.execSQL(
        "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < ?) " +
            "INSERT INTO messages (conversation, message, sender, type, correlation_id, timestamp) " +
            "SELECT ?, 'Message ' || i, CASE WHEN i % 3 = 0 THEN ? ELSE ? END, ?, 1, ? - (? - i) * ? FROM n",
        arrayOf<Any>(
            count,
            conversation,
            Sender.Sent.ordinal,
            Sender.Received.ordinal,
            MessageType.Normal.ordinal,
            newest,
            count,
            HISTORY_STEP_MS,
        ),
    )
}

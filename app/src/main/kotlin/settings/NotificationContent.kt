// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.settings

/**
 * How much Toxi puts into the notifications of messages, group messages, friend requests and calls. What is
 * left out is not in the notification at all, so neither the lock screen nor an app or watch that reads
 * notifications can show it. In the order of showing less.
 */
enum class NotificationContent(val key: String) {
    /** Who wrote and what, as Toxi always did. */
    NameAndMessage("name_and_message"),

    /** The name of the contact or group and how many messages came; not what they say. */
    NameOnly("name_only"),

    /** Only that something came, and how many messages. */
    Nothing("nothing"),
    ;

    /** Whether this shows less than [other]. */
    fun showsLessThan(other: NotificationContent): Boolean = ordinal > other.ordinal

    companion object {
        /** The level stored under [key]; what is not one of them is taken as the default. */
        fun fromKey(key: String?): NotificationContent = entries.firstOrNull { it.key == key } ?: NameAndMessage
    }
}

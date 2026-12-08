// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import androidx.compose.runtime.Immutable
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.SendBlock
import im.toxi.app.ui.group.sendBlockOf
import im.toxi.core.vo.Contact
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupMembership

/** A chat a message can be forwarded to, by the name the chat list gives it. */
@Immutable
sealed interface ForwardTarget {
    val key: String
    val name: String

    /** A contact; while [presence] is offline a text waits on this device, and a file cannot go. */
    data class Friend(override val key: String, override val name: String, val presence: Presence) : ForwardTarget

    /** A group; [block] says why nothing can be sent to it now: NGC keeps nothing for later. */
    data class Group(override val key: String, override val name: String, val block: SendBlock?) : ForwardTarget
}

/** Why a message cannot go to a chat now. */
sealed interface ForwardRefusal {
    data object FileToOffline : ForwardRefusal

    data object FileToGroup : ForwardRefusal

    data class Group(val block: SendBlock) : ForwardRefusal
}

/**
 * Why [this] cannot take a message now, null if it can. Files go only to contacts who are online: Tox
 * transfers a file while both are there, and groups (NGC) have no file transfer.
 */
fun ForwardTarget.refusal(file: Boolean): ForwardRefusal? = when (this) {
    is ForwardTarget.Friend -> if (file && presence == Presence.Offline) ForwardRefusal.FileToOffline else null
    is ForwardTarget.Group -> when {
        file -> ForwardRefusal.FileToGroup
        block != null -> ForwardRefusal.Group(block)
        else -> null
    }
}

/**
 * The chats a message of the chat with [current] can be forwarded to: the other contacts, then the groups
 * the user is in, each by name. Groups the user left are not among them.
 */
fun forwardTargets(
    contacts: List<Contact>,
    groups: List<GroupChat>,
    current: String,
    contactName: (Contact) -> String,
    groupName: (GroupChat) -> String,
): List<ForwardTarget> {
    val friends = contacts
        .filter { it.publicKey != current }
        .map { ForwardTarget.Friend(it.publicKey, contactName(it), presenceOf(it)) }
        .sortedBy { it.name.lowercase() }
    val joined = groups
        .filter { it.membership == GroupMembership.Member }
        .map { ForwardTarget.Group(it.chatId, groupName(it), sendBlockOf(it, null)) }
        .sortedBy { it.name.lowercase() }
    return friends + joined
}

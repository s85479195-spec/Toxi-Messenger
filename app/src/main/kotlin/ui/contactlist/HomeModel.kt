// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Immutable
import im.toxi.app.ui.contactListSorter
import im.toxi.app.ui.design.Presence
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.User
import im.toxi.core.vo.UserStatus
import java.util.Calendar

/** The user's own line in the top bar and the drawer. */
@Immutable
data class HomeSelf(
    val publicKey: String,
    val name: String,
    val statusMessage: String,
    /** The status the user chose; shown only while [connected]. */
    val status: Presence,
    /** False while Tox has no connection to the network. */
    val connected: Boolean,
)

/** The second line of a chat row. */
sealed interface ChatLine {
    data object None : ChatLine
    data object Typing : ChatLine
    data class Draft(val text: String) : ChatLine
    data class Status(val text: String) : ChatLine
}

/** One contact as the chat list shows it. */
@Immutable
data class ChatRow(
    val publicKey: String,
    val name: String,
    /** "AAAA BBBB", set only where it tells contacts apart: no name, or a name that another contact has too. */
    val fingerprint: String?,
    val presence: Presence,
    val avatarUri: String,
    val line: ChatLine,
    /** Time of the last message in ms, 0 when there never was one. */
    val lastActivity: Long,
    val unread: Boolean,
)

@Immutable
data class RequestRow(val publicKey: String, val message: String)

/** What the home screen shows. Nothing is drawn before [loaded], so that the empty state does not flash. */
@Immutable
data class HomeState(
    val loaded: Boolean = false,
    val self: HomeSelf? = null,
    val requests: List<RequestRow> = emptyList(),
    val chats: List<ChatRow> = emptyList(),
    /** Text another app shared with Toxi and that waits for a contact to be picked. */
    val share: String? = null,
    /** Set while "Tox only through a VPN" keeps Tox off the network. */
    val vpnPause: VpnPause? = null,
)

/** [canConnect]: OpenVPN for Android is installed and a profile is chosen, so Toxi can ask it to connect. */
@Immutable
data class VpnPause(val canConnect: Boolean)

fun presenceOf(status: UserStatus, connection: ConnectionStatus): Presence = when {
    connection == ConnectionStatus.None -> Presence.Offline
    status == UserStatus.Away -> Presence.Away
    status == UserStatus.Busy -> Presence.Busy
    else -> Presence.Available
}

fun presenceOf(status: UserStatus): Presence = presenceOf(status, ConnectionStatus.UDP)

/** The first eight characters of a public key as "AAAA BBBB". */
fun fingerprintOf(publicKey: String): String = publicKey.take(8).chunked(4).joinToString(" ")

fun User.toHomeSelf() = HomeSelf(
    publicKey = publicKey,
    name = name,
    statusMessage = statusMessage,
    status = presenceOf(status),
    connected = connectionStatus != ConnectionStatus.None,
)

fun FriendRequest.toRow() = RequestRow(publicKey, message)

// What a contact's status message is before Tox has told us the real one.
private const val STATUS_MESSAGE_PLACEHOLDER = "..."

/**
 * The contacts in the order of the list: chats by their last message,
 * newest first, then the contacts never written with, online ones first.
 */
fun chatRows(contacts: List<Contact>, defaultName: String): List<ChatRow> {
    val nameCount = contacts.groupingBy { it.name.trim().lowercase() }.eachCount()
    return contacts.sortedByDescending(::contactListSorter).map { contact ->
        val ambiguous = contact.name.isBlank() || nameCount.getValue(contact.name.trim().lowercase()) > 1
        ChatRow(
            publicKey = contact.publicKey,
            name = contact.name.ifEmpty { defaultName },
            fingerprint = if (ambiguous) fingerprintOf(contact.publicKey) else null,
            presence = presenceOf(contact.status, contact.connectionStatus),
            avatarUri = contact.avatarUri,
            line = when {
                contact.typing -> ChatLine.Typing
                contact.draftMessage.isNotEmpty() -> ChatLine.Draft(contact.draftMessage)
                contact.statusMessage.isBlank() || contact.statusMessage == STATUS_MESSAGE_PLACEHOLDER -> ChatLine.None
                else -> ChatLine.Status(contact.statusMessage)
            },
            lastActivity = contact.lastMessage,
            unread = contact.hasUnreadMessages,
        )
    }
}

/**
 * When a chat was last active, as short as the distance allows: the time
 * for today, day and month within this year, else the full numeric date.
 */
fun formatLastActivity(context: Context, time: Long, now: Long = System.currentTimeMillis()): String {
    val then = Calendar.getInstance().apply { timeInMillis = time }
    val today = Calendar.getInstance().apply { timeInMillis = now }
    val sameYear = then[Calendar.YEAR] == today[Calendar.YEAR]
    val flags = when {
        sameYear && then[Calendar.DAY_OF_YEAR] == today[Calendar.DAY_OF_YEAR] -> DateUtils.FORMAT_SHOW_TIME
        sameYear -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR
        else -> DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_SHOW_YEAR
    }
    return DateUtils.formatDateTime(context, time, flags)
}

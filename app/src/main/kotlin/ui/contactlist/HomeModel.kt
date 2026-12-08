// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.content.Context
import android.text.format.DateUtils
import androidx.compose.runtime.Immutable
import im.toxi.app.ui.contactListSorter
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.group.GroupInviteRow
import im.toxi.app.ui.group.GroupRow
import im.toxi.app.ui.group.GroupStatus
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.ContactUnread
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.User
import im.toxi.core.vo.UserStatus
import java.text.Normalizer
import java.util.Calendar
import java.util.Locale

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

/** What the last message of a chat is, for its preview. Toxi keeps no record of calls, so there is none for them. */
enum class PreviewKind { Text, Action, File }

/** The second line of a chat row. */
sealed interface ChatLine {
    data object None : ChatLine
    data object Typing : ChatLine
    data class Draft(val text: String) : ChatLine

    /** The last message: [own] for one the user sent; for a file, [text] is its name. */
    data class Message(val own: Boolean, val kind: PreviewKind, val text: String) : ChatLine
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
    /** Received messages after the last one the user saw. */
    val unread: Int = 0,
    /** Unread from before database version 10, which kept no number: shown as a dot, without one. */
    val unreadUncounted: Boolean = false,
    /** No notifications; only on this device. */
    val muted: Boolean = false,
    /** At the top of the list; only on this device. */
    val pinned: Boolean = false,
    /** The contact's status message, searched even while the line shows something else. */
    val statusMessage: String = "",
) {
    val hasUnread: Boolean get() = unread > 0 || unreadUncounted
}

@Immutable
data class RequestRow(val publicKey: String, val message: String)

/** What the home screen shows. Nothing is drawn before [loaded], so that the empty state does not flash. */
@Immutable
data class HomeState(
    val loaded: Boolean = false,
    val self: HomeSelf? = null,
    val requests: List<RequestRow> = emptyList(),
    /** The contacts, in the order of [chatRows]. */
    val chats: List<ChatRow> = emptyList(),
    /** The group chats (NGC), in any order: they are sorted in among the contacts. */
    val groups: List<GroupRow> = emptyList(),
    val groupInvites: List<GroupInviteRow> = emptyList(),
    /** Text another app shared with Toxi and that waits for a contact to be picked. */
    val share: String? = null,
    /** Set while "Tox only through a VPN" keeps Tox off the network. */
    val vpnPause: VpnPause? = null,
    /** Only this device can open the profile, and the user has not exported it or put this note away. */
    val exportReminder: Boolean = false,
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
 * [latest] holds the newest message of each chat, [unread] the counts of
 * the contacts with unread messages.
 *
 * The second line says, in this order, that the contact is typing, the
 * draft, the last message, or the contact's status message.
 */
fun chatRows(
    contacts: List<Contact>,
    defaultName: String,
    latest: List<Message> = emptyList(),
    unread: List<ContactUnread> = emptyList(),
): List<ChatRow> {
    val nameCount = contacts.groupingBy { it.name.trim().lowercase() }.eachCount()
    val last = latest.associateBy { it.publicKey }
    val counts = unread.associate { it.publicKey to it.unread }
    return contacts.sortedByDescending(::contactListSorter).map { contact ->
        val ambiguous = contact.name.isBlank() || nameCount.getValue(contact.name.trim().lowercase()) > 1
        val status = contact.statusMessage.takeUnless { it.isBlank() || it == STATUS_MESSAGE_PLACEHOLDER }
        val message = last[contact.publicKey]
        ChatRow(
            publicKey = contact.publicKey,
            name = contact.name.ifEmpty { defaultName },
            fingerprint = if (ambiguous) fingerprintOf(contact.publicKey) else null,
            presence = presenceOf(contact.status, contact.connectionStatus),
            avatarUri = contact.avatarUri,
            line = when {
                contact.typing -> ChatLine.Typing
                contact.draftMessage.isNotEmpty() -> ChatLine.Draft(contact.draftMessage)
                message != null -> message.toLine()
                status != null -> ChatLine.Status(status)
                else -> ChatLine.None
            },
            lastActivity = contact.lastMessage,
            unread = counts[contact.publicKey] ?: 0,
            unreadUncounted = contact.hasUnreadMessages,
            muted = contact.muted,
            pinned = contact.pinned,
            statusMessage = status.orEmpty(),
        )
    }
}

private fun Message.toLine() = ChatLine.Message(
    own = sender == Sender.Sent,
    kind = when (type) {
        MessageType.Normal -> PreviewKind.Text
        MessageType.Action -> PreviewKind.Action
        // The message of a file transfer holds the file's name.
        MessageType.FileTransfer -> PreviewKind.File
    },
    // One line of it: the list cuts it at the end of the row anyway.
    text = message.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty(),
)

/** One line of the chat list: a contact or a group. */
sealed interface HomeEntry {
    val key: String
    val pinned: Boolean
    val hasUnread: Boolean

    data class Contact(val row: ChatRow) : HomeEntry {
        override val key get() = "c:${row.publicKey}"
        override val pinned get() = row.pinned
        override val hasUnread get() = row.hasUnread
    }

    data class Group(val row: GroupRow) : HomeEntry {
        override val key get() = "g:${row.chatId}"
        override val pinned get() = row.pinned
        override val hasUnread get() = row.unread > 0
    }
}

/**
 * Contacts and groups in one list: the pinned ones on top, then the others, each part by the last message, newest
 * first. Without a message a contact keeps its place by presence ([contactListSorter]: online before offline), and
 * a group stands with the contacts online if it is connected, else with those offline. Where the order is the same,
 * contacts come first.
 */
fun homeEntries(chats: List<ChatRow>, groups: List<GroupRow>): List<HomeEntry> {
    fun ChatRow.order(): Long = when {
        lastActivity != 0L -> lastActivity
        presence == Presence.Offline -> OFFLINE_ORDER
        presence == Presence.Away -> -1L
        presence == Presence.Busy -> -2L
        else -> 0L
    }

    fun GroupRow.order(): Long = when {
        lastActivity != 0L -> lastActivity
        status == GroupStatus.Connected -> 0L
        else -> OFFLINE_ORDER
    }

    val entries = chats.map { HomeEntry.Contact(it) to it.order() } + groups.map { HomeEntry.Group(it) to it.order() }
    // Stable: equal entries keep the order above, contacts before groups.
    val order = compareByDescending<Pair<HomeEntry, Long>> { it.first.pinned }.thenByDescending { it.second }
    return entries.sortedWith(order).map { it.first }
}

/** Which chats the list shows. */
enum class HomeFilter { All, Unread, Contacts, Groups }

/**
 * The [entries] that [filter] lets through and that match [query]: a contact by its name, its status message or
 * the start of its public key (what the fingerprint shows), a group by its name. Case and accents do not count.
 * Message texts are not searched.
 */
fun filterEntries(entries: List<HomeEntry>, filter: HomeFilter, query: String): List<HomeEntry> {
    val wanted = searchKey(query.trim())
    val keyPrefix = query.filterNot { it.isWhitespace() }.takeIf { it.length >= KEY_SEARCH_MIN && it.all(::isHex) }
    return entries.filter { entry ->
        val kept = when (filter) {
            HomeFilter.All -> true
            HomeFilter.Unread -> entry.hasUnread
            HomeFilter.Contacts -> entry is HomeEntry.Contact
            HomeFilter.Groups -> entry is HomeEntry.Group
        }
        kept && (wanted.isEmpty() || entry.matches(wanted, keyPrefix))
    }
}

private fun HomeEntry.matches(wanted: String, keyPrefix: String?): Boolean = when (this) {
    is HomeEntry.Contact ->
        wanted in searchKey(row.name) ||
            wanted in searchKey(row.statusMessage) ||
            (keyPrefix != null && row.publicKey.startsWith(keyPrefix, ignoreCase = true))

    is HomeEntry.Group -> wanted in searchKey(row.name)
}

// "AAAA": fewer characters of a key would match names by chance too often.
private const val KEY_SEARCH_MIN = 4

private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'

private val CombiningMarks = Regex("\\p{Mn}+")

/** [text] as the search compares it: lower case, without accents ("Zoë" as "zoe"). */
fun searchKey(text: String): String =
    CombiningMarks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

// Where contactListSorter puts a contact that is offline and was never written with.
private const val OFFLINE_ORDER = -1000L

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

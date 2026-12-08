// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.runtime.Immutable
import im.tox.tox4j.core.ToxCoreConstants
import im.toxi.app.ui.chat.epochDay
import im.toxi.app.ui.design.BubblePosition
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupInvite
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupUnread
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.GroupCapabilities
import im.toxi.domain.feature.GroupPeerCapabilities
import im.toxi.domain.feature.GroupPermissions
import java.util.TimeZone

// What the group screens show, made from the rows of the database. See docs/modernization/GROUPS_DESIGN.md.

/** Messages of one author that follow each other faster than this share one time line. */
private const val JOIN_MILLIS = 60_000L

/** toxcore's limits for groups, in bytes of UTF-8 (tox.h). */
object GroupLimits {
    const val NAME = ToxCoreConstants.GROUP_MAX_GROUP_NAME_LENGTH
    const val SELF_NAME = ToxCoreConstants.MAX_NAME_LENGTH
    const val PASSWORD = ToxCoreConstants.GROUP_MAX_PASSWORD_SIZE
    const val PART_MESSAGE = ToxCoreConstants.GROUP_MAX_PART_LENGTH
    const val TOPIC = ToxCoreConstants.GROUP_MAX_TOPIC_LENGTH
}

/** Where Toxi stands with a group, as toxcore reported it, in the terms the screens use. */
enum class GroupStatus {
    /** Toxi made the group, synced with it, or saw a peer join since the start. */
    Connected,

    /** toxcore is trying; nothing has been exchanged with the group since the start. */
    Connecting,

    /** toxcore is not trying, for no reason it named. */
    Disconnected,
    WrongPassword,
    Full,

    /** toxcore's "unknown" join failure; it often means the group was not found in the DHT. */
    NotFound,
    Kicked,

    /** The user left the group; the chat stays on this device. */
    Left,

    /** The profile toxcore started with does not have the group (any more). */
    Missing,
}

fun statusOf(group: GroupChat): GroupStatus = when (group.membership) {
    GroupMembership.Left -> GroupStatus.Left
    GroupMembership.Missing -> GroupStatus.Missing
    GroupMembership.Member -> when (group.connection) {
        GroupConnection.Connected -> GroupStatus.Connected
        GroupConnection.Connecting -> GroupStatus.Connecting
        GroupConnection.Disconnected -> when (group.disconnectReason) {
            null -> GroupStatus.Disconnected
            GroupDisconnectReason.PeerLimit -> GroupStatus.Full
            GroupDisconnectReason.InvalidPassword -> GroupStatus.WrongPassword
            GroupDisconnectReason.JoinFailed -> GroupStatus.NotFound
            GroupDisconnectReason.Kicked -> GroupStatus.Kicked
        }
    }
}

/**
 * The name to show: a group that has not synced yet has none (toxcore learns it from the group), so it is
 * named by the start of its chat ID until then.
 */
fun displayNameOf(group: GroupChat, unnamed: (fingerprint: String) -> String): String =
    group.name.ifBlank { unnamed(ChatId(group.chatId).fingerprint()) }

/**
 * Why a message cannot be sent now, or null if it can. NGC delivers only to members who are connected when it
 * is sent, and Toxi keeps nothing for later; while connecting toxcore would even report success with nobody to
 * receive it. So anything but [GroupStatus.Connected] blocks sending. The role checks are toxcore's own
 * ([GroupPermissions]).
 */
enum class SendBlock {
    Left,
    Missing,
    NotConnected,
    Connecting,
    Observer,

    /** The voice state lets only moderators and the founder write to the whole group. */
    ModeratorsOnly,

    /** The voice state lets only the founder write to the whole group. */
    FounderOnly,

    /** The peer a private message is for is not in the group right now. */
    PeerNotHere,
}

fun sendBlockOf(group: GroupChat, privateTo: GroupPeer?): SendBlock? = when (statusOf(group)) {
    GroupStatus.Left -> SendBlock.Left
    GroupStatus.Missing -> SendBlock.Missing
    GroupStatus.Connecting -> SendBlock.Connecting
    GroupStatus.Connected -> when {
        privateTo != null && !GroupPermissions.canSendPrivateMessage(group.selfRole) -> SendBlock.Observer
        privateTo != null && !privateTo.online -> SendBlock.PeerNotHere
        privateTo != null -> null
        GroupPermissions.canSendMessage(group.selfRole, group.voice) -> null
        group.selfRole == GroupRole.Observer -> SendBlock.Observer
        group.voice == GroupVoice.Founder -> SendBlock.FounderOnly
        else -> SendBlock.ModeratorsOnly
    }
    else -> SendBlock.NotConnected
}

// Home

/** The second line of a group in the chat list. */
sealed interface GroupLine {
    data object None : GroupLine
    data class Topic(val text: String) : GroupLine

    /** [author] is null for the user's own messages. */
    data class Message(val author: String?, val text: String, val private: Boolean, val action: Boolean) : GroupLine
}

/** One group as the chat list shows it. */
@Immutable
data class GroupRow(
    val chatId: String,
    val name: String,
    val status: GroupStatus,
    val line: GroupLine,
    val unread: Int,
    val muted: Boolean,
    /** Time of the last message in ms, 0 when there is none. */
    val lastActivity: Long,
    /** At the top of the list; only on this device. */
    val pinned: Boolean = false,
)

fun groupRows(
    groups: List<GroupChat>,
    latest: List<GroupMessage>,
    unread: List<GroupUnread>,
    unnamed: (fingerprint: String) -> String,
): List<GroupRow> {
    val last = latest.associateBy { it.chatId }
    val counts = unread.associate { it.chatId to it.unread }
    return groups.map { group ->
        val message = last[group.chatId]
        GroupRow(
            chatId = group.chatId,
            name = displayNameOf(group, unnamed),
            status = statusOf(group),
            line = when {
                message != null -> GroupLine.Message(
                    author = if (message.sender == Sender.Received) message.peerName else null,
                    text = message.message,
                    private = message.isPrivate,
                    action = message.type == MessageType.Action,
                )
                group.topic.isNotBlank() -> GroupLine.Topic(group.topic)
                else -> GroupLine.None
            },
            unread = counts[group.chatId] ?: 0,
            muted = group.muted,
            lastActivity = message?.timestamp ?: 0L,
            pinned = group.pinned,
        )
    }
}

/** A friend's invite to a group, waiting for an answer. */
@Immutable
data class GroupInviteRow(
    val id: Long,
    val groupName: String,
    /** The friend's name, or the start of their key if they have none. */
    val friend: String,
)

fun inviteRows(invites: List<GroupInvite>, friendName: (publicKey: String) -> String): List<GroupInviteRow> =
    invites.map { GroupInviteRow(it.id, it.groupName, friendName(it.friendPublicKey)) }

// Group chat

@Immutable
sealed interface GroupItem {
    val key: Long
}

/** The line above the first message of a day; [time] is a moment of that day. */
@Immutable
data class GroupDayItem(override val key: Long, val time: Long) : GroupItem

@Immutable
data class GroupTextItem(
    override val key: Long,
    val text: String,
    val outgoing: Boolean,
    val action: Boolean,
    /** Sent to or received from one peer only. */
    val private: Boolean,
    /** The author of a received message, or who a private message went to; empty for our messages to all. */
    val peerName: String,
    /** The peer's group key, null for our messages to all. */
    val peerKey: String?,
    val timestamp: Long,
    /** The author's name above a received message, at the start of a run of messages by them. */
    val showAuthor: Boolean,
    val showMeta: Boolean,
    val position: BubblePosition,
    /** Where a received message says "@" and our name in the group; found on this device only. */
    val mentions: List<IntRange>,
) : GroupItem

/**
 * Where [text] names [selfName] with an "@" in front, ignoring case: the ranges cover the "@" and the name,
 * and the name must not go on with a letter or digit ("@Ann" does not mention "@Anna"). Nothing for an empty
 * name. Found here only: nobody else learns of it.
 */
fun mentionRanges(text: String, selfName: String): List<IntRange> {
    val name = selfName.trim()
    if (name.isEmpty()) return emptyList()
    val needle = "@$name"
    val found = ArrayList<IntRange>()
    var from = 0
    while (true) {
        val start = text.indexOf(needle, from, ignoreCase = true)
        if (start < 0) return found
        val end = start + needle.length
        val next = text.getOrNull(end)
        if (next == null || !next.isLetterOrDigit()) found += start until end
        from = end
    }
}

/**
 * The rows of a group chat, oldest first, in the order the database returns them. A [GroupDayItem] precedes
 * the first message of each day. Messages of the same author, to the same audience (the group, or privately
 * the same peer), less than a minute apart, share the name above and the time below, and their bubbles join.
 */
fun buildGroupItems(
    messages: List<GroupMessage>,
    selfName: String,
    zone: TimeZone = TimeZone.getDefault(),
): List<GroupItem> {
    val items = ArrayList<GroupItem>(messages.size + 8)
    var lastDay = Long.MIN_VALUE
    var joinedAbove = false
    for (i in messages.indices) {
        val message = messages[i]
        val previous = messages.getOrNull(i - 1)
        val next = messages.getOrNull(i + 1)
        val day = epochDay(message.timestamp, zone)
        val newDay = day != lastDay
        if (newDay) {
            items += GroupDayItem(-message.id, message.timestamp)
            lastDay = day
            joinedAbove = false
        }
        val outgoing = message.sender == Sender.Sent
        val action = message.type == MessageType.Action
        val closeToNext = next != null && sameRun(message, next) &&
            next.timestamp - message.timestamp < JOIN_MILLIS &&
            epochDay(next.timestamp, zone) == day
        val joinsBelow = closeToNext && !action && next.type == MessageType.Normal
        val firstOfRun = newDay || previous == null || !sameRun(previous, message) ||
            message.timestamp - previous.timestamp >= JOIN_MILLIS
        items += GroupTextItem(
            key = message.id,
            text = message.message,
            outgoing = outgoing,
            action = action,
            private = message.isPrivate,
            peerName = message.peerName,
            peerKey = message.peerPublicKey,
            timestamp = message.timestamp,
            showAuthor = !outgoing && firstOfRun,
            showMeta = !closeToNext,
            position = when {
                joinedAbove && joinsBelow -> BubblePosition.Middle
                joinedAbove -> BubblePosition.Last
                joinsBelow -> BubblePosition.First
                else -> BubblePosition.Single
            },
            mentions = if (outgoing) emptyList() else mentionRanges(message.message, selfName),
        )
        joinedAbove = joinsBelow
    }
    return items
}

private fun sameRun(a: GroupMessage, b: GroupMessage) =
    a.sender == b.sender && a.peerPublicKey == b.peerPublicKey && a.isPrivate == b.isPrivate

// Members

@Immutable
data class MemberRow(
    /** The peer's key in this group; for the user's own row, their own group key. */
    val publicKey: String,
    val name: String,
    val role: GroupRole,
    val online: Boolean,
    val self: Boolean = false,
    /** The user ignores the member, on this device only. */
    val ignored: Boolean = false,
    // What the user may do with the member now (GroupPeerCapabilities); nothing on the user's own row.
    val canWritePrivately: Boolean = false,
    val canKick: Boolean = false,
    /** The roles the user may give the member; never founder, never the one they have. */
    val roles: Set<GroupRole> = emptySet(),
    val canIgnore: Boolean = false,
) {
    val hasActions: Boolean get() = canWritePrivately || canKick || roles.isNotEmpty() || canIgnore
}

/**
 * The user first, then the peers who are there before those who are not, each by role (founder first) and
 * name, with what the user's role allows to do with each ([GroupPeerCapabilities]) and whether the user ignores
 * them ([ignored], group keys). toxcore lists no peers: Toxi knows the ones it saw join, and after a start none
 * is there until toxcore reports them again.
 */
fun memberRows(
    group: GroupChat,
    peers: List<GroupPeer>,
    unnamed: String,
    ignored: Set<String> = emptySet(),
): List<MemberRow> {
    val self = MemberRow(group.selfPublicKey, group.selfName, group.selfRole, online = true, self = true)
    val others = peers
        .filter { it.publicKey != group.selfPublicKey }
        .sortedWith(compareBy<GroupPeer>({ !it.online }, { it.role.ordinal }, { it.name.lowercase() }))
        .map { peer ->
            val can = GroupPeerCapabilities.of(group, peer)
            MemberRow(
                publicKey = peer.publicKey,
                name = peer.name.ifBlank { unnamed },
                role = peer.role,
                online = peer.online,
                ignored = peer.publicKey in ignored,
                canWritePrivately = can.sendPrivateMessage,
                canKick = can.kick,
                roles = can.roles,
                canIgnore = can.ignore,
            )
        }
    return listOf(self) + others
}

// Info

/**
 * The info screen of [group]: what it shows to everyone, and the controls the user's role allows now
 * ([GroupCapabilities], [GroupPeerCapabilities]). [ignored] are the group keys of the members the user ignores.
 */
@Suppress("LongParameterList")
fun groupInfoState(
    group: GroupChat,
    peers: List<GroupPeer>,
    ignored: Set<String>,
    friends: List<InviteFriendRow>,
    unnamedGroup: (fingerprint: String) -> String,
    unnamedMember: String,
): GroupInfoState {
    val status = statusOf(group)
    val member = group.membership == GroupMembership.Member
    val can = GroupCapabilities.of(group)
    return GroupInfoState(
        chatId = group.chatId,
        name = displayNameOf(group, unnamedGroup),
        topic = group.topic,
        status = status,
        privacy = group.privacy,
        hasPassword = group.hasPassword,
        voice = group.voice,
        topicLocked = group.topicLocked,
        peerLimit = group.peerLimit,
        selfName = group.selfName,
        selfRole = group.selfRole,
        member = member,
        muted = group.muted,
        members = memberRows(group, peers, unnamedMember, ignored),
        canInvite = can.invite,
        canSetTopic = can.setTopic,
        canChangeSettings = can.changeSettings,
        // The founder's controls need a connection (tox.c refuses them while disconnected); the screen says so.
        settingsNeedConnection = member && !can.changeSettings &&
            GroupPermissions.canChangeGroupSettings(group.selfRole),
        canDisconnect = can.disconnect,
        // Only where toxcore named no reason: after a refused password, a full group, a group that was not found or
        // a removal the chat's banner says what can be done, which depends on the privacy state.
        canReconnect = can.reconnect && status == GroupStatus.Disconnected && group.selfName.isNotBlank(),
        friends = friends,
    )
}

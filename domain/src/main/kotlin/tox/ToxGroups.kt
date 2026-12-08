// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.enums.ToxGroupExitType
import im.tox.tox4j.core.enums.ToxGroupJoinFail
import im.tox.tox4j.core.enums.ToxGroupModEvent
import im.tox.tox4j.core.enums.ToxGroupPrivacyState
import im.tox.tox4j.core.enums.ToxGroupRole
import im.tox.tox4j.core.enums.ToxGroupVoiceState
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus

/** A group as the running toxcore instance has it. */
data class GroupState(
    /** Valid for this instance only: toxcore numbers its groups anew when it loads them. */
    val number: Int,
    val chatId: ChatId,
    /** Empty until a joined group has synced; until then the shared state below is toxcore's default. */
    val name: String,
    val topic: String,
    val privacy: GroupPrivacy,
    val voice: GroupVoice,
    val topicLocked: Boolean,
    val peerLimit: Int,
    val hasPassword: Boolean,
    val selfPublicKey: PublicKey,
    val selfName: String,
    val selfRole: GroupRole,
    /** tox_group_is_connected: toxcore is connected to the group or trying to be. */
    val connecting: Boolean,
)

/** A peer in a group as the running toxcore instance has it. */
data class GroupPeerState(
    /** Valid for this instance only, and given to the next peer once this one is gone. */
    val peerId: Int,
    /** The peer's key in this group, not their Tox key. */
    val publicKey: PublicKey,
    val name: String,
    val role: GroupRole,
    val status: UserStatus,
)

/** Why a peer is no longer in the group, as toxcore reports it. */
enum class GroupExitType {
    Quit,
    Timeout,
    Disconnected,

    /** Our connection to every peer of the group ended: we were kicked, rejoined or disconnected. */
    SelfDisconnected,
    Kicked,
    SyncError,
}

/** A moderation event; toxcore also reports these when it adjusts the roles while syncing. */
enum class GroupModeration {
    Kick,
    Observer,
    User,
    Moderator,
}

/**
 * The group calls of Tox that the group manager needs. Groups are named by their chat ID, because toxcore's
 * group numbers belong to one instance; events name them by number, which [groupChatId] and [groupState]
 * resolve while that instance runs. Failures of toxcore are thrown as its exceptions
 * (`im.tox.tox4j.exceptions.ToxException`); a chat ID that toxcore does not have counts as GROUP_NOT_FOUND.
 */
interface ToxGroups {
    fun groupChatId(groupNumber: Int): ChatId?
    fun groupState(groupNumber: Int): GroupState?
    fun groupPeer(groupNumber: Int, peerId: Int): GroupPeerState?

    /**
     * A new group with us as its founder; with a [password] (not empty) only if toxcore took it too, else
     * the group is not made.
     */
    fun createGroup(privacy: GroupPrivacy, name: String, selfName: String, password: String?): GroupState

    /** Joins the group with [chatId], or reconnects to it if toxcore has it already (tox.h). */
    fun joinGroup(chatId: ChatId, selfName: String, password: String?): GroupState

    fun acceptGroupInvite(friend: PublicKey, inviteData: ByteArray, selfName: String, password: String?): GroupState
    fun inviteToGroup(chatId: ChatId, friend: PublicKey)

    /** Leaves for good: toxcore deletes the group with our keys and role. */
    fun leaveGroup(chatId: ChatId, partMessage: String)

    /** Returns toxcore's ID of the message. */
    fun sendGroupMessage(chatId: ChatId, type: MessageType, message: String): Int

    /** Only to the peer that has [peerId] and [peerKey] right now; returns toxcore's ID of the message. */
    fun sendGroupPrivateMessage(
        chatId: ChatId,
        peerId: Int,
        peerKey: PublicKey,
        type: MessageType,
        message: String,
    ): Int

    fun setGroupTopic(chatId: ChatId, topic: String)
    fun setGroupSelfName(chatId: ChatId, name: String)

    /** Writes the profile, with the groups toxcore keeps in it. */
    fun saveGroups()
}

/**
 * The chat ID of the group an invite is for. toxcore hands on the invite as the friend sent it, without the
 * packet type, and it starts with the chat ID (group_chats.c: gc_invite_friend; Messenger.c:
 * m_handle_packet_invite_groupchat). Null for data too short to be an invite.
 */
fun chatIdOfInvite(inviteData: ByteArray): ChatId? =
    if (inviteData.size < ChatId.SIZE) null else ChatId.fromBytes(inviteData.copyOf(ChatId.SIZE))

fun ToxGroupPrivacyState.toGroupPrivacy(): GroupPrivacy = when (this) {
    ToxGroupPrivacyState.PUBLIC -> GroupPrivacy.Public
    ToxGroupPrivacyState.PRIVATE -> GroupPrivacy.Private
}

fun GroupPrivacy.toToxType(): ToxGroupPrivacyState = when (this) {
    GroupPrivacy.Public -> ToxGroupPrivacyState.PUBLIC
    GroupPrivacy.Private -> ToxGroupPrivacyState.PRIVATE
}

fun ToxGroupVoiceState.toGroupVoice(): GroupVoice = when (this) {
    ToxGroupVoiceState.ALL -> GroupVoice.All
    ToxGroupVoiceState.MODERATOR -> GroupVoice.Moderators
    ToxGroupVoiceState.FOUNDER -> GroupVoice.Founder
}

fun ToxGroupRole.toGroupRole(): GroupRole = when (this) {
    ToxGroupRole.FOUNDER -> GroupRole.Founder
    ToxGroupRole.MODERATOR -> GroupRole.Moderator
    ToxGroupRole.USER -> GroupRole.User
    ToxGroupRole.OBSERVER -> GroupRole.Observer
}

fun ToxGroupExitType.toGroupExitType(): GroupExitType = when (this) {
    ToxGroupExitType.QUIT -> GroupExitType.Quit
    ToxGroupExitType.TIMEOUT -> GroupExitType.Timeout
    ToxGroupExitType.DISCONNECTED -> GroupExitType.Disconnected
    ToxGroupExitType.SELF_DISCONNECTED -> GroupExitType.SelfDisconnected
    ToxGroupExitType.KICK -> GroupExitType.Kicked
    ToxGroupExitType.SYNC_ERROR -> GroupExitType.SyncError
}

fun ToxGroupModEvent.toGroupModeration(): GroupModeration = when (this) {
    ToxGroupModEvent.KICK -> GroupModeration.Kick
    ToxGroupModEvent.OBSERVER -> GroupModeration.Observer
    ToxGroupModEvent.USER -> GroupModeration.User
    ToxGroupModEvent.MODERATOR -> GroupModeration.Moderator
}

fun ToxGroupJoinFail.toDisconnectReason(): GroupDisconnectReason = when (this) {
    ToxGroupJoinFail.PEER_LIMIT -> GroupDisconnectReason.PeerLimit
    ToxGroupJoinFail.INVALID_PASSWORD -> GroupDisconnectReason.InvalidPassword
    ToxGroupJoinFail.UNKNOWN -> GroupDisconnectReason.JoinFailed
}

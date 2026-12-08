// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import im.toxi.app.R
import im.toxi.core.vo.GroupRole
import im.toxi.domain.feature.GroupFailure

/** The argument of the group screens: the chat ID of the group. */
const val GROUP_CHAT_ID = "groupChatId"

/** The optional argument of the group chat: the group key of the peer to write to privately. */
const val GROUP_PEER_KEY = "groupPeerKey"

@StringRes
private fun failureRes(failure: GroupFailure): Int = when (failure) {
    GroupFailure.NotMember -> R.string.group_failure_not_member
    GroupFailure.PeerNotThere -> R.string.group_failure_peer_not_there
    GroupFailure.FriendNotFound -> R.string.group_failure_friend_not_found
    GroupFailure.TooLong -> R.string.group_failure_too_long
    GroupFailure.Empty -> R.string.group_failure_empty
    GroupFailure.NoPermission -> R.string.group_failure_no_permission
    GroupFailure.Disconnected -> R.string.group_failure_disconnected
    GroupFailure.SendFailed -> R.string.group_failure_send_failed
    GroupFailure.BadPassword -> R.string.group_failure_bad_password
    GroupFailure.BadInvite -> R.string.group_failure_bad_invite
    GroupFailure.BadChatId -> R.string.group_failure_bad_chat_id
    GroupFailure.NoSuchInvite -> R.string.group_failure_no_such_invite
    GroupFailure.SameRole -> R.string.group_failure_same_role
    GroupFailure.BadPeerLimit -> R.string.group_failure_bad_peer_limit
    GroupFailure.NotPassedOn -> R.string.group_setting_not_passed_on
    GroupFailure.Failed -> R.string.group_failure_failed
}

/** Why a group action did not happen, in a sentence. */
fun groupFailureText(context: Context, failure: GroupFailure): String = context.getString(failureRes(failure))

@Composable
fun groupFailureText(failure: GroupFailure): String = stringResource(failureRes(failure))

/**
 * Why a change to the group or one of its members (role, removal, ignoring, topic, a setting, the connection)
 * did not happen. toxcore's FAIL_SEND there means it could not pass the change on to the group (and for the
 * topic, it then keeps the old one), which has nothing to do with a friend being online. A setting toxcore kept
 * all the same ([GroupFailure.NotPassedOn]) is said to be changed.
 */
fun groupChangeFailedText(context: Context, failure: GroupFailure): String = when (failure) {
    GroupFailure.NotPassedOn -> context.getString(R.string.group_setting_not_passed_on)
    else -> context.getString(
        R.string.group_change_failed,
        context.getString(
            if (failure == GroupFailure.SendFailed) R.string.group_failure_not_passed_on else failureRes(failure),
        ),
    )
}

/** Like [groupChangeFailedText], for the password: toxcore's TOO_LONG there is its limit of 32 bytes. */
fun groupPasswordFailedText(context: Context, failure: GroupFailure): String = when (failure) {
    GroupFailure.TooLong -> context.getString(
        R.string.group_change_failed,
        context.getString(R.string.group_failure_bad_password),
    )
    else -> groupChangeFailedText(context, failure)
}

/** "%1$s is now a moderator" and so on, for a role that was given; none for founder, which nobody is made. */
@StringRes
fun roleSetRes(role: GroupRole): Int? = when (role) {
    GroupRole.Founder -> null
    GroupRole.Moderator -> R.string.group_role_set_moderator
    GroupRole.User -> R.string.group_role_set_member
    GroupRole.Observer -> R.string.group_role_set_observer
}

/** Why nothing can be sent now, in a sentence; [peerName] is who a private message would go to. */
@Composable
fun sendBlockText(block: SendBlock, peerName: String): String = when (block) {
    SendBlock.Left -> stringResource(R.string.group_send_block_left)
    SendBlock.Missing -> stringResource(R.string.group_send_block_missing)
    SendBlock.NotConnected -> stringResource(R.string.group_send_block_not_connected)
    SendBlock.Connecting -> stringResource(R.string.group_send_block_connecting)
    SendBlock.Observer -> stringResource(R.string.group_send_block_observer)
    SendBlock.ModeratorsOnly -> stringResource(R.string.group_send_block_moderators)
    SendBlock.FounderOnly -> stringResource(R.string.group_send_block_founder)
    SendBlock.PeerNotHere -> stringResource(R.string.group_send_block_peer_not_here, peerName)
}

/** A role as the member list names it. */
@Composable
fun roleLabel(role: GroupRole): String = stringResource(
    when (role) {
        GroupRole.Founder -> R.string.group_role_founder
        GroupRole.Moderator -> R.string.group_role_moderator
        GroupRole.User -> R.string.group_role_user
        GroupRole.Observer -> R.string.group_role_observer
    },
)

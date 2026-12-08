// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import im.toxi.app.R
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.ToxiIcons

/**
 * What every chat of the list offers, contact or group, all of it only on this device: marking it read (only
 * while something is unread), pinning it to the top and muting its notifications.
 */
class ChatQuickActions(
    val pinned: Boolean,
    val muted: Boolean,
    val unread: Boolean,
    val onPin: (pinned: Boolean) -> Unit,
    val onMute: (muted: Boolean) -> Unit,
    val onMarkRead: () -> Unit,
)

/** The quick actions as rows of the long-press sheet. [muteSummary] says what muting does for this kind of chat. */
@Composable
fun ChatQuickActionRows(actions: ChatQuickActions, muteSummary: String) {
    if (actions.unread) {
        ListRow(
            stringResource(R.string.mark_as_read),
            leading = { Icon(ToxiIcons.CheckDouble, contentDescription = null) },
            onClick = actions.onMarkRead,
        )
    }
    ListRow(
        stringResource(if (actions.pinned) R.string.home_unpin else R.string.home_pin),
        supporting = stringResource(R.string.home_pin_summary),
        leading = { Icon(ToxiIcons.Pin, contentDescription = null) },
        onClick = { actions.onPin(!actions.pinned) },
    )
    ListRow(
        stringResource(if (actions.muted) R.string.home_unmute else R.string.home_mute),
        supporting = muteSummary,
        leading = { Icon(if (actions.muted) ToxiIcons.Bell else ToxiIcons.BellOff, contentDescription = null) },
        onClick = { actions.onMute(!actions.muted) },
    )
}

/** The quick actions for screen readers, which reach them on the row without the long press. */
@Composable
fun accessibilityActions(actions: ChatQuickActions): List<CustomAccessibilityAction> {
    val markRead = stringResource(R.string.mark_as_read)
    val pin = stringResource(if (actions.pinned) R.string.home_unpin else R.string.home_pin)
    val mute = stringResource(if (actions.muted) R.string.home_unmute else R.string.home_mute)
    return listOfNotNull(
        if (actions.unread) {
            CustomAccessibilityAction(markRead) {
                actions.onMarkRead()
                true
            }
        } else {
            null
        },
        CustomAccessibilityAction(pin) {
            actions.onPin(!actions.pinned)
            true
        },
        CustomAccessibilityAction(mute) {
            actions.onMute(!actions.muted)
            true
        },
    )
}

/** What the row's state says besides presence or connection: pinned, muted and how much is unread. */
@Composable
fun chatStates(pinned: Boolean, muted: Boolean, unread: Int, unreadUncounted: Boolean = false): List<String> =
    listOfNotNull(
        if (pinned) stringResource(R.string.home_pinned) else null,
        if (muted) stringResource(R.string.home_muted) else null,
        when {
            unread > 0 -> pluralStringResource(R.plurals.home_unread_count, unread, unread)
            unreadUncounted -> stringResource(R.string.home_unread)
            else -> null
        },
    )

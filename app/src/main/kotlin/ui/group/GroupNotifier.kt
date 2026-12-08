// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.content.Context
import im.toxi.app.R
import im.toxi.app.ui.NotificationHelper
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.UserStatus
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.tox.Tox
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Notifies of messages received in groups: not for a group that is muted, and not for the group that is on
 * the screen. Silent while the user is busy, as for messages from contacts.
 */
@Singleton
class GroupNotifier @Inject constructor(
    private val context: Context,
    private val notificationHelper: NotificationHelper,
    private val tox: Tox,
) {
    /** The chat ID of the group whose chat is on the screen, empty while none is. */
    @Volatile
    var activeGroup = ""

    /** Lets [groupManager] report the messages it stores. Once, before Tox starts. */
    fun attach(groupManager: GroupManager) {
        groupManager.onReceived = ::onReceived
    }

    fun onReceived(group: GroupChat, message: GroupMessage) {
        if (group.muted || group.chatId == activeGroup) return
        val name = displayNameOf(group) { context.getString(R.string.group_unnamed, it) }
        notificationHelper.showGroupMessageNotification(group.chatId, name, message, silent = busy())
    }

    fun dismiss(chatId: String) = notificationHelper.dismissGroupNotifications(chatId)

    private fun busy(): Boolean = try {
        tox.getStatus() == UserStatus.Busy
    } catch (_: IllegalStateException) {
        // Tox stopped meanwhile.
        false
    } catch (_: UninitializedPropertyAccessException) {
        false
    }
}

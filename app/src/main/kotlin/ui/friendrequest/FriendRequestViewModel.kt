// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.friendrequest

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import im.toxi.app.ui.NotificationHelper
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.FriendRequestManager
import javax.inject.Inject

class FriendRequestViewModel @Inject constructor(
    private val friendRequests: FriendRequestManager,
    private val notificationHelper: NotificationHelper,
) : ViewModel() {
    /** Null once the request was answered. */
    fun byId(pk: PublicKey): LiveData<FriendRequest?> = friendRequests.get(pk).asLiveData()

    // An answered request needs no notification anymore; it has the id of the sender's notifications.
    fun accept(request: FriendRequest) {
        notificationHelper.dismissNotifications(PublicKey(request.publicKey))
        friendRequests.accept(request)
    }

    fun reject(request: FriendRequest) {
        notificationHelper.dismissNotifications(PublicKey(request.publicKey))
        friendRequests.reject(request)
    }
}

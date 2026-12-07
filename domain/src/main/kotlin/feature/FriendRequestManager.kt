// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.FriendRequestRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.tox.Tox
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

class FriendRequestManager @Inject constructor(
    private val scope: CoroutineScope,
    private val contactRepository: ContactRepository,
    private val friendRequestRepository: FriendRequestRepository,
    private val messageRepository: MessageRepository,
    private val tox: Tox,
) {
    fun getAll(): Flow<List<FriendRequest>> = friendRequestRepository.getAll()

    /** The request, or null once it was answered. */
    fun get(id: PublicKey): Flow<FriendRequest?> = friendRequestRepository.get(id.string())

    fun accept(friendRequest: FriendRequest) = scope.launch {
        val acceptTime = Date().time
        tox.acceptFriendRequest(PublicKey(friendRequest.publicKey))
        messageRepository.add(
            Message(
                friendRequest.publicKey,
                friendRequest.message,
                Sender.Received,
                MessageType.Normal,
                0,
                acceptTime,
            ),
        )
        contactRepository.add(Contact(friendRequest.publicKey))
        contactRepository.setLastMessage(friendRequest.publicKey, acceptTime)
        friendRequestRepository.delete(friendRequest)
    }

    fun reject(friendRequest: FriendRequest) = scope.launch { friendRequestRepository.delete(friendRequest) }
}

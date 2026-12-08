// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.ContactDao
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

@Singleton
class ContactRepository @Inject constructor(private val dao: ContactDao) {
    fun exists(publicKey: String): Boolean = dao.exists(publicKey)
    fun add(contact: Contact) = dao.save(contact)
    fun update(contact: Contact) = dao.update(contact)
    fun delete(contact: Contact) = dao.delete(contact)
    fun get(publicKey: String): Flow<Contact?> = dao.load(publicKey)
    fun getAll(): Flow<List<Contact>> = dao.loadAll()
    fun resetTransientData() = dao.resetTransientData()

    fun setName(publicKey: String, name: String) = dao.setName(publicKey, name)
    fun setStatusMessage(publicKey: String, statusMessage: String) = dao.setStatusMessage(publicKey, statusMessage)
    fun setLastMessage(publicKey: String, lastMessage: Long) = dao.setLastMessage(publicKey, lastMessage)
    fun setUserStatus(publicKey: String, status: UserStatus) = dao.setUserStatus(publicKey, status)
    fun setConnectionStatus(publicKey: String, status: ConnectionStatus) = dao.setConnectionStatus(publicKey, status)
    fun setTyping(publicKey: String, typing: Boolean) = dao.setTyping(publicKey, typing)
    fun setAvatarUri(publicKey: String, uri: String) = dao.setAvatarUri(publicKey, uri)
    fun markRead(publicKey: String) = dao.markRead(publicKey)
    fun setMuted(publicKey: String, muted: Boolean) = dao.setMuted(publicKey, muted)
    fun setPinned(publicKey: String, pinned: Boolean) = dao.setPinned(publicKey, pinned)
    fun setDraftMessage(publicKey: String, draft: String) = dao.setDraftMessage(publicKey, draft)
    fun setVerified(publicKey: String, how: Verification, at: Long?) = dao.setVerified(publicKey, how, at)

    fun offerPushUrl(publicKey: String, url: String) = dao.offerPushUrl(publicKey, url)
    fun withdrawPushUrl(publicKey: String) = dao.withdrawPushUrl(publicKey)
    fun approvePushUrl(publicKey: String, shownUrl: String): Boolean = dao.approvePushUrl(publicKey, shownUrl) > 0
    fun declinePushUrl(publicKey: String, shownUrl: String) = dao.declinePushUrl(publicKey, shownUrl)
    fun removeApprovedPushUrl(publicKey: String, shownUrl: String) = dao.removeApprovedPushUrl(publicKey, shownUrl)
    fun forgetDeclinedPushUrl(publicKey: String, shownUrl: String) = dao.forgetDeclinedPushUrl(publicKey, shownUrl)
}

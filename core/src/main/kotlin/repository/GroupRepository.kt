// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.repository

import im.toxi.core.db.GroupDao
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupConnection
import im.toxi.core.vo.GroupDisconnectReason
import im.toxi.core.vo.GroupIgnoredPeer
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPeer
import im.toxi.core.vo.GroupPrivacy
import im.toxi.core.vo.GroupRole
import im.toxi.core.vo.GroupVoice
import im.toxi.core.vo.UserStatus
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow

/** The groups, keyed by chat ID, and their peers, keyed by chat ID and the peer's group key. */
@Singleton
class GroupRepository @Inject constructor(private val dao: GroupDao) {
    fun getAll(): Flow<List<GroupChat>> = dao.loadAll()
    fun get(chatId: String): Flow<GroupChat?> = dao.load(chatId)
    fun find(chatId: String): GroupChat? = dao.get(chatId)
    fun findMembers(): List<GroupChat> = dao.getMembers()
    fun put(group: GroupChat) = dao.put(group)
    fun delete(chatId: String) = dao.delete(chatId)

    fun resetTransientData() = dao.resetTransientData()
    fun markMissing(present: List<String>) = dao.markMissing(present)
    fun setMembership(chatId: String, membership: GroupMembership) = dao.setMembership(chatId, membership)
    fun setConnection(chatId: String, connection: GroupConnection, reason: GroupDisconnectReason? = null) =
        dao.setConnection(chatId, connection, reason)

    fun setTopic(chatId: String, topic: String) = dao.setTopic(chatId, topic)
    fun setPrivacy(chatId: String, privacy: GroupPrivacy) = dao.setPrivacy(chatId, privacy)
    fun setVoice(chatId: String, voice: GroupVoice) = dao.setVoice(chatId, voice)
    fun setTopicLocked(chatId: String, locked: Boolean) = dao.setTopicLocked(chatId, locked)
    fun setPeerLimit(chatId: String, limit: Int) = dao.setPeerLimit(chatId, limit)
    fun setHasPassword(chatId: String, hasPassword: Boolean) = dao.setHasPassword(chatId, hasPassword)
    fun setSelfName(chatId: String, name: String) = dao.setSelfName(chatId, name)
    fun setSelfRole(chatId: String, role: GroupRole) = dao.setSelfRole(chatId, role)
    fun setMuted(chatId: String, muted: Boolean) = dao.setMuted(chatId, muted)
    fun setPinned(chatId: String, pinned: Boolean) = dao.setPinned(chatId, pinned)
    fun markRead(chatId: String) = dao.markRead(chatId)

    fun getPeers(chatId: String): Flow<List<GroupPeer>> = dao.loadPeers(chatId)
    fun findPeer(chatId: String, publicKey: String): GroupPeer? = dao.getPeer(chatId, publicKey)
    fun putPeer(peer: GroupPeer) = dao.putPeer(peer)
    fun setPeerName(chatId: String, publicKey: String, name: String) = dao.setPeerName(chatId, publicKey, name)
    fun setPeerStatus(chatId: String, publicKey: String, status: UserStatus) =
        dao.setPeerStatus(chatId, publicKey, status)

    fun setPeerRole(chatId: String, publicKey: String, role: GroupRole) = dao.setPeerRole(chatId, publicKey, role)
    fun setPeerOnline(chatId: String, publicKey: String, online: Boolean) = dao.setPeerOnline(chatId, publicKey, online)

    fun setAllPeersOffline(chatId: String) = dao.setAllPeersOffline(chatId)

    /** Whom the user ignores in the group, by their group keys; only on this device. */
    fun getIgnoredPeers(chatId: String): Flow<List<String>> = dao.loadIgnored(chatId)
    fun findAllIgnoredPeers(): List<GroupIgnoredPeer> = dao.getAllIgnored()
    fun setPeerIgnored(chatId: String, publicKey: String, ignored: Boolean) = if (ignored) {
        dao.insertIgnored(chatId, publicKey)
    } else {
        dao.deleteIgnored(chatId, publicKey)
    }
}

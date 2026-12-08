// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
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
import kotlinx.coroutines.flow.Flow

/** The groups and their peers. Peers go with their group (foreign key, cascade). */
@Dao
abstract class GroupDao {
    @Query("SELECT * FROM group_chats")
    abstract fun loadAll(): Flow<List<GroupChat>>

    // Nullable on purpose: Room throws from a flow of a non-null type when the row does not exist (anymore).
    @Query("SELECT * FROM group_chats WHERE chat_id = :chatId")
    abstract fun load(chatId: String): Flow<GroupChat?>

    @Query("SELECT * FROM group_chats WHERE chat_id = :chatId")
    abstract fun get(chatId: String): GroupChat?

    /** The groups we are a member of, as far as Toxi knows. */
    @Query("SELECT * FROM group_chats WHERE membership = :member")
    abstract fun getMembers(member: GroupMembership = GroupMembership.Member): List<GroupChat>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract fun insertIfAbsent(group: GroupChat)

    @Suppress("LongParameterList")
    @Query(
        "UPDATE group_chats SET name = :name, topic = :topic, privacy = :privacy, voice = :voice, " +
            "topic_locked = :topicLocked, peer_limit = :peerLimit, has_password = :hasPassword, " +
            "self_public_key = :selfPublicKey, self_name = :selfName, self_role = :selfRole, " +
            "membership = :membership, connection = :connection, disconnect_reason = :disconnectReason " +
            "WHERE chat_id = :chatId",
    )
    protected abstract fun update(
        chatId: String,
        name: String,
        topic: String,
        privacy: GroupPrivacy,
        voice: GroupVoice,
        topicLocked: Boolean,
        peerLimit: Int,
        hasPassword: Boolean,
        selfPublicKey: String,
        selfName: String,
        selfRole: GroupRole,
        membership: GroupMembership,
        connection: GroupConnection,
        disconnectReason: GroupDisconnectReason?,
    )

    /** Writes everything [group] says, whether or not the group was stored before. Its peers and messages stay. */
    @Transaction
    open fun put(group: GroupChat) = with(group) {
        insertIfAbsent(group)
        update(
            chatId,
            name,
            topic,
            privacy,
            voice,
            topicLocked,
            peerLimit,
            hasPassword,
            selfPublicKey,
            selfName,
            selfRole,
            membership,
            connection,
            disconnectReason,
        )
    }

    /** Deletes the group with its peers and messages. */
    @Query("DELETE FROM group_chats WHERE chat_id = :chatId")
    abstract fun delete(chatId: String)

    /** At the start of an instance: no group is connected and no peer is there until toxcore says so. */
    @Transaction
    open fun resetTransientData() {
        resetConnections()
        resetPeersOnline()
    }

    @Query("UPDATE group_chats SET connection = :connection")
    protected abstract fun resetConnections(connection: GroupConnection = GroupConnection.Disconnected)

    @Query("UPDATE group_peers SET online = 0")
    protected abstract fun resetPeersOnline()

    /** Groups we are a member of, as far as Toxi knows, that are not among [present]: the profile lacks them. */
    @Query(
        "UPDATE group_chats SET membership = :missing, connection = :disconnected " +
            "WHERE membership = :member AND chat_id NOT IN (:present)",
    )
    abstract fun markMissing(
        present: List<String>,
        member: GroupMembership = GroupMembership.Member,
        missing: GroupMembership = GroupMembership.Missing,
        disconnected: GroupConnection = GroupConnection.Disconnected,
    )

    @Query("UPDATE group_chats SET membership = :membership WHERE chat_id = :chatId")
    abstract fun setMembership(chatId: String, membership: GroupMembership)

    @Query("UPDATE group_chats SET connection = :connection, disconnect_reason = :reason WHERE chat_id = :chatId")
    abstract fun setConnection(chatId: String, connection: GroupConnection, reason: GroupDisconnectReason?)

    @Query("UPDATE group_chats SET topic = :topic WHERE chat_id = :chatId")
    abstract fun setTopic(chatId: String, topic: String)

    @Query("UPDATE group_chats SET privacy = :privacy WHERE chat_id = :chatId")
    abstract fun setPrivacy(chatId: String, privacy: GroupPrivacy)

    @Query("UPDATE group_chats SET voice = :voice WHERE chat_id = :chatId")
    abstract fun setVoice(chatId: String, voice: GroupVoice)

    @Query("UPDATE group_chats SET topic_locked = :locked WHERE chat_id = :chatId")
    abstract fun setTopicLocked(chatId: String, locked: Boolean)

    @Query("UPDATE group_chats SET peer_limit = :limit WHERE chat_id = :chatId")
    abstract fun setPeerLimit(chatId: String, limit: Int)

    @Query("UPDATE group_chats SET has_password = :hasPassword WHERE chat_id = :chatId")
    abstract fun setHasPassword(chatId: String, hasPassword: Boolean)

    @Query("UPDATE group_chats SET self_name = :name WHERE chat_id = :chatId")
    abstract fun setSelfName(chatId: String, name: String)

    @Query("UPDATE group_chats SET self_role = :role WHERE chat_id = :chatId")
    abstract fun setSelfRole(chatId: String, role: GroupRole)

    @Query("UPDATE group_chats SET muted = :muted WHERE chat_id = :chatId")
    abstract fun setMuted(chatId: String, muted: Boolean)

    @Query("UPDATE group_chats SET pinned = :pinned WHERE chat_id = :chatId")
    abstract fun setPinned(chatId: String, pinned: Boolean)

    /** Everything in the group until now counts as seen. */
    @Query(
        "UPDATE group_chats SET last_read_id = MAX(last_read_id, " +
            "IFNULL((SELECT MAX(id) FROM group_messages WHERE group_messages.chat_id = :chatId), 0)) " +
            "WHERE chat_id = :chatId",
    )
    abstract fun markRead(chatId: String)

    @Query("SELECT * FROM group_peers WHERE chat_id = :chatId")
    abstract fun loadPeers(chatId: String): Flow<List<GroupPeer>>

    @Query("SELECT * FROM group_peers WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun getPeer(chatId: String, publicKey: String): GroupPeer?

    @Upsert
    abstract fun putPeer(peer: GroupPeer)

    @Query("UPDATE group_peers SET name = :name WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun setPeerName(chatId: String, publicKey: String, name: String)

    @Query("UPDATE group_peers SET status = :status WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun setPeerStatus(chatId: String, publicKey: String, status: UserStatus)

    @Query("UPDATE group_peers SET role = :role WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun setPeerRole(chatId: String, publicKey: String, role: GroupRole)

    @Query("UPDATE group_peers SET online = :online WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun setPeerOnline(chatId: String, publicKey: String, online: Boolean)

    @Query("UPDATE group_peers SET online = 0 WHERE chat_id = :chatId")
    abstract fun setAllPeersOffline(chatId: String)

    /** The group keys of the peers of the group whom the user ignores. */
    @Query("SELECT public_key FROM group_ignored_peers WHERE chat_id = :chatId")
    abstract fun loadIgnored(chatId: String): Flow<List<String>>

    @Query("SELECT * FROM group_ignored_peers")
    abstract fun getAllIgnored(): List<GroupIgnoredPeer>

    /** Only for a group that is stored: there is nothing to ignore in one that was deleted. */
    @Query(
        "INSERT OR IGNORE INTO group_ignored_peers (chat_id, public_key) " +
            "SELECT :chatId, :publicKey WHERE EXISTS (SELECT 1 FROM group_chats WHERE chat_id = :chatId)",
    )
    abstract fun insertIgnored(chatId: String, publicKey: String)

    @Query("DELETE FROM group_ignored_peers WHERE chat_id = :chatId AND public_key = :publicKey")
    abstract fun deleteIgnored(chatId: String, publicKey: String)
}

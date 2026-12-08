// SPDX-FileCopyrightText: 2019-2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.core.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification
import kotlinx.coroutines.flow.Flow

@Dao
interface ContactDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun save(contact: Contact)

    @Update
    fun update(contact: Contact)

    @Delete
    fun delete(contact: Contact)

    @Query("SELECT COUNT(*) FROM contacts WHERE public_key = :publicKey")
    fun exists(publicKey: String): Boolean

    // Nullable on purpose: Room throws from a flow of a non-null type when the row does not exist (anymore).
    @Query("SELECT * FROM contacts WHERE public_key = :publicKey")
    fun load(publicKey: String): Flow<Contact?>

    @Query("SELECT * FROM contacts")
    fun loadAll(): Flow<List<Contact>>

    @Query("UPDATE contacts SET connection_status = :status, typing = :typing")
    fun resetTransientData(status: ConnectionStatus = ConnectionStatus.None, typing: Boolean = false)

    @Query("UPDATE contacts SET name = :name WHERE public_key = :publicKey")
    fun setName(publicKey: String, name: String)

    @Query("UPDATE contacts SET status_message = :statusMessage WHERE public_key = :publicKey")
    fun setStatusMessage(publicKey: String, statusMessage: String)

    @Query("UPDATE contacts SET last_message = :lastMessage WHERE public_key = :publicKey")
    fun setLastMessage(publicKey: String, lastMessage: Long)

    @Query("UPDATE contacts SET status = :status WHERE public_key = :publicKey")
    fun setUserStatus(publicKey: String, status: UserStatus)

    @Query("UPDATE contacts SET connection_status = :connectionStatus WHERE public_key = :publicKey")
    fun setConnectionStatus(publicKey: String, connectionStatus: ConnectionStatus)

    @Query("UPDATE contacts SET typing = :typing WHERE public_key = :publicKey")
    fun setTyping(publicKey: String, typing: Boolean)

    @Query("UPDATE contacts SET avatar_uri = :uri WHERE public_key = :publicKey")
    fun setAvatarUri(publicKey: String, uri: String)

    /**
     * Everything in the chat until now counts as seen: the newest message becomes the last one read, and the
     * unread mark from before version 10 goes.
     */
    @Query(
        "UPDATE contacts SET has_unread_messages = 0, last_read_id = MAX(last_read_id, " +
            "IFNULL((SELECT MAX(id) FROM messages WHERE messages.conversation = :publicKey), 0)) " +
            "WHERE public_key = :publicKey",
    )
    fun markRead(publicKey: String)

    @Query("UPDATE contacts SET muted = :muted WHERE public_key = :publicKey")
    fun setMuted(publicKey: String, muted: Boolean)

    @Query("UPDATE contacts SET pinned = :pinned WHERE public_key = :publicKey")
    fun setPinned(publicKey: String, pinned: Boolean)

    /**
     * The user checked the contact's key by [how] at [at], or took that back ([Verification.None] with no time).
     * Only on this device.
     */
    @Query("UPDATE contacts SET verified = :how, verified_at = :at WHERE public_key = :publicKey")
    fun setVerified(publicKey: String, how: Verification, at: Long?)

    @Query("UPDATE contacts SET draft_message = :draft WHERE public_key = :publicKey")
    fun setDraftMessage(publicKey: String, draft: String)

    /**
     * The contact sent [url] as their push URL (TRIfA sends it at every connection). The URL the user already
     * agreed to changes nothing. Any other URL ends an earlier agreement: it is not where the contact listens
     * any more. It waits for the user's answer, unless the user declined exactly this URL before: then nothing
     * is offered.
     */
    @Query(
        "UPDATE contacts SET push_url_approved = NULL, push_url_offered = " +
            "CASE WHEN push_url_declined IS NOT NULL AND push_url_declined = :url THEN NULL ELSE :url END " +
            "WHERE public_key = :publicKey AND (push_url_approved IS NULL OR push_url_approved != :url)",
    )
    fun offerPushUrl(publicKey: String, url: String)

    /**
     * The contact withdrew their push URL: neither the offered nor the agreed one stays. A declined URL stays
     * declined.
     */
    @Query("UPDATE contacts SET push_url_offered = NULL, push_url_approved = NULL WHERE public_key = :publicKey")
    fun withdrawPushUrl(publicKey: String)

    /**
     * The user agreed to [shownUrl]. Only taken while it is still the URL on offer, so that a URL that
     * arrived while the question was on screen is not agreed to unseen. Returns whether it was taken.
     */
    @Query(
        "UPDATE contacts SET push_url_approved = push_url_offered, push_url_offered = NULL " +
            "WHERE public_key = :publicKey AND push_url_offered = :shownUrl",
    )
    fun approvePushUrl(publicKey: String, shownUrl: String): Int

    /**
     * The user declined [shownUrl]: it is not offered again. A different URL that arrived meanwhile stays on
     * offer.
     */
    @Query(
        "UPDATE contacts SET push_url_declined = push_url_offered, push_url_offered = NULL " +
            "WHERE public_key = :publicKey AND push_url_offered = :shownUrl",
    )
    fun declinePushUrl(publicKey: String, shownUrl: String)

    /** The user no longer wants Toxi to call the agreed push URL [shownUrl]: it counts as declined. */
    @Query(
        "UPDATE contacts SET push_url_declined = push_url_approved, push_url_approved = NULL " +
            "WHERE public_key = :publicKey AND push_url_approved = :shownUrl",
    )
    fun removeApprovedPushUrl(publicKey: String, shownUrl: String)

    /**
     * The user takes back declining [shownUrl]. Nothing is offered or agreed to by this: the next time the
     * contact sends the URL, the user is asked again.
     */
    @Query(
        "UPDATE contacts SET push_url_declined = NULL " +
            "WHERE public_key = :publicKey AND push_url_declined = :shownUrl",
    )
    fun forgetDeclinedPushUrl(publicKey: String, shownUrl: String)
}

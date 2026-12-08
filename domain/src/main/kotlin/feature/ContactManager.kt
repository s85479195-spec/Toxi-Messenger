// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import android.util.Log
import im.tox.tox4j.core.exceptions.ToxFriendAddException
import im.toxi.core.repository.ContactRepository
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Verification
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxID
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private const val TAG = "ContactManager"

/** How [ContactManager.add] ended. */
sealed interface AddContactResult {
    data object Added : AddContactResult

    /** Tox did not take the contact; [reason] is the error as Tox names it. Nothing was stored. */
    data class Refused(val reason: String) : AddContactResult
}

class ContactManager @Inject constructor(
    private val scope: CoroutineScope,
    private val contactRepository: ContactRepository,
    private val tox: Tox,
) {
    /** The contact, or null while there is none with this key. */
    fun get(publicKey: PublicKey): Flow<Contact?> = contactRepository.get(publicKey.string())
    fun getAll() = contactRepository.getAll()

    /**
     * Adds the contact to Tox, which sends the friend request once it finds the contact, and stores
     * it. Runs in the app's scope: a caller that goes away does not leave the contact half added.
     */
    suspend fun add(toxID: ToxID, message: String): AddContactResult = scope.async {
        val publicKeyTxt = toxID.toPublicKey().string()
        try {
            tox.addContact(toxID, message)
        } catch (e: ToxFriendAddException) {
            Log.e(TAG, "Tox refused to add ${toxID.toPublicKey().fingerprint()}: $e")
            return@async AddContactResult.Refused(e.code.name)
        }
        contactRepository.add(Contact(publicKeyTxt))
        contactRepository.setLastMessage(publicKeyTxt, Date().time)
        AddContactResult.Added
    }.await()

    fun delete(publicKey: PublicKey) = scope.launch {
        tox.deleteContact(publicKey)
        contactRepository.delete(Contact(publicKey.string()))
    }

    fun setDraft(pk: PublicKey, draft: String) = scope.launch {
        contactRepository.setDraftMessage(pk.string(), draft)
    }

    /** No notifications for the contact's messages and files; only on this device. */
    fun setMuted(pk: PublicKey, muted: Boolean) = scope.launch {
        contactRepository.setMuted(pk.string(), muted)
    }

    /** Keeps the chat at the top of the list; only on this device. */
    fun setPinned(pk: PublicKey, pinned: Boolean) = scope.launch {
        contactRepository.setPinned(pk.string(), pinned)
    }

    /**
     * The user checked that the key of [pk] belongs to the person they mean, by [how]. Noted with the time, only on
     * this device: nothing is sent, the contact is not told.
     */
    fun verify(pk: PublicKey, how: Verification) = scope.launch {
        require(how != Verification.None) { "verify needs a way the key was checked" }
        contactRepository.setVerified(pk.string(), how, System.currentTimeMillis())
    }

    /** The user takes back that they checked the key of [pk]. */
    fun removeVerification(pk: PublicKey) = scope.launch {
        contactRepository.setVerified(pk.string(), Verification.None, null)
    }

    /**
     * The user agrees that Toxi calls the push URL the contact offered. [shownUrl] is the address the
     * user saw: if the contact sent another one in the meantime, nothing is agreed to.
     */
    fun approvePushUrl(pk: PublicKey, shownUrl: String) = scope.launch {
        contactRepository.approvePushUrl(pk.string(), shownUrl)
    }

    /** The user declines the offered push URL [shownUrl]; it is not offered again, a different one is. */
    fun declinePushUrl(pk: PublicKey, shownUrl: String) = scope.launch {
        contactRepository.declinePushUrl(pk.string(), shownUrl)
    }

    /** The user takes back the agreement to [shownUrl]: Toxi no longer calls it, nor offers it again. */
    fun removeApprovedPushUrl(pk: PublicKey, shownUrl: String) = scope.launch {
        contactRepository.removeApprovedPushUrl(pk.string(), shownUrl)
    }

    /** The user takes back declining [shownUrl]: the next time the contact sends it, the user is asked again. */
    fun forgetDeclinedPushUrl(pk: PublicKey, shownUrl: String) = scope.launch {
        contactRepository.forgetDeclinedPushUrl(pk.string(), shownUrl)
    }
}

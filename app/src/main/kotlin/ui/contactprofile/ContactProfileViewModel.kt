// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.lifecycle.ViewModel
import im.toxi.app.ui.NotificationHelper
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.User
import im.toxi.core.vo.Verification
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class ContactProfileViewModel @Inject constructor(
    private val scope: CoroutineScope,
    private val callManager: CallManager,
    private val chatManager: ChatManager,
    private val contactManager: ContactManager,
    private val fileTransferManager: FileTransferManager,
    private val notificationHelper: NotificationHelper,
    private val userManager: UserManager,
    private val tox: Tox,
) : ViewModel() {
    var publicKey: PublicKey = PublicKey("")

    /** The contact; null once it is no longer in the database. */
    val contact: Flow<Contact?> by lazy { contactManager.get(publicKey) }

    /** The own profile, for its connection to the Tox network. Only while Tox is running; see [isToxRunning]. */
    val self: Flow<User?> by lazy { userManager.get(tox.publicKey) }

    /** The contact and whether Toxi itself is connected. */
    val profile: Flow<Pair<Contact?, Boolean>> by lazy {
        combine(contact, self) { contact, self ->
            // Until the own profile is known, nothing is claimed about the connection.
            contact to (self == null || self.connectionStatus != ConnectionStatus.None)
        }
    }

    /** False when the screen was restored before the profile was unlocked. */
    fun isToxRunning() = tox.started

    /** The user's own public key, for comparing; only while Tox is running. */
    val ownPublicKey: String by lazy { tox.publicKey.string() }

    private val _scanResult = MutableStateFlow<ScanResult?>(null)

    /** What the last QR code scanned on this screen said, until the user closes it. */
    val scanResult: StateFlow<ScanResult?> = _scanResult

    /** The user compared the keys with the contact and confirmed that they match. */
    fun confirmVerified() = contactManager.verify(publicKey, Verification.Compared)

    fun removeVerification() {
        _scanResult.value = null
        contactManager.removeVerification(publicKey)
    }

    /**
     * Checks the text of a scanned QR code against the contact's key. Only a valid Tox ID with exactly this key
     * marks the contact as verified; everything else is reported and marks nothing.
     */
    fun checkScanned(text: String) {
        val result = checkScannedToxId(text, publicKey.string(), ownPublicKey)
        if (result == ScanResult.Matches) contactManager.verify(publicKey, Verification.Scanned)
        _scanResult.value = result
    }

    fun dismissScanResult() {
        _scanResult.value = null
    }

    fun approvePushUrl(shownUrl: String) = contactManager.approvePushUrl(publicKey, shownUrl)
    fun declinePushUrl(shownUrl: String) = contactManager.declinePushUrl(publicKey, shownUrl)
    fun removeApprovedPushUrl(shownUrl: String) = contactManager.removeApprovedPushUrl(publicKey, shownUrl)
    fun forgetDeclinedPushUrl(shownUrl: String) = contactManager.forgetDeclinedPushUrl(publicKey, shownUrl)

    /**
     * Removes the contact with everything Toxi keeps about it: a running
     * call, its notifications, the friend in Tox, the chat history and the
     * file transfers. The same steps as deleting from the contact list.
     */
    fun deleteContact() {
        callManager.endCall(publicKey)
        notificationHelper.dismissNotifications(publicKey)
        notificationHelper.dismissCallNotification(publicKey)
        contactManager.delete(publicKey)
        chatManager.clearHistory(publicKey)
        scope.launch {
            fileTransferManager.deleteAll(publicKey)
        }
    }
}

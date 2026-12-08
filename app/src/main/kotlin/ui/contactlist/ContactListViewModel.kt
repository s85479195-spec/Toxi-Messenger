// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import im.tox.tox4j.crypto.exceptions.ToxDecryptionException
import im.tox.tox4j.crypto.exceptions.ToxEncryptionException
import im.tox.tox4j.crypto.exceptions.ToxKeyDerivationException
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.tox.ToxStarter
import im.toxi.app.ui.NotificationHelper
import im.toxi.app.ui.group.GroupInviteRow
import im.toxi.app.ui.group.GroupRow
import im.toxi.app.ui.group.groupRows
import im.toxi.app.ui.group.inviteRows
import im.toxi.app.vpn.OpenVpnController
import im.toxi.app.vpn.OpenVpnResult
import im.toxi.app.vpn.VpnPolicy
import im.toxi.core.repository.FriendRequestRepository
import im.toxi.core.repository.GroupMessageRepository
import im.toxi.core.repository.GroupRepository
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.User
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.feature.FriendRequestManager
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.DeviceKeyProblem
import im.toxi.domain.tox.ProfileProtection
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.tox.testToxSave
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

private const val TAG = "ContactListViewModel"

class ContactListViewModel @Inject constructor(
    private val scope: CoroutineScope,
    private val context: Context,
    private val resolver: ContentResolver,
    private val callManager: CallManager,
    private val chatManager: ChatManager,
    private val contactManager: ContactManager,
    private val fileTransferManager: FileTransferManager,
    private val friendRequestManager: FriendRequestManager,
    private val friendRequestRepository: FriendRequestRepository,
    private val notificationHelper: NotificationHelper,
    private val tox: Tox,
    private val toxStarter: ToxStarter,
    private val settings: Settings,
    private val vpnPolicy: VpnPolicy,
    private val openVpn: OpenVpnController,
    private val groupManager: GroupManager,
    private val groupRepository: GroupRepository,
    groupMessageRepository: GroupMessageRepository,
    userManager: UserManager,
) : ViewModel() {
    val publicKey by lazy { tox.publicKey }

    val user: LiveData<User?> by lazy { userManager.get(publicKey).asLiveData() }
    val friendRequests: LiveData<List<FriendRequest>> = friendRequestManager.getAll().asLiveData()

    /** The contacts in the order of the list, with their last message and unread count. */
    val chats: LiveData<List<ChatRow>> = combine(
        contactManager.getAll(),
        chatManager.latestMessages(),
        chatManager.unreadCounts(),
    ) { contacts, latest, unread ->
        chatRows(contacts, context.getString(R.string.contact_default_name), latest, unread)
    }.flowOn(Dispatchers.Default).asLiveData()

    /** The group chats with their last message and unread count. */
    val groups: LiveData<List<GroupRow>> = combine(
        groupManager.getAll(),
        groupMessageRepository.getLatest(),
        groupMessageRepository.getUnread(),
    ) { groups, latest, unread ->
        groupRows(groups, latest, unread) { context.getString(R.string.group_unnamed, it) }
    }.flowOn(Dispatchers.Default).asLiveData()

    /** Friends' invites to groups, with the friend's name where the contact has one. */
    val groupInvites: LiveData<List<GroupInviteRow>> = combine(
        groupManager.invites(),
        contactManager.getAll(),
    ) { invites, contacts ->
        val names = contacts.associate { it.publicKey to it.name }
        inviteRows(invites) { key -> names[key]?.takeIf { it.isNotBlank() } ?: fingerprintOf(key) }
    }.asLiveData()

    fun isToxRunning() = tox.started

    private val exportReminded = MutableStateFlow(settings.profileExportReminded)

    /**
     * Whether the home screen recommends exporting the profile: only this device can open it (no password,
     * protected by the keystore), so after a change of device or a reset keystore only an export brings the
     * identity back. Until the user exports it or puts the note away.
     */
    val exportReminder: LiveData<Boolean> = combine(tox.protection, exportReminded) { protection, reminded ->
        protection == ProfileProtection.Device && !reminded
    }.asLiveData()

    fun dismissExportReminder() {
        settings.profileExportReminded = true
        exportReminded.value = true
    }

    // Bumped when the home screen is shown again: a profile may have been chosen or the app installed.
    private val vpnRecheck = MutableStateFlow(0)

    /** Set while "Tox only through a VPN" keeps Tox off the network. */
    val vpnPause: LiveData<VpnPause?> = combine(vpnPolicy.paused, vpnRecheck) { paused, _ ->
        if (paused) VpnPause(canConnect = settings.openVpnProfile != null && openVpn.isInstalled()) else null
    }.asLiveData()

    fun recheckVpn() {
        vpnRecheck.value++
    }

    /**
     * Asks OpenVPN for Android to connect the chosen profile. False if it did not take the request:
     * the VPN settings then show what is in the way.
     */
    suspend fun connectVpn(): Boolean {
        val profile = settings.openVpnProfile ?: return false
        return openVpn.connect(profile.first) is OpenVpnResult.Ok
    }
    fun tryLoadTox(password: String?): ToxSaveStatus = toxStarter.tryLoadTox(password)
    fun quitTox() = toxStarter.stopTox()

    fun quittingNeedsConfirmation(): Boolean = settings.confirmQuitting

    // An answered request needs no notification anymore; it has the id of the sender's notifications.
    fun acceptFriendRequest(friendRequest: FriendRequest) {
        notificationHelper.dismissNotifications(PublicKey(friendRequest.publicKey))
        friendRequestManager.accept(friendRequest)
    }

    fun rejectFriendRequest(friendRequest: FriendRequest) {
        notificationHelper.dismissNotifications(PublicKey(friendRequest.publicKey))
        friendRequestManager.reject(friendRequest)
    }

    /**
     * Undoes [rejectFriendRequest]. Rejecting only removes the request from this device (Tox has no
     * "rejected" answer and keeps no list of requests), so putting the row back restores it fully.
     */
    fun restoreFriendRequest(friendRequest: FriendRequest) = scope.launch { friendRequestRepository.add(friendRequest) }

    fun deleteContact(publicKey: PublicKey) {
        callManager.endCall(publicKey)
        notificationHelper.dismissNotifications(publicKey)
        notificationHelper.dismissCallNotification(publicKey)
        contactManager.delete(publicKey)
        chatManager.clearHistory(publicKey)
        scope.launch {
            fileTransferManager.deleteAll(publicKey)
        }
    }

    fun contactAdded(toxId: PublicKey): Boolean = runBlocking {
        return@runBlocking contactManager.get(toxId).firstOrNull() != null
    }

    /** How the next export is protected: chosen in the dialog, before the file is picked. */
    private class PendingExport(val password: String?)

    @Volatile
    private var pendingExport: PendingExport? = null

    /**
     * The next [saveToxBackupTo] writes the profile encrypted with [password] (toxencryptsave, which other
     * Tox clients read), or unencrypted if it is null, which the user has to have confirmed.
     */
    fun prepareExport(password: String?) {
        pendingExport = PendingExport(password)
    }

    fun cancelExport() {
        pendingExport = null
    }

    /**
     * Writes the profile to [uri] as [prepareExport] said, then reads the file back and checks that toxcore
     * opens it, with the password if it has one. The profile on this device is not changed.
     */
    fun saveToxBackupTo(uri: Uri) = scope.launch(Dispatchers.IO) {
        val export = pendingExport
        pendingExport = null
        // The choice is gone if Android ended the app while the file was picked; nothing is written without it.
        if (export == null || !tox.started) {
            deleteQuietly(uri)
            toast(context.getString(R.string.profile_export_interrupted))
            return@launch
        }
        val data = try {
            tox.exportProfile(export.password)
        } catch (e: ToxKeyDerivationException) {
            deleteQuietly(uri)
            toast(context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName))
            return@launch
        } catch (e: ToxEncryptionException) {
            deleteQuietly(uri)
            toast(context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName))
            return@launch
        }
        try {
            toast(writeAndCheck(uri, data, export.password))
        } finally {
            data.fill(0)
        }
    }

    private fun writeAndCheck(uri: Uri, data: ByteArray, password: String?): String {
        try {
            val out = resolver.openFileDescriptor(uri, "w") ?: throw FileNotFoundException()
            out.use { fd -> FileOutputStream(fd.fileDescriptor).use { it.write(data) } }
        } catch (_: FileNotFoundException) {
            return context.getString(R.string.tox_save_export_failure, context.getString(R.string.file_not_found))
        } catch (e: IOException) {
            return context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName)
        } catch (e: SecurityException) {
            return context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName)
        }

        // Read back: the file has to be what was written, and toxcore has to open it.
        val written = try {
            val input = resolver.openFileDescriptor(uri, "r") ?: throw FileNotFoundException()
            input.use { fd -> FileInputStream(fd.fileDescriptor).use { it.readBytes() } }
        } catch (e: IOException) {
            return context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName)
        } catch (e: SecurityException) {
            return context.getString(R.string.tox_save_export_failure, e.javaClass.simpleName)
        }
        val status = try {
            if (!written.contentEquals(data)) {
                ToxSaveStatus.BadFormat
            } else {
                // Off the network: the check makes a toxcore instance, which must not go online.
                val options = SaveOptions(written, udpEnabled = false, ProxyType.None, "", 0, offline = true)
                testToxSave(options, password)
            }
        } catch (e: ToxDecryptionException) {
            Log.e(TAG, "The exported profile does not decrypt (${e.code})")
            ToxSaveStatus.Encrypted
        } catch (e: ToxKeyDerivationException) {
            Log.e(TAG, "The exported profile could not be checked (${e.code})")
            ToxSaveStatus.OutOfMemory
        } finally {
            written.fill(0)
        }
        return when (status) {
            ToxSaveStatus.Ok -> {
                // A copy that opens elsewhere exists now: the recommendation to make one is done.
                dismissExportReminder()
                context.getString(
                    if (password != null) R.string.profile_exported_password else R.string.profile_exported_unencrypted,
                )
            }
            else -> context.getString(R.string.tox_save_export_failure, status.name)
        }
    }

    /** A document that was created for an export that did not happen; some providers cannot delete. */
    private fun deleteQuietly(uri: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, uri)
        } catch (e: IOException) {
            Log.w(TAG, "The empty export file could not be deleted (${e.javaClass.simpleName})")
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "The empty export file could not be deleted (${e.javaClass.simpleName})")
        } catch (e: SecurityException) {
            Log.w(TAG, "The empty export file could not be deleted (${e.javaClass.simpleName})")
        } catch (e: UnsupportedOperationException) {
            Log.w(TAG, "The empty export file could not be deleted (${e.javaClass.simpleName})")
        }
    }

    private suspend fun toast(text: String) = withContext(Dispatchers.Main) {
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    /** Why this device cannot open the profile, after [tryLoadTox] said [ToxSaveStatus.DeviceKeyUnavailable]. */
    fun deviceKeyProblem(): DeviceKeyProblem? = toxStarter.deviceKeyProblem

    /**
     * Moves the profile that this device cannot open out of the way, without deleting it, on the user's
     * explicit decision. False if that failed; the next [tryLoadTox] says where things stand.
     */
    fun setAsideProfile(): Boolean = try {
        toxStarter.setAsideUnopenableProfile()
        true
    } catch (e: IOException) {
        Log.e(TAG, "The profile could not be set aside (${e.javaClass.simpleName})")
        false
    }

    fun onShareText(what: String, to: PublicKey) = chatManager.sendMessage(to, what)

    /** Joins the group of the invite; the invite is gone once it worked. */
    suspend fun acceptGroupInvite(inviteId: Long, selfName: String, password: String): GroupResult<ChatId> =
        groupManager.acceptInvite(inviteId, selfName, password.ifEmpty { null })

    fun declineGroupInvite(inviteId: Long) = scope.launch { groupManager.declineInvite(inviteId) }

    /** Only on this device: no notifications for the group. */
    fun muteGroup(chatId: String, muted: Boolean) = scope.launch(Dispatchers.IO) {
        groupRepository.setMuted(chatId, muted)
    }

    /** Only on this device: the group stays at the top of the list. */
    fun pinGroup(chatId: String, pinned: Boolean) = scope.launch(Dispatchers.IO) {
        groupRepository.setPinned(chatId, pinned)
    }

    /** Everything in the group until now counts as seen; its notification goes. */
    fun markGroupRead(chatId: String) = scope.launch(Dispatchers.IO) {
        groupRepository.markRead(chatId)
        notificationHelper.dismissGroupNotifications(chatId)
    }

    /** Only on this device: no notifications for the contact's messages and files. Calls still ring. */
    fun muteContact(publicKey: PublicKey, muted: Boolean) = contactManager.setMuted(publicKey, muted)

    /** Only on this device: the chat stays at the top of the list. */
    fun pinContact(publicKey: PublicKey, pinned: Boolean) = contactManager.setPinned(publicKey, pinned)

    /** Everything in the chat until now counts as seen; its notification goes. */
    fun markContactRead(publicKey: PublicKey) {
        chatManager.markRead(publicKey)
        notificationHelper.dismissNotifications(publicKey)
    }
}

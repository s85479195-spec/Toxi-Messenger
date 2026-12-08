// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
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
import im.toxi.domain.tox.ProxyType
import im.toxi.domain.tox.SaveOptions
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import im.toxi.domain.tox.testToxSave
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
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

    fun saveToxBackupTo(uri: Uri) = scope.launch(Dispatchers.IO) {
        // Export the save.
        try {
            resolver.openFileDescriptor(uri, "w")!!.use { fd ->
                FileOutputStream(fd.fileDescriptor).use { out ->
                    out.write(tox.getSaveData())
                }
            }
        } catch (_: FileNotFoundException) {
            withContext(Dispatchers.Main) {
                Toast.makeText(
                    context,
                    context.getString(R.string.tox_save_export_failure, context.getString(R.string.file_not_found)),
                    Toast.LENGTH_LONG,
                ).show()
            }
            return@launch
        }

        // Verify that the exported save can be imported.
        resolver.openFileDescriptor(uri, "r")!!.use { fd ->
            FileInputStream(fd.fileDescriptor).use { ios ->
                val saveData = ios.readBytes()
                val save = SaveOptions(saveData, true, ProxyType.None, "", 0)
                val toast = when (val status = testToxSave(save, tox.password)) {
                    ToxSaveStatus.Ok -> context.getText(R.string.tox_save_exported)
                    else -> context.getString(R.string.tox_save_export_failure, status.name)
                }

                withContext(Dispatchers.Main) {
                    Toast.makeText(context, toast, Toast.LENGTH_LONG).show()
                }
            }
        }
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

// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.hasPermission
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.ui.friendrequest.FRIEND_REQUEST_PUBLIC_KEY
import im.toxi.app.ui.group.GROUP_CHAT_ID
import im.toxi.app.ui.group.groupFailureText
import im.toxi.app.vmFactory
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.tox.DeviceKeyProblem
import im.toxi.domain.tox.ToxID
import im.toxi.domain.tox.ToxSaveStatus
import kotlinx.coroutines.launch

const val ARG_ADD_CONTACT = "add_contact"
const val ARG_SHARE = "share"

/**
 * What the fragment shows: nothing yet, the request for the profile's password, the explanation that this
 * device cannot open the profile, or the chats.
 */
private sealed interface Start {
    data object Pending : Start
    data class Locked(val failure: UnlockFailure? = null, val failedAttempts: Int = 0) : Start

    /** The profile has no password and this device's keystore cannot open it; nothing was changed. */
    data class KeyLost(val problem: DeviceKeyProblem?, val setAsideFailed: Boolean = false) : Start
    data object Running : Start
}

/** Why the profile did not open with the password that was entered. */
internal sealed interface UnlockFailure {
    data object WrongPassword : UnlockFailure

    /** The password was right, Tox refused the proxy settings. */
    data object Proxy : UnlockFailure

    /** The password was right, Tox did not start for the reason it names. */
    data class Other(val status: ToxSaveStatus) : UnlockFailure
}

/**
 * What [status] means after an attempt with a password. The password is checked first, by decrypting
 * the save; only that failure is reported as [ToxSaveStatus.Encrypted]. Every other status comes from
 * starting Tox with the decrypted save.
 */
internal fun unlockFailure(status: ToxSaveStatus): UnlockFailure? = when (status) {
    ToxSaveStatus.Ok -> null

    ToxSaveStatus.Encrypted -> UnlockFailure.WrongPassword

    ToxSaveStatus.BadProxyHost, ToxSaveStatus.BadProxyPort,
    ToxSaveStatus.BadProxyType, ToxSaveStatus.ProxyNotFound,
    -> UnlockFailure.Proxy

    else -> UnlockFailure.Other(status)
}

class ContactListFragment : Fragment() {
    private val viewModel: ContactListViewModel by viewModels { vmFactory }

    private var start: Start by mutableStateOf(Start.Pending)
    private var share: String? by mutableStateOf(null)

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { _ -> }

    // Shown before the file is picked: how the exported profile is protected.
    private var exportDialog by mutableStateOf(false)

    private val exportToxSaveLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dest ->
            if (dest == null) {
                viewModel.cancelExport()
                return@registerForActivityResult
            }
            viewModel.saveToxBackupTo(dest)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!viewModel.isToxRunning()) viewModel.tryLoadTox(null)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            when (val s = start) {
                Start.Pending -> Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {}

                is Start.Locked -> UnlockScreen(
                    error = when (val failure = s.failure) {
                        null, UnlockFailure.Proxy -> null
                        UnlockFailure.WrongPassword -> stringResource(R.string.incorrect_password)
                        is UnlockFailure.Other -> stringResource(R.string.home_unlock_failed, failure.status.name)
                    },
                    onUnlock = ::unlock,
                    onQuit = { activity?.finishAffinity() },
                    failedAttempts = s.failedAttempts,
                )

                is Start.KeyLost -> ProfileKeyLostScreen(
                    problem = s.problem,
                    setAsideFailed = s.setAsideFailed,
                    onRetry = { load() },
                    onSetAside = ::setAside,
                    onQuit = { activity?.finishAffinity() },
                    onEnterPassword = { start = Start.Locked() },
                )

                Start.Running -> {
                    Home()
                    if (exportDialog) {
                        ExportProfileDialog(
                            onExport = { password ->
                                exportDialog = false
                                viewModel.prepareExport(password)
                                exportToxSaveLauncher.launch(exportFileName())
                            },
                            onDismiss = { exportDialog = false },
                        )
                    }
                }
            }
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // The drawer handles back itself while it is open.
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            activity?.finish()
        }

        if (viewModel.isToxRunning()) onRunning()
    }

    override fun onStart() {
        super.onStart()
        viewModel.recheckVpn()
        if (viewModel.isToxRunning()) return
        load()
    }

    /** Opens the profile, or shows what stands in the way. */
    private fun load(setAsideFailed: Boolean = false) {
        when (val status = viewModel.tryLoadTox(null)) {
            ToxSaveStatus.BadProxyHost, ToxSaveStatus.BadProxyPort,
            ToxSaveStatus.BadProxyType, ToxSaveStatus.ProxyNotFound,
            -> fixProxy()

            ToxSaveStatus.SaveNotFound ->
                findNavController().navigate(R.id.action_contactListFragment_to_profileFragment)

            ToxSaveStatus.Encrypted -> if (start !is Start.Locked) start = Start.Locked()

            ToxSaveStatus.DeviceKeyUnavailable -> start = Start.KeyLost(viewModel.deviceKeyProblem(), setAsideFailed)

            ToxSaveStatus.Ok -> onRunning()

            else -> throw Exception("Unhandled tox save error $status")
        }
    }

    private fun unlock(password: String) {
        val attempts = (start as? Start.Locked)?.failedAttempts ?: 0
        when (val failure = unlockFailure(viewModel.tryLoadTox(password))) {
            null -> onRunning()

            // As when starting without a password: the settings are the only place to repair this.
            UnlockFailure.Proxy -> {
                start = Start.Locked(failedAttempts = attempts + 1)
                fixProxy()
            }

            else -> start = Start.Locked(failure, attempts + 1)
        }
    }

    /**
     * The user chose to set aside the profile this device cannot open. Afterwards the profile is either
     * gone from the list, and the start goes on as with none (import or create), or still there.
     */
    private fun setAside() {
        load(setAsideFailed = !viewModel.setAsideProfile())
    }

    private fun exportFileName() = (viewModel.user.value?.name ?: "something_is_broken") + ".tox"

    private fun fixProxy() {
        Toast.makeText(requireContext(), getString(R.string.warn_proxy_broken), Toast.LENGTH_LONG).show()
        findNavController().navigate(R.id.action_contactListFragment_to_settingsFragment)
    }

    /** Tox runs: show the chats and do what waited for that. Called once per view. */
    private fun onRunning() {
        start = Start.Running

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!requireContext().hasPermission(Manifest.permission.POST_NOTIFICATIONS)) {
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        arguments?.getString(ARG_ADD_CONTACT)?.let { toxId ->
            arguments?.remove(ARG_ADD_CONTACT)
            val id = ToxID(toxId)
            val pk = id.toPublicKey()
            if (viewModel.contactAdded(pk)) {
                openChat(pk.string())
            } else {
                findNavController().navigate(R.id.addContactFragment, bundleOf("toxId" to toxId))
            }
        }

        // The text stays in the arguments until it is sent or dropped, so the picker survives a rotation.
        share = arguments?.getString(ARG_SHARE)
    }

    @Composable
    private fun Home() {
        val user by viewModel.user.observeAsState()
        val chats by viewModel.chats.observeAsState()
        val requests by viewModel.friendRequests.observeAsState()
        val vpnPause by viewModel.vpnPause.observeAsState()
        val exportReminder by viewModel.exportReminder.observeAsState()
        val groups by viewModel.groups.observeAsState()
        val groupInvites by viewModel.groupInvites.observeAsState()
        val requestRows = remember(requests) { requests.orEmpty().map { it.toRow() } }

        HomeScreen(
            state = HomeState(
                loaded = chats != null && requests != null && groups != null && groupInvites != null,
                self = user?.toHomeSelf(),
                requests = requestRows,
                chats = chats.orEmpty(),
                groups = groups.orEmpty(),
                groupInvites = groupInvites.orEmpty(),
                share = share,
                vpnPause = vpnPause,
                exportReminder = exportReminder == true,
            ),
            actions = remember { homeActions() },
            confirmQuit = viewModel.quittingNeedsConfirmation(),
        )
    }

    private fun homeActions() = HomeActions(
        onOpenChat = ::openChat,
        onOpenContactProfile = { pk ->
            findNavController().navigate(
                R.id.action_contactListFragment_to_contactProfileFragment,
                bundleOf(CONTACT_PUBLIC_KEY to pk),
            )
        },
        onDeleteContact = { pk -> viewModel.deleteContact(PublicKey(pk)) },
        onOpenRequest = { pk ->
            findNavController().navigate(
                R.id.action_contactListFragment_to_friendRequestFragment,
                bundleOf(FRIEND_REQUEST_PUBLIC_KEY to pk),
            )
        },
        onAcceptRequest = { viewModel.acceptFriendRequest(FriendRequest(it.publicKey, it.message)) },
        onRejectRequest = { viewModel.rejectFriendRequest(FriendRequest(it.publicKey, it.message)) },
        onRestoreRequest = { viewModel.restoreFriendRequest(FriendRequest(it.publicKey, it.message)) },
        onShareTo = { pk ->
            share?.let { viewModel.onShareText(it, PublicKey(pk)) }
            dropShare()
            openChat(pk)
        },
        onDismissShare = ::dropShare,
        onProfile = { findNavController().navigate(R.id.action_contactListFragment_to_userProfileFragment) },
        onAddContact = { findNavController().navigate(R.id.action_contactListFragment_to_addContactFragment) },
        onSettings = { findNavController().navigate(R.id.action_contactListFragment_to_settingsFragment) },
        onExport = { exportDialog = true },
        onDismissExportReminder = viewModel::dismissExportReminder,
        onQuit = {
            viewModel.quitTox()
            activity?.finishAffinity()
        },
        onVpnConnect = {
            viewLifecycleOwner.lifecycleScope.launch { if (!viewModel.connectVpn()) openVpnSettings() }
        },
        onVpnSettings = ::openVpnSettings,
        onOpenGroup = ::openGroup,
        onOpenGroupInfo = { chatId ->
            findNavController().navigate(
                R.id.action_contactListFragment_to_groupInfoFragment,
                bundleOf(GROUP_CHAT_ID to chatId),
            )
        },
        onMuteGroup = viewModel::muteGroup,
        onPinGroup = viewModel::pinGroup,
        onMarkGroupRead = viewModel::markGroupRead,
        onMuteContact = { pk, muted -> viewModel.muteContact(PublicKey(pk), muted) },
        onPinContact = { pk, pinned -> viewModel.pinContact(PublicKey(pk), pinned) },
        onMarkContactRead = { pk -> viewModel.markContactRead(PublicKey(pk)) },
        onCreateGroup = { findNavController().navigate(R.id.action_contactListFragment_to_createGroupFragment) },
        onJoinGroup = { findNavController().navigate(R.id.action_contactListFragment_to_joinGroupFragment) },
        onAcceptGroupInvite = { id, name, password ->
            viewLifecycleOwner.lifecycleScope.launch {
                when (val result = viewModel.acceptGroupInvite(id, name, password)) {
                    is GroupResult.Done -> openGroup(result.value.string())
                    is GroupResult.Failed -> Toast.makeText(
                        requireContext(),
                        getString(R.string.group_invite_failed, groupFailureText(requireContext(), result.failure)),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        },
        onDeclineGroupInvite = { viewModel.declineGroupInvite(it) },
    )

    private fun openGroup(chatId: String) {
        val nav = findNavController()
        if (nav.currentDestination?.id == R.id.contactListFragment) {
            nav.navigate(R.id.action_contactListFragment_to_groupChatFragment, bundleOf(GROUP_CHAT_ID to chatId))
        }
    }

    private fun openVpnSettings() {
        val nav = findNavController()
        if (nav.currentDestination?.id == R.id.contactListFragment) {
            nav.navigate(R.id.action_contactListFragment_to_vpnFragment)
        }
    }

    private fun dropShare() {
        arguments?.remove(ARG_SHARE)
        share = null
    }

    private fun openChat(pk: String) = findNavController().navigate(
        R.id.action_contactListFragment_to_chatFragment,
        bundleOf(CONTACT_PUBLIC_KEY to pk),
    )
}

// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.core.content.getSystemService
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.navigation.navOptions
import im.toxi.app.R
import im.toxi.app.requireStringArg
import im.toxi.app.ui.addcontact.ScanQrCode
import im.toxi.app.ui.addcontact.hasCamera
import im.toxi.app.ui.addcontact.scanQrCode
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.ui.design.rememberAvatarPicture
import im.toxi.app.vmFactory
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import kotlinx.coroutines.launch

class ContactProfileFragment : Fragment() {
    private val viewModel: ContactProfileViewModel by viewModels { vmFactory }
    private val snackbar = SnackbarHostState()

    // The contact's QR code, to compare its key with this contact's.
    private val scanLauncher = registerForActivityResult(ScanQrCode()) { text ->
        if (text != null && viewModel.isToxRunning()) viewModel.checkScanned(text)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        viewModel.publicKey = PublicKey(requireStringArg(CONTACT_PUBLIC_KEY))
        return composeScreen {
            // Restored before the profile was unlocked: onViewCreated leaves the screen.
            if (!viewModel.isToxRunning()) return@composeScreen

            // The contact and whether Toxi itself is connected; null until both were read.
            // Read only while the screen is at least started, not in the background.
            val loaded: Pair<Contact?, Boolean>? by viewModel.profile.collectAsStateWithLifecycle(null)
            val contact = loaded?.first
            val picture = rememberAvatarPicture(contact?.avatarUri.orEmpty())
            val scanResult by viewModel.scanResult.collectAsStateWithLifecycle()
            val camera = hasCamera(requireContext())
            ContactProfileScreen(
                state = when {
                    loaded == null -> ContactProfileState.Loading

                    contact == null -> ContactProfileState.NotFound

                    else -> ContactProfileState.Found(
                        name = contact.name,
                        statusMessage = contact.statusMessage,
                        status = contact.status,
                        connection = contact.connectionStatus,
                        publicKey = contact.publicKey,
                        picture = picture,
                        selfConnected = loaded?.second != false,
                        pushUrlOffered = contact.pushUrlOffered,
                        pushUrlApproved = contact.pushUrlApproved,
                        pushUrlDeclined = contact.pushUrlDeclined,
                        ownPublicKey = viewModel.ownPublicKey,
                        verification = contact.verified,
                        verifiedAt = contact.verifiedAt,
                        scanResult = scanResult,
                    )
                },
                onBack = { requireActivity().onBackPressedDispatcher.onBackPressed() },
                onMessage = ::openChat,
                onCopyKey = ::copyKey,
                onDelete = ::delete,
                pushUrlActions = PushUrlActions(
                    onAgree = viewModel::approvePushUrl,
                    onDecline = viewModel::declinePushUrl,
                    onRemove = viewModel::removeApprovedPushUrl,
                    onAskAgain = viewModel::forgetDeclinedPushUrl,
                ),
                verificationActions = VerificationActions(
                    onConfirm = viewModel::confirmVerified,
                    onScan = if (camera) ({ scanQrCode(scanLauncher) }) else null,
                    onRemove = viewModel::removeVerification,
                    onDismissScanResult = viewModel::dismissScanResult,
                ),
                snackbarState = snackbar,
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // The contact list asks for the password and starts Tox.
        if (!viewModel.isToxRunning()) findNavController().popBackStack(R.id.contactListFragment, false)
    }

    private fun openChat() {
        val navigation = findNavController()
        // Opened from the chat: that chat is one step back.
        if (navigation.previousBackStackEntry?.destination?.id == R.id.chatFragment) {
            navigation.popBackStack()
        } else {
            navigation.navigate(
                R.id.chatFragment,
                bundleOf(CONTACT_PUBLIC_KEY to viewModel.publicKey.string()),
                navOptions { popUpTo(R.id.contactListFragment) },
            )
        }
    }

    private fun copyKey() {
        val clipboard = requireContext().getSystemService<ClipboardManager>() ?: return
        clipboard.setPrimaryClip(
            ClipData.newPlainText(getText(R.string.profiles_public_key), viewModel.publicKey.string()),
        )
        // From Android 13 the system itself shows what was copied.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            val text = getString(R.string.copied)
            viewLifecycleOwner.lifecycleScope.launch { snackbar.showSnackbar(text) }
        }
    }

    private fun delete() {
        viewModel.deleteContact()
        // Neither this profile nor a chat with the contact below it has anything left to show.
        findNavController().popBackStack(R.id.contactListFragment, false)
    }
}

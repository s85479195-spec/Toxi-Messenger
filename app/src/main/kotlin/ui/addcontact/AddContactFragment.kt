// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.navOptions
import im.toxi.app.R
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.domain.tox.ToxID

class AddContactFragment : Fragment() {
    private val viewModel: AddContactViewModel by viewModels { vmFactory }

    private val scanQrLauncher = registerForActivityResult(ScanQrCode()) { toxId ->
        if (toxId != null) viewModel.toxIdField.setTextAndPlaceCursorAtEnd(normalizeToxId(toxId))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!viewModel.isToxRunning() && !viewModel.tryLoadTox()) {
            findNavController().navigateUp()
            return
        }
        viewModel.prefill(
            toxId = normalizeToxId(arguments?.getString("toxId").orEmpty()),
            message = getString(R.string.add_contact_message_default),
        )
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            if (!viewModel.isToxRunning()) return@composeScreen
            val contacts by viewModel.contacts.observeAsState()
            val contactKeys = remember(contacts) { contacts.orEmpty().mapTo(HashSet()) { it.publicKey } }
            val hasCamera = hasCamera(requireContext())
            val addState by viewModel.addState.collectAsStateWithLifecycle()
            // The chat is opened once the contact exists, and only then.
            LaunchedEffect(addState) { (addState as? AddState.Added)?.let { openChat(it.publicKey) } }
            // What Tox said about one Tox ID does not stay under another.
            val refused = (addState as? AddState.Failed)?.takeIf { it.toxId == viewModel.toxIdField.text.toString() }
            AddContactScreen(
                toxId = viewModel.toxIdField,
                message = viewModel.messageField,
                ownPublicKey = viewModel.toxId.toPublicKey().string(),
                contactKeys = contactKeys,
                onScan = if (hasCamera) ({ scanQrCode(scanQrLauncher) }) else null,
                onAdd = ::add,
                adding = addState == AddState.Adding || addState is AddState.Added,
                addError = refused?.let { stringResource(R.string.home_add_contact_refused, it.reason) },
                onBack = {
                    hideKeyboard()
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                },
            )
        }

    private fun add(toxId: String, message: String) {
        hideKeyboard()
        viewModel.addContact(ToxID(toxId), message)
    }

    private fun openChat(publicKey: String) = findNavController().navigate(
        R.id.chatFragment,
        bundleOf(CONTACT_PUBLIC_KEY to publicKey),
        navOptions { popUpTo(R.id.contactListFragment) },
    )

    private fun hideKeyboard() {
        val view = view ?: return
        WindowInsetsControllerCompat(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
    }
}

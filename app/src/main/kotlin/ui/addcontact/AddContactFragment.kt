// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import android.app.Activity.RESULT_OK
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import androidx.navigation.navOptions
import im.toxi.app.R
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.domain.tox.ToxID

class AddContactFragment : Fragment() {
    private val viewModel: AddContactViewModel by viewModels { vmFactory }

    private val scanQrLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode != RESULT_OK) return@registerForActivityResult
        val toxId = it.data?.getStringExtra("SCAN_RESULT") ?: return@registerForActivityResult
        viewModel.toxIdField.setTextAndPlaceCursorAtEnd(normalizeToxId(toxId))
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
            val hasCamera = requireContext().packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
            AddContactScreen(
                toxId = viewModel.toxIdField,
                message = viewModel.messageField,
                ownPublicKey = viewModel.toxId.toPublicKey().string(),
                contactKeys = contactKeys,
                onScan = if (hasCamera) ::scanQr else null,
                onAdd = ::add,
                onBack = {
                    hideKeyboard()
                    requireActivity().onBackPressedDispatcher.onBackPressed()
                },
            )
        }

    private fun add(toxId: String, message: String) {
        val id = ToxID(toxId)
        viewModel.addContact(id, message)
        hideKeyboard()
        findNavController().navigate(
            R.id.chatFragment,
            bundleOf(CONTACT_PUBLIC_KEY to id.toPublicKey().string()),
            navOptions { popUpTo(R.id.contactListFragment) },
        )
    }

    private fun scanQr() {
        try {
            scanQrLauncher.launch(
                Intent("com.google.zxing.client.android.SCAN").apply {
                    putExtra("SCAN_FORMATS", "QR_CODE")
                    putExtra("SCAN_ORIENTATION_LOCKED", false)
                    putExtra("BEEP_ENABLED", false)
                },
            )
        } catch (_: ActivityNotFoundException) {
            val uri = "https://f-droid.org/en/packages/com.google.zxing.client.android/".toUri()
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        }
    }

    private fun hideKeyboard() {
        val view = view ?: return
        WindowInsetsControllerCompat(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
    }
}

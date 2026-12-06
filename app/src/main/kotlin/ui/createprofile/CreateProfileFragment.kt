// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.createprofile

import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.core.vo.User
import kotlinx.coroutines.android.awaitFrame
import kotlinx.coroutines.launch

class CreateProfileFragment : Fragment() {
    private val viewModel: CreateProfileViewModel by viewModels { vmFactory }

    private val importLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult

        Log.i("ProfileFragment", "Importing a profile")
        if (viewModel.import(uri)) findNavController().popBackStack()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            CreateProfileScreen(
                state = viewModel.state,
                onCreate = ::create,
                onImport = { importLauncher.launch(arrayOf("*/*")) },
                onUnlock = { password -> if (viewModel.unlock(password)) findNavController().popBackStack() },
                onDismissUnlock = viewModel::dismissUnlock,
            )
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Without a profile there is nothing to go back to.
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            activity?.finish()
        }
    }

    private fun create(name: String) {
        if (viewModel.state.creating) return
        viewModel.onCreating()

        viewLifecycleOwner.lifecycleScope.launch {
            // Starting Tox blocks this thread for a moment; let the button show that it is working first.
            awaitFrame()
            viewModel.startTox()
            val user = User(
                publicKey = viewModel.publicKey.string(),
                name = name.ifEmpty { getString(R.string.name_default) },
                statusMessage = getString(R.string.status_message_default),
            )
            viewModel.create(user).join()
            findNavController().popBackStack()
        }
    }
}

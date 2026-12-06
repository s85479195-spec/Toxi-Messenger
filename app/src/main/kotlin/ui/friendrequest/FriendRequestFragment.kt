// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.friendrequest

import android.os.Bundle
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.databinding.FragmentFriendRequestBinding
import im.toxi.app.requireStringArg
import im.toxi.app.ui.BaseFragment
import im.toxi.app.vmFactory
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.PublicKey

const val FRIEND_REQUEST_PUBLIC_KEY = "FRIEND_REQUEST_PUBLIC_KEY"

class FriendRequestFragment : BaseFragment<FragmentFriendRequestBinding>(FragmentFriendRequestBinding::inflate) {
    private val vm: FriendRequestViewModel by viewModels { vmFactory }
    private lateinit var friendRequest: FriendRequest

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) = binding.run {
        ViewCompat.setOnApplyWindowInsetsListener(view) { _, compat ->
            val insets = compat.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
            toolbar.updatePadding(left = insets.left, top = insets.top)
            content.updatePadding(left = insets.left, right = insets.right)
            compat
        }

        toolbar.setNavigationIcon(R.drawable.ic_back)
        toolbar.setNavigationOnClickListener {
            requireActivity().onBackPressedDispatcher.onBackPressed()
        }

        vm.byId(PublicKey(requireStringArg(FRIEND_REQUEST_PUBLIC_KEY))).observe(viewLifecycleOwner) {
            friendRequest = it
            from.text = it.publicKey
            message.text = it.message
            reject.isEnabled = true
            accept.isEnabled = true
        }

        accept.setOnClickListener {
            vm.accept(friendRequest)
            findNavController().popBackStack()
        }

        reject.setOnClickListener {
            vm.reject(friendRequest)
            findNavController().popBackStack()
        }
    }
}

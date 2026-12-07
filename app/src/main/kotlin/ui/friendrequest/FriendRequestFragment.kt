// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.friendrequest

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import im.toxi.app.requireStringArg
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.PublicKey

const val FRIEND_REQUEST_PUBLIC_KEY = "FRIEND_REQUEST_PUBLIC_KEY"

class FriendRequestFragment : Fragment() {
    private val vm: FriendRequestViewModel by viewModels { vmFactory }
    private var answered = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            val requests = remember { vm.byId(PublicKey(requireStringArg(FRIEND_REQUEST_PUBLIC_KEY))) }
            // Null until the database has answered, and again once the request is gone.
            val request: FriendRequest? by requests.observeAsState()
            FriendRequestScreen(
                request = request,
                onAccept = { answer { vm.accept(it) } },
                onReject = { answer { vm.reject(it) } },
                onBack = { requireActivity().onBackPressedDispatcher.onBackPressed() },
            )
        }

    /** Answers the request and leaves, once: a second tap would answer again and close the screen below too. */
    private fun answer(how: () -> Unit) {
        if (answered) return
        answered = true
        how()
        findNavController().popBackStack()
    }
}

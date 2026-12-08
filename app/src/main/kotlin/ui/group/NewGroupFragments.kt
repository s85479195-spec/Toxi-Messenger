// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.navOptions
import im.toxi.app.R
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory

/** Opens the chat of the group that was just created or joined, in place of the form. */
private fun Fragment.openGroupChat(chatId: String) = findNavController().navigate(
    R.id.groupChatFragment,
    bundleOf(GROUP_CHAT_ID to chatId),
    navOptions { popUpTo(R.id.contactListFragment) },
)

private fun Fragment.hideKeyboard() {
    val view = view ?: return
    WindowInsetsControllerCompat(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
}

private fun Fragment.back() {
    hideKeyboard()
    requireActivity().onBackPressedDispatcher.onBackPressed()
}

/** The chat is opened once toxcore has the group, and only then. */
@Composable
private fun Fragment.OpenWhenDone(state: NewGroupState) {
    LaunchedEffect(state) { (state as? NewGroupState.Done)?.let { openGroupChat(it.chatId) } }
}

class CreateGroupFragment : Fragment() {
    private val viewModel: NewGroupViewModel by viewModels { vmFactory }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            val state by viewModel.state.collectAsStateWithLifecycle()
            OpenWhenDone(state)
            CreateGroupScreen(
                name = viewModel.name,
                selfName = viewModel.selfName,
                password = viewModel.password,
                privacy = viewModel.privacy,
                onPrivacy = { viewModel.privacy = it },
                onCreate = {
                    hideKeyboard()
                    viewModel.create()
                },
                onBack = { back() },
                working = state == NewGroupState.Working || state is NewGroupState.Done,
                failure = (state as? NewGroupState.Failed)?.failure,
            )
        }
}

class JoinGroupFragment : Fragment() {
    private val viewModel: NewGroupViewModel by viewModels { vmFactory }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            val state by viewModel.state.collectAsStateWithLifecycle()
            OpenWhenDone(state)
            JoinGroupScreen(
                chatId = viewModel.chatId,
                selfName = viewModel.selfName,
                password = viewModel.password,
                onJoin = {
                    hideKeyboard()
                    viewModel.join()
                },
                onBack = { back() },
                working = state == NewGroupState.Working || state is NewGroupState.Done,
                failure = (state as? NewGroupState.Failed)?.failure,
            )
        }
}

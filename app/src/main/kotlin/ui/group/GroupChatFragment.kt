// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.requireStringArg
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupMembership
import im.toxi.core.vo.GroupPeer
import im.toxi.domain.feature.GroupPermissions

private const val TAG = "GroupChatFragment"

class GroupChatFragment : Fragment() {
    private val viewModel: GroupChatViewModel by viewModels { vmFactory }
    private lateinit var chatId: String

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        // Before anything reads the view model: its flows are made for this group.
        chatId = requireStringArg(GROUP_CHAT_ID)
        viewModel.setGroup(ChatId(chatId), arguments?.getString(GROUP_PEER_KEY))
        val actions = actions()

        return composeScreen {
            // Not set until loaded, and null once the group is deleted (onViewCreated leaves the chat then).
            val group: GroupChat? by viewModel.group.observeAsState()
            val peers by viewModel.peers.collectAsStateWithLifecycle()
            val items by viewModel.items.collectAsStateWithLifecycle()
            val privateKey by viewModel.privateTo.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            LaunchedEffect(Unit) {
                viewModel.sendFailures.collect {
                    snackbar.showSnackbar(getString(R.string.group_send_failed, groupFailureText(requireContext(), it)))
                }
            }

            val current = group ?: return@composeScreen
            val peer = privateKey?.let { key -> peers.find { it.publicKey == key } }
            val unnamed = getString(R.string.group_member_unnamed)
            GroupChatScreen(
                state = GroupChatState(
                    chatId = chatId,
                    name = displayNameOf(current) { getString(R.string.group_unnamed, it) },
                    status = statusOf(current),
                    privacy = current.privacy,
                    othersHere = peers.count { it.online && it.publicKey != current.selfPublicKey },
                    items = items,
                    privateTo = privateKey?.let { PrivateTarget(it, peer?.name?.ifBlank { unnamed } ?: unnamed) },
                    sendBlock = sendBlockOf(current, privateKey?.let { peer ?: absentPeer(current, it) }),
                    canWritePrivately = current.membership == GroupMembership.Member &&
                        GroupPermissions.canSendPrivateMessage(current.selfRole),
                    canReconnect = current.membership == GroupMembership.Member && current.selfName.isNotBlank(),
                ),
                input = viewModel.input,
                actions = actions,
                snackbar = snackbar,
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewModel.group.observe(viewLifecycleOwner) { group ->
            if (group == null) {
                Log.i(TAG, "Group ${ChatId(chatId).fingerprint()} is gone, leaving its chat")
                findNavController().popBackStack()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.setActive(true)
    }

    override fun onPause() {
        viewModel.setActive(false)
        super.onPause()
    }

    private fun actions() = GroupChatActions(
        onBack = {
            hideKeyboard()
            requireActivity().onBackPressedDispatcher.onBackPressed()
        },
        onOpenInfo = {
            hideKeyboard()
            findNavController().navigate(
                R.id.action_groupChatFragment_to_groupInfoFragment,
                bundleOf(GROUP_CHAT_ID to chatId),
            )
        },
        onSend = viewModel::send,
        onWritePrivately = { viewModel.writePrivatelyTo(it) },
        onWriteToAll = { viewModel.writePrivatelyTo(null) },
        onReconnect = { password ->
            val selfName = viewModel.group.value?.selfName.orEmpty()
            if (selfName.isNotBlank()) viewModel.reconnect(selfName, password)
        },
        onCopy = { text ->
            val clipboard = requireActivity().getSystemService<ClipboardManager>()!!
            clipboard.setPrimaryClip(ClipData.newPlainText(getText(R.string.message), text))
            Toast.makeText(requireContext(), getText(R.string.copied), Toast.LENGTH_SHORT).show()
        },
        onDelete = viewModel::delete,
        onOpenLink = { uri ->
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "Nothing can open the link: $e")
            }
        },
    )

    private fun hideKeyboard() {
        val view = view ?: return
        WindowInsetsControllerCompat(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
    }
}

/** A member Toxi has no row for (not seen since the start): not there, as far as Toxi knows. */
private fun absentPeer(group: GroupChat, key: String) = GroupPeer(group.chatId, key, online = false)

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.core.content.getSystemService
import androidx.core.os.bundleOf
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.fragment.findNavController
import androidx.navigation.navOptions
import im.toxi.app.R
import im.toxi.app.requireStringArg
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupChat
import im.toxi.core.vo.GroupMembership
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupPermissions
import im.toxi.domain.feature.GroupResult
import kotlinx.coroutines.launch

class GroupInfoFragment : Fragment() {
    private val viewModel: GroupInfoViewModel by viewModels { vmFactory }
    private lateinit var chatId: String

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        chatId = requireStringArg(GROUP_CHAT_ID)
        viewModel.setGroup(ChatId(chatId))

        return composeScreen {
            val group: GroupChat? by viewModel.group.observeAsState()
            val peers by viewModel.peers.collectAsStateWithLifecycle()
            val friends by viewModel.onlineFriends.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            val current = group ?: return@composeScreen
            val status = statusOf(current)
            val member = current.membership == GroupMembership.Member
            val name = displayNameOf(current) { getString(R.string.group_unnamed, it) }

            // Tells of the outcome of an action that toxcore may refuse.
            fun report(action: suspend () -> GroupResult<Unit>, done: String?, failed: (GroupFailure) -> String) {
                scope.launch {
                    when (val result = action()) {
                        is GroupResult.Done -> done?.let { snackbar.showSnackbar(it) }
                        is GroupResult.Failed -> snackbar.showSnackbar(failed(result.failure))
                    }
                }
            }

            GroupInfoScreen(
                state = GroupInfoState(
                    chatId = chatId,
                    name = name,
                    topic = current.topic,
                    status = status,
                    privacy = current.privacy,
                    hasPassword = current.hasPassword,
                    voice = current.voice,
                    selfName = current.selfName,
                    selfRole = current.selfRole,
                    member = member,
                    muted = current.muted,
                    members = memberRows(current, peers, getString(R.string.group_member_unnamed)),
                    canWritePrivately = member && status == GroupStatus.Connected &&
                        GroupPermissions.canSendPrivateMessage(current.selfRole),
                    canInvite = member && (status == GroupStatus.Connected || status == GroupStatus.Connecting),
                    friends = friends,
                ),
                actions = GroupInfoActions(
                    onBack = { requireActivity().onBackPressedDispatcher.onBackPressed() },
                    onCopyChatId = {
                        val clipboard = requireActivity().getSystemService<ClipboardManager>()!!
                        clipboard.setPrimaryClip(ClipData.newPlainText(getText(R.string.group_chat_id), chatId))
                        Toast.makeText(requireContext(), getText(R.string.copied), Toast.LENGTH_SHORT).show()
                    },
                    onShareChatId = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, chatId)
                        startActivity(Intent.createChooser(send, getString(R.string.group_chat_id)))
                    },
                    onSetSelfName = { newName ->
                        report({ viewModel.setSelfName(newName) }, null) { failure ->
                            if (failure == GroupFailure.SendFailed) {
                                getString(R.string.group_self_name_not_sent)
                            } else {
                                getString(R.string.group_self_name_failed, groupFailureText(requireContext(), failure))
                            }
                        }
                    },
                    onMute = viewModel::setMuted,
                    onWritePrivately = { peerKey ->
                        findNavController().navigate(
                            R.id.groupChatFragment,
                            bundleOf(GROUP_CHAT_ID to chatId, GROUP_PEER_KEY to peerKey),
                            navOptions { popUpTo(R.id.contactListFragment) },
                        )
                    },
                    onInvite = { friendKey ->
                        val friend = friends.find { it.publicKey == friendKey }?.name.orEmpty()
                        report({ viewModel.invite(friendKey) }, getString(R.string.group_invite_sent, friend)) {
                            getString(R.string.group_invite_send_failed, friend, groupFailureText(requireContext(), it))
                        }
                    },
                    onLeave = { part ->
                        report({ viewModel.leave(part) }, getString(R.string.group_left, name)) {
                            getString(R.string.group_leave_failed, groupFailureText(requireContext(), it))
                        }
                    },
                    onDelete = {
                        scope.launch {
                            when (val result = viewModel.delete()) {
                                is GroupResult.Done -> findNavController().popBackStack(R.id.contactListFragment, false)
                                is GroupResult.Failed -> snackbar.showSnackbar(
                                    getString(
                                        R.string.group_delete_failed,
                                        groupFailureText(requireContext(), result.failure),
                                    ),
                                )
                            }
                        }
                    },
                ),
                snackbar = snackbar,
            )
        }
    }
}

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
import im.toxi.domain.feature.GroupFailure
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
            val ignored by viewModel.ignored.collectAsStateWithLifecycle()
            val friends by viewModel.onlineFriends.collectAsStateWithLifecycle()
            val snackbar = remember { SnackbarHostState() }
            val scope = rememberCoroutineScope()
            val current = group ?: return@composeScreen
            val state = groupInfoState(
                current,
                peers,
                ignored,
                friends,
                unnamedGroup = { getString(R.string.group_unnamed, it) },
                unnamedMember = getString(R.string.group_member_unnamed),
            )
            val name = state.name

            // Tells of the outcome of an action that toxcore may refuse.
            fun report(action: suspend () -> GroupResult<Unit>, done: String?, failed: (GroupFailure) -> String) {
                scope.launch {
                    when (val result = action()) {
                        is GroupResult.Done -> done?.let { snackbar.showSnackbar(it) }
                        is GroupResult.Failed -> snackbar.showSnackbar(failed(result.failure))
                    }
                }
            }

            // For a change to the group or one of its members: nothing to say when it worked but [done].
            fun change(action: suspend () -> GroupResult<Unit>, done: String? = null) =
                report(action, done) { groupChangeFailedText(requireContext(), it) }

            fun memberName(key: String) = state.members.find { it.publicKey == key }?.name.orEmpty()

            GroupInfoScreen(
                state = state,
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
                    onSetRole = { peerKey, role ->
                        val member = memberName(peerKey)
                        change({ viewModel.setRole(peerKey, role) }, roleSetRes(role)?.let { getString(it, member) })
                    },
                    onKick = { peerKey ->
                        val member = memberName(peerKey)
                        change({ viewModel.kick(peerKey) }, getString(R.string.group_kicked, member))
                    },
                    onSetIgnored = { peerKey, ignore ->
                        val member = memberName(peerKey)
                        val done = getString(if (ignore) R.string.group_ignored else R.string.group_unignored, member)
                        change({ viewModel.setIgnored(peerKey, ignore) }, done)
                    },
                    onSetTopic = { topic -> change({ viewModel.setTopic(topic) }) },
                    onSetTopicLock = { locked -> change({ viewModel.setTopicLock(locked) }) },
                    onSetVoice = { voice -> change({ viewModel.setVoice(voice) }) },
                    onSetPrivacy = { privacy -> change({ viewModel.setPrivacy(privacy) }) },
                    onSetPassword = { password ->
                        val done = getString(
                            if (password == null) R.string.group_password_removed else R.string.group_password_saved,
                        )
                        report({ viewModel.setPassword(password) }, done) {
                            groupPasswordFailedText(requireContext(), it)
                        }
                    },
                    onSetPeerLimit = { limit -> change({ viewModel.setPeerLimit(limit) }) },
                    onDisconnect = { change({ viewModel.disconnect() }) },
                    onReconnect = { change({ viewModel.reconnect() }) },
                ),
                snackbar = snackbar,
            )
        }
    }
}

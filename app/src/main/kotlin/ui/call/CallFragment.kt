// SPDX-FileCopyrightText: 2021-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.call

import android.Manifest
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.asLiveData
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.hasPermission
import im.toxi.app.requireStringArg
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.CallState

private const val PERMISSION = Manifest.permission.RECORD_AUDIO

class CallFragment : Fragment() {
    private val vm: CallViewModel by viewModels { vmFactory }

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            vm.startSendingAudio()
        } else {
            Toast.makeText(requireContext(), getString(R.string.call_mic_permission_needed), Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        // Before the first composition: the contact is looked up by this key.
        vm.setActiveContact(PublicKey(requireStringArg(CONTACT_PUBLIC_KEY)))
        return composeScreen {
            val contact: Contact? by vm.contact.observeAsState()
            val sendingAudio by vm.sendingAudio.collectAsState()
            // The audio route is not observable; it changes only through the switch on this screen.
            var speakerphoneOn by remember { mutableStateOf(vm.speakerphoneOn) }
            CallScreen(
                contact = contact,
                sendingAudio = sendingAudio,
                speakerphoneOn = speakerphoneOn,
                onToggleMicrophone = ::toggleMicrophone,
                onToggleSpeakerphone = {
                    vm.toggleSpeakerphone()
                    speakerphoneOn = vm.speakerphoneOn
                },
                onEndCall = {
                    vm.endCall()
                    findNavController().popBackStack()
                },
                onBackToChat = { findNavController().popBackStack() },
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Coming back to a running call (from the notification, or after a rotation) must not start it again.
        if (vm.inCall.value !is CallState.InCall) {
            vm.startCall()
            if (requireContext().hasPermission(PERMISSION)) {
                vm.startSendingAudio()
            }
        }

        vm.inCall.asLiveData().observe(viewLifecycleOwner) { inCall ->
            if (inCall == CallState.NotInCall) {
                findNavController().popBackStack()
            }
        }
    }

    private fun toggleMicrophone() {
        if (vm.sendingAudio.value) {
            vm.stopSendingAudio()
        } else if (requireContext().hasPermission(PERMISSION)) {
            vm.startSendingAudio()
        } else {
            requestPermissionLauncher.launch(PERMISSION)
        }
    }
}

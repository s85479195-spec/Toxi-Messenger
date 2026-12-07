// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.vpn

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.SnackbarHostState
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import im.toxi.app.R
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import kotlinx.coroutines.launch

/** The VPN settings, reached from the settings and from the home screen while Tox is paused. */
class VpnFragment : Fragment() {
    private val vm: VpnViewModel by viewModels { vmFactory }
    private val snackbar = SnackbarHostState()

    // .ovpn has no MIME type that file managers agree on, so every file can be picked; what is not a
    // profile is refused after reading.
    private val pickProfile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.inspect(uri)
    }

    // Whatever the answer in OpenVPN for Android was: asking it again shows what is true now.
    private val askConsent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        vm.watch()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            VpnScreen(state = vm.state, actions = actions, snackbarState = snackbar)
        }.apply { id = R.id.vpn_screen }

    override fun onStart() {
        super.onStart()
        // Also when coming back from the store or from OpenVPN for Android.
        vm.watch()
    }

    override fun onStop() {
        vm.unwatch()
        super.onStop()
    }

    private val actions = VpnActions(
        onBack = { findNavController().popBackStack() },
        onVpnOnly = { vm.setVpnOnly(it) },
        onConsent = {
            (vm.state.openVpn as? OpenVpnUi.NeedsConsent)?.let { consent ->
                open(consent.ask) { intent -> askConsent.launch(intent) }
            }
        },
        onRetry = { vm.watch() },
        onImport = { pickProfile.launch(arrayOf("*/*")) },
        onConfirmImport = { vm.confirmImport() },
        onDismissImport = { vm.dismissImport() },
        onChooseProfile = { vm.chooseProfile() },
        onProfileChosen = { vm.onProfileChosen(it) },
        onConnect = { vm.connect() },
        onDisconnect = { vm.disconnect() },
        onSystemSettings = { open(Intent(Settings.ACTION_VPN_SETTINGS)) { intent -> startActivity(intent) } },
        onNoticeShown = { vm.noticeShown() },
    )

    private fun open(intent: Intent, start: (Intent) -> Unit) = try {
        start(intent)
    } catch (_: ActivityNotFoundException) {
        say(R.string.vpn_system_settings_missing)
    } catch (_: SecurityException) {
        say(R.string.vpn_system_settings_missing)
    }

    private fun say(text: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(getString(text))
        }
    }
}

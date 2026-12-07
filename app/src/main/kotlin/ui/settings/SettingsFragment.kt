// SPDX-FileCopyrightText: 2019-2024 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.activity.addCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.SnackbarHostState
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import im.toxi.app.BuildConfig
import im.toxi.app.R
import im.toxi.app.settings.BootstrapNodeSource
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import kotlinx.coroutines.launch

class SettingsFragment : Fragment() {
    private val vm: SettingsViewModel by viewModels { vmFactory }
    private val snackbar = SnackbarHostState()

    private val importNodesLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importNodes(uri)
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            SettingsScreen(
                state = vm.state.copy(
                    version = getString(R.string.version_display, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                ),
                actions = actions,
                snackbarState = snackbar,
            )
        }.apply { id = R.id.settings_screen }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // Leaving applies the settings: Tox restarts first if the network settings changed.
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner) {
            if (vm.state.proxyStatus == ProxyStatus.Good) vm.commit() else say(R.string.warn_proxy_broken)
        }

        // Only said once the profile with the new NoSpam is on disk.
        viewLifecycleOwner.lifecycleScope.launch {
            vm.nospamSaved.collect { say(R.string.saved) }
        }

        vm.committed.observe(viewLifecycleOwner) { committed ->
            if (committed) findNavController().popBackStack()
        }
    }

    private val actions = SettingsActions(
        onBack = {
            WindowInsetsControllerCompat(requireActivity().window, requireView()).hide(WindowInsetsCompat.Type.ime())
            requireActivity().onBackPressedDispatcher.onBackPressed()
        },
        onTheme = { vm.setTheme(it) },
        // The accent is part of the activity's theme, so the activity starts again with it.
        onAccent = { if (vm.setAccent(it)) requireActivity().recreate() },
        onAppIcon = { if (vm.setAppIcon(it)) say(R.string.pref_app_icon_changed) },
        isCurrentPassword = { vm.isCurrentPassword(it) },
        onPassword = { if (vm.setPassword(it)) say(R.string.password_updated) },
        // "Saved" is said from nospamSaved, once the profile is written.
        onNospam = { vm.setNospam(it) },
        onDisableScreenshots = { disable ->
            vm.setDisableScreenshots(disable)
            val window = requireActivity().window
            if (disable) {
                window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        },
        onRemoveMetadata = { vm.setRemoveMetadata(it) },
        onAnonymiseFileNames = { vm.setAnonymiseFileNames(it) },
        onSendTyping = { vm.setSendTyping(it) },
        onAutoAway = { vm.setAutoAwayEnabled(it) },
        onAutoAwaySeconds = { vm.setAutoAwaySeconds(it) },
        onFtAutoAccept = { vm.setFtAutoAccept(it) },
        onConfirmCalling = { vm.setConfirmCalling(it) },
        onRunAtStartup = { vm.setRunAtStartup(it) },
        onConfirmQuitting = { vm.setConfirmQuitting(it) },
        onUdp = { vm.setUdpEnabled(it) },
        onProxyType = { vm.setProxyType(it) },
        onProxyAddress = { vm.setProxyAddress(it) },
        onProxyPort = { vm.setProxyPort(it) },
        onBuiltInNodes = { vm.setBootstrapNodeSource(BootstrapNodeSource.BuiltIn) },
        onImportNodes = { importNodesLauncher.launch(arrayOf("application/json")) },
        onLicenses = {
            // Twice in a row (a double tap) the second call would find the licences already in front.
            val nav = findNavController()
            if (nav.currentDestination?.id == R.id.settingsFragment) {
                nav.navigate(R.id.action_settingsFragment_to_licensesFragment)
            }
        },
        onVpn = {
            val nav = findNavController()
            if (nav.currentDestination?.id == R.id.settingsFragment) {
                nav.navigate(R.id.action_settingsFragment_to_vpnFragment)
            }
        },
    )

    private fun say(@StringRes text: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(getString(text))
        }
    }
}

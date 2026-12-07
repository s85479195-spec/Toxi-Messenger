// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.navigation.fragment.findNavController
import im.toxi.app.BuildConfig
import im.toxi.app.R
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory

/** The open-source licences, reached from the settings. */
class LicensesFragment : Fragment() {
    private val vm: LicensesViewModel by viewModels { vmFactory }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            LicensesScreen(
                state = vm.state.copy(sourceUrl = BuildConfig.SOURCE_URL),
                onBack = { findNavController().popBackStack() },
                onLoad = vm::load,
            )
            // With an id the open component and the scroll position survive the activity being recreated.
        }.apply { id = R.id.licenses_screen }
}

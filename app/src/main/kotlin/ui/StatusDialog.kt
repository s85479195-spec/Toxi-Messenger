// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.TransitionDrawable
import android.os.Bundle
import android.view.Window
import androidx.core.graphics.drawable.toDrawable
import im.toxi.app.R
import im.toxi.app.databinding.DialogStatusBinding
import im.toxi.core.vo.UserStatus
import im.toxi.domain.feature.UserManager
import javax.inject.Inject

private const val TRANSITION_TIME = 250

class StatusDialog(
    ctx: Context,
    private var activeStatus: UserStatus,
    private val setStatusFunc: (UserStatus) -> Unit,
) : Dialog(ctx, R.style.DialogSlideAnimation) {
    @Inject
    lateinit var userManager: UserManager

    private lateinit var binding: DialogStatusBinding

    private fun viewByStatus(status: UserStatus): TransitionDrawable = when (status) {
        UserStatus.None -> binding.statusAvailable.background as TransitionDrawable
        UserStatus.Away -> binding.statusAway.background as TransitionDrawable
        UserStatus.Busy -> binding.statusBusy.background as TransitionDrawable
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        binding = DialogStatusBinding.inflate(layoutInflater)
        setContentView(binding.root)
        window?.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())

        selectStatus(activeStatus)
        binding.run {
            statusAvailable.setOnClickListener { selectStatus(UserStatus.None) }
            statusAway.setOnClickListener { selectStatus(UserStatus.Away) }
            statusBusy.setOnClickListener { selectStatus(UserStatus.Busy) }

            cancel.setOnClickListener { dismiss() }
            confirm.setOnClickListener {
                setStatusFunc(activeStatus)
                dismiss()
            }
        }
    }

    private fun selectStatus(status: UserStatus) {
        viewByStatus(activeStatus).reverseTransition(TRANSITION_TIME)
        activeStatus = status
        viewByStatus(activeStatus).startTransition(TRANSITION_TIME)
    }
}

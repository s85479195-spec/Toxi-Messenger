// SPDX-FileCopyrightText: 2020 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.userprofile

import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import im.toxi.core.vo.User
import im.toxi.core.vo.UserStatus
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import javax.inject.Inject

class UserProfileViewModel @Inject constructor(private val userManager: UserManager, private val tox: Tox) :
    ViewModel() {
    val publicKey by lazy { tox.publicKey }
    val toxId by lazy { tox.toxId }

    // Lazy, because the key can only be read while Tox is running; see isToxRunning.
    val user: LiveData<User?> by lazy { userManager.get(publicKey).asLiveData() }

    /** False when the screen was restored before the profile was unlocked; nothing else here may be used then. */
    fun isToxRunning() = tox.started

    fun setName(name: String) = userManager.setName(name)
    fun setStatusMessage(statusMessage: String) = userManager.setStatusMessage(statusMessage)
    fun setStatus(status: UserStatus) = userManager.setStatus(status)
}

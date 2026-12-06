// SPDX-FileCopyrightText: 2020 aTox contributors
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
    val user: LiveData<User> = userManager.get(publicKey).asLiveData()

    fun setName(name: String) = userManager.setName(name)
    fun setStatusMessage(statusMessage: String) = userManager.setStatusMessage(statusMessage)
    fun setStatus(status: UserStatus) = userManager.setStatus(status)
}

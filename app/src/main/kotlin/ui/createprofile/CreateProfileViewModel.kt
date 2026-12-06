// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.createprofile

import android.content.ContentResolver
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import im.toxi.app.settings.Settings
import im.toxi.app.tox.ToxStarter
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.User
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import java.io.IOException
import javax.inject.Inject

class CreateProfileViewModel @Inject constructor(
    private val resolver: ContentResolver,
    private val userManager: UserManager,
    private val tox: Tox,
    private val toxStarter: ToxStarter,
    private val settings: Settings,
) : ViewModel() {
    /** The icon variant that matches the accent colour. */
    val logo: Int get() = settings.accent.icon

    val publicKey: PublicKey by lazy { tox.publicKey }

    fun startTox(save: ByteArray? = null, password: String? = null): ToxSaveStatus = toxStarter.startTox(save, password)
    fun tryImportToxSave(uri: Uri): ByteArray? = resolver.openInputStream(uri)?.use { it.readBytes() }
    fun create(user: User) = userManager.create(user)
    fun verifyUserExists(publicKey: PublicKey) = userManager.verifyExists(publicKey)

    /** What the screen shows; kept here so it survives a rotation. */
    var state by mutableStateOf(CreateProfileState())
        private set

    // An imported, encrypted save that waits for its password.
    private var pendingSave: ByteArray? = null

    fun onCreating() {
        state = state.copy(creating = true, importError = null)
    }

    /** Imports the Tox save behind [uri]. True when the profile is now running. */
    fun import(uri: Uri): Boolean {
        val save = try {
            tryImportToxSave(uri)
        } catch (e: IOException) {
            state = state.copy(importError = e.message ?: e.javaClass.simpleName)
            return false
        } ?: return false
        return start(save, null)
    }

    /** Tries [password] on the encrypted save that [import] found. True when the profile is now running. */
    fun unlock(password: String): Boolean = pendingSave?.let { start(it, password) } ?: false

    fun dismissUnlock() {
        pendingSave = null
        state = state.copy(askPassword = false, wrongPassword = false)
    }

    private fun start(save: ByteArray, password: String?): Boolean {
        val status = startTox(save, password)
        when {
            status == ToxSaveStatus.Ok -> {
                pendingSave = null
                verifyUserExists(publicKey)
                state = CreateProfileState()
            }
            // Any failure with a password is treated as a wrong password, so the user can try again.
            status == ToxSaveStatus.Encrypted || password != null -> {
                pendingSave = save
                state = state.copy(askPassword = true, wrongPassword = password != null, importError = null)
            }
            else -> {
                pendingSave = null
                state = state.copy(askPassword = false, wrongPassword = false, importError = status.name)
            }
        }
        return status == ToxSaveStatus.Ok
    }
}

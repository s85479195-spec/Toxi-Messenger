// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.createprofile

import android.content.ContentResolver
import android.net.Uri
import androidx.lifecycle.ViewModel
import im.toxi.app.settings.Settings
import im.toxi.app.tox.ToxStarter
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.User
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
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
}

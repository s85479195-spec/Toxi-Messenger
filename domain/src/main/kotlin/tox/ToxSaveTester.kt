// SPDX-FileCopyrightText: 2020-2021 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import im.tox.tox4j.core.exceptions.ToxNewException
import im.tox.tox4j.impl.jni.ToxCoreImpl
import im.tox.tox4j.impl.jni.ToxCryptoImpl

enum class ToxSaveStatus {
    Ok,
    BadFormat,
    Encrypted,
    OutOfMemory,
    Null,
    PortAlloc,
    BadProxyHost,
    BadProxyPort,
    BadProxyType,
    ProxyNotFound,
    SaveNotFound,

    /** The profile is protected by this device, and this device cannot open it (see [DeviceKeyProblem]). */
    DeviceKeyUnavailable,
}

fun testToxSave(options: SaveOptions, password: String?): ToxSaveStatus = try {
    val toxOptions = if (password == null) {
        options.toToxOptions()
    } else {
        val saveData = checkNotNull(options.saveData) { "An encrypted profile needs save data" }
        val salt = ToxCryptoImpl.getSalt(saveData)
        val decrypted = ToxCryptoImpl.passKeyDeriveWithSalt(password.toByteArray(), salt).use { passkey ->
            ToxCryptoImpl.decrypt(passkey, saveData)
        }
        options.copy(saveData = decrypted).toToxOptions()
    }
    val t = ToxCoreImpl(toxOptions)
    t.close()
    ToxSaveStatus.Ok
} catch (e: ToxNewException) {
    when (e.code as ToxNewException.Code) {
        ToxNewException.Code.LOAD_BAD_FORMAT -> ToxSaveStatus.BadFormat
        ToxNewException.Code.LOAD_ENCRYPTED -> ToxSaveStatus.Encrypted
        ToxNewException.Code.MALLOC -> ToxSaveStatus.OutOfMemory
        ToxNewException.Code.NULL -> ToxSaveStatus.Null
        ToxNewException.Code.PORT_ALLOC -> ToxSaveStatus.PortAlloc
        ToxNewException.Code.PROXY_BAD_HOST -> ToxSaveStatus.BadProxyHost
        ToxNewException.Code.PROXY_BAD_PORT -> ToxSaveStatus.BadProxyPort
        ToxNewException.Code.PROXY_BAD_TYPE -> ToxSaveStatus.BadProxyType
        ToxNewException.Code.PROXY_NOT_FOUND -> ToxSaveStatus.ProxyNotFound
    }
}

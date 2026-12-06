// SPDX-FileCopyrightText: 2019-2024 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import im.tox.tox4j.core.data.ToxPort
import im.tox.tox4j.core.enums.ToxConnection
import im.tox.tox4j.core.enums.ToxFileKind
import im.tox.tox4j.core.enums.ToxMessageType
import im.tox.tox4j.core.enums.ToxUserStatus
import im.tox.tox4j.core.exceptions.ToxNewException
import im.tox.tox4j.core.options.ProxyOptions
import im.tox.tox4j.core.options.SavedataOptions
import im.tox.tox4j.core.options.ToxOptions
import ltd.evilcorp.core.vo.ConnectionStatus
import ltd.evilcorp.core.vo.FileKind
import ltd.evilcorp.core.vo.MessageType
import ltd.evilcorp.core.vo.UserStatus

fun String.hexToBytes(): ByteArray = chunked(2).map { it.uppercase().toInt(radix = 16).toByte() }.toByteArray()
fun ByteArray.bytesToHex(): String = this.joinToString("") { "%02X".format(it) }
fun ToxUserStatus.toUserStatus(): UserStatus = UserStatus.entries[this.ordinal]
fun ToxConnection.toConnectionStatus(): ConnectionStatus = ConnectionStatus.entries[this.ordinal]
fun ToxMessageType.toMessageType(): MessageType = MessageType.entries[this.ordinal]

// Same settings as with tox4j 0.2: IPv6 (unless turned off) and LAN discovery on,
// toxcore's default UDP port range (start and end 0) and no local TCP relay (TCP port 0).
fun SaveOptions.toToxOptions(): ToxOptions = ToxOptions(
    ipv6Enabled = ipv6Enabled,
    udpEnabled = udpEnabled,
    localDiscoveryEnabled = true,
    proxy = when (proxyType) {
        ProxyType.None -> ProxyOptions.None
        ProxyType.HTTP -> ProxyOptions.Http(proxyAddress, proxyPort.toProxyPort())
        ProxyType.SOCKS5 -> ProxyOptions.Socks5(proxyAddress, proxyPort.toProxyPort())
    },
    startPort = ToxPort(0),
    endPort = ToxPort(0),
    tcpPort = ToxPort(0),
    savedata = if (saveData == null) SavedataOptions.None else SavedataOptions.ToxSave(saveData),
)

// toxcore reports a bad proxy port when creating the instance; keep reporting it
// that way instead of failing earlier with an IllegalArgumentException.
private fun Int.toProxyPort(): ToxPort =
    if (this in 1..0xFFFF) ToxPort(this) else throw ToxNewException(ToxNewException.Code.PROXY_BAD_PORT)

fun UserStatus.toToxType(): ToxUserStatus = when (this) {
    UserStatus.None -> ToxUserStatus.NONE
    UserStatus.Away -> ToxUserStatus.AWAY
    UserStatus.Busy -> ToxUserStatus.BUSY
}

fun MessageType.toToxType(): ToxMessageType = when (this) {
    MessageType.Normal -> ToxMessageType.NORMAL
    MessageType.Action -> ToxMessageType.ACTION
    MessageType.FileTransfer -> throw Exception("File transfer message type doesn't exist in Tox")
}

fun FileKind.toToxtype(): Int = when (this) {
    FileKind.Avatar -> ToxFileKind.AVATAR
    FileKind.Data -> ToxFileKind.DATA
}

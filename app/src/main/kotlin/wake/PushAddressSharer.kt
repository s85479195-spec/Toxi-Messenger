// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.util.Log
import im.tox.tox4j.core.exceptions.ToxFriendByPublicKeyException
import im.toxi.core.repository.ContactRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.CustomPacketError
import im.toxi.domain.tox.Tox
import im.toxi.domain.wake.MAX_PUSH_URL_BYTES
import im.toxi.domain.wake.PUSH_URL_PACKET_ID
import im.toxi.domain.wake.pushUrlProblem
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val TAG = "PushAddressSharer"

/** What a contact who is online gets of this device's push address. */
sealed interface ShareAction {
    /** Packet 181 with the address. */
    data class Send(val url: String) : ShareAction {
        // Whoever has the address can wake the device: it is not printed by accident.
        override fun toString() = "Send"
    }

    /** The empty packet 181: forget the address you have. */
    data object Withdraw : ShareAction

    /** Nothing to say. */
    data object Nothing : ShareAction
}

/**
 * What a contact who is online gets: the address while wake-up via UnifiedPush is on and there is an https
 * address, every time they come online (as TRIfA does); otherwise the withdrawal, if they may [hold] an
 * address; otherwise nothing.
 */
fun decideShare(reachability: Reachability, endpoint: String?, hold: Boolean): ShareAction = when {
    reachability == Reachability.UnifiedPush && endpoint != null && pushUrlProblem(endpoint) == null ->
        ShareAction.Send(endpoint)
    hold -> ShareAction.Withdraw
    else -> ShareAction.Nothing
}

/**
 * TRIfA's packet 181 (GEMP): the id, then [url] in UTF-8, at most [MAX_PUSH_URL_BYTES] bytes. Without a URL
 * it is the one byte that withdraws an address.
 */
fun pushAddressPacket(url: String?): ByteArray {
    val bytes = url?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
    require(bytes.size <= MAX_PUSH_URL_BYTES) { "A push address has at most $MAX_PUSH_URL_BYTES bytes" }
    return byteArrayOf(PUSH_URL_PACKET_ID.toByte()) + bytes
}

/**
 * Gives contacts this device's push address, and takes it back (T5 part 2). Only contacts who are online can
 * be sent a packet; each one is sent the address whenever they come online, and once it is withdrawn, the
 * empty packet the next time they are online, after which Toxi forgets that they had it.
 *
 * Nothing here is logged with the address; the log names the contact by its fingerprint and the outcome.
 */
@Singleton
class PushAddressSharer @Inject constructor(
    private val scope: CoroutineScope,
    private val tox: Tox,
    private val contacts: ContactRepository,
    private val store: WakeUpStore,
) {
    /** From toxcore's callback: a contact's connection changed. Does the sending in the background. */
    fun onFriendConnection(publicKey: String, status: ConnectionStatus) {
        if (status == ConnectionStatus.None) return
        scope.launch { shareWith(publicKey) }
    }

    /** After the address changed or was taken back: tells every contact who is online now. */
    fun shareWithOnlineFriends() {
        scope.launch {
            if (!tox.started) return@launch
            contacts.getAll().first()
                .filter { it.connectionStatus != ConnectionStatus.None }
                .forEach { shareWith(it.publicKey) }
        }
    }

    /** Sends [publicKey] what [decideShare] says. Returns what toxcore answered, or null if nothing was sent. */
    internal fun shareWith(publicKey: String): CustomPacketError? {
        if (!tox.started) return null
        val action = decideShare(store.reachability, store.endpoint, publicKey in store.holders)
        val packet = when (action) {
            is ShareAction.Send -> pushAddressPacket(action.url)
            ShareAction.Withdraw -> pushAddressPacket(null)
            ShareAction.Nothing -> return null
        }
        val result = try {
            tox.sendLosslessPacket(PublicKey(publicKey), packet)
        } catch (e: ToxFriendByPublicKeyException) {
            Log.w(TAG, "No friend ${PublicKey(publicKey).fingerprint()}: ${e.code}")
            CustomPacketError.FriendNotFound
        } catch (e: IllegalStateException) {
            // Tox stopped in between.
            Log.w(TAG, "Not sent to ${PublicKey(publicKey).fingerprint()}: ${e.javaClass.simpleName}")
            return null
        }
        when {
            result == CustomPacketError.Success && action is ShareAction.Send -> store.addHolder(publicKey)
            result == CustomPacketError.Success -> store.removeHolder(publicKey)
            // No such friend any more: there is no one left to tell.
            result == CustomPacketError.FriendNotFound -> store.removeHolder(publicKey)
        }
        Log.i(TAG, "Push address to ${PublicKey(publicKey).fingerprint()}: $action -> $result")
        return result
    }
}

// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import android.util.Log
import im.tox.tox4j.av.callbacks.ToxAvEventListener
import im.tox.tox4j.av.data.ToxAvBitRate
import im.tox.tox4j.av.data.ToxAvChannels
import im.tox.tox4j.av.data.ToxAvHeight
import im.tox.tox4j.av.data.ToxAvSamplingRate
import im.tox.tox4j.av.data.ToxAvWidth
import im.tox.tox4j.core.data.ToxFriendNumber
import javax.inject.Inject
import ltd.evilcorp.core.vo.PublicKey

typealias CallHandler = (pk: String, audioEnabled: Boolean, videoEnabled: Boolean) -> Unit

/** [callState] is a bit set of the flags in [im.tox.tox4j.av.enums.ToxAvFriendCallState]. */
typealias CallStateHandler = (pk: String, callState: Int) -> Unit
typealias VideoBitRateHandler = (pk: String, bitRate: Int) -> Unit
typealias VideoReceiveFrameHandler = (
    pk: String,
    width: Int,
    height: Int,
    y: ByteArray,
    u: ByteArray,
    v: ByteArray,
    yStride: Int,
    uStride: Int,
    vStride: Int,
) -> Unit

typealias AudioReceiveFrameHandler = (pk: String, pcm: ShortArray, channels: Int, samplingRate: Int) -> Unit
typealias AudioBitRateHandler = (pk: String, bitRate: Int) -> Unit

private const val TAG = "ToxAvEventListener"

class ToxAvEventListener @Inject constructor() : ToxAvEventListener<Unit> {
    private val friendKeys = FriendKeyMapping()

    var contactMapping: List<Pair<PublicKey, Int>> = listOf()
        set(value) {
            field = value
            friendKeys.update(value)
        }

    /** Called instead of crashing when toxav reports an event for a friend number we don't know. */
    var unknownFriendHandler: UnknownFriendHandler = { friendNo ->
        Log.w(TAG, "Dropping AV event for unknown friend number $friendNo")
    }

    var callHandler: CallHandler = { _, _, _ -> }
    var callStateHandler: CallStateHandler = { _, _ -> }
    var videoBitRateHandler: VideoBitRateHandler = { _, _ -> }
    var videoReceiveFrameHandler: VideoReceiveFrameHandler = { _, _, _, _, _, _, _, _, _ -> }
    var audioReceiveFrameHandler: AudioReceiveFrameHandler = { _, _, _, _ -> }
    var audioBitRateHandler: AudioBitRateHandler = { _, _ -> }

    private inline fun withKey(friend: ToxFriendNumber, dispatch: (publicKey: String) -> Unit) {
        val publicKey = friendKeys.keyFor(friend.value)
        if (publicKey == null) {
            unknownFriendHandler(friend.value)
        } else {
            dispatch(publicKey)
        }
    }

    override fun call(friendNumber: ToxFriendNumber, audioEnabled: Boolean, videoEnabled: Boolean, state: Unit) =
        withKey(friendNumber) { callHandler(it, audioEnabled, videoEnabled) }

    override fun videoBitRate(friendNumber: ToxFriendNumber, videoBitRate: ToxAvBitRate, state: Unit) =
        withKey(friendNumber) { videoBitRateHandler(it, videoBitRate.value) }

    override fun videoReceiveFrame(
        friendNumber: ToxFriendNumber,
        width: ToxAvWidth,
        height: ToxAvHeight,
        y: ByteArray,
        u: ByteArray,
        v: ByteArray,
        ystride: Int,
        ustride: Int,
        vstride: Int,
        state: Unit,
    ) = withKey(friendNumber) {
        videoReceiveFrameHandler(
            it,
            width.value, height.value,
            y, u, v,
            ystride, ustride, vstride,
        )
    }

    override fun callState(friendNumber: ToxFriendNumber, callState: Int, state: Unit) =
        withKey(friendNumber) { callStateHandler(it, callState) }

    override fun audioReceiveFrame(
        friendNumber: ToxFriendNumber,
        pcm: ShortArray,
        sampleCount: Long,
        channels: ToxAvChannels,
        samplingRate: ToxAvSamplingRate,
        state: Unit,
    ) = withKey(friendNumber) { audioReceiveFrameHandler(it, pcm, channels.value.toInt(), samplingRate.value) }

    override fun audioBitRate(friendNumber: ToxFriendNumber, audioBitRate: ToxAvBitRate, state: Unit) =
        withKey(friendNumber) { audioBitRateHandler(it, audioBitRate.value) }
}

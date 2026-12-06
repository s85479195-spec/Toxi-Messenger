// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import android.util.Log
import im.tox.tox4j.av.callbacks.ToxAvEventListener
import im.tox.tox4j.av.enums.ToxavFriendCallState
import java.util.EnumSet
import javax.inject.Inject
import ltd.evilcorp.core.vo.PublicKey
import scala.Option
import scala.Tuple3

typealias CallHandler = (pk: String, audioEnabled: Boolean, videoEnabled: Boolean) -> Unit
typealias CallStateHandler = (pk: String, callState: EnumSet<ToxavFriendCallState>) -> Unit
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

    private inline fun withKey(friendNo: Int, dispatch: (publicKey: String) -> Unit) {
        val publicKey = friendKeys.keyFor(friendNo)
        if (publicKey == null) {
            unknownFriendHandler(friendNo)
        } else {
            dispatch(publicKey)
        }
    }

    override fun call(friendNo: Int, audioEnabled: Boolean, videoEnabled: Boolean, s: Unit?) =
        withKey(friendNo) { callHandler(it, audioEnabled, videoEnabled) }

    override fun videoBitRate(friendNo: Int, bitRate: Int, s: Unit?) =
        withKey(friendNo) { videoBitRateHandler(it, bitRate) }

    override fun videoFrameCachedYUV(
        height: Int,
        yStride: Int,
        uStride: Int,
        vStride: Int,
    ): Option<Tuple3<ByteArray, ByteArray, ByteArray>> = Option.empty()

    override fun videoReceiveFrame(
        friendNo: Int,
        width: Int,
        height: Int,
        y: ByteArray,
        u: ByteArray,
        v: ByteArray,
        yStride: Int,
        uStride: Int,
        vStride: Int,
        s: Unit?,
    ) = withKey(friendNo) {
        videoReceiveFrameHandler(
            it,
            width, height,
            y, u, v,
            yStride, uStride, vStride,
        )
    }

    override fun callState(friendNo: Int, callState: EnumSet<ToxavFriendCallState>, s: Unit?) =
        withKey(friendNo) { callStateHandler(it, callState) }

    override fun audioReceiveFrame(friendNo: Int, pcm: ShortArray, channels: Int, samplingRate: Int, s: Unit?) =
        withKey(friendNo) { audioReceiveFrameHandler(it, pcm, channels, samplingRate) }

    override fun audioBitRate(friendNo: Int, bitRate: Int, s: Unit?) =
        withKey(friendNo) { audioBitRateHandler(it, bitRate) }
}

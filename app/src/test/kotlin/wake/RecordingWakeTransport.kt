// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import java.net.Proxy
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/** A transport that writes down each call instead of making it, and answers with [result]. */
class RecordingWakeTransport : WakeTransport {
    val calls = CopyOnWriteArrayList<Pair<URL, Proxy>>()

    @Volatile
    var result: WakeResult = WakeResult.Answered(200)

    override suspend fun post(url: URL, proxy: Proxy): WakeResult {
        calls += url to proxy
        return result
    }
}

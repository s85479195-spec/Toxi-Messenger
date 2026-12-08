// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.app.Activity
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The connector as far as [WakeUpSwitch] uses it, with the distributor apps the test installs. What the switch
 * asks for is written down in [calls].
 */
class FakeUnifiedPush : UnifiedPushClient {
    /** The distributor apps that are installed. */
    val installed = CopyOnWriteArrayList<String>()

    /** The distributor the user would pick when asked; null picks none (the user backs out). */
    @Volatile
    var pick: String? = null

    /** The distributor that is saved, as the connector keeps it. */
    @Volatile
    var saved: String? = null

    val calls = CopyOnWriteArrayList<String>()

    override fun distributors(): List<String> = installed.toList()

    override fun savedDistributor(): String? = saved?.takeIf { it in installed }

    override fun useDistributor(activity: Activity, done: (Boolean) -> Unit) {
        calls += "useDistributor"
        if (savedDistributor() == null) saved = pick?.takeIf { it in installed }
        done(savedDistributor() != null)
    }

    override fun register() {
        calls += "register"
    }

    override fun unregister() {
        calls += "unregister"
        // The connector forgets the distributor with its last registration.
        saved = null
    }
}

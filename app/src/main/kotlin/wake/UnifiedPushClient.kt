// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.app.Activity
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import javax.inject.Inject
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.UnifiedPush

/** What Toxi says to the distributor when it registers; distributors may show it in their list of apps. */
const val PUSH_REGISTRATION_NAME = "Toxi"

/**
 * The calls Toxi makes to the UnifiedPush connector, behind an interface so that tests can stand in for a
 * distributor app. [ConnectorUnifiedPush] is the real one.
 */
interface UnifiedPushClient {
    /** Package names of the distributor apps installed, not counting Toxi. */
    fun distributors(): List<String>

    /** The distributor Toxi uses, if one is saved and still installed. */
    fun savedDistributor(): String?

    /**
     * Uses the saved distributor, or the user's default one; with several and no default Android asks the user
     * (the connector shows its own screen for that). [done] gets whether there is a distributor now.
     */
    fun useDistributor(activity: Activity, done: (Boolean) -> Unit)

    /** Asks the distributor for an address; the answer comes to [ToxiPushService]. */
    fun register()

    /** Ends the registration with the distributor and forgets it. Nothing comes back from this. */
    fun unregister()
}

/** [UnifiedPushClient] through `org.unifiedpush.android.connector.UnifiedPush`, with its default instance. */
class ConnectorUnifiedPush @Inject constructor(private val context: Context) : UnifiedPushClient {
    override fun distributors(): List<String> =
        UnifiedPush.getDistributors(context).filter { it != context.packageName }

    override fun savedDistributor(): String? = UnifiedPush.getSavedDistributor(context)

    override fun useDistributor(activity: Activity, done: (Boolean) -> Unit) =
        UnifiedPush.tryUseCurrentOrDefaultDistributor(activity, done)

    override fun register() = UnifiedPush.register(context, INSTANCE_DEFAULT, PUSH_REGISTRATION_NAME)

    override fun unregister() = UnifiedPush.unregister(context, INSTANCE_DEFAULT)
}

/**
 * The connector's two exported components: the receiver the distributor sends its events to, and the service
 * a distributor binds to raise Toxi to the foreground for a few seconds before it delivers a message. The
 * manifest declares both disabled; they are enabled only while wake-up via UnifiedPush is chosen, so that no
 * other app can reach them otherwise.
 */
object PushComponents {
    const val RECEIVER = "org.unifiedpush.android.connector.internal.MessagingReceiverImpl"
    const val RAISE_SERVICE = "org.unifiedpush.android.connector.internal.RaiseToForegroundService"

    private fun names(context: Context) = listOf(RECEIVER, RAISE_SERVICE).map { ComponentName(context, it) }

    fun setEnabled(context: Context, enabled: Boolean) {
        val state = if (enabled) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        for (name in names(context)) {
            if (context.packageManager.getComponentEnabledSetting(name) != state) {
                context.packageManager.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    /** Whether both are enabled. The manifest's default is disabled. */
    fun areEnabled(context: Context): Boolean = names(context).all {
        context.packageManager.getComponentEnabledSetting(it) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.wake

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Looper
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.tox.tox4j.core.data.ToxFriendNumber
import im.tox.tox4j.core.enums.ToxConnection
import im.toxi.app.App
import im.toxi.app.di.AppComponent
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.domain.tox.ToxEventListener
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.unifiedpush.android.connector.INSTANCE_DEFAULT
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PublicKeySet
import org.unifiedpush.android.connector.keys.KeyManager

private const val DISTRIBUTOR = "org.example.distributor"
private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val FRIEND = 4
private const val URL = "https://push.example/up/SECRET-TOKEN"

// The broadcasts of UnifiedPush's Android specification (AND_3) that the connector and a distributor exchange.
private const val ACTION_REGISTER = "org.unifiedpush.android.distributor.REGISTER"
private const val ACTION_NEW_ENDPOINT = "org.unifiedpush.android.connector.NEW_ENDPOINT"
private const val ACTION_MESSAGE = "org.unifiedpush.android.connector.MESSAGE"
private const val ACTION_UNREGISTERED = "org.unifiedpush.android.connector.UNREGISTERED"
private const val ACTION_PUSH_EVENT = "org.unifiedpush.android.connector.PUSH_EVENT"

/**
 * Without key material: the connector's own key manager keeps keys in the Android Keystore, which the JVM does
 * not have. Toxi does not read what a push message contains, so nothing it does depends on the keys.
 */
private object NoKeys : KeyManager {
    override fun decrypt(instance: String, sealed: ByteArray): ByteArray? = null
    override fun generate(instance: String) = Unit
    override fun getPublicKeySet(instance: String): PublicKeySet? = null
    override fun exists(instance: String) = false
    override fun delete(instance: String) = Unit
}

/**
 * The real connector between a distributor app (played by the test with the broadcasts a distributor sends)
 * and Toxi: its receiver, which Toxi enables, the connector's binding of [ToxiPushService], and what Toxi does
 * then, up to the packet to a contact who is online and the start of the foreground service.
 *
 * Registering goes through the connector with [NoKeys] instead of its default key manager, and the Android
 * system that delivers broadcasts and binds services is Robolectric's: neither is the real thing.
 */
@RunWith(AndroidJUnit4::class)
// The JVM loads libtox4j-c into one class loader only, and Robolectric gives each graphics mode its own:
// like every other test on real toxcore, this one runs in the NATIVE sandbox.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectorRoundTripTest {
    private lateinit var graph: TestGraph
    private val app get() = graph.context as App
    private val listener = ToxEventListener()
    private val starts = mutableListOf<String>()

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        installDistributor()
        // What PushEvents reaches of the object graph, from the test's graph.
        app.componentOverride = Proxy.newProxyInstance(
            AppComponent::class.java.classLoader,
            arrayOf(AppComponent::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "tox" -> graph.tox
                "pushAddressSharer" -> graph.pushAddressSharer
                else -> error("${method.name} is not part of this test")
            }
        } as AppComponent
        app.wakeKeeper.startService = { starts += "ToxService" }
        // How the connector binds Toxi's PushService; Robolectric needs to be told which one it is.
        val service = Robolectric.setupService(ToxiPushService::class.java)
        shadowOf(graph.context as Application).setComponentNameAndServiceForBindServiceForIntent(
            Intent().setAction(ACTION_PUSH_EVENT).setPackage(graph.context.packageName),
            ComponentName(graph.context, ToxiPushService::class.java),
            service.onBind(Intent(ACTION_PUSH_EVENT)),
        )
    }

    @AfterTest
    fun tearDown() {
        // The connector unbinds Toxi's service 5 seconds after its last event, from a timer of its own. That has
        // to happen within this test: Robolectric would hand the next test a disconnect it cannot place.
        awaitUntil("the connector to unbind Toxi's service") {
            shadowOf(graph.context as Application).unboundServiceConnections.isNotEmpty()
        }
        shadowOf(Looper.getMainLooper()).idle()
        app.componentOverride = null
        graph.close()
    }

    /** A distributor app as the package manager knows it: a receiver for REGISTER. */
    private fun installDistributor() {
        val packages = shadowOf(graph.context.packageManager)
        val application = ApplicationInfo().apply {
            packageName = DISTRIBUTOR
            nonLocalizedLabel = "Example distributor"
        }
        packages.installPackage(
            PackageInfo().apply {
                packageName = DISTRIBUTOR
                applicationInfo = application
            },
        )
        val receiver = ComponentName(DISTRIBUTOR, "$DISTRIBUTOR.RegisterReceiver")
        packages.addOrUpdateReceiver(
            ActivityInfo().apply {
                packageName = DISTRIBUTOR
                name = receiver.className
                exported = true
                applicationInfo = application
            },
        )
        packages.addIntentFilterForReceiver(receiver, IntentFilter(ACTION_REGISTER))
    }

    private fun fromDistributor(action: String, token: String, extras: Intent.() -> Unit = {}) =
        graph.context.sendBroadcast(
            Intent(action).setPackage(graph.context.packageName).putExtra("token", token).apply(extras),
        )

    @Test
    fun `a distributor's address reaches contacts and its push message starts Toxi`() {
        val connector = ConnectorUnifiedPush(graph.context)
        assertEquals(listOf(DISTRIBUTOR), connector.distributors())

        // What WakeUpSwitch.turnOn does, with the connector's register call made without keys.
        PushComponents.setEnabled(graph.context, true)
        graph.wakeUpStore.reachability = Reachability.UnifiedPush
        graph.wakeUpStore.registration = PushRegistration.Pending
        UnifiedPush.saveDistributor(graph.context, DISTRIBUTOR)
        UnifiedPush.register(graph.context, INSTANCE_DEFAULT, PUSH_REGISTRATION_NAME, null, NoKeys)
        assertEquals(DISTRIBUTOR, connector.savedDistributor())

        val register = shadowOf(graph.context as Application).broadcastIntents.last { it.action == ACTION_REGISTER }
        assertEquals(DISTRIBUTOR, register.`package`)
        assertEquals("Toxi", register.getStringExtra("message"))
        val token = checkNotNull(register.getStringExtra("token"))

        // A contact is online; Tox runs.
        graph.contactRepository.add(Contact(PK, name = "Grace", connectionStatus = ConnectionStatus.UDP))
        graph.startToxAndAwaitContactsOffline(PK)
        graph.tox.recording = true
        listener.contactMapping = listOf(PublicKey(PK) to FRIEND)
        graph.eventListenerCallbacks.setUp(listener)
        listener.friendConnectionStatus(ToxFriendNumber(FRIEND), ToxConnection.UDP, Unit)

        fromDistributor(ACTION_NEW_ENDPOINT, token) { putExtra("endpoint", URL) }
        awaitUntil("the address to be shared") { graph.tox.packets.isNotEmpty() }
        assertEquals(URL, graph.wakeUpStore.endpoint)
        assertEquals(PushRegistration.Registered, graph.wakeUpStore.registration)
        val (to, packet) = graph.tox.packets.single()
        assertEquals(PK, to.string())
        assertEquals((byteArrayOf(181.toByte()) + URL.toByteArray()).toList(), packet.toList())

        // A push message, whatever it carries.
        fromDistributor(ACTION_MESSAGE, token) { putExtra("bytesMessage", "anything".toByteArray()) }
        awaitUntil("the service to be started") { starts.isNotEmpty() }

        // A token the connector does not know changes nothing.
        fromDistributor(ACTION_UNREGISTERED, "not-a-token")
        // The distributor ends the registration: the address is taken back from the contact.
        fromDistributor(ACTION_UNREGISTERED, token)
        awaitUntil("the address to be taken back") { graph.tox.packets.size == 2 }
        assertEquals(listOf(181.toByte()), graph.tox.packets.last().second.toList())
        assertNull(graph.wakeUpStore.endpoint)
        assertEquals(PushRegistration.Unregistered, graph.wakeUpStore.registration)
        assertTrue(graph.wakeUpStore.holders.isEmpty())
    }
}

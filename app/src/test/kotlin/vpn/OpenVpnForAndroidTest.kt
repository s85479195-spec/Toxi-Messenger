// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.vpn

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageInfo
import android.os.Bundle
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import de.blinkt.openvpn.api.APIVpnProfile
import de.blinkt.openvpn.api.IOpenVPNAPIService
import de.blinkt.openvpn.api.IOpenVPNStatusCallback
import im.toxi.app.ui.awaitUntil
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowLog

private const val SECRET = "-----BEGIN PRIVATE KEY----- hunter2"

/**
 * Stands in for the service of OpenVPN for Android, in this process, behind the real AIDL interface.
 * It does what that app's ExternalOpenVPNService does as far as Toxi's side can tell: no call but
 * `prepare` is allowed before the user agreed.
 */
private class FakeOpenVpnService : IOpenVPNAPIService.Stub() {
    var allowed = true
    var consent: Intent = Intent().setClassName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ConfirmDialog")
    var acceptsProfiles = true
    val stored = mutableListOf<APIVpnProfile>()
    val configs = mutableListOf<String>()
    val calls = mutableListOf<String>()
    val callbacks = mutableListOf<IOpenVPNStatusCallback>()

    private fun check() {
        if (!allowed) throw SecurityException("Unauthorized OpenVPN API Caller")
    }

    override fun prepare(packagename: String?): Intent? = if (allowed) null else consent

    override fun getProfiles(): MutableList<APIVpnProfile> {
        check()
        return stored
    }

    override fun addNewVPNProfile(name: String, userEditable: Boolean, config: String): APIVpnProfile? {
        check()
        calls += "add $name editable=$userEditable"
        if (!acceptsProfiles) return null
        configs += config
        return APIVpnProfile("uuid-${stored.size + 1}", name, userEditable, "im.toxi").also { stored += it }
    }

    override fun startProfile(profileUUID: String) {
        check()
        if (stored.none { it.mUUID == profileUUID }) throw IllegalArgumentException("no such profile")
        calls += "start $profileUUID"
    }

    override fun disconnect() {
        check()
        calls += "disconnect"
    }

    override fun registerStatusCallback(cb: IOpenVPNStatusCallback) {
        check()
        callbacks += cb
        cb.newStatus(null, "NOPROCESS", "No process running. $SECRET", "LEVEL_NOTCONNECTED")
    }

    override fun unregisterStatusCallback(cb: IOpenVPNStatusCallback) {
        callbacks -= cb
    }

    // Not used by Toxi.
    override fun addVPNProfile(name: String?, config: String?) = error("unused")
    override fun startVPN(inlineconfig: String?) = error("unused")
    override fun prepareVPNService(): Intent = error("unused")
    override fun pause() = error("unused")
    override fun resume() = error("unused")
    override fun removeProfile(profileUUID: String?) = error("unused")
    override fun protectSocket(fd: ParcelFileDescriptor?) = error("unused")
    override fun startVPNwithExtras(inlineconfig: String?, extras: Bundle?) = error("unused")
    override fun addNewVPNProfileWithExtras(name: String?, editable: Boolean, config: String?, extras: Bundle?) =
        error("unused")
    override fun getDefaultProfile(): APIVpnProfile = error("unused")
    override fun setDefaultProfile(profileUUID: String?) = error("unused")
}

/**
 * Toxi's side of the remote control, against a stand-in behind the real interface classes. The real
 * app is not here: that its service answers as its source says is NOT shown by these tests.
 */
@RunWith(AndroidJUnit4::class)
class OpenVpnForAndroidTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val service = FakeOpenVpnService()
    private val controller = OpenVpnForAndroid(app)
    private val scope = CoroutineScope(Dispatchers.Default)

    @AfterTest
    fun tearDown() {
        scope.cancel()
    }

    private fun install() {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = OPENVPN_PACKAGE })
        shadowOf(app).setComponentNameAndServiceForBindServiceForIntent(
            Intent("de.blinkt.openvpn.api.IOpenVPNAPIService").setPackage(OPENVPN_PACKAGE),
            ComponentName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ExternalOpenVPNService"),
            service,
        )
    }

    private fun <T> await(block: suspend () -> T): T {
        val result = scope.async { block() }
        awaitUntil("the call to return") { result.isCompleted }
        @Suppress("OPT_IN_USAGE")
        return result.getCompleted()
    }

    @Test
    fun `without the app nothing is bound and every call says so`() {
        assertFalse(controller.isInstalled())
        assertEquals(OpenVpnResult.NotInstalled, await { controller.profiles() })
        assertEquals(OpenVpnResult.NotInstalled, await { controller.addProfile("a", "remote x 1") })
        assertEquals(OpenVpnResult.NotInstalled, await { controller.connect("uuid") })
        assertEquals(OpenVpnResult.NotInstalled, await { controller.disconnect() })
        val status = await { controller.status().toList() }
        assertEquals(listOf<OpenVpnResult<OpenVpnStatus>>(OpenVpnResult.NotInstalled), status)
        assertNull(shadowOf(app).nextStartedService)
        assertTrue(shadowOf(app).boundServiceConnections.isEmpty())
    }

    @Test
    fun `a profile is handed over as given, becomes the app's and can be started`() {
        install()
        assertTrue(controller.isInstalled())
        val config = "client\nremote vpn.example.org 1194\n<key>\n$SECRET\n</key>\n"

        val added = assertIs<OpenVpnResult.Ok<OpenVpnProfile>>(await { controller.addProfile("Work", config) }).value
        assertEquals(OpenVpnProfile("uuid-1", "Work"), added)
        assertEquals(listOf(config), service.configs)
        assertEquals(listOf("add Work editable=true"), service.calls)

        assertEquals(OpenVpnResult.Ok(listOf(added)), await { controller.profiles() })
        assertEquals(OpenVpnResult.Ok(Unit), await { controller.connect(added.uuid) })
        assertEquals(OpenVpnResult.Ok(Unit), await { controller.disconnect() })
        assertEquals(listOf("add Work editable=true", "start uuid-1", "disconnect"), service.calls)
        // Each call let go of the service again.
        assertTrue(shadowOf(app).boundServiceConnections.isEmpty())
        assertNothingLogged(SECRET, "vpn.example.org")
    }

    @Test
    fun `before the user agreed in OpenVPN for Android nothing is called but the question`() {
        install()
        service.allowed = false

        val result = assertIs<OpenVpnResult.NeedsConsent>(await { controller.addProfile("Work", "remote x 1") })
        assertEquals(ComponentName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ConfirmDialog"), result.intent.component)
        assertEquals(emptyList(), service.calls)
        assertIs<OpenVpnResult.NeedsConsent>(await { controller.connect("uuid-1") })
        assertIs<OpenVpnResult.NeedsConsent>(await { controller.status().toList() }.single())
        assertEquals(emptyList(), service.callbacks)
    }

    @Test
    fun `an intent that does not lead into OpenVPN for Android is not started`() {
        assertNull(consentIntent(Intent().setClassName("im.toxi", "im.toxi.app.MainActivity")))
        assertNull(consentIntent(Intent(Intent.ACTION_VIEW)))

        val loaded = Intent(Intent.ACTION_SEND)
            .setClassName(OPENVPN_PACKAGE, "de.blinkt.openvpn.api.ConfirmDialog")
            .putExtra("extra", "x")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val safe = checkNotNull(consentIntent(loaded))
        assertEquals(loaded.component, safe.component)
        assertNull(safe.action)
        assertNull(safe.extras)
        assertEquals(0, safe.flags)

        install()
        service.allowed = false
        service.consent = Intent().setClassName(app.packageName, "im.toxi.app.MainActivity")
        assertEquals(
            OpenVpnResult.Failed(OpenVpnFailure.Refused),
            await { controller.connect("uuid-1") },
        )
    }

    @Test
    fun `what the app refuses or cannot use is reported, not thrown`() {
        install()
        assertEquals(OpenVpnResult.Failed(OpenVpnFailure.Refused), await { controller.connect("gone") })

        service.acceptsProfiles = false
        assertEquals(
            OpenVpnResult.Failed(OpenVpnFailure.ProfileNotAccepted),
            await { controller.addProfile("Work", "remote x 1") },
        )
    }

    @Test
    fun `an app that cannot be bound is unreachable`() {
        shadowOf(app.packageManager).installPackage(PackageInfo().apply { packageName = OPENVPN_PACKAGE })
        shadowOf(app).declareActionUnbindable("de.blinkt.openvpn.api.IOpenVPNAPIService")
        assertEquals(OpenVpnResult.Failed(OpenVpnFailure.Unreachable), await { controller.profiles() })
    }

    @Test
    fun `the status follows the app's callback and lets go of it when nobody listens`() {
        install()
        val seen = mutableListOf<OpenVpnResult<OpenVpnStatus>>()
        val listening = scope.launch { controller.status().collect { synchronized(seen) { seen += it } } }
        awaitUntil("the first status") { synchronized(seen) { seen.isNotEmpty() } }
        assertEquals(OpenVpnResult.Ok(OpenVpnStatus(OpenVpnLevel.NotConnected, null)), seen.single())

        service.callbacks.single().newStatus("uuid-1", "CONNECTED", "SUCCESS,10.8.0.2,$SECRET", "LEVEL_CONNECTED")
        awaitUntil("the second status") { synchronized(seen) { seen.size == 2 } }
        assertEquals(OpenVpnResult.Ok(OpenVpnStatus(OpenVpnLevel.Connected, "uuid-1")), seen.last())

        listening.cancel()
        awaitUntil("the callback to be unregistered") { service.callbacks.isEmpty() }
        awaitUntil("the service to be unbound") { shadowOf(app).boundServiceConnections.isEmpty() }
        assertNothingLogged(SECRET, "10.8.0.2")
    }

    @Test
    fun `the levels are the names the app uses`() {
        val levels = mapOf(
            "LEVEL_CONNECTED" to OpenVpnLevel.Connected,
            "LEVEL_VPNPAUSED" to OpenVpnLevel.Paused,
            "LEVEL_CONNECTING_SERVER_REPLIED" to OpenVpnLevel.Connecting,
            "LEVEL_CONNECTING_NO_SERVER_REPLY_YET" to OpenVpnLevel.Connecting,
            "LEVEL_START" to OpenVpnLevel.Connecting,
            "LEVEL_NONETWORK" to OpenVpnLevel.WaitingForNetwork,
            "LEVEL_NOTCONNECTED" to OpenVpnLevel.NotConnected,
            "LEVEL_AUTH_FAILED" to OpenVpnLevel.AuthFailed,
            "LEVEL_WAITING_FOR_USER_INPUT" to OpenVpnLevel.WaitingForUser,
            "UNKNOWN_LEVEL" to OpenVpnLevel.Unknown,
            "SOMETHING_NEW" to OpenVpnLevel.Unknown,
            null to OpenVpnLevel.Unknown,
        )
        levels.forEach { (name, level) -> assertEquals(level, openVpnLevel(name), "$name") }
    }
}

/** Fails if any log line of the test so far contains one of [secrets]. */
fun assertNothingLogged(vararg secrets: String) {
    val lines = ShadowLog.getLogs().map { "${it.tag} ${it.msg} ${it.throwable}" }
    for (secret in secrets) {
        val leak = lines.firstOrNull { it.contains(secret) }
        assertNull(leak, "logged: $leak")
    }
}

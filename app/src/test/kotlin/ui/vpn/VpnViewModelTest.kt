// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.vpn

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.Settings
import im.toxi.app.ui.awaitUntil
import im.toxi.app.vpn.FakeOpenVpnController
import im.toxi.app.vpn.FakeVpnGuard
import im.toxi.app.vpn.OpenVpnFailure
import im.toxi.app.vpn.OpenVpnLevel
import im.toxi.app.vpn.OpenVpnProfile
import im.toxi.app.vpn.OpenVpnResult
import im.toxi.app.vpn.OpenVpnStatus
import im.toxi.app.vpn.VpnPolicy
import im.toxi.app.vpn.assertNothingLogged
import im.toxi.domain.vpn.OvpnConfig
import im.toxi.domain.vpn.VpnState
import java.io.IOException
import java.io.InputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.fakes.BaseCursor

private const val KEY = "MIIEvQIBADANBgkqhkiG9w0BAQEFAASC-secret-key-material"
private const val PASSWORD = "correct horse battery staple"
private const val SERVER = "vpn.secret-provider.example"

private val profile = """
    client
    remote $SERVER 1194
    script-security 2
    up /etc/openvpn/update-resolv-conf
    auth-user-pass
    <auth-user-pass>
    robin
    $PASSWORD
    </auth-user-pass>
    <key>
    $KEY
    </key>
""".trimIndent() + "\n"

/** The one row a document provider answers for [OpenableColumns.DISPLAY_NAME]. */
private class NameCursor(private val name: String) : BaseCursor() {
    override fun getCount() = 1
    override fun moveToFirst() = true
    override fun isNull(columnIndex: Int) = false
    override fun getString(columnIndex: Int) = name
    override fun close() = Unit
}

@RunWith(AndroidJUnit4::class)
class VpnViewModelTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = Settings(context)
    private val guard = FakeVpnGuard()
    private val policy = VpnPolicy(settings, guard)
    private val openVpn = FakeOpenVpnController()
    private val vm = VpnViewModel(policy, openVpn, settings, context.contentResolver)

    private fun file(name: String, content: ByteArray, displayName: String? = name): Uri {
        val uri = Uri.parse("content://files/$name")
        shadowOf(context.contentResolver).registerInputStream(uri, content.inputStream())
        if (displayName != null) {
            shadowOf(context.contentResolver).setCursor(uri, NameCursor(displayName))
        }
        return uri
    }

    private fun settle(what: String, condition: () -> Boolean) = awaitUntil(what, condition)

    @Test
    fun `the switch is off at first and is stored where Tox reads it`() {
        assertFalse(vm.state.vpnOnly)
        assertFalse(settings.vpnOnly)

        vm.setVpnOnly(true)

        assertTrue(vm.state.vpnOnly)
        assertTrue(settings.vpnOnly)
        assertTrue(policy.vpnOnly.value)
        assertTrue(policy.toxOptions().offline)
        assertTrue(VpnViewModel(policy, openVpn, Settings(context), context.contentResolver).state.vpnOnly)
    }

    @Test
    fun `the state of the VPN follows the guard`() {
        settle("the first state") { vm.state.vpn == VpnState.NoVpn }
        guard.state.value = VpnState.VpnActive
        settle("the VPN to show") { vm.state.vpn == VpnState.VpnActive }
    }

    @Test
    fun `nothing is said about OpenVPN for Android before it was asked, and then what it is`() {
        assertEquals(OpenVpnUi.Checking, vm.state.openVpn)

        openVpn.installed = false
        vm.watch()
        settle("not installed") { vm.state.openVpn == OpenVpnUi.NotInstalled }

        openVpn.installed = true
        vm.watch()
        settle("ready") { vm.state.openVpn == OpenVpnUi.Ready(OpenVpnLevel.NotConnected) }

        openVpn.link.value = OpenVpnResult.Ok(OpenVpnStatus(OpenVpnLevel.Connected, "uuid-1"))
        settle("connected") { vm.state.openVpn == OpenVpnUi.Ready(OpenVpnLevel.Connected) }

        openVpn.link.value = OpenVpnResult.NeedsConsent(FakeOpenVpnController.consent)
        settle("consent") { vm.state.openVpn == OpenVpnUi.NeedsConsent(FakeOpenVpnController.consent) }

        openVpn.link.value = OpenVpnResult.Failed(OpenVpnFailure.Unreachable)
        vm.watch()
        settle("unreachable") { vm.state.openVpn == OpenVpnUi.Unreachable }
    }

    @Test
    fun `a picked file is only looked at until the user hands it over`() {
        vm.inspect(file("Work VPN.ovpn", profile.toByteArray()))
        settle("the review") { vm.state.review != null }

        val review = checkNotNull(vm.state.review)
        assertEquals("Work VPN", review.name)
        assertEquals(listOf("script-security", "up"), review.profile.removed.map { it.directive })
        assertTrue(review.profile.carriesCredentials)
        assertTrue(review.profile.carriesPrivateKey)
        assertFalse(review.profile.asksForCredentials)
        assertEquals(emptyList(), openVpn.calls)
        assertNull(settings.openVpnProfile)

        vm.dismissImport()
        assertNull(vm.state.review)
        assertEquals(emptyList(), openVpn.calls)
    }

    @Test
    fun `handing over stores the profile in the other app and only its name and id here`() {
        vm.inspect(file("Work VPN.ovpn", profile.toByteArray()))
        settle("the review") { vm.state.review != null }

        vm.confirmImport()
        settle("the hand-over") { vm.state.notice != null }

        assertEquals(VpnNotice.Imported("Work VPN"), vm.state.notice)
        assertEquals(OpenVpnProfile("uuid-1", "Work VPN"), vm.state.profile)
        assertEquals("uuid-1" to "Work VPN", settings.openVpnProfile)
        assertNull(vm.state.review)
        assertFalse(vm.state.busy)
        // What went over: everything but the two lines that run programs.
        val handed = openVpn.configs.single()
        assertFalse(handed.contains("script-security"))
        assertFalse(handed.contains("update-resolv-conf"))
        assertTrue(handed.contains(KEY))
        assertTrue(handed.contains(PASSWORD))

        // Nothing of it stayed in Toxi's preferences or went to the log.
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(context).all.toString()
        for (secret in listOf(KEY, PASSWORD, SERVER, "robin")) assertFalse(prefs.contains(secret), secret)
        assertNothingLogged(KEY, PASSWORD, SERVER, "robin")
    }

    @Test
    fun `files that are no usable profile are refused without leaving Toxi`() {
        val cases = mapOf(
            ByteArray(OvpnConfig.MAX_BYTES + 5000) { 'a'.code.toByte() } to OvpnConfig.Problem.TooLarge,
            byteArrayOf(0x50, 0x4B, 3, 4, 0, 0, -1, -2) to OvpnConfig.Problem.NotText,
            "client\ndev tun\n".toByteArray() to OvpnConfig.Problem.NoServer,
            ByteArray(0) to OvpnConfig.Problem.Empty,
        )
        cases.entries.forEachIndexed { index, (content, problem) ->
            vm.noticeShown()
            vm.inspect(file("case$index.ovpn", content))
            settle("the refusal of $problem") { vm.state.notice != null }
            assertEquals(problem, assertIs<VpnNotice.FileRefused>(vm.state.notice).problem)
            assertNull(vm.state.review)
        }

        vm.noticeShown()
        vm.inspect(file("files.ovpn", "remote $SERVER 1194\ncert client.crt\n".toByteArray()))
        settle("the refusal") { vm.state.notice != null }
        assertEquals(VpnNotice.FileRefused(OvpnConfig.Problem.NeedsOtherFiles, listOf("cert")), vm.state.notice)

        assertEquals(emptyList(), openVpn.calls)
        assertNothingLogged(SERVER)
    }

    @Test
    fun `a file that cannot be read is said to be unreadable`() {
        val uri = Uri.parse("content://files/broken.ovpn")
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("$SERVER is gone")
        }
        shadowOf(context.contentResolver).registerInputStream(uri, broken)

        vm.inspect(uri)
        settle("the notice") { vm.state.notice != null }

        assertEquals(VpnNotice.FileUnreadable, vm.state.notice)
        assertNothingLogged(SERVER)
    }

    @Test
    fun `the name of the profile is the file's, kept plain, and never empty`() {
        assertEquals("Work VPN", profileName("Work VPN.ovpn"))
        assertEquals("server-01.udp", profileName("server-01.udp.conf"))
        // Only the marks go; letters stay letters.
        assertEquals("ascriptb", profileName("a<script>/\\\u0000b"))
        assertEquals("a".repeat(40), profileName("a".repeat(100) + ".ovpn"))
        assertEquals("Toxi", profileName(null))
        assertEquals("Toxi", profileName(".ovpn"))
        assertEquals("Toxi", profileName("???"))
    }

    @Test
    fun `a profile already in the other app can be chosen and is the one Connect starts`() {
        openVpn.stored += listOf(OpenVpnProfile("uuid-a", "Home"), OpenVpnProfile("uuid-b", "Work"))

        vm.connect()
        assertEquals(emptyList(), openVpn.calls, "without a profile there is nothing to connect")

        vm.chooseProfile()
        settle("the choices") { vm.state.choices != null }
        assertEquals(openVpn.stored, vm.state.choices)

        vm.onProfileChosen(openVpn.stored[1])
        assertNull(vm.state.choices)
        assertEquals(OpenVpnProfile("uuid-b", "Work"), vm.state.profile)
        assertEquals("uuid-b" to "Work", settings.openVpnProfile)

        vm.connect()
        settle("the request") { openVpn.calls.contains("connect uuid-b") }
        settle("the request to end") { !vm.state.busy }
        vm.disconnect()
        settle("the request") { openVpn.calls.contains("disconnect") }

        // Closing the choice without one keeps what was chosen.
        settle("the request to end") { !vm.state.busy }
        vm.chooseProfile()
        settle("the choices") { vm.state.choices != null }
        vm.onProfileChosen(null)
        assertEquals(OpenVpnProfile("uuid-b", "Work"), vm.state.profile)
    }

    @Test
    fun `what stands in the way of a request is shown as what it is`() {
        vm.chooseProfile()
        settle("no profiles") { vm.state.notice == VpnNotice.NoProfiles }
        vm.noticeShown()

        vm.onProfileChosen(OpenVpnProfile("uuid-a", "Home"))
        openVpn.obstacle = OpenVpnResult.Failed(OpenVpnFailure.Refused)
        vm.connect()
        settle("refused") { vm.state.notice == VpnNotice.Refused }

        openVpn.obstacle = OpenVpnResult.NeedsConsent(FakeOpenVpnController.consent)
        vm.connect()
        settle("consent") { vm.state.openVpn is OpenVpnUi.NeedsConsent }

        openVpn.obstacle = OpenVpnResult.Failed(OpenVpnFailure.Unreachable)
        vm.connect()
        settle("unreachable") { vm.state.openVpn == OpenVpnUi.Unreachable }

        openVpn.obstacle = OpenVpnResult.Failed(OpenVpnFailure.ProfileNotAccepted)
        vm.inspect(file("p.ovpn", "remote $SERVER 1194\n".toByteArray()))
        settle("the review") { vm.state.review != null }
        vm.confirmImport()
        settle("not accepted") { vm.state.notice == VpnNotice.ProfileNotAccepted }
        assertNull(settings.openVpnProfile?.takeIf { it.first != "uuid-a" })

        openVpn.obstacle = null
        openVpn.installed = false
        vm.connect()
        settle("not installed") { vm.state.openVpn == OpenVpnUi.NotInstalled }
    }
}

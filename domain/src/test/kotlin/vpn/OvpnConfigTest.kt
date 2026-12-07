// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.vpn

import im.toxi.domain.vpn.OvpnConfig.Problem
import im.toxi.domain.vpn.OvpnConfig.Removed
import im.toxi.domain.vpn.OvpnConfig.Result
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val CLIENT = """client
dev tun
proto udp
remote vpn.example.org 1194
remote-cert-tls server
<ca>
-----BEGIN CERTIFICATE-----
AAAA
-----END CERTIFICATE-----
</ca>
"""

class OvpnConfigTest {
    private fun read(text: String) = OvpnConfig.read(text.toByteArray())
    private fun accepted(text: String) = assertIs<Result.Accepted>(read(text))
    private fun problem(text: String) = assertIs<Result.Rejected>(read(text)).problem

    @Test
    fun `a plain client profile is handed over unchanged`() {
        val result = accepted(CLIENT)
        assertEquals(CLIENT, result.config)
        assertEquals(emptyList(), result.removed)
        assertFalse(result.asksForCredentials)
        assertFalse(result.carriesCredentials)
        assertFalse(result.carriesPrivateKey)
    }

    @Test
    fun `Windows line ends and a byte order mark are accepted and the line ends kept`() {
        val windows = CLIENT.replace("\n", "\r\n")
        val result = assertIs<Result.Accepted>(OvpnConfig.read(byteArrayOf(-17, -69, -65) + windows.toByteArray()))
        assertEquals(windows, result.config)
    }

    @Test
    fun `lines that run programs or load code are taken out and named`() {
        val result = accepted(
            "script-security 2\nup /etc/openvpn/update-resolv-conf\ndown /etc/openvpn/update-resolv-conf\n" +
                CLIENT + "plugin /tmp/evil.so\nroute-up \"/bin/sh -c id\"\n",
        )
        assertEquals(
            listOf(
                Removed(1, "script-security"),
                Removed(2, "up"),
                Removed(3, "down"),
                Removed(14, "plugin"),
                Removed(15, "route-up"),
            ),
            result.removed,
        )
        assertEquals(CLIENT, result.config)
    }

    @Test
    fun `every directive of the list is taken out however it is written`() {
        val directives = listOf(
            "script-security", "up", "down", "up-restart", "down-pre", "route-up", "route-pre-down", "ipchange",
            "tls-verify", "auth-user-pass-verify", "client-connect", "client-disconnect", "client-crresponse",
            "learn-address", "iproute", "plugin", "config", "cd", "chroot", "management",
            "management-client", "management-hold", "management-external-key",
        )
        directives.forEach { name ->
            listOf(
                "$name x",
                "  \t$name x",
                "--$name x",
                "\"$name\" x",
                "'$name' x",
                name.uppercase() + " x",
                "$name\r",
            )
                .forEach { line ->
                    val result = accepted("$line\n$CLIENT")
                    assertEquals(listOf(Removed(1, name)), result.removed, line)
                    assertFalse(result.config.contains(name, ignoreCase = true), line)
                }
        }
        // Backslashes in front of letters are how OpenVPN lets a word be disguised.
        assertEquals(listOf(Removed(1, "up")), accepted("\\u\\p /bin/x\n$CLIENT").removed)
    }

    @Test
    fun `a directive in a connection block is seen, and a script given as a block is taken out whole`() {
        val text = "<connection>\nremote a.example 1194\nup /bin/x\n</connection>\n<up>\n/bin/y\n</up>\nclient\n"
        val result = accepted(text)
        assertEquals(listOf(Removed(3, "up"), Removed(5, "up")), result.removed)
        assertEquals("<connection>\nremote a.example 1194\n</connection>\nclient\n", result.config)
    }

    @Test
    fun `what looks like a directive inside a data block or a comment is left alone`() {
        val text = "$CLIENT<key>\nup\nscript-security 2\n</key>\n# up /bin/x\n; plugin x\n"
        val result = accepted(text)
        assertEquals(emptyList(), result.removed)
        assertEquals(text, result.config)
        assertTrue(result.carriesPrivateKey)
    }

    @Test
    fun `credentials are reported, not read`() {
        assertTrue(accepted(CLIENT + "auth-user-pass\n").asksForCredentials)
        assertTrue(accepted(CLIENT + "auth-user-pass pass.txt\n").asksForCredentials)

        val inline = accepted(CLIENT + "auth-user-pass\n<auth-user-pass>\nname\nsecret\n</auth-user-pass>\n")
        assertFalse(inline.asksForCredentials)
        assertTrue(inline.carriesCredentials)
    }

    @Test
    fun `too large, empty and not text are refused`() {
        assertEquals(Problem.TooLarge, problem(CLIENT + "#".repeat(OvpnConfig.MAX_BYTES)))
        assertIs<Result.Accepted>(read(CLIENT + "#".repeat(OvpnConfig.MAX_BYTES - CLIENT.length)))
        assertEquals(Problem.Empty, problem(""))
        assertEquals(Problem.Empty, problem(" \n\t\n"))
        assertEquals(Problem.NotText, problem(CLIENT + "\u0000"))
        assertEquals(Problem.NotText, problem(CLIENT + "\u001B[31m"))
        // Latin-1 "ü" and UTF-16 are not UTF-8.
        val latin1 = assertIs<Result.Rejected>(OvpnConfig.read(CLIENT.toByteArray() + byteArrayOf(0xFC.toByte())))
        assertEquals(Problem.NotText, latin1.problem)
        val utf16 = assertIs<Result.Rejected>(OvpnConfig.read(CLIENT.toByteArray(Charsets.UTF_16)))
        assertEquals(Problem.NotText, utf16.problem)
    }

    @Test
    fun `what is not a client profile that stands on its own is refused`() {
        assertEquals(Problem.NoServer, problem("client\ndev tun\n"))
        assertEquals(Problem.NotAClient, problem(CLIENT + "tls-server\n"))
        assertEquals(Problem.NotAClient, problem(CLIENT + "mode server\n"))
        assertEquals(Problem.Malformed, problem(CLIENT + "<key>\nAAAA\n"))

        val files = assertIs<Result.Rejected>(read(CLIENT + "cert client.crt\nkey client.key\nca [inline]\n"))
        assertEquals(Problem.NeedsOtherFiles, files.problem)
        assertEquals(listOf("cert", "key"), files.directives)

        // Named as a file and given inline as well: the inline one is there.
        assertIs<Result.Accepted>(read(CLIENT + "key client.key\n<key>\nAAAA\n</key>\n"))
    }

    @Test
    fun `a profile that only includes another file has no server left`() {
        assertEquals(Problem.NoServer, problem("config /sdcard/other.ovpn\n"))
    }
}

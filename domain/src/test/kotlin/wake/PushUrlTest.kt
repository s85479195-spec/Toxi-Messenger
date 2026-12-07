// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.wake

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private fun packet(vararg bytes: Int) = ByteArray(bytes.size) { bytes[it].toByte() }
private fun packet(url: String) = byteArrayOf(PUSH_URL_PACKET_ID.toByte()) + url.toByteArray(Charsets.UTF_8)

class PushUrlTest {
    @Test
    fun `an https URL is offered as it was sent`() {
        for (url in listOf(
            "https://ntfy.example.org/upAbC123?up=1",
            "https://push.example:8443/wake/token",
            "HTTPS://EXAMPLE.ORG/Token",
            "https://[2001:db8::1]/up",
            "https://192.0.2.7/up#fragment",
        )) {
            assertEquals(PushUrlPacket.Offered(url), readPushUrlPacket(packet(url)), url)
        }
    }

    @Test
    fun `other packet ids are not ours`() {
        assertNull(readPushUrlPacket(ByteArray(0)))
        for (id in listOf(160, 180, 182, 191, 200, 254)) {
            assertNull(readPushUrlPacket(packet(id, 'h'.code, 't'.code)), "id $id")
        }
    }

    @Test
    fun `the packet id alone withdraws the URL`() {
        assertEquals(PushUrlPacket.Withdrawn, readPushUrlPacket(packet(PUSH_URL_PACKET_ID)))
    }

    @Test
    fun `at most 1000 bytes, counted in UTF-8`() {
        val base = "https://push.example/"
        val longest = base + "a".repeat(MAX_PUSH_URL_BYTES - base.length)
        assertEquals(PushUrlPacket.Offered(longest), readPushUrlPacket(packet(longest)))
        assertEquals(
            PushUrlPacket.Rejected(PushUrlProblem.TooLong),
            readPushUrlPacket(packet(longest + "a")),
        )
        // 1000 characters, but "ü" takes two bytes.
        val wide = base + "ü" + "a".repeat(MAX_PUSH_URL_BYTES - base.length - 1)
        assertEquals(MAX_PUSH_URL_BYTES, wide.length)
        assertEquals(PushUrlPacket.Rejected(PushUrlProblem.TooLong), readPushUrlPacket(packet(wide)))
        assertEquals(PushUrlProblem.TooLong, pushUrlProblem(wide))
    }

    @Test
    fun `bytes that are not UTF-8 are refused`() {
        val prefix = "https://push.example/".toByteArray().map { it.toInt() }.toIntArray()
        for (tail in listOf(
            intArrayOf(0xC3, 0x28),
            // Overlong "/".
            intArrayOf(0xC0, 0xAF),
            // A surrogate written as three bytes.
            intArrayOf(0xED, 0xA0, 0x80),
            intArrayOf(0xFF),
            // Cut off in the middle of "ü".
            intArrayOf(0xC3),
        )) {
            assertEquals(
                PushUrlPacket.Rejected(PushUrlProblem.NotUtf8),
                readPushUrlPacket(packet(PUSH_URL_PACKET_ID, *prefix, *tail)),
                tail.joinToString { "%02X".format(it) },
            )
        }
    }

    @Test
    fun `only https, in any case`() {
        for (url in listOf(
            "http://push.example/up",
            "ftp://push.example/up",
            "file:///data/data/im.toxi.app/files/x",
            "javascript:alert(1)",
            "content://im.toxi.app.fileprovider/x",
            "//push.example/up",
            "push.example/up",
            "httpss://push.example/up",
        )) {
            assertEquals(PushUrlPacket.Rejected(PushUrlProblem.NotHttps), readPushUrlPacket(packet(url)), url)
        }
    }

    @Test
    fun `something that is not a URI is refused`() {
        for (url in listOf(
            "https://push.example/%zz",
            "https://[::1/up",
            "https://",
            ":",
            "https://push.example/<x>",
        )) {
            assertEquals(PushUrlProblem.NotUri, pushUrlProblem(url), url)
        }
    }

    @Test
    fun `a URL without a host is refused`() {
        for (url in listOf("https:///path", "https:push.example", "https://exa_mple.org/up", "https://?x=1")) {
            assertEquals(PushUrlProblem.NoHost, pushUrlProblem(url), url)
        }
    }

    @Test
    fun `a port must be one`() {
        assertEquals(PushUrlProblem.BadPort, pushUrlProblem("https://push.example:0/up"))
        assertEquals(PushUrlProblem.BadPort, pushUrlProblem("https://push.example:65536/up"))
        assertNull(pushUrlProblem("https://push.example:65535/up"))
        assertNull(pushUrlProblem("https://push.example:/up"))
    }

    @Test
    fun `user names and passwords are refused, also when they look like the host`() {
        for (url in listOf(
            "https://user:secret@push.example/up",
            "https://bank.example@push.example/up",
            "https://@push.example/up",
        )) {
            assertEquals(PushUrlPacket.Rejected(PushUrlProblem.UserInfo), readPushUrlPacket(packet(url)), url)
        }
    }

    @Test
    fun `white space, control and invisible formatting characters are refused`() {
        for (c in listOf(
            ' ', '\t', '\n', '\r', '\u000B', '\u0000', '\u001B', '\u007F', '\u0085', '\u009B',
            // No-break space, line and paragraph separator, ideographic space.
            ' ', ' ', ' ', '　',
            // Right-to-left override and isolates, zero-width space and joiner, byte order mark.
            '‮', '⁦', '⁩', '​', '‍', '‎', '﻿',
        )) {
            val url = "https://push.example/up${c}date"
            assertEquals(
                PushUrlPacket.Rejected(PushUrlProblem.ForbiddenCharacter),
                readPushUrlPacket(packet(url)),
                "U+%04X".format(c.code),
            )
            assertEquals(PushUrlProblem.ForbiddenCharacter, pushUrlProblem(" $url"))
        }
    }

    @Test
    fun `letters of other scripts in the path are taken as they are`() {
        val url = "https://push.example/Grüße/世界"
        assertEquals(PushUrlPacket.Offered(url), readPushUrlPacket(packet(url)))
    }

    @Test
    fun `a host that is not plain ASCII has no host part for Java and is refused`() {
        // java.net.URI only takes letters, digits, '-' and '.' as a host name: look-alike letters do not pass.
        assertEquals(PushUrlProblem.NoHost, pushUrlProblem("https://pаypal.example/up"))
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.tox

import java.nio.file.Files
import java.nio.file.Paths
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Assume.assumeTrue

/**
 * What "offline" means for real toxcore, counted in the sockets of this process (Linux: the entries
 * of /proc/self/fd that point at a socket).
 */
class OfflineInstanceTest {
    private val fds = Paths.get("/proc/self/fd")

    private fun sockets(): Int = Files.list(fds).use { entries ->
        entries.filter { runCatching { Files.readSymbolicLink(it).toString() }.getOrDefault("").startsWith("socket:") }
            .count().toInt()
    }

    @BeforeTest
    fun setUp() {
        NativeTox.assumeAvailable()
        assumeTrue("needs /proc/self/fd", Files.isDirectory(fds))
    }

    @Test
    fun `an offline instance opens no socket and one with UDP does`() {
        val before = sockets()

        val offline = ToxWrapper(
            ToxEventListener(),
            ToxAvEventListener(),
            SaveOptions(null, udpEnabled = true, ProxyType.None, "", 0, offline = true),
        )
        try {
            assertEquals(before, sockets(), "an offline instance opened a socket")
            // The profile is there all the same.
            assertEquals(64, offline.getPublicKey().string().length)
        } finally {
            offline.stop()
        }

        val online = ToxWrapper(
            ToxEventListener(),
            ToxAvEventListener(),
            SaveOptions(null, udpEnabled = true, ProxyType.None, "", 0, ipv6Enabled = false),
        )
        try {
            assertTrue(sockets() > before, "the count of sockets does not see toxcore's UDP socket")
        } finally {
            online.stop()
        }
        assertEquals(before, sockets(), "killing the instance left a socket open")
    }
}

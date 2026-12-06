// SPDX-FileCopyrightText: 2026 aTox Modern contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package ltd.evilcorp.domain.tox

import org.junit.Assume.assumeTrue

/**
 * Tests that run real toxcore need libtox4j-c for the build machine
 * (`scripts/native/build-tox4j.sh host`). Without it they are skipped, unless
 * ATOX_REQUIRE_NATIVE_TESTS=1 makes a missing library a failure, as in CI.
 */
object NativeTox {
    private val loadError: Throwable? by lazy {
        runCatching { System.loadLibrary("tox4j-c") }.exceptionOrNull()
    }

    fun assumeAvailable() {
        val error = loadError ?: return
        check(System.getenv("ATOX_REQUIRE_NATIVE_TESTS") != "1") {
            "libtox4j-c is required but could not be loaded: $error"
        }
        assumeTrue("libtox4j-c not built for this machine: $error", false)
    }
}

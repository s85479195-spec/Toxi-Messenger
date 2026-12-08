// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Verification
import im.toxi.domain.feature.UserManager
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode

private const val ADA = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val BOB = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

/**
 * Verifying a contact from its profile, over the real managers, a database in memory and real toxcore (one
 * instance, off the network) for the user's own key: what is stored, and that nothing else is.
 */
@RunWith(AndroidJUnit4::class)
// libtox4j-c is loaded into the NATIVE sandbox only; see GroupIntegrationTest.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ContactProfileViewModelTest {
    private lateinit var graph: TestGraph
    private lateinit var vm: ContactProfileViewModel

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        graph.contactRepository.add(Contact(ADA, name = "Ada"))
        graph.contactRepository.add(Contact(BOB, name = "Bob"))
        graph.startTox()
        with(graph) {
            vm = ContactProfileViewModel(
                scope,
                callManager,
                chatManager,
                contactManager,
                fileTransferManager,
                notificationHelper,
                UserManager(scope, userRepository, tox),
                tox,
            )
        }
        vm.publicKey = PublicKey(ADA)
    }

    @AfterTest
    fun tearDown() = graph.close(vm.viewModelScope.coroutineContext.job)

    private fun stored(key: String) =
        checkNotNull(runBlocking { graph.contactRepository.get(key).first() }).let { it.verified to it.verifiedAt }

    @Test
    fun `confirming after comparing stores how and when, for this contact only, and removing takes it back`() {
        assertEquals(graph.tox.publicKey.string(), vm.ownPublicKey)
        val before = System.currentTimeMillis()
        vm.confirmVerified()
        awaitUntil("the verification to be stored") { stored(ADA).first == Verification.Compared }
        val at = checkNotNull(stored(ADA).second)
        assertTrue(at in before..System.currentTimeMillis())
        assertEquals(Verification.None to null, stored(BOB))

        vm.removeVerification()
        awaitUntil("the verification to be removed") { stored(ADA) == (Verification.None to null) }
    }

    @Test
    fun `only a scanned Tox ID with exactly this key marks the contact, everything else is reported`() {
        for ((scanned, result) in listOf(
            toxIdOf(BOB) to ScanResult.DoesNotMatch,
            "tox:" + toxIdOf(graph.tox.publicKey.string()) to ScanResult.OwnId,
            toxIdOf(ADA).let { it.dropLast(1) + if (it.last() == '0') '1' else '0' } to ScanResult.Checksum,
            "https://example.com/" to ScanResult.NotToxId,
        )) {
            vm.checkScanned(scanned)
            assertEquals(result, vm.scanResult.value, scanned)
        }
        // None of them started a write.
        assertEquals(Verification.None to null, stored(ADA))

        vm.checkScanned("tox:" + toxIdOf(ADA, "12345678"))
        assertEquals(ScanResult.Matches, vm.scanResult.value)
        awaitUntil("the scan to be stored") { stored(ADA).first == Verification.Scanned }
        assertEquals(Verification.None, stored(BOB).first)

        vm.dismissScanResult()
        assertNull(vm.scanResult.value)
    }
}

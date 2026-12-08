// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactprofile

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.design.keyLines
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.Verification
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val KEY = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val OWN_KEY = "ADA00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

// 8 December 2026, noon UTC: the same day in every time zone a test machine is likely to have.
private const val VERIFIED_AT = 1_796_731_200_000L
private const val PUSH_URL = "https://ntfy.example.net/upT0x1Wak3AbCdEf0123456789?up=1"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ContactProfileScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val grace = ContactProfileState.Found(
        name = "Grace Hopper",
        statusMessage = "It is easier to ask forgiveness than permission",
        status = UserStatus.Away,
        connection = ConnectionStatus.UDP,
        publicKey = KEY,
        ownPublicKey = OWN_KEY,
    )

    private var back = 0
    private var messages = 0
    private var copies = 0
    private var deletions = 0
    private val agreed = mutableListOf<String>()
    private val declined = mutableListOf<String>()
    private val removed = mutableListOf<String>()
    private val askedAgain = mutableListOf<String>()
    private var verifications = 0
    private var scans = 0
    private var verificationsRemoved = 0
    private var scanResultsClosed = 0

    /** Null leaves the scan button out, as on a device without a camera. */
    private var onScan: (() -> Unit)? by mutableStateOf({ scans++ })

    @Test
    fun `the profile shows name, status message, presence in words, connection and the whole key`() {
        show(grace)

        rule.onNodeWithText("Grace Hopper").assertIsDisplayed()
        rule.onNodeWithText("It is easier to ask forgiveness than permission").assertIsDisplayed()
        rule.onNodeWithText("Away").assertIsDisplayed()
        rule.onNodeWithText("Connected (UDP)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Direct connection").assertIsDisplayed()
        rule.onNodeWithText("Contact's key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(keyLines(KEY)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `an offline contact is offline whatever status it had, and can still be written to`() {
        show(grace.copy(connection = ConnectionStatus.None))

        // Below the avatar and as the connection.
        rule.onAllNodesWithText("Offline").assertCountEquals(2)
        rule.onNodeWithText("Away").assertDoesNotExist()
        rule.onNodeWithText("Message").performClick()
        assertEquals(1, messages)
    }

    @Test
    fun `a relayed connection is named as such`() {
        show(grace.copy(connection = ConnectionStatus.TCP, status = UserStatus.Busy))
        rule.onNodeWithText("Busy").assertIsDisplayed()
        rule.onNodeWithText("Connected (TCP)").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Through a relay").assertIsDisplayed()
    }

    @Test
    fun `a contact without a name is unknown`() {
        show(grace.copy(name = ""))
        rule.onNodeWithText("Unknown").assertIsDisplayed()
    }

    @Test
    fun `while Toxi is not connected the profile explains why the contact looks offline`() {
        show(grace.copy(connection = ConnectionStatus.None, selfConnected = false))
        rule.onNodeWithText("Toxi is not connected, so every contact appears offline.").assertIsDisplayed()
    }

    @Test
    fun `message, copy and back each fire once`() {
        show(grace)

        rule.onNodeWithText("Message").performClick()
        assertEquals(listOf(1, 0, 0, 0), listOf(messages, copies, back, deletions))

        rule.onNodeWithContentDescription("Copy public key")
            .performScrollTo()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf(1, 1, 0, 0), listOf(messages, copies, back, deletions))

        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf(1, 1, 1, 0), listOf(messages, copies, back, deletions))
    }

    @Test
    @Config(qualifiers = "+night")
    fun `deleting asks first, says what is lost and happens once when confirmed`() {
        show(grace)

        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        assertEquals(0, deletions)
        rule.onNodeWithText("Really delete \"Grace Hopper\" from contacts?").assertIsDisplayed()
        rule.onNodeWithText(
            "The chat history with this contact and the files received from them that Toxi stored are deleted " +
                "from this device.",
        ).assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-contact-delete-dark")

        rule.onNodeWithText("Delete").performClick()
        assertEquals(1, deletions)
        rule.onNodeWithText("Delete").assertDoesNotExist()
    }

    @Test
    fun `cancelling the question deletes nothing`() {
        show(grace)

        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        rule.onNodeWithText("Cancel").performClick()

        assertEquals(0, deletions)
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Delete contact").assertHasClickAction()
    }

    @Test
    fun `a long name is shortened in the question`() {
        show(grace.copy(name = "N".repeat(40)))
        rule.onNodeWithText("Delete contact").performScrollTo().performClick()
        rule.onNodeWithText("Really delete \"${"N".repeat(31)}…\" from contacts?").assertIsDisplayed()
    }

    @Test
    fun `a contact that is gone is reported and offers the way back`() {
        var state: ContactProfileState by mutableStateOf(grace)
        rule.setContent { ToxiTheme { Screen(state) } }
        rule.onNodeWithText("Delete contact").performScrollTo().performClick()

        state = ContactProfileState.NotFound
        rule.onNodeWithText("Contact not found").assertIsDisplayed()
        // The question about a contact that no longer exists is gone too.
        rule.onNodeWithText("Delete").assertDoesNotExist()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithText("Back").performClick()
        assertEquals(1, back)
        saveScreenshot(rule.activity.window.decorView, "profile-contact-not-found-light")
    }

    @Test
    fun `nothing is shown before the contact has been read`() {
        show(ContactProfileState.Loading)
        rule.onNodeWithText("Profile").assertIsDisplayed()
        rule.onNodeWithText("Message").assertDoesNotExist()
        rule.onNodeWithText("Contact not found").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `contact profile in the dark theme`() = render("profile-contact-dark", grace)

    @Test
    fun `contact profile in the light theme`() = render("profile-contact-light", grace)

    @Test
    @Config(qualifiers = "+night")
    fun `contact profile of an offline contact while Toxi is not connected`() = render(
        "profile-contact-offline-dark",
        grace.copy(name = "", statusMessage = "...", connection = ConnectionStatus.None, selfConnected = false),
    )

    @Test
    @Config(qualifiers = "+w320dp-h480dp-night", fontScale = 2f)
    fun `contact profile on a small screen with the largest font stays usable`() {
        show(grace)
        saveScreenshot(rule.activity.window.decorView, "profile-contact-dark-small-large-font")
        // The screen scrolls instead of clipping: every action can still be reached.
        rule.onNodeWithText("Message").performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription("Copy public key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Delete contact").performScrollTo().assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-dark-small-large-font-end")
    }

    // --- Key verification ---

    @Test
    fun `both keys stand in four lines of four groups, with what comparing tells and what it does not`() {
        show(grace)

        assertEquals(
            "7651 8406 F6A9 F221\n7E8D C487 CC78 3C25\nCC16 A15E B36F F32E\n335A 2353 42C4 8A39",
            keyLines(KEY),
        )
        rule.onNodeWithText("Key verification").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Not verified").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("You have not marked this key as compared with Grace Hopper.").assertIsDisplayed()
        rule.onNodeWithText("Contact's key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(keyLines(KEY)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Your key").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(keyLines(OWN_KEY)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Tox encrypts with this key whether you compare it or not. Comparing tells you whether the key you " +
                "added really is Grace Hopper's: if every group matches, nobody in between gave you a wrong Tox ID.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Compare both keys with Grace Hopper in person or over another channel you trust, for example a call " +
                "in which you recognise their voice. On their phone the two keys appear the other way round. " +
                "Other Tox apps show the key as the first 64 characters of the Tox ID.",
        ).performScrollTo().assertIsDisplayed()
        // Nothing claims more than what was compared: neither "secure" nor "insecure", verified or not.
        rule.onAllNodes(hasText("secure", substring = true, ignoreCase = true)).assertCountEquals(0)
        rule.onNodeWithText("Remove verification").assertDoesNotExist()
        rule.onNodeWithText("Delete contact").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-verification-none-light")
    }

    @Test
    fun `marking as verified asks first, and only confirming marks`() {
        show(grace)

        rule.onNodeWithText("Mark as verified…").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithText("Do the keys match?").assertIsDisplayed()
        rule.onNodeWithText(
            "Mark Grace Hopper as verified only if you compared both keys with Grace Hopper in person or over a " +
                "channel you trust and every group matched.",
        ).assertIsDisplayed()
        rule.onNodeWithText("Noted only on this device. Grace Hopper is not told.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        assertEquals(0, verifications)
        rule.onNodeWithText("Do the keys match?").assertDoesNotExist()

        rule.onNodeWithText("Mark as verified…").performScrollTo().performClick()
        // Waits until the dialog is composed; a screenshot right after the click shows an empty window.
        rule.onNodeWithText("They match").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "profile-contact-verify-dialog")
        rule.onNodeWithText("They match").performClick()
        assertEquals(1, verifications)
        rule.onNodeWithText("Do the keys match?").assertDoesNotExist()
    }

    @Test
    fun `a verified contact says what was compared and when, that nobody is told, and the mark can go`() {
        var state: ContactProfileState by mutableStateOf(
            grace.copy(verification = Verification.Compared, verifiedAt = VERIFIED_AT),
        )
        rule.setContent { ToxiTheme { Screen(state) } }
        val day = DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.US).format(Date(VERIFIED_AT))

        rule.onNodeWithText("Verified").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "On $day you confirmed that you compared the keys with Grace Hopper and they matched.\n" +
                "Noted only on this device. Grace Hopper is not told.",
        ).assertIsDisplayed()
        rule.onNodeWithText("Mark as verified…").assertDoesNotExist()
        rule.onNodeWithText("Scan their QR code").assertDoesNotExist()
        rule.onAllNodes(hasText("secure", substring = true, ignoreCase = true)).assertCountEquals(0)

        state = grace.copy(verification = Verification.Scanned, verifiedAt = VERIFIED_AT)
        rule.onNodeWithText(
            "On $day you scanned Grace Hopper's QR code and its key matched this one.\n" +
                "Noted only on this device. Grace Hopper is not told.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Remove verification").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, verificationsRemoved)
        assertEquals(0, verifications)
        rule.onNodeWithText("Delete contact").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-verified-scanned-light")
    }

    @Test
    fun `scanning is offered only with a camera`() {
        show(grace)
        rule.onNodeWithText("Scan their QR code").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(1, scans)

        onScan = null
        rule.onNodeWithText("Mark as verified…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Scan their QR code").assertDoesNotExist()
    }

    @Test
    fun `every scan result says plainly what the code held and whether anything was marked`() {
        var state: ContactProfileState by mutableStateOf(grace)
        rule.setContent { ToxiTheme { Screen(state) } }
        for ((result, text) in listOf(
            ScanResult.Matches to "The key in this QR code is the key of Grace Hopper. Grace Hopper is now marked " +
                "as verified.",
            ScanResult.DoesNotMatch to "The key in this QR code does NOT match the key of Grace Hopper. Grace " +
                "Hopper was not marked as verified. Make sure you scanned the code in Grace Hopper's own profile. " +
                "If it is theirs, the contact in your list has a different key, for example one of an older " +
                "profile or of someone else.",
            ScanResult.OwnId to "This QR code holds your own Tox ID, not the one of Grace Hopper. Nothing was marked.",
            ScanResult.Checksum to "The Tox ID in this QR code has a wrong checksum: it was not read correctly or it " +
                "was changed. Nothing was marked. Try scanning it again.",
            ScanResult.NotToxId to "This QR code does not hold a Tox ID. Nothing was marked.",
        )) {
            state = grace.copy(scanResult = result)
            rule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            if (result == ScanResult.DoesNotMatch) {
                saveScreenshot(rule.activity.window.decorView, "profile-contact-scan-mismatch")
            }
            rule.onNodeWithContentDescription("Close the scan result").performClick()
        }
        assertEquals(5, scanResultsClosed)
        assertEquals(0, verifications)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the key verification in German, dark`() {
        show(grace)
        rule.onNodeWithText("Schlüssel prüfen").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Nicht verifiziert").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Schlüssel des Kontakts").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Dein Schlüssel").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Als verifiziert markieren…").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("QR-Code des Kontakts scannen").performScrollTo().assertIsDisplayed()
        rule.onAllNodes(hasText("sicher", substring = true, ignoreCase = true)).assertCountEquals(0)
        saveScreenshot(rule.activity.window.decorView, "profile-contact-verification-de-dark")
    }

    // --- Push URL (waking the contact) ---

    private val offline = grace.copy(connection = ConnectionStatus.None)

    @Test
    fun `there is no wake-up section while the contact offered no push URL`() {
        show(offline)
        rule.onNodeWithText("Delete contact").performScrollTo()
        rule.onNodeWithText("Wake-up address").assertDoesNotExist()
        rule.onNodeWithText("Agree").assertDoesNotExist()
        rule.onNodeWithText("Remove").assertDoesNotExist()
    }

    @Test
    fun `an offered push URL is shown in full with what agreeing means, and the answer names that URL`() {
        // The longest address a contact can send: 1000 bytes.
        val long = "https://push.example/" + "a".repeat(979)
        var state: ContactProfileState by mutableStateOf(offline)
        rule.setContent { ToxiTheme { Screen(state) } }
        for (url in listOf(PUSH_URL, long)) {
            agreed.clear()
            declined.clear()
            state = offline.copy(pushUrlOffered = url)
            rule.waitForIdle()

            rule.onNodeWithText("Wake-up address").performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(
                "Grace Hopper sent a push address so that you can wake up their device when they are offline:",
            ).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(url).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText(
                "If you agree, Toxi calls this address when you write to or call Grace Hopper while Grace Hopper " +
                    "is offline. Whoever runs this server sees your IP address (unless Tox runs through a VPN or " +
                    "proxy) and when you try to reach Grace Hopper. No message content is sent. Toxi cannot tell " +
                    "who runs the server.",
            ).performScrollTo().assertIsDisplayed()
            rule.onNodeWithText("Remove").assertDoesNotExist()

            rule.onNodeWithText("Agree").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            rule.onNodeWithText("Decline").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
            assertEquals(listOf(url), agreed)
            assertEquals(listOf(url), declined)
        }
        assertEquals(emptyList(), removed)
    }

    @Test
    fun `an agreed push URL is shown with what it means and can be removed`() {
        show(offline.copy(pushUrlApproved = PUSH_URL))

        rule.onNodeWithText("You agreed that Toxi calls this address to wake up Grace Hopper:")
            .performScrollTo()
            .assertIsDisplayed()
        rule.onNodeWithText(PUSH_URL).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Toxi calls it when you write to or call Grace Hopper while Grace Hopper is offline, at most once a " +
                "minute. Whoever runs this server sees your IP address (unless Tox runs through a VPN or proxy) " +
                "and when you try to reach Grace Hopper. No message content is sent. After “Remove”, Toxi stops " +
                "calling it and does not ask again for this address.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Agree").assertDoesNotExist()
        rule.onNodeWithText("Decline").assertDoesNotExist()

        rule.onNodeWithText("Remove").performScrollTo().performClick()
        assertEquals(listOf(PUSH_URL), removed)
        assertEquals(emptyList(), agreed)
    }

    @Test
    fun `a declined push URL is shown with the way to be asked again, which calls nothing`() {
        show(offline.copy(pushUrlDeclined = PUSH_URL))

        rule.onNodeWithText("Wake-up address").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "You declined this address of Grace Hopper. Toxi does not call it and does not ask again when Grace " +
                "Hopper sends it again:",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(PUSH_URL).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "With “Ask again”, Toxi asks you the next time Grace Hopper sends this address. It is not called " +
                "before you agree.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Agree").assertDoesNotExist()
        rule.onNodeWithText("Remove").assertDoesNotExist()

        rule.onNodeWithText("Ask again").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        assertEquals(listOf(PUSH_URL), askedAgain)
        assertEquals(emptyList(), agreed)
        // The whole section with its button in view.
        rule.onNodeWithText("Delete contact").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-push-url-declined-en")
    }

    @Test
    fun `an old decline is not shown once the contact sent a newer URL`() {
        val newer = "https://push.example/new"
        var state: ContactProfileState by mutableStateOf(
            offline.copy(pushUrlDeclined = PUSH_URL, pushUrlOffered = newer),
        )
        rule.setContent { ToxiTheme { Screen(state) } }

        rule.onNodeWithText(newer).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Agree").assertExists()
        rule.onNodeWithText(PUSH_URL).assertDoesNotExist()
        rule.onNodeWithText("Ask again").assertDoesNotExist()

        state = offline.copy(pushUrlDeclined = PUSH_URL, pushUrlApproved = newer)
        rule.onNodeWithText(newer).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Remove").assertExists()
        rule.onNodeWithText(PUSH_URL).assertDoesNotExist()
        rule.onNodeWithText("Ask again").assertDoesNotExist()
    }

    @Test
    fun `the offered push URL in English`() {
        show(offline.copy(pushUrlOffered = PUSH_URL))
        rule.onNodeWithText("Agree").performScrollTo().assertIsDisplayed()
        // The whole section with its buttons in view.
        rule.onNodeWithText("Delete contact").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-push-url-offered-en")
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-notnight-xxhdpi")
    fun `the offered push URL in German`() {
        show(offline.copy(pushUrlOffered = PUSH_URL))
        rule.onNodeWithText("Aufweck-Adresse").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Wenn du zustimmst, ruft Toxi diese Adresse auf, wenn du Grace Hopper schreibst oder anrufst, während " +
                "Grace Hopper offline ist. Wer diesen Server betreibt, sieht deine IP-Adresse (außer Tox läuft über " +
                "ein VPN oder einen Proxy) und wann du versuchst, Grace Hopper zu erreichen. Nachrichteninhalte " +
                "werden nicht gesendet. Toxi kann nicht erkennen, wer den Server betreibt.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Ablehnen").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Zustimmen").performScrollTo().assertIsDisplayed()
        // The whole section with its buttons in view.
        rule.onNodeWithText("Kontakt löschen").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-push-url-offered-de")
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the agreed push URL in German, dark`() {
        show(offline.copy(pushUrlApproved = PUSH_URL))
        rule.onNodeWithText("Entfernen").performScrollTo().assertIsDisplayed()
        // The whole section with its buttons in view.
        rule.onNodeWithText("Kontakt löschen").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "profile-contact-push-url-approved-de-dark")
    }

    private fun render(name: String, state: ContactProfileState) {
        show(state)
        rule.onNodeWithText("Message").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    private fun show(state: ContactProfileState) {
        rule.setContent { ToxiTheme { Screen(state) } }
        rule.waitForIdle()
    }

    @Composable
    private fun Screen(state: ContactProfileState) = ContactProfileScreen(
        state = state,
        onBack = { back++ },
        onMessage = { messages++ },
        onCopyKey = { copies++ },
        onDelete = { deletions++ },
        pushUrlActions = PushUrlActions(
            onAgree = { agreed += it },
            onDecline = { declined += it },
            onRemove = { removed += it },
            onAskAgain = { askedAgain += it },
        ),
        verificationActions = VerificationActions(
            onConfirm = { verifications++ },
            onScan = onScan,
            onRemove = { verificationsRemoved++ },
            onDismissScanResult = { scanResultsClosed++ },
        ),
    )
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.app.wake.PushRegistration
import im.toxi.app.wake.Reachability
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

private const val ALWAYS = "Always online (foreground service)"
private const val PUSH = "Wake-up via UnifiedPush"

/** Settings, Background: always online or wake-up via UnifiedPush, and what the screen says about either. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class ReachabilitySettingsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val calls = mutableListOf<String>()
    private val actions = SettingsActions(
        onReachability = { calls += "reach=$it" },
        onBatterySettings = { calls += "battery" },
    )

    private val withDistributor = SettingsState(
        batteryOptimization = BatteryOptimization.Off,
        wakeUp = WakeUpState(distributorAvailable = true),
    )
    private val registered = withDistributor.copy(
        wakeUp = WakeUpState(
            reachability = Reachability.UnifiedPush,
            distributorAvailable = true,
            distributor = "Example distributor",
            registration = PushRegistration.Registered,
            pushServer = "push.example",
        ),
    )

    private fun show(state: () -> SettingsState) {
        rule.setContent { ToxiTheme { SettingsScreen(state(), actions) } }
        rule.waitForIdle()
    }

    private fun dialog() = checkNotNull(ShadowDialog.getLatestDialog().window).decorView

    @Test
    fun `always online is the default, and without a distributor app wake-up is explained but not offered`() {
        show { SettingsState() }
        rule.onNodeWithText("Reachability").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(ALWAYS).performScrollTo().assertIsSelected()
        rule.onNodeWithText(PUSH).performScrollTo().assertIsNotSelected().assertIsNotEnabled()
        rule.onNodeWithText(
            "Wake-up needs a UnifiedPush distributor app such as ntfy, and none is installed. Toxi runs no server " +
                "of its own: the distributor app and the push server it uses would deliver the wake-ups.",
        ).performScrollTo().assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "settings-reachability-none-light")

        rule.onNodeWithText(PUSH).performClick()
        rule.onNodeWithText(ALWAYS).performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithTag(REACH_DIALOG_TAG).assertDoesNotExist()
    }

    @Test
    fun `wake-up is turned on only after the user read what it means`() {
        show { withDistributor }
        rule.onNodeWithTag(REACH_NOTE_TAG).assertDoesNotExist()
        rule.onNodeWithText(PUSH).performScrollTo().assertIsEnabled().performClick()

        rule.onNodeWithTag(REACH_DIALOG_TAG).assertExists()
        for (said in listOf(
            "In between it is offline and the permanent notification goes away.",
            "Toxi sends your contacts a push address each time they come online. From it they learn which push " +
                "server you use.",
            "Anyone who has the address can wake your phone. They cannot read anything through it",
            "The push server sees when someone wakes you.",
            "Contacts whose app does not support this – most apps apart from TRIfA and Toxi – reach you only " +
                "while Toxi is online.",
            "Toxi itself contacts no server for this; your distributor app does.",
            "you get a notification to open Toxi instead",
            "Android may then ask which distributor app to use.",
        )) {
            rule.onNodeWithTag(REACH_DIALOG_TAG).performScrollToNode(hasText(said, substring = true))
            rule.onNodeWithText(said, substring = true).assertExists()
        }
        // Without a password nothing is said about one.
        rule.onNodeWithText("Your profile has a password", substring = true).assertDoesNotExist()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithTag(REACH_DIALOG_TAG).assertDoesNotExist()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText(PUSH).performScrollTo().performClick()
        rule.onNodeWithText("Turn on").performClick()
        assertEquals(listOf("reach=UnifiedPush"), calls)
    }

    @Test
    fun `with a password the dialog says that a wake-up cannot unlock Toxi`() {
        show { withDistributor.copy(hasPassword = true) }
        rule.onNodeWithText(PUSH).performScrollTo().performClick()
        val said = "Your profile has a password: a wake-up cannot start Toxi by itself."
        rule.onNodeWithTag(REACH_DIALOG_TAG).performScrollToNode(hasText(said, substring = true))
        rule.onNodeWithText(said, substring = true).assertIsDisplayed()
        saveScreenshot(dialog(), "settings-reachability-dialog-light")
    }

    @Test
    fun `while wake-up is chosen the screen says where the registration stands`() {
        var state by mutableStateOf(registered)
        show { state }
        rule.onNodeWithText(PUSH).performScrollTo().assertIsSelected()
        rule.onNodeWithText(
            "Distributor app: Example distributor. Registered. Push server: push.example. Contacts are sent this " +
                "address each time they come online while Toxi is online.",
        ).performScrollTo().assertIsDisplayed()
        // The battery hint is about wake-up now.
        rule.onNodeWithText("With wake-up, Toxi is offline between uses", substring = true).assertExists()
        rule.onNodeWithText("Register again").assertDoesNotExist()
        rule.onNodeWithTag(REACH_STATUS_TAG).performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "settings-reachability-light")

        fun status(registration: PushRegistration, failure: String? = null, distributor: String? = null) {
            state = registered.copy(
                wakeUp = registered.wakeUp.copy(
                    registration = registration,
                    failure = failure,
                    distributor = distributor,
                    pushServer = null,
                ),
            )
            rule.waitForIdle()
        }

        // Before a distributor is saved, Android names none.
        status(PushRegistration.Pending)
        rule.onNodeWithText("Waiting for the distributor app to register Toxi. Until it has, Toxi stays online.")
            .assertExists()
        status(PushRegistration.Failed, failure = "NETWORK", distributor = "Example distributor")
        rule.onNodeWithText(
            "Distributor app: Example distributor. The distributor app could not register Toxi: there is no " +
                "network connection. Toxi stays online until it can.",
        ).assertExists()
        status(PushRegistration.Failed, failure = "VAPID_REQUIRED")
        rule.onNodeWithText("it asks for a server key that Toxi does not have", substring = true).assertExists()
        status(PushRegistration.NotHttps)
        rule.onNodeWithText("it shares only plain https addresses of up to 1000 bytes", substring = true)
            .assertExists()
        status(PushRegistration.TempUnavailable)
        rule.onNodeWithText("reports that its push server is unavailable for now", substring = true).assertExists()
        rule.onNodeWithText("Register again").assertDoesNotExist()

        // Ended by the distributor: the user can register again, without the dialog a second time.
        status(PushRegistration.Unregistered)
        rule.onNodeWithText(
            "The distributor app ended the registration. Toxi stays online until it is registered again.",
        ).assertExists()
        rule.onNodeWithText("Register again").performScrollTo().assertHasClickAction().performClick()
        rule.onNodeWithTag(REACH_DIALOG_TAG).assertDoesNotExist()
        assertEquals(listOf("reach=UnifiedPush"), calls)
    }

    @Test
    fun `choosing always online again is passed on at once`() {
        show { registered }
        rule.onNodeWithText(PUSH).performScrollTo().performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText(ALWAYS).performScrollTo().performClick()
        assertEquals(listOf("reach=AlwaysOnline"), calls)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `reachability in German`() {
        show { registered }
        rule.onNodeWithText("Erreichbarkeit").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Immer online (Vordergrunddienst)").performScrollTo().assertIsNotSelected()
        rule.onNodeWithText("Aufwecken per UnifiedPush").performScrollTo().assertIsSelected()
        rule.onNodeWithText("Verteiler-App: Example distributor. Registriert. Push-Server: push.example.", true)
            .performScrollTo()
            .assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "settings-reachability-de-dark")
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the dialog in German`() {
        show { withDistributor.copy(hasPassword = true) }
        rule.onNodeWithText("Aufwecken per UnifiedPush").performScrollTo().performClick()
        rule.onNodeWithText("Wer die Adresse hat, kann dein Telefon wecken.", substring = true).assertExists()
        rule.onNodeWithText("Einschalten").assertIsDisplayed()
        saveScreenshot(dialog(), "settings-reachability-dialog-de-dark")
        rule.onNodeWithText("Einschalten").performClick()
        assertEquals(listOf("reach=UnifiedPush"), calls)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-xxhdpi")
    fun `without a distributor app in German`() {
        show { SettingsState() }
        rule.onNodeWithText("Aufwecken braucht eine UnifiedPush-Verteiler-App wie ntfy", substring = true)
            .performScrollTo()
            .assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "settings-reachability-none-de-light")
    }
}

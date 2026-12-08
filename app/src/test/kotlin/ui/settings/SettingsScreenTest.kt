// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.settings.BootstrapNodeSource
import im.toxi.app.settings.FtAutoAccept
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.saveScreenshot
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.domain.tox.ProfileProtection
import im.toxi.domain.tox.ProxyType
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class SettingsScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    /** Every call the screen makes, in order, e.g. "udp=true". */
    private val calls = mutableListOf<String>()

    private val recording = SettingsActions(
        onBack = { calls += "back" },
        onTheme = { calls += "theme=$it" },
        onAccent = { calls += "accent=$it" },
        onAppIcon = { calls += "icon=$it" },
        isCurrentPassword = { it == "old" },
        onPassword = { calls += "password=$it" },
        onNospam = { calls += "nospam=%08X".format(it) },
        onDisableScreenshots = { calls += "screenshots=$it" },
        onRemoveMetadata = { calls += "metadata=$it" },
        onAnonymiseFileNames = { calls += "names=$it" },
        onSendTyping = { calls += "typing=$it" },
        onAutoAway = { calls += "away=$it" },
        onAutoAwaySeconds = { calls += "seconds=$it" },
        onFtAutoAccept = { calls += "ft=$it" },
        onConfirmCalling = { calls += "confirmCall=$it" },
        onRunAtStartup = { calls += "boot=$it" },
        onConfirmQuitting = { calls += "confirmQuit=$it" },
        onUdp = { calls += "udp=$it" },
        onProxyType = { calls += "proxy=$it" },
        onProxyAddress = { calls += "address=$it" },
        onProxyPort = { calls += "port=$it" },
        onBuiltInNodes = { calls += "nodes=builtin" },
        onImportNodes = { calls += "nodes=import" },
        onLicenses = { calls += "licenses" },
        onVpn = { calls += "vpn" },
        onBatterySettings = { calls += "battery" },
    )

    private val defaults = SettingsState(nospam = 0x12AB34CD, version = "Toxi v1.2.3 — 45")
    private val withProxy = defaults.copy(proxyType = ProxyType.SOCKS5, proxyAddress = "127.0.0.1", proxyPort = 9050)

    @Test
    fun `every switch passes its new value on once`() {
        show(defaults.copy(runAtStartup = true))

        for ((title, call) in listOf(
            "Block screenshots of Toxi" to "screenshots=true",
            "Remove metadata from files I send" to "metadata=false",
            "Anonymise file names" to "names=true",
            "Send typing notifications" to "typing=false",
            "Auto away" to "away=true",
            "Confirm call" to "confirmCall=false",
            "Run at boot" to "boot=false",
            "Confirm app quit" to "confirmQuit=false",
            "UDP enabled" to "udp=true",
        )) {
            calls.clear()
            rule.onNodeWithText(title).performScrollTo().performClick()
            assertEquals(listOf(call), calls, title)
        }
    }

    @Test
    fun `the metadata switches are on, off and on unless set otherwise, and say what they do`() {
        var state by mutableStateOf(defaults)
        show { state }

        rule.onNodeWithText("Remove metadata from files I send").performScrollTo().assertIsOn()
        rule.onNodeWithText("Anonymise file names").assertIsOff()
        rule.onNodeWithText("Send typing notifications").assertIsOn()
        // The formats that are cleaned, what stays, and what is asked about.
        for (said in listOf(
            "Pictures (JPEG, PNG, WebP, GIF)",
            "Videos and audio (MP4, MOV, M4A, 3GP)",
            "Toxi asks before sending a video with subtitles",
            "Documents (Word, Excel, PowerPoint, OpenDocument)",
            "Names on comments and tracked changes stay",
            "MKV, WebM, PDF, HEIC, AVIF and all other files cannot be cleaned: Toxi asks",
            "Only the contact you send the file to sees the name",
            "When off, Toxi does not send this.",
        )) {
            rule.onNodeWithText(said, substring = true).assertExists()
        }
        // One paragraph per kind of file, not one block: Android joins lines of a resource unless they are \n.
        for (paragraph in listOf("Pictures (", "Videos and audio (", "Documents (", "MKV, WebM")) {
            rule.onNodeWithText("\n\n$paragraph", substring = true).assertExists()
        }
        saveScreenshot(rule.activity.window.decorView, "settings-privacy-metadata-dark")

        state = defaults.copy(removeMetadata = false, anonymiseFileNames = true, sendTyping = false)
        rule.waitForIdle()
        rule.onNodeWithText("Remove metadata from files I send").assertIsOff()
        rule.onNodeWithText("Anonymise file names").assertIsOn()
        rule.onNodeWithText("Send typing notifications").assertIsOff()
    }

    @Test
    fun `switches show the stored values`() {
        show(defaults.copy(udpEnabled = true, confirmCalling = false))

        rule.onNodeWithText("UDP enabled").assertIsOn()
        rule.onNodeWithText("Confirm call").assertIsOff()
        rule.onNodeWithText("Confirm app quit").assertIsOn()
        rule.onNodeWithText("Toxi v1.2.3 — 45").assertExists()
    }

    @Test
    fun `the VPN screen is reached from the network section`() {
        show(defaults)
        rule.onNodeWithText("Use Tox only through a VPN, hand an .ovpn file to OpenVPN for Android")
            .performScrollTo()
            .performClick()
        assertEquals(listOf("vpn"), calls)
    }

    @Test
    fun `the background section says whether battery optimisation applies and leads to Android's settings`() {
        var state by mutableStateOf(defaults.copy(batteryOptimization = BatteryOptimization.On))
        show { state }

        rule.onNodeWithText("Background").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Battery optimisation is on for Toxi").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(
            "Toxi stays reachable through its foreground service, which shows the permanent notification. With " +
                "battery optimisation on, Android or the manufacturer may still stop it; then Toxi is offline " +
                "until it runs again. No push server is involved.",
        ).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Battery optimisation settings").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "settings-background-light")

        state = defaults.copy(batteryOptimization = BatteryOptimization.Off)
        rule.onNodeWithText("Battery optimisation is off for Toxi").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Some manufacturers still stop apps in the background.", substring = true).assertExists()
        rule.onNodeWithText("Battery optimisation is on for Toxi").assertDoesNotExist()

        state = defaults.copy(batteryOptimization = BatteryOptimization.Unknown)
        rule.onNodeWithText("Android does not say whether battery optimisation applies to Toxi")
            .performScrollTo()
            .assertIsDisplayed()

        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Battery optimisation settings").performScrollTo().assertHasClickAction().performClick()
        assertEquals(listOf("battery"), calls)
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the background section in German`() {
        show(defaults.copy(batteryOptimization = BatteryOptimization.Off))
        rule.onNodeWithText("Akku-Optimierung ist für Toxi aus").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Einstellungen zur Akku-Optimierung").performScrollTo().assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "settings-background-de-dark")
    }

    @Test
    fun `back is passed on`() {
        show(defaults)
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("back"), calls)
    }

    @Test
    fun `the theme is one of three and only a change is passed on`() {
        show(defaults.copy(theme = 2))

        rule.onNodeWithText("Dark").assertIsSelected().performClick()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("Light").assertIsNotSelected().performClick()
        rule.onNodeWithText("Follow system").performClick()
        assertEquals(listOf("theme=1", "theme=0"), calls)
    }

    @Test
    fun `the accent is chosen from nine labelled swatches`() {
        show(defaults.copy(accent = ToxiVariant.Green))

        for (variant in ToxiVariant.entries) {
            rule.onNodeWithTag(ACCENT_TAG + variant.key)
                .assertTextContains(rule.activity.getString(variant.label).replace("-", "-\u200B"))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        rule.onNodeWithTag(ACCENT_TAG + "green").assertIsSelected().performClick()
        assertEquals(emptyList(), calls)

        rule.onNodeWithTag(ACCENT_TAG + "yellow").assertIsNotSelected().performClick()
        assertEquals(listOf("accent=Yellow"), calls)
    }

    @Test
    fun `the app icon is chosen from nine labelled marks, apart from the accent`() {
        show(defaults.copy(accent = ToxiVariant.Green, appIcon = ToxiVariant.Red))

        for (variant in ToxiVariant.entries) {
            rule.onNodeWithTag(APP_ICON_TAG + variant.key)
                .assertTextContains(rule.activity.getString(variant.label).replace("-", "-\u200B"))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
        }
        rule.onNodeWithTag(APP_ICON_TAG + "red").assertIsSelected().performClick()
        rule.onNodeWithTag(APP_ICON_TAG + "green").assertIsNotSelected()
        assertEquals(emptyList(), calls)

        rule.onNodeWithTag(APP_ICON_TAG + "violet").performScrollTo().performClick()
        assertEquals(listOf("icon=Violet"), calls)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `auto-accept is picked in a sheet`() {
        show(defaults.copy(ftAutoAccept = FtAutoAccept.Images))

        rule.onNodeWithText("Auto-accept file transfers").performScrollTo().assertTextContains("Images").performClick()
        rule.onNodeWithText("You accept every file yourself.").assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-sheet-files-dark")

        // The one that is set already only closes the sheet.
        rule.onNodeWithText("Files named like pictures, such as .jpg or .png, are downloaded without asking.")
            .assertIsSelected()
            .performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("You accept every file yourself.").assertDoesNotExist()

        rule.onNodeWithText("Auto-accept file transfers").performClick()
        rule.onNodeWithText("Every file a contact sends is downloaded without asking.").performClick()
        assertEquals(listOf("ft=All"), calls)
        rule.onNodeWithText("You accept every file yourself.").assertDoesNotExist()
    }

    @Test
    fun `the proxy type is picked in a sheet`() {
        show(defaults)

        // Without a proxy there is nothing to enter.
        rule.onNodeWithText("Address").assertDoesNotExist()
        rule.onNodeWithText("Port").assertDoesNotExist()

        rule.onNodeWithText("Proxy").performScrollTo().performClick()
        rule.onNodeWithText("SOCKS5").assertIsNotSelected().performClick()
        assertEquals(listOf("proxy=SOCKS5"), calls)
        rule.onNodeWithText("HTTP").assertDoesNotExist()
    }

    @Test
    fun `UDP is locked while a proxy is set`() {
        show(withProxy)

        rule.onNodeWithText("UDP enabled")
            .performScrollTo()
            .assertIsOff()
            .assertIsNotEnabled()
            .performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Off while a proxy is set, because UDP would not go through the proxy.").assertExists()
    }

    @Test
    fun `the proxy address is passed on as typed`() {
        show(withProxy)
        rule.onNodeWithText("Address").performScrollTo().performTextReplacement("tor.local")
        rule.waitForIdle()
        assertEquals(listOf("address=tor.local"), calls)
    }

    @Test
    fun `only a valid proxy port is passed on, a bad one is marked at the field`() {
        show(withProxy)
        rule.onNodeWithText("Bad port").assertDoesNotExist()

        for (bad in listOf("70000", "0", "")) {
            rule.onNodeWithText("Port").performScrollTo().performTextReplacement(bad)
            rule.waitForIdle()
            rule.onNodeWithText("Port").assertTextContains("Bad port")
        }
        // Letters and a sixth digit are not taken at all.
        rule.onNodeWithText("Port").performTextInput("12a")
        rule.onNodeWithText("Port").performTextInput("123456")
        rule.waitForIdle()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("Port").performTextReplacement("8080")
        rule.waitForIdle()
        rule.onNodeWithText("Bad port").assertDoesNotExist()
        assertEquals(listOf("port=8080"), calls)
    }

    @Test
    fun `what toxcore says about the proxy stands at the field it is about`() {
        var state by mutableStateOf(withProxy)
        rule.setContent { ToxiTheme { SettingsScreen(state, recording) } }
        rule.onNodeWithText("Address").performScrollTo()

        for (message in listOf("Bad host", "Proxy not found", "Bad port", "Bad type")) {
            rule.onNodeWithText(message).assertDoesNotExist()
        }

        state = withProxy.copy(proxyStatus = ProxyStatus.BadHost)
        rule.onNodeWithText("Address").assertTextContains("Bad host")

        state = withProxy.copy(proxyStatus = ProxyStatus.NotFound)
        rule.onNodeWithText("Address").assertTextContains("Proxy not found")

        state = withProxy.copy(proxyStatus = ProxyStatus.BadPort)
        rule.onNodeWithText("Port").assertTextContains("Bad port")

        state = withProxy.copy(proxyStatus = ProxyStatus.BadType)
        rule.onNodeWithText("Bad type").assertExists()
        assertEquals(emptyList(), calls)
    }

    @Test
    fun `the auto-away time appears with the switch and takes whole seconds`() {
        var state by mutableStateOf(defaults)
        rule.setContent { ToxiTheme { SettingsScreen(state, recording) } }
        rule.onNodeWithText("Seconds").assertDoesNotExist()

        state = defaults.copy(autoAwayEnabled = true)
        rule.onNodeWithText("Seconds").performScrollTo().assertTextContains("180").performTextReplacement("60")
        rule.waitForIdle()
        assertEquals(listOf("seconds=60"), calls)

        rule.onNodeWithText("Seconds").performTextReplacement("")
        rule.waitForIdle()
        rule.onNodeWithText("Seconds").assertTextContains("Must be a positive number")
        assertEquals(listOf("seconds=60"), calls)
    }

    @Test
    @Config(qualifiers = "+night")
    fun `changing the password needs the current one and the new one twice`() {
        show(defaults.copy(hasPassword = true))
        // The password protects the profile file and nothing else, and the screen says so.
        rule.onNodeWithText(
            "Encrypts your Tox profile file on this device with your password: your keys, name and contact list. " +
                "Toxi asks for the password when it starts; without it the file cannot be opened, not even on this " +
                "device. The password does not protect messages or received files; how those are stored is " +
                "described below.",
        ).assertExists()
        rule.onNodeWithText("Change password").performScrollTo().performClick()

        rule.onNodeWithText("Current password").performTextInput("wrong")
        rule.onNodeWithText("Incorrect password").assertIsDisplayed()
        rule.onNodeWithText("New password").performTextInput("new")
        rule.onNodeWithText("Confirm new password").performTextInput("ne")
        rule.onNodeWithText("The passwords must match").assertIsDisplayed()
        rule.onNodeWithText("Confirm").assertIsNotEnabled()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-password-dark")

        // Typed the same twice, but the current one is still wrong.
        rule.onNodeWithText("Confirm new password").performTextReplacement("new")
        rule.onNodeWithText("The passwords must match").assertDoesNotExist()
        rule.onNodeWithText("Confirm").assertIsNotEnabled()

        rule.onNodeWithText("Current password").performTextReplacement("old")
        rule.onNodeWithText("Incorrect password").assertDoesNotExist()
        rule.onNodeWithText("Confirm").assertIsEnabled().performClick()

        assertEquals(listOf("password=new"), calls)
        rule.onNodeWithText("Current password").assertDoesNotExist()
    }

    @Test
    fun `removing the password is named and needs the current one`() {
        show(defaults.copy(hasPassword = true))
        rule.onNodeWithText("Change password").performScrollTo().performClick()

        rule.onNodeWithText("Remove password").assertIsNotEnabled()
        rule.onNodeWithText("Current password").performTextInput("old")
        // Without a password the profile is protected by this device, and what that does not cover is said.
        rule.onNodeWithText(
            "Without a password, your Tox profile file is protected only by a key held by this device's keystore. " +
                "That does not protect against someone who can use the unlocked phone, against malware running as " +
                "Toxi, or on a rooted device.",
        ).assertIsDisplayed()
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-password-remove-light")
        rule.onNodeWithText("Remove password").assertIsEnabled().performClick()

        assertEquals(listOf("password="), calls)
    }

    @Test
    fun `without a password one is set by typing it twice`() {
        show(
            defaults.copy(hasPassword = false, profileProtection = ProfileProtection.Device),
            recording.copy(isCurrentPassword = { it.isEmpty() }),
        )
        // How the profile is stored without a password, what that does not protect against, and that a password
        // protects more, is said before one is set.
        rule.onNodeWithText(
            "No password: your Tox profile file (your keys, name and contact list) is encrypted with a key held by " +
                "this device's keystore, in hardware where the device supports it. This protects the file if it is " +
                "copied off the device. It does not protect against someone who can use the unlocked phone, against " +
                "malware running as Toxi, or on a rooted device. A password protects more; Toxi then asks for it at " +
                "every start. If this device's keystore is reset, or the app's data is moved to another device, the " +
                "profile can only be restored from an export: export it (menu, Export Tox save) and keep the file " +
                "in a safe place.",
        ).assertExists()
        saveScreenshot(rule.activity.window.decorView, "settings-profile-device-light")
        rule.onNodeWithText("Set password").performScrollTo().performClick()

        rule.onNodeWithText("Current password").assertDoesNotExist()
        rule.onNodeWithText("Confirm").assertIsNotEnabled()
        rule.onNodeWithText("New password").performTextInput("secret")
        rule.onNodeWithText("Confirm").assertIsNotEnabled()
        rule.onNodeWithText("Confirm new password").performTextInput("secret")
        rule.onNodeWithText("Confirm").assertIsEnabled()

        rule.onNodeWithText("Cancel").performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("New password").assertDoesNotExist()
    }

    @Test
    fun `before Toxi has written the profile nothing is claimed about how it is stored`() {
        show(defaults.copy(hasPassword = false, profileProtection = ProfileProtection.Pending))
        rule.onNodeWithText(
            "No password. How your Tox profile file is protected is shown here once Toxi has written it.",
        ).assertExists()
        rule.onNodeWithText("encrypted with a key held by", substring = true).assertDoesNotExist()
    }

    @Test
    fun `a profile whose device protection could not be set up is said to be unencrypted, with the cause`() {
        show(defaults.copy(hasPassword = false, profileProtection = ProfileProtection.Unprotected("Keystore")))
        rule.onNodeWithText(
            "No password: your Tox profile file (your keys, name and contact list) is stored unencrypted on this " +
                "device, because its protection with this device's keystore could not be set up (Keystore). Toxi " +
                "tries again at every start. A password would encrypt the file.",
        ).assertExists()
        saveScreenshot(rule.activity.window.decorView, "settings-profile-unprotected-light")
    }

    @Test
    @Config(qualifiers = "de-w411dp-h891dp-night-xxhdpi")
    fun `the protection of the profile in German`() {
        show(defaults.copy(hasPassword = false, profileProtection = ProfileProtection.Device))
        rule.onNodeWithText("Kein Passwort: Deine Tox-Profildatei", substring = true).assertExists()
        rule.onNodeWithText("Es schützt nicht vor jemandem, der das entsperrte Telefon benutzen kann", substring = true)
            .assertExists()
        rule.onNodeWithText("Passwort festlegen").performScrollTo()
        saveScreenshot(rule.activity.window.decorView, "settings-profile-device-de-dark")
    }

    @Test
    @Config(qualifiers = "+night")
    fun `the NoSpam is saved as eight hex digits that differ from the current ones`() {
        show(defaults)
        rule.onNodeWithText("NoSpam").performScrollTo().assertTextContains("12AB34CD", substring = true).performClick()

        rule.onNodeWithText("Save").assertIsNotEnabled()
        rule.onNodeWithText("8 characters, 0–9 and A–F").performTextReplacement("0000bee")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        // Lower case is turned into upper case; anything but hex digits and a ninth digit are not taken.
        rule.onNodeWithText("8 characters, 0–9 and A–F").performTextInput("f")
        rule.onNodeWithText("8 characters, 0–9 and A–F").performTextInput("g")
        rule.onNodeWithText("8 characters, 0–9 and A–F").performTextInput("1")
        rule.onNodeWithText("8 characters, 0–9 and A–F").assertTextContains("0000BEEF")
        saveScreenshot(checkNotNull(ShadowDialog.getLatestDialog().window).decorView, "settings-nospam-dark")
        rule.onNodeWithText("Save").assertIsEnabled().performClick()

        assertEquals(listOf("nospam=0000BEEF"), calls)
        rule.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun `the keyboard's action key saves a valid NoSpam`() {
        show(defaults)
        rule.onNodeWithText("NoSpam").performScrollTo().performClick()

        rule.onNodeWithText("8 characters, 0–9 and A–F").performImeAction()
        assertEquals(emptyList(), calls)

        rule.onNodeWithText("8 characters, 0–9 and A–F").performTextReplacement("FFFFFFFF")
        rule.onNodeWithText("8 characters, 0–9 and A–F").performImeAction()
        assertEquals(listOf("nospam=FFFFFFFF"), calls)
    }

    @Test
    fun `without a running Tox the NoSpam cannot be opened`() {
        show(defaults.copy(nospam = null))

        rule.onNodeWithText("NoSpam")
            .performScrollTo()
            .assertTextContains("Disabled due to an error starting Tox")
            .assertIsNotEnabled()
            .performClick()
        rule.onNodeWithText("Save").assertDoesNotExist()
    }

    @Test
    fun `bootstrap nodes come built in or from a file the user picks`() {
        var state by mutableStateOf(defaults)
        rule.setContent { ToxiTheme { SettingsScreen(state, recording) } }

        rule.onNodeWithText("Built-in").performScrollTo().assertIsSelected().performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("User-provided").performScrollTo().assertIsNotSelected().performClick()
        assertEquals(listOf("nodes=import"), calls)

        state = defaults.copy(nodeImportError = NodeImportError.NoNodes)
        rule.onNodeWithText("This file has no usable bootstrap nodes in the expected format.").assertExists()
        state = defaults.copy(nodeImportError = NodeImportError.CopyFailed)
        rule.onNodeWithText("Error importing nodes").assertExists()

        calls.clear()
        state = defaults.copy(bootstrapNodeSource = BootstrapNodeSource.UserProvided)
        rule.onNodeWithText("Error importing nodes").assertDoesNotExist()
        rule.onNodeWithText("User-provided").performScrollTo().assertIsSelected().performClick()
        assertEquals(emptyList(), calls)
        rule.onNodeWithText("Built-in").performScrollTo().performClick()
        assertEquals(listOf("nodes=builtin"), calls)
    }

    @Test
    fun `while Tox restarts the screen says so wherever it is scrolled to`() {
        show(defaults.copy(applying = true))
        rule.onNodeWithText("Reconnecting with the new network settings…").assertIsDisplayed()

        // Where the user is after changing the network settings, which cause the restart.
        rule.onNodeWithText("UDP enabled").performScrollTo()
        rule.onNodeWithText("Version").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Reconnecting with the new network settings…").assertIsDisplayed()
        rule.onNodeWithText("Appearance").assertIsNotDisplayed()
    }

    @Test
    fun `the licences are opened from the about section, but not while Tox restarts`() {
        var state by mutableStateOf(defaults)
        show { state }
        rule.onNodeWithText("Open-source licenses").performScrollTo()
            .assertTextContains("Toxi's license and the components of other authors it contains.")
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(listOf("licenses"), calls)

        // The settings close by themselves when the restart is done; nothing may be opened over them.
        state = defaults.copy(applying = true)
        rule.waitForIdle()
        rule.onNodeWithText("Open-source licenses").assertIsNotEnabled().performClick()
        assertEquals(listOf("licenses"), calls)
    }

    @Test
    fun `while Tox restarts the password and the NoSpam cannot be changed`() {
        var state by mutableStateOf(defaults)
        show { state }
        rule.onNodeWithText("NoSpam").performScrollTo().performClick()
        rule.onNodeWithText("Save").assertExists()

        state = defaults.copy(applying = true)
        rule.waitForIdle()
        // The dialog that was open is gone with the restart.
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNodeWithText(
            "NoSpam",
        ).assertIsNotEnabled().assertTextContains("12AB34CD", substring = true).performClick()
        rule.onNodeWithText("Set password").assertIsNotEnabled().performClick()
        rule.onNodeWithText("Save").assertDoesNotExist()
        rule.onNodeWithText("New password").assertDoesNotExist()
        rule.onNodeWithText("Disabled due to an error starting Tox").assertDoesNotExist()
        // Settings that have nothing to do with Tox stay usable.
        rule.onNodeWithText("Block screenshots of Toxi").assertIsEnabled()
    }

    @Test
    @Config(qualifiers = "+night")
    fun `settings in the dark theme`() = render("settings-dark", defaults)

    @Test
    fun `settings in the light theme`() = render("settings-light", defaults)

    @Test
    @Config(qualifiers = "w411dp-h3600dp-night-xxhdpi")
    fun `all settings in the dark theme`() = render("settings-dark-full", busy)

    @Test
    @Config(qualifiers = "w411dp-h3600dp-xxhdpi")
    fun `all settings in the light theme`() = render("settings-light-full", busy)

    @Test
    @Config(qualifiers = "w411dp-h3600dp-night-xxhdpi")
    fun `all settings in the yellow variant at night`() =
        render("settings-dark-yellow-full", busy.copy(accent = ToxiVariant.Yellow), ToxiVariant.Yellow)

    @Test
    @Config(qualifiers = "w411dp-h3600dp-xxhdpi")
    fun `all settings in the green variant by day`() =
        render("settings-light-green-full", busy.copy(accent = ToxiVariant.Green), ToxiVariant.Green)

    @Test
    @Config(qualifiers = "w360dp-h18000dp-night-xhdpi", fontScale = 2f)
    fun `all settings with the largest font`() {
        render("settings-dark-large-font-full", busy)
        // Nothing is cut off: the pickers wrap and the last row is still there.
        rule.onNodeWithTag(APP_ICON_TAG + "white").assertIsDisplayed()
        rule.onNodeWithText("Toxi v1.2.3 — 45").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "ar-ldrtl-w411dp-h3600dp-night-xxhdpi")
    fun `all settings from right to left`() {
        rule.setContent { ToxiTheme { SettingsScreen(busy, recording) } }
        rule.waitForIdle()
        rule.onNodeWithTag(ACCENT_TAG + "yellow").assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, "settings-dark-rtl-full")
    }

    /** Everything that can show at once: a password, auto-away with its time, a proxy with a problem. */
    private val busy = withProxy.copy(
        hasPassword = true,
        appIcon = ToxiVariant.Violet,
        autoAwayEnabled = true,
        ftAutoAccept = FtAutoAccept.Images,
        proxyStatus = ProxyStatus.NotFound,
        nodeImportError = NodeImportError.NoNodes,
    )

    private fun render(name: String, state: SettingsState, variant: ToxiVariant = ToxiVariant.Default) {
        rule.setContent { ToxiTheme(variant) { SettingsScreen(state, recording) } }
        rule.waitForIdle()
        rule.onAllNodesWithText("Settings")[0].assertIsDisplayed()
        saveScreenshot(rule.activity.window.decorView, name)
    }

    @Test
    fun `the note on stored messages says how the database in use is stored and no more`() {
        var state by mutableStateOf(defaults.copy(databaseProtection = DatabaseProtection.Encrypted))
        show { state }

        rule.onNodeWithTag(DATABASE_NOTE_TAG).performScrollTo().assertHasNoClickAction()
        rule.onNodeWithText("Messages on this device").assertExists()
        rule.onNodeWithText("a database that Toxi encrypts", substring = true).assertExists()
        // What it protects against, where the key is, and what it does not protect against.
        for (part in listOf(
            "protects the database file against being read from a copy of the storage or from a backup",
            "held by this device's keystore, in hardware where the device supports it",
            "does not protect against someone who can use the unlocked phone",
            "against malware running as Toxi",
            "or on a rooted device",
        )) {
            rule.onNodeWithText(part, substring = true).assertExists()
        }
        rule.onNodeWithText("Received files and avatars are stored unencrypted.", substring = true).assertExists()
        saveScreenshot(rule.activity.window.decorView, "settings-database-note")

        state = state.copy(databaseProtection = DatabaseProtection.EncryptedWithPlaintextLeftover)
        rule.waitForIdle()
        rule.onNodeWithText(
            "unencrypted copy of the database could not be deleted yet",
            substring = true,
        ).assertExists()

        state = state.copy(databaseProtection = DatabaseProtection.EncryptedWithUnverifiedPlaintext)
        rule.waitForIdle()
        rule.onNodeWithText("Toxi does not use it and has not deleted it", substring = true).assertExists()

        state = state.copy(databaseProtection = DatabaseProtection.NotEncrypted)
        rule.waitForIdle()
        rule.onNodeWithText("are stored unencrypted on this device", substring = true).assertExists()
        rule.onNodeWithText("a database that Toxi encrypts", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the password hints no longer speak for the message database`() {
        var state by mutableStateOf(defaults.copy(hasPassword = true))
        show { state }
        rule.onNodeWithText("The password does not protect messages or received files", substring = true).assertExists()
        state = state.copy(hasPassword = false, profileProtection = ProfileProtection.Device)
        rule.waitForIdle()
        rule.onNodeWithText("A password protects more", substring = true).assertExists()
        rule.onNodeWithText("are not encrypted by Toxi", substring = true).assertDoesNotExist()
    }

    private fun show(state: () -> SettingsState) {
        rule.setContent { ToxiTheme { SettingsScreen(state(), recording) } }
        rule.waitForIdle()
    }

    private fun show(state: SettingsState, actions: SettingsActions = recording) {
        rule.setContent { ToxiTheme { SettingsScreen(state, actions) } }
        rule.waitForIdle()
    }
}

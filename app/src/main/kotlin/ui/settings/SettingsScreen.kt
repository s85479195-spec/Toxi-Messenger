// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.db.DatabaseProtection
import im.toxi.app.lock.AppLockTimeout
import im.toxi.app.lock.LockAvailability
import im.toxi.app.settings.BootstrapNodeSource
import im.toxi.app.settings.FtAutoAccept
import im.toxi.app.settings.NotificationContent
import im.toxi.app.settings.ToxiVariant
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.RadioRow
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.SwitchRow
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.wake.PushRegistration
import im.toxi.app.wake.Reachability
import im.toxi.domain.tox.ProfileProtection
import im.toxi.domain.tox.ProxyType
import kotlinx.coroutines.flow.drop

/** Why a file was not taken as the list of bootstrap nodes. */
enum class NodeImportError { NoNodes, CopyFailed }

/** Whether Android's battery optimisation applies to Toxi (`PowerManager.isIgnoringBatteryOptimizations`). */
enum class BatteryOptimization {
    /** Toxi is exempt: Android does not restrict it to save battery. */
    Off,
    On,

    /** Android did not answer. */
    Unknown,
}

/** What the background section shows about wake-up via UnifiedPush (T5 part 2). */
@Immutable
data class WakeUpState(
    val reachability: Reachability = Reachability.AlwaysOnline,
    /** Whether a UnifiedPush distributor app is installed; without one wake-up is not offered. */
    val distributorAvailable: Boolean = false,
    /** The name of the distributor app Toxi registered with, if Android names it. */
    val distributor: String? = null,
    val registration: PushRegistration = PushRegistration.None,
    /** The host of the push address, when there is one Toxi shares. */
    val pushServer: String? = null,
    /** The distributor's reason with [PushRegistration.Failed] (a `FailedReason` name). */
    val failure: String? = null,
)

/** Everything the settings screen shows. */
@Immutable
data class SettingsState(
    /** 0 follows the system, 1 is light, 2 is dark. */
    val theme: Int = 2,
    val accent: ToxiVariant = ToxiVariant.Default,
    val appIcon: ToxiVariant = ToxiVariant.Default,
    val hasPassword: Boolean = false,
    /** How the profile file is stored, as of Tox's last write of it; without a password the row says exactly this. */
    val profileProtection: ProfileProtection = ProfileProtection.Pending,
    /** How the message database in use is stored; the note below the password says exactly this. */
    val databaseProtection: DatabaseProtection = DatabaseProtection.NotEncrypted,
    /** Null when Tox is not running; the NoSpam cannot be read or changed then. */
    val nospam: Int? = 0,
    val disableScreenshots: Boolean = false,
    val appLock: AppLockSettings = AppLockSettings(),
    val notificationContent: NotificationContent = NotificationContent.NameAndMessage,
    val removeMetadata: Boolean = true,
    val anonymiseFileNames: Boolean = false,
    val sendTyping: Boolean = true,
    val autoAwayEnabled: Boolean = false,
    val autoAwaySeconds: Long = 180,
    val ftAutoAccept: FtAutoAccept = FtAutoAccept.None,
    val confirmCalling: Boolean = true,
    val runAtStartup: Boolean = false,
    val confirmQuitting: Boolean = true,
    /** Read when the screen is shown and each time the user comes back to it, e.g. from Android's settings. */
    val batteryOptimization: BatteryOptimization = BatteryOptimization.Unknown,
    val wakeUp: WakeUpState = WakeUpState(),
    val udpEnabled: Boolean = false,
    val proxyType: ProxyType = ProxyType.None,
    val proxyAddress: String = "",
    val proxyPort: Int = 0,
    /** What toxcore says about the proxy settings as they are stored. */
    val proxyStatus: ProxyStatus = ProxyStatus.Good,
    val bootstrapNodeSource: BootstrapNodeSource = BootstrapNodeSource.BuiltIn,
    val nodeImportError: NodeImportError? = null,
    /** Tox is being restarted with the new network settings; the screen closes when it is done. */
    val applying: Boolean = false,
    /** "Toxi v1.2 — 34". */
    val version: String = "",
)

/** The app lock as the settings show it. */
@Immutable
data class AppLockSettings(
    val enabled: Boolean = false,
    val timeout: AppLockTimeout = AppLockTimeout.Default,
    /** Read when the screen is shown and each time the user comes back to it, e.g. from Android's settings. */
    val availability: LockAvailability = LockAvailability.Available,
    /** Below Android 13 the app lock also blocks screenshots (lock/WindowProtection.kt). */
    val blocksScreenshots: Boolean = false,
)

/** What the settings screen can ask for. Each is called once per change, with the new value. */
@Immutable
data class SettingsActions(
    val onBack: () -> Unit = {},
    val onTheme: (Int) -> Unit = {},
    val onAccent: (ToxiVariant) -> Unit = {},
    val onAppIcon: (ToxiVariant) -> Unit = {},
    /** Whether the text is the profile's current password; the empty text stands for "no password". */
    val isCurrentPassword: (String) -> Boolean = { it.isEmpty() },
    /** The new password; empty removes it. */
    val onPassword: (String) -> Unit = {},
    val onNospam: (Int) -> Unit = {},
    val onDisableScreenshots: (Boolean) -> Unit = {},
    /** On: only after Android confirmed the screen lock (SettingsFragment asks). */
    val onAppLock: (Boolean) -> Unit = {},
    val onAppLockTimeout: (AppLockTimeout) -> Unit = {},
    val onNotificationContent: (NotificationContent) -> Unit = {},
    val onRemoveMetadata: (Boolean) -> Unit = {},
    val onAnonymiseFileNames: (Boolean) -> Unit = {},
    val onSendTyping: (Boolean) -> Unit = {},
    val onAutoAway: (Boolean) -> Unit = {},
    val onAutoAwaySeconds: (Long) -> Unit = {},
    val onFtAutoAccept: (FtAutoAccept) -> Unit = {},
    val onConfirmCalling: (Boolean) -> Unit = {},
    val onRunAtStartup: (Boolean) -> Unit = {},
    val onConfirmQuitting: (Boolean) -> Unit = {},
    val onUdp: (Boolean) -> Unit = {},
    val onProxyType: (ProxyType) -> Unit = {},
    val onProxyAddress: (String) -> Unit = {},
    /** Only called with a port from 1 to 65535. */
    val onProxyPort: (Int) -> Unit = {},
    val onBuiltInNodes: () -> Unit = {},
    /** Let the user pick a JSON file with bootstrap nodes. */
    val onImportNodes: () -> Unit = {},
    /** Show the open-source licences. */
    val onLicenses: () -> Unit = {},
    val onVpn: () -> Unit = {},
    /** Open Android's list of apps and their battery optimisation. */
    val onBatterySettings: () -> Unit = {},
    /** Wake-up via UnifiedPush only after the user confirmed what it means. */
    val onReachability: (Reachability) -> Unit = {},
)

private enum class Overlay {
    None,
    Password,
    Nospam,
    AppLockTimeout,
    NotificationContent,
    FtAutoAccept,
    ProxyType,
    WakeUp,
}

private const val MAX_PORT = 65535
private const val MAX_PORT_DIGITS = 5
private const val MAX_SECONDS_DIGITS = 9

/** Keeps a field to at most [max] digits. */
private fun digits(max: Int) = InputTransformation {
    val text = asCharSequence()
    if (text.length > max || text.any { it !in '0'..'9' }) revertAllChanges()
}

/**
 * The settings, in groups: appearance, privacy and security, chats and
 * files, calls, general, background, network, about. Every explanation says what the
 * code does and nothing more. A change is passed on at once; there is no
 * "save" for the screen as a whole. The network settings need Tox to
 * restart, which happens when the screen is left.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    state: SettingsState,
    actions: SettingsActions,
    modifier: Modifier = Modifier,
    snackbarState: SnackbarHostState = remember { SnackbarHostState() },
) {
    var overlay by rememberSaveable { mutableStateOf(Overlay.None) }
    ToxiScaffold(
        modifier = modifier,
        title = stringResource(R.string.settings),
        onBack = actions.onBack,
        snackbarState = snackbarState,
    ) { padding ->
        // The notice of the restart stands above the scrolling settings, not in them: the network settings
        // that cause it are at the far end, and that is where the user is when it shows.
        val direction = LocalLayoutDirection.current
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (state.applying) Banner(stringResource(R.string.settings_applying), icon = ToxiIcons.Refresh)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(
                    Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = padding.calculateStartPadding(direction),
                            end = padding.calculateEndPadding(direction),
                            bottom = padding.calculateBottomPadding() + Spacing.xl,
                        )
                        .widthIn(max = 600.dp)
                        .fillMaxWidth(),
                ) {
                    AppearanceSection(state, actions)
                    PrivacySection(
                        state,
                        actions,
                        onPassword = { overlay = Overlay.Password },
                        onNospam = { overlay = Overlay.Nospam },
                        onAppLockTimeout = { overlay = Overlay.AppLockTimeout },
                        onNotificationContent = { overlay = Overlay.NotificationContent },
                    )
                    ChatsSection(state, actions) { overlay = Overlay.FtAutoAccept }
                    Section(stringResource(R.string.settings_section_calls)) {
                        SwitchRow(
                            stringResource(R.string.pref_confirm_calling),
                            state.confirmCalling,
                            actions.onConfirmCalling,
                            supporting = stringResource(R.string.settings_confirm_call_hint),
                            leading = { RowIcon(ToxiIcons.Phone) },
                        )
                    }
                    Section(stringResource(R.string.pref_heading_general)) {
                        SwitchRow(
                            stringResource(R.string.pref_run_at_startup),
                            state.runAtStartup,
                            actions.onRunAtStartup,
                            supporting = stringResource(R.string.settings_run_at_boot_hint),
                            leading = { RowIcon(ToxiIcons.Play) },
                        )
                        SwitchRow(
                            stringResource(R.string.pref_confirm_quitting),
                            state.confirmQuitting,
                            actions.onConfirmQuitting,
                            supporting = stringResource(R.string.settings_confirm_quit_hint),
                            leading = { RowIcon(ToxiIcons.LogOut) },
                        )
                    }
                    BackgroundSection(state, actions) { overlay = Overlay.WakeUp }
                    NetworkSection(state, actions) { overlay = Overlay.ProxyType }
                    Section(stringResource(R.string.settings_section_about)) {
                        ListRow(
                            stringResource(R.string.settings_version),
                            supporting = state.version,
                            leading = { RowIcon(ToxiIcons.Info) },
                        )
                        RowDivider()
                        // Not while Tox restarts: the settings close by themselves when that is done.
                        ListRow(
                            stringResource(R.string.licenses_title),
                            supporting = stringResource(R.string.licenses_row_hint),
                            leading = { RowIcon(ToxiIcons.File) },
                            trailing = { RowIcon(ToxiIcons.ChevronRight) },
                            onClick = actions.onLicenses,
                            enabled = !state.applying,
                        )
                    }
                }
            }
        }
    }

    val close = { overlay = Overlay.None }
    // The dialogs that change Tox are not shown while it is being restarted; their rows are disabled then.
    val changesTox = overlay == Overlay.Password || overlay == Overlay.Nospam
    when (if (state.applying && changesTox) Overlay.None else overlay) {
        Overlay.None -> Unit

        Overlay.Password -> PasswordDialog(state.hasPassword, actions.isCurrentPassword, onDismiss = close) {
            close()
            actions.onPassword(it)
        }

        Overlay.Nospam -> state.nospam?.let { current ->
            NospamDialog(current, onDismiss = close) {
                close()
                actions.onNospam(it)
            }
        }

        Overlay.AppLockTimeout -> ToxiBottomSheet(close, title = stringResource(R.string.app_lock_timeout_title)) {
            Text(
                stringResource(R.string.app_lock_timeout_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
            )
            Column(Modifier.selectableGroup()) {
                for (option in AppLockTimeout.entries) {
                    RadioRow(
                        appLockTimeoutLabel(option),
                        selected = state.appLock.timeout == option,
                        onClick = {
                            close()
                            if (state.appLock.timeout != option) actions.onAppLockTimeout(option)
                        },
                        supporting = if (option == AppLockTimeout.Immediately) {
                            stringResource(R.string.app_lock_timeout_immediately_hint)
                        } else {
                            null
                        },
                    )
                }
            }
        }

        // Open all the way and scrolling: the choices are only of use side by side, and with their explanations
        // they are taller than half a screen.
        Overlay.NotificationContent -> ToxiBottomSheet(
            close,
            title = stringResource(R.string.notification_content_title),
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.notification_content_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
                )
                Column(Modifier.selectableGroup()) {
                    for (option in NotificationContent.entries) {
                        RadioRow(
                            notificationContentLabel(option),
                            selected = state.notificationContent == option,
                            onClick = {
                                close()
                                if (state.notificationContent != option) actions.onNotificationContent(option)
                            },
                            supporting = notificationContentHint(option),
                        )
                    }
                }
            }
        }

        Overlay.FtAutoAccept -> ToxiBottomSheet(close, title = stringResource(R.string.pref_heading_ft_auto_accept)) {
            Column(Modifier.selectableGroup()) {
                for (option in FtAutoAccept.entries) {
                    RadioRow(
                        ftAutoAcceptLabel(option),
                        selected = state.ftAutoAccept == option,
                        onClick = {
                            close()
                            if (state.ftAutoAccept != option) actions.onFtAutoAccept(option)
                        },
                        supporting = stringResource(
                            when (option) {
                                FtAutoAccept.None -> R.string.settings_ft_none_hint
                                FtAutoAccept.Images -> R.string.settings_ft_images_hint
                                FtAutoAccept.All -> R.string.settings_ft_all_hint
                            },
                        ),
                    )
                }
            }
        }

        Overlay.WakeUp -> WakeUpDialog(hasPassword = state.hasPassword, onDismiss = close) {
            close()
            actions.onReachability(Reachability.UnifiedPush)
        }

        Overlay.ProxyType -> ToxiBottomSheet(close, title = stringResource(R.string.pref_heading_proxy)) {
            Column(Modifier.selectableGroup()) {
                for (option in ProxyType.entries) {
                    RadioRow(
                        proxyTypeLabel(option),
                        selected = state.proxyType == option,
                        onClick = {
                            close()
                            if (state.proxyType != option) actions.onProxyType(option)
                        },
                    )
                }
            }
        }
    }
}

/**
 * Whether Android's battery optimisation applies to Toxi, and the way to Android's settings for it. Toxi does
 * not ask for the exemption itself (no REQUEST_IGNORE_BATTERY_OPTIMIZATIONS): the user decides there. Below,
 * how Toxi is reachable: always online (the default) or woken through UnifiedPush ([onWakeUp] asks first).
 */
@Composable
private fun BackgroundSection(state: SettingsState, actions: SettingsActions, onWakeUp: () -> Unit) {
    val wakeUp = state.wakeUp.reachability == Reachability.UnifiedPush
    Section(stringResource(R.string.background_section)) {
        ListRow(
            stringResource(
                when (state.batteryOptimization) {
                    BatteryOptimization.Off -> R.string.background_optimisation_off
                    BatteryOptimization.On -> R.string.background_optimisation_on
                    BatteryOptimization.Unknown -> R.string.background_optimisation_unknown
                },
            ),
            supporting = stringResource(
                when (state.batteryOptimization) {
                    BatteryOptimization.Off -> if (wakeUp) {
                        R.string.background_optimisation_off_wake_hint
                    } else {
                        R.string.background_optimisation_off_hint
                    }
                    BatteryOptimization.On -> if (wakeUp) {
                        R.string.background_optimisation_on_wake_hint
                    } else {
                        R.string.background_optimisation_on_hint
                    }
                    BatteryOptimization.Unknown -> if (wakeUp) {
                        R.string.background_optimisation_unknown_wake_hint
                    } else {
                        R.string.background_optimisation_unknown_hint
                    }
                },
            ),
            leading = {
                RowIcon(
                    when (state.batteryOptimization) {
                        BatteryOptimization.Off -> ToxiIcons.CircleCheck
                        BatteryOptimization.On -> ToxiIcons.Alert
                        BatteryOptimization.Unknown -> ToxiIcons.Info
                    },
                )
            },
        )
        RowDivider()
        ListRow(
            stringResource(R.string.background_open_settings),
            supporting = stringResource(R.string.background_open_settings_hint),
            leading = { RowIcon(ToxiIcons.Settings) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = actions.onBatterySettings,
        )
        RowDivider()
        ReachabilityChoice(state.wakeUp, actions, onWakeUp)
    }
}

/**
 * Always online or wake-up via UnifiedPush. Wake-up is offered only with a distributor app installed (otherwise
 * the text says what it would need); while it is chosen, where the registration stands.
 */
@Composable
private fun ReachabilityChoice(wakeUp: WakeUpState, actions: SettingsActions, onWakeUp: () -> Unit) {
    val pushChosen = wakeUp.reachability == Reachability.UnifiedPush
    ListRow(stringResource(R.string.reach_heading), leading = { RowIcon(ToxiIcons.Bell) })
    Column(Modifier.selectableGroup()) {
        RadioRow(
            stringResource(R.string.reach_always),
            selected = !pushChosen,
            onClick = { if (pushChosen) actions.onReachability(Reachability.AlwaysOnline) },
            supporting = stringResource(R.string.reach_always_hint),
        )
        RadioRow(
            stringResource(R.string.reach_push),
            selected = pushChosen,
            onClick = { if (!pushChosen) onWakeUp() },
            supporting = stringResource(R.string.reach_push_hint),
            enabled = pushChosen || wakeUp.distributorAvailable,
        )
    }
    if (!pushChosen && !wakeUp.distributorAvailable) {
        Note(stringResource(R.string.reach_no_distributor), modifier = Modifier.testTag(REACH_NOTE_TAG))
    }
    if (pushChosen) {
        Note(wakeUpStatus(wakeUp), modifier = Modifier.testTag(REACH_STATUS_TAG))
        if (wakeUp.registration in RETRYABLE) {
            // Already confirmed once: no dialog again. The distributor may ask, if none is saved any more.
            ListRow(
                stringResource(R.string.reach_register_again),
                leading = { RowIcon(ToxiIcons.Refresh) },
                onClick = { actions.onReachability(Reachability.UnifiedPush) },
            )
        }
    }
}

/** Registrations that ended without an address Toxi shares; the user can ask for one again. */
private val RETRYABLE = setOf(PushRegistration.Failed, PushRegistration.NotHttps, PushRegistration.Unregistered)

@Composable
private fun wakeUpStatus(wakeUp: WakeUpState): String {
    val status = when (wakeUp.registration) {
        PushRegistration.None, PushRegistration.Pending -> stringResource(R.string.reach_status_pending)
        PushRegistration.Registered -> stringResource(R.string.reach_status_registered, wakeUp.pushServer.orEmpty())
        PushRegistration.Failed -> stringResource(
            R.string.reach_status_failed,
            stringResource(
                when (wakeUp.failure) {
                    "NETWORK" -> R.string.reach_failed_network
                    "ACTION_REQUIRED" -> R.string.reach_failed_action
                    "VAPID_REQUIRED" -> R.string.reach_failed_vapid
                    else -> R.string.reach_failed_internal
                },
            ),
        )
        PushRegistration.NotHttps -> stringResource(R.string.reach_status_not_https)
        PushRegistration.Unregistered -> stringResource(R.string.reach_status_unregistered)
        PushRegistration.TempUnavailable -> stringResource(R.string.reach_status_unavailable)
    }
    val distributor = wakeUp.distributor?.let { stringResource(R.string.reach_distributor_name, it) }
    return listOfNotNull(distributor, status).joinToString(" ")
}

/** What wake-up via UnifiedPush means, before it is turned on. Nothing changes unless the user confirms. */
@Composable
private fun WakeUpDialog(hasPassword: Boolean, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    ToxiDialog(
        title = stringResource(R.string.reach_dialog_title),
        confirmText = stringResource(R.string.reach_dialog_confirm),
        onConfirm = onConfirm,
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = onDismiss,
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).testTag(REACH_DIALOG_TAG),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            val points = listOfNotNull(
                R.string.reach_dialog_running,
                R.string.reach_dialog_address,
                R.string.reach_dialog_anyone,
                R.string.reach_dialog_server,
                R.string.reach_dialog_others,
                R.string.reach_dialog_no_server,
                R.string.reach_dialog_refused,
                if (hasPassword) R.string.reach_dialog_password else null,
                R.string.reach_dialog_chooser,
            )
            for (point in points) Text(stringResource(point), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** A paragraph inside a section, in the colour of supporting text. */
@Composable
private fun Note(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
    )
}

@Composable
private fun AppearanceSection(state: SettingsState, actions: SettingsActions) {
    Section(stringResource(R.string.settings_section_appearance)) {
        ListRow(stringResource(R.string.pref_heading_theme), leading = { RowIcon(ToxiIcons.Moon) })
        Column(Modifier.selectableGroup()) {
            val themes = listOf(R.string.pref_theme_follow_system, R.string.pref_theme_light, R.string.pref_theme_dark)
            themes.forEachIndexed { index, label ->
                RadioRow(
                    stringResource(label),
                    selected = state.theme == index,
                    onClick = { if (state.theme != index) actions.onTheme(index) },
                )
            }
        }
        RowDivider()
        ListRow(
            stringResource(R.string.pref_heading_accent),
            supporting = stringResource(R.string.settings_accent_hint),
            leading = { RowIcon(ToxiIcons.Palette) },
        )
        VariantPicker(
            selected = state.accent,
            onSelect = actions.onAccent,
            tagPrefix = ACCENT_TAG,
        ) { variant, selected -> AccentSwatch(variant, selected) }
        RowDivider()
        ListRow(
            stringResource(R.string.pref_heading_app_icon),
            supporting = stringResource(R.string.settings_app_icon_hint),
            leading = { RowIcon(ToxiIcons.Image) },
        )
        VariantPicker(
            selected = state.appIcon,
            onSelect = actions.onAppIcon,
            tagPrefix = APP_ICON_TAG,
        ) { variant, selected -> IconMark(variant, selected) }
    }
}

/** What the password row says about how the profile file is stored: only what Tox's last write did. */
@Composable
private fun profileProtectionText(hasPassword: Boolean, protection: ProfileProtection): String = when {
    hasPassword -> stringResource(R.string.settings_password_set_hint)
    protection == ProfileProtection.Device -> stringResource(R.string.settings_profile_device_hint)
    protection is ProfileProtection.Unprotected -> stringResource(
        R.string.settings_profile_unprotected_hint,
        protection.code,
    )
    // Not written yet: nothing is claimed.
    else -> stringResource(R.string.settings_profile_pending_hint)
}

@Composable
private fun PrivacySection(
    state: SettingsState,
    actions: SettingsActions,
    onPassword: () -> Unit,
    onNospam: () -> Unit,
    onAppLockTimeout: () -> Unit,
    onNotificationContent: () -> Unit,
) {
    Section(stringResource(R.string.settings_section_privacy)) {
        ListRow(
            stringResource(
                if (state.hasPassword) R.string.pref_heading_change_password else R.string.settings_set_password,
            ),
            supporting = profileProtectionText(state.hasPassword, state.profileProtection),
            leading = { RowIcon(ToxiIcons.Key) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onPassword,
            // Not while Tox is being restarted: the password and the NoSpam are changed in the running Tox.
            enabled = !state.applying,
        )
        ListRow(
            stringResource(R.string.settings_database_title),
            supporting = stringResource(
                when (state.databaseProtection) {
                    DatabaseProtection.Encrypted -> R.string.settings_database_encrypted
                    DatabaseProtection.EncryptedWithPlaintextLeftover -> R.string.settings_database_leftover
                    DatabaseProtection.EncryptedWithUnverifiedPlaintext ->
                        R.string.settings_database_unverified_plaintext
                    DatabaseProtection.NotEncrypted -> R.string.settings_database_not_encrypted
                },
            ),
            leading = {
                RowIcon(
                    if (state.databaseProtection == DatabaseProtection.Encrypted) ToxiIcons.Lock else ToxiIcons.Alert,
                )
            },
            modifier = Modifier.testTag(DATABASE_NOTE_TAG),
        )
        ListRow(
            stringResource(R.string.pref_nospam),
            supporting = if (state.nospam != null) {
                nospamText(state.nospam) + "\n" + stringResource(R.string.pref_nospam_description)
            } else {
                stringResource(R.string.pref_disabled_tox_error)
            },
            leading = { RowIcon(ToxiIcons.Ban) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onNospam,
            enabled = state.nospam != null && !state.applying,
        )
        AppLockRows(state.appLock, actions, onAppLockTimeout)
        ListRow(
            stringResource(R.string.notification_content_title),
            supporting = notificationContentLabel(state.notificationContent),
            leading = { RowIcon(ToxiIcons.Bell) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onNotificationContent,
            modifier = Modifier.testTag(NOTIFICATION_CONTENT_TAG),
        )
        SwitchRow(
            stringResource(R.string.pref_block_screenshots),
            state.disableScreenshots,
            actions.onDisableScreenshots,
            // The translations mark two words with asterisks, which nothing here renders as bold.
            supporting = stringResource(R.string.pref_block_screenshots_description).replace("**", "") +
                if (state.appLock.enabled && state.appLock.blocksScreenshots) {
                    "\n" + stringResource(R.string.app_lock_blocks_screenshots_now)
                } else {
                    ""
                },
            leading = { RowIcon(ToxiIcons.EyeOff) },
        )
        SwitchRow(
            stringResource(R.string.privacy_remove_metadata),
            state.removeMetadata,
            actions.onRemoveMetadata,
            supporting = stringResource(R.string.privacy_remove_metadata_hint),
            leading = { RowIcon(ToxiIcons.ShieldCheck) },
        )
        SwitchRow(
            stringResource(R.string.privacy_anonymise_names),
            state.anonymiseFileNames,
            actions.onAnonymiseFileNames,
            supporting = stringResource(R.string.privacy_anonymise_names_hint),
            leading = { RowIcon(ToxiIcons.File) },
        )
        SwitchRow(
            stringResource(R.string.privacy_send_typing),
            state.sendTyping,
            actions.onSendTyping,
            supporting = stringResource(R.string.privacy_send_typing_hint),
            leading = { RowIcon(ToxiIcons.Edit) },
        )
    }
}

/**
 * The switch says what the lock does and does not do. Without a screen lock it cannot be turned on and says
 * why; once on, it can always be turned off.
 */
@Composable
private fun AppLockRows(lock: AppLockSettings, actions: SettingsActions, onTimeout: () -> Unit) {
    val available = lock.availability == LockAvailability.Available
    val what = buildList {
        add(stringResource(R.string.app_lock_hint))
        if (lock.blocksScreenshots) add(stringResource(R.string.app_lock_hint_screenshots))
        when (val availability = lock.availability) {
            LockAvailability.Available -> Unit
            LockAvailability.NoScreenLock -> add(stringResource(R.string.app_lock_no_screen_lock))
            is LockAvailability.Unavailable -> add(stringResource(R.string.app_lock_unavailable, availability.code))
        }
    }.joinToString("\n")
    SwitchRow(
        stringResource(R.string.app_lock_title),
        lock.enabled,
        actions.onAppLock,
        supporting = what,
        enabled = lock.enabled || available,
        leading = { RowIcon(ToxiIcons.Lock) },
        modifier = Modifier.testTag(APP_LOCK_TAG),
    )
    if (lock.enabled) {
        ListRow(
            stringResource(R.string.app_lock_timeout_title),
            supporting = appLockTimeoutLabel(lock.timeout),
            leading = { RowIcon(ToxiIcons.Clock) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onTimeout,
        )
    }
}

@Composable
private fun appLockTimeoutLabel(timeout: AppLockTimeout): String = stringResource(
    when (timeout) {
        AppLockTimeout.Immediately -> R.string.app_lock_timeout_immediately
        AppLockTimeout.OneMinute -> R.string.app_lock_timeout_1
        AppLockTimeout.FiveMinutes -> R.string.app_lock_timeout_5
        AppLockTimeout.FifteenMinutes -> R.string.app_lock_timeout_15
    },
)

@Composable
private fun notificationContentLabel(content: NotificationContent): String = stringResource(
    when (content) {
        NotificationContent.NameAndMessage -> R.string.notification_content_name_and_message
        NotificationContent.NameOnly -> R.string.notification_content_name_only
        NotificationContent.Nothing -> R.string.notification_content_nothing
    },
)

@Composable
private fun notificationContentHint(content: NotificationContent): String = stringResource(
    when (content) {
        NotificationContent.NameAndMessage -> R.string.notification_content_name_and_message_hint
        NotificationContent.NameOnly -> R.string.notification_content_name_only_hint
        NotificationContent.Nothing -> R.string.notification_content_nothing_hint
    },
)

@Composable
private fun ChatsSection(state: SettingsState, actions: SettingsActions, onFtAutoAccept: () -> Unit) {
    Section(stringResource(R.string.settings_section_chats)) {
        SwitchRow(
            stringResource(R.string.pref_auto_away),
            state.autoAwayEnabled,
            actions.onAutoAway,
            supporting = stringResource(R.string.settings_auto_away_hint),
            leading = { RowIcon(ToxiIcons.Clock) },
        )
        if (state.autoAwayEnabled) {
            val seconds = rememberTextFieldState(state.autoAwaySeconds.toString())
            val parsed = seconds.text.toString().toLongOrNull()
            OnChange({ seconds.text.toString() }) { text -> text.toLongOrNull()?.let(actions.onAutoAwaySeconds) }
            val focus = LocalFocusManager.current
            ToxiTextField(
                seconds,
                label = stringResource(R.string.seconds),
                error = if (parsed == null) stringResource(R.string.bad_positive_number) else null,
                inputTransformation = remember { digits(MAX_SECONDS_DIGITS) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                onSubmit = { focus.clearFocus() },
                modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s),
            )
        }
        ListRow(
            stringResource(R.string.pref_heading_ft_auto_accept),
            supporting = ftAutoAcceptLabel(state.ftAutoAccept),
            leading = { RowIcon(ToxiIcons.Download) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onFtAutoAccept,
        )
    }
}

@Composable
private fun NetworkSection(state: SettingsState, actions: SettingsActions, onProxyType: () -> Unit) {
    val proxy = state.proxyType != ProxyType.None
    Section(stringResource(R.string.pref_heading_network)) {
        Text(
            stringResource(R.string.settings_network_restart_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
        )
        SwitchRow(
            stringResource(R.string.pref_udp_enabled),
            state.udpEnabled,
            actions.onUdp,
            supporting = if (proxy) null else stringResource(R.string.settings_udp_hint),
            enabled = !proxy,
            leading = { RowIcon(ToxiIcons.Wifi) },
        )
        if (proxy) {
            // Not part of the dimmed row: why the switch is locked has to stay readable.
            Text(
                stringResource(R.string.settings_udp_proxy_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.m),
            )
        }
        RowDivider()
        ListRow(
            stringResource(R.string.pref_heading_proxy),
            supporting = proxyTypeLabel(state.proxyType),
            leading = { RowIcon(ToxiIcons.Globe) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = onProxyType,
        )
        if (state.proxyStatus == ProxyStatus.BadType) FieldError(stringResource(R.string.bad_type))
        if (proxy) ProxyFields(state, actions)
        RowDivider()
        ListRow(
            stringResource(R.string.vpn_title),
            supporting = stringResource(R.string.vpn_row_hint),
            leading = { RowIcon(ToxiIcons.Link) },
            trailing = { RowIcon(ToxiIcons.ChevronRight) },
            onClick = actions.onVpn,
        )
        RowDivider()
        ListRow(
            stringResource(R.string.pref_heading_bootstrap_nodes),
            supporting = stringResource(R.string.settings_bootstrap_hint),
            leading = { RowIcon(ToxiIcons.Server) },
        )
        Column(Modifier.selectableGroup()) {
            RadioRow(
                stringResource(R.string.pref_bootstrap_node_builtin),
                selected = state.bootstrapNodeSource == BootstrapNodeSource.BuiltIn,
                onClick = {
                    if (state.bootstrapNodeSource != BootstrapNodeSource.BuiltIn) actions.onBuiltInNodes()
                },
                supporting = stringResource(R.string.settings_bootstrap_builtin_hint),
            )
            RadioRow(
                stringResource(R.string.pref_bootstrap_node_user_provided),
                selected = state.bootstrapNodeSource == BootstrapNodeSource.UserProvided,
                onClick = {
                    if (state.bootstrapNodeSource != BootstrapNodeSource.UserProvided) actions.onImportNodes()
                },
                supporting = stringResource(R.string.pref_bootstrap_nodes_description),
            )
        }
        when (state.nodeImportError) {
            null -> Unit
            NodeImportError.NoNodes -> FieldError(stringResource(R.string.settings_nodes_invalid))
            NodeImportError.CopyFailed -> FieldError(stringResource(R.string.warn_node_json_import_failed))
        }
    }
}

/**
 * Address and port of the proxy. What is typed is passed on at once, the
 * port only while it is a valid one. Errors stand under the field they
 * are about: what toxcore reports for the stored settings, or that the
 * port typed is not one.
 */
@Composable
private fun ProxyFields(state: SettingsState, actions: SettingsActions) {
    val address = rememberTextFieldState(state.proxyAddress)
    val port = rememberTextFieldState(state.proxyPort.toString())
    val focus = LocalFocusManager.current
    OnChange({ address.text.toString() }, actions.onProxyAddress)
    OnChange({ port.text.toString() }) { text -> validPort(text)?.let(actions.onProxyPort) }

    val field = Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.s)
    ToxiTextField(
        address,
        label = stringResource(R.string.pref_heading_address),
        error = when (state.proxyStatus) {
            ProxyStatus.BadHost -> stringResource(R.string.bad_host)
            ProxyStatus.NotFound -> stringResource(R.string.proxy_not_found)
            else -> null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
        onSubmit = { focus.clearFocus() },
        modifier = field,
    )
    ToxiTextField(
        port,
        label = stringResource(R.string.pref_heading_port),
        error = if (validPort(port.text.toString()) == null || state.proxyStatus == ProxyStatus.BadPort) {
            stringResource(R.string.bad_port)
        } else {
            null
        },
        inputTransformation = remember { digits(MAX_PORT_DIGITS) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        onSubmit = { focus.clearFocus() },
        modifier = field,
    )
}

private fun validPort(text: String): Int? = text.toIntOrNull()?.takeIf { it in 1..MAX_PORT }

/** Calls [onChange] with every new value of [value] after the first one. */
@Composable
private fun OnChange(value: () -> String, onChange: (String) -> Unit) {
    val current by rememberUpdatedState(onChange)
    LaunchedEffect(Unit) { snapshotFlow(value).drop(1).collect { current(it) } }
}

@Composable
private fun FieldError(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier
            .padding(horizontal = Spacing.l)
            .padding(bottom = Spacing.m)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun RowIcon(icon: Painter) {
    Icon(icon, contentDescription = null, modifier = Modifier.size(Spacing.xl))
}

@Composable
private fun RowDivider() {
    HorizontalDivider(
        Modifier.padding(horizontal = Spacing.l),
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
private fun ftAutoAcceptLabel(option: FtAutoAccept) = stringResource(
    when (option) {
        FtAutoAccept.None -> R.string.pref_ft_auto_accept_none
        FtAutoAccept.Images -> R.string.pref_ft_auto_accept_images
        FtAutoAccept.All -> R.string.pref_ft_auto_accept_all
    },
)

@Composable
private fun proxyTypeLabel(type: ProxyType) = stringResource(
    when (type) {
        ProxyType.None -> R.string.pref_proxy_type_none
        ProxyType.HTTP -> R.string.pref_proxy_type_http
        ProxyType.SOCKS5 -> R.string.pref_proxy_type_socks5
    },
)

/** The NoSpam the way Tox writes it: eight upper-case hex digits. */
internal fun nospamText(nospam: Int) = "%08X".format(nospam)

/** Test tags of the swatches: the prefix followed by [ToxiVariant.key]. */
const val DATABASE_NOTE_TAG = "database-note"
const val APP_LOCK_TAG = "app-lock"
const val NOTIFICATION_CONTENT_TAG = "notification-content"
const val REACH_NOTE_TAG = "reach-note"
const val REACH_STATUS_TAG = "reach-status"
const val REACH_DIALOG_TAG = "reach-dialog"
const val ACCENT_TAG = "accent-"
const val APP_ICON_TAG = "app-icon-"

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.vpn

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.RadioRow
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.SwitchRow
import im.toxi.app.ui.design.ToxiBottomSheet
import im.toxi.app.ui.design.ToxiDialog
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.vpn.OpenVpnLevel
import im.toxi.app.vpn.OpenVpnProfile
import im.toxi.domain.vpn.OvpnConfig
import im.toxi.domain.vpn.VpnState
import kotlinx.coroutines.launch

private const val BYTES_PER_KB = 1024

/** Everything the VPN screen can ask for. The defaults do nothing, so a test names only what it looks at. */
class VpnActions(
    val onBack: () -> Unit = {},
    val onVpnOnly: (Boolean) -> Unit = {},
    /** Opens the question of OpenVPN for Android whether Toxi may control it. */
    val onConsent: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onConfirmImport: () -> Unit = {},
    val onDismissImport: () -> Unit = {},
    val onChooseProfile: () -> Unit = {},
    /** Null: the choice was closed without one. */
    val onProfileChosen: (OpenVpnProfile?) -> Unit = {},
    val onConnect: () -> Unit = {},
    val onDisconnect: () -> Unit = {},
    val onSystemSettings: () -> Unit = {},
    val onNoticeShown: () -> Unit = {},
)

/**
 * "Tox only through a VPN", the hand-over of an .ovpn file to OpenVPN for Android, the way to
 * Android's own VPN settings, and what all of this does and does not protect.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VpnScreen(
    state: VpnUiState,
    actions: VpnActions,
    modifier: Modifier = Modifier,
    snackbarState: SnackbarHostState = remember { SnackbarHostState() },
) {
    val notice = state.notice?.let { noticeText(it) }
    // The snackbar runs in the screen's scope: onNoticeShown clears the notice, which restarts this
    // effect and would cancel a snackbar shown from inside it at once.
    val scope = rememberCoroutineScope()
    LaunchedEffect(state.notice) {
        if (notice != null) {
            actions.onNoticeShown()
            scope.launch {
                snackbarState.currentSnackbarData?.dismiss()
                snackbarState.showSnackbar(notice)
            }
        }
    }

    ToxiScaffold(
        modifier = modifier,
        title = stringResource(R.string.vpn_title),
        onBack = actions.onBack,
        snackbarState = snackbarState,
    ) { padding ->
        val direction = LocalLayoutDirection.current
        Box(
            Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
            contentAlignment = Alignment.TopCenter,
        ) {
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
                RuleSection(state, actions)
                OpenVpnSection(state, actions)
                Section(stringResource(R.string.vpn_section_system)) {
                    Note(stringResource(R.string.vpn_system_hint))
                    ListRow(
                        stringResource(R.string.vpn_system_settings),
                        leading = { RowIcon(ToxiIcons.Settings) },
                        trailing = { RowIcon(ToxiIcons.ChevronRight) },
                        onClick = actions.onSystemSettings,
                    )
                }
                Section(stringResource(R.string.vpn_section_about)) {
                    Note(stringResource(R.string.vpn_about_does))
                    Note(stringResource(R.string.vpn_about_provider))
                    Note(stringResource(R.string.vpn_about_not))
                    Note(stringResource(R.string.vpn_about_local))
                    Note(stringResource(R.string.vpn_about_proxy))
                }
            }
        }
    }

    state.review?.let { ImportReviewDialog(it, actions) }
    state.choices?.let { choices ->
        ToxiBottomSheet({ actions.onProfileChosen(null) }, title = stringResource(R.string.vpn_profile_choose)) {
            Column(Modifier.selectableGroup()) {
                for (choice in choices) {
                    RadioRow(
                        choice.name,
                        selected = choice.uuid == state.profile?.uuid,
                        onClick = { actions.onProfileChosen(choice) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RuleSection(state: VpnUiState, actions: VpnActions) {
    Section(stringResource(R.string.vpn_section_rule)) {
        SwitchRow(
            stringResource(R.string.vpn_only),
            state.vpnOnly,
            actions.onVpnOnly,
            modifier = Modifier.testTag("vpn-only"),
            supporting = stringResource(R.string.vpn_only_hint),
            leading = { RowIcon(ToxiIcons.Link) },
        )
        // What is true right now; announced when it changes.
        Text(
            stringResource(
                when (state.vpn) {
                    VpnState.VpnActive -> R.string.vpn_state_active

                    VpnState.NoVpn ->
                        if (state.vpnOnly) R.string.vpn_state_none_paused else R.string.vpn_state_none

                    VpnState.PartialVpn ->
                        if (state.vpnOnly) R.string.vpn_state_partial_paused else R.string.vpn_state_partial

                    VpnState.Unknown ->
                        if (state.vpnOnly) R.string.vpn_state_unknown_paused else R.string.vpn_state_unknown
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier
                .padding(horizontal = Spacing.l, vertical = Spacing.m)
                .testTag("vpn-state")
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (state.vpnOnly) Note(stringResource(R.string.vpn_only_effects))
    }
}

@Composable
private fun OpenVpnSection(state: VpnUiState, actions: VpnActions) {
    // Before the app has been asked there is nothing true to say about it.
    if (state.openVpn == OpenVpnUi.Checking) return
    Section(stringResource(R.string.vpn_section_openvpn)) {
        when (val openVpn = state.openVpn) {
            OpenVpnUi.Checking -> Unit

            OpenVpnUi.NotInstalled -> Note(stringResource(R.string.vpn_openvpn_missing))

            is OpenVpnUi.NeedsConsent -> ListRow(
                stringResource(R.string.vpn_openvpn_consent),
                supporting = stringResource(R.string.vpn_openvpn_consent_hint),
                leading = { RowIcon(ToxiIcons.Key) },
                trailing = { RowIcon(ToxiIcons.ChevronRight) },
                onClick = actions.onConsent,
            )

            OpenVpnUi.Unreachable -> {
                Note(stringResource(R.string.vpn_openvpn_unreachable))
                ListRow(
                    stringResource(R.string.vpn_openvpn_retry),
                    leading = { RowIcon(ToxiIcons.Refresh) },
                    onClick = actions.onRetry,
                )
            }

            is OpenVpnUi.Ready -> OpenVpnRows(state, openVpn.level, actions)
        }
    }
}

@Composable
private fun OpenVpnRows(state: VpnUiState, level: OpenVpnLevel, actions: VpnActions) {
    Text(
        levelText(level),
        style = MaterialTheme.typography.bodyLarge,
        modifier = Modifier
            .padding(horizontal = Spacing.l, vertical = Spacing.m)
            .testTag("openvpn-level")
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
    ListRow(
        stringResource(R.string.vpn_import),
        supporting = stringResource(R.string.vpn_import_hint),
        leading = { RowIcon(ToxiIcons.Upload) },
        onClick = actions.onImport,
        enabled = !state.busy,
    )
    RowDivider()
    ListRow(
        stringResource(R.string.vpn_profile),
        supporting = state.profile?.name ?: stringResource(R.string.vpn_profile_none),
        leading = { RowIcon(ToxiIcons.File) },
        trailing = { RowIcon(ToxiIcons.ChevronRight) },
        onClick = actions.onChooseProfile,
        enabled = !state.busy,
    )
    // Disconnecting ends whatever OpenVPN for Android has running; offered while it has something.
    val active = level != OpenVpnLevel.NotConnected && level != OpenVpnLevel.Unknown && level != OpenVpnLevel.AuthFailed
    if (active) {
        RowDivider()
        ListRow(
            stringResource(R.string.vpn_disconnect),
            leading = { RowIcon(ToxiIcons.CircleX) },
            onClick = actions.onDisconnect,
            enabled = !state.busy,
        )
    } else if (state.profile != null) {
        RowDivider()
        ListRow(
            stringResource(R.string.vpn_connect),
            supporting = stringResource(R.string.vpn_connect_hint),
            leading = { RowIcon(ToxiIcons.Play) },
            onClick = actions.onConnect,
            enabled = !state.busy,
        )
    }
}

@Composable
private fun ImportReviewDialog(review: ImportReview, actions: VpnActions) {
    ToxiDialog(
        title = stringResource(R.string.vpn_review_title),
        confirmText = stringResource(R.string.vpn_review_confirm),
        onConfirm = actions.onConfirmImport,
        dismissText = stringResource(android.R.string.cancel),
        onDismiss = actions.onDismissImport,
    ) {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
            val body = MaterialTheme.typography.bodyMedium
            Text(stringResource(R.string.vpn_review_name, review.name), style = body)
            val profile = review.profile
            if (profile.removed.isNotEmpty()) {
                Text(stringResource(R.string.vpn_review_removed), style = body)
                Column {
                    for (removed in profile.removed) {
                        Text(
                            stringResource(R.string.vpn_review_removed_line, removed.line, removed.directive),
                            style = body,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (profile.carriesPrivateKey) Text(stringResource(R.string.vpn_review_private_key), style = body)
            if (profile.carriesCredentials) Text(stringResource(R.string.vpn_review_credentials), style = body)
            if (profile.asksForCredentials) Text(stringResource(R.string.vpn_review_asks_credentials), style = body)
        }
    }
}

@Composable
private fun levelText(level: OpenVpnLevel) = stringResource(
    when (level) {
        OpenVpnLevel.NotConnected -> R.string.vpn_level_not_connected
        OpenVpnLevel.Connecting -> R.string.vpn_level_connecting
        OpenVpnLevel.Connected -> R.string.vpn_level_connected
        OpenVpnLevel.Paused -> R.string.vpn_level_paused
        OpenVpnLevel.WaitingForNetwork -> R.string.vpn_level_no_network
        OpenVpnLevel.WaitingForUser -> R.string.vpn_level_waiting_for_user
        OpenVpnLevel.AuthFailed -> R.string.vpn_level_auth_failed
        OpenVpnLevel.Unknown -> R.string.vpn_level_unknown
    },
)

@Composable
private fun noticeText(notice: VpnNotice): String = when (notice) {
    is VpnNotice.Imported -> stringResource(R.string.vpn_imported, notice.name)

    VpnNotice.FileUnreadable -> stringResource(R.string.vpn_file_unreadable)

    VpnNotice.ProfileNotAccepted -> stringResource(R.string.vpn_profile_not_accepted)

    VpnNotice.Refused -> stringResource(R.string.vpn_refused)

    VpnNotice.NoProfiles -> stringResource(R.string.vpn_no_profiles)

    is VpnNotice.FileRefused -> when (notice.problem) {
        OvpnConfig.Problem.Empty -> stringResource(R.string.vpn_file_empty)

        OvpnConfig.Problem.TooLarge ->
            stringResource(R.string.vpn_file_too_large, OvpnConfig.MAX_BYTES / BYTES_PER_KB)

        OvpnConfig.Problem.NotText -> stringResource(R.string.vpn_file_not_text)

        OvpnConfig.Problem.Malformed -> stringResource(R.string.vpn_file_malformed)

        OvpnConfig.Problem.NoServer -> stringResource(R.string.vpn_file_no_server)

        OvpnConfig.Problem.NotAClient -> stringResource(R.string.vpn_file_not_client)

        OvpnConfig.Problem.NeedsOtherFiles ->
            stringResource(R.string.vpn_file_other_files, notice.directives.joinToString(", "))
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s),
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

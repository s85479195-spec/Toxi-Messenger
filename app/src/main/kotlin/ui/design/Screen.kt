// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.ui.theme.Radius
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.ToxiTheme
import im.toxi.app.ui.theme.toxiColors

/**
 * The view of a Fragment whose screen is written in Compose: the content
 * in the Toxi theme with the accent the user chose. Return it from
 * `onCreateView`. The composition is disposed with the view's lifecycle.
 */
fun Fragment.composeScreen(content: @Composable () -> Unit): ComposeView = ComposeView(requireContext()).apply {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    val variant = Settings(requireContext()).accent
    setContent { ToxiTheme(variant, content) }
}

/**
 * Frame of a screen: an optional top bar with title, back arrow and
 * actions, and the content. The content padding keeps clear of the system
 * bars, the display cutout and the keyboard (the app draws edge to edge).
 *
 * Pass a [snackbarState] to show snackbars in the Toxi style; call
 * `snackbarState.showSnackbar(...)` from a coroutine. [snackbarHost]
 * replaces that host altogether.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToxiScaffold(
    modifier: Modifier = Modifier,
    title: String? = null,
    onBack: (() -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {},
    snackbarHost: @Composable () -> Unit = {},
    floatingActionButton: @Composable () -> Unit = {},
    snackbarState: SnackbarHostState? = null,
    content: @Composable (PaddingValues) -> Unit,
) {
    Scaffold(
        modifier = modifier,
        topBar = {
            if (title != null) {
                TopAppBar(
                    title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    navigationIcon = { if (onBack != null) BackButton(onBack) },
                    actions = actions,
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    ),
                )
            }
        },
        snackbarHost = {
            if (snackbarState != null) ToxiSnackbarHost(snackbarState)
            snackbarHost()
        },
        floatingActionButton = floatingActionButton,
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        content = content,
    )
}

/**
 * Snackbars as a raised surface with a hairline edge: dark at night
 * instead of Material's inverted (light) one, text in the normal text
 * colour and the action in the accent.
 */
@Composable
fun ToxiSnackbarHost(state: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(state, modifier) { data ->
        val accent = MaterialTheme.toxiColors.accent
        val label = data.visuals.actionLabel
        // Built from the parts, so that the hairline lies on the snackbar and not around its outer padding.
        Snackbar(
            modifier = Modifier
                .padding(Spacing.m)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium),
            action = label?.let {
                {
                    TextButton(
                        onClick = { data.performAction() },
                        colors = ButtonDefaults.textButtonColors(contentColor = accent),
                    ) { Text(it) }
                }
            },
            shape = MaterialTheme.shapes.medium,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) { Text(data.visuals.message) }
    }
}

/**
 * A sheet that slides up from the bottom for a short list of actions or
 * a small form, e.g. what can be done with a message. Swiping it down,
 * tapping outside and the back button all call [onDismiss]; remove the
 * sheet from the composition then. The optional [title] is a heading. The
 * content keeps clear of the navigation bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToxiBottomSheet(
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    sheetState: SheetState = rememberBottomSheetState(SheetValue.Hidden),
    content: @Composable ColumnScope.() -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        modifier = modifier,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = Radius.l, topEnd = Radius.l),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = Spacing.l)) {
            if (title != null) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier
                        .padding(horizontal = Spacing.l)
                        .padding(bottom = Spacing.m)
                        .semantics { heading() },
                )
            }
            content()
        }
    }
}

@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier) {
        Icon(
            painterResource(R.drawable.ic_back),
            contentDescription = stringResource(R.string.navigate_back),
        )
    }
}

/**
 * A dialog that asks for a decision. [confirmText] and [dismissText] are
 * the two answers; tapping outside or pressing back counts as
 * [onDismiss]. Confirming gives the confirm haptic. Set [destructive]
 * when confirming destroys something: the confirm button is then in the
 * error colour, and its text must name what is destroyed.
 */
@Composable
fun ToxiDialog(
    title: String,
    confirmText: String,
    onConfirm: () -> Unit,
    dismissText: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    content: @Composable () -> Unit,
) {
    val haptics = rememberHaptics()
    val confirm = {
        haptics.confirm()
        onConfirm()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = content,
        confirmButton = {
            if (destructive) {
                TextButton(
                    onClick = confirm,
                    enabled = confirmEnabled,
                    shape = RoundedCornerShape(Radius.button),
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.defaultMinSize(minHeight = Spacing.touchTarget),
                ) { Text(confirmText, style = MaterialTheme.typography.labelLarge) }
            } else {
                QuietButton(confirmText, onClick = confirm, enabled = confirmEnabled)
            }
        },
        dismissButton = { QuietButton(dismissText, onDismiss) },
        shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier,
    )
}

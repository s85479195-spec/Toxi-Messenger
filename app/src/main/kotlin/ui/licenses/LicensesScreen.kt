// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.BannerTone
import im.toxi.app.ui.design.ListRow
import im.toxi.app.ui.design.LoadingRing
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.theme.Spacing

/** The id under which Toxi's own licence text is opened and loaded; no component has it. */
const val OWN_LICENSE_ID = "toxi"

/** Marks the scrolling licence text of the open component, for tests. */
const val LICENSE_TEXT_TAG = "license-text"

/** Everything the licences screen shows. */
@Immutable
data class LicensesState(
    /** The list of components is being read. */
    val loading: Boolean = true,
    /** The licence data in the app could not be read. */
    val failed: Boolean = false,
    val components: List<LicenseComponent> = emptyList(),
    /** The licence texts read so far, by component id; [OWN_LICENSE_ID] is Toxi's own licence. */
    val texts: Map<String, List<LicenseText>> = emptyMap(),
    /** Where the distributor of this build publishes its source; empty when the build names no address. */
    val sourceUrl: String = "",
)

/**
 * Toxi's own licence notice and the third-party components in the app:
 * a list, and for one component at a time its details and full licence
 * texts. Which one is open survives rotation and the app being restored.
 * [onLoad] is called with the id of what was opened, so that its texts
 * can be read; they arrive in [LicensesState.texts]. [onBack] leaves the
 * screen; from an open component, back returns to the list first.
 */
@Composable
fun LicensesScreen(state: LicensesState, onBack: () -> Unit, onLoad: (String) -> Unit, modifier: Modifier = Modifier) {
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val listScroll = rememberScrollState()

    val open = openId
    val component = state.components.firstOrNull { it.id == open }
    // An id that the list does not know (anymore) is dropped once the list is there.
    val showsDetail = open != null && (open == OWN_LICENSE_ID || component != null)
    LaunchedEffect(open, state.loading) {
        if (open != null && !showsDetail && !state.loading) openId = null
    }
    if (showsDetail && open != null) {
        LaunchedEffect(open) { onLoad(open) }
        BackHandler { openId = null }
    }

    ToxiScaffold(
        modifier = modifier,
        title = stringResource(R.string.licenses_title),
        onBack = { if (showsDetail) openId = null else onBack() },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            if (state.failed) Banner(stringResource(R.string.licenses_failed), tone = BannerTone.Error)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                when {
                    showsDetail && open != null -> ComponentDetail(
                        component?.name ?: stringResource(R.string.licenses_gpl_name),
                        component,
                        state.texts[open],
                        state.failed,
                        padding,
                    )

                    state.loading -> LoadingRing(Modifier.padding(Spacing.xxl))

                    else -> Column(
                        Modifier
                            .verticalScroll(listScroll)
                            .padding(bottomAndSides(padding))
                            .widthIn(max = 600.dp)
                            .fillMaxWidth(),
                    ) {
                        OwnNotice(state.sourceUrl) { openId = OWN_LICENSE_ID }
                        ComponentList(state.components) { openId = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun bottomAndSides(padding: PaddingValues): PaddingValues {
    val direction = LocalLayoutDirection.current
    return PaddingValues(
        start = padding.calculateStartPadding(direction),
        end = padding.calculateEndPadding(direction),
        bottom = padding.calculateBottomPadding() + Spacing.xl,
    )
}

/** What Toxi itself is licensed under, where it comes from, that it has no warranty, and how to get its source. */
@Composable
private fun OwnNotice(sourceUrl: String, onOpenLicense: () -> Unit) {
    Section(stringResource(R.string.licenses_own_section)) {
        SelectionContainer {
            Column(
                Modifier.padding(horizontal = Spacing.l, vertical = Spacing.m),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                for (paragraph in listOf(
                    R.string.licenses_own_license,
                    R.string.licenses_own_origin,
                    R.string.licenses_own_warranty,
                    R.string.licenses_own_source,
                )) {
                    Text(stringResource(paragraph), style = MaterialTheme.typography.bodyMedium)
                }
                if (sourceUrl.isNotEmpty()) {
                    Column {
                        Text(
                            stringResource(R.string.licenses_own_source_at),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Text(sourceUrl, style = MaterialTheme.typography.bodyMedium.leftToRight())
                    }
                }
            }
        }
        RowDivider()
        ListRow(
            stringResource(R.string.licenses_gpl_name),
            supporting = "GPL-3.0-only",
            leading = { Icon(ToxiIcons.File, contentDescription = null, modifier = Modifier.size(Spacing.xl)) },
            trailing = { Chevron() },
            onClick = onOpenLicense,
        )
    }
}

@Composable
private fun ComponentList(components: List<LicenseComponent>, onOpen: (String) -> Unit) {
    if (components.isEmpty()) return
    Text(
        stringResource(R.string.licenses_components_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.xxl, vertical = Spacing.s),
    )
    for ((part, title) in listOf(
        ComponentPart.Native to R.string.licenses_section_native,
        ComponentPart.Asset to R.string.licenses_section_assets,
        ComponentPart.Library to R.string.licenses_section_libraries,
    )) {
        val ofPart = components.filter { it.part == part }
        if (ofPart.isEmpty()) continue
        Section(stringResource(title)) {
            ofPart.forEachIndexed { index, component ->
                if (index > 0) RowDivider()
                ListRow(
                    component.name,
                    supporting = stringResource(R.string.licenses_row_supporting, component.version, component.license),
                    trailing = { Chevron() },
                    onClick = { onOpen(component.id) },
                )
            }
        }
    }
}

/**
 * One component (or, without a [component], Toxi's own licence): what it
 * is and its licence texts in full. The text can be selected and copied,
 * and follows the font size of the system.
 */
@Composable
private fun ComponentDetail(
    name: String,
    component: LicenseComponent?,
    texts: List<LicenseText>?,
    failed: Boolean,
    padding: PaddingValues,
) {
    SelectionContainer {
        LazyColumn(
            Modifier.widthIn(max = 600.dp).fillMaxWidth().testTag(LICENSE_TEXT_TAG),
            contentPadding = bottomAndSides(padding),
        ) {
            // In full here: the top bar has one line, which a long name or a large font does not fit.
            item(key = "name") {
                Text(
                    name,
                    style = MaterialTheme.typography.headlineSmall.leftToRight(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = Spacing.xl)
                        .padding(top = Spacing.s)
                        .semantics { heading() },
                )
            }
            if (component != null) item(key = "about") { ComponentFacts(component) }
            when {
                texts != null -> for ((index, text) in texts.withIndex()) {
                    item(key = "title-$index") {
                        Text(
                            text.title,
                            style = MaterialTheme.typography.titleMedium.leftToRight(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.xl)
                                .padding(top = Spacing.xl, bottom = Spacing.s)
                                .semantics { heading() },
                        )
                    }
                    items(text.paragraphs.size, key = { "text-$index-$it" }) { paragraph ->
                        Text(
                            text.paragraphs[paragraph],
                            style = MaterialTheme.typography.bodyMedium.leftToRight(),
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.xs),
                        )
                    }
                }

                !failed -> item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(Spacing.xxl), contentAlignment = Alignment.Center) {
                        LoadingRing()
                    }
                }
            }
        }
    }
}

@Composable
private fun ComponentFacts(component: LicenseComponent) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        val body = MaterialTheme.typography.bodyLarge
        Text(stringResource(R.string.licenses_version, component.version), style = body)
        Text(stringResource(R.string.licenses_license, component.license), style = body)
        // A copyright notice is given as its holder wrote it, in every language.
        for (holder in component.copyright) {
            Text("Copyright $holder", style = body.leftToRight(), modifier = Modifier.fillMaxWidth())
        }
        Text(component.url, style = body.leftToRight(), modifier = Modifier.fillMaxWidth())
        if (component.note != null) {
            Text(
                component.note,
                style = MaterialTheme.typography.bodyMedium.leftToRight(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (component.artifacts.isNotEmpty()) {
            Text(
                stringResource(R.string.licenses_artifacts),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = Spacing.m).semantics { heading() },
            )
            for (artifact in component.artifacts) {
                Text(
                    artifact,
                    style = MaterialTheme.typography.bodyMedium.leftToRight().copy(fontFamily = FontFamily.Monospace),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

/** Licence texts, names and addresses are English and Latin: they run from left to right in every language. */
private fun TextStyle.leftToRight() = copy(textDirection = TextDirection.Ltr, textAlign = TextAlign.Left)

@Composable
private fun Chevron() {
    Icon(
        ToxiIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(Spacing.xl),
    )
}

@Composable
private fun RowDivider() {
    HorizontalDivider(Modifier.padding(horizontal = Spacing.l), color = MaterialTheme.colorScheme.outlineVariant)
}

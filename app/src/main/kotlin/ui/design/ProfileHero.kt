// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import im.toxi.app.ui.theme.Spacing

/**
 * The head of a profile: the avatar in the brand ring with the presence
 * sign, the name, the presence in words and the status message.
 *
 * The presence is shown three times on purpose, as a shape, a colour and
 * a word. [presenceText] replaces the standard name of the state, e.g.
 * "Connecting…" for the own profile while Toxi is not connected.
 * [name] is shown as it is; pass [placeholder] = true when it is a
 * stand-in for a missing name, which is then drawn muted.
 * With [selectable] the name and the status message can be selected and copied.
 */
@Composable
fun ProfileHero(
    name: String,
    avatarKey: String,
    presence: Presence,
    modifier: Modifier = Modifier,
    picture: ImageBitmap? = null,
    presenceText: String = presenceLabel(presence),
    statusMessage: String = "",
    placeholder: Boolean = false,
    selectable: Boolean = false,
) {
    Column(
        modifier.fillMaxWidth().padding(horizontal = Spacing.xl, vertical = Spacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Avatar(
            name = if (placeholder) "" else name,
            key = avatarKey,
            size = 112.dp,
            picture = picture,
            presence = presence,
            ring = true,
            // The name and the presence follow as text.
            modifier = Modifier.padding(bottom = Spacing.s).clearAndSetSemantics {},
        )
        Selectable(selectable) {
            Text(
                name,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.run { if (placeholder) onSurfaceVariant else onSurface },
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { heading() },
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PresenceBadge(presence, size = 14.dp, contentDescription = null)
            Text(
                presenceText,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (statusMessage.isNotBlank()) {
            Selectable(selectable) {
                Text(
                    statusMessage,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun Selectable(selectable: Boolean, content: @Composable () -> Unit) {
    if (selectable) SelectionContainer(content = content) else content()
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import im.toxi.app.R

/** What a contact's dot shows. Offline shows no dot at all. */
enum class Presence { Available, Away, Busy, Offline }

/** Up to two initials: the first letters of the first two words. */
fun initialsOf(name: String): String = name.trim()
    .split(Regex("\\s+"))
    .filter { it.isNotEmpty() }
    .take(2)
    .joinToString("") { it.codePointAt(0).let(Character::toChars).concatToString().uppercase() }
    .ifEmpty { "?" }

/** Background colours for initials; each one keeps white text at 5:1 or more. */
internal val avatarColors = listOf(
    Color(0xFFC62828),
    Color(0xFFAD1457),
    Color(0xFF8E24AA),
    Color(0xFF5E35B1),
    Color(0xFF1565C0),
    Color(0xFF00796B),
    Color(0xFF2E7D32),
    Color(0xFFB23C00),
)

/** A stable colour per contact key, so a contact keeps its colour across renames. */
fun avatarColorFor(key: String): Color = avatarColors[Math.floorMod(key.hashCode(), avatarColors.size)]

/**
 * Round avatar: the picture if there is one, else initials on a colour
 * derived from the contact's key. [presence] adds a ringed dot; pass
 * [presenceLabel] too, so the state is not shown by colour alone.
 */
@Composable
fun Avatar(
    name: String,
    key: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    picture: ImageBitmap? = null,
    presence: Presence? = null,
    presenceLabel: String? = null,
) {
    val description = listOfNotNull(name, presenceLabel).joinToString(", ")
    Box(modifier.size(size).semantics { contentDescription = description }) {
        if (picture != null) {
            Image(
                bitmap = picture,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(size).clip(CircleShape),
            )
        } else {
            Box(
                Modifier.size(size).clip(CircleShape).background(avatarColorFor(key)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    initialsOf(name),
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = (size.value * 0.38f).sp,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
        if (presence != null && presence != Presence.Offline) {
            val dot = size * 0.28f
            Box(
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(dot)
                    .border(2.dp, MaterialTheme.colorScheme.background, CircleShape)
                    .padding(2.dp)
                    .clip(CircleShape)
                    .background(presenceColor(presence)),
            )
        }
    }
}

@Composable
private fun presenceColor(presence: Presence): Color = when (presence) {
    Presence.Available -> colorResource(R.color.statusAvailable)
    Presence.Away -> colorResource(R.color.statusAway)
    Presence.Busy -> colorResource(R.color.statusBusy)
    Presence.Offline -> colorResource(R.color.statusOffline)
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.call

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Avatar
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.rememberAvatarPicture
import im.toxi.app.ui.design.rememberHaptics
import im.toxi.app.ui.theme.Spacing
import im.toxi.app.ui.theme.toxiColors
import im.toxi.core.vo.Contact

/**
 * The audio call with [contact] (null until the database has answered).
 *
 * The screen shows only what the app knows: who the call is with, whether
 * this side's microphone is sent and where the sound comes out. Tox does
 * not tell this client that the other side has picked up, so there is no
 * "ringing", "connected" or call timer.
 */
@Composable
fun CallScreen(
    contact: Contact?,
    sendingAudio: Boolean,
    speakerphoneOn: Boolean,
    onToggleMicrophone: () -> Unit,
    onToggleSpeakerphone: () -> Unit,
    onEndCall: () -> Unit,
    onBackToChat: () -> Unit,
) {
    val haptics = rememberHaptics()
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(Spacing.xl),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val name = contact?.name.orEmpty()
                Avatar(
                    name = name,
                    key = contact?.publicKey.orEmpty(),
                    size = 144.dp,
                    picture = rememberAvatarPicture(contact?.avatarUri.orEmpty()),
                )
                Text(
                    name,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Spacing.xl).semantics { heading() },
                )
                Text(
                    stringResource(R.string.call_audio_call),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Spacing.xs),
                )
                Text(
                    stringResource(if (sendingAudio) R.string.call_microphone_on else R.string.call_microphone_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (sendingAudio) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(top = Spacing.m),
                )
            }
            // The switches in one row, the one way out of the call alone below them, in the middle.
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.xl),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CallToggle(
                    on = sendingAudio,
                    iconOn = ToxiIcons.Mic,
                    iconOff = ToxiIcons.MicOff,
                    contentDescription = stringResource(R.string.microphone_control),
                    onToggle = onToggleMicrophone,
                )
                CallToggle(
                    on = speakerphoneOn,
                    iconOn = ToxiIcons.Speaker,
                    iconOff = ToxiIcons.SpeakerOff,
                    contentDescription = stringResource(R.string.speakerphone_toggle),
                    onToggle = onToggleSpeakerphone,
                )
                Surface(
                    onClick = onBackToChat,
                    shape = CircleShape,
                    color = Color.Transparent,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier.size(ControlSize).semantics { role = Role.Button },
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(ToxiIcons.Chat, stringResource(R.string.return_to_chat), Modifier.size(28.dp))
                    }
                }
            }
            Surface(
                onClick = {
                    haptics.confirm()
                    onEndCall()
                },
                shape = CircleShape,
                color = MaterialTheme.colorScheme.error,
                contentColor = MaterialTheme.colorScheme.onError,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(top = Spacing.xl, bottom = Spacing.xl)
                    .size(76.dp)
                    .semantics { role = Role.Button },
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(ToxiIcons.PhoneOff, stringResource(R.string.end_call), Modifier.size(32.dp))
                }
            }
        }
    }
}

private val ControlSize = 64.dp

/**
 * A round switch of the call controls. On is filled and shows [iconOn],
 * off is outlined and shows the crossed-out [iconOff], so the state is
 * never told by colour alone; it is also spoken.
 */
@Composable
private fun CallToggle(
    on: Boolean,
    iconOn: Painter,
    iconOff: Painter,
    contentDescription: String,
    onToggle: () -> Unit,
) {
    val colors = MaterialTheme.toxiColors
    val state = stringResource(if (on) R.string.call_state_on else R.string.call_state_off)
    Surface(
        checked = on,
        onCheckedChange = { onToggle() },
        shape = CircleShape,
        color = if (on) colors.fill else Color.Transparent,
        contentColor = if (on) colors.onFill else MaterialTheme.colorScheme.onSurface,
        border = if (on) null else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.size(ControlSize).semantics {
            role = Role.Switch
            stateDescription = state
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(if (on) iconOn else iconOff, contentDescription, Modifier.size(28.dp))
        }
    }
}

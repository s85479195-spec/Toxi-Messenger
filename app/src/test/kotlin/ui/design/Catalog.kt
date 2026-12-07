// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.theme.Spacing

/**
 * The component catalog the rendered tests show: every component of the
 * design system in its states, on four pages that each fit one image.
 * Icons are existing drawables of the app; the icon set is not part of
 * the design system.
 */
internal enum class CatalogPage(val title: String, val content: @Composable ColumnScope.() -> Unit) {
    Actions("Neon Noir", { ActionsPage() }),
    Chat("Chat", { ChatPage() }),
    Lists("Lists and forms", { ListsPage() }),
    States("Loading and empty", { StatesPage() }),
}

@Composable
internal fun Catalog(page: CatalogPage) {
    // Screens put their content on a Surface (via Scaffold), which sets the text colour.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize().padding(vertical = Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Text(
                page.title,
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(horizontal = Spacing.l),
            )
            page.content(this)
        }
    }
}

@Composable
private fun Caption(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.l),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Line(content: @Composable () -> Unit) {
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        horizontalArrangement = Arrangement.spacedBy(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun ActionsPage() {
    val send = painterResource(R.drawable.ic_send)
    Caption("Buttons: primary, secondary, ghost, quiet; loading; disabled")
    Line {
        PrimaryButton("Send", onClick = {}, icon = send)
        SecondaryButton("Secondary", onClick = {})
        GhostButton("Ghost", onClick = {})
    }
    Line {
        QuietButton("Skip", onClick = {})
        PrimaryButton("Busy", onClick = {}, loading = true)
        SecondaryButton("Busy", onClick = {}, loading = true)
        SecondaryButton("Invite", onClick = {}, icon = painterResource(R.drawable.ic_qr_code))
    }
    Line {
        PrimaryButton("Send", onClick = {}, enabled = false)
        SecondaryButton("Cancel", onClick = {}, enabled = false)
        GhostButton("Ghost", onClick = {}, enabled = false)
    }
    Caption("Icon buttons: filled, plain, on a tile, disabled")
    Line {
        PrimaryIconButton(send, "Send", onClick = {})
        PlainIconButton(painterResource(R.drawable.ic_attach_file), "Attach file", onClick = {})
        PlainIconButton(painterResource(R.drawable.ic_call), "Call", onClick = {}, tile = true)
        PrimaryIconButton(send, "Send", onClick = {}, enabled = false)
        PlainIconButton(painterResource(R.drawable.ic_tx_mic), "Microphone", onClick = {}, enabled = false)
    }
    Caption("Switch, checkbox, radio button: on, off, disabled")
    Line {
        ToxiSwitch(true, {})
        ToxiSwitch(false, {})
        ToxiCheckbox(true, {})
        ToxiCheckbox(false, {})
        ToxiRadioButton(true, {})
        ToxiRadioButton(false, {})
    }
    Line {
        ToxiSwitch(true, {}, enabled = false)
        ToxiSwitch(false, {}, enabled = false)
        ToxiCheckbox(true, {}, enabled = false)
        ToxiRadioButton(true, {}, enabled = false)
    }
    Caption("Badges")
    Line {
        CountBadge(3)
        CountBadge(42)
        CountBadge(128)
        LabelBadge("NEW")
        LabelBadge("BETA", tone = BadgeTone.Highlight)
        LabelBadge("ADMIN", tone = BadgeTone.Accent)
        LabelBadge("MUTED", tone = BadgeTone.Neutral)
    }
    Caption("Progress: 70 %, 4 %, unknown; loading ring")
    Column(Modifier.padding(horizontal = Spacing.l), verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
        ToxiProgressBar(0.7f)
        ToxiProgressBar(0.04f)
        ToxiProgressBar(null)
    }
    Line {
        LoadingRing(size = 24.dp)
        LoadingRing()
        LoadingRing(size = 64.dp)
    }
    Caption("Presence: a shape and a name for each state")
    Line {
        for (presence in Presence.entries) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PresenceBadge(presence, size = 18.dp, contentDescription = null)
                Text(presenceLabel(presence), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun ChatPage() {
    Banner("Not connected", tone = BannerTone.Warning, action = "Retry" to {})
    Column(Modifier.padding(horizontal = Spacing.l)) {
        SearchField(rememberTextFieldState("Ada"), placeholder = "Search contacts")
    }
    val picture = remember { samplePicture() }
    Line {
        Avatar("Ada Lovelace", "A1", presence = Presence.Available)
        Avatar("Grace Hopper", "G2", presence = Presence.Away)
        Avatar("Linus", "L3", presence = Presence.Busy)
        Avatar("Offline Person", "O4", presence = Presence.Offline)
        Avatar("Ring", "R5", ring = true)
        Avatar("Picture", "P6", picture = picture, presence = Presence.Available, ring = true)
        Avatar("Big", "B7", size = 72.dp, presence = Presence.Away, ring = true)
    }
    ListRow(
        "Ada Lovelace",
        supporting = "The icons look great.",
        leading = { Avatar("Ada Lovelace", "A1", presence = Presence.Available) },
        trailing = { CountBadge(128, contentDescription = "128 unread messages") },
        onClick = {},
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.l)) {
        DateSeparator("Today")
        MessageBubble("Hey! Did the new build work?", outgoing = false, meta = "09:41", position = BubblePosition.First)
        MessageBubble("The icons look great.", outgoing = false, meta = "09:41", position = BubblePosition.Last)
        MessageBubble(
            "Yes, all tests are green.",
            outgoing = true,
            meta = "09:42",
            position = BubblePosition.First,
            delivery = Delivery.Received,
        )
        MessageBubble(
            "Sending the APK now",
            outgoing = true,
            meta = "09:42",
            position = BubblePosition.Last,
            delivery = Delivery.Pending,
        )
        TypingIndicator()
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlainIconButton(painterResource(R.drawable.ic_attach_file), "Attach file", onClick = {}, tile = true)
        Column(Modifier.weight(1f)) { ToxiProgressBar(0.45f, contentDescription = "Sending photo.jpg") }
        PrimaryIconButton(painterResource(R.drawable.ic_send), "Send", onClick = {})
    }
}

@Composable
private fun ListsPage() {
    Column(Modifier.padding(horizontal = Spacing.l)) {
        ToxiTextField(rememberTextFieldState("Ada"), label = "Name", hint = "Shown to your contacts")
        ToxiTextField(rememberTextFieldState("12"), label = "Port", error = "Must be between 1 and 65535")
        ToxiPasswordField(rememberTextFieldState("secret"), label = "Password")
    }
    Section("Privacy") {
        SwitchRow("Typing indicator", checked = true, onCheckedChange = {
        }, supporting = "Show contacts when you are typing")
        SwitchRow("Run at boot", checked = false, onCheckedChange = {})
        SwitchRow("UDP enabled", checked = true, onCheckedChange = {
        }, supporting = "Disabled by the proxy", enabled = false)
        ListRow("Blocked contacts", supporting = "Only on this device", onClick = {})
    }
    Section("Theme") {
        Column(Modifier.selectableGroup()) {
            RadioRow("Dark", selected = true, onClick = {})
            RadioRow("Light", selected = false, onClick = {})
        }
    }
}

@Composable
private fun StatesPage() {
    ConversationSkeleton()
    ConversationSkeleton()
    EmptyState(
        "No chats yet",
        "Share your Tox ID or scan a friend's QR code to start.",
        action = "Add contact" to {},
    )
}

/** A stand-in for a profile picture: a diagonal gradient, so that cropping to a circle can be seen. */
private fun samplePicture(): ImageBitmap {
    val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
    val paint = Paint().apply {
        shader = LinearGradient(0f, 0f, 96f, 96f, 0xFFFFB74D.toInt(), 0xFF00695C.toInt(), Shader.TileMode.CLAMP)
    }
    Canvas(bitmap).drawRect(0f, 0f, 96f, 96f, paint)
    return bitmap.asImageBitmap()
}

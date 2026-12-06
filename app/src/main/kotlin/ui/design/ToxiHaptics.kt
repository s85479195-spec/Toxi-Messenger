// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * The four moments Toxi answers with a haptic: a switch or checkbox
 * changing, a long press that opens something, and an action that was
 * accepted or refused. The platform decides what the device does with
 * them: it follows the user's touch-feedback setting, and on Android
 * versions without the newer effects it uses an older one or nothing.
 */
@Stable
class ToxiHaptics internal constructor(private val feedback: HapticFeedback) {
    fun toggle(on: Boolean) =
        feedback.performHapticFeedback(if (on) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)

    fun longPress() = feedback.performHapticFeedback(HapticFeedbackType.LongPress)

    /** Something the user asked for was done, e.g. a friend request accepted. */
    fun confirm() = feedback.performHapticFeedback(HapticFeedbackType.Confirm)

    /** Something the user asked for was refused, e.g. a wrong password. */
    fun reject() = feedback.performHapticFeedback(HapticFeedbackType.Reject)
}

@Composable
fun rememberHaptics(): ToxiHaptics {
    val feedback = LocalHapticFeedback.current
    return remember(feedback) { ToxiHaptics(feedback) }
}

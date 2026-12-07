// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.design

import android.graphics.BitmapFactory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The picture a contact sent as their avatar, read off the main thread
 * from the `file://` URI in `Contact.avatarUri`. Null while it is being
 * read, when there is none (an empty URI) and when the file cannot be
 * decoded; [Avatar] shows initials then.
 */
@Composable
fun rememberAvatarPicture(avatarUri: String): ImageBitmap? {
    val picture by produceState<ImageBitmap?>(null, avatarUri) {
        value = if (avatarUri.isEmpty()) {
            null
        } else {
            withContext(Dispatchers.IO) {
                avatarUri.toUri().path?.let { BitmapFactory.decodeFile(it) }?.asImageBitmap()
            }
        }
    }
    return picture
}

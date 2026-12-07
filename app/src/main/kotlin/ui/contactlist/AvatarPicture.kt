// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.contactlist

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Avatars are at most 64 KiB as files; a few dozen decoded ones are cheap to keep.
private val pictures = LruCache<String, ImageBitmap>(48)

/**
 * The picture behind a contact's `avatarUri` (a file in the app's own
 * storage), decoded off the main thread. Null until it is there, when the
 * contact has no picture and when the file cannot be read; the avatar
 * shows initials then.
 */
@Composable
fun rememberAvatarPicture(avatarUri: String): ImageBitmap? {
    if (avatarUri.isEmpty()) return null
    val picture by produceState(pictures.get(avatarUri), avatarUri) {
        value = withContext(Dispatchers.IO) {
            val file = avatarUri.toUri().path?.let(::File) ?: return@withContext null
            // A contact that changes its avatar keeps the URI; the file's date tells the two apart.
            val key = "$avatarUri@${file.lastModified()}"
            pictures.get(key) ?: BitmapFactory.decodeFile(file.path)?.asImageBitmap()?.also {
                pictures.put(key, it)
                pictures.put(avatarUri, it)
            }
        }
    }
    return picture
}

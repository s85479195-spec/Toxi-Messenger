// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import java.io.FileNotFoundException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val WORK_DIR = "outgoing"

/**
 * Makes a copy of a file without its metadata before the file is sent.
 *
 * - The user's file is only read, never changed.
 * - The copy is written to an app-private cache directory. It belongs to
 *   whoever gets the [ScrubResult.Cleaned]; the file transfer deletes it when
 *   the transfer ends, and [clearStale] removes what a crash left behind.
 * - The work is done on the IO dispatcher and stops when the calling
 *   coroutine is cancelled; no copy is left then.
 * - Which formats are cleaned, and how, is described at [ScrubEngine],
 *   [JpegScrubber], [PngScrubber], [WebpScrubber], [GifScrubber],
 *   [ZipScrubber] and [IsoMediaScrubber] (MP4, MOV, M4A, 3GP). Everything
 *   else, MKV/WebM, PDF, HEIC, AVIF and TIFF included, is
 *   [ScrubResult.CannotClean].
 */
@Singleton
class MetadataScrubber @Inject constructor(private val context: Context) {
    private val workDir: File get() = workDir(context)

    /**
     * @param displayName the name of the file as the user knows it
     * @param anonymiseName announce a random name ([FileNames.anonymous]) instead of [displayName]
     */
    suspend fun scrub(uri: Uri, displayName: String, anonymiseName: Boolean): ScrubResult {
        val name = if (anonymiseName) FileNames.anonymous(displayName) else displayName
        val coroutine = currentCoroutineContext()
        val outcome = withContext(Dispatchers.IO) {
            ScrubEngine.scrub(
                open = {
                    try {
                        context.contentResolver.openInputStream(uri)
                    } catch (_: FileNotFoundException) {
                        null
                    }
                },
                work = workDir,
                verify = { _, file -> decodes(file) },
                tick = { coroutine.ensureActive() },
            )
        }
        return when (outcome) {
            is ScrubEngine.Outcome.Cleaned -> ScrubResult.Cleaned(outcome.file, name, outcome.removed)
            is ScrubEngine.Outcome.Unchanged -> ScrubResult.Unchanged(name)
            is ScrubEngine.Outcome.Failed -> ScrubResult.CannotClean(name, outcome.reason)
        }
    }

    /**
     * Whether the platform still reads [file] as a picture (its header and size; the pixels are not decoded).
     * Videos are not asked here: [ScrubEngine] reads them again with its own rules.
     */
    private fun decodes(file: File): Boolean {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, options)
        return options.outWidth > 0 && options.outHeight > 0
    }

    companion object {
        fun workDir(context: Context): File = File(context.cacheDir, WORK_DIR)

        /** Deletes the copies of earlier runs of the app. Call it before anything is sent. */
        fun clearStale(context: Context) {
            workDir(context).listFiles()?.forEach { it.delete() }
        }
    }
}

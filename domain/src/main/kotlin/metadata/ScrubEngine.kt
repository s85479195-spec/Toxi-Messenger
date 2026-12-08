// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipFile

private const val SNIFF = 16
private val JPEG_MAGIC = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte())
private val PNG_MAGIC = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
private val GIF_MAGIC = ascii("GIF8")
private val RIFF_MAGIC = ascii("RIFF")
private val WEBP_MAGIC = ascii("WEBP")
private const val WEBP_MAGIC_AT = 8
private val ZIP_MAGIC = byteArrayOf('P'.code.toByte(), 'K'.code.toByte(), 3, 4)

/**
 * Picks the scrubber for a file by its first bytes (not by its name or the
 * type a provider claims) and runs it. Plain JVM code, no Android.
 *
 * The file is read once, front to back, through one buffer; pictures of any
 * size need no more memory than that. Office files are copied into [work]
 * first, because a ZIP archive is read from its end; videos are copied and
 * then cleaned in place, because their index may come after the media data.
 */
object ScrubEngine {
    sealed interface Outcome {
        /** [file] lies in the work directory and now belongs to the caller. */
        data class Cleaned(val file: File, val format: ScrubFormat, val removed: Set<Removed>) : Outcome
        data class Unchanged(val format: ScrubFormat) : Outcome
        data class Failed(val reason: CannotCleanReason) : Outcome
    }

    /**
     * @param open the content of the file, or null if it cannot be opened
     * @param work an app-private directory for the copy
     * @param verify whether the copy of a picture can still be decoded
     * @param tick called often; throws to cancel
     *
     * Whatever happens (failure, cancellation, nothing to remove), no file is left in [work] unless
     * [Outcome.Cleaned] is returned.
     */
    fun scrub(open: () -> InputStream?, work: File, verify: (ScrubFormat, File) -> Boolean, tick: () -> Unit): Outcome {
        var output: File? = null
        var archive: File? = null
        var keep = false
        try {
            if (!work.isDirectory && !work.mkdirs()) return Outcome.Failed(CannotCleanReason.ReadFailed)
            val stream = open() ?: return Outcome.Failed(CannotCleanReason.ReadFailed)
            val (format, removed) = stream.use {
                val src = Source(it, tick)
                val head = src.peek(SNIFF)
                val picture = pictureFormat(head)
                when {
                    picture != null -> {
                        val out = File.createTempFile("clean", null, work).also { f -> output = f }
                        picture to scrubPicture(picture, src, out)
                    }
                    IsoMediaScrubber.recognise(head) -> {
                        val out = File.createTempFile("clean", null, work).also { f -> output = f }
                        out.outputStream().use { o -> src.copyRest(o) }
                        ScrubFormat.IsoMedia to IsoMediaScrubber.scrub(out, tick)
                    }
                    head.startsWith(ZIP_MAGIC) -> {
                        val copy = File.createTempFile("archive", null, work).also { f -> archive = f }
                        copy.outputStream().use { o -> src.copyRest(o) }
                        val out = File.createTempFile("clean", null, work).also { f -> output = f }
                        ZipScrubber.scrub(copy, out, work, tick)
                    }
                    else -> return Outcome.Failed(CannotCleanReason.Unsupported)
                }
            }
            val out = checkNotNull(output)
            if (removed.isEmpty()) return Outcome.Unchanged(format)
            val readable = when (format) {
                ScrubFormat.Ooxml, ScrubFormat.Odf -> ZipFile(out).use { zip -> zip.size() > 0 }
                // Read again with the same strict rules: it has to parse and have nothing left to remove.
                ScrubFormat.IsoMedia -> IsoMediaScrubber.isClean(out, tick)
                else -> verify(format, out)
            }
            if (!readable) return Outcome.Failed(CannotCleanReason.Damaged)
            keep = true
            return Outcome.Cleaned(out, format, removed)
        } catch (e: ScrubFailure) {
            return Outcome.Failed(e.reason)
        } catch (_: IOException) {
            return Outcome.Failed(CannotCleanReason.ReadFailed)
        } catch (_: SecurityException) {
            return Outcome.Failed(CannotCleanReason.ReadFailed)
        } finally {
            archive?.delete()
            if (!keep) output?.delete()
        }
    }

    internal fun pictureFormat(head: ByteArray): ScrubFormat? = when {
        head.startsWith(JPEG_MAGIC) -> ScrubFormat.Jpeg
        head.startsWith(PNG_MAGIC) -> ScrubFormat.Png
        head.startsWith(GIF_MAGIC) -> ScrubFormat.Gif
        head.startsWith(RIFF_MAGIC) && head.startsWith(WEBP_MAGIC, WEBP_MAGIC_AT) -> ScrubFormat.Webp
        else -> null
    }

    internal fun scrubPicture(format: ScrubFormat, src: Source, output: File): Set<Removed> = when (format) {
        ScrubFormat.Jpeg -> JpegScrubber.scrub(src, output)
        ScrubFormat.Png -> PngScrubber.scrub(src, output)
        ScrubFormat.Gif -> GifScrubber.scrub(src, output)
        ScrubFormat.Webp -> WebpScrubber.scrub(src, output)
        ScrubFormat.Ooxml, ScrubFormat.Odf, ScrubFormat.IsoMedia -> error("not a picture")
    }
}

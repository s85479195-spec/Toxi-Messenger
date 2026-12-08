// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File

/** The kinds of data a scrubber takes out of a file. */
enum class Removed {
    /** Exif: camera, time, GPS position, embedded thumbnail. */
    Exif,

    /** XMP packets: author, software, history, position. */
    Xmp,

    /** IPTC / Photoshop resources: caption, author, location. */
    Iptc,

    /** Free text: JPEG and GIF comments, PNG text chunks. */
    Text,

    /** The time of the last change (PNG `tIME`, dates of ZIP entries). */
    Timestamp,

    /** A thumbnail stored next to the picture (JFIF/JFXX). */
    Thumbnail,

    /** Other blocks that applications add and that are not needed to show the picture. */
    ApplicationData,

    /** Bytes after the end of the picture (motion photo video, further pictures, HDR gain map). */
    TrailingData,

    /** Document properties of office files: author, company, dates, application, custom properties. */
    DocumentProperties,

    /** Metadata of pictures stored inside an office file. */
    EmbeddedPictures,

    /**
     * The metadata boxes of a video or audio file (`udta`, `meta`): title, artist, cover, location, make
     * and model of the device, software, dates.
     */
    MediaMetadata,

    /** Tracks of a video that carry no picture or sound: timed metadata (positions, faces) and timecode. */
    MetadataTracks,

    /** Bytes in the media data of a video that no remaining track uses, such as the samples of removed tracks. */
    UnusedMediaData,
}

/** Why a file is sent as it is, or not without asking. */
enum class CannotCleanReason {
    /** Not a format Toxi can clean. */
    Unsupported,

    /** A format Toxi cleans, but this file is not built the way the format says. */
    Damaged,

    /** Signed or encrypted: changing it would break it. */
    Protected,

    /** The file could not be read or the copy could not be written. */
    ReadFailed,
}

/** The formats that are cleaned. [IsoMedia]: MP4, MOV (QuickTime), M4A, M4V, 3GP and 3G2. */
enum class ScrubFormat { Jpeg, Png, Webp, Gif, Ooxml, Odf, IsoMedia }

/** What [MetadataScrubber] did with a file. [name] is the name to announce to the contact. */
sealed interface ScrubResult {
    val name: String

    /** [file] is a copy without the metadata, in the app's cache; whoever takes it deletes it. */
    data class Cleaned(val file: File, override val name: String, val removed: Set<Removed>) : ScrubResult

    /** A format Toxi cleans, and there was nothing to take out: the original can be sent. */
    data class Unchanged(override val name: String) : ScrubResult

    /** Nothing was written. The original may hold metadata. */
    data class CannotClean(override val name: String, val reason: CannotCleanReason) : ScrubResult
}

/** Thrown inside the scrubbers when a file cannot be cleaned; never leaves [ScrubEngine]. */
internal class ScrubFailure(val reason: CannotCleanReason, message: String) : Exception(message)

internal fun damaged(what: String): Nothing = throw ScrubFailure(CannotCleanReason.Damaged, what)

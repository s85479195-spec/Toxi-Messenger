// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.File
import java.io.RandomAccessFile

private const val HEADER = 8
private const val LARGE_HEADER = 16
private const val UUID_LENGTH = 16
private const val FULL_BOX = 4
private const val U32 = 4
private const val U64 = 8
private const val BYTE = 0xFF
private const val NIBBLE = 0x0F
private const val BITS = 8

// Payload sizes (after the 8-byte header) of the boxes whose times are set to 0, for version 0 and 1.
private const val MVHD_V0 = 100L
private const val MVHD_V1 = 112L
private const val TKHD_V0 = 84L
private const val TKHD_V1 = 96L
private const val MDHD_V0 = 24L
private const val MDHD_V1 = 36L
private const val TIMES_V0 = 8L
private const val TIMES_V1 = 16L
private const val TRACK_ID_V0 = 12L
private const val TRACK_ID_V1 = 20L
private const val HANDLER_AT = 8L
private const val HANDLER_PAYLOAD = 24L
private const val HANDLER_IN_BOX = 16L

// What is read into memory at most: sample descriptions, one sample table, one small box.
private const val MAX_DESCRIPTIONS = 1L shl 20
private const val MAX_TABLE = 8L shl 20
private const val MAX_SMALL = 64L shl 10
private const val MAX_SAMPLES = 1L shl 24
private const val MAX_CHUNKS = 1 shl 20

// Samsung's trailer ("SEF"): blocks, then a directory "SEFH", then its length and "SEFT".
private const val SEF_FOOTER = 8
private const val SEF_HEADER = 12
private const val SEF_ENTRY = 12
private const val SEF_MAX = 0x10000L
private const val SEF_BLOCK_HEADER = 8L

/** Boxes a movie can begin with: the file type, or for older QuickTime files the movie, its data or padding. */
private val FIRST_BOXES = setOf("ftyp", "moov", "mdat", "wide", "free", "skip", "pnot")

/** Brands of still pictures and raw photos in the same box format (HEIF, HEIC, AVIF, Canon CR3 ...). */
private val IMAGE_BRANDS = setOf(
    "mif1", "mif2", "msf1", "miaf", "heic", "heix", "heim", "heis", "hevc", "hevx", "hevm", "hevs",
    "avif", "avis", "avio", "avci", "avcs", "jpeg", "jpgs", "vvic", "vvis", "j2ki", "j2is", "crx ",
)

/** Tracks with picture or sound: kept. */
private val KEPT_HANDLERS = setOf("vide", "soun")

/** Tracks that only describe the others: timed metadata (positions, faces, sensor data) and timecode. */
private val REMOVED_HANDLERS = setOf("meta", "tmcd")

/** Sample entries of encrypted or DRM-protected tracks (Common Encryption, Apple FairPlay, Audible). */
private val PROTECTED_ENTRIES = setOf("encv", "enca", "enct", "encs", "encf", "encm", "drms", "drmi", "aavd")

private val FREE = setOf("free", "skip", "wide")

/** Boxes with a fixed place in the tree. Anywhere else they make the file [damaged]. */
private val STRUCTURAL = setOf(
    "ftyp", "styp", "moov", "mdat", "moof", "mfra", "sidx", "ssix",
    "mvhd", "trak", "mvex", "tkhd", "tref", "edts", "elst", "mdia", "mdhd", "hdlr", "minf", "dinf", "dref", "stbl",
    "stsd", "stts", "ctts", "stss", "stsc", "stsz", "stz2", "stco", "co64",
    "mehd", "trex", "mfhd", "traf", "tfhd", "tfdt", "trun", "tfra", "mfro",
)

private val MVEX_KEPT = setOf("mehd", "trex", "leva", "trep")
private val MFRA_KEPT = setOf("tfra", "mfro")
private val SAMPLE_TABLE_KEPT = setOf(
    "stts", "ctts", "cslg", "stss", "stps", "sdtp", "stsh", "padb", "stdp", "sbgp", "sgpd", "subs", "csgp",
)
private val TRACK_FRAGMENT_KEPT = setOf("tfdt", "trun", "sbgp", "sgpd", "subs", "saiz", "saio", "sdtp")

// Edit lists, track groups and QuickTime's preload, input map, matte, autoselection and aperture boxes.
private val TRACK_KEPT = setOf("edts", "trgr", "load", "imap", "matt", "txas", "tapt", "clip")
private val MEDIA_HEADERS = setOf("vmhd", "smhd", "hmhd", "nmhd", "sthd", "gmhd", "hdlr")

private val XMP_UUID = uuid("be7acfcb97a942e89c71999491e3afac")

// PIFF (Smooth Streaming) protection boxes: protection system header, sample encryption, track encryption.
private val PIFF_UUIDS = listOf(
    uuid("d08a4f1810f34a82b6c832d8aba183d3"),
    uuid("a2394f525a9b4f14a2446c427c648df4"),
    uuid("8974dbce7be74c5184f97148f9882554"),
)

private val SINF = ascii("sinf")

/**
 * Cleans ISO base media files (ISO/IEC 14496-12) and QuickTime movies: MP4, MOV, M4A, M4V, 3GP, 3G2.
 * Nothing is decoded or encoded, and **no byte moves**: a box that goes is overwritten in place with a
 * `free` box of the same size filled with zeros. So every offset in the file stays true (chunk offsets
 * in `stco`/`co64`, fragment offsets in `tfhd`/`trun`, `sidx`, `mfra`), and fragmented files and 64-bit
 * sizes need no special handling. The file keeps its size; only a Samsung trailer at the end is cut off.
 *
 * The rules, box by box (a box not named here is unknown):
 * - **Kept byte for byte:** `ftyp`, `mdat` (see below), `moov` with `mvhd`, `trak`, `mvex` (`mehd`, `trex`,
 *   `leva`, `trep`), `iods`, QuickTime `ctab` and `clip`; in a track `tkhd`, `tref`, `edts`, `trgr`,
 *   `mdia` (`mdhd`, `hdlr`, `elng`, `minf`), QuickTime `load`, `imap`, `matt`, `txas`, `tapt`, `clip`; in
 *   `minf` the media headers, `dinf`/`dref` and `stbl` with its sample descriptions (codecs) and tables;
 *   at the top `styp`, `sidx`, `ssix`, `pdin`, `moof` (`mfhd`, `traf` with `tfhd`, `tfdt`, `trun`,
 *   `sbgp`, `sgpd`, `subs`, `saiz`, `saio`, `sdtp`) and `mfra` (`tfra`, `mfro`).
 * - **Times:** creation and modification time in `mvhd`, `tkhd` and `mdhd` are set to 0; version and size
 *   stay.
 * - **Overwritten** (`free`, zeros): `udta` and `meta` wherever they are (title, artist, cover, location
 *   `©xyz`, `loci`, `XMP_`, Apple's `keys`/`ilst`, Samsung's `smta`, Android's `com.android.*` keys,
 *   GoPro's camera data, every `©...` item), every `uuid` box (XMP, C2PA, vendor data), QuickTime previews
 *   (`pnot`, `PICT`), producer reference times (`prft`), and every unknown box at any level: readers are
 *   required to skip boxes they do not know, so nothing needed for playback can be among them. The
 *   content of `free`, `skip` and `wide` is zeroed.
 * - **Tracks:** a track of timed metadata (handler `meta`: positions, detected faces, sensor data) or
 *   timecode (`tmcd`, often the time of day) is overwritten as a whole; references to it from kept tracks
 *   go with it. A track with any other handler than picture (`vide`) or sound (`soun`), e.g. subtitles,
 *   chapters or hint tracks, makes the file [CannotCleanReason.Unsupported]: Toxi cannot judge their
 *   content (drones write positions into subtitles).
 * - **Media data:** in a movie without fragments, every byte of `mdat` that no kept track uses is zeroed:
 *   the samples of removed tracks and whatever else was left there. In a fragmented movie the samples
 *   are listed in the fragments, which are not followed; there `mdat` stays as it is, and a track to
 *   remove makes the file unsupported.
 * - **Samsung trailer** (`SEFH` … `SEFT` after the last box, e.g. capture time, country code): cut off.
 *
 * Strict: a wrong or truncated size, size 0 below the top level, bytes after the last box, a structural
 * box in the wrong place (which also bounds the depth: only the containers above are entered, and what
 * is overwritten is not read at all), a missing `moov`, `mdat` or mandatory box, inconsistent sample
 * tables or samples outside `mdat` make the file [damaged]. Encrypted or protected tracks (`encv`, `enca`,
 * `sinf`, `pssh`, `senc`, PIFF, FairPlay) are [CannotCleanReason.Protected]. Still pictures in this format
 * (HEIF, HEIC, AVIF, CR3), compressed or reference movies, media in another file and tables too large to
 * check are [CannotCleanReason.Unsupported].
 *
 * Not touched: what is inside the samples (e.g. the encoder settings that x264 writes into the video),
 * the names in `hdlr` and the encoder name in the sample descriptions.
 */
internal object IsoMediaScrubber {
    /** Whether [head], the first bytes of a file, look like a movie in this format (not a still picture). */
    fun recognise(head: ByteArray): Boolean {
        if (head.size < HEADER + U32) return false
        val size = head.u32(0)
        if (size != 0L && size != 1L && size < HEADER) return false
        val type = head.fourcc(U32)
        return type in FIRST_BOXES && !(type == "ftyp" && head.fourcc(HEADER) in IMAGE_BRANDS)
    }

    /** Cleans [file], a copy of the user's file, in place. Returns what was removed; nothing means no change. */
    fun scrub(file: File, tick: () -> Unit): Set<Removed> = RandomAccessFile(file, "rw").use { raf ->
        Planner(IsoFile(raf), tick).plan().apply(raf, write = true, tick)
    }

    /** Whether [file] is a movie these rules accept and that has nothing left to remove. */
    fun isClean(file: File, tick: () -> Unit): Boolean = try {
        RandomAccessFile(file, "r").use { raf ->
            Planner(IsoFile(raf), tick).plan().apply(raf, write = false, tick).isEmpty()
        }
    } catch (_: ScrubFailure) {
        false
    }
}

private fun unsupported(what: String): Nothing = throw ScrubFailure(CannotCleanReason.Unsupported, what)

private fun protectedBy(what: String): Nothing = throw ScrubFailure(CannotCleanReason.Protected, what)

private class Box(val type: String, val start: Long, val end: Long, val sizeHeader: Int, header: Int) {
    val payload: Long = start + header
    val payloadSize: Long get() = end - payload
}

private class IsoFile(private val raf: RandomAccessFile) {
    val length: Long = raf.length()

    fun read(at: Long, n: Int): ByteArray {
        val bytes = ByteArray(n)
        raf.seek(at)
        raf.readFully(bytes)
        return bytes
    }

    /** The box at [at], which has to end before [limit]. Only a box at the top may have size 0 (up to [limit]). */
    fun box(at: Long, limit: Long, top: Boolean): Box {
        if (limit - at < HEADER) damaged("box header at $at")
        val head = read(at, HEADER)
        val size = head.u32(0)
        val type = head.fourcc(U32)
        val sizeHeader: Int
        val end: Long
        when (size) {
            0L -> {
                if (!top) damaged("size 0 inside another box")
                sizeHeader = HEADER
                end = limit
            }
            1L -> {
                if (limit - at < LARGE_HEADER) damaged("64-bit size of $type")
                val large = read(at + HEADER, U64).u64(0)
                if (large < LARGE_HEADER || large > limit - at) damaged("64-bit size of $type")
                sizeHeader = LARGE_HEADER
                end = at + large
            }
            else -> {
                if (size < HEADER || size > limit - at) damaged("size of $type")
                sizeHeader = HEADER
                end = at + size
            }
        }
        val header = if (type == "uuid") sizeHeader + UUID_LENGTH else sizeHeader
        if (end - at < header) damaged("uuid box")
        return Box(type, at, end, sizeHeader, header)
    }

    fun payload(box: Box, max: Long): ByteArray {
        if (box.payloadSize > max) unsupported("${box.type} of ${box.payloadSize} bytes")
        return read(box.payload, box.payloadSize.toInt())
    }
}

private class Track(val box: Box, val firstEdit: Int) {
    var id = 0L
    var handler = ""
    var descriptions = 0L
    var toChunk: ByteArray? = null
    var sizes: ByteArray? = null
    var compactSizes = false
    var offsets: ByteArray? = null
    var wideOffsets = false
    var references: Box? = null
    val referenceBoxes = mutableListOf<Pair<Box, LongArray>>()
    var starts = LongArray(0)
    var ends = LongArray(0)
}

private sealed interface Edit {
    val at: Long
    val kind: Removed

    /** Makes the change if [write]; returns whether the bytes there were different from the result. */
    fun apply(raf: RandomAccessFile, write: Boolean, buffer: ByteArray, tick: () -> Unit): Boolean
}

/** Bytes [at] until [to] become zeros. */
private class Zero(override val at: Long, val to: Long, override val kind: Removed) : Edit {
    override fun apply(raf: RandomAccessFile, write: Boolean, buffer: ByteArray, tick: () -> Unit): Boolean {
        var changed = false
        var position = at
        while (position < to) {
            tick()
            val n = minOf(buffer.size.toLong(), to - position).toInt()
            raf.seek(position)
            raf.readFully(buffer, 0, n)
            if (!isZero(buffer, n)) {
                changed = true
                if (write) {
                    buffer.fill(0, 0, n)
                    raf.seek(position)
                    raf.write(buffer, 0, n)
                }
            }
            position += n
        }
        return changed
    }

    private fun isZero(buffer: ByteArray, n: Int): Boolean {
        for (i in 0 until n) if (buffer[i] != 0.toByte()) return false
        return true
    }
}

/** [box] becomes a `free` box of the same size, with the same size field, filled with zeros. */
private class Blank(val box: Box, override val kind: Removed) : Edit {
    override val at: Long get() = box.start

    override fun apply(raf: RandomAccessFile, write: Boolean, buffer: ByteArray, tick: () -> Unit): Boolean {
        val type = ByteArray(U32)
        raf.seek(box.start + U32)
        raf.readFully(type)
        val renamed = !type.contentEquals(FREE_TYPE)
        if (renamed && write) {
            raf.seek(box.start + U32)
            raf.write(FREE_TYPE)
        }
        val zeroed = Zero(box.start + box.sizeHeader, box.end, kind).apply(raf, write, buffer, tick)
        return renamed || zeroed
    }

    private companion object {
        val FREE_TYPE = ascii("free")
    }
}

private class Plan(private val edits: List<Edit>, private val trailer: Long?) {
    fun apply(raf: RandomAccessFile, write: Boolean, tick: () -> Unit): Set<Removed> {
        val removed = mutableSetOf<Removed>()
        val buffer = ByteArray(COPY_BUFFER)
        for (edit in edits.sortedBy { it.at }) {
            if (edit.apply(raf, write, buffer, tick)) removed += edit.kind
        }
        if (trailer != null) {
            removed += Removed.TrailingData
            if (write) raf.setLength(trailer)
        }
        return removed
    }
}

/** Reads the box tree and decides what changes; changes nothing itself. */
private class Planner(private val file: IsoFile, private val tick: () -> Unit) {
    private val edits = mutableListOf<Edit>()
    private val mdats = mutableListOf<Box>()
    private val kept = mutableListOf<Track>()
    private val dropped = mutableListOf<Track>()
    private var movie = false
    private var extended = false
    private var fragments = false
    private var chunks = 0

    fun plan(): Plan {
        val trailer = samsungTrailer()
        val end = trailer ?: file.length
        var at = 0L
        var index = 0
        while (at < end) {
            tick()
            val box = file.box(at, end, top = true)
            top(box, index++)
            at = box.end
        }
        finish()
        return Plan(edits, trailer)
    }

    private fun top(box: Box, index: Int) {
        when (box.type) {
            "ftyp" -> {
                if (index != 0) damaged("ftyp is not the first box")
                brands(box)
            }
            "moov" -> {
                if (movie) damaged("second moov")
                movie = true
                movie(box)
            }
            "mdat" -> mdats += box
            "moof" -> {
                fragments = true
                fragment(box)
            }
            "mfra" -> keepOnly(box, MFRA_KEPT)
            "styp", "sidx", "ssix", "pdin" -> Unit
            "meta" -> {
                if (holdsImages(box)) unsupported("HEIF image items")
                blank(box, Removed.MediaMetadata)
            }
            else -> other(box)
        }
    }

    /** The rule for every box that is not kept where it is found. */
    private fun other(box: Box) {
        when (box.type) {
            in FREE -> if (box.end > box.start + box.sizeHeader) {
                edits += Zero(box.start + box.sizeHeader, box.end, Removed.ApplicationData)
            }
            "udta", "meta" -> blank(box, Removed.MediaMetadata)
            "uuid" -> uuid(box)
            "pssh", "senc", "sinf" -> protectedBy(box.type)
            "pnot", "PICT" -> blank(box, Removed.Thumbnail)
            "prft" -> blank(box, Removed.Timestamp)
            in STRUCTURAL -> damaged("${box.type} in the wrong place")
            else -> blank(box, Removed.ApplicationData)
        }
    }

    private fun blank(box: Box, kind: Removed) {
        edits += Blank(box, kind)
    }

    private inline fun children(parent: Box, from: Long = parent.payload, each: (Box) -> Unit) {
        var at = from
        while (at < parent.end) {
            tick()
            // QuickTime allows a list of boxes to end with a 32-bit zero.
            if (parent.end - at == U32.toLong() && file.read(at, U32).u32(0) == 0L) return
            val box = file.box(at, parent.end, top = false)
            each(box)
            at = box.end
        }
    }

    private fun keepOnly(parent: Box, keep: Set<String>) {
        children(parent) { if (it.type !in keep) other(it) }
    }

    private fun brands(ftyp: Box) {
        if (ftyp.payloadSize < HEADER || ftyp.payloadSize % U32 != 0L) damaged("ftyp")
        val data = file.payload(ftyp, MAX_SMALL)
        for (at in 0 until data.size step U32) {
            // The second field is the minor version, not a brand.
            if (at != U32 && data.fourcc(at) in IMAGE_BRANDS) unsupported("still picture (${data.fourcc(at)})")
        }
    }

    /** Whether a `meta` box at the top describes pictures (HEIF), with a `pict` handler. */
    private fun holdsImages(meta: Box): Boolean {
        // ISO's meta box has a version and flags; QuickTime's has not.
        for (skip in longArrayOf(FULL_BOX.toLong(), 0L)) {
            val at = meta.payload + skip
            if (meta.end - at >= HEADER + HANDLER_AT + U32 + U32 && file.read(at + U32, U32).fourcc(0) == "hdlr") {
                return file.read(at + HANDLER_IN_BOX, U32).fourcc(0) == "pict"
            }
        }
        return false
    }

    private fun uuid(box: Box) {
        val id = file.read(box.start + box.sizeHeader, UUID_LENGTH)
        when {
            PIFF_UUIDS.any { it.contentEquals(id) } -> protectedBy("PIFF protection box")
            id.contentEquals(XMP_UUID) -> blank(box, Removed.Xmp)
            else -> blank(box, Removed.ApplicationData)
        }
    }

    private fun movie(moov: Box) {
        var headers = 0
        children(moov) { box ->
            when (box.type) {
                "mvhd" -> {
                    headers++
                    times(box, MVHD_V0, MVHD_V1)
                }
                "trak" -> track(box)
                "mvex" -> {
                    if (extended) damaged("second mvex")
                    extended = true
                    keepOnly(box, MVEX_KEPT)
                }
                "iods", "ctab", "clip" -> Unit
                "cmov", "rmra" -> unsupported("compressed or reference movie")
                else -> other(box)
            }
        }
        if (headers != 1) damaged("moov without one mvhd")
    }

    /** Sets creation and modification time of `mvhd`, `tkhd` or `mdhd` to 0. */
    private fun times(box: Box, sizeV0: Long, sizeV1: Long) {
        if (box.payloadSize < 1) damaged(box.type)
        val (size, length) = when (file.read(box.payload, 1)[0].toInt()) {
            0 -> sizeV0 to TIMES_V0
            1 -> sizeV1 to TIMES_V1
            else -> damaged("version of ${box.type}")
        }
        if (box.payloadSize != size) damaged("size of ${box.type}")
        val from = box.payload + FULL_BOX
        edits += Zero(from, from + length, Removed.Timestamp)
    }

    private fun track(trak: Box) {
        val track = Track(trak, edits.size)
        var headers = 0
        var media = 0
        children(trak) { box ->
            when (box.type) {
                "tkhd" -> {
                    headers++
                    times(box, TKHD_V0, TKHD_V1)
                    val version = file.read(box.payload, 1)[0].toInt()
                    track.id = file.read(box.payload + if (version == 0) TRACK_ID_V0 else TRACK_ID_V1, U32).u32(0)
                }
                "tref" -> references(box, track)
                "mdia" -> {
                    media++
                    media(box, track)
                }
                in TRACK_KEPT -> Unit
                else -> other(box)
            }
        }
        if (headers != 1 || media != 1) damaged("trak without one tkhd and one mdia")
        when (track.handler) {
            in KEPT_HANDLERS -> {
                extents(track)
                kept += track
            }
            in REMOVED_HANDLERS -> {
                // Whatever was planned inside the track goes with it.
                while (edits.size > track.firstEdit) edits.removeAt(edits.size - 1)
                blank(trak, Removed.MetadataTracks)
                dropped += track
            }
            else -> unsupported("track with handler ${track.handler}")
        }
        track.toChunk = null
        track.sizes = null
        track.offsets = null
    }

    private fun references(tref: Box, track: Track) {
        if (track.references != null) damaged("second tref")
        track.references = tref
        children(tref) { box ->
            if (box.type in FREE) {
                other(box)
            } else {
                if (box.payloadSize % U32 != 0L) damaged("track reference")
                val data = file.payload(box, MAX_SMALL)
                track.referenceBoxes += box to LongArray(data.size / U32) { data.u32(it * U32) }
            }
        }
    }

    private fun media(mdia: Box, track: Track) {
        var headers = 0
        var handlers = 0
        var information = 0
        children(mdia) { box ->
            when (box.type) {
                "mdhd" -> {
                    headers++
                    times(box, MDHD_V0, MDHD_V1)
                }
                "hdlr" -> {
                    handlers++
                    if (box.payloadSize < HANDLER_PAYLOAD) damaged("hdlr")
                    track.handler = file.read(box.payload + HANDLER_AT, U32).fourcc(0)
                }
                "minf" -> {
                    information++
                    information(box, track)
                }
                "elng" -> Unit
                else -> other(box)
            }
        }
        if (headers != 1 || handlers != 1 || information != 1) damaged("mdia without one mdhd, hdlr and minf")
    }

    private fun information(minf: Box, track: Track) {
        var data = 0
        var tables = 0
        children(minf) { box ->
            when (box.type) {
                in MEDIA_HEADERS -> Unit
                "dinf" -> {
                    data++
                    dataInformation(box)
                }
                "stbl" -> {
                    tables++
                    sampleTable(box, track)
                }
                else -> other(box)
            }
        }
        if (data != 1 || tables != 1) damaged("minf without one dinf and one stbl")
    }

    private fun dataInformation(dinf: Box) {
        var references = 0
        children(dinf) { box ->
            if (box.type == "dref") {
                references++
                dataReferences(box)
            } else {
                other(box)
            }
        }
        if (references != 1) damaged("dinf without one dref")
    }

    /** Every data reference has to say "in this file", with nothing else in it (such as a path). */
    private fun dataReferences(dref: Box) {
        if (dref.payloadSize < HEADER) damaged("dref")
        val head = file.read(dref.payload, HEADER)
        if (head[0].toInt() != 0) damaged("version of dref")
        val count = head.u32(U32)
        var seen = 0L
        children(dref, dref.payload + HEADER) { entry ->
            seen++
            if (entry.payloadSize < FULL_BOX) damaged("data reference")
            val data = file.payload(entry, MAX_SMALL)
            val selfContained = data[FULL_BOX - 1].toInt() and 1 == 1
            var empty = true
            for (i in FULL_BOX until data.size) if (data[i].toInt() != 0) empty = false
            if (!selfContained || !empty) unsupported("media data in another file")
        }
        if (count == 0L || count != seen) damaged("entry count of dref")
    }

    private fun sampleTable(stbl: Box, track: Track) {
        var descriptions = 0
        children(stbl) { box ->
            when (box.type) {
                "stsd" -> {
                    descriptions++
                    track.descriptions = descriptions(box)
                }
                "stsc" -> {
                    if (track.toChunk != null) damaged("second stsc")
                    track.toChunk = file.payload(box, MAX_TABLE)
                }
                "stsz", "stz2" -> {
                    if (track.sizes != null) damaged("second table of sample sizes")
                    track.sizes = file.payload(box, MAX_TABLE)
                    track.compactSizes = box.type == "stz2"
                }
                "stco", "co64" -> {
                    if (track.offsets != null) damaged("second table of chunk offsets")
                    track.offsets = file.payload(box, MAX_TABLE)
                    track.wideOffsets = box.type == "co64"
                }
                in SAMPLE_TABLE_KEPT -> Unit
                "saiz", "saio" -> unsupported("auxiliary sample information outside fragments")
                else -> other(box)
            }
        }
        if (descriptions != 1 || track.toChunk == null || track.sizes == null || track.offsets == null) {
            damaged("stbl without stsd, stsc, sample sizes or chunk offsets")
        }
    }

    /** Checks the sample descriptions for protection; returns how many there are. */
    private fun descriptions(stsd: Box): Long {
        val data = file.payload(stsd, MAX_DESCRIPTIONS)
        if (data.size < HEADER || data[0].toInt() != 0) damaged("stsd")
        // A protection scheme can only be described in a `sinf` box, wherever it sits in an entry.
        if (data.find(SINF)) protectedBy("sinf")
        val count = data.u32(U32)
        var at = HEADER
        var seen = 0L
        while (at < data.size) {
            if (data.size - at == U32 && data.u32(at) == 0L) break
            if (data.size - at < HEADER) damaged("sample entry")
            val size = data.u32(at)
            if (size < HEADER || size > data.size - at) damaged("size of a sample entry")
            val type = data.fourcc(at + U32)
            if (type in PROTECTED_ENTRIES) protectedBy(type)
            seen++
            at += size.toInt()
        }
        if (count == 0L || count != seen) damaged("entry count of stsd")
        return count
    }

    /** Where the samples of a kept track are: one range per chunk, from `stsc`, `stsz`/`stz2` and `stco`/`co64`. */
    private fun extents(track: Track) {
        val offsets = checkNotNull(track.offsets)
        val sizes = checkNotNull(track.sizes)
        val toChunk = checkNotNull(track.toChunk)

        if (offsets.size < HEADER || offsets[0].toInt() != 0) damaged("chunk offsets")
        val chunkCount = offsets.u32(U32)
        val width = if (track.wideOffsets) U64 else U32
        if (offsets.size.toLong() != HEADER + chunkCount * width) damaged("number of chunk offsets")

        val sizesHeader = HEADER + U32
        if (sizes.size < sizesHeader || sizes[0].toInt() != 0) damaged("sample sizes")
        val sampleCount = sizes.u32(HEADER)
        if (sampleCount > MAX_SAMPLES) unsupported("$sampleCount samples")
        val fixed: Long
        val field: Int
        if (track.compactSizes) {
            fixed = 0
            field = sizes[HEADER - 1].toInt() and BYTE
            if (field != 4 && field != 8 && field != 16) damaged("field size of stz2")
            if (sizes.size.toLong() != sizesHeader + (sampleCount * field + BITS - 1) / BITS) damaged("stz2")
        } else {
            fixed = sizes.u32(U32)
            field = 32
            val expected = if (fixed == 0L) sizesHeader + U32 * sampleCount else sizesHeader.toLong()
            if (sizes.size.toLong() != expected) damaged("stsz")
        }
        fun sizeOf(sample: Long): Long {
            val i = sample.toInt()
            return when (field) {
                4 -> {
                    val pair = sizes[sizesHeader + i / 2].toInt()
                    (if (i % 2 == 0) pair shr 4 else pair).toLong() and NIBBLE.toLong()
                }
                8 -> sizes[sizesHeader + i].toLong() and BYTE.toLong()
                16 -> ((sizes[sizesHeader + 2 * i].toLong() and BYTE.toLong()) shl BITS) or
                    (sizes[sizesHeader + 2 * i + 1].toLong() and BYTE.toLong())
                else -> sizes.u32(sizesHeader + U32 * i)
            }
        }

        if (toChunk.size < HEADER || toChunk[0].toInt() != 0) damaged("stsc")
        val runs = toChunk.u32(U32)
        val run = 3 * U32
        if (toChunk.size.toLong() != HEADER + run * runs) damaged("number of stsc entries")
        if (runs == 0L) {
            if (chunkCount != 0L || sampleCount != 0L) damaged("samples without stsc")
            return
        }
        chunks += chunkCount.toInt()
        if (chunks > MAX_CHUNKS) unsupported("more than $MAX_CHUNKS chunks")

        val starts = LongArray(chunkCount.toInt())
        val ends = LongArray(chunkCount.toInt())
        var used = 0
        var sample = 0L
        for (r in 0 until runs.toInt()) {
            val first = toChunk.u32(HEADER + run * r)
            val perChunk = toChunk.u32(HEADER + run * r + U32)
            val description = toChunk.u32(HEADER + run * r + 2 * U32)
            val next = if (r + 1 < runs) toChunk.u32(HEADER + run * (r + 1)) else chunkCount + 1
            if (first < 1 || (r == 0 && first != 1L) || next <= first || next > chunkCount + 1) damaged("stsc runs")
            if (perChunk < 1 || description < 1 || description > track.descriptions) damaged("stsc entry")
            var chunk = first
            while (chunk < next) {
                if (perChunk > sampleCount - sample) damaged("more samples in chunks than in the sample sizes")
                val offset = if (track.wideOffsets) {
                    offsets.u64(HEADER + U64 * (chunk - 1).toInt())
                } else {
                    offsets.u32(HEADER + U32 * (chunk - 1).toInt())
                }
                var length = 0L
                if (fixed != 0L) {
                    length = fixed * perChunk
                    sample += perChunk
                } else {
                    repeat(perChunk.toInt()) { length += sizeOf(sample++) }
                }
                if (offset < 0 || length > Long.MAX_VALUE - offset) damaged("chunk offset")
                if (length > 0) {
                    starts[used] = offset
                    ends[used] = offset + length
                    used++
                }
                chunk++
            }
            tick()
        }
        if (sample != sampleCount) damaged("fewer samples in chunks than in the sample sizes")
        track.starts = starts.copyOf(used)
        track.ends = ends.copyOf(used)
    }

    private fun fragment(moof: Box) {
        var headers = 0
        children(moof) { box ->
            when (box.type) {
                "mfhd" -> headers++
                "traf" -> trackFragment(box)
                else -> other(box)
            }
        }
        if (headers != 1) damaged("moof without one mfhd")
    }

    private fun trackFragment(traf: Box) {
        var headers = 0
        children(traf) { box ->
            when (box.type) {
                "tfhd" -> headers++
                in TRACK_FRAGMENT_KEPT -> Unit
                else -> other(box)
            }
        }
        if (headers != 1) damaged("traf without one tfhd")
    }

    private fun finish() {
        if (!movie) damaged("no moov")
        if (mdats.isEmpty()) damaged("no mdat")
        if (fragments && !extended) damaged("movie fragments without mvex")
        if (kept.isEmpty()) unsupported("no track with picture or sound")
        val ids = (kept + dropped).map { it.id }
        if (0L in ids || ids.toSet().size != ids.size) damaged("track ids")
        if (extended && dropped.isNotEmpty()) unsupported("a track to remove in a fragmented movie")
        unlink(dropped.map { it.id }.toSet())
        zeroUnused()
    }

    /** References from kept tracks to removed ones go: the reference box, or `tref` if nothing else is in it. */
    private fun unlink(gone: Set<Long>) {
        if (gone.isEmpty()) return
        for (track in kept) {
            val links = track.referenceBoxes.filter { (_, ids) -> ids.any { it in gone } }
            if (links.isEmpty()) continue
            val mixed = links.any { (_, ids) -> !ids.all { it in gone } }
            if (mixed) unsupported("a reference to a removed and a kept track")
            if (links.size == track.referenceBoxes.size) {
                blank(checkNotNull(track.references), Removed.MetadataTracks)
            } else {
                links.forEach { (box, _) -> blank(box, Removed.MetadataTracks) }
            }
        }
    }

    /** Checks that every chunk of a kept track lies in `mdat`; zeroes the rest of `mdat` (without fragments). */
    private fun zeroUnused() {
        var n = 0
        for (track in kept) n += track.starts.size
        val starts = LongArray(n)
        val ends = LongArray(n)
        var i = 0
        for (track in kept) {
            track.starts.copyInto(starts, i)
            track.ends.copyInto(ends, i)
            i += track.starts.size
        }
        val payloads = mdats.map { it.payload }.toLongArray()
        for (k in 0 until n) {
            val m = payloads.binarySearch(starts[k]).let { if (it >= 0) it else -it - 2 }
            if (m < 0 || ends[k] > mdats[m].end) damaged("samples outside mdat")
        }
        if (extended) return

        // The parts of the file that kept samples cover, merged.
        starts.sort()
        ends.sort()
        val covered = ArrayList<LongArray>()
        var depth = 0
        var from = 0L
        var s = 0
        var e = 0
        while (e < n) {
            if (s < n && starts[s] <= ends[e]) {
                if (depth++ == 0) from = starts[s]
                s++
            } else {
                if (--depth == 0) covered += longArrayOf(from, ends[e])
                e++
            }
        }
        var c = 0
        for (mdat in mdats) {
            var at = mdat.payload
            while (c < covered.size && covered[c][0] < mdat.end) {
                if (covered[c][0] > at) edits += Zero(at, covered[c][0], Removed.UnusedMediaData)
                at = maxOf(at, covered[c][1])
                c++
            }
            if (at < mdat.end) edits += Zero(at, mdat.end, Removed.UnusedMediaData)
        }
    }

    /**
     * Where Samsung's trailer begins, if the file ends with one and the boxes end exactly there. Its layout,
     * as ExifTool reads it: blocks, then a directory "SEFH" (version, count, 12 bytes per block: type,
     * distance back from the directory, size), then the directory's length (little endian) and "SEFT".
     */
    private fun samsungTrailer(): Long? {
        val length = file.length
        if (length < SEF_FOOTER + SEF_HEADER) return null
        val footer = file.read(length - SEF_FOOTER, SEF_FOOTER)
        if (footer.fourcc(U32) != "SEFT") return null
        val size = footer.le32(0)
        if (size < SEF_HEADER || size >= SEF_MAX || size > length - SEF_FOOTER) return null
        val directory = length - SEF_FOOTER - size
        val entries = file.read(directory, size.toInt())
        if (entries.fourcc(0) != "SEFH") return null
        val count = entries.le32(HEADER)
        if (SEF_HEADER + SEF_ENTRY * count > size) return null
        var first = 0L
        for (i in 0 until count.toInt()) {
            val entry = SEF_HEADER + SEF_ENTRY * i
            val back = entries.le32(entry + U32)
            val blockSize = entries.le32(entry + HEADER)
            if (back > directory || blockSize > back || blockSize < SEF_BLOCK_HEADER) return null
            val nameLength = file.read(directory - back + U32, U32).le32(0)
            if (nameLength + SEF_BLOCK_HEADER > blockSize) return null
            first = maxOf(first, back)
        }
        val start = directory - first
        return if (boxesEndAt(start)) start else null
    }

    private fun boxesEndAt(end: Long): Boolean {
        var at = 0L
        try {
            while (at < end) {
                tick()
                at = file.box(at, end, top = false).end
            }
        } catch (_: ScrubFailure) {
            return false
        }
        return at == end
    }
}

private fun uuid(hex: String): ByteArray = ByteArray(UUID_LENGTH) {
    hex.substring(2 * it, 2 * it + 2).toInt(16).toByte()
}

private fun ByteArray.u32(at: Int): Long =
    ((this[at].toLong() and 0xFF) shl 24) or ((this[at + 1].toLong() and 0xFF) shl 16) or
        ((this[at + 2].toLong() and 0xFF) shl BITS) or (this[at + 3].toLong() and 0xFF)

private fun ByteArray.u64(at: Int): Long = (u32(at) shl 32) or u32(at + U32)

private fun ByteArray.le32(at: Int): Long =
    (this[at].toLong() and 0xFF) or ((this[at + 1].toLong() and 0xFF) shl BITS) or
        ((this[at + 2].toLong() and 0xFF) shl 16) or ((this[at + 3].toLong() and 0xFF) shl 24)

private fun ByteArray.fourcc(at: Int): String = String(this, at, U32, Charsets.ISO_8859_1)

private fun ByteArray.find(needle: ByteArray): Boolean {
    outer@ for (i in 0..size - needle.size) {
        for (j in needle.indices) if (this[i + j] != needle[j]) continue@outer
        return true
    }
    return false
}

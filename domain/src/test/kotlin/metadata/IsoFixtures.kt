// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import java.io.ByteArrayOutputStream

// Builders for ISO base media files (ISO/IEC 14496-12) and an independent reader for the tests.

fun be64(v: Long) = bytesOf(be32((v ushr 32).toInt()), be32(v.toInt()))

fun concat(parts: List<ByteArray>): ByteArray = bytesOf(*parts.toTypedArray())

fun box(type: String, vararg parts: Any): ByteArray {
    val content = bytesOf(*parts)
    return bytesOf(be32(8 + content.size), type, content)
}

fun fullBox(type: String, version: Int, flags: Int, vararg parts: Any): ByteArray =
    box(type, version, flags ushr 16 and 0xFF, flags ushr 8 and 0xFF, flags and 0xFF, *parts)

/** A box with a 64-bit size. */
fun largeBox(type: String, vararg parts: Any): ByteArray {
    val content = bytesOf(*parts)
    return bytesOf(be32(1), type, be64(16L + content.size), content)
}

fun uuidOf(hex: String) = ByteArray(16) { hex.substring(2 * it, 2 * it + 2).toInt(16).toByte() }

val XMP_BOX_UUID = uuidOf("be7acfcb97a942e89c71999491e3afac")

const val MOVIE_TIME = 0x7A6B5C4D

fun mvhd(time: Int = MOVIE_TIME, version: Int = 0): ByteArray = if (version == 0) {
    fullBox(
        "mvhd", 0, 0, be32(time), be32(time), be32(1000), be32(500), be32(0x10000), be16(0x100), ByteArray(10),
        MATRIX, ByteArray(24), be32(9),
    )
} else {
    fullBox(
        "mvhd", 1, 0, be64(time.toLong()), be64(time.toLong()), be32(1000), be64(500), be32(0x10000), be16(0x100),
        ByteArray(10), MATRIX, ByteArray(24), be32(9),
    )
}

private val MATRIX =
    bytesOf(be32(0x10000), be32(0), be32(0), be32(0), be32(0x10000), be32(0), be32(0), be32(0), be32(0x40000000))

fun tkhd(id: Int, time: Int = MOVIE_TIME): ByteArray = fullBox(
    "tkhd", 0, 3, be32(time), be32(time), be32(id), be32(0), be32(500), ByteArray(8), be16(0), be16(0), be16(0x100),
    be16(0), MATRIX, be32(64 shl 16), be32(48 shl 16),
)

fun mdhd(time: Int = MOVIE_TIME): ByteArray =
    fullBox("mdhd", 0, 0, be32(time), be32(time), be32(1000), be32(500), be16(0x55C4), be16(0))

fun hdlr(handler: String, name: String = "Handler"): ByteArray =
    fullBox("hdlr", 0, 0, be32(0), handler, ByteArray(12), name, 0)

fun selfContainedDref(): ByteArray = box("dinf", fullBox("dref", 0, 0, be32(1), fullBox("url ", 0, 1)))

/** Sample entries; the scrubber does not look into them beyond their type and protection. */
fun videoEntry(type: String = "avc1", vararg inside: Any) =
    box(type, ByteArray(6), be16(1), ByteArray(70), box("avcC", 1, 0x64, 0, 0x0A), *inside)

fun audioEntry(type: String = "mp4a", vararg inside: Any) =
    box(type, ByteArray(6), be16(1), ByteArray(20), box("esds", ByteArray(4), 3, 25, 0, 1), *inside)

fun metadataEntry() =
    box("mebx", ByteArray(6), be16(1), box("keys", box("keyd", "mdtacom.apple.quicktime.location.ISO6709")))

fun timecodeEntry() = box("tmcd", ByteArray(6), be16(1), be32(0), be32(0), be32(25), be32(1), 25, 0)

class SampleTrack(
    val id: Int,
    val handler: String,
    val entry: ByteArray,
    val samples: List<ByteArray>,
    val perChunk: Int = 1,
    /** Boxes put into the track after `tkhd`. */
    val extra: List<ByteArray> = emptyList(),
    /** Boxes put into `stbl` after the tables. */
    val tableExtra: List<ByteArray> = emptyList(),
    val dref: ByteArray = selfContainedDref(),
)

/**
 * A movie with [tracks]; their samples lie in one `mdat`, chunk by chunk in turn (as cameras interleave
 * them), after [unused] bytes that no track uses.
 */
fun movie(
    tracks: List<SampleTrack>,
    moovExtra: List<ByteArray> = emptyList(),
    before: List<ByteArray> = emptyList(),
    after: List<ByteArray> = emptyList(),
    moovFirst: Boolean = false,
    wide: Boolean = false,
    time: Int = MOVIE_TIME,
    ftyp: ByteArray = box("ftyp", "isom", be32(512), "isomiso2mp41"),
    unused: ByteArray = ByteArray(0),
    movieHeader: ByteArray = mvhd(time),
): ByteArray {
    val chunked = tracks.map { it.samples.chunked(it.perChunk) }
    val data = ByteArrayOutputStream()
    data.write(unused)
    val relative = tracks.map { mutableListOf<Long>() }
    for (c in 0 until chunked.maxOf { it.size }) {
        for ((t, chunks) in chunked.withIndex()) {
            if (c < chunks.size) {
                relative[t] += data.size().toLong()
                chunks[c].forEach { data.write(it) }
            }
        }
    }
    val content = data.toByteArray()
    val mdat = if (wide) largeBox("mdat", content) else box("mdat", content)
    val mdatHeader = if (wide) 16 else 8

    fun moov(base: Long) = box(
        "moov",
        movieHeader,
        concat(tracks.mapIndexed { i, t -> trak(t, relative[i].map { base + it }, wide, time) }),
        concat(moovExtra),
    )
    val head = bytesOf(ftyp, concat(before))
    val body = if (moovFirst) {
        val size = moov(0).size
        bytesOf(moov(head.size.toLong() + size + mdatHeader), mdat)
    } else {
        bytesOf(mdat, moov(head.size.toLong() + mdatHeader))
    }
    return bytesOf(head, body, concat(after))
}

private fun trak(track: SampleTrack, offsets: List<Long>, wide: Boolean, time: Int): ByteArray {
    val n = track.samples.size
    val chunkSizes = track.samples.chunked(track.perChunk).map { it.size }
    val runs = mutableListOf<ByteArray>()
    chunkSizes.forEachIndexed { i, size ->
        if (i == 0 || size != chunkSizes[i - 1]) runs += bytesOf(be32(i + 1), be32(size), be32(1))
    }
    val offsetTable = if (wide) {
        fullBox("co64", 0, 0, be32(offsets.size), concat(offsets.map { be64(it) }))
    } else {
        fullBox("stco", 0, 0, be32(offsets.size), concat(offsets.map { be32(it.toInt()) }))
    }
    val stbl = box(
        "stbl",
        fullBox("stsd", 0, 0, be32(1), track.entry),
        fullBox("stts", 0, 0, be32(1), be32(n), be32(100)),
        fullBox("stsc", 0, 0, be32(runs.size), concat(runs)),
        fullBox("stsz", 0, 0, be32(0), be32(n), concat(track.samples.map { be32(it.size) })),
        offsetTable,
        concat(track.tableExtra),
    )
    val header = when (track.handler) {
        "vide" -> fullBox("vmhd", 0, 1, ByteArray(8))
        "soun" -> fullBox("smhd", 0, 0, ByteArray(4))
        else -> fullBox("nmhd", 0, 0)
    }
    return box(
        "trak",
        tkhd(track.id, time),
        concat(track.extra),
        box("mdia", mdhd(time), hdlr(track.handler), box("minf", header, track.dref, stbl)),
    )
}

fun videoSamples(count: Int = 4) = List(count) { i ->
    bytesOf("VIDEO-SAMPLE-$i:", ByteArray(20 + i) { (it * 7 + i).toByte() })
}

fun audioSamples(count: Int = 3) = List(count) { i ->
    bytesOf("AUDIO-SAMPLE-$i:", ByteArray(12 + i) { (it * 3 + i).toByte() })
}

fun videoTrack(id: Int = 1, perChunk: Int = 2, extra: List<ByteArray> = emptyList(), entry: ByteArray = videoEntry()) =
    SampleTrack(id, "vide", entry, videoSamples(), perChunk, extra)

fun audioTrack(id: Int = 2, entry: ByteArray = audioEntry()) = SampleTrack(id, "soun", entry, audioSamples())

/** Timed metadata as iPhones write it (`mebx`), one position per sample, describing track 1. */
fun locationTrack(id: Int = 3) = SampleTrack(
    id,
    "meta",
    metadataEntry(),
    List(2) { bytesOf(be32(8 + SECRET_GPS.length), "data", SECRET_GPS) },
    extra = listOf(box("tref", box("cdsc", be32(1)))),
)

fun timecodeTrack(id: Int = 4) = SampleTrack(id, "tmcd", timecodeEntry(), listOf(be32(0x00ABCDEF)))

private val LOCI_POSITION = bytesOf(be32(0x000D0000), be32(0x00347851), be32(0))
private val LOCI_TAIL = bytesOf("earth", 0, SECRET_COMMENT, 0)
private val KEY_1 = String(be32(1), Charsets.ISO_8859_1)

/** Every kind of metadata the scrubber knows, in the places cameras and phones put it. */
fun movieWithMetadata(moovFirst: Boolean = false, wide: Boolean = false, after: List<ByteArray> = emptyList()) = movie(
    tracks = listOf(
        videoTrack(
            extra = listOf(
                box("tref", box("tmcd", be32(4))),
                box("udta", box("name", SECRET_COMMENT)),
                box("meta", hdlr("mdta"), box("keys", be32(0)), box("ilst", SECRET_DEVICE)),
            ),
        ),
        audioTrack(),
        locationTrack(),
        timecodeTrack(),
    ),
    moovExtra = listOf(
        box(
            "udta",
            box("©xyz", be16(SECRET_GPS.length), be16(0x15C7), SECRET_GPS),
            box("©mak", be16(SECRET_DEVICE.length), be16(0), SECRET_DEVICE),
            // 3GPP location: language, name, role, longitude, latitude, altitude (16.16), body, notes.
            box("loci", ByteArray(4), be16(0x15C7), "home", 0, 0, LOCI_POSITION, LOCI_TAIL),
            box("XMP_", XMP_PACKET),
            box("smta", box("saut", SECRET_DEVICE)),
        ),
        fullBox(
            "meta",
            0,
            0,
            hdlr("mdta"),
            box("keys", be32(0), be32(1), box("mdta", "com.android.version")),
            // Item 1 of the keys above.
            box("ilst", box(KEY_1, box("data", be32(1), be32(0), SECRET_DEVICE))),
        ),
        box("SDLN", "SEQ_SINGLE", SECRET_AUTHOR),
    ),
    before = listOf(
        box("uuid", XMP_BOX_UUID, XMP_PACKET),
        box("free", SECRET_COMMENT),
        box("pnot", be32(0), be16(0), "PICT", be16(1)),
        box("PICT", SECRET_AUTHOR),
    ),
    after = after,
    moovFirst = moovFirst,
    wide = wide,
    unused = bytesOf("LEFTOVER-", SECRET_AUTHOR),
)

/** A movie with nothing to remove. */
fun plainMovie(moovFirst: Boolean = false) = movie(listOf(videoTrack(), audioTrack()), moovFirst = moovFirst, time = 0)

/**
 * Samsung's trailer as ExifTool reads it: blocks of (2 zero bytes, type, name length, name, value), a
 * directory "SEFH" with version, count and per block (2 zero bytes, type, distance back from the directory,
 * size), then the directory's length and "SEFT", little endian.
 */
fun samsungTrailer(): ByteArray {
    val blocks = listOf(0x0A01 to ("Image_UTC_Data" to "1777629600000"), 0x0A20 to ("Location_Data" to SECRET_GPS))
    val data = ByteArrayOutputStream()
    val placed = blocks.map { (type, entry) ->
        val (name, value) = entry
        val block = bytesOf(0, 0, le16(type), le32(name.length), name, value)
        val at = data.size()
        data.write(block)
        Triple(type, at, block.size)
    }
    val total = data.size()
    val directory = bytesOf(
        "SEFH",
        le32(106),
        le32(placed.size),
        concat(placed.map { (type, at, size) -> bytesOf(0, 0, le16(type), le32(total - at), le32(size)) }),
    )
    return bytesOf(data.toByteArray(), directory, le32(directory.size), "SEFT")
}

// --- Reading, independent of the scrubber ---

class TestBox(val type: String, val start: Int, val payload: Int, val end: Int)

fun ByteArray.u32(at: Int): Long = ((this[at].toLong() and 0xFF) shl 24) or ((this[at + 1].toLong() and 0xFF) shl 16) or
    ((this[at + 2].toLong() and 0xFF) shl 8) or (this[at + 3].toLong() and 0xFF)

fun ByteArray.boxesIn(from: Int, to: Int): List<TestBox> {
    val boxes = mutableListOf<TestBox>()
    var at = from
    while (at + 8 <= to) {
        var size = u32(at)
        var header = 8
        if (size == 1L) {
            size = (u32(at + 8) shl 32) or u32(at + 12)
            header = 16
        } else if (size == 0L) {
            size = (to - at).toLong()
        }
        val type = String(this, at + 4, 4, Charsets.ISO_8859_1)
        if (type == "uuid") header += 16
        boxes += TestBox(type, at, at + header, at + size.toInt())
        at += size.toInt()
    }
    return boxes
}

private val CONTAINERS =
    setOf("moov", "trak", "mdia", "minf", "stbl", "dinf", "udta", "mvex", "moof", "traf", "mfra", "tref", "edts")

fun ByteArray.top(): List<TestBox> = boxesIn(0, size)

fun ByteArray.children(parent: TestBox): List<TestBox> = boxesIn(parent.payload, parent.end)

/** All boxes on [path] from the top, such as `"moov", "trak"`. */
fun ByteArray.path(vararg path: String): List<TestBox> {
    var level = top().filter { it.type == path[0] }
    for (type in path.drop(1)) level = level.flatMap { children(it) }.filter { it.type == type }
    return level
}

/** The types of all boxes in the containers that are walked, at every depth. */
fun ByteArray.allTypes(): List<String> {
    val types = mutableListOf<String>()
    fun walk(boxes: List<TestBox>) {
        for (b in boxes) {
            types += b.type
            if (b.type in CONTAINERS) walk(children(b))
        }
    }
    walk(top())
    return types
}

fun ByteArray.handlerOf(trak: TestBox): String {
    val hdlr = children(children(trak).single { it.type == "mdia" }).single { it.type == "hdlr" }
    return String(this, hdlr.payload + 8, 4, Charsets.ISO_8859_1)
}

/** Offset and size of every sample of [trak], from `stsc`, `stsz` and `stco`/`co64`. */
fun ByteArray.samples(trak: TestBox): List<Pair<Long, Int>> {
    val mdia = children(trak).single { it.type == "mdia" }
    val minf = children(mdia).single { it.type == "minf" }
    val stbl = children(minf).single { it.type == "stbl" }
    val tables = children(stbl).associateBy { it.type }
    val stsc = tables.getValue("stsc")
    val stsz = tables.getValue("stsz")
    val co64 = tables["co64"]
    val offsets = if (co64 != null) {
        List(u32(co64.payload + 4).toInt()) {
            (u32(co64.payload + 8 + 8 * it) shl 32) or u32(co64.payload + 12 + 8 * it)
        }
    } else {
        val stco = tables.getValue("stco")
        List(u32(stco.payload + 4).toInt()) { u32(stco.payload + 8 + 4 * it) }
    }
    val fixed = u32(stsz.payload + 4).toInt()
    val count = u32(stsz.payload + 8).toInt()
    val sizes = List(count) { if (fixed != 0) fixed else u32(stsz.payload + 12 + 4 * it).toInt() }
    val runs = u32(stsc.payload + 4).toInt()
    val result = mutableListOf<Pair<Long, Int>>()
    var sample = 0
    for (r in 0 until runs) {
        val first = u32(stsc.payload + 8 + 12 * r).toInt()
        val perChunk = u32(stsc.payload + 12 + 12 * r).toInt()
        val next = if (r + 1 < runs) u32(stsc.payload + 8 + 12 * (r + 1)).toInt() else offsets.size + 1
        for (chunk in first until next) {
            var at = offsets[chunk - 1]
            repeat(perChunk) {
                result += at to sizes[sample]
                at += sizes[sample]
                sample++
            }
        }
    }
    return result
}

fun ByteArray.sampleBytes(trak: TestBox): List<List<Byte>> =
    samples(trak).map { (at, size) -> copyOfRange(at.toInt(), at.toInt() + size).toList() }

/** Creation and modification time of `mvhd`, `tkhd` or `mdhd` (version 0 or 1). */
fun ByteArray.times(box: TestBox): Pair<Long, Long> = if (this[box.payload].toInt() == 0) {
    u32(box.payload + 4) to u32(box.payload + 8)
} else {
    ((u32(box.payload + 4) shl 32) or u32(box.payload + 8)) to ((u32(box.payload + 12) shl 32) or u32(box.payload + 16))
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.metadata

import im.toxi.domain.metadata.ScrubEngine.Outcome
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.concurrent.CancellationException
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * MP4, MOV, M4A and 3GP: hand-built movies with every kind of metadata the scrubber knows, and small real
 * files written by FFmpeg (`scripts/fixtures/iso-media/make-fixtures.sh`). The file structure is read back
 * by a reader of the tests' own ([path], [samples]), not by the scrubber.
 */
class IsoMediaScrubberTest {
    private lateinit var work: File

    @BeforeTest
    fun setUp() {
        work = Files.createTempDirectory("scrub-iso").toFile()
    }

    @AfterTest
    fun tearDown() {
        work.deleteRecursively()
    }

    private fun scrub(input: ByteArray, tick: () -> Unit = {}): Outcome = ScrubEngine.scrub({
        ByteArrayInputStream(input)
    }, work, { _, _ -> error("videos are not given to verify") }, tick)

    private fun cleaned(input: ByteArray): Pair<ByteArray, Outcome.Cleaned> {
        val outcome = assertIs<Outcome.Cleaned>(scrub(input))
        assertEquals(ScrubFormat.IsoMedia, outcome.format)
        assertEquals(listOf(outcome.file), work.listFiles().orEmpty().toList(), "only the copy is left")
        val bytes = outcome.file.readBytes()
        outcome.file.delete()
        return bytes to outcome
    }

    private fun assertRefused(reason: CannotCleanReason, input: ByteArray, what: String) {
        assertEquals(Outcome.Failed(reason), scrub(input), what)
        assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "nothing is left after: $what")
    }

    private fun assertNoSecrets(file: ByteArray) {
        for (secret in SECRETS + "+52.5200+013.4050" + "Image_UTC_Data") {
            assertFalse(file.contains(secret), "$secret is still in the file")
        }
    }

    /** The samples of every track with picture or sound, with their bytes. */
    private fun ByteArray.keptSamples() = path("moov", "trak").filter { handlerOf(it) in setOf("vide", "soun") }
        .map { samples(it) to sampleBytes(it) }

    // --- What goes and what stays ---

    @Test
    fun `a movie loses user data, metadata boxes and tracks, XMP, previews, leftovers and times, and nothing moves`() {
        val original = movieWithMetadata()
        SECRETS.forEach { assertTrue(original.contains(it), "the fixture holds $it") }

        val (clean, outcome) = cleaned(original)

        assertEquals(
            setOf(
                Removed.MediaMetadata,
                Removed.MetadataTracks,
                Removed.Xmp,
                Removed.Thumbnail,
                Removed.Timestamp,
                Removed.ApplicationData,
                Removed.UnusedMediaData,
            ),
            outcome.removed,
        )
        assertNoSecrets(clean)
        assertEquals(original.size, clean.size, "no byte moves")
        // The same boxes at the same places; what went is a free box of the same size.
        assertEquals(
            listOf("ftyp", "free", "free", "free", "free", "mdat", "moov"),
            clean.top().map { it.type },
        )
        assertEquals(original.top().map { it.start to it.end }, clean.top().map { it.start to it.end })
        assertEquals(
            listOf("mvhd", "trak", "trak", "free", "free", "free", "free", "free"),
            clean.path("moov").single().let { clean.children(it) }.map { it.type },
        )
        val video = clean.path("moov", "trak")[0]
        assertEquals(listOf("tkhd", "free", "free", "free", "mdia"), clean.children(video).map { it.type })
        assertEquals(listOf("vide", "soun"), clean.path("moov", "trak").map { clean.handlerOf(it) })

        // Picture and sound: the same offsets in the same tables, pointing at the same bytes.
        assertEquals(original.keptSamples(), clean.keptSamples())
        // Every other byte of mdat is zero now: the leftover at its start and the samples of the removed tracks.
        val mdat = clean.path("mdat").single()
        val used = clean.keptSamples().flatMap { (places, _) -> places }
            .flatMap { (at, size) -> (at.toInt() until at.toInt() + size) }.toSet()
        for (i in mdat.payload until mdat.end) if (i !in used) assertEquals(0, clean[i].toInt(), "byte $i of mdat")

        // Times are 0, everything else in the headers stays.
        for (header in clean.path("moov", "mvhd") + clean.path("moov", "trak", "tkhd") +
            clean.path("moov", "trak", "mdia", "mdhd")) {
            assertEquals(0L to 0L, clean.times(header), header.type)
            assertContentEquals(
                original.copyOfRange(header.payload + 12, header.end),
                clean.copyOfRange(header.payload + 12, header.end),
            )
        }

        // Every byte that changed lies in a box that went, a time field or mdat; everything else is identical.
        val moov = original.path("moov").single()
        val allowed = mutableListOf<IntRange>()
        original.top().filter {
            it.type != "ftyp" && it.type != "moov"
        }.forEach { allowed += it.start + 4 until it.end }
        original.children(moov).filter {
            it.type !in setOf("mvhd", "trak")
        }.forEach { allowed += it.start until it.end }
        original.path("moov", "trak").drop(2).forEach { allowed += it.start until it.end }
        original.children(original.path("moov", "trak")[0]).filter { it.type in setOf("tref", "udta", "meta") }
            .forEach { allowed += it.start until it.end }
        (
            original.path("moov", "mvhd") + original.path("moov", "trak", "tkhd") +
                original.path("moov", "trak", "mdia", "mdhd")
            )
            .forEach { allowed += it.payload + 4 until it.payload + 12 }
        for (i in original.indices) {
            if (original[i] != clean[i]) assertTrue(allowed.any { i in it }, "byte $i changed")
        }
    }

    @Test
    fun `the index can come first or last, and 64-bit sizes and chunk offsets work`() {
        for ((moovFirst, wide) in listOf(true to false, false to true, true to true)) {
            val original = movieWithMetadata(moovFirst = moovFirst, wide = wide)
            if (wide) {
                assertEquals(1L, original.u32(original.path("mdat").single().start), "mdat has a 64-bit size")
                assertTrue(original.path("moov", "trak", "mdia", "minf", "stbl", "co64").isNotEmpty())
            }

            val (clean, _) = cleaned(original)

            assertNoSecrets(clean)
            assertEquals(original.size, clean.size)
            assertEquals(original.keptSamples(), clean.keptSamples())
            val offsets = if (wide) "co64" else "stco"
            assertEquals(2, clean.path("moov", "trak", "mdia", "minf", "stbl", offsets).size, "picture and sound")
        }
    }

    @Test
    fun `samsung's trailer is cut off and everything before it stays where it is`() {
        val trailer = samsungTrailer()
        val original = movieWithMetadata(after = listOf(trailer))
        assertTrue(original.contains("SEFT") && original.contains(SECRET_GPS))

        val (clean, outcome) = cleaned(original)

        assertTrue(Removed.TrailingData in outcome.removed)
        assertEquals(original.size - trailer.size, clean.size)
        assertFalse(clean.contains("SEFH") || clean.contains("SEFT") || clean.contains("Image_UTC_Data"))
        assertNoSecrets(clean)
        assertEquals(original.keptSamples(), clean.keptSamples())

        // A trailer whose directory does not add up is not taken for one: the file is refused.
        val broken = trailer.copyOf().also { it[it.size - 8] = (it[it.size - 8] + 1).toByte() }
        assertRefused(CannotCleanReason.Damaged, movieWithMetadata(after = listOf(broken)), "broken trailer")
    }

    @Test
    fun `a movie without metadata is sent as it is, and a cleaned movie has nothing left to remove`() {
        assertEquals(Outcome.Unchanged(ScrubFormat.IsoMedia), scrub(plainMovie()))
        assertEquals(Outcome.Unchanged(ScrubFormat.IsoMedia), scrub(plainMovie(moovFirst = true)))
        val (clean, _) = cleaned(movieWithMetadata(after = listOf(samsungTrailer())))
        assertEquals(Outcome.Unchanged(ScrubFormat.IsoMedia), scrub(clean))
        assertEquals(emptyList(), work.listFiles().orEmpty().toList())
    }

    @Test
    fun `a fragmented movie keeps its fragments byte for byte and loses its user data`() {
        val original = fragmentedMovie(extra = listOf(box("udta", box("©xyz", SECRET_GPS))))

        val (clean, outcome) = cleaned(original)

        assertEquals(setOf(Removed.MediaMetadata, Removed.Timestamp), outcome.removed)
        assertNoSecrets(clean)
        val moov = original.path("moov").single()
        // Outside moov nothing changed: sidx, moof, trun with its data offset, mdat, mfra.
        assertContentEquals(original.copyOfRange(moov.end, original.size), clean.copyOfRange(moov.end, clean.size))
        assertEquals(listOf("ftyp", "moov", "sidx", "moof", "mdat", "mfra"), clean.top().map { it.type })
    }

    @Test
    fun `a fragmented movie with metadata in its fragments or a track to remove is handled or refused`() {
        val inFragment =
            fragmentedMovie(trafExtra = listOf(box("meta", SECRET_DEVICE), box("uuid", ByteArray(16), SECRET_AUTHOR)))
        val (clean, outcome) = cleaned(inFragment)
        assertEquals(setOf(Removed.MediaMetadata, Removed.ApplicationData, Removed.Timestamp), outcome.removed)
        assertNoSecrets(clean)

        assertRefused(
            CannotCleanReason.Unsupported,
            fragmentedMovie(tracks = listOf(fragmentTrack(1, "vide"), fragmentTrack(2, "meta"))),
            "metadata track in a fragmented movie",
        )
        assertRefused(CannotCleanReason.Damaged, fragmentedMovie(mvex = false), "fragments without mvex")
    }

    // --- Refused ---

    @Test
    fun `encrypted and protected movies are refused`() {
        val pssh = fullBox("pssh", 0, 0, ByteArray(16), be32(0))
        val cases = mapOf(
            "encv" to
                movie(listOf(videoTrack(entry = videoEntry("encv", box("sinf", box("frma", "avc1")))), audioTrack())),
            "enca" to movie(listOf(videoTrack(), audioTrack(entry = audioEntry("enca")))),
            "sinf in a plain entry" to movie(listOf(videoTrack(), audioTrack(entry = audioEntry("mp4a", box("sinf"))))),
            "FairPlay" to movie(listOf(videoTrack(), audioTrack(entry = audioEntry("drms")))),
            "pssh in moov" to movie(listOf(videoTrack(), audioTrack()), moovExtra = listOf(pssh)),
            "pssh in moof" to fragmentedMovie(moofExtra = listOf(pssh)),
            "senc in traf" to fragmentedMovie(trafExtra = listOf(fullBox("senc", 0, 0, be32(0)))),
            "PIFF" to
                movie(
                    listOf(videoTrack(), audioTrack()),
                    moovExtra = listOf(box("uuid", uuidOf("d08a4f1810f34a82b6c832d8aba183d3"), be32(0))),
                ),
        )
        for ((what, file) in cases) assertRefused(CannotCleanReason.Protected, file, what)
    }

    @Test
    fun `broken movies are refused and leave nothing`() {
        val good = movieWithMetadata()
        val moov = good.path("moov").single()
        val trak = good.path("moov", "trak").first()
        fun patched(at: Int, vararg bytes: Byte) = good.copyOf().also { bytes.copyInto(it, at) }
        fun withSize(box: TestBox, size: Long) = patched(box.start, *be32(size.toInt()))

        val video = listOf(videoTrack(), audioTrack())
        val cases = mapOf(
            "box larger than its parent" to good.children(moov).last().let { withSize(it, it.end - it.start + 4L) },
            "box larger than the file" to withSize(moov, moov.end - moov.start + 1L),
            "box smaller than its header" to withSize(trak, 4),
            "size 0 inside moov" to withSize(trak, 0),
            "size 0 at the top, but not last" to movie(video, moovFirst = true).let { f ->
                f.copyOf().also { be32(0).copyInto(it, f.path("moov").single().start) }
            },
            "64-bit size below 16" to bytesOf(movie(video), be32(1), "free", be64(8)),
            "garbage after the last box" to bytesOf(good, "XYZ"),
            "no moov" to bytesOf(box("ftyp", "isom", be32(0)), box("mdat", ByteArray(16))),
            "no mdat" to movie(video).let { f ->
                f.copyOf().also { ascii("free").copyInto(it, f.path("mdat").single().start + 4) }
            },
            "two moov" to bytesOf(movie(video), good.copyOfRange(moov.start, moov.end)),
            "ftyp not first" to bytesOf(box("free"), movie(video)),
            "moov in moov" to movie(video, moovExtra = listOf(box("moov", mvhd()))),
            "trak in trak" to
                movie(listOf(videoTrack(extra = listOf(box("trak", box("trak", box("trak"))))), audioTrack())),
            "nested too deep" to
                movie(video, moovExtra = listOf((1..64).fold(box("stbl")) { inner, _ -> box("minf", inner) })),
            "mdat inside moov" to movie(video, moovExtra = listOf(box("mdat", ByteArray(8)))),
            "mvhd of the wrong size" to movie(video, movieHeader = fullBox("mvhd", 0, 0, ByteArray(80))),
            "mvhd version 2" to movie(video, movieHeader = fullBox("mvhd", 2, 0, ByteArray(96))),
            "two mvhd" to movie(video, moovExtra = listOf(mvhd())),
            "trak without mdia" to movie(video, moovExtra = listOf(box("trak", tkhd(7)))),
            "the same track id twice" to movie(listOf(videoTrack(id = 1), audioTrack(id = 1))),
            "more samples in chunks than sizes" to movie(video).let { f ->
                val stsc = f.path("moov", "trak", "mdia", "minf", "stbl", "stsc").first()
                f.copyOf().also { be32(9).copyInto(it, stsc.payload + 12) }
            },
            "chunk outside mdat" to movie(video).let { f ->
                val stco = f.path("moov", "trak", "mdia", "minf", "stbl", "stco").first()
                f.copyOf().also { be32(f.size + 100).copyInto(it, stco.payload + 8) }
            },
            "chunk across the end of mdat" to movie(video).let { f ->
                val stco = f.path("moov", "trak", "mdia", "minf", "stbl", "stco").last()
                f.copyOf().also { be32(f.path("mdat").single().end - 2).copyInto(it, stco.payload + 8) }
            },
        )
        for ((what, file) in cases) assertRefused(CannotCleanReason.Damaged, file, what)
    }

    private fun withVideo(dref: ByteArray = selfContainedDref(), tableExtra: List<ByteArray> = emptyList()): ByteArray {
        val video = SampleTrack(1, "vide", videoEntry(), videoSamples(), dref = dref, tableExtra = tableExtra)
        return movie(listOf(video, audioTrack()))
    }

    private fun reference(entry: ByteArray) = box("dinf", fullBox("dref", 0, 0, be32(1), entry))

    @Test
    fun `pictures in the same box format, other tracks, external media and unknown structures are not cleaned`() {
        val video = listOf(videoTrack(), audioTrack())
        val heifMeta =
            fullBox("meta", 0, 0, hdlr("pict"), fullBox("pitm", 0, 0, be16(1)), fullBox("iinf", 0, 0, be16(0)))
        val cases = mapOf(
            "HEIF items in a movie" to movie(video, before = listOf(heifMeta)),
            "HEIF brand among the compatible ones" to movie(video, ftyp = box("ftyp", "isom", be32(0), "isommif1")),
            "AVIF" to bytesOf(box("ftyp", "avif", be32(0), "avifmif1miaf"), heifMeta, box("mdat")),
            "Canon CR3" to bytesOf(box("ftyp", "crx ", be32(1), "crx isom"), box("moov"), box("mdat")),
            "subtitles" to movie(video + SampleTrack(3, "text", box("tx3g", ByteArray(8)), listOf(bytesOf("hello")))),
            "hint track" to movie(video + SampleTrack(3, "hint", box("rtp ", ByteArray(8)), listOf(bytesOf("packet")))),
            "media in another file" to withVideo(dref = reference(fullBox("url ", 0, 0, "file:///a/b.mov", 0))),
            "a path in a self-contained reference" to withVideo(dref = reference(fullBox("url ", 0, 1, "/a/b", 0))),
            "compressed movie" to movie(video, moovExtra = listOf(box("cmov", box("dcom", "zlib")))),
            "auxiliary information" to withVideo(tableExtra = listOf(fullBox("saio", 0, 0, be32(0)))),
            "only metadata tracks" to movie(listOf(locationTrack(1))),
            "a reference to a kept and a removed track" to movie(
                listOf(
                    videoTrack(extra = listOf(box("tref", box("cdep", be32(2), be32(4))))),
                    audioTrack(),
                    timecodeTrack(),
                ),
            ),
        )
        for ((what, file) in cases) assertRefused(CannotCleanReason.Unsupported, file, what)
    }

    @Test
    fun `a movie cut off anywhere is refused and leaves no copy`() {
        val file =
            movie(listOf(videoTrack(), audioTrack(), locationTrack()), moovExtra = listOf(box("udta", SECRET_GPS)))
        for (length in 0 until file.size) {
            assertIs<Outcome.Failed>(scrub(file.copyOf(length)), "cut to $length of ${file.size} bytes")
            assertEquals(emptyList(), work.listFiles().orEmpty().toList())
        }
    }

    @Test
    fun `no damaged movie makes the scrubber throw, and what it accepts keeps its samples`() {
        val random = Random(20261208)
        val file = movieWithMetadata(after = listOf(samsungTrailer()))
        var accepted = 0
        var refused = 0
        repeat(1500) {
            val mutated = file.copyOf()
            repeat(1 + random.nextInt(3)) { mutated[random.nextInt(mutated.size)] = random.nextInt(256).toByte() }
            when (val outcome = scrub(mutated)) {
                is Outcome.Cleaned -> {
                    accepted++
                    val clean = outcome.file.readBytes()
                    outcome.file.delete()
                    // Whatever the samples are now, cleaning left them where they were.
                    val before = runCatching { mutated.keptSamples() }.getOrNull()
                    if (before != null) assertEquals(before, clean.keptSamples())
                }
                is Outcome.Unchanged -> accepted++
                is Outcome.Failed -> refused++
            }
            assertEquals(emptyList(), work.listFiles().orEmpty().toList())
        }
        assertTrue(accepted > 0 && refused > 0, "both ways were taken: $accepted accepted, $refused refused")
    }

    @Test
    fun `cancelling leaves no copy`() {
        val file = movieWithMetadata(after = listOf(samsungTrailer()))
        var ticks = 0
        scrub(file, tick = { ticks++ })
        work.listFiles()?.forEach { it.delete() }
        assertTrue(ticks > 10)
        for (stopAt in 1..ticks) {
            var seen = 0
            assertFailsWith<CancellationException> {
                scrub(file, tick = { if (++seen == stopAt) throw CancellationException("stop") })
            }
            assertEquals(emptyList(), work.listFiles().orEmpty().toList())
        }
    }

    /**
     * A movie whose media data is larger than all the memory this JVM may use, made up while it is read.
     * It can only get through if nothing holds the file.
     */
    @Test
    fun `a movie larger than the heap is cleaned`() {
        val heap = Runtime.getRuntime().maxMemory()
        val data = heap + 64L * 1024 * 1024
        assertTrue(data < 0xFFFFFFFFL - 16, "the heap of the test JVM ($heap bytes) is too large for this test")
        val track = SampleTrack(1, "vide", videoEntry(), listOf(ByteArray(0)))
        // One sample that fills all of mdat; its size is patched in below.
        val small = movie(listOf(track), moovExtra = listOf(box("udta", SECRET_GPS)), moovFirst = true)
        val mdat = small.path("mdat").single()
        val stsz = small.path("moov", "trak", "mdia", "minf", "stbl", "stsz").single()
        val head = small.copyOfRange(0, mdat.payload).also {
            be32(data.toInt()).copyInto(it, stsz.payload + 12)
            be32((8 + data).toInt()).copyInto(it, mdat.start)
        }
        val stream = Pattern(head, data)
        println("heap of the test JVM: $heap bytes, movie: ${head.size + data} bytes")

        val outcome = assertIs<Outcome.Cleaned>(ScrubEngine.scrub({ stream }, work, { _, _ -> true }, {}))

        assertEquals(setOf(Removed.MediaMetadata, Removed.Timestamp), outcome.removed)
        assertEquals(head.size + data, outcome.file.length())
        val start = outcome.file.inputStream().use { it.readNBytes(head.size) }
        assertNoSecrets(start)
        assertEquals(listOf("ftyp", "moov", "mdat"), start.top().map { it.type })
        assertEquals(listOf("mvhd", "trak", "free"), start.children(start.path("moov").single()).map { it.type })
        val end = outcome.file.inputStream().use {
            it.skip(outcome.file.length() - 4)
            it.readBytes()
        }
        assertContentEquals(ByteArray(4) { ((head.size + data - 4 + it) * 31 ushr 3).toByte() }, end)
    }

    // --- Real files written by FFmpeg ---

    private fun resource(name: String): ByteArray =
        assertNotNull(javaClass.getResourceAsStream("/metadata/iso/$name"), name).use { it.readBytes() }

    /** With TOXI_ISO_MEDIA_OUT set, the cleaned copies are kept there, for check-with-ffprobe.sh. */
    private fun export(name: String, clean: ByteArray) {
        val dir = System.getenv("TOXI_ISO_MEDIA_OUT").orEmpty()
        if (dir.isNotEmpty()) File(dir).apply { mkdirs() }.resolve(name).writeBytes(clean)
    }

    private fun assertCleanedLikeFfmpegWroteIt(name: String, expectRemoved: Set<Removed>, trackTypes: List<String>) {
        val original = resource(name)
        assertTrue(original.contains(SECRET_AUTHOR), "$name holds the author")

        val (clean, outcome) = cleaned(original)
        export(name, clean)

        assertEquals(expectRemoved, outcome.removed, name)
        assertNoSecrets(clean)
        assertFalse(clean.contains("Lavf"), "the muxer's name in ilst went with it")
        assertEquals(original.size, clean.size)
        val metadata = setOf("udta", "meta", "loci", "ilst", "keys", "titl", "auth", "©xyz", "covr")
        assertEquals(emptyList(), clean.allTypes().filter { it in metadata }, name)
        assertEquals(trackTypes, clean.path("moov", "trak").map { clean.handlerOf(it) }, name)
        assertEquals(original.keptSamples(), clean.keptSamples(), name)
        for (header in clean.path("moov", "mvhd") + clean.path("moov", "trak", "tkhd") +
            clean.path("moov", "trak", "mdia", "mdhd")) {
            assertEquals(0L to 0L, clean.times(header), "$name ${header.type}")
        }
        // Nothing is left to remove.
        assertEquals(Outcome.Unchanged(ScrubFormat.IsoMedia), scrub(clean), name)
    }

    @Test
    fun `an mp4 from ffmpeg with the index first loses title, artist, comment, position and date`() {
        val original = resource("faststart.mp4")
        assertTrue(original.path("moov", "udta", "loci").isNotEmpty() && original.top()[1].type == "moov")
        assertCleanedLikeFfmpegWroteIt(
            "faststart.mp4",
            setOf(Removed.MediaMetadata, Removed.Timestamp),
            listOf("vide", "soun"),
        )
    }

    @Test
    fun `a quicktime movie from ffmpeg loses Apple's keys and its timecode track`() {
        val original = resource("quicktime.mov")
        assertEquals(listOf("vide", "soun", "tmcd"), original.path("moov", "trak").map { original.handlerOf(it) })
        assertTrue(original.contains("com.apple.quicktime.location.ISO6709") && original.contains(SECRET_DEVICE))

        assertCleanedLikeFfmpegWroteIt(
            "quicktime.mov",
            setOf(Removed.MediaMetadata, Removed.MetadataTracks, Removed.Timestamp, Removed.UnusedMediaData),
            listOf("vide", "soun"),
        )
        val clean = cleaned(original).first
        assertFalse(clean.contains("com.apple.quicktime"))
        // The video track's reference to the timecode track went with that track.
        assertEquals(
            listOf("tkhd", "edts", "free", "mdia"),
            clean.children(clean.path("moov", "trak")[0]).map {
                it.type
            },
        )
    }

    @Test
    fun `a fragmented mp4 from ffmpeg keeps sidx, fragments and mfra as they are`() {
        val original = resource("fragmented.mp4")
        assertTrue(original.top().map { it.type }.containsAll(listOf("sidx", "moof", "mfra")))

        assertCleanedLikeFfmpegWroteIt(
            "fragmented.mp4",
            setOf(Removed.MediaMetadata, Removed.Timestamp),
            listOf("vide", "soun"),
        )
        val clean = cleaned(original).first
        val moov = original.path("moov").single()
        assertContentEquals(original.copyOfRange(moov.end, original.size), clean.copyOfRange(moov.end, clean.size))
    }

    @Test
    fun `an m4a from ffmpeg loses title, artist and cover`() {
        val original = resource("audio.m4a")
        assertTrue(original.contains("covr") && original.contains("\u0089PNG"))
        assertCleanedLikeFfmpegWroteIt("audio.m4a", setOf(Removed.MediaMetadata, Removed.Timestamp), listOf("soun"))
        assertFalse(cleaned(original).first.contains("\u0089PNG"), "the cover picture is gone")
    }

    @Test
    fun `a 3gp from ffmpeg loses the 3GPP title, author and location boxes`() {
        assertCleanedLikeFfmpegWroteIt(
            "video.3gp",
            setOf(Removed.MediaMetadata, Removed.Timestamp),
            listOf("vide", "soun"),
        )
    }
}

/** A fragmented movie: empty sample tables in moov, then sidx, one moof with traf and trun, mdat, mfra. */
fun fragmentTrack(id: Int, handler: String) =
    SampleTrack(id, handler, if (handler == "vide") videoEntry() else metadataEntry(), emptyList())

fun fragmentedMovie(
    tracks: List<SampleTrack> = listOf(fragmentTrack(1, "vide")),
    extra: List<ByteArray> = emptyList(),
    moofExtra: List<ByteArray> = emptyList(),
    trafExtra: List<ByteArray> = emptyList(),
    mvex: Boolean = true,
): ByteArray {
    val defaults = tracks.map { fullBox("trex", 0, 0, be32(it.id), be32(1), be32(0), be32(0), be32(0)) }
    val extends = if (mvex) listOf(box("mvex", concat(defaults))) else emptyList()
    // ftyp and moov of a movie without samples.
    val init = movie(tracks, moovExtra = extends + extra, moovFirst = true)
        .let { f -> f.copyOfRange(0, f.path("mdat").single().start) }
    val samples = videoSamples(2)
    fun moof(dataOffset: Int) = box(
        "moof",
        fullBox("mfhd", 0, 0, be32(1)),
        box(
            "traf",
            fullBox("tfhd", 0, 0x020000, be32(1)),
            fullBox("tfdt", 0, 0, be32(0)),
            fullBox("trun", 0, 0x000201, be32(samples.size), be32(dataOffset), concat(samples.map { be32(it.size) })),
            concat(trafExtra),
        ),
        concat(moofExtra),
    )
    val size = moof(0).size
    val moof = moof(size + 8)
    // One reference: the size of moof and mdat, 200 ticks, starts with a key frame.
    val referenced = moof.size + 8 + samples.sumOf { it.size }
    val sidx = fullBox(
        "sidx", 0, 0, be32(1), be32(1000), ByteArray(8), be16(0), be16(1), be32(referenced), be32(200), 0x90, 0, 0, 0,
    )
    val mdat = box("mdat", concat(samples))
    val tfra = fullBox("tfra", 0, 0, be32(1), be32(0), be32(1), be32(0), be32(init.size + sidx.size), 1, 1, 1)
    val mfra = box("mfra", tfra, fullBox("mfro", 0, 0, be32(8 + tfra.size + 16)))
    return bytesOf(init, sidx, moof, mdat, mfra)
}

/** [head], then [length] bytes of a pattern that depends on the position in the file. */
private class Pattern(private val head: ByteArray, length: Long) : InputStream() {
    private val total = head.size + length
    private var position = 0L

    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (position >= total) return -1
        if (len == 0) return 0
        val n: Int
        if (position < head.size) {
            n = minOf(len.toLong(), head.size - position).toInt()
            System.arraycopy(head, position.toInt(), b, off, n)
        } else {
            n = minOf(len.toLong(), total - position).toInt()
            for (i in 0 until n) b[off + i] = ((position + i) * 31 ushr 3).toByte()
        }
        position += n
        return n
    }
}

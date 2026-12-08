// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.net.toUri
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.ui.RecordingTox
import im.toxi.app.ui.TestGraph
import im.toxi.app.ui.awaitUntil
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.ensurePicasso
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.domain.metadata.MetadataScrubber
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowToast

private const val PK = "76518406F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"
private const val AUTHORITY = "im.toxi.test.files"
private const val SECRET = "SECRET-GPS-52.5200N-13.4050E"
private const val CHUNK = 1371
private const val OTHER = "B0B00000F6A9F2217E8DC487CC783C25CC16A15EB36FF32E335A235342C48A39"

/** Serves the files of one directory under their names, the way a document provider does. */
class TestFiles : ContentProvider() {
    override fun onCreate() = true

    private fun file(uri: Uri) = File(root, checkNotNull(uri.lastPathSegment))

    override fun query(uri: Uri, projection: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor {
        val columns = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        return MatrixCursor(columns).apply {
            addRow(
                columns.map {
                    when (it) {
                        OpenableColumns.DISPLAY_NAME -> file(uri).name
                        OpenableColumns.SIZE -> file(uri).length()
                        else -> null
                    }
                },
            )
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        lateinit var root: File
    }
}

/**
 * What goes to the contact when a file is picked in the chat: the view model, the scrubber and the file
 * transfer are the real ones, the pictures are encoded and decoded by the platform's codecs, and the calls
 * that would hand name, size and bytes to toxcore are written down ([RecordingTox]).
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OutgoingFilesTest {
    private lateinit var graph: TestGraph
    private lateinit var vm: ChatViewModel
    private lateinit var shown: ShownChat
    private val tox: RecordingTox get() = graph.tox
    private val work: File get() = MetadataScrubber.workDir(graph.context)

    @BeforeTest
    fun setUp() {
        graph = TestGraph()
        // The chat drops Picasso's cached preview of a file that is sent.
        ensurePicasso(graph.context)
        graph.tox.recording = true
        graph.db.contactDao().save(Contact(PK, name = "Robin"))
        TestFiles.root = File(graph.context.filesDir, "picked").apply { mkdirs() }
        Robolectric.setupContentProvider(TestFiles::class.java, AUTHORITY)
        vm = graph.chatViewModel()
        vm.setActiveChat(PublicKey(PK))
        shown = ShownChat(vm)
    }

    @AfterTest
    fun tearDown() {
        shown.close()
        // The history and the transfers are read by flows that live in the view model's scope.
        graph.close(vm.viewModelScope.coroutineContext.job)
    }

    // --- Files ---

    private fun bytesOf(vararg parts: Any): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in parts) {
            when (part) {
                is ByteArray -> out.write(part)
                is String -> out.write(part.toByteArray(Charsets.ISO_8859_1))
                is Int -> out.write(part)
                else -> error("unsupported part $part")
            }
        }
        return out.toByteArray()
    }

    private fun be16(v: Int) = byteArrayOf((v ushr 8).toByte(), v.toByte())
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun le32(v: Int) = byteArrayOf(v.toByte(), (v ushr 8).toByte(), (v ushr 16).toByte(), (v ushr 24).toByte())

    private fun picture(format: Bitmap.CompressFormat): ByteArray {
        val bitmap = Bitmap.createBitmap(64, 48, Bitmap.Config.ARGB_8888)
        for (y in 0 until 48) {
            for (x in 0 until 64) {
                bitmap.setPixel(x, y, (0xFF shl 24) or ((x * 4) shl 16) or ((y * 5) shl 8) or ((x xor y) * 3 and 0xFF))
            }
        }
        return ByteArrayOutputStream().also { check(bitmap.compress(format, 90, it)) }.toByteArray()
    }

    private fun jpegSegment(marker: Int, payload: ByteArray) = bytesOf(0xFF, marker, be16(payload.size + 2), payload)

    /** Big-endian Exif with the orientation "rotated by 90 degrees" and a text that stands for the position. */
    private fun exif(): ByteArray {
        val text = "$SECRET\u0000"
        return bytesOf(
            "Exif\u0000\u0000", "MM", be16(42), be32(8), be16(2),
            be16(0x0112), be16(3), be32(1), be16(6), be16(0),
            be16(0x010F), be16(2), be32(text.length), be32(8 + 2 + 24 + 4),
            be32(0), text,
        )
    }

    /** The platform's JPEG with Exif and a comment put in after the start marker. */
    private fun jpegWithMetadata(): ByteArray {
        val plain = picture(Bitmap.CompressFormat.JPEG)
        return bytesOf(
            plain.copyOfRange(0, 2),
            jpegSegment(0xE1, exif()),
            jpegSegment(0xFE, SECRET.toByteArray()),
            plain.copyOfRange(2, plain.size),
        )
    }

    private fun pngWithMetadata(): ByteArray {
        val plain = picture(Bitmap.CompressFormat.PNG)
        val data = bytesOf("Comment\u0000", SECRET)
        val crc = CRC32().apply {
            update("tEXt".toByteArray())
            update(data)
        }
        return bytesOf(
            plain.copyOfRange(0, 33),
            be32(data.size),
            "tEXt",
            data,
            be32(crc.value.toInt()),
            plain.copyOfRange(33, plain.size),
        )
    }

    /**
     * The platform's WebP with an EXIF chunk. In the simple format it is put into the extended one; if the
     * encoder wrote the extended format already, the chunk is added and its flag set.
     */
    private fun webpWithMetadata(): ByteArray {
        @Suppress("DEPRECATION")
        val plain = picture(Bitmap.CompressFormat.WEBP)
        val exif = exif().copyOfRange(6, exif().size)
        val exifChunk = bytesOf("EXIF", le32(exif.size), exif, if (exif.size % 2 == 1) byteArrayOf(0) else ByteArray(0))
        val chunks = plain.copyOfRange(12, plain.size)
        val body = if (String(chunks, 0, 4, Charsets.ISO_8859_1) == "VP8X") {
            chunks[8] = (chunks[8].toInt() or 0x08).toByte()
            bytesOf(chunks, exifChunk)
        } else {
            bytesOf("VP8X", le32(10), 0x08, 0, 0, 0, 63, 0, 0, 47, 0, 0, chunks, exifChunk)
        }
        return bytesOf("RIFF", le32(body.size + 4), "WEBP", body)
    }

    /** A small MP4: ftyp, mdat with three frames, moov with one video track, its times and the position in udta. */
    private fun mp4WithMetadata(): ByteArray {
        fun box(type: String, vararg parts: Any): ByteArray {
            val content = bytesOf(*parts)
            return bytesOf(be32(8 + content.size), type, content)
        }
        fun full(type: String, flags: Int, vararg parts: Any) = box(type, 0, 0, 0, flags, *parts)
        val frames = List(3) { i -> bytesOf("FRAME-$i:", ByteArray(40) { (it * i).toByte() }) }
        val ftyp = box("ftyp", "isom", be32(512), "isommp41")
        val mdat = box("mdat", *frames.toTypedArray())
        val offsets = frames.runningFold(ftyp.size + 8) { at, frame -> at + frame.size }.dropLast(1)
        val time = be32(0x7A6B5C4D)
        // Track 1, duration 300, then reserved, layer, group, volume and matrix (52 bytes), then 64 x 48 pixels.
        val trackHeader = bytesOf(be32(1), be32(0), be32(300), ByteArray(52), be32(64 shl 16), be32(48 shl 16))
        val stbl = box(
            "stbl",
            full("stsd", 0, be32(1), box("avc1", ByteArray(78), box("avcC", 1, 0x64, 0, 0x0A))),
            full("stts", 0, be32(1), be32(3), be32(100)),
            full("stsc", 0, be32(1), be32(1), be32(1), be32(1)),
            full("stsz", 0, be32(0), be32(3), *frames.map { be32(it.size) }.toTypedArray()),
            full("stco", 0, be32(3), *offsets.map { be32(it) }.toTypedArray()),
        )
        val moov = box(
            "moov",
            full("mvhd", 0, time, time, be32(1000), be32(300), be32(0x10000), be16(0x100), ByteArray(70), be32(2)),
            box(
                "trak",
                full("tkhd", 3, time, time, trackHeader),
                box(
                    "mdia",
                    full("mdhd", 0, time, time, be32(1000), be32(300), be16(0x55C4), be16(0)),
                    full("hdlr", 0, be32(0), "vide", ByteArray(12), "VideoHandler", 0),
                    box(
                        "minf",
                        full("vmhd", 1, ByteArray(8)),
                        box("dinf", full("dref", 0, be32(1), full("url ", 1))),
                        stbl,
                    ),
                ),
            ),
            box("udta", box("\u00A9xyz", be16(SECRET.length), be16(0x15C7), SECRET)),
        )
        return bytesOf(ftyp, mdat, moov)
    }

    private fun pick(name: String, content: ByteArray): Uri {
        File(TestFiles.root, name).writeBytes(content)
        val uri = Uri.parse("content://$AUTHORITY/$name")
        // As the chat does when a file is picked.
        graph.context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return uri
    }

    private fun contains(bytes: ByteArray, text: String) = String(bytes, Charsets.ISO_8859_1).contains(text)

    /** Plays the contact's client: accepts nothing, just asks for the whole file chunk by chunk. */
    private fun download(fileNumber: Int, contact: String = PK): ByteArray {
        val file = tox.files[fileNumber]
        var position = 0L
        while (position < file.size) {
            val length = minOf(CHUNK.toLong(), file.size - position).toInt()
            graph.fileTransferManager.sendChunk(contact, fileNumber, position, length)
            position += length
        }
        graph.fileTransferManager.sendChunk(contact, fileNumber, position, 0)
        return file.bytes()
    }

    private fun offered(count: Int = 1) {
        awaitUntil("$count offered file(s) or a failure") { tox.files.size >= count || graph.failures.isNotEmpty() }
        assertEquals(emptyList(), graph.failures.toList())
        // The record and the message are written after the offer.
        awaitUntil("the transfer rows") { shown.items().count { it is TransferItem } >= count }
    }

    private fun transfers() = runBlocking { graph.db.fileTransferDao().load(PK).first() }
    private fun rows() = shown.items().filterIsInstance<TransferItem>()
    private fun settle() = runBlocking { graph.scope.coroutineContext.job.children.forEach { it.join() } }

    private fun assertSamePicture(expected: ByteArray, actual: ByteArray) {
        val a = assertNotNull(BitmapFactory.decodeByteArray(expected, 0, expected.size))
        val b = assertNotNull(BitmapFactory.decodeByteArray(actual, 0, actual.size), "the copy decodes")
        assertEquals(64 to 48, b.width to b.height)
        assertTrue(a.sameAs(b), "the same pixels")
    }

    // --- Tests ---

    @Test
    fun `a received picture is forwarded under the name it came with, without its metadata`() {
        graph.db.contactDao().save(Contact(OTHER, name = "Bob", connectionStatus = ConnectionStatus.UDP))
        val original = jpegWithMetadata()
        // Where the app keeps a received file: under a name of its own.
        val stored = File(File(graph.context.filesDir, "ft"), "4711").apply {
            parentFile?.mkdirs()
            writeBytes(original)
        }
        val size = original.size.toLong()
        val transfer =
            FileTransfer(PK, 0, FileKind.Data.ordinal, size, "beach.jpg", false, size, stored.toUri().toString())
        val transferId = graph.db.fileTransferDao().save(transfer).toInt()
        val messageId = graph.db.messageDao().save(
            Message(PK, "beach.jpg", Sender.Received, MessageType.FileTransfer, transferId, 1),
        )

        val forwarding = vm.forward(messageId, ForwardTarget.Friend(OTHER, "Bob", Presence.Available))

        // Until then the offer may be out before the transfer is ready to send.
        awaitUntil("the forward to end") { forwarding.isCompleted }
        assertEquals(emptyList(), graph.failures.toList())
        val offer = tox.files.single()
        assertEquals("beach.jpg", offer.name)
        assertEquals(PublicKey(OTHER), offer.contact)
        val sent = download(0, OTHER)
        assertFalse(contains(sent, SECRET), "the secret is not sent")
        assertSamePicture(original, sent)
        assertContentEquals(original, stored.readBytes(), "the received file is as it was")
        awaitUntil("the toast") { ShadowToast.getTextOfLatestToast() == "Forwarded to Bob" }
    }

    @Test
    fun `a file is not forwarded to a contact who went offline, and the user is told`() {
        graph.db.contactDao().save(Contact(OTHER, name = "Bob"))
        val stored = File(File(graph.context.filesDir, "ft"), "4712").apply {
            parentFile?.mkdirs()
            writeText("notes")
        }
        val transfer = FileTransfer(PK, 0, FileKind.Data.ordinal, 5, "notes.txt", false, 5, stored.toUri().toString())
        val transferId = graph.db.fileTransferDao().save(transfer).toInt()
        val messageId = graph.db.messageDao().save(
            Message(PK, "notes.txt", Sender.Received, MessageType.FileTransfer, transferId, 1),
        )

        // The list still said online.
        vm.forward(messageId, ForwardTarget.Friend(OTHER, "Bob", Presence.Available))

        awaitUntil("the toast") { ShadowToast.getTextOfLatestToast() == "Could not forward to Bob" }
        assertEquals(emptyList(), tox.files.toList())
    }

    @Test
    fun `a picture is sent as a copy without metadata, with the size of the copy`() {
        for ((name, original) in listOf(
            "holiday.jpg" to jpegWithMetadata(),
            "holiday.png" to pngWithMetadata(),
            "holiday.webp" to webpWithMetadata(),
        )) {
            assertTrue(contains(original, SECRET), "$name holds the secret")
            val number = tox.files.size

            vm.createFt(pick(name, original))
            offered(number + 1)

            val offer = tox.files[number]
            assertEquals(name, offer.name)
            assertEquals(PublicKey(PK), offer.contact)
            assertTrue(offer.size < original.size, "$name: ${offer.size} bytes announced for ${original.size}")
            val copy = work.listFiles().orEmpty().single()
            assertEquals(copy.length(), offer.size)
            val record = transfers().single { it.fileNumber == number }
            assertEquals(offer.size, record.fileSize)
            awaitUntil("the note on the row") { rows().single { it.transferId == record.id }.metadataRemoved }

            val sent = download(number)

            assertEquals(offer.size, sent.size.toLong())
            assertFalse(contains(sent, SECRET), "$name: the secret is not sent")
            assertSamePicture(original, sent)
            assertContentEquals(original, File(TestFiles.root, name).readBytes(), "the user's file is as it was")
            assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "the copy is deleted after the transfer")
        }
    }

    @Test
    fun `a video is sent as a copy without metadata, of the same size and with the same frames`() {
        val original = mp4WithMetadata()
        assertTrue(contains(original, SECRET))

        vm.createFt(pick("clip.mp4", original))
        offered()

        val offer = tox.files[0]
        assertEquals("clip.mp4", offer.name)
        assertEquals(original.size.toLong(), offer.size, "in a video nothing moves: the copy has the same size")
        assertEquals(offer.size, work.listFiles().orEmpty().single().length())
        awaitUntil("the note on the row") { rows().single().metadataRemoved }

        val sent = download(0)

        assertFalse(contains(sent, SECRET), "the position is not sent")
        // ftyp and the frames in mdat are the same bytes at the same places.
        val moov = String(original, Charsets.ISO_8859_1).indexOf("moov") - 4
        assertContentEquals(original.copyOfRange(0, moov), sent.copyOfRange(0, moov))
        assertTrue(contains(sent.copyOfRange(moov, sent.size), "free"), "udta became a free box")
        assertContentEquals(original, File(TestFiles.root, "clip.mp4").readBytes(), "the user's file is as it was")
        assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "the copy is deleted after the transfer")
    }

    @Test
    fun `the orientation of a jpeg is all that is left of its Exif`() {
        vm.createFt(pick("holiday.jpg", jpegWithMetadata()))
        offered()

        val sent = download(0)

        val plain = picture(Bitmap.CompressFormat.JPEG)
        val orientation = bytesOf(
            "Exif\u0000\u0000", "MM",
            be16(
                42,
            ),
            be32(8), be16(1), be16(0x0112), be16(3), be32(1), be16(6), be16(0), be32(0),
        )
        assertContentEquals(
            bytesOf(plain.copyOfRange(0, 2), jpegSegment(0xE1, orientation), plain.copyOfRange(2, plain.size)),
            sent,
        )
    }

    @Test
    fun `with the setting off the file is sent as it is`() {
        graph.settings.removeMetadata = false
        val original = jpegWithMetadata()

        vm.createFt(pick("holiday.jpg", original))
        offered()

        assertEquals("holiday.jpg", tox.files[0].name)
        assertEquals(original.size.toLong(), tox.files[0].size)
        assertFalse(work.exists() && work.listFiles().orEmpty().isNotEmpty(), "no copy is made")
        assertContentEquals(original, download(0))
        assertFalse(rows().single().metadataRemoved)
        assertEquals(emptySet(), graph.fileTransferManager.cleanedTransfers.value)
        assertEquals(emptyList(), vm.uncleanable.value)
    }

    @Test
    fun `a picture without metadata is sent as it is and nothing is claimed`() {
        val original = picture(Bitmap.CompressFormat.PNG)

        vm.createFt(pick("plain.png", original))
        offered()

        assertEquals(original.size.toLong(), tox.files[0].size)
        assertContentEquals(original, download(0))
        assertFalse(rows().single().metadataRemoved)
        assertEquals(emptyList(), work.listFiles().orEmpty().toList())
    }

    @Test
    fun `a file that cannot be cleaned is sent only after the user says so`() {
        val pdf = "%PDF-1.7\n/Author ($SECRET)".toByteArray()

        vm.createFt(pick("contract.pdf", pdf))
        awaitUntil("the question") { vm.uncleanable.value.isNotEmpty() }
        settle()

        assertEquals(listOf("contract.pdf"), vm.uncleanable.value.map { it.displayName })
        assertEquals(0, tox.files.size, "nothing is offered before the answer")
        assertEquals(emptyList(), transfers())

        vm.sendUncleaned()
        offered()

        assertEquals(emptyList(), vm.uncleanable.value)
        assertEquals("contract.pdf", tox.files[0].name)
        assertContentEquals(pdf, download(0))
        assertFalse(rows().single().metadataRemoved, "nothing was removed, nothing is claimed")
    }

    @Test
    fun `cancelling the question sends nothing and gives the permission back`() {
        val uri = pick("contract.pdf", "%PDF-1.7".toByteArray())
        val resolver = graph.context.contentResolver
        assertEquals(listOf(uri), resolver.persistedUriPermissions.map { it.uri })
        vm.createFt(uri)
        awaitUntil("the question") { vm.uncleanable.value.isNotEmpty() }

        vm.cancelUncleaned()
        awaitUntil("the permission to be given back") { resolver.persistedUriPermissions.isEmpty() }
        settle()

        assertEquals(emptyList(), vm.uncleanable.value)
        assertEquals(0, tox.files.size)
        assertEquals(emptyList(), transfers())
        assertEquals(emptyList(), graph.failures.toList())
    }

    @Test
    fun `a damaged picture is asked about, not sent half cleaned`() {
        val damaged = jpegWithMetadata().let { it.copyOf(it.size - 40) }

        vm.createFt(pick("holiday.jpg", damaged))
        awaitUntil("the question") { vm.uncleanable.value.isNotEmpty() }
        settle()

        assertEquals(0, tox.files.size)
        assertEquals(emptyList(), work.listFiles().orEmpty().toList())
    }

    @Test
    fun `anonymised names keep the ending and nothing else, with and without cleaning`() {
        graph.settings.anonymiseFileNames = true
        val random = Regex("[a-z2-7]{8}\\.jpg")

        vm.createFt(pick("2026-12-07 Erika at home.JPG", jpegWithMetadata()))
        offered(1)
        graph.settings.removeMetadata = false
        vm.createFt(pick("IMG_20261207_143211.jpg", jpegWithMetadata()))
        offered(2)
        graph.settings.removeMetadata = true
        vm.createFt(pick("Erika's contract.pdf", "%PDF-1.7".toByteArray()))
        awaitUntil("the question") { vm.uncleanable.value.isNotEmpty() }
        vm.sendUncleaned()
        offered(3)

        val names = tox.files.map { it.name }
        assertTrue(random.matches(names[0]) && random.matches(names[1]), "$names")
        assertTrue(Regex("[a-z2-7]{8}\\.pdf").matches(names[2]), "$names")
        assertEquals(3, names.toSet().size)
        // The record and the row show the name the contact sees.
        assertEquals(names.toSet(), transfers().map { it.fileName }.toSet())
        assertEquals(names.toSet(), rows().map { it.fileName }.toSet())
    }

    @Test
    fun `the copy is deleted when the transfer is cancelled, deleted or the app starts again`() {
        vm.createFt(pick("one.jpg", jpegWithMetadata()))
        offered(1)
        assertEquals(1, work.listFiles().orEmpty().size)
        graph.fileTransferManager.reject(transfers().single().id)
        assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "cancelled")
        assertEquals(listOf(0), tox.stopped.toList())

        vm.createFt(pick("two.jpg", jpegWithMetadata()))
        offered(2)
        assertEquals(1, work.listFiles().orEmpty().size)
        runBlocking { graph.fileTransferManager.delete(transfers().single { it.fileNumber == 1 }.id) }
        assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "deleted")

        // What a crash leaves behind is gone when the file transfer is set up, which is at the start of the app.
        File(work, "clean123.tmp").writeText("left behind")
        graph.run {
            im.toxi.domain.feature.FileTransferManager(
                scope,
                context,
                context.contentResolver,
                contactRepository,
                messageRepository,
                fileTransferRepository,
                tox,
            )
        }
        assertEquals(emptyList(), work.listFiles().orEmpty().toList(), "started again")
    }

    // --- Typing ---

    @Test
    fun `typing is told to the contact once per change`() {
        vm.setTyping(true)
        vm.setTyping(true)
        vm.setTyping(false)

        awaitUntil("both notifications") { tox.typing.size == 2 }
        settle()
        assertEquals(listOf(PublicKey(PK) to true, PublicKey(PK) to false), tox.typing.toList())
    }

    @Test
    fun `with typing notifications off nothing is sent`() {
        graph.settings.sendTypingNotifications = false

        vm.setTyping(true)
        vm.setTyping(false)
        vm.setTyping(true)
        // Leaving the chat says "not typing" only if "typing" was said.
        vm.setActiveChat(PublicKey(""))
        settle()

        assertEquals(emptyList(), tox.typing.toList())
        assertEquals(emptyList(), graph.failures.toList())
    }

    @Test
    fun `turning typing notifications off while typing takes the notification back`() {
        vm.setTyping(true)
        awaitUntil("the notification") { tox.typing.size == 1 }

        graph.settings.sendTypingNotifications = false
        vm.setTyping(true)

        awaitUntil("it to be taken back") { tox.typing.size == 2 }
        vm.setTyping(true)
        settle()
        assertEquals(listOf(PublicKey(PK) to true, PublicKey(PK) to false), tox.typing.toList())
    }
}

// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.domain.feature

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.net.toUri
import im.tox.tox4j.core.enums.ToxFileControl
import im.toxi.core.repository.ContactRepository
import im.toxi.core.repository.FileTransferRepository
import im.toxi.core.repository.MessageRepository
import im.toxi.core.vo.FT_NOT_STARTED
import im.toxi.core.vo.FT_REJECTED
import im.toxi.core.vo.FT_STARTED
import im.toxi.core.vo.FileKind
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.Sender
import im.toxi.core.vo.isComplete
import im.toxi.core.vo.isStarted
import im.toxi.domain.metadata.MetadataScrubber
import im.toxi.domain.tox.MAX_AVATAR_SIZE
import im.toxi.domain.tox.Tox
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.util.Date
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.collections.forEach as kForEach
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private const val TAG = "FileTransferManager"

// TODO(robinlinden): This will go away when PublicKey is used everywhere it should be.
private const val FINGERPRINT_LEN = 8
private fun String.fingerprint() = take(FINGERPRINT_LEN)

@Suppress("ArrayInDataClass")
private data class Chunk(val pos: Long, val data: ByteArray)

/** [temp] is the copy without metadata that is sent in place of the user's file; it is deleted with the transfer. */
private data class OutgoingFile(val inputStream: InputStream, val unsentChunks: MutableList<Chunk>, val temp: File?) {
    fun close() {
        inputStream.close()
        temp?.delete()
    }
}

@Singleton
class FileTransferManager @Inject constructor(
    private val scope: CoroutineScope,
    private val context: Context,
    private val resolver: ContentResolver,
    private val contactRepository: ContactRepository,
    private val messageRepository: MessageRepository,
    private val fileTransferRepository: FileTransferRepository,
    private val tox: Tox,
) {
    private val fileTransfers: MutableList<FileTransfer> = mutableListOf()
    private val outgoingFiles = mutableMapOf<Pair<String, Int>, OutgoingFile>()
    private val cleaned = MutableStateFlow<Set<Int>>(emptySet())

    /**
     * The ids of the transfers since the app started that send a copy without metadata. Kept in memory
     * only: after a restart the chat no longer says so, although it stays true.
     */
    val cleanedTransfers: StateFlow<Set<Int>> = cleaned

    init {
        // Copies that a crash or a kill left behind; nothing is being sent yet.
        MetadataScrubber.clearStale(context)
        File(context.filesDir, "ft").mkdir()
        File(context.filesDir, "avatar").mkdir()
        resolver.persistedUriPermissions.toList().kForEach {
            // A document URI can carry the file's name and folder: not logged.
            Log.w(TAG, "Clearing a leftover permission")
            releaseFilePermission(it.uri)
        }
    }

    fun reset() {
        fileTransfers.clear()
        outgoingFiles.values.kForEach { it.close() }
        outgoingFiles.clear()
        scope.launch {
            fileTransferRepository.resetTransientData()
        }
    }

    fun resetForContact(pk: String) {
        Log.i(TAG, "Clearing fts for contact ${pk.fingerprint()}")
        fileTransfers.filter { it.publicKey == pk }.kForEach { ft ->
            setProgress(ft, FT_REJECTED)
            fileTransfers.remove(ft)
            if (ft.outgoing) {
                val uri = ft.destination.toUri()
                outgoingFiles.remove(Pair(pk, ft.fileNumber))?.close()
                releaseFilePermission(uri)
            } else {
                File(ft.destination).delete()
            }
        }
    }

    fun add(ft: FileTransfer): Int {
        Log.i(TAG, "Add ${ft.fileNumber} for ${ft.publicKey.fingerprint()}")
        return when (ft.fileKind) {
            FileKind.Data.ordinal -> {
                val id = fileTransferRepository.add(ft).toInt()
                messageRepository.add(
                    Message(ft.publicKey, ft.fileName, Sender.Received, MessageType.FileTransfer, id, Date().time),
                )
                fileTransfers.add(ft.copy().apply { this.id = id })
                id
            }
            FileKind.Avatar.ordinal -> {
                if (ft.fileSize == 0L) {
                    contactRepository.setAvatarUri(ft.publicKey, "")
                    reject(ft)
                    return -1
                } else if (ft.fileSize > MAX_AVATAR_SIZE) {
                    val from = PublicKey(ft.publicKey).fingerprint()
                    Log.e(TAG, "Got trash avatar with size ${ft.fileSize} from $from")
                    contactRepository.setAvatarUri(ft.publicKey, "")
                    tox.stopFileTransfer(PublicKey(ft.publicKey), ft.fileNumber)
                    return -1
                }

                fileTransfers.add(ft)
                accept(ft)
                -1
            }
            else -> {
                Log.e(TAG, "Got unknown file kind ${ft.fileKind} in file transfer")
                -1
            }
        }
    }

    fun accept(id: Int) {
        fileTransfers.find { it.id == id }?.let {
            accept(it)
        } ?: Log.e(TAG, "Unable to find & accept ft $id")
    }

    fun accept(ft: FileTransfer) {
        Log.i(TAG, "Accept ${ft.fileNumber} for ${ft.publicKey.fingerprint()}")
        val file = when (ft.fileKind) {
            FileKind.Data.ordinal -> {
                val dest = makeDestination(ft)
                val file = File(dest.path!!)
                file.parentFile!!.mkdirs()
                file
            }
            FileKind.Avatar.ordinal -> wipAvatar(ft.fileName)
            else -> {
                // Not the whole transfer: it holds the contact's key, the file's name and where it goes.
                Log.e(TAG, "Got unknown file kind ${ft.fileKind} when accepting a file transfer")
                return
            }
        }

        RandomAccessFile(file, "rwd").use { it.setLength(ft.fileSize) }
        setDestination(ft, Uri.fromFile(file))
        setProgress(ft, FT_STARTED)
        tox.startFileTransfer(PublicKey(ft.publicKey), ft.fileNumber)
    }

    fun reject(id: Int) {
        fileTransfers.find { it.id == id }?.let {
            reject(it)
        } ?: Log.e(TAG, "Unable to find & reject ft $id")
    }

    fun reject(ft: FileTransfer) {
        Log.i(TAG, "Reject ${ft.fileNumber} for ${ft.publicKey.fingerprint()}")
        fileTransfers.remove(ft)
        setProgress(ft, FT_REJECTED)
        tox.stopFileTransfer(PublicKey(ft.publicKey), ft.fileNumber)
        val uri = ft.destination.toUri()
        if (ft.outgoing) {
            outgoingFiles.remove(Pair(ft.publicKey, ft.fileNumber))?.close()
            releaseFilePermission(uri)
        } else {
            File(uri.path!!).delete()
        }
    }

    private fun setDestination(ft: FileTransfer, destination: Uri) {
        fileTransfers[fileTransfers.indexOf(ft)].destination = destination.toString()
        if (ft.fileKind == FileKind.Data.ordinal) {
            fileTransferRepository.setDestination(ft.id, destination.toString())
        }
    }

    private fun setProgress(ft: FileTransfer, progress: Long) {
        val id = fileTransfers.indexOf(ft)
        fileTransfers.elementAtOrNull(id)?.progress = progress
        if (ft.fileKind == FileKind.Data.ordinal) {
            fileTransferRepository.updateProgress(ft.id, progress)
        }
    }

    fun addDataToTransfer(publicKey: String, fileNumber: Int, position: Long, data: ByteArray) {
        val ft = fileTransfers.find { it.publicKey == publicKey && it.fileNumber == fileNumber }
        if (ft == null) {
            if (data.isNotEmpty()) {
                Log.e(TAG, "Got data for ft $fileNumber for ${publicKey.fingerprint()} we don't know about")
            }
            return
        }

        if (ft.fileKind != FileKind.Data.ordinal && ft.fileKind != FileKind.Avatar.ordinal) {
            Log.e(TAG, "Got unknown file kind ${ft.fileKind} when adding data to a file transfer")
            return
        }

        RandomAccessFile(File(ft.destination.toUri().path!!), "rwd").use {
            it.seek(position)
            it.write(data)
        }

        setProgress(ft, ft.progress + data.size)

        if (ft.isComplete()) {
            Log.i(TAG, "Finished ${ft.fileNumber} for ${ft.publicKey.fingerprint()}")
            if (ft.fileKind == FileKind.Avatar.ordinal) {
                wipAvatar(ft.fileName).copyTo(avatar(ft.fileName), overwrite = true)
                wipAvatar(ft.fileName).delete()
                contactRepository.setAvatarUri(ft.publicKey, Uri.fromFile(avatar(ft.fileName)).toString())
            }
            fileTransfers.remove(ft)
        }
    }

    fun transfersFor(publicKey: PublicKey) = fileTransferRepository.get(publicKey.string())

    /**
     * Offers [file] to the contact.
     *
     * @param announcedName the name the contact is told instead of the file's own
     * @param cleanedCopy a copy of the file without metadata, in the app's cache. Its bytes and its size
     * are sent instead of the file's, and it is deleted when the transfer ends, however it ends. [file]
     * stays what the chat shows and what the read permission is held for.
     */
    fun create(pk: PublicKey, file: Uri, announcedName: String? = null, cleanedCopy: File? = null) {
        var taken = false
        var inputStream: InputStream? = null
        try {
            val (ownName, ownSize) = context.contentResolver.query(file, null, null, null, null, null)?.use { cursor ->
                cursor.moveToFirst()
                val fileSize = cursor.getLong(cursor.getColumnIndexOrThrow(OpenableColumns.SIZE))
                val name = cursor.getString(cursor.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                Pair(name, fileSize)
            } ?: return
            val name = announcedName ?: ownName
            val size = cleanedCopy?.length() ?: ownSize

            // Opened before the file is offered: a file that cannot be read is not offered at all.
            inputStream = cleanedCopy?.inputStream() ?: resolver.openInputStream(file)
            if (inputStream == null) {
                Log.e(TAG, "The picked file cannot be read; nothing is offered")
                return
            }

            val ft = FileTransfer(
                pk.string(),
                tox.sendFile(pk, FileKind.Data, size, name),
                FileKind.Data.ordinal,
                size,
                name,
                true,
                FT_NOT_STARTED,
                file.toString(),
            )
            // The contact's client may ask for the first chunk as soon as it has the offer, on Tox's thread:
            // the transfer has to be known before anything else is done, or that request finds nothing and the
            // transfer stalls. Its id follows once the row is written.
            fileTransfers.add(ft)
            outgoingFiles[Pair(ft.publicKey, ft.fileNumber)] = OutgoingFile(inputStream, mutableListOf(), cleanedCopy)
            taken = true

            val id = fileTransferRepository.add(ft).toInt()
            ft.id = id
            messageRepository.add(
                Message(ft.publicKey, ft.fileName, Sender.Sent, MessageType.FileTransfer, id, Date().time),
            )
            if (cleanedCopy != null) cleaned.update { it + id }
        } finally {
            if (!taken) {
                inputStream?.close()
                cleanedCopy?.delete()
            }
        }
    }

    /** Gives back the read permission for a file that was picked and is not sent after all. */
    fun discard(file: Uri) = releaseFilePermission(file)

    // TODO(robinlinden): Handle seek-backs: https://github.com/TokTok/c-toxcore/blob/eeaa039222e7a123c2585c8486ee965017767209/toxcore/tox.h#L2405-L2406
    // TODO(robinlinden): An error when sending the last chunk in a transfer will stall it.
    fun sendChunk(pk: String, fileNo: Int, pos: Long, length: Int) {
        val ft = fileTransfers.find { it.publicKey == pk && it.fileNumber == fileNo }
        if (ft == null) {
            Log.e(TAG, "Received request for chunk of unknown ft ${pk.fingerprint()} $fileNo")
            tox.stopFileTransfer(PublicKey(pk), fileNo)
            return
        }

        if (length == 0) {
            Log.i(TAG, "Finished outgoing ft ${pk.fingerprint()} $fileNo ${ft.isComplete()}")
            fileTransfers.remove(ft)
            outgoingFiles.remove(Pair(pk, fileNo))?.close()
            releaseFilePermission(ft.destination.toUri())
            return
        }

        val file = outgoingFiles[Pair(pk, fileNo)] ?: return

        while (file.unsentChunks.isNotEmpty()) {
            val chunk = file.unsentChunks.first()
            Log.i(TAG, "Resending chunk @ ${chunk.pos} to ${pk.fingerprint()} ($fileNo)}")
            if (tox.sendFileChunk(PublicKey(pk), fileNo, chunk.pos, chunk.data).isFailure) {
                return
            }
            setProgress(ft, ft.progress + chunk.data.size)
            file.unsentChunks.removeAt(0)
        }

        val bytes = ByteArray(length)
        file.inputStream.read(bytes, 0, length)
        if (tox.sendFileChunk(PublicKey(pk), fileNo, pos, bytes).isFailure) {
            file.unsentChunks.add(Chunk(pos, bytes))
            return
        }

        setProgress(ft, ft.progress + length)
    }

    fun setStatus(pk: String, fileNo: Int, fileStatus: ToxFileControl) {
        Log.e(TAG, "Setting ${pk.fingerprint()} $fileNo to status $fileStatus")
        val ft = fileTransfers.find { it.publicKey == pk && it.fileNumber == fileNo }
        if (ft == null) {
            Log.e(TAG, "Attempted to set status for unknown ft ${pk.fingerprint()} $fileNo")
            return
        }

        if (fileStatus == ToxFileControl.RESUME && ft.progress == FT_NOT_STARTED) {
            ft.progress = FT_STARTED
        } else if (fileStatus == ToxFileControl.CANCEL) {
            Log.i(TAG, "Friend canceled ft ${pk.fingerprint()} $fileNo")
            reject(ft)
        }
    }

    suspend fun deleteAll(publicKey: PublicKey) {
        fileTransferRepository.get(publicKey.string()).take(1).collect { fts ->
            fts.kForEach { delete(it.id) }
        }
    }

    suspend fun delete(id: Int) {
        fileTransfers.find { it.id == id }?.let {
            if (it.isStarted() && !it.isComplete()) {
                reject(it)
            }
            fileTransfers.remove(it)
            // An offer that was not accepted yet holds its file open, and maybe a copy of it.
            if (it.outgoing) outgoingFiles.remove(Pair(it.publicKey, it.fileNumber))?.close()
        }
        val transfer = fileTransferRepository.get(id).firstOrNull() ?: return
        if (!transfer.outgoing && transfer.destination.startsWith("file://")) {
            File(transfer.destination.toUri().path!!).delete()
        }
        fileTransferRepository.delete(id)
    }

    /** The transfer, or null once it was deleted. */
    fun get(id: Int): Flow<FileTransfer?> = fileTransferRepository.get(id)

    private fun releaseFilePermission(uri: Uri) {
        if (fileTransfers.firstOrNull { it.destination == uri.toString() } != null) {
            return
        }

        Log.i(TAG, "Releasing a read permission")
        try {
            resolver.releasePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (e: SecurityException) {
            // Nothing was held for it: a file the app owns, or a permission that could not be taken.
            Log.w(TAG, "No permission to release (${e.javaClass.simpleName})")
        }
    }

    private fun makeDestination(ft: FileTransfer) =
        Uri.fromFile(File(File(File(context.filesDir, "ft"), ft.publicKey.fingerprint()), Random.nextLong().toString()))

    private fun wipAvatar(name: String): File = File(File(context.filesDir, "avatar"), "$name.wip")
    private fun avatar(name: String): File = File(File(context.filesDir, "avatar"), name)
}

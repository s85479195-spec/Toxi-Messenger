// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import android.widget.Toast
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.net.toUri
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import com.squareup.picasso.Picasso
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.ui.NotificationHelper
import im.toxi.app.wake.FriendWaker
import im.toxi.app.wake.WakeDecision
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.CallState
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.ExportManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.metadata.FileNames
import im.toxi.domain.metadata.MetadataScrubber
import im.toxi.domain.metadata.ScrubResult
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ChatViewModel"
private const val STOP_TIMEOUT_MS = 5_000L
private const val BYTES_PER_PIXEL = 4

// The share of the app's memory that decoded previews may take.
private const val PREVIEW_CACHE_FRACTION = 8

/**
 * A picked file that Toxi cannot take the metadata out of. It is sent only after the user said so.
 * [announcedName] is the random name to send it under, if file names are anonymised.
 */
data class UncleanFile(val contact: PublicKey, val file: Uri, val displayName: String, val announcedName: String?)

private fun Contact?.isOnline() = this != null && connectionStatus != ConnectionStatus.None

enum class CallAvailability {
    Unavailable,
    Available,
    Active,

    /**
     * The contact is offline but gave a push URL the user agreed to: the call button wakes the contact's
     * device instead. toxcore cannot call a friend who is offline.
     */
    Wake,
}

class ChatViewModel @Inject constructor(
    private val callManager: CallManager,
    private val chatManager: ChatManager,
    private val exportManager: ExportManager,
    private val contactManager: ContactManager,
    private val fileTransferManager: FileTransferManager,
    private val notificationHelper: NotificationHelper,
    private val resolver: ContentResolver,
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: Settings,
    private val metadataScrubber: MetadataScrubber,
    private val friendWaker: FriendWaker,
) : ViewModel() {
    private var publicKey = PublicKey("")
    private var sentTyping = false

    /** The text being written. It lives here so that it outlasts the view (rotation, a visit to the call screen). */
    val input = TextFieldState()

    // These read the public key when first used, which is after setActiveChat.

    /** Null once the contact is deleted. */
    val contact: LiveData<Contact?> by lazy { contactManager.get(publicKey).asLiveData() }

    /**
     * The rows of the conversation, `null` until the first load. As before, the whole conversation is read
     * from the database at once and again after every change; the rows are put together off the main thread,
     * and only for the latest state when changes come faster than that (file transfer progress).
     */
    val items: StateFlow<List<ChatItem>?> by lazy {
        combine(
            chatManager.messagesFor(publicKey).distinctUntilChanged(),
            fileTransferManager.transfersFor(publicKey),
            fileTransferManager.cleanedTransfers,
            chatManager.awaitingReceipt(publicKey),
            contactManager.get(publicKey).map { it.isOnline() }.distinctUntilChanged(),
        ) { messages, transfers, cleaned, awaiting, online ->
            { buildChatItems(messages, transfers, cleaned = cleaned, awaiting = awaiting, contactOnline = online) }
        }
            .conflate()
            .map { build -> build() }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)
    }

    fun callingNeedsConfirmation(): Boolean = settings.confirmCalling
    val ongoingCall = callManager.inCall.asLiveData()

    val callState: LiveData<CallAvailability> by lazy {
        val pk = publicKey
        contactManager.get(pk)
            .map { (it != null && it.connectionStatus != ConnectionStatus.None) to (it?.pushUrlApproved != null) }
            .distinctUntilChanged()
            .combine(callManager.inCall) { (contactOnline, canWake), callState ->
                if (!contactOnline) {
                    return@combine if (canWake && callState == CallState.NotInCall) {
                        CallAvailability.Wake
                    } else {
                        CallAvailability.Unavailable
                    }
                }
                when (callState) {
                    CallState.NotInCall -> CallAvailability.Available
                    is CallState.InCall -> {
                        if (callState.publicKey == pk) {
                            CallAvailability.Active
                        } else {
                            CallAvailability.Unavailable
                        }
                    }
                }
            }.asLiveData()
    }

    /** Sends, or queues while the contact is offline; then wakes the contact if it gave a push URL for that. */
    fun send(message: String, type: MessageType) {
        chatManager.sendMessage(publicKey, message, type)
        friendWaker.wakeIfOffline(publicKey)
    }

    /** The call button while [callState] is [CallAvailability.Wake]: the decision, not the outcome. */
    suspend fun wakeForCall(): WakeDecision = friendWaker.wake(publicKey)

    fun clearHistory() = scope.launch {
        chatManager.clearHistory(publicKey)
        fileTransferManager.deleteAll(publicKey)
    }

    fun setActiveChat(pk: PublicKey) {
        if (pk.string().isEmpty()) {
            Log.i(TAG, "Clearing active chat")
            setTyping(false)
        } else {
            Log.i(TAG, "Setting active chat ${pk.fingerprint()}")
        }

        publicKey = pk
        notificationHelper.dismissNotifications(publicKey)
        chatManager.activeChat = publicKey.string()
    }

    /**
     * Tells the contact whether text is being written, unless the user turned that off: then nothing is
     * sent, except "not typing" once if "typing" went out before the setting changed.
     */
    fun setTyping(typing: Boolean) {
        if (publicKey.string().isEmpty()) return
        val send = typing && settings.sendTypingNotifications
        if (sentTyping != send) {
            chatManager.setTyping(publicKey, send)
            sentTyping = send
        }
    }

    fun acceptFt(id: Int) = scope.launch {
        fileTransferManager.accept(id)
    }

    fun rejectFt(id: Int) = scope.launch {
        fileTransferManager.reject(id)
    }

    private val uncleanFiles = MutableStateFlow<List<UncleanFile>>(emptyList())

    /** Picked files that would be sent with their metadata; see [sendUncleaned] and [cancelUncleaned]. */
    val uncleanable: StateFlow<List<UncleanFile>> = uncleanFiles

    private val filesInPreparation = MutableStateFlow(0)

    /** How many picked files are being copied without their metadata right now. */
    val preparing: StateFlow<Int> = filesInPreparation

    /**
     * Offers [file] to the contact of this chat.
     *
     * With "remove metadata" on, a copy without metadata is sent where Toxi can make one. A file it
     * cannot clean is not sent: it is put into [uncleanable] for the user to decide. With "anonymise file
     * names" on, the contact is told a random name. With both off, the file is sent as it is.
     */
    fun createFt(file: Uri): Job {
        val contact = publicKey
        friendWaker.wakeIfOffline(contact)
        return scope.launch {
            // Make sure there's no stale cached image, here or in Picasso.
            // This happens if the user sends 2 different files with the same path (e.g. by overwriting one with the other.)
            val location = file.toString()
            previews.snapshot().keys.filter { it.first == location }.forEach { previews.remove(it) }
            Picasso.get().invalidate(file)

            val clean = settings.removeMetadata
            val anonymise = settings.anonymiseFileNames
            val displayName = if (clean || anonymise) displayNameOf(file) else null
            if (displayName == null) {
                fileTransferManager.create(contact, file)
                return@launch
            }
            if (!clean) {
                fileTransferManager.create(contact, file, announcedName = FileNames.anonymous(displayName))
                return@launch
            }

            filesInPreparation.update { it + 1 }
            val result = try {
                metadataScrubber.scrub(file, displayName, anonymise)
            } finally {
                filesInPreparation.update { it - 1 }
            }
            val announcedName = result.name.takeIf { anonymise }
            when (result) {
                is ScrubResult.Cleaned -> fileTransferManager.create(contact, file, announcedName, result.file)
                is ScrubResult.Unchanged -> fileTransferManager.create(contact, file, announcedName)
                is ScrubResult.CannotClean -> {
                    Log.i(TAG, "Cannot remove metadata (${result.reason}), asking")
                    uncleanFiles.update { it + UncleanFile(contact, file, displayName, announcedName) }
                }
            }
        }
    }

    /** The user's answer "send anyway": the files in [uncleanable] are sent as they are. */
    fun sendUncleaned() {
        val files = uncleanFiles.getAndUpdate { emptyList() }
        scope.launch {
            files.forEach { fileTransferManager.create(it.contact, it.file, it.announcedName) }
        }
    }

    /** The user's answer "cancel": the files in [uncleanable] are not sent. */
    fun cancelUncleaned() {
        val files = uncleanFiles.getAndUpdate { emptyList() }
        scope.launch {
            files.forEach { fileTransferManager.discard(it.file) }
        }
    }

    override fun onCleared() {
        // Nobody is left to answer.
        cancelUncleaned()
    }

    private fun displayNameOf(file: Uri): String? = try {
        resolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) cursor.getString(column) else null
        }
    } catch (e: Exception) {
        Log.w(TAG, "No name for the picked file: $e")
        null
    }

    // Decoded previews by location and width, for as long as the chat is open. Picasso's own memory cache
    // is not filled by the synchronous load used below, so without this every row that scrolls back in
    // would read and decode its file again.
    private val previews = object : LruCache<Pair<String, Int>, ImageBitmap>(
        (Runtime.getRuntime().maxMemory() / PREVIEW_CACHE_FRACTION).coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
    ) {
        override fun sizeOf(key: Pair<String, Int>, value: ImageBitmap) = value.width * value.height * BYTES_PER_PIXEL
    }

    /** The preview of an image transfer if it has been decoded at this width already; never blocks. */
    fun cachedPreview(location: String, widthPx: Int): ImageBitmap? = previews[location to widthPx]

    /** The picture of an image transfer, scaled down to the width it is shown at; null if it cannot be read. */
    suspend fun preview(location: String, widthPx: Int): ImageBitmap? {
        val key = location to widthPx
        previews[key]?.let { return it }
        val decoded = withContext(Dispatchers.IO) {
            try {
                Picasso.get().load(location).resize(widthPx, 0).onlyScaleDown().get()?.asImageBitmap()
            } catch (e: Exception) {
                Log.w(TAG, "No preview: $e")
                null
            }
        }
        if (decoded != null) previews.put(key, decoded)
        return decoded
    }

    /** Deletes the message with this id and, if it stands for a file transfer, the transfer with its file. */
    fun delete(messageId: Long) {
        val item = items.value?.find { it.key == messageId } ?: return
        scope.launch {
            // Without its record there is no transfer to stop and no file to delete, and asking for the
            // record fails: only the message is left to remove.
            if (item is TransferItem && item.state != TransferState.Missing) {
                fileTransferManager.delete(item.transferId)
            }
            chatManager.deleteMessage(messageId)
        }
    }

    /** The record of a transfer as it is now, or null if it is gone. */
    suspend fun fileTransfer(id: Int): FileTransfer? = fileTransferManager.get(id).firstOrNull()

    fun exportFt(id: Int, dest: Uri) = scope.launch {
        fileTransferManager.get(id).take(1).collect { ft ->
            launch(Dispatchers.IO) {
                try {
                    // A transfer that was deleted meanwhile fails like a file that cannot be read.
                    val source = ft?.destination?.toUri()?.path ?: throw FileNotFoundException("transfer $id")
                    FileInputStream(File(source)).use { ins ->
                        resolver.openOutputStream(dest).use { os ->
                            ins.copyTo(os!!)
                        }
                    }
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, R.string.export_file_success, Toast.LENGTH_LONG).show()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, e.toString())
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, R.string.export_file_failure, Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    fun backupHistory(publicKey: String, locationSave: Uri) = scope.launch {
        val backupContent = exportManager.generateExportMessagesJString(publicKey)
        launch(Dispatchers.IO) {
            try {
                resolver.openOutputStream(locationSave).use { os ->
                    backupContent.byteInputStream().copyTo(os!!)
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        R.string.export_history_success,
                        Toast.LENGTH_LONG,
                    ).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, e.toString())
                withContext(Dispatchers.Main) {
                    Toast.makeText(
                        context,
                        context.getString(R.string.export_history_failure, e.message),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private var draftRestored = false

    /**
     * Puts the draft stored with [contact] into the empty field. Only the first call does anything: after
     * that the text lives in [input], and what leaving the chat stores must not come back into a field
     * the user has emptied since. The stored draft is cleared either way.
     */
    fun restoreDraft(contact: Contact) {
        if (draftRestored) return
        draftRestored = true
        if (contact.draftMessage.isEmpty()) return
        if (input.text.isEmpty()) input.setTextAndPlaceCursorAtEnd(contact.draftMessage)
        clearDraft()
    }

    fun setDraft(draft: String) = contactManager.setDraft(publicKey, draft)
    fun clearDraft() = setDraft("")

    fun onEndCall() {
        callManager.endCall(publicKey)
        notificationHelper.dismissCallNotification(publicKey)
    }
}

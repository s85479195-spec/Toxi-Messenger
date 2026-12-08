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
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.squareup.picasso.Picasso
import im.toxi.app.R
import im.toxi.app.settings.Settings
import im.toxi.app.ui.NotificationHelper
import im.toxi.app.ui.group.displayNameOf
import im.toxi.app.wake.FriendWaker
import im.toxi.app.wake.WakeDecision
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FileTransfer
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.isComplete
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.CallState
import im.toxi.domain.feature.ChatManager
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.feature.ExportManager
import im.toxi.domain.feature.FileTransferManager
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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

// A search starts when the typing has paused this long, and reads this many messages at a time.
private const val SEARCH_PAUSE_MS = 250L
private const val SEARCH_PART = 2_000
private const val BYTES_PER_PIXEL = 4

// The share of the app's memory that decoded previews may take.
private const val PREVIEW_CACHE_FRACTION = 8

/**
 * A picked file that Toxi cannot take the metadata out of. It is sent only after the user said so.
 * [announcedName] is the random name to send it under, if file names are anonymised.
 */
data class UncleanFile(val contact: PublicKey, val file: Uri, val displayName: String, val announcedName: String?)

/**
 * How the history is read: pages of 50 messages, a screen or two of them at a time, at most 400 in memory.
 * The messages not loaded hold their place, so the scroll bar and a jump across the history are honest;
 * a jump further than 200 messages starts loading where it lands instead of everything on the way.
 */
private val HISTORY_PAGING = PagingConfig(
    pageSize = 50,
    prefetchDistance = 50,
    enablePlaceholders = true,
    initialLoadSize = 100,
    maxSize = 400,
    jumpThreshold = 200,
)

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
    private val groupManager: GroupManager,
) : ViewModel() {
    private var publicKey = PublicKey("")
    private var sentTyping = false

    /** The text being written. It lives here so that it outlasts the view (rotation, a visit to the call screen). */
    val input = TextFieldState()

    // These read the public key when first used, which is after setActiveChat.

    /** Null once the contact is deleted. */
    val contact: LiveData<Contact?> by lazy { contactManager.get(publicKey).asLiveData() }

    /**
     * The conversation newest first, read a page at a time around what the list shows: a history of tens of
     * thousands of messages opens as fast as a short one. The pages are kept here, so a list that comes back
     * (rotation, the way back from a profile) finds them and its place in them.
     */
    val history: Flow<PagingData<Message>> by lazy {
        val pk = publicKey
        Pager(HISTORY_PAGING) { chatManager.messagePages(pk) }.flow.cachedIn(viewModelScope)
    }

    /** The file transfers of the conversation by id; null until they are loaded. */
    val transfers: StateFlow<Map<Int, FileTransfer>?> by lazy {
        fileTransferManager.transfersFor(publicKey)
            .map { list -> list.associateBy { it.id } }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)
    }

    /** The transfers that send a copy without metadata. */
    val cleanedTransfers: StateFlow<Set<Int>> get() = fileTransferManager.cleanedTransfers

    /** Own messages toxcore took that the contact's client has not confirmed yet. */
    val awaitingReceipt: StateFlow<Set<Long>> by lazy {
        chatManager.awaitingReceipt(publicKey)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptySet())
    }

    fun callingNeedsConfirmation(): Boolean = settings.confirmCalling

    private val searchState = MutableStateFlow<ChatSearch?>(null)

    /** The search in this chat; null while there is none. See [search]. */
    val search: StateFlow<ChatSearch?> = searchState
    private var searching: Job? = null

    /**
     * Looks for [query] in the texts of this chat on this device, ignoring case and accents, and goes to the
     * newest message that has it. Each call replaces the one before; the search starts once the typing has
     * paused. A blank query finds nothing; null ends the search.
     */
    fun search(query: String?) {
        searching?.cancel()
        if (query == null || query.isBlank()) {
            searchState.value = query?.let { ChatSearch(it, hits = emptyList()) }
            return
        }
        searchState.value = ChatSearch(query)
        val pk = publicKey
        searching = viewModelScope.launch {
            delay(SEARCH_PAUSE_MS)
            val found = withContext(Dispatchers.Default) {
                val hits = findMessages(pk, foldText(query.trim()))
                ChatSearch(query, hits, position = hits.firstOrNull()?.let { chatManager.positionOf(pk, it) })
            }
            searchState.value = found
        }
    }

    /** Goes [step] hits on: 1 to the next older one, -1 to the next newer one. */
    fun moveSearch(step: Int) {
        val shown = searchState.value ?: return
        val hits = shown.hits ?: return
        val next = shown.current + step
        if (next !in hits.indices) return
        searchState.value = shown.copy(current = next, position = null)
        val pk = publicKey
        searching = viewModelScope.launch {
            val position = withContext(Dispatchers.Default) { chatManager.positionOf(pk, hits[next]) }
            searchState.update { if (it?.hits === hits && it.current == next) it.copy(position = position) else it }
        }
    }

    /** The ids of the text messages of the chat with [pk] whose folded text contains [needle], newest first. */
    private suspend fun findMessages(pk: PublicKey, needle: String): List<Long> {
        val hits = mutableListOf<Long>()
        var before = Long.MAX_VALUE
        while (true) {
            currentCoroutineContext().ensureActive()
            val part = chatManager.messageTexts(pk, before, SEARCH_PART)
            for (text in part) if (foldText(text.message).contains(needle)) hits += text.id
            if (part.size < SEARCH_PART) return hits
            before = part.last().id
        }
    }

    /** The other chats a message can be forwarded to; see [forward]. */
    val forwardTargets: StateFlow<List<ForwardTarget>> by lazy {
        val current = publicKey.string()
        combine(contactManager.getAll(), groupManager.getAll()) { contacts, groups ->
            forwardTargets(
                contacts,
                groups,
                current,
                contactName = { it.name.ifEmpty { context.getString(R.string.contact_default_name) } },
                groupName = { group -> displayNameOf(group) { context.getString(R.string.group_unnamed, it) } },
            )
        }
            .flowOn(Dispatchers.Default)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())
    }

    /**
     * Sends the message with [messageId] to [target] as a new message of the user's, and says in a toast
     * whether it went. A text goes like one written there: to a contact who is offline it waits on this
     * device. A received file the app keeps is offered as a picked one would be, metadata settings and all.
     */
    fun forward(messageId: Long, target: ForwardTarget): Job = scope.launch {
        val message = chatManager.message(messageId)
        val sent = when {
            message == null -> false
            message.type == MessageType.FileTransfer -> forwardFile(message, target)
            target is ForwardTarget.Friend -> {
                val contact = PublicKey(target.key)
                chatManager.sendMessage(contact, message.message, message.type)
                friendWaker.wakeIfOffline(contact)
                true
            }
            target is ForwardTarget.Group ->
                groupManager.sendMessage(ChatId(target.key), message.message, message.type) is GroupResult.Done
            else -> false
        }
        val text = context.getString(if (sent) R.string.chat_forwarded else R.string.chat_forward_failed, target.name)
        withContext(Dispatchers.Main) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show() }
    }

    private suspend fun forwardFile(message: Message, target: ForwardTarget): Boolean {
        if (target !is ForwardTarget.Friend) return false
        val contact = PublicKey(target.key)
        // Asked again: the list may be older than the contact's connection.
        if (contactManager.get(contact).firstOrNull()?.connectionStatus in listOf(null, ConnectionStatus.None)) {
            return false
        }
        val ft = fileTransferManager.get(message.correlationId).firstOrNull() ?: return false
        if (ft.outgoing || !ft.isComplete() || !ft.destination.startsWith("file://")) return false
        val file = File(ft.destination.toUri().path ?: return false)
        if (!file.isFile) return false
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        // The stored file has a name of the app's; the contact is told the name it came with.
        offer(contact, uri, ft.fileName, announceName = true)
        return true
    }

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

            val displayName = if (settings.removeMetadata || settings.anonymiseFileNames) displayNameOf(file) else null
            offer(contact, file, displayName, announceName = false)
        }
    }

    /**
     * Offers [file] to [contact] as the settings say; see [createFt]. [displayName] is the file's name, null
     * if it is not needed. With [announceName] the contact is told that name, or a random one, never the name
     * the file has where it is read from.
     */
    private suspend fun offer(contact: PublicKey, file: Uri, displayName: String?, announceName: Boolean) {
        val clean = settings.removeMetadata
        val anonymise = settings.anonymiseFileNames
        if (displayName == null) {
            fileTransferManager.create(contact, file)
            return
        }
        if (!clean) {
            val name = if (anonymise) FileNames.anonymous(displayName) else displayName.takeIf { announceName }
            fileTransferManager.create(contact, file, announcedName = name)
            return
        }

        filesInPreparation.update { it + 1 }
        val result = try {
            metadataScrubber.scrub(file, displayName, anonymise)
        } finally {
            filesInPreparation.update { it - 1 }
        }
        val announcedName = result.name.takeIf { anonymise || announceName }
        when (result) {
            is ScrubResult.Cleaned -> fileTransferManager.create(contact, file, announcedName, result.file)
            is ScrubResult.Unchanged -> fileTransferManager.create(contact, file, announcedName)
            is ScrubResult.CannotClean -> {
                Log.i(TAG, "Cannot remove metadata (${result.reason}), asking")
                uncleanFiles.update { it + UncleanFile(contact, file, displayName, announcedName) }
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
        Log.w(TAG, "No name for the picked file (${e.javaClass.simpleName})")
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
                Log.w(TAG, "No preview (${e.javaClass.simpleName})")
                null
            }
        }
        if (decoded != null) previews.put(key, decoded)
        return decoded
    }

    /** Deletes the message with this id and, if it stands for a file transfer, the transfer with its file. */
    fun delete(messageId: Long) = scope.launch {
        val message = chatManager.message(messageId) ?: return@launch
        // Without its record there is no transfer to stop and no file to delete, and asking for the
        // record fails: only the message is left to remove.
        if (message.type == MessageType.FileTransfer &&
            fileTransferManager.get(message.correlationId).firstOrNull() != null
        ) {
            fileTransferManager.delete(message.correlationId)
        }
        chatManager.deleteMessage(messageId)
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

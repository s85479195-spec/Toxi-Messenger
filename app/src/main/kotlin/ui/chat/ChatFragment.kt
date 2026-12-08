// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.chat

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import androidx.core.os.bundleOf
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.paging.compose.collectAsLazyPagingItems
import im.toxi.app.BuildConfig
import im.toxi.app.R
import im.toxi.app.requireStringArg
import im.toxi.app.ui.design.Presence
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.vmFactory
import im.toxi.app.wake.WakeDecision
import im.toxi.app.wake.WakeSkipped
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.Contact
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import im.toxi.core.vo.isComplete
import im.toxi.domain.feature.CallState
import java.io.File
import java.net.URLConnection
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ChatFragment"
const val CONTACT_PUBLIC_KEY = "publicKey"
const val FOCUS_ON_MESSAGE_BOX = "focusOnMessageBox"

class OpenMultiplePersistableDocuments : ActivityResultContracts.OpenMultipleDocuments() {
    override fun createIntent(context: Context, input: Array<String>): Intent = super.createIntent(context, input)
        .addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
}

/** How the contact can be reached, in the terms of the design system. */
internal fun presenceOf(contact: Contact): Presence = when {
    contact.connectionStatus == ConnectionStatus.None -> Presence.Offline
    contact.status == UserStatus.Away -> Presence.Away
    contact.status == UserStatus.Busy -> Presence.Busy
    else -> Presence.Available
}

class ChatFragment : Fragment() {
    private val viewModel: ChatViewModel by viewModels { vmFactory }

    private lateinit var contactPubKey: String
    private var selectedFt: Int = Int.MIN_VALUE

    private val exportBackupLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { dest ->
            if (dest == null) return@registerForActivityResult
            viewModel.backupHistory(contactPubKey, dest)
        }

    private val exportFtLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { dest ->
        if (dest == null) return@registerForActivityResult
        viewModel.exportFt(selectedFt, dest)
    }

    private val attachFilesLauncher =
        registerForActivityResult(OpenMultiplePersistableDocuments()) { files ->
            viewModel.setActiveChat(PublicKey(contactPubKey))
            for (file in files) {
                activity?.contentResolver?.takePersistableUriPermission(file, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                viewModel.createFt(file)
            }
        }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        // Before anything reads the view model: its flows are made for the active chat.
        contactPubKey = requireStringArg(CONTACT_PUBLIC_KEY)
        viewModel.setActiveChat(PublicKey(contactPubKey))
        val focusInput = arguments?.getBoolean(FOCUS_ON_MESSAGE_BOX) == true
        val actions = chatActions()

        return composeScreen {
            // Null until loaded, and again if the contact is deleted (onViewCreated leaves the chat then).
            val contact: Contact? by viewModel.contact.observeAsState()
            val history = viewModel.history.collectAsLazyPagingItems()
            val transfers by viewModel.transfers.collectAsStateWithLifecycle()
            val cleaned by viewModel.cleanedTransfers.collectAsStateWithLifecycle()
            val awaiting by viewModel.awaitingReceipt.collectAsStateWithLifecycle()
            val forwardTargets by viewModel.forwardTargets.collectAsStateWithLifecycle()
            val search by viewModel.search.collectAsStateWithLifecycle()
            val call by viewModel.callState.observeAsState(CallAvailability.Unavailable)
            val ongoing by viewModel.ongoingCall.observeAsState()
            val preparing by viewModel.preparing.collectAsStateWithLifecycle()
            val uncleanable by viewModel.uncleanable.collectAsStateWithLifecycle()
            val callWithContact = (ongoing as? CallState.InCall)?.takeIf { it.publicKey.string() == contactPubKey }

            // The friend sees "typing" while there is text in the field.
            LaunchedEffect(Unit) {
                snapshotFlow { viewModel.input.text.isNotEmpty() }.collect { viewModel.setTyping(it) }
            }

            ChatScreen(
                state = ChatState(
                    name = contact?.name.orEmpty().ifEmpty { getString(R.string.contact_default_name) },
                    publicKey = contactPubKey,
                    presence = contact?.let(::presenceOf) ?: Presence.Offline,
                    typing = contact?.typing == true,
                    avatar = avatarOf(contact?.avatarUri.orEmpty()),
                    transfers = transfers,
                    cleaned = cleaned,
                    awaitingReceipt = awaiting,
                    call = call,
                    callStartedAt = callWithContact?.startTime,
                    confirmCall = remember { viewModel.callingNeedsConfirmation() },
                    canAttach = contact != null && contact?.connectionStatus != ConnectionStatus.None,
                    preparingFiles = preparing,
                    uncleanable = uncleanable.map { it.displayName },
                    wakeOffer = contact?.pushUrlOffered != null,
                    forwardTargets = forwardTargets,
                    search = search,
                ),
                history = history,
                input = viewModel.input,
                actions = actions,
                focusInput = focusInput,
            )
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        viewModel.contact.observe(viewLifecycleOwner) { contact ->
            if (contact == null) {
                Log.e(TAG, "Contact ${contactPubKey.take(8)} does not exist, leaving chat")
                findNavController().popBackStack()
                return@observe
            }

            viewModel.restoreDraft(contact)
        }
    }

    override fun onPause() {
        viewModel.setDraft(viewModel.input.text.toString())
        viewModel.setActiveChat(PublicKey(""))
        super.onPause()
    }

    override fun onResume() {
        viewModel.setActiveChat(PublicKey(contactPubKey))
        viewModel.setTyping(viewModel.input.text.isNotEmpty())
        super.onResume()
    }

    private fun chatActions() = ChatActions(
        onBack = {
            hideKeyboard()
            requireActivity().onBackPressedDispatcher.onBackPressed()
        },
        onOpenProfile = {
            hideKeyboard()
            findNavController().navigate(
                R.id.action_chatFragment_to_contactProfileFragment,
                bundleOf(CONTACT_PUBLIC_KEY to contactPubKey),
            )
        },
        onCall = ::navigateToCallScreen,
        onWake = ::wakeForCall,
        onEndCall = viewModel::onEndCall,
        onExportHistory = {
            val time = SimpleDateFormat("""yyyy-MM-dd'T'HH-mm-ss""", Locale.getDefault()).format(Date())
            exportBackupLauncher.launch("backup-toxi-messages_${contactPubKey}_$time.json")
        },
        onClearHistory = {
            Toast.makeText(requireContext(), R.string.clear_history_cleared, Toast.LENGTH_LONG).show()
            viewModel.clearHistory()
        },
        onSend = { text, type ->
            viewModel.clearDraft()
            viewModel.send(text, type)
        },
        onAttach = {
            hideKeyboard()
            attachFilesLauncher.launch(arrayOf("*/*"))
        },
        onSendUncleaned = viewModel::sendUncleaned,
        onCancelUncleaned = viewModel::cancelUncleaned,
        onCopy = { text ->
            val clipboard = requireActivity().getSystemService<ClipboardManager>()!!
            clipboard.setPrimaryClip(ClipData.newPlainText(getText(R.string.message), text))
            Toast.makeText(requireContext(), getText(R.string.copied), Toast.LENGTH_SHORT).show()
        },
        onDelete = viewModel::delete,
        onForward = { id, target -> viewModel.forward(id, target) },
        onSearch = viewModel::search,
        onSearchStep = viewModel::moveSearch,
        onSaveTransfer = { id, fileName ->
            selectedFt = id
            exportFtLauncher.launch(fileName)
        },
        onOpenLink = ::openLink,
        transfers = TransferActions(
            onAccept = { viewModel.acceptFt(it) },
            onReject = { viewModel.rejectFt(it) },
            onOpen = ::openTransfer,
            loadImage = viewModel::preview,
            cachedImage = viewModel::cachedPreview,
        ),
    )

    private fun hideKeyboard() {
        val view = view ?: return
        WindowInsetsControllerCompat(requireActivity().window, view).hide(WindowInsetsCompat.Type.ime())
    }

    private fun navigateToCallScreen() {
        hideKeyboard()
        findNavController().navigate(
            R.id.action_chatFragment_to_callFragment,
            bundleOf(CONTACT_PUBLIC_KEY to contactPubKey),
        )
    }

    /**
     * The call button while the contact is offline and the user agreed to their push address: Toxi calls that
     * address and says so; no call is started, toxcore cannot call a friend who is offline.
     */
    private fun wakeForCall() {
        viewLifecycleOwner.lifecycleScope.launch {
            val text = when (viewModel.wakeForCall()) {
                is WakeDecision.Send -> R.string.wake_requested
                WakeSkipped.RecentlyWoken -> R.string.wake_recently
                WakeSkipped.Online -> R.string.wake_now_online
                WakeSkipped.VpnPaused -> R.string.wake_vpn_paused
                WakeSkipped.ProxyIncomplete -> R.string.wake_proxy_incomplete
                WakeSkipped.NoContact, WakeSkipped.NotAgreed, WakeSkipped.NotHttps -> R.string.wake_unavailable
            }
            val name = viewModel.contact.value?.name.orEmpty().ifEmpty { getString(R.string.contact_default_name) }
            Toast.makeText(requireContext(), getString(text, name), Toast.LENGTH_LONG).show()
        }
    }

    private fun openLink(uri: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri.toUri()))
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "Nothing can open the link (${e.javaClass.simpleName})")
        }
    }

    /** Shows a received file with whatever app the user picks for its type. */
    private fun openTransfer(id: Int) {
        viewLifecycleOwner.lifecycleScope.launch {
            val ft = viewModel.fileTransfer(id) ?: return@launch
            if (ft.outgoing || !ft.isComplete() || !ft.destination.startsWith("file://")) return@launch
            val contentType = URLConnection.guessContentTypeFromName(ft.fileName)
            val uri = FileProvider.getUriForFile(
                requireContext(),
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                File(ft.destination.toUri().path!!),
            )
            val shareIntent = Intent(Intent.ACTION_VIEW).apply {
                putExtra(Intent.EXTRA_TITLE, ft.fileName)
                setDataAndType(uri, contentType)
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            try {
                hideKeyboard()
                startActivity(Intent.createChooser(shareIntent, null))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(
                    requireContext(),
                    getString(R.string.mimetype_handler_not_found, contentType),
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
    }

    /** The contact's picture, or null to show initials. */
    @Composable
    private fun avatarOf(uri: String): ImageBitmap? {
        val resolver = requireContext().applicationContext.contentResolver
        val picture by produceState<ImageBitmap?>(null, uri) {
            value = if (uri.isEmpty()) {
                null
            } else {
                withContext(Dispatchers.IO) {
                    try {
                        resolver.openInputStream(uri.toUri())?.use(BitmapFactory::decodeStream)?.asImageBitmap()
                    } catch (e: Exception) {
                        Log.w(TAG, "No avatar (${e.javaClass.simpleName})")
                        null
                    }
                }
            }
        }
        return picture
    }
}

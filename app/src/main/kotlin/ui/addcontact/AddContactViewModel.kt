// SPDX-FileCopyrightText: 2019-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.lifecycle.LiveData
import androidx.lifecycle.ViewModel
import androidx.lifecycle.asLiveData
import im.toxi.app.tox.ToxStarter
import im.toxi.core.repository.MessageRepository
import im.toxi.core.vo.CONTACT_REQUEST_CORRELATION
import im.toxi.core.vo.Contact
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.AddContactResult
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxID
import im.toxi.domain.tox.ToxSaveStatus
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where adding the contact in the form stands. */
sealed interface AddState {
    data object Idle : AddState
    data object Adding : AddState

    /** Tox refused [toxId] for [reason], an error name of Tox. */
    data class Failed(val toxId: String, val reason: String) : AddState

    data class Added(val publicKey: String) : AddState
}

class AddContactViewModel @Inject constructor(
    private val scope: CoroutineScope,
    private val messageRepository: MessageRepository,
    private val contactManager: ContactManager,
    private val tox: Tox,
    private val toxStarter: ToxStarter,
) : ViewModel() {
    val toxId by lazy { tox.toxId }
    val contacts: LiveData<List<Contact>> = contactManager.getAll().asLiveData()

    /** What is typed into the form; kept here so that it survives a rotation and a trip to the QR scanner. */
    val toxIdField = TextFieldState()
    val messageField = TextFieldState()
    private var prefilled = false

    /** Sets the form's first content, once. */
    fun prefill(toxId: String, message: String) {
        if (prefilled) return
        prefilled = true
        toxIdField.setTextAndPlaceCursorAtEnd(toxId)
        messageField.setTextAndPlaceCursorAtEnd(message)
    }

    fun isToxRunning() = tox.started
    fun tryLoadTox(): Boolean = toxStarter.tryLoadTox(null) == ToxSaveStatus.Ok

    private val _addState = MutableStateFlow<AddState>(AddState.Idle)
    val addState: StateFlow<AddState> = _addState

    /**
     * Adds the contact and puts the request's message into the chat, off the main thread. The
     * outcome arrives in [addState]; a call while one is running, or after one succeeded, is ignored.
     */
    fun addContact(toxId: ToxID, message: String) {
        val before = _addState.value
        if (before == AddState.Adding || before is AddState.Added) return
        if (!_addState.compareAndSet(before, AddState.Adding)) return
        scope.launch {
            _addState.value = when (val result = contactManager.add(toxId, message)) {
                AddContactResult.Added -> {
                    val publicKey = toxId.toPublicKey().string()
                    messageRepository.add(
                        Message(
                            publicKey,
                            message,
                            Sender.Sent,
                            MessageType.Normal,
                            CONTACT_REQUEST_CORRELATION,
                            Date().time,
                        ),
                    )
                    AddState.Added(publicKey)
                }

                is AddContactResult.Refused -> AddState.Failed(toxId.string(), result.reason)
            }
        }
    }
}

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
import im.toxi.core.vo.Contact
import im.toxi.core.vo.Message
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.domain.feature.ContactManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxID
import im.toxi.domain.tox.ToxSaveStatus
import java.util.Date
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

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

    private fun addToChatLog(publicKey: String, message: String) = scope.launch {
        messageRepository.add(
            Message(
                publicKey,
                message,
                Sender.Sent,
                MessageType.Normal,
                0,
                Date().time,
            ),
        )
    }

    fun addContact(toxId: ToxID, message: String) = runBlocking {
        contactManager.add(toxId, message).join()
        addToChatLog(toxId.toPublicKey().string(), message)
    }
}

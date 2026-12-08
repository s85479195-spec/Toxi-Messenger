// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupPrivacy
import im.toxi.domain.feature.GroupFailure
import im.toxi.domain.feature.GroupManager
import im.toxi.domain.feature.GroupResult
import im.toxi.domain.feature.UserManager
import im.toxi.domain.tox.Tox
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

/** How far creating or joining a group got. */
sealed interface NewGroupState {
    data object Idle : NewGroupState
    data object Working : NewGroupState

    /** toxcore has the group: the chat can be opened. */
    data class Done(val chatId: String) : NewGroupState
    data class Failed(val failure: GroupFailure) : NewGroupState
}

/** The forms that create a group and join one by its chat ID. */
class NewGroupViewModel @Inject constructor(
    private val groupManager: GroupManager,
    tox: Tox,
    userManager: UserManager,
) : ViewModel() {
    // What is typed; kept here so that it survives a rotation.
    val name = TextFieldState()
    val chatId = TextFieldState()
    val selfName = TextFieldState()
    val password = TextFieldState()

    /** Private unless the user picks public: a private group is not announced in the DHT. */
    var privacy by mutableStateOf(GroupPrivacy.Private)

    private val _state = MutableStateFlow<NewGroupState>(NewGroupState.Idle)
    val state: StateFlow<NewGroupState> = _state

    init {
        // The user's name in a new group is their profile name, unless they change it.
        if (tox.started) {
            val publicKey = tox.publicKey
            viewModelScope.launch {
                val profileName = userManager.get(publicKey).firstOrNull()?.name.orEmpty()
                if (selfName.text.isEmpty()) selfName.setTextAndPlaceCursorAtEnd(profileName)
            }
        }
    }

    /** Creates the group from the form; a call while one runs, or after one worked, is ignored. */
    fun create() = once {
        groupManager.create(
            name = name.text.toString().trim(),
            privacy = privacy,
            selfName = selfName.text.toString().trim(),
            password = password.text.toString().ifEmpty { null },
        )
    }

    /** Joins the group whose chat ID is in the form, or reconnects to it if toxcore has it already. */
    fun join() {
        val id = ChatId.parse(chatId.text.toString()) ?: return
        once {
            groupManager.join(id, selfName.text.toString().trim(), password.text.toString().ifEmpty { null })
        }
    }

    private fun once(action: suspend () -> GroupResult<ChatId>) {
        val before = _state.value
        if (before == NewGroupState.Working || before is NewGroupState.Done) return
        if (!_state.compareAndSet(before, NewGroupState.Working)) return
        viewModelScope.launch {
            _state.value = when (val result = action()) {
                is GroupResult.Done -> NewGroupState.Done(result.value.string())
                is GroupResult.Failed -> NewGroupState.Failed(result.failure)
            }
        }
    }
}

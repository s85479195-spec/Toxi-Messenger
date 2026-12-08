// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import im.toxi.app.R
import im.toxi.app.ui.design.Banner
import im.toxi.app.ui.design.BannerTone
import im.toxi.app.ui.design.PrimaryButton
import im.toxi.app.ui.design.RadioRow
import im.toxi.app.ui.design.Section
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiPasswordField
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing
import im.toxi.core.vo.ChatId
import im.toxi.core.vo.GroupPrivacy
import im.toxi.domain.feature.GroupFailure

private const val CHAT_ID_CHARS = ChatId.SIZE * 2

/** A chat ID as it is typed or pasted: without blanks, in capitals. */
private val ChatIdInput = InputTransformation {
    val typed = asCharSequence().toString()
    val normalized = typed.filterNot(Char::isWhitespace).uppercase()
    if (normalized != typed) replace(0, length, normalized)
}

/** What is wrong with a chat ID as typed so far, or null once it is one. */
sealed interface ChatIdProblem {
    data object Empty : ChatIdProblem
    data object NotHex : ChatIdProblem
    data class Length(val length: Int) : ChatIdProblem
}

fun chatIdProblem(text: String): ChatIdProblem? = when {
    text.isEmpty() -> ChatIdProblem.Empty
    text.any { it !in '0'..'9' && it !in 'A'..'F' && it !in 'a'..'f' } -> ChatIdProblem.NotHex
    text.length != CHAT_ID_CHARS -> ChatIdProblem.Length(text.length)
    else -> null
}

/** The frame of both forms: scrolls, and keeps to a readable width on wide screens. */
@Composable
private fun Form(title: String, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ToxiScaffold(title = title, onBack = onBack) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(vertical = Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.s),
                content = content,
            )
        }
    }
}

/** Fields that are not in a [Section] stand on the same margins. */
private val FieldPadding = Modifier.fillMaxWidth().padding(horizontal = Spacing.l)

@Composable
private fun Explanation(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = FieldPadding,
    )
}

/**
 * A new group with the user as its founder: its name, the user's name in it, who may join, and a password
 * if the user wants one. What public and private mean, and what a password does and does not do, is said
 * next to the choice. [failure] is why toxcore refused the last try.
 */
@Composable
fun CreateGroupScreen(
    name: TextFieldState,
    selfName: TextFieldState,
    password: TextFieldState,
    privacy: GroupPrivacy,
    onPrivacy: (GroupPrivacy) -> Unit,
    onCreate: () -> Unit,
    onBack: () -> Unit,
    working: Boolean = false,
    failure: GroupFailure? = null,
) {
    val passwordError = passwordError(password)
    Form(stringResource(R.string.group_create), onBack) {
        ToxiTextField(
            name,
            stringResource(R.string.group_name),
            modifier = FieldPadding,
            hint = stringResource(R.string.group_name_hint),
            inputTransformation = maxUtf8Bytes(GroupLimits.NAME),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
        )
        SelfNameField(selfName, FieldPadding)
        Section(stringResource(R.string.group_privacy)) {
            RadioRow(
                stringResource(R.string.group_privacy_private),
                selected = privacy == GroupPrivacy.Private,
                onClick = { onPrivacy(GroupPrivacy.Private) },
                supporting = stringResource(R.string.group_privacy_private_summary),
                leading = { Icon(ToxiIcons.Lock, contentDescription = null) },
            )
            RadioRow(
                stringResource(R.string.group_privacy_public),
                selected = privacy == GroupPrivacy.Public,
                onClick = { onPrivacy(GroupPrivacy.Public) },
                supporting = stringResource(R.string.group_privacy_public_summary),
                leading = { Icon(ToxiIcons.Globe, contentDescription = null) },
            )
        }
        ToxiPasswordField(
            password,
            stringResource(R.string.group_password_optional),
            modifier = FieldPadding,
            hint = stringResource(R.string.group_password_create_hint),
            error = passwordError,
        )
        Explanation(stringResource(R.string.group_delivery_note))
        if (failure != null) {
            Banner(
                stringResource(R.string.group_create_failed, groupFailureText(failure)),
                modifier = FieldPadding,
                tone = BannerTone.Error,
            )
        }
        PrimaryButton(
            stringResource(R.string.group_create),
            onClick = onCreate,
            modifier = FieldPadding,
            enabled = name.text.isNotBlank() && selfName.text.isNotBlank() && passwordError == null && !working,
            loading = working,
            icon = ToxiIcons.Plus,
        )
    }
}

/**
 * Joins a group by its chat ID, with the user's name in it and the group's password if it has one. Only
 * public groups can be found this way; the screen says so. [failure] is why toxcore refused the last try.
 */
@Composable
fun JoinGroupScreen(
    chatId: TextFieldState,
    selfName: TextFieldState,
    password: TextFieldState,
    onJoin: () -> Unit,
    onBack: () -> Unit,
    working: Boolean = false,
    failure: GroupFailure? = null,
) {
    val problem = chatIdProblem(chatId.text.toString())
    // While the ID is still being typed its length is a hint, not a mistake.
    val counting = problem is ChatIdProblem.Length && problem.length < CHAT_ID_CHARS
    val error = when (problem) {
        null, ChatIdProblem.Empty -> null
        ChatIdProblem.NotHex -> stringResource(R.string.group_chat_id_error_hex)
        is ChatIdProblem.Length -> stringResource(R.string.group_chat_id_error_length, problem.length, CHAT_ID_CHARS)
    }
    val passwordError = passwordError(password)
    Form(stringResource(R.string.group_join_by_id), onBack) {
        Explanation(stringResource(R.string.group_join_explanation))
        ToxiTextField(
            chatId,
            stringResource(R.string.group_chat_id),
            modifier = FieldPadding,
            hint = if (counting) error else stringResource(R.string.group_chat_id_hint, CHAT_ID_CHARS),
            error = if (counting) null else error,
            inputTransformation = ChatIdInput,
            lineLimits = TextFieldLineLimits.MultiLine(1, 3),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Next,
            ),
        )
        SelfNameField(selfName, FieldPadding)
        ToxiPasswordField(
            password,
            stringResource(R.string.group_password_optional),
            modifier = FieldPadding,
            hint = stringResource(R.string.group_password_join_hint),
            error = passwordError,
        )
        Explanation(stringResource(R.string.group_delivery_note))
        if (failure != null) {
            Banner(
                stringResource(R.string.group_join_failed, groupFailureText(failure)),
                modifier = FieldPadding,
                tone = BannerTone.Error,
            )
        }
        PrimaryButton(
            stringResource(R.string.group_join),
            onClick = onJoin,
            modifier = FieldPadding,
            enabled = problem == null && selfName.text.isNotBlank() && passwordError == null && !working,
            loading = working,
            icon = ToxiIcons.Link,
        )
    }
}

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.then
import androidx.compose.foundation.verticalScroll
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
import im.toxi.app.ui.design.SecondaryButton
import im.toxi.app.ui.design.ToxiIcons
import im.toxi.app.ui.design.ToxiScaffold
import im.toxi.app.ui.design.ToxiTextField
import im.toxi.app.ui.design.maxUtf8Bytes
import im.toxi.app.ui.theme.Spacing
import im.toxi.domain.tox.ToxID
import im.toxi.domain.tox.ToxIdValidator

/** The longest message a Tox friend request can carry, in bytes of UTF-8 (TOX_MAX_FRIEND_REQUEST_LENGTH). */
const val MAX_FRIEND_REQUEST_BYTES = 921

private const val TOX_ID_CHARS = 76
private const val PUBLIC_KEY_CHARS = 64

/** What is wrong with the text in the Tox ID field. */
sealed interface ToxIdProblem {
    data object Empty : ToxIdProblem
    data object NotHex : ToxIdProblem
    data class Length(val length: Int) : ToxIdProblem
    data object Checksum : ToxIdProblem
    data object Self : ToxIdProblem
    data object AlreadyContact : ToxIdProblem
}

/**
 * A Tox ID as people really paste it, brought into the form Tox uses:
 * without the "tox:" of a link, without spaces and line breaks, in upper
 * case (the keys Tox reports are upper case, so a contact stored in lower
 * case would never be matched). Other characters stay, so that a mistake
 * remains visible.
 */
fun normalizeToxId(input: String): String =
    input.filterNot { it.isWhitespace() }.removePrefix("tox:").removePrefix("TOX:").uppercase()

/**
 * Checks a normalized Tox ID. [ownPublicKey] and [contactKeys] are public
 * keys: the first 64 characters decide who a Tox ID belongs to, whatever
 * the rest of it says.
 */
fun toxIdProblem(toxId: String, ownPublicKey: String, contactKeys: Set<String>): ToxIdProblem? {
    if (toxId.isEmpty()) return ToxIdProblem.Empty
    when (ToxIdValidator.validate(ToxID(toxId))) {
        ToxIdValidator.Result.NOT_HEX -> return ToxIdProblem.NotHex
        ToxIdValidator.Result.INCORRECT_LENGTH -> return ToxIdProblem.Length(toxId.length)
        ToxIdValidator.Result.INVALID_CHECKSUM -> return ToxIdProblem.Checksum
        ToxIdValidator.Result.NO_ERROR -> Unit
    }
    val publicKey = toxId.take(PUBLIC_KEY_CHARS)
    return when {
        publicKey.equals(ownPublicKey, ignoreCase = true) -> ToxIdProblem.Self
        contactKeys.any { it.equals(publicKey, ignoreCase = true) } -> ToxIdProblem.AlreadyContact
        else -> null
    }
}

private val ToxIdInput = InputTransformation {
    val typed = asCharSequence().toString()
    val normalized = normalizeToxId(typed)
    if (normalized != typed) replace(0, length, normalized)
}

/**
 * Sends a friend request to a Tox ID. [onScan] starts the QR scanner and
 * is null on devices without a camera. [onAdd] gets a Tox ID that passed
 * every check and a message that is not empty. While [adding], nothing
 * more can be added; [addError] says why Tox did not take the contact.
 */
@Composable
fun AddContactScreen(
    toxId: TextFieldState,
    message: TextFieldState,
    ownPublicKey: String,
    contactKeys: Set<String>,
    onScan: (() -> Unit)?,
    onAdd: (toxId: String, message: String) -> Unit,
    onBack: () -> Unit,
    adding: Boolean = false,
    addError: String? = null,
) {
    val id = toxId.text.toString()
    val problem = toxIdProblem(id, ownPublicKey, contactKeys)
    val messageEmpty = message.text.isEmpty()
    // While the ID is still being typed its length is a hint, not a mistake.
    val counting = problem is ToxIdProblem.Length && problem.length < TOX_ID_CHARS
    val error = when (problem) {
        null, ToxIdProblem.Empty -> null
        ToxIdProblem.NotHex -> stringResource(R.string.tox_id_error_hex)
        is ToxIdProblem.Length -> stringResource(R.string.tox_id_error_length, problem.length)
        ToxIdProblem.Checksum -> stringResource(R.string.tox_id_error_checksum)
        ToxIdProblem.Self -> stringResource(R.string.tox_id_error_self_add)
        ToxIdProblem.AlreadyContact -> stringResource(R.string.tox_id_error_already_exists)
    }

    ToxiScaffold(title = stringResource(R.string.add_contact), onBack = onBack) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(Spacing.l),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                ToxiTextField(
                    toxId,
                    label = stringResource(R.string.tox_id),
                    hint = if (counting) error else stringResource(R.string.home_tox_id_hint),
                    error = if (counting) null else error,
                    inputTransformation = ToxIdInput,
                    lineLimits = TextFieldLineLimits.MultiLine(1, 4),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        imeAction = ImeAction.Next,
                    ),
                )
                if (onScan != null) {
                    SecondaryButton(
                        stringResource(R.string.home_scan_qr),
                        onScan,
                        Modifier.fillMaxWidth(),
                        icon = ToxiIcons.QrScan,
                    )
                }
                ToxiTextField(
                    message,
                    label = stringResource(R.string.message),
                    error = if (messageEmpty) stringResource(R.string.add_contact_message_error_empty) else null,
                    inputTransformation = maxUtf8Bytes(MAX_FRIEND_REQUEST_BYTES),
                    lineLimits = TextFieldLineLimits.MultiLine(3, 5),
                )
                if (addError != null) Banner(addError, tone = BannerTone.Error)
                PrimaryButton(
                    stringResource(R.string.add),
                    onClick = { onAdd(id, message.text.toString()) },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = problem == null && !messageEmpty && !adding,
                    icon = ToxiIcons.UserPlus,
                )
            }
        }
    }
}

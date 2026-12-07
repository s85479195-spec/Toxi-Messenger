// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.vpn

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import im.toxi.app.settings.Settings
import im.toxi.app.vpn.OpenVpnController
import im.toxi.app.vpn.OpenVpnFailure
import im.toxi.app.vpn.OpenVpnLevel
import im.toxi.app.vpn.OpenVpnProfile
import im.toxi.app.vpn.OpenVpnResult
import im.toxi.app.vpn.VpnPolicy
import im.toxi.domain.vpn.OvpnConfig
import im.toxi.domain.vpn.VpnState
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "VpnViewModel"
private const val MAX_NAME_LENGTH = 40
private const val FALLBACK_NAME = "Toxi"

/** What the screen knows about OpenVPN for Android. */
sealed interface OpenVpnUi {
    /** Not asked yet; nothing about the app is shown. */
    data object Checking : OpenVpnUi
    data object NotInstalled : OpenVpnUi

    /** The app first wants its user to allow Toxi; [ask] opens its question. */
    data class NeedsConsent(val ask: Intent) : OpenVpnUi
    data object Unreachable : OpenVpnUi

    /** [level] is what the app says about its connection, for whichever profile it is. */
    data class Ready(val level: OpenVpnLevel) : OpenVpnUi
}

/** A file that passed the checks and waits for the user to hand it over. */
@Immutable
data class ImportReview(val name: String, val profile: OvpnConfig.Result.Accepted)

/** Something to say once. */
sealed interface VpnNotice {
    data class Imported(val name: String) : VpnNotice
    data class FileRefused(val problem: OvpnConfig.Problem, val directives: List<String>) : VpnNotice
    data object FileUnreadable : VpnNotice
    data object ProfileNotAccepted : VpnNotice
    data object Refused : VpnNotice
    data object NoProfiles : VpnNotice
}

@Immutable
data class VpnUiState(
    val vpnOnly: Boolean = false,
    val vpn: VpnState = VpnState.Unknown,
    val openVpn: OpenVpnUi = OpenVpnUi.Checking,
    /** The profile "Connect" starts. */
    val profile: OpenVpnProfile? = null,
    /** A call to OpenVPN for Android is under way. */
    val busy: Boolean = false,
    val review: ImportReview? = null,
    /** The profiles to choose from, while the choice is open. */
    val choices: List<OpenVpnProfile>? = null,
    val notice: VpnNotice? = null,
)

class VpnViewModel @Inject constructor(
    private val policy: VpnPolicy,
    private val openVpn: OpenVpnController,
    private val settings: Settings,
    private val resolver: ContentResolver,
) : ViewModel() {
    var state by mutableStateOf(
        VpnUiState(
            vpnOnly = policy.vpnOnly.value,
            vpn = policy.vpn.value,
            profile = settings.openVpnProfile?.let { OpenVpnProfile(it.first, it.second) },
        ),
    )
        private set

    private var watching: Job? = null

    init {
        viewModelScope.launch { policy.vpn.collect { state = state.copy(vpn = it) } }
    }

    fun setVpnOnly(only: Boolean) {
        policy.setVpnOnly(only)
        state = state.copy(vpnOnly = only)
    }

    /** Follows OpenVPN for Android while the screen is shown; also the way to ask it again. */
    fun watch() {
        watching?.cancel()
        watching = viewModelScope.launch {
            if (!openVpn.isInstalled()) {
                state = state.copy(openVpn = OpenVpnUi.NotInstalled)
                return@launch
            }
            openVpn.status().collect { result ->
                state = state.copy(
                    openVpn = when (result) {
                        is OpenVpnResult.Ok -> OpenVpnUi.Ready(result.value.level)
                        is OpenVpnResult.NeedsConsent -> OpenVpnUi.NeedsConsent(result.intent)
                        OpenVpnResult.NotInstalled -> OpenVpnUi.NotInstalled
                        is OpenVpnResult.Failed -> OpenVpnUi.Unreachable
                    },
                )
            }
        }
    }

    fun unwatch() {
        watching?.cancel()
        watching = null
    }

    fun noticeShown() {
        state = state.copy(notice = null)
    }

    /** Reads and checks the file the user picked. Nothing leaves Toxi before [confirmImport]. */
    fun inspect(uri: Uri) {
        viewModelScope.launch {
            val read = withContext(Dispatchers.IO) { readLimited(uri) to displayName(uri) }
            val bytes = read.first
            state = if (bytes == null) {
                state.copy(notice = VpnNotice.FileUnreadable)
            } else {
                when (val result = OvpnConfig.read(bytes)) {
                    is OvpnConfig.Result.Rejected ->
                        state.copy(notice = VpnNotice.FileRefused(result.problem, result.directives))

                    is OvpnConfig.Result.Accepted -> state.copy(review = ImportReview(read.second, result))
                }
            }
        }
    }

    fun dismissImport() {
        state = state.copy(review = null)
    }

    /** Hands the reviewed profile to OpenVPN for Android and makes it the one "Connect" starts. */
    fun confirmImport() {
        val review = state.review ?: return
        state = state.copy(review = null)
        call({ openVpn.addProfile(review.name, review.profile.config) }) { profile ->
            settings.openVpnProfile = profile.uuid to profile.name
            state = state.copy(profile = profile, notice = VpnNotice.Imported(profile.name))
        }
    }

    fun chooseProfile() = call({ openVpn.profiles() }) { profiles ->
        state = if (profiles.isEmpty()) state.copy(notice = VpnNotice.NoProfiles) else state.copy(choices = profiles)
    }

    fun onProfileChosen(profile: OpenVpnProfile?) {
        if (profile != null) settings.openVpnProfile = profile.uuid to profile.name
        state = state.copy(choices = null, profile = profile ?: state.profile)
    }

    fun connect() {
        val profile = state.profile ?: return
        call({ openVpn.connect(profile.uuid) }) {}
    }

    fun disconnect() = call({ openVpn.disconnect() }) {}

    private fun <T> call(request: suspend () -> OpenVpnResult<T>, onOk: (T) -> Unit) {
        if (state.busy) return
        state = state.copy(busy = true)
        viewModelScope.launch {
            val result = request()
            state = state.copy(busy = false)
            when (result) {
                is OpenVpnResult.Ok -> onOk(result.value)

                is OpenVpnResult.NeedsConsent -> state = state.copy(openVpn = OpenVpnUi.NeedsConsent(result.intent))

                OpenVpnResult.NotInstalled -> state = state.copy(openVpn = OpenVpnUi.NotInstalled)

                is OpenVpnResult.Failed -> state = when (result.failure) {
                    OpenVpnFailure.Unreachable -> state.copy(openVpn = OpenVpnUi.Unreachable)
                    OpenVpnFailure.Refused -> state.copy(notice = VpnNotice.Refused)
                    OpenVpnFailure.ProfileNotAccepted -> state.copy(notice = VpnNotice.ProfileNotAccepted)
                }
            }
        }
    }

    /** The file, or null if it cannot be read. One byte more than allowed is enough to know it is too large. */
    private fun readLimited(uri: Uri): ByteArray? = try {
        resolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(OvpnConfig.MAX_BYTES + 1)
            var size = 0
            while (size < buffer.size) {
                val read = input.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
            buffer.copyOf(size)
        }
    } catch (e: IOException) {
        Log.w(TAG, "Reading the picked file failed: ${e.javaClass.simpleName}")
        null
    } catch (e: SecurityException) {
        Log.w(TAG, "Reading the picked file failed: ${e.javaClass.simpleName}")
        null
    }

    /** The name the profile gets in OpenVPN for Android: the file's name without ".ovpn", kept short and plain. */
    private fun displayName(uri: Uri): String {
        val name = try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
            }
        } catch (_: RuntimeException) {
            // A provider may fail in ways of its own; the name is not worth more than a fallback.
            null
        }
        return profileName(name)
    }
}

internal fun profileName(fileName: String?): String = fileName.orEmpty()
    .removeSuffix(".ovpn").removeSuffix(".conf")
    .filter { it.isLetterOrDigit() || it in " ._-" }
    .trim()
    .take(MAX_NAME_LENGTH)
    .ifEmpty { FALLBACK_NAME }

// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import android.content.Context
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException

private const val TAG = "LicensesViewModel"

/**
 * Reads the list of third-party components and their licence texts from
 * the APK's assets, off the main thread, and keeps what was read for as
 * long as the screen exists (also across a rotation).
 */
class LicensesViewModel(private val assets: LicenseAssets, private val io: CoroutineDispatcher) : ViewModel() {
    @Inject
    constructor(context: Context) : this(LicenseAssets(context.assets), Dispatchers.IO)

    var state by mutableStateOf(LicensesState())
        private set

    init {
        viewModelScope.launch {
            val components = read { assets.components() }
            state = if (components == null) {
                state.copy(loading = false, failed = true)
            } else {
                state.copy(loading = false, components = components)
            }
        }
    }

    /**
     * Loads the texts of the component with this id, or of Toxi's own
     * licence for [OWN_LICENSE_ID]. They appear in [LicensesState.texts]
     * under the id; a text that is there already is not read again.
     */
    fun load(id: String) {
        if (id in state.texts) return
        viewModelScope.launch {
            val texts = read {
                if (id == OWN_LICENSE_ID) {
                    listOf(assets.ownLicense())
                } else {
                    // An id the list does not have (a state saved by another version) has no texts.
                    assets.components().firstOrNull { it.id == id }?.let(assets::texts).orEmpty()
                }
            }
            state = when {
                texts == null -> state.copy(failed = true)
                texts.isEmpty() -> state
                else -> state.copy(texts = state.texts + (id to texts))
            }
        }
    }

    private suspend fun <T> read(block: () -> T): T? = withContext(io) {
        try {
            block()
        } catch (e: IOException) {
            Log.e(TAG, "Licence data cannot be read: $e")
            null
        } catch (e: JSONException) {
            Log.e(TAG, "Licence list is malformed: $e")
            null
        }
    }
}

// SPDX-FileCopyrightText: 2020-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.userprofile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.livedata.observeAsState
import androidx.core.content.FileProvider
import androidx.core.content.getSystemService
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import im.toxi.app.BuildConfig
import im.toxi.app.R
import im.toxi.app.ui.design.composeScreen
import im.toxi.app.ui.design.qrCodeBitmap
import im.toxi.app.vmFactory
import im.toxi.core.vo.ConnectionStatus
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "UserProfileFragment"

private const val QR_SHARED_IMAGE_SIZE_PX = 1024
private const val QR_SHARED_IMAGE_PADDING_PX = 200

class UserProfileFragment : Fragment() {
    private val vm: UserProfileViewModel by viewModels { vmFactory }
    private val snackbar = SnackbarHostState()
    private var qrShare: Job? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        composeScreen {
            // Restored before the profile was unlocked: onViewCreated leaves the screen.
            if (!vm.isToxRunning()) return@composeScreen

            val user by vm.user.observeAsState()
            UserProfileScreen(
                state = user?.let {
                    UserProfileState(
                        name = it.name,
                        statusMessage = it.statusMessage,
                        status = it.status,
                        connected = it.connectionStatus != ConnectionStatus.None,
                        toxId = vm.toxId.string(),
                    )
                },
                onBack = { requireActivity().onBackPressedDispatcher.onBackPressed() },
                onSetName = { vm.setName(it) },
                onSetStatusMessage = { vm.setStatusMessage(it) },
                onSetStatus = { vm.setStatus(it) },
                onShareId = ::shareId,
                onCopyId = ::copyId,
                onShareQr = ::shareQr,
                snackbarState = snackbar,
            )
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        // The contact list asks for the password and starts Tox.
        if (!vm.isToxRunning()) findNavController().popBackStack(R.id.contactListFragment, false)
    }

    private fun shareId() {
        val shareIntent = Intent().apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, vm.toxId.string())
        }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.tox_id_share)))
    }

    private fun copyId() {
        val clipboard = requireContext().getSystemService<ClipboardManager>() ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(getText(R.string.tox_id), vm.toxId.string()))
        // From Android 13 the system itself shows what was copied.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) showMessage(R.string.copied)
    }

    private fun shareQr() {
        // Writing the picture takes a moment; a second tap must not open a second chooser.
        if (qrShare?.isActive == true) return
        val context = requireContext().applicationContext
        val content = toxUri(vm.toxId.string())
        // Bound to the view: after a rotation nothing is started from a fragment that is gone.
        qrShare = viewLifecycleOwner.lifecycleScope.launch {
            val uri = withContext(Dispatchers.IO) { saveQrForSharing(context, content) }
            if (uri == null) {
                showMessage(R.string.profiles_qr_share_failed)
                return@launch
            }
            val shareIntent = Intent().apply {
                action = Intent.ACTION_SEND
                clipData = ClipData.newRawUri(null, uri)
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
            }
            startActivity(Intent.createChooser(shareIntent, getString(R.string.tox_id_share)))
        }
    }

    private fun showMessage(message: Int) {
        val text = getString(message)
        viewLifecycleOwner.lifecycleScope.launch { snackbar.showSnackbar(text) }
    }
}

/** Writes the QR code of [content] where the file provider can hand it to other apps; null if that fails. */
private fun saveQrForSharing(context: Context, content: String): Uri? = try {
    val bitmap = qrCodeBitmap(content, QR_SHARED_IMAGE_SIZE_PX, QR_SHARED_IMAGE_PADDING_PX)
    val imagesFolder = File(context.cacheDir, "shared_images").apply { mkdirs() }
    val file = File(imagesFolder, "tox_id_qr_code.png")
    FileOutputStream(file).use { stream ->
        bitmap.compress(Bitmap.CompressFormat.PNG, 90, stream)
    }
    FileProvider.getUriForFile(context, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
} catch (e: IOException) {
    Log.e(TAG, "Could not write the QR code image: $e")
    null
}

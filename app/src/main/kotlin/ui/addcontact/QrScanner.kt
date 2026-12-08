// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.addcontact

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContract
import androidx.core.net.toUri
import androidx.fragment.app.Fragment

private const val SCANNER_PAGE = "https://f-droid.org/en/packages/com.google.zxing.client.android/"

/**
 * The QR scanner Toxi uses: ZXing's "Barcode Scanner" app, started for a result. Toxi has no camera code of its
 * own. The result is the text the scanner read, or null when it was cancelled.
 */
class ScanQrCode : ActivityResultContract<Unit, String?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent("com.google.zxing.client.android.SCAN").apply {
            putExtra("SCAN_FORMATS", "QR_CODE")
            putExtra("SCAN_ORIENTATION_LOCKED", false)
            putExtra("BEEP_ENABLED", false)
        }

    override fun parseResult(resultCode: Int, intent: Intent?): String? =
        if (resultCode == Activity.RESULT_OK) intent?.getStringExtra("SCAN_RESULT") else null
}

/** Whether the device has a camera at all; without one no scan is offered. */
fun hasCamera(context: Context): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

/** Starts the scanner, or shows where to get it when it is not installed. */
fun Fragment.scanQrCode(launcher: ActivityResultLauncher<Unit>) {
    try {
        launcher.launch(Unit)
    } catch (_: ActivityNotFoundException) {
        startActivity(Intent(Intent.ACTION_VIEW, SCANNER_PAGE.toUri()))
    }
}

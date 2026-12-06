// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import java.io.File

/**
 * Renders [view] to `<name>.png` in the directory the build names in the
 * system property `toxi.screenshotDir` (app/build/outputs/screenshots).
 * Needs `@GraphicsMode(NATIVE)`. A dialog is its own window: pass the
 * dialog's decor view to capture it.
 */
fun saveScreenshot(view: View, name: String) {
    val dir = System.getProperty("toxi.screenshotDir") ?: return
    val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
    view.draw(Canvas(bitmap))
    File(dir).mkdirs()
    File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

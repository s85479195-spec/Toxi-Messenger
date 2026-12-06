// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.settings

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.view.ContextThemeWrapper
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.color.MaterialColors
import im.toxi.app.MainActivity
import im.toxi.app.R
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
class ToxiVariantTest {
    private val ctx: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `keys are unique and map back to their variant`() {
        assertEquals(ToxiVariant.entries.size, ToxiVariant.entries.map { it.key }.toSet().size)
        ToxiVariant.entries.forEach { assertEquals(it, ToxiVariant.fromKey(it.key)) }
    }

    @Test
    fun `a missing or unknown key falls back to cyan-magenta`() {
        assertEquals(ToxiVariant.CyanMagenta, ToxiVariant.Default)
        assertEquals(ToxiVariant.Default, ToxiVariant.fromKey(null))
        assertEquals(ToxiVariant.Default, ToxiVariant.fromKey("plaid"))
    }

    @Test
    fun `accent setting is stored by key and defaults to cyan-magenta`() {
        val settings = Settings(ctx)
        assertEquals(ToxiVariant.CyanMagenta, settings.accent)
        settings.accent = ToxiVariant.Yellow
        assertEquals(ToxiVariant.Yellow, Settings(ctx).accent)
    }

    @Test
    fun `after install only the cyan-magenta launcher entry exists`() {
        val entry = launcherEntries().single()
        assertEquals("LauncherCyanMagenta", entry.activityInfo.name.substringAfterLast('.'))
        assertEquals(ToxiVariant.CyanMagenta, Settings(ctx).appIcon)
    }

    @Test
    fun `switching the app icon leaves exactly the chosen launcher entry`() {
        val settings = Settings(ctx)
        // Reversed, so that the default is not the first one switched to.
        for (variant in ToxiVariant.entries.reversed()) {
            settings.appIcon = variant

            val info = launcherEntries().single().activityInfo
            assertEquals(variant.launcherAlias, info.name.substringAfterLast('.'))
            assertEquals(MainActivity::class.java.name, info.targetActivity)
            assertEquals(mipmap("ic_launcher_${variant.key}"), info.icon)
            assertEquals(variant, settings.appIcon)
        }
    }

    @Test
    fun `each overlay sets primary and accent colour`() {
        for (variant in ToxiVariant.entries) {
            val themed = ContextThemeWrapper(ctx, R.style.AppTheme)
            themed.theme.applyStyle(variant.accentOverlay, true)
            val expected = ctx.getColor(variant.accentColor)
            assertEquals(expected, MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorAccent, "accent"))
            assertEquals(expected, MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorPrimary, "primary"))
        }
    }

    @Test
    fun `day accents are readable on white and under white text`() {
        assertContrast(background = Color.WHITE)
    }

    @Test
    @Config(qualifiers = "night")
    fun `night accents are readable on the dark surface and under black text`() {
        assertEquals(Color.BLACK, ctx.getColor(R.color.toxiOnAccent))
        assertContrast(background = ctx.getColor(R.color.toxiSurface))
        assertEquals(0xFF0FF1FB.toInt(), ctx.getColor(R.color.accentCyanMagenta))
    }

    private fun assertContrast(background: Int) {
        val onAccent = ctx.getColor(R.color.toxiOnAccent)
        for (variant in ToxiVariant.entries) {
            val accent = ctx.getColor(variant.accentColor)
            val onBackground = ColorUtils.calculateContrast(accent, background)
            val underText = ColorUtils.calculateContrast(onAccent, accent)
            assertTrue(onBackground >= 4.5, "$variant on background: $onBackground")
            assertTrue(underText >= 4.5, "text on $variant: $underText")
        }
    }

    // Only Toxi's own entries: debug builds also get one from LeakCanary.
    private fun launcherEntries(): List<ResolveInfo> = ctx.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName),
        0,
    ).filter { it.activityInfo.targetActivity == MainActivity::class.java.name }

    @Suppress("DiscouragedApi") // Looking up the icon by the name the variant key implies is the point here.
    private fun mipmap(name: String) = ctx.resources.getIdentifier(name, "mipmap", ctx.packageName)
}

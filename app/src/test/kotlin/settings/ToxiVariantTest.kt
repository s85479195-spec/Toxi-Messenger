// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.settings

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.material.color.MaterialColors
import im.toxi.app.MainActivity
import im.toxi.app.R
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.json.JSONObject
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
    fun `each overlay sets the accent, the fill and the content on the fill`() {
        for (variant in ToxiVariant.entries) {
            val themed = themed(variant)
            val accent = ctx.getColor(variant.accentColor)
            assertEquals(accent, MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorAccent, "accent"))
            assertEquals(accent, MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorPrimary, "primary"))
            assertEquals(ctx.getColor(variant.fillColor), MaterialColors.getColor(themed, R.attr.toxiFill, "fill"))
            assertEquals(ctx.getColor(variant.onFillColor), MaterialColors.getColor(themed, R.attr.toxiOnFill, "on"))
        }
    }

    @Test
    fun `the theme without an overlay has the colours of the default variant`() {
        val themed = ContextThemeWrapper(ctx, R.style.AppTheme)
        val default = ToxiVariant.Default
        assertEquals(
            ctx.getColor(default.accentColor),
            MaterialColors.getColor(themed, androidx.appcompat.R.attr.colorAccent, ""),
        )
        assertEquals(ctx.getColor(default.fillColor), MaterialColors.getColor(themed, R.attr.toxiFill, ""))
        assertEquals(ctx.getColor(default.onFillColor), MaterialColors.getColor(themed, R.attr.toxiOnFill, ""))
    }

    @Test
    fun `day colours keep their contrast for every variant`() = assertPalette(night = false)

    @Test
    @Config(qualifiers = "night")
    fun `night colours keep their contrast for every variant`() = assertPalette(night = true)

    @Test
    @Config(qualifiers = "night")
    fun `the night neutrals are those of the asset pack`() {
        // Unit tests run in the module directory.
        val pack = JSONObject(File("../branding/asset-pack/colors.json").readText()).getJSONObject("colors")
        fun packed(name: String) = Color.parseColor(pack.getString(name))
        assertEquals(packed("background"), ctx.getColor(R.color.toxiBackground))
        assertEquals(packed("surface"), ctx.getColor(R.color.toxiContainer))
        assertEquals(packed("surface"), ctx.getColor(R.color.toxiSurface))
        assertEquals(packed("surface_alt"), ctx.getColor(R.color.toxiContainerHighest))
        assertEquals(packed("text"), ctx.getColor(R.color.toxiOnBackground))
        assertEquals(packed("muted"), ctx.getColor(R.color.toxiOnSurfaceVariant))
        assertEquals(packed("lime"), ctx.getColor(R.color.toxiOnline))
        assertEquals(packed("pink"), ctx.getColor(R.color.toxiHighlight))
        // The default variant: purple fills with white content, cyan as the second accent.
        assertEquals(packed("purple"), ctx.getColor(ToxiVariant.CyanMagenta.fillColor))
        assertEquals(Color.WHITE, ctx.getColor(ToxiVariant.CyanMagenta.onFillColor))
        assertEquals(packed("cyan"), ctx.getColor(ToxiVariant.CyanMagenta.secondaryColor))
    }

    @Test
    fun `the brand purple fills by day as well`() {
        assertEquals(0xFFA020F0.toInt(), ctx.getColor(ToxiVariant.CyanMagenta.fillColor))
        assertEquals(Color.WHITE, ctx.getColor(ToxiVariant.CyanMagenta.onFillColor))
    }

    @Test
    @Config(qualifiers = "night")
    fun `no purple is both a fill under white text and readable as text on the night surfaces`() {
        // White text needs a fill no lighter than this; text on the lightest night surface needs more.
        val darkestSurface = ColorUtils.calculateLuminance(ctx.getColor(R.color.toxiBackground))
        val lightestSurface = ColorUtils.calculateLuminance(ctx.getColor(R.color.toxiContainerHighest))
        val fillAtMost = 1.05 / 4.5 - 0.05
        assertTrue(4.5 * (darkestSurface + 0.05) - 0.05 > fillAtMost)
        assertTrue(4.5 * (lightestSurface + 0.05) - 0.05 > fillAtMost)
        // Which is why the default variant has two purples.
        val fill = ctx.getColor(ToxiVariant.CyanMagenta.fillColor)
        assertTrue(ColorUtils.calculateContrast(fill, ctx.getColor(R.color.toxiBackground)) < 4.5)
        assertTrue(ColorUtils.calculateContrast(Color.WHITE, ctx.getColor(ToxiVariant.CyanMagenta.accentColor)) < 4.5)
    }

    @Test
    fun `the sent bubble of the chat takes fill and text colour from the variant by day`() = assertSentBubble()

    @Test
    @Config(qualifiers = "night")
    fun `the sent bubble of the chat takes fill and text colour from the variant by night`() = assertSentBubble()

    @Test
    fun `the dialogs with their own theme resolve the fill colours`() {
        // StatusDialog and ReceiveShareDialogFragment use this theme, which gets no accent overlay.
        val themed = ContextThemeWrapper(ctx, R.style.DialogSlideAnimation)
        assertEquals(ctx.getColor(R.color.fillCyanMagenta), MaterialColors.getColor(themed, R.attr.toxiFill, "fill"))
        assertEquals(ctx.getColor(R.color.onFillBrand), MaterialColors.getColor(themed, R.attr.toxiOnFill, "on"))
        // Inflating fails if the layout uses an attribute the theme does not define.
        LayoutInflater.from(themed).inflate(R.layout.dialog_status, null)
    }

    private fun themed(variant: ToxiVariant): Context = ContextThemeWrapper(ctx, R.style.AppTheme).apply {
        theme.applyStyle(variant.accentOverlay, true)
    }

    private fun assertSentBubble() {
        for (variant in ToxiVariant.entries) {
            val item = LayoutInflater.from(themed(variant)).inflate(R.layout.chat_message_sent, null)
            val message = item.findViewById<TextView>(R.id.message)
            val fill = (message.background as GradientDrawable).color!!.defaultColor
            assertEquals(ctx.getColor(variant.fillColor), fill, "$variant bubble")
            assertEquals(ctx.getColor(variant.onFillColor), message.currentTextColor, "$variant text")
            assertEquals(ctx.getColor(variant.onFillColor), message.linkTextColors.defaultColor, "$variant links")
            val contrast = ColorUtils.calculateContrast(message.currentTextColor, fill)
            assertTrue(contrast >= 4.5, "$variant sent message: $contrast")
        }
    }

    /**
     * Every pair that carries text (4.5:1) or a boundary or state that must be seen (3:1), computed
     * from the colour resources of the current mode: for all variants, on the background and on
     * every container level.
     */
    private fun assertPalette(night: Boolean) {
        val failures = mutableListOf<String>()
        fun color(id: Int) = ctx.getColor(id)
        fun check(what: String, foreground: Int, background: Int, atLeast: Double) {
            val contrast = ColorUtils.calculateContrast(foreground, background)
            if (contrast < atLeast) failures += "$what: %.2f, needs %.1f".format(contrast, atLeast)
        }

        val surfaces = listOf(
            R.color.toxiBackground,
            R.color.toxiSurface,
            R.color.toxiContainerLowest,
            R.color.toxiContainerLow,
            R.color.toxiContainer,
            R.color.toxiContainerHigh,
            R.color.toxiContainerHighest,
        ).map { ctx.resources.getResourceEntryName(it) to color(it) }
        val track = color(R.color.toxiProgressTrack)
        // Accents are light at night and dark by day (ui/theme/Color.kt puts the opposite on them).
        val onAccent = if (night) Color.BLACK else Color.WHITE

        for ((name, surface) in surfaces) {
            // Includes the text of incoming bubbles, which stand on toxiContainerHighest.
            check("text on $name", color(R.color.toxiOnBackground), surface, 4.5)
            check("muted text on $name", color(R.color.toxiOnSurfaceVariant), surface, 4.5)
            check("error on $name", color(R.color.colorWarning), surface, 4.5)
            check("highlight on $name", color(R.color.toxiHighlight), surface, 4.5)
            check("outline on $name", color(R.color.toxiOutline), surface, 3.0)
            check("online on $name", color(R.color.toxiOnline), surface, 3.0)
            check("away on $name", color(R.color.toxiAway), surface, 3.0)
            check("busy on $name", color(R.color.toxiBusy), surface, 3.0)
            check("offline on $name", color(R.color.toxiOffline), surface, 3.0)
        }
        check("content on error", onAccent, color(R.color.colorWarning), 4.5)
        check("content on highlight", onAccent, color(R.color.toxiHighlight), 4.5)

        for (variant in ToxiVariant.entries) {
            val accent = color(variant.accentColor)
            val second = color(variant.secondaryColor)
            val fill = color(variant.fillColor)
            // Primary buttons, the send button, checked controls, count badges and outgoing bubbles.
            check("$variant content on fill", color(variant.onFillColor), fill, 4.5)
            check("$variant content on accent", onAccent, accent, 4.5)
            check("$variant content on second accent", onAccent, second, 4.5)
            for ((name, surface) in surfaces) {
                check("$variant accent on $name", accent, surface, 4.5)
                check("$variant second accent on $name", second, surface, 4.5)
                // A checked switch, checkbox or radio button, which has no label inside it.
                check("$variant fill on $name", fill, surface, 3.0)
            }
            // Both ends of the progress gradient against the empty track.
            check("$variant fill on the progress track", fill, track, 3.0)
            check("$variant second accent on the progress track", second, track, 3.0)
        }

        // The presence dots of the XML contact list stand on the background.
        for (status in listOf(R.color.statusAvailable, R.color.statusAway, R.color.statusBusy, R.color.statusOffline)) {
            val name = ctx.resources.getResourceEntryName(status)
            check("$name on the background", color(status), color(R.color.toxiBackground), 3.0)
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n", prefix = "\n"))
    }

    // Only Toxi's own entries: debug builds also get one from LeakCanary.
    private fun launcherEntries(): List<ResolveInfo> = ctx.packageManager.queryIntentActivities(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ctx.packageName),
        0,
    ).filter { it.activityInfo.targetActivity == MainActivity::class.java.name }

    @Suppress("DiscouragedApi") // Looking up the icon by the name the variant key implies is the point here.
    private fun mipmap(name: String) = ctx.resources.getIdentifier(name, "mipmap", ctx.packageName)
}

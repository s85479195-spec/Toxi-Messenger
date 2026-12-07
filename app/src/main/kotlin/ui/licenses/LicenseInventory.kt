// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import android.content.res.AssetManager
import androidx.compose.runtime.Immutable
import org.json.JSONArray
import org.json.JSONObject

/** Where a third-party component sits in the APK; the screen lists them in this order. */
enum class ComponentPart(val key: String) {
    Native("native"),
    Asset("asset"),
    Library("library"),
}

/** One entry of `assets/licenses/components.json`, the list NOTICE.md is generated from as well. */
@Immutable
data class LicenseComponent(
    val id: String,
    val name: String,
    val version: String,
    /** SPDX licence expression, e.g. "Apache-2.0". */
    val license: String,
    /** Copyright holders as upstream names them, without the word "Copyright". */
    val copyright: List<String>,
    val url: String,
    val part: ComponentPart,
    /** Licence and notice files, as paths in the repository; the APK has them under `licenses/`. */
    val texts: List<String>,
    val note: String? = null,
    /** Maven coordinates that make up a library. */
    val artifacts: List<String> = emptyList(),
)

/** A licence or notice file of a component: its file name and its paragraphs. */
@Immutable
data class LicenseText(val title: String, val paragraphs: List<String>)

private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { getString(it) }

/** Reads the components of the inventory. Throws [org.json.JSONException] when it is not in the expected form. */
fun parseLicenseInventory(json: String): List<LicenseComponent> {
    val components = JSONObject(json).getJSONArray("components")
    return List(components.length()) { index ->
        val entry = components.getJSONObject(index)
        val part = entry.getString("part")
        LicenseComponent(
            id = entry.getString("id"),
            name = entry.getString("name"),
            version = entry.getString("version"),
            license = entry.getString("license"),
            copyright = entry.getJSONArray("copyright").strings(),
            url = entry.getString("url"),
            part = ComponentPart.entries.first { it.key == part },
            texts = entry.getJSONArray("texts").strings(),
            note = if (entry.has("note")) entry.getString("note") else null,
            artifacts = entry.optJSONArray("artifacts").strings(),
        )
    }
}

/** Lines shorter than this end where their author wanted them to end; longer ones were wrapped at a column. */
private const val WRAPPED_LINE_MIN = 50

/** A line of dashes or the like, which separates and is not part of a sentence. */
private fun String.isRule() = none { it.isLetterOrDigit() }

/**
 * Splits a licence file into paragraphs for a screen of any width. The
 * files are wrapped at 70 to 80 columns, which reads badly on a narrow
 * screen or with a large font, so the lines of a paragraph are joined
 * again. Only whitespace changes, and only where it is safe: a paragraph
 * with indented lines (a centred title, a list, an address block) is
 * kept line by line, and so is a line break after a short line or next
 * to a line of dashes.
 */
fun licenseParagraphs(text: String): List<String> = text
    .replace("\r\n", "\n")
    .split(Regex("\n[ \t]*\n"))
    .map { it.trim('\n') }
    .filter { it.isNotBlank() }
    .map { block ->
        val lines = block.split('\n').map { it.trimEnd() }
        if (lines.any { it.startsWith(" ") || it.startsWith("\t") }) {
            lines.joinToString("\n")
        } else {
            buildString {
                lines.forEachIndexed { index, line ->
                    append(line)
                    if (index < lines.lastIndex) {
                        val deliberate = line.length < WRAPPED_LINE_MIN || line.isRule() || lines[index + 1].isRule()
                        append(if (deliberate) '\n' else ' ')
                    }
                }
            }
        }
    }

/** The licence data in the APK's assets: the inventory and the texts it names. Reads from storage; call off the main thread. */
class LicenseAssets(private val assets: AssetManager) {
    fun components(): List<LicenseComponent> = parseLicenseInventory(read(INVENTORY))

    /** The licence text of Toxi itself. */
    fun ownLicense(): LicenseText = text(OWN_LICENSE)

    fun texts(component: LicenseComponent): List<LicenseText> = component.texts.map(::text)

    private fun text(path: String) =
        LicenseText(path.substringAfterLast('/'), licenseParagraphs(read("licenses/$path")))

    private fun read(path: String): String = assets.open(path).bufferedReader().use { it.readText() }

    companion object {
        const val INVENTORY = "licenses/components.json"
        const val OWN_LICENSE = "LICENSES/GPL-3.0-only.txt"
    }
}

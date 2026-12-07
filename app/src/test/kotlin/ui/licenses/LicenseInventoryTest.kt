// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.licenses

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith

/**
 * The licence data as the build puts it into the APK's assets: the
 * checked-in list and the licence texts copied from the repository.
 * That the list matches the release classpath is checked by the Gradle
 * task `checkLicenseInventory`, which is part of `check`.
 */
@RunWith(AndroidJUnit4::class)
class LicenseInventoryTest {
    private val assets = LicenseAssets(ApplicationProvider.getApplicationContext<Context>().assets)
    private val components by lazy { assets.components() }

    @Test
    fun `every component has what the screen shows and a licence text in the app`() {
        assertTrue(components.size > 50, "${components.size} components")
        assertEquals(components.size, components.map { it.id }.toSet().size, "ids are unique")
        for (component in components) {
            val id = component.id
            assertTrue(component.name.isNotBlank(), id)
            assertTrue(component.version.isNotBlank(), id)
            assertTrue(component.license.isNotBlank(), id)
            assertTrue(component.copyright.isNotEmpty() && component.copyright.none { it.isBlank() }, id)
            assertTrue(component.url.startsWith("https://"), id)
            assertTrue(id != OWN_LICENSE_ID, id)

            val texts = assets.texts(component)
            assertTrue(texts.isNotEmpty(), id)
            for (text in texts) {
                assertTrue(text.paragraphs.sumOf { it.length } > 300, "$id: ${text.title} is ${text.paragraphs}")
            }
        }
    }

    @Test
    fun `the fonts, the icons and the Tox stack are listed with their own notices`() {
        fun component(id: String) = assertNotNull(components.firstOrNull { it.id == id }, id)
        fun text(id: String) = assets.texts(component(id)).flatMap { it.paragraphs }.joinToString("\n")

        // The OFL has to accompany the fonts.
        assertEquals("OFL-1.1", component("font-inter").license)
        assertTrue("Copyright 2020 The Inter Project Authors" in text("font-inter"))
        assertTrue("SIL OPEN FONT LICENSE Version 1.1" in text("font-inter"))
        assertTrue("Copyright 2020 The Space Grotesk Project Authors" in text("font-space-grotesk"))

        // Lucide's ISC notice and the MIT notice of the icons it took over from Feather.
        assertEquals("ISC AND MIT", component("lucide").license)
        assertTrue("Lucide Icons and Contributors" in text("lucide"))
        assertTrue("Cole Bemis" in text("lucide"))

        assertEquals(ComponentPart.Native, component("c-toxcore").part)
        assertTrue("GNU GENERAL PUBLIC LICENSE" in text("c-toxcore"))
        assertTrue("Frank Denis" in text("libsodium"))
        assertTrue("Xiph.Org" in text("opus"))
        assertTrue("The WebM Project authors" in text("libvpx"))
        assertTrue("Additional IP Rights Grant (Patents)" in text("libvpx"))
        assertTrue("Copyright 2008 Google Inc." in text("protobuf-cpp"))

        // A library names the artifacts it stands for.
        val compose = component("androidx-compose-ui")
        assertEquals(ComponentPart.Library, compose.part)
        assertTrue(
            compose.artifacts.all {
                it.startsWith("androidx.compose.ui:") && it.endsWith(":${compose.version}")
            },
        )
        assertTrue("Apache License" in text("androidx-compose-ui"))
    }

    @Test
    fun `Toxi's own licence is the GPL, version 3`() {
        val license = assets.ownLicense()
        assertEquals("GPL-3.0-only.txt", license.title)
        val text = license.paragraphs.joinToString("\n")
        assertTrue("GNU GENERAL PUBLIC LICENSE" in text)
        assertTrue("Version 3, 29 June 2007" in text)
        assertTrue("15. Disclaimer of Warranty." in text)
    }

    @Test
    fun `an entry of the list is read with all its fields`() {
        val parsed = parseLicenseInventory(
            """
            {"schema": 1, "components": [
              {"id": "a", "name": "A", "version": "1.0", "license": "MIT", "copyright": ["2020 X", "2021 Y"],
               "url": "https://example.org/a", "part": "library", "texts": ["LICENSES/MIT.txt"],
               "note": "N", "artifacts": ["g:a:1.0"], "pin": {"file": "f", "key": "K"}},
              {"id": "b", "name": "B", "version": "2", "license": "ISC", "copyright": ["Z"],
               "url": "https://example.org/b", "part": "native", "texts": ["t"]}
            ]}
            """.trimIndent(),
        )
        assertEquals(
            LicenseComponent(
                id = "a",
                name = "A",
                version = "1.0",
                license = "MIT",
                copyright = listOf("2020 X", "2021 Y"),
                url = "https://example.org/a",
                part = ComponentPart.Library,
                texts = listOf("LICENSES/MIT.txt"),
                note = "N",
                artifacts = listOf("g:a:1.0"),
            ),
            parsed[0],
        )
        assertNull(parsed[1].note)
        assertEquals(emptyList(), parsed[1].artifacts)
        assertEquals(ComponentPart.Native, parsed[1].part)
    }

    @Test
    fun `wrapped lines are joined, deliberate line breaks are kept`() {
        val text = "Permission to use, copy, modify, and/or distribute this software for any\n" +
            "purpose with or without fee is hereby granted.\n" +
            "\n" +
            "                    GNU GENERAL PUBLIC LICENSE\n" +
            "                       Version 3, 29 June 2007\n" +
            "\n\n" +
            "Xiph.Org Foundation:\n" +
            "https://datatracker.ietf.org/ipr/1524/\r\n" +
            "\n" +
            "  * Redistributions of source code must retain the above copyright\n" +
            "    notice.\n" +
            "\n" +
            "-----------------------------------------------------------\n" +
            "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007 and some more words\n" +
            "-----------------------------------------------------------\n"
        assertEquals(
            listOf(
                "Permission to use, copy, modify, and/or distribute this software for any purpose with or " +
                    "without fee is hereby granted.",
                "                    GNU GENERAL PUBLIC LICENSE\n                       Version 3, 29 June 2007",
                "Xiph.Org Foundation:\nhttps://datatracker.ietf.org/ipr/1524/",
                "  * Redistributions of source code must retain the above copyright\n    notice.",
                "-----------------------------------------------------------\n" +
                    "SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007 and some more words\n" +
                    "-----------------------------------------------------------",
            ),
            licenseParagraphs(text),
        )
    }

    @Test
    fun `joining lines changes nothing but whitespace`() {
        fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val context = ApplicationProvider.getApplicationContext<Context>()
        for (path in components.flatMap { it.texts }.toSet()) {
            val raw = context.assets.open("licenses/$path").bufferedReader().use { it.readText() }
            assertEquals(words(raw), words(licenseParagraphs(raw).joinToString("\n\n")), path)
        }
    }
}

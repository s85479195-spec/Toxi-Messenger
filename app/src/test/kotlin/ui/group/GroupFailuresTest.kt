// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui.group

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.domain.feature.GroupFailure
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class GroupFailuresTest {
    private fun context(language: String): Context {
        val app = ApplicationProvider.getApplicationContext<Context>()
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        return app.createConfigurationContext(config)
    }

    private val en = context("en")
    private val de = context("de")

    @Test
    fun `every failure has a sentence of its own, in English and in German`() {
        for (context in listOf(en, de)) {
            val texts = GroupFailure.entries.map { groupFailureText(context, it) }
            assertEquals(texts.size, texts.toSet().size, "$texts")
            assertTrue(texts.none { it.isBlank() })
        }
        for (failure in GroupFailure.entries) {
            assertNotEquals(groupFailureText(en, failure), groupFailureText(de, failure), "$failure")
        }
    }

    @Test
    fun `a change that did not happen says so and why, as toxcore told it`() {
        val expected = mapOf(
            GroupFailure.SameRole to "Not changed: The member has this role already.",
            GroupFailure.NoPermission to "Not changed: Your role in the group does not allow this.",
            GroupFailure.PeerNotThere to "Not changed: This member is not in the group right now.",
            GroupFailure.BadPeerLimit to "Not changed: Tox takes a member limit from 1 to 65535 only.",
            GroupFailure.Disconnected to "Not changed: Not connected to the group.",
            GroupFailure.TooLong to "Not changed: The text is too long for Tox.",
            GroupFailure.NotMember to "Not changed: Toxi is not in this group any more.",
            GroupFailure.Failed to "Not changed: Tox could not do this now.",
            // Not about a friend being offline, as for an invite.
            GroupFailure.SendFailed to "Not changed: Tox could not pass it on to the group.",
        )
        for ((failure, text) in expected) assertEquals(text, groupChangeFailedText(en, failure))
        assertEquals(
            "Nicht geändert: Das Mitglied hat diese Rolle schon.",
            groupChangeFailedText(de, GroupFailure.SameRole),
        )
        assertEquals(
            "Nicht geändert: Tox nimmt nur eine Mitgliedergrenze von 1 bis 65535 an.",
            groupChangeFailedText(de, GroupFailure.BadPeerLimit),
        )
        assertEquals(
            "Nicht geändert: Tox konnte es nicht an die Gruppe weitergeben.",
            groupChangeFailedText(de, GroupFailure.SendFailed),
        )
    }

    @Test
    fun `a setting toxcore kept but could not pass on is said to be changed`() {
        assertEquals(
            "Changed. Tox could not pass it on to the members right now; their apps get it when they next sync " +
                "with yours.",
            groupChangeFailedText(en, GroupFailure.NotPassedOn),
        )
        assertTrue(groupChangeFailedText(de, GroupFailure.NotPassedOn).startsWith("Geändert."))
    }

    @Test
    fun `a password toxcore refused as too long names its limit`() {
        assertEquals(
            "Not changed: Tox did not take the password. It may have at most 32 bytes.",
            groupPasswordFailedText(en, GroupFailure.TooLong),
        )
        assertEquals(
            "Nicht geändert: Tox hat das Passwort nicht angenommen. Es darf höchstens 32 Byte haben.",
            groupPasswordFailedText(de, GroupFailure.TooLong),
        )
        val other = GroupFailure.NoPermission
        assertEquals(groupChangeFailedText(en, other), groupPasswordFailedText(en, other))
    }
}

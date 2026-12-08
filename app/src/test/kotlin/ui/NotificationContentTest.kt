// SPDX-FileCopyrightText: 2026 Toxi contributors
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import android.os.Bundle
import androidx.core.app.NotificationCompat
import androidx.core.content.getSystemService
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import im.toxi.app.settings.NotificationContent
import im.toxi.app.settings.Settings
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.Sender
import im.toxi.core.vo.UserStatus
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

private val ADA = Contact("AB".repeat(32), name = "Ada Lovelace")
private const val CHAT_ID = "CD"
private const val GROUP = "Birdwatchers"
private const val PEER = "Grace Hopper"

/**
 * What notifications show at each [NotificationContent]. Whatever a level leaves out is looked for in everything
 * the notification carries, as an app that reads notifications would get it.
 */
@RunWith(AndroidJUnit4::class)
class NotificationContentTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val settings = Settings(context)
    private val manager = checkNotNull(context.getSystemService<NotificationManager>())
    private lateinit var helper: NotificationHelper

    @BeforeTest
    fun setUp() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        helper = NotificationHelper(context, settings)
    }

    private fun shown(): List<Notification> = manager.activeNotifications.map { it.notification }

    private fun only(): Notification = manager.activeNotifications.single().notification

    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()

    private fun Notification.text() = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    private fun Notification.actionTitles() = actions.orEmpty().map { it.title.toString() }

    /** Every text the notification carries, also deep in its extras, such as the messages of a conversation. */
    private fun Notification.everything(): String = buildString {
        fun add(value: Any?) {
            when {
                value == null -> Unit
                value is Bundle -> for (key in value.keySet()) {
                    append(key).append('\n')
                    @Suppress("DEPRECATION")
                    add(value.get(key))
                }
                value is Array<*> -> value.forEach(::add)
                value is Iterable<*> -> value.forEach(::add)
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && value is android.app.Person -> {
                    add(value.name)
                    add(value.key)
                    add(value.uri)
                }
                else -> append(value.toString()).append('\n')
            }
        }
        add(extras)
        add(tickerText)
        add(group)
        add(sortKey)
        add(shortcutId)
        publicVersion?.let { add(it.extras) }
        actions.orEmpty().forEach { add(it.title) }
    }

    private fun Notification.assertHasNone(vararg secrets: String) {
        val all = everything()
        for (secret in secrets) assertFalse(all.contains(secret, ignoreCase = true), "\"$secret\" is in $all")
    }

    private fun groupMessage(text: String) = GroupMessage(
        CHAT_ID,
        Sender.Received,
        "EF".repeat(32),
        PEER,
        false,
        MessageType.Normal,
        text,
        1,
        1L,
    )

    @Test
    fun `unless changed, a message notification shows who wrote and what, as it always did`() {
        assertEquals(NotificationContent.NameAndMessage, helper.content)
        helper.showMessageNotification(ADA, "the bridge at nine")
        val shown = only()
        assertEquals("Ada Lovelace", shown.title())
        assertEquals("the bridge at nine", shown.text())
        val style = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown))
        assertEquals(listOf("the bridge at nine"), style.messages.map { it.text.toString() })
        assertEquals(listOf("Reply", "Mark as read"), shown.actionTitles())
    }

    @Test
    fun `with the name only, the messages are not in the notification and it counts them`() {
        settings.notificationContent = NotificationContent.NameOnly
        helper.showMessageNotification(ADA, "the bridge at nine")
        assertEquals("1 new message", only().text())
        helper.showMessageNotification(ADA, "bring the letters")

        val shown = only()
        assertEquals("Ada Lovelace", shown.title())
        assertEquals("2 new messages", shown.text())
        assertEquals(2, shown.number)
        assertNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown))
        shown.assertHasNone("bridge", "letters", ADA.publicKey)
        // Who it is from is shown, so a reply can go there.
        assertEquals(listOf("Reply", "Mark as read"), shown.actionTitles())
    }

    @Test
    fun `with nothing, neither the name nor the message is in it, and no reply is offered`() {
        settings.notificationContent = NotificationContent.Nothing
        helper.showMessageNotification(ADA, "the bridge at nine")
        helper.showMessageNotification(ADA, "bring the letters")

        val shown = only()
        assertEquals("2 new messages", shown.title())
        assertNull(shown.text())
        shown.assertHasNone("Ada", "Lovelace", "bridge", "letters", ADA.publicKey)
        assertEquals(listOf("Mark as read"), shown.actionTitles())
    }

    @Test
    fun `what a notification made with more held is not carried into the next one with less`() {
        helper.showMessageNotification(ADA, "the bridge at nine")
        // Changed underneath, without closing what is on display.
        settings.notificationContent = NotificationContent.NameOnly
        helper.showMessageNotification(ADA, "bring the letters")

        val shown = only()
        assertEquals("2 new messages", shown.text())
        shown.assertHasNone("bridge", "letters")

        // Back to showing everything, the conversation starts again with what comes now.
        settings.notificationContent = NotificationContent.NameAndMessage
        helper.showMessageNotification(ADA, "at the gate")
        val style = checkNotNull(NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(only()))
        assertEquals(listOf("at the gate"), style.messages.map { it.text.toString() })
    }

    @Test
    fun `a reply from a notification without the message closes it`() {
        settings.notificationContent = NotificationContent.NameOnly
        helper.showMessageNotification(ADA, "the bridge at nine")
        assertEquals(1, shown().size)
        helper.showMessageNotification(ADA.copy(name = "Me"), "on my way", outgoing = true)
        assertEquals(0, shown().size)
    }

    @Test
    fun `showing less closes the notifications of messages and requests on display, but not a call`() {
        helper.showMessageNotification(ADA, "the bridge at nine")
        helper.showGroupMessageNotification(CHAT_ID, GROUP, groupMessage("hello all"), silent = true)
        helper.showFriendRequestNotification(FriendRequest("12".repeat(32), "it is me"), silent = true)
        helper.showOngoingCallNotification(ADA.copy(publicKey = "34".repeat(32)))
        assertEquals(4, shown().size)

        helper.content = NotificationContent.NameOnly
        assertEquals(NotificationContent.NameOnly, settings.notificationContent)
        assertEquals(listOf("Ongoing call"), shown().map { it.title() })

        helper.showMessageNotification(ADA, "bring the letters")
        assertEquals(2, shown().size)
        // Showing more takes nothing away.
        helper.content = NotificationContent.NameAndMessage
        assertEquals(2, shown().size)
        helper.content = NotificationContent.Nothing
        assertEquals(listOf("Ongoing call"), shown().map { it.title() })
    }

    @Test
    fun `a group message shows the group and how many, or only how many`() {
        settings.notificationContent = NotificationContent.NameOnly
        helper.showGroupMessageNotification(CHAT_ID, GROUP, groupMessage("hello all"), silent = false)
        helper.showGroupMessageNotification(CHAT_ID, GROUP, groupMessage("see you"), silent = false)
        var shown = only()
        assertEquals(GROUP, shown.title())
        assertEquals("2 new messages", shown.text())
        shown.assertHasNone(PEER, "hello", "see you")

        helper.content = NotificationContent.Nothing
        helper.showGroupMessageNotification(CHAT_ID, GROUP, groupMessage("hello all"), silent = false)
        shown = only()
        assertEquals("1 new message", shown.title())
        shown.assertHasNone(GROUP, PEER, "hello")

        helper.dismissGroupNotifications(CHAT_ID)
        assertEquals(0, shown().size)
    }

    @Test
    fun `a friend request shows its text only with everything, and who asks unless nothing is shown`() {
        val request = FriendRequest("12".repeat(32), "it is me, from the conference")

        helper.showFriendRequestNotification(request, silent = true)
        assertEquals("it is me, from the conference", only().text())
        assertTrue(only().title()!!.contains(request.publicKey))

        helper.content = NotificationContent.NameOnly
        helper.showFriendRequestNotification(request, silent = true)
        assertTrue(only().title()!!.contains(request.publicKey))
        only().assertHasNone("conference")

        helper.content = NotificationContent.Nothing
        helper.showFriendRequestNotification(request, silent = true)
        assertEquals("New friend request", only().title())
        only().assertHasNone(request.publicKey, "conference")
    }

    @Test
    fun `a call says who is calling unless nothing is shown`() {
        settings.notificationContent = NotificationContent.NameOnly
        helper.showPendingCallNotification(UserStatus.None, ADA)
        assertEquals("Incoming call from Ada Lovelace", only().text())

        settings.notificationContent = NotificationContent.Nothing
        helper.showPendingCallNotification(UserStatus.None, ADA)
        assertEquals("Incoming call", only().title())
        only().assertHasNone("Ada", "Lovelace", ADA.publicKey)

        helper.showOngoingCallNotification(ADA)
        val ongoing = shown().single { it.title() == "Ongoing call" }
        ongoing.assertHasNone("Ada", "Lovelace", ADA.publicKey)
        assertEquals(listOf("End call"), ongoing.actionTitles())
    }

    @Test
    fun `a stored level that is not one is taken as the default`() {
        assertEquals(NotificationContent.NameAndMessage, NotificationContent.fromKey(null))
        assertEquals(NotificationContent.NameAndMessage, NotificationContent.fromKey("everything"))
        for (level in NotificationContent.entries) {
            settings.notificationContent = level
            assertEquals(level, Settings(context).notificationContent)
        }
    }
}

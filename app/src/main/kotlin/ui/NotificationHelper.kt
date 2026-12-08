// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.ui

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.util.Log
import androidx.annotation.RequiresPermission
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.content.getSystemService
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.IconCompat
import androidx.core.os.bundleOf
import androidx.navigation.NavDeepLinkBuilder
import com.squareup.picasso.Picasso
import com.squareup.picasso.Transformation
import im.toxi.app.Action
import im.toxi.app.ActionReceiver
import im.toxi.app.KEY_ACTION
import im.toxi.app.KEY_CONTACT_PK
import im.toxi.app.KEY_TEXT_REPLY
import im.toxi.app.PendingIntentCompat
import im.toxi.app.R
import im.toxi.app.hasPermission
import im.toxi.app.settings.NotificationContent
import im.toxi.app.settings.Settings
import im.toxi.app.ui.chat.CONTACT_PUBLIC_KEY
import im.toxi.app.ui.chat.FOCUS_ON_MESSAGE_BOX
import im.toxi.app.ui.group.GROUP_CHAT_ID
import im.toxi.core.vo.Contact
import im.toxi.core.vo.FriendRequest
import im.toxi.core.vo.GroupMessage
import im.toxi.core.vo.MessageType
import im.toxi.core.vo.PublicKey
import im.toxi.core.vo.UserStatus
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "NotificationHelper"

private const val MESSAGE = "Toxi messages"
private const val FRIEND_REQUEST = "Toxi friend requests"
private const val CALL = "Toxi calls"
private const val GROUP_MESSAGE = "Toxi group messages"

/** The kind of a notification, one of the channel IDs above; channels only exist from Android 8. */
private const val EXTRA_KIND = "im.toxi.kind"

/** How many messages a notification without them counts. */
private const val EXTRA_COUNT = "im.toxi.count"

/** The key of the user in the conversations of notifications. */
private const val MYSELF = "myself"

@Singleton
class NotificationHelper @Inject constructor(private val context: Context, private val settings: Settings) {
    private val notifier = NotificationManagerCompat.from(context)
    private val notifierOld = context.getSystemService<NotificationManager>()!!

    init {
        createNotificationChannel()
    }

    /**
     * How much the notifications of messages, group messages, friend requests and calls show
     * ([NotificationContent]). Set to show less, the notifications of messages and requests on display are
     * closed, as they were made with more; what is unread stays unread in Toxi. A call keeps its notification.
     */
    var content: NotificationContent
        get() = settings.notificationContent
        set(content) {
            val before = settings.notificationContent
            settings.notificationContent = content
            if (content.showsLessThan(before)) closeMessagesAndRequests()
        }

    private fun closeMessagesAndRequests() {
        val kinds = setOf(MESSAGE, GROUP_MESSAGE, FRIEND_REQUEST)
        for (shown in notifierOld.activeNotifications) {
            if (shown.notification.extras.getString(EXTRA_KIND) in kinds) notifier.cancel(shown.tag, shown.id)
        }
    }

    /**
     * How many received messages the notification on display with [id] holds: the count of one made without
     * them, or the messages of its conversation.
     */
    private fun shownCount(id: Int): Int {
        val shown = notifierOld.activeNotifications.find { it.id == id && it.tag == null }?.notification ?: return 0
        if (shown.extras.containsKey(EXTRA_COUNT)) return shown.extras.getInt(EXTRA_COUNT)
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(shown) ?: return 0
        return style.messages.count { it.person?.key != MYSELF }
    }

    private fun newMessages(count: Int) =
        context.resources.getQuantityString(R.plurals.notification_new_messages, count, count)

    private fun createNotificationChannel() {
        val messageChannel = NotificationChannelCompat.Builder(MESSAGE, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.messages))
            .setDescription(context.getString(R.string.messages_incoming))
            .build()

        val friendChannel = NotificationChannelCompat.Builder(FRIEND_REQUEST, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.friend_requests))
            .build()

        // We can't use getActualDefaultRingtoneUri as Samsung requires the WRITE_SETTINGS permission for that. :D
        // See: https://github.com/evilcorpltd/Toxi/issues/958
        val ringtone = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).build()
        val callChannel = NotificationChannelCompat.Builder(CALL, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.calls))
            .setVibrationEnabled(true)
            .setSound(ringtone, attrs)
            .build()

        val groupChannel = NotificationChannelCompat.Builder(GROUP_MESSAGE, NotificationManagerCompat.IMPORTANCE_HIGH)
            .setName(context.getString(R.string.group_notification_channel))
            .setDescription(context.getString(R.string.group_notification_channel_description))
            .build()

        notifier.createNotificationChannelsCompat(listOf(messageChannel, friendChannel, callChannel, groupChannel))
    }

    fun dismissNotifications(publicKey: PublicKey) = notifier.cancel(publicKey.string().hashCode())

    private val circleTransform = object : Transformation {
        override fun transform(bitmap: Bitmap): Bitmap {
            val output = createBitmap(bitmap.width, bitmap.height)
            val canvas = Canvas(output)
            val paint = Paint()
            val rect = Rect(0, 0, bitmap.width, bitmap.height)

            paint.isAntiAlias = true
            canvas.drawARGB(0, 0, 0, 0)
            canvas.drawCircle(bitmap.width / 2.0f, bitmap.height / 2.0f, bitmap.width / 2.0f, paint)
            paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            canvas.drawBitmap(bitmap, rect, rect, paint)
            if (bitmap != output) {
                bitmap.recycle()
            }
            return output
        }

        override fun key() = "circleTransform"
    }

    fun showMessageNotification(
        contact: Contact,
        message: String,
        outgoing: Boolean = false,
        silent: Boolean = outgoing,
    ) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Received message, notifications disallowed")
            return
        }

        val content = settings.notificationContent
        if (content != NotificationContent.NameAndMessage) {
            showMessageNotificationWithout(contact, content, outgoing, silent)
            return
        }

        val notificationBuilder = NotificationCompat.Builder(context, MESSAGE)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(contact.name.ifEmpty { context.getText(R.string.contact_default_name) })
            .setContentText(message)
            .setContentIntent(deepLinkToChat(PublicKey(contact.publicKey)))
            .setAutoCancel(true)
            .setSilent(silent)
            .addExtras(bundleOf(EXTRA_KIND to MESSAGE))

        val icon = if (contact.avatarUri.isNotEmpty()) {
            IconCompat.createWithBitmap(Picasso.get().load(contact.avatarUri).transform(circleTransform).get())
        } else {
            null
        }

        val chatPartner = Person.Builder()
            .setName(contact.name.ifEmpty { context.getText(R.string.contact_default_name) })
            .setKey(if (outgoing) MYSELF else contact.publicKey)
            .setIcon(icon)
            .setImportant(true)
            .build()

        val style =
            notifierOld.activeNotifications.find { it.notification.group == contact.publicKey }?.notification?.let {
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)
            } ?: NotificationCompat.MessagingStyle(chatPartner)

        style.messages.add(
            NotificationCompat.MessagingStyle.Message(message, System.currentTimeMillis(), chatPartner),
        )

        notificationBuilder
            .setStyle(style)
            .setGroup(contact.publicKey)

        notificationBuilder.addAction(replyAction(contact.publicKey))
        notificationBuilder.addAction(markAsReadAction(contact.publicKey))

        notifier.notify(contact.publicKey.hashCode(), notificationBuilder.build())
    }

    /**
     * A message notification without the message, and with [NotificationContent.Nothing] without the name:
     * what is left out is not put into it. It counts the messages instead. Without the name it offers no
     * reply, as it does not say to whom the reply would go. A reply sent from it closes it: the chat is
     * read then, and the reply is not shown either. It is not grouped by the contact's public key, which
     * apps that read notifications could see.
     */
    @RequiresPermission(Manifest.permission.POST_NOTIFICATIONS)
    private fun showMessageNotificationWithout(
        contact: Contact,
        content: NotificationContent,
        outgoing: Boolean,
        silent: Boolean,
    ) {
        val id = contact.publicKey.hashCode()
        if (outgoing) {
            notifier.cancel(id)
            return
        }
        // Not taken from the notification on display: it may hold messages from before the setting changed.
        val count = shownCount(id) + 1
        val builder = NotificationCompat.Builder(context, MESSAGE)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentIntent(deepLinkToChat(PublicKey(contact.publicKey)))
            .setAutoCancel(true)
            .setSilent(silent)
            .setNumber(count)
            .addExtras(bundleOf(EXTRA_KIND to MESSAGE, EXTRA_COUNT to count))
        if (content == NotificationContent.NameOnly) {
            builder
                .setContentTitle(contact.name.ifEmpty { context.getText(R.string.contact_default_name) })
                .setContentText(newMessages(count))
                .addAction(replyAction(contact.publicKey))
        } else {
            builder.setContentTitle(newMessages(count))
        }
        builder.addAction(markAsReadAction(contact.publicKey))
        notifier.notify(id, builder.build())
    }

    private fun replyAction(publicKey: String) = NotificationCompat.Action
        .Builder(
            IconCompat.createWithResource(context, R.drawable.ic_send),
            context.getString(R.string.reply),
            PendingIntentCompat.getBroadcast(
                context,
                publicKey.hashCode(),
                Intent(context, ActionReceiver::class.java).putExtra(KEY_CONTACT_PK, publicKey),
                PendingIntent.FLAG_UPDATE_CURRENT,
                mutable = true,
            ),
        )
        .addRemoteInput(
            RemoteInput.Builder(KEY_TEXT_REPLY)
                .setLabel(context.getString(R.string.message))
                .build(),
        )
        .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
        .setAllowGeneratedReplies(true)
        .build()

    private fun markAsReadAction(publicKey: String) = NotificationCompat.Action.Builder(
        null,
        context.getString(R.string.mark_as_read),
        PendingIntentCompat.getBroadcast(
            context,
            "${publicKey}_mark_as_read".hashCode(),
            Intent(context, ActionReceiver::class.java)
                .putExtra(KEY_CONTACT_PK, publicKey)
                .putExtra(KEY_ACTION, Action.MarkAsRead),
            PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    ).setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ).build()

    /**
     * A message received in a group, added to the group's notification. [groupName] is the name to show; a
     * private message says that it was sent to the user only.
     */
    fun showGroupMessageNotification(chatId: String, groupName: String, message: GroupMessage, silent: Boolean) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Received group message, notifications disallowed")
            return
        }

        val tag = groupNotificationTag(chatId)
        val open = NavDeepLinkBuilder(context)
            .setGraph(R.navigation.nav_graph)
            .setDestination(R.id.groupChatFragment)
            .setArguments(bundleOf(GROUP_CHAT_ID to chatId))
            .createPendingIntent()
        val content = settings.notificationContent
        if (content != NotificationContent.NameAndMessage) {
            // As for contacts: neither who in the group wrote nor what is put into it, nor its chat ID.
            val count = shownCount(tag.hashCode()) + 1
            val builder = NotificationCompat.Builder(context, GROUP_MESSAGE)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSilent(silent)
                .setNumber(count)
                .addExtras(bundleOf(EXTRA_KIND to GROUP_MESSAGE, EXTRA_COUNT to count))
            if (content == NotificationContent.NameOnly) {
                builder.setContentTitle(groupName).setContentText(newMessages(count))
            } else {
                builder.setContentTitle(newMessages(count))
            }
            notifier.notify(tag.hashCode(), builder.build())
            return
        }

        val author = Person.Builder()
            .setName(message.peerName.ifEmpty { context.getText(R.string.contact_default_name) })
            .setKey(message.peerPublicKey)
            .build()
        val self = Person.Builder().setName(context.getText(R.string.chat_from_you)).setKey(MYSELF).build()
        val style =
            notifierOld.activeNotifications.find { it.notification.group == tag }?.notification?.let {
                NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(it)
            } ?: NotificationCompat.MessagingStyle(self)
        style.setConversationTitle(groupName).setGroupConversation(true)
        val said = when {
            message.type == MessageType.Action -> "* ${message.peerName} ${message.message}"
            else -> message.message
        }
        val text = if (message.isPrivate) context.getString(R.string.group_notification_private, said) else said
        style.messages.add(NotificationCompat.MessagingStyle.Message(text, message.timestamp, author))

        val notification = NotificationCompat.Builder(context, GROUP_MESSAGE)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setContentTitle(groupName)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setSilent(silent)
            .setStyle(style)
            .setGroup(tag)
            .addExtras(bundleOf(EXTRA_KIND to GROUP_MESSAGE))
            .build()
        notifier.notify(tag.hashCode(), notification)
    }

    fun dismissGroupNotifications(chatId: String) = notifier.cancel(groupNotificationTag(chatId).hashCode())

    private fun groupNotificationTag(chatId: String) = "group:$chatId"

    fun showFriendRequestNotification(friendRequest: FriendRequest, silent: Boolean) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Received friend request, notifications disallowed")
            return
        }

        // The name of whoever asks is their Tox ID; the request's text is what they wrote.
        val content = settings.notificationContent
        val notificationBuilder = NotificationCompat.Builder(context, FRIEND_REQUEST)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setSmallIcon(android.R.drawable.btn_star_big_on)
            .setContentTitle(
                if (content == NotificationContent.Nothing) {
                    context.getString(R.string.notification_new_friend_request)
                } else {
                    context.getString(R.string.friend_request_from, friendRequest.publicKey)
                },
            )
            .setContentText(if (content == NotificationContent.NameAndMessage) friendRequest.message else null)
            .addExtras(bundleOf(EXTRA_KIND to FRIEND_REQUEST))
            .setContentIntent(
                NavDeepLinkBuilder(context)
                    .setGraph(R.navigation.nav_graph)
                    .setDestination(R.id.contactListFragment)
                    .createPendingIntent(),
            )
            .setAutoCancel(true)
            .setSilent(silent)

        notifier.notify(friendRequest.publicKey.hashCode(), notificationBuilder.build())
    }

    fun dismissCallNotification(pk: PublicKey) = notifier.cancel(pk.string().hashCode() + CALL.hashCode())

    fun showOngoingCallNotification(contact: Contact) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Call ongoing, notifications disallowed")
            return
        }

        dismissCallNotification(PublicKey(contact.publicKey))
        val notificationBuilder = NotificationCompat.Builder(context, CALL)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(context.getString(R.string.ongoing_call))
            .setContentText(
                if (settings.notificationContent == NotificationContent.Nothing) {
                    null
                } else {
                    context.getString(
                        R.string.in_call_with,
                        contact.name.ifEmpty { context.getString(R.string.contact_default_name) },
                    )
                },
            )
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setContentIntent(
                NavDeepLinkBuilder(context)
                    .setGraph(R.navigation.nav_graph)
                    .addDestination(R.id.chatFragment, bundleOf(CONTACT_PUBLIC_KEY to contact.publicKey))
                    .addDestination(R.id.callFragment, bundleOf(CONTACT_PUBLIC_KEY to contact.publicKey))
                    .createPendingIntent(),
            )
            .addAction(
                NotificationCompat.Action
                    .Builder(
                        IconCompat.createWithResource(context, R.drawable.ic_call_end),
                        context.getString(R.string.end_call),
                        PendingIntentCompat.getBroadcast(
                            context,
                            "${contact.publicKey}_end_call".hashCode(),
                            Intent(context, ActionReceiver::class.java)
                                .putExtra(KEY_CONTACT_PK, contact.publicKey)
                                .putExtra(KEY_ACTION, Action.CallEnd),
                            PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                    .build(),
            )
            .setOngoing(true)
            .setSilent(true)

        notifier.notify(contact.publicKey.hashCode() + CALL.hashCode(), notificationBuilder.build())
    }

    fun showPendingCallNotification(status: UserStatus, c: Contact) {
        if (ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "Call pending, notifications disallowed")
            return
        }

        val notificationBuilder = NotificationCompat.Builder(context, CALL)

        val pendingIntent = deepLinkToChat(PublicKey(c.publicKey))
        if (context.hasPermission(Manifest.permission.USE_FULL_SCREEN_INTENT)) {
            // Making the notification persistent takes a full-screen intent.
            notificationBuilder
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setFullScreenIntent(pendingIntent, true)
        } else {
            notificationBuilder.setContentIntent(pendingIntent)
        }

        val notification = notificationBuilder
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(context.getString(R.string.incoming_call))
            .setContentText(
                if (settings.notificationContent == NotificationContent.Nothing) {
                    null
                } else {
                    context.getString(R.string.incoming_call_from, c.name)
                },
            )
            .addAction(
                NotificationCompat.Action
                    .Builder(
                        IconCompat.createWithResource(context, R.drawable.ic_call),
                        context.getString(R.string.accept),
                        PendingIntentCompat.getBroadcast(
                            context,
                            "${c.publicKey}_accept_call".hashCode(),
                            Intent(context, ActionReceiver::class.java)
                                .putExtra(KEY_CONTACT_PK, c.publicKey)
                                .putExtra(KEY_ACTION, Action.CallAccept),
                            PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                    .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_CALL)
                    .build(),
            )
            .addAction(
                NotificationCompat.Action
                    .Builder(
                        IconCompat.createWithResource(context, R.drawable.ic_not_interested),
                        context.getString(R.string.reject),
                        PendingIntentCompat.getBroadcast(
                            context,
                            "${c.publicKey}_reject_call".hashCode(),
                            Intent(context, ActionReceiver::class.java)
                                .putExtra(KEY_CONTACT_PK, c.publicKey)
                                .putExtra(KEY_ACTION, Action.CallReject),
                            PendingIntent.FLAG_UPDATE_CURRENT,
                        ),
                    )
                    .build(),
            )
            .setDeleteIntent(
                PendingIntentCompat.getBroadcast(
                    context,
                    "${c.publicKey}_ignore_call".hashCode(),
                    Intent(context, ActionReceiver::class.java)
                        .putExtra(KEY_CONTACT_PK, c.publicKey)
                        .putExtra(KEY_ACTION, Action.CallIgnore),
                    PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setSound(RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE))
            .setSilent(status == UserStatus.Busy)
            .build()
            .apply {
                flags = flags.or(NotificationCompat.FLAG_INSISTENT)
            }

        notifier.notify(c.publicKey.hashCode() + CALL.hashCode(), notification)
    }

    private fun deepLinkToChat(publicKey: PublicKey, focusMessageBox: Boolean = false) = NavDeepLinkBuilder(context)
        .setGraph(R.navigation.nav_graph)
        .setDestination(R.id.chatFragment)
        .setArguments(
            bundleOf(
                CONTACT_PUBLIC_KEY to publicKey.string(),
                FOCUS_ON_MESSAGE_BOX to focusMessageBox,
            ),
        )
        .createPendingIntent()
}

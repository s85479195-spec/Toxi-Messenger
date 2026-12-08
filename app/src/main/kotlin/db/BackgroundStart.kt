// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app.db

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.navigation.NavDeepLinkBuilder
import im.toxi.app.App
import im.toxi.app.R
import kotlin.concurrent.thread

private const val TAG = "BackgroundStart"
private const val NOT_STARTED_CHANNEL = "Toxi not started"

/**
 * Posts a notification that opens Toxi. Does nothing but log if the user
 * has not allowed notifications.
 */
fun notifyToOpenToxi(context: Context, channelId: String, channelName: Int, channelText: Int, title: Int, text: Int) {
    if (ActivityCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) != PackageManager.PERMISSION_GRANTED
    ) {
        Log.w(TAG, "Missing notify-permission")
        return
    }

    val channel = NotificationChannelCompat.Builder(channelId, NotificationManagerCompat.IMPORTANCE_HIGH)
        .setName(context.getString(channelName))
        .setDescription(context.getString(channelText))
        .build()
    val notification = NotificationCompat.Builder(context, channelId)
        .setContentTitle(context.getString(title))
        .setContentText(context.getString(text))
        // The texts are longer than one line; expanded, the notification shows them whole.
        .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(text)))
        .setContentIntent(
            NavDeepLinkBuilder(context)
                .setGraph(R.navigation.nav_graph)
                .setDestination(R.id.contactListFragment)
                .createPendingIntent(),
        )
        .setCategory(NotificationCompat.CATEGORY_STATUS)
        .setSmallIcon(R.drawable.ic_notification)
        .setAutoCancel(true)
        .build()
    val notifier = NotificationManagerCompat.from(context)
    notifier.createNotificationChannel(channel)
    notifier.notify(channelId.hashCode(), notification)
}

/**
 * Tells the user that Toxi did not start in the background because its
 * database needs the screen first: to be converted, or because it cannot
 * be opened. Without this a start that gives up would go unnoticed, every
 * time.
 */
fun notifyDatabaseNotReady(context: Context) = notifyToOpenToxi(
    context,
    NOT_STARTED_CHANNEL,
    R.string.database_boot_not_started,
    R.string.database_boot_channel,
    R.string.database_boot_not_started,
    R.string.database_boot_open_toxi,
)

/**
 * Tells the user that Toxi did not start in the background because this device cannot open the profile
 * (it has no password, and the keystore does not give out its key). The app says why and what can be done.
 */
fun notifyProfileNotOpened(context: Context) = notifyToOpenToxi(
    context,
    NOT_STARTED_CHANNEL,
    R.string.database_boot_not_started,
    R.string.database_boot_channel,
    R.string.database_boot_not_started,
    R.string.profile_key_lost_notification,
)

/**
 * Runs [onReady] on the main thread once the database is ready for a start
 * without a screen; if it is not, the user is told and nothing else
 * happens. The decision is never made on the calling (main) thread: a
 * receiver that has to wait for it stays alive through `goAsync`.
 */
fun BroadcastReceiver.whenDatabaseReady(context: Context, onReady: () -> Unit) {
    val appContext = context.applicationContext
    val startup = (appContext as App).databaseStartup
    fun finish(status: DatabaseStatus) {
        if (status is DatabaseStatus.Ready) {
            onReady()
        } else {
            Log.w(TAG, "Not starting in the background: the database is not ready")
            notifyDatabaseNotReady(appContext)
        }
    }
    startup.decided?.let {
        finish(it)
        return
    }
    // Null when the receiver is not run by the system, as in a test.
    val pending = goAsync()
    thread(name = "database-background-start") {
        val status = startup.backgroundStatus()
        Handler(Looper.getMainLooper()).post {
            try {
                finish(status)
            } finally {
                pending?.finish()
            }
        }
    }
}

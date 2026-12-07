// SPDX-FileCopyrightText: 2019-2025 Robin Lindén <dev@robinlinden.eu>
// SPDX-FileCopyrightText: 2021-2022 aTox contributors
// SPDX-FileCopyrightText: 2026 Toxi contributors
//
// SPDX-License-Identifier: GPL-3.0-only

package im.toxi.app

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.res.ResourcesCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.lifecycleScope
import im.toxi.app.db.DatabaseStatus
import im.toxi.app.db.notifyDatabaseNotReady
import im.toxi.app.settings.Settings
import im.toxi.app.tox.ToxStarter
import im.toxi.app.vpn.VpnEnforcer
import im.toxi.app.vpn.VpnPolicy
import im.toxi.core.repository.UserRepository
import im.toxi.core.vo.ConnectionStatus
import im.toxi.core.vo.FriendRequest
import im.toxi.domain.feature.CallManager
import im.toxi.domain.feature.CallState
import im.toxi.domain.feature.FriendRequestManager
import im.toxi.domain.tox.Tox
import im.toxi.domain.tox.ToxSaveStatus
import java.util.Timer
import javax.inject.Inject
import kotlin.concurrent.schedule
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "ToxService"
private const val NOTIFICATION_ID = 1984
private const val BOOTSTRAP_INTERVAL_MS = 60_000L

class ToxService : LifecycleService() {
    private val channelId = "ToxService"

    private var connectionStatus: ConnectionStatus? = null

    private val notifier by lazy { NotificationManagerCompat.from(this) }
    private var bootstrapTimer = Timer()

    private val knownFriendRequests = mutableSetOf<FriendRequest>()

    @Inject
    lateinit var tox: Tox

    @Inject
    lateinit var toxStarter: ToxStarter

    @Inject
    lateinit var userRepository: UserRepository

    @Inject
    lateinit var callManager: CallManager

    @Inject
    lateinit var friendRequestManager: FriendRequestManager

    @Inject
    lateinit var proximityScreenOff: ProximityScreenOff

    @Inject
    lateinit var settings: Settings

    @Inject
    lateinit var vpnPolicy: VpnPolicy

    @Inject
    lateinit var vpnEnforcer: VpnEnforcer

    // True while "only through a VPN" keeps Tox off the network.
    @Volatile
    private var vpnPaused = false

    private fun createNotificationChannel() {
        val channel = NotificationChannelCompat.Builder(channelId, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName("Tox Service")
            .build()

        notifier.createNotificationChannel(channel)
    }

    private fun subTextFor(status: ConnectionStatus) = when (status) {
        ConnectionStatus.None -> getText(R.string.toxi_offline)
        ConnectionStatus.TCP -> getText(R.string.toxi_connected_with_tcp)
        ConnectionStatus.UDP -> getText(R.string.toxi_connected_with_udp)
    }

    private fun notificationFor(status: ConnectionStatus?): Notification {
        val pendingIntent: PendingIntent =
            Intent(this, MainActivity::class.java).let { notificationIntent ->
                PendingIntentCompat.getActivity(this, 0, notificationIntent, 0)
            }

        val builder = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(ResourcesCompat.getColor(resources, settings.accent.accentColor, null))
            .setContentIntent(pendingIntent)
            .setContentTitle(getString(R.string.tox_service_running))

        if (vpnPaused) {
            builder.setContentText(getText(R.string.vpn_paused))
        } else if (status != null) {
            // Either we haven't received a status from Tox yet, or we don't
            // have notification permissions meaning we wouldn't be able to
            // update a status if we showed one.
            builder.setContentText(subTextFor(status))
        }

        return builder.build()
    }

    override fun onCreate() {
        super.onCreate()
        // The system can restart this service in a new process, in which nothing has decided yet how
        // the database is opened. That is decided off this thread; if the database then needs the
        // screen (to be converted, or because it cannot be opened), the user is told so.
        val startup = (application as App).databaseStartup
        when (val decided = startup.decided) {
            is DatabaseStatus.Ready -> start()
            null -> lifecycleScope.launch {
                val status = withContext(Dispatchers.IO) { startup.backgroundStatus() }
                if (status is DatabaseStatus.Ready) start() else giveUp()
            }
            else -> giveUp()
        }
    }

    private fun giveUp() {
        Log.e(TAG, "Not starting: the database is not ready")
        notifyDatabaseNotReady(this)
        stopSelf()
    }

    private fun start() {
        (application as App).component.inject(this)

        if (!tox.started) {
            if (toxStarter.tryLoadTox(null) != ToxSaveStatus.Ok) {
                Log.e(TAG, "Tox service started without a Tox save")
                stopSelf()
            }
        }

        val canPostNotifications = ActivityCompat.checkSelfPermission(
            applicationContext,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!canPostNotifications) {
            Log.w(TAG, "Notifications disallowed")
        }

        createNotificationChannel()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notificationFor(connectionStatus),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notificationFor(connectionStatus))
        }

        lifecycleScope.launch(Dispatchers.Default) {
            userRepository.get(tox.publicKey.string())
                .filterNotNull()
                .filter { it.connectionStatus != connectionStatus }
                .flowWithLifecycle(lifecycle)
                .collect { user ->
                    connectionStatus = user.connectionStatus
                    if (canPostNotifications) {
                        notifier.notify(NOTIFICATION_ID, notificationFor(connectionStatus))
                    }

                    if (connectionStatus == ConnectionStatus.None) {
                        Log.i(TAG, "Gone offline, scheduling bootstrap")
                        bootstrapTimer.schedule(BOOTSTRAP_INTERVAL_MS, BOOTSTRAP_INTERVAL_MS) {
                            Log.i(TAG, "Been offline for too long, bootstrapping")
                            tox.isBootstrapNeeded = true
                        }
                    } else {
                        Log.i(TAG, "Online, cancelling bootstrap")
                        bootstrapTimer.cancel()
                        bootstrapTimer = Timer()
                    }
                }
        }

        // "Tox only through a VPN": takes Tox off the network when the VPN goes and puts it back on
        // when it returns, for as long as this service lives.
        lifecycleScope.launch(Dispatchers.Default) { vpnEnforcer.keepEnforced() }
        lifecycleScope.launch(Dispatchers.Default) {
            vpnPolicy.paused.collect { paused ->
                vpnPaused = paused
                if (canPostNotifications) notifier.notify(NOTIFICATION_ID, notificationFor(connectionStatus))
            }
        }

        lifecycleScope.launch(Dispatchers.Default) {
            friendRequestManager.getAll()
                .filterNotNull()
                .flowWithLifecycle(lifecycle)
                .collect { friendRequests ->
                    val finishedFriendRequests = knownFriendRequests.minus(friendRequests.toSet())
                    finishedFriendRequests.forEach {
                        knownFriendRequests.remove(it)
                        notifier.cancel(it.publicKey.hashCode())
                    }
                    knownFriendRequests.addAll(friendRequests)
                }
        }

        lifecycleScope.launch {
            callManager.inCall.collect {
                if (it is CallState.InCall) {
                    if (!callManager.speakerphoneOn) {
                        proximityScreenOff.acquire()
                    }
                } else {
                    proximityScreenOff.release()
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        bootstrapTimer.cancel()
        if (::tox.isInitialized) tox.stop()
    }
}

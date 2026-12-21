package io.meshdriving.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.meshdriving.app.MainActivity
import io.meshdriving.app.MeshDrivingApp
import io.meshdriving.app.R
import io.meshdriving.app.ble.BleConnectionState
import io.meshdriving.app.ble.BlePermissions
import io.meshdriving.app.core.Fmt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while a companion is connected or a drive is being
 * recorded. All BLE, protocol and GPS work lives in [AppController]; this
 * service only owns the ongoing notification.
 */
class MeshForegroundService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var controller: AppController
    private var lastText: String? = null
    private var lastLocationType = false
    private var promoted = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        controller = (application as MeshDrivingApp).controller
        createChannel()
        val started = promote(location = false)
        if (!started) {
            stopSelf()
            return
        }
        scope.launch {
            combine(
                controller.bleState,
                controller.currentUplinkNode,
                controller.linkRssi,
                controller.repo.activeDrive,
                controller.clock,
            ) { ble, uplink, rssi, drive, _ ->
                val driveActive = drive != null
                val title: String
                val text: String
                when {
                    ble is BleConnectionState.Connected && driveActive -> {
                        title = "Connected · recording drive"
                        val d = drive!!
                        val link = rssi?.let { " · link ${Fmt.rssi(it)}" } ?: ""
                        text = "${Fmt.distance(d.distanceM)} · ${Fmt.duration(controller.clock.value - d.startedAt)}$link"
                    }
                    ble is BleConnectionState.Connected -> {
                        title = "Connected to companion"
                        val c = uplink?.let { node ->
                            val share = controller.uplink.value.current?.share
                            if (share != null) "${node.name} (${Fmt.percent(share)})" else node.name
                        }
                        val link = rssi?.let { "Link ${Fmt.rssi(it)}" } ?: "Link —"
                        text = if (c != null) "Last hop: $c · $link" else link
                    }
                    driveActive -> {
                        title = "Recording drive"
                        val d = drive!!
                        text = "${Fmt.distance(d.distanceM)} · ${Fmt.duration(controller.clock.value - d.startedAt)}"
                    }
                    ble is BleConnectionState.Connecting -> {
                        title = "Connecting…"
                        text = ble.step
                    }
                    else -> {
                        title = "Idle"
                        text = "No companion connected"
                    }
                }
                Triple(title, text, driveActive)
            }.collect { (title, text, driveActive) ->
                val bleNow = controller.bleState.value
                if (bleNow !is BleConnectionState.Connected && bleNow !is BleConnectionState.Connecting && !driveActive) {
                    // Restarted by the system after the session ended: nothing left to keep alive.
                    stopSelf()
                    return@collect
                }
                val loc = driveActive && controller.location.hasPermission()
                if (loc != lastLocationType) {
                    promote(location = loc)
                    lastText = null
                }
                val line = "$title · $text"
                if (line != lastText) {
                    lastText = line
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIF_ID, buildNotification(title, text))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!::controller.isInitialized) {
            controller = (application as MeshDrivingApp).controller
        }
        return if (promoted) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun promote(location: Boolean): Boolean {
        var type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else 0
        if (location && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && BlePermissions.hasLocationPermission(this)) {
            type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
        return try {
            ServiceCompat.startForeground(this, NOTIF_ID, buildNotification("MeshDriving", "Starting…"), type)
            lastLocationType = location && BlePermissions.hasLocationPermission(this)
            promoted = true
            true
        } catch (e: Exception) {
            // On Android 12+ a background restart may not be allowed to enter the foreground.
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Exception) { }
            false
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(CHANNEL_ID, "Active session", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Ongoing companion link and drive recording status"
                    setShowBadge(false)
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mesh)
            .setColor(ContextCompat.getColor(this, R.color.accent))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "meshdriving_session"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, MeshForegroundService::class.java))
            } catch (_: Exception) { }
        }

        fun stop(context: Context) {
            try {
                context.stopService(Intent(context, MeshForegroundService::class.java))
            } catch (_: Exception) { }
        }
    }
}

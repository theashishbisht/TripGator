package app.tripgator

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
import app.tripgator.ble.LinkState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps the app alive with the screen off; all the work lives in [RideController]. */
class RideService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val controller get() = (application as TripGatorApp).controller

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Ride", NotificationManager.IMPORTANCE_LOW))
        promote("Starting...")
        scope.launch {
            // Settings are included so that toggling the compass updates the service type straight away.
            combine(controller.link.state, controller.ride, controller.settings.flow) { l, r, _ -> l to r }.collect { (l, r) ->
                val text = when {
                    r.navigating -> "${r.status} - Pod: ${l.label}"
                    else -> "Pod: ${l.label}"
                }
                promote(text)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null && !controller.resumeFromService()) { stopSelf(); return START_NOT_STICKY }
        when (intent?.action) {
            ACTION_STOP -> controller.disable()
            ACTION_CONNECT -> if (controller.resumeFromService()) controller.link.connectNow()
            ACTION_REFRESH -> promote(null)
        }
        return START_STICKY
    }

    private var lastText = ""

    private fun promote(text: String?) {
        if (text != null) lastText = text
        // GPS keeps arriving with the screen off only if the service declares the location type.
        val needsLocation = controller.ride.value.navigating || controller.settings.value.compassWhenIdle
        val device = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        val location = if (Build.VERSION.SDK_INT >= 29 && needsLocation) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val notification = build(lastText)
        runCatching { ServiceCompat.startForeground(this, NOTIF_ID, notification, device or location) }
            // Android 14 refuses the location type when started from the background: keep the Pod link alive anyway.
            .onFailure { runCatching { ServiceCompat.startForeground(this, NOTIF_ID, notification, device) } }
    }

    private fun build(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun action(a: String, code: Int) = PendingIntent.getService(this, code, Intent(this, RideService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val b = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_pod)
            .setContentTitle("TripGator")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(0, "Stop", action(ACTION_STOP, 1))
        if (controller.link.state.value != LinkState.Connected) b.addAction(0, "Connect now", action(ACTION_CONNECT, 2))
        return b.build()
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val CHANNEL = "ride"
        private const val NOTIF_ID = 7
        const val ACTION_STOP = "stop"
        const val ACTION_CONNECT = "connect"
        const val ACTION_REFRESH = "refresh"

        /** Re-issue startForeground so the location type is added/removed when navigation starts/stops. */
        fun refresh(ctx: Context) {
            runCatching { ctx.startService(Intent(ctx, RideService::class.java).setAction(ACTION_REFRESH)) }
        }
    }
}

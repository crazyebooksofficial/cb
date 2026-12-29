package com.crazyebooks.admin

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Keeps the siren alive while the app is closed.
 *
 * This is a genuine data-sync foreground service: it polls the same Supabase rows the payment
 * console writes, once a minute, and posts the same alerts OrderAlerts posts. That polling is why
 * the service has to stay running, and it is why the declared type is dataSync - not a borrowed
 * type to get past Android 14.
 *
 * The ongoing notification is required by Android for this kind of service: low importance,
 * silent, and it says plainly what the service is doing.
 */
class OrderWatchService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = ongoingNotification()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }
        try {
            ServiceCompat.startForeground(this, NOTIF_ID, notification, type)
        } catch (_: Exception) {
            /* If Android refuses to promote us, the app still works; the scheduled worker keeps
               checking every 15 minutes instead. */
        }
        if (job == null) job = scope.launch { loop() }
        return START_STICKY
    }

    private suspend fun loop() {
        while (currentCoroutineContext().isActive) {
            try { tick() } catch (_: Exception) { }
            delay(POLL_MS)
        }
    }

    private suspend fun tick() {
        val store = SessionStore(this)
        if (!store.isLoggedIn() || !store.alertsEnabled) return
        val token = SupabaseApi.ensureFreshToken(store) ?: return
        val orders = SupabaseApi.fetchPurchases(token).getOrNull() ?: return
        OrderWatch.check(this, store, orders)
    }

    override fun onDestroy() {
        job?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_WATCH) != null) return
        val ch = NotificationChannel(
            CHANNEL_WATCH,
            "Order watcher",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Keeps the siren ready while the app is closed."
            setShowBadge(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun ongoingNotification(): Notification {
        createChannel()
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_WATCH)
            .setSmallIcon(R.drawable.ic_stat_order)
            .setContentTitle("Siren is on")
            .setContentText("Watching for new orders and payments.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(pi)
            .build()
    }

    companion object {
        const val NOTIF_ID = 4711
        private const val CHANNEL_WATCH = "ce_order_watch"
        private const val POLL_MS = 60_000L

        fun start(context: Context) {
            val intent = Intent(context, OrderWatchService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
            }
        }

        fun stop(context: Context) {
            try { context.stopService(Intent(context, OrderWatchService::class.java)) } catch (_: Exception) { }
        }
    }
}

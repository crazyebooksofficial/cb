package com.crazyebooks.admin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.text.DecimalFormat

class OrderMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private lateinit var store: SessionStore
    private lateinit var nm: NotificationManager
    private val priceFmt = DecimalFormat("#.##")

    companion object {
        const val CHANNEL_STATUS = "ce_admin_monitor_status"
        const val CHANNEL_ALERTS = "ce_admin_order_alerts"
        private const val STATUS_NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, OrderMonitorService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OrderMonitorService::class.java))
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = SessionStore(this)
        nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        createChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!store.isLoggedIn()) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(STATUS_NOTIF_ID, buildStatusNotification("Watching Crazy E-Books orders live"))
        if (pollJob == null || pollJob?.isActive != true) {
            pollJob = scope.launch {
                while (isActive && store.isLoggedIn() && store.alertsEnabled) {
                    checkForOrderChanges()
                    delay(12_000L)
                }
                stopSelf()
            }
        }
        return START_STICKY
    }

    private suspend fun checkForOrderChanges() {
        val token = SupabaseApi.ensureFreshToken(store) ?: return
        val res = SupabaseApi.fetchPurchases(token)
        val orders = res.getOrNull() ?: return
        val seen = store.getSeenStatuses()
        val firstSeed = !store.seeded

        var changed = false
        for (o in orders) {
            val sig = "${o.paymentStatus}|${o.orderStatus}"
            val prev = seen[o.purchaseId]
            if (firstSeed) {
                seen[o.purchaseId] = sig
                changed = true
                continue
            }
            if (prev == null) {
                seen[o.purchaseId] = sig
                changed = true
                val amt = priceFmt.format(o.price)
                if (o.paymentStatus.equals("Paid", ignoreCase = true)) {
                    postAlert(
                        o.purchaseId.hashCode(),
                        "Payment Received: ₹$amt",
                        "Order #${o.purchaseId} · ${o.bookTitle} (${o.customerName})"
                    )
                } else {
                    postAlert(
                        o.purchaseId.hashCode(),
                        "New Order: ₹$amt",
                        "Order #${o.purchaseId} · ${o.bookTitle} (${o.customerName})"
                    )
                }
            } else if (prev != sig) {
                val wasPaid = prev.startsWith("Paid|", ignoreCase = true)
                val nowPaid = o.paymentStatus.equals("Paid", ignoreCase = true)
                seen[o.purchaseId] = sig
                changed = true
                if (!wasPaid && nowPaid) {
                    val amt = priceFmt.format(o.price)
                    postAlert(
                        o.purchaseId.hashCode() + 7,
                        "Payment Received: ₹$amt",
                        "Order #${o.purchaseId} verified · ${o.bookTitle} (${o.customerName})"
                    )
                }
            }
        }
        if (changed) {
            // Keep seen map bounded to latest 300 orders
            if (seen.size > 300) {
                val keep = orders.map { it.purchaseId }.toSet()
                val trimmed = seen.filterKeys { it in keep }
                store.saveSeenStatuses(trimmed)
            } else {
                store.saveSeenStatuses(seen)
            }
        }
    }

    private fun createChannels() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val statusCh = NotificationChannel(
                CHANNEL_STATUS,
                "Live Order Monitor",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps instant order alerts active in the background."
            }
            val alertCh = NotificationChannel(
                CHANNEL_ALERTS,
                "Orders & Payments",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Instant alerts for new orders and received payments."
                enableVibration(true)
            }
            nm.createNotificationChannel(statusCh)
            nm.createNotificationChannel(alertCh)
        }
    }

    private fun buildStatusNotification(text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_order)
            .setContentTitle("Crazy E-Books Admin")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(pi)
            .build()
    }

    private fun postAlert(id: Int, title: String, text: String) {
        val pi = PendingIntent.getActivity(
            this, id,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(this, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_order)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        nm.notify(id, n)
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

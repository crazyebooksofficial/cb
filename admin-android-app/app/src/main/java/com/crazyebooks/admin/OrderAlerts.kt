package com.crazyebooks.admin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Order alerts without a foreground service.
 *
 * There is no persistent notification any more: WorkManager wakes the app on a schedule, checks
 * the same Supabase rows the payment console writes, and posts a normal alert notification when
 * something new is paid or a new order lands. Nothing is shown while it is idle.
 *
 * CePush below is the hook a push service (FCM) calls: when a real push arrives it runs the same
 * check immediately, so alerts are instant again without any background service.
 */
object OrderAlerts {

    const val CHANNEL_ALERTS = "ce_orders_alerts_v2"
    private const val WORK_NAME = "ce_order_check"

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<OrderCheckWorker>(15, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    /** Run one check right now (after a push, or when the app comes to the front). */
    fun checkNow(context: Context) {
        val request = androidx.work.OneTimeWorkRequestBuilder<OrderCheckWorker>().build()
        WorkManager.getInstance(context).enqueue(request)
    }

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ALERTS,
            "Orders & Payments",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Alerts for new orders and received payments."
            enableVibration(true)
            val clip = Uri.parse("android.resource://" + context.packageName + "/" + R.raw.siren)
            setSound(
                clip,
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_ALARM)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(ch)
    }

    fun post(context: Context, id: Int, title: String, text: String, silent: Boolean = false) {
        createChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val pi = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_order)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setSilent(silent)
            .setContentIntent(pi)
            .build()
        nm.notify(id, n)
    }
}

/**
 * Push hook. A push service (FCM) hands the message data here; anything that means "orders may
 * have changed" runs a check straight away instead of waiting for the next scheduled one.
 */
object CePush {
    fun onMessage(context: Context, data: Map<String, String>) {
        if (data["type"] in setOf("order", "payment", "order_update", "payment_update")) {
            OrderAlerts.checkNow(context)
        }
    }
}

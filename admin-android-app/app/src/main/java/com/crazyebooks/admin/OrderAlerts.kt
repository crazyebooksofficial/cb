package com.crazyebooks.admin

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * High-priority payment & order notifications.
 * Channel ID bumped to v5 so upgraded installs always receive IMPORTANCE_HIGH + USAGE_ALARM + the
 * cash-register alert (a notification channel's sound cannot be changed once it exists).
 */
object OrderAlerts {

    const val CHANNEL_ALERTS = "ce_orders_alerts_v5"
    const val EXTRA_PURCHASE_ID = "ce_purchase_id"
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
        OrderAlarmReceiver.scheduleNext(context)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        OrderAlarmReceiver.cancel(context)
    }

    fun checkNow(context: Context) {
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<OrderCheckWorker>().build())
    }

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val ch = NotificationChannel(
            CHANNEL_ALERTS,
            "Instant Orders & Payments",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Instant high-priority cash-register alerts for new orders and received payments."
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 450, 180, 450, 180, 600)
            enableLights(true)
            lockscreenVisibility = NotificationCompat.VISIBILITY_PUBLIC
            try { setBypassDnd(true) } catch (_: Exception) { }
            val clip = Uri.parse("android.resource://" + context.packageName + "/" + R.raw.cash_register)
            setSound(
                clip,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
        }
        nm.createNotificationChannel(ch)
    }

    fun post(context: Context, id: Int, title: String, text: String, silent: Boolean = false, purchaseId: String? = null) {
        createChannel(context)
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        val pi = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                /* Tapping the alert opens the console on that order. */
                if (!purchaseId.isNullOrBlank()) putExtra(EXTRA_PURCHASE_ID, purchaseId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val soundUri = Uri.parse("android.resource://" + context.packageName + "/" + R.raw.cash_register)
        val builder = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_ce)
            .setLargeIcon(android.graphics.BitmapFactory.decodeResource(context.resources, R.drawable.ce_logo_admin))
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setAutoCancel(true)
            .setSilent(silent)
            .setContentIntent(pi)
        if (!silent) {
            builder.setSound(soundUri)
            builder.setVibrate(longArrayOf(0, 450, 180, 450, 180, 600))
        }
        nm.notify(id, builder.build())
    }
}

object CePush {
    fun onMessage(context: Context, data: Map<String, String>) {
        if (data["type"] in setOf("order", "payment", "order_update", "payment_update")) {
            OrderAlerts.checkNow(context)
        }
    }
}

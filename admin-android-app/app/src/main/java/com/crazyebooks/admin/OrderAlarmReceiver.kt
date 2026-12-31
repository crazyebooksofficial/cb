package com.crazyebooks.admin

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Doze-safe heartbeat receiver. Fires via AlarmManager.setAndAllowWhileIdle every 2 minutes
 * so aggressive OEM Doze modes cannot stall payment notifications into delayed batches.
 */
class OrderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appCtx = context.applicationContext
        // 1.6.7: re-arm before anything can return early. The old order meant one heartbeat that
        // landed while logged out or with alerts paused killed the chain for good.
        scheduleNext(appCtx)

        val store = SessionStore(appCtx)
        if (!store.isLoggedIn() || !store.alertsEnabled) return
        // Ensure the Realtime WebSocket service is alive
        OrderWatchService.start(appCtx)

        val pending = goAsync()
        val pm = appCtx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CrazyEBooks:AlarmCheck")
        try { wl?.acquire(10_000L) } catch (_: Exception) { }

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val token = SupabaseApi.ensureFreshToken(store) ?: return@launch
                val orders = SupabaseApi.fetchPurchases(token).getOrNull() ?: return@launch
                OrderWatch.check(appCtx, store, orders)
            } catch (_: Exception) {
            } finally {
                try { if (wl?.isHeld == true) wl.release() } catch (_: Exception) { }
                try { pending.finish() } catch (_: Exception) { }
            }
        }
    }

    companion object {
        private const val REQ_CODE = 4712
        private const val INTERVAL_MS = 2 * 60 * 1000L

        fun scheduleNext(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, OrderAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, REQ_CODE, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val triggerAt = System.currentTimeMillis() + INTERVAL_MS
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                } else {
                    am.set(AlarmManager.RTC_WAKEUP, triggerAt, pi)
                }
            } catch (_: Exception) {
            }
        }

        fun cancel(context: Context) {
            val am = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, OrderAlarmReceiver::class.java)
            val pi = PendingIntent.getBroadcast(
                context, REQ_CODE, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE
            ) ?: return
            try { am.cancel(pi) } catch (_: Exception) { }
        }
    }
}

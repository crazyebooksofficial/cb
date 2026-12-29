package com.crazyebooks.admin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val store = SessionStore(context)
            if (store.isLoggedIn() && store.alertsEnabled) {
                // The foreground service is what keeps the siren able to ring with the app closed.
                // The scheduled worker stays as the fallback if Android refuses to promote it.
                OrderWatchService.start(context)
                OrderAlerts.schedule(context)
                OrderAlarmReceiver.scheduleNext(context)
            }
        }
    }
}

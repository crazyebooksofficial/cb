package com.crazyebooks.admin

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val store = SessionStore(context)
            if (store.isLoggedIn() && store.alertsEnabled) {
                // WorkManager, not a foreground service: nothing stays running and nothing is
                // pinned to the notification shade.
                OrderAlerts.schedule(context)
            }
        }
    }
}

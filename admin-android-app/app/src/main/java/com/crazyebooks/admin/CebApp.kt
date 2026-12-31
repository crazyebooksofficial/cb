package com.crazyebooks.admin

import android.app.Application

class CebApp : Application() {
    override fun onCreate() {
        super.onCreate()
        /* The saved light/dark choice is applied before any activity is created, so there is no
           flash of the wrong theme and no recreate loop. */
        val saved = getSharedPreferences("ce_ui", MODE_PRIVATE).getString("theme", "dark")
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (saved == "light") androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        )
        CrashReporter.install(this)
        /* 1.6.7: a push that arrives before any local alert would land on Android's fallback
           channel. Create the real one at startup. */
        try { OrderAlerts.createChannel(this) } catch (_: Throwable) { }
        /* Clear the "Payment Alerts Active" notification older builds left behind. */
        try {
            (getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager)?.cancel(4711)
        } catch (_: Throwable) {
        }
    }
}

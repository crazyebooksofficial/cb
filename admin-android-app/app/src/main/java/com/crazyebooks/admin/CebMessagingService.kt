package com.crazyebooks.admin

import android.content.Context
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * 1.6.7: push delivery through Google Play Services.
 *
 * A notification message is drawn by the system, so it arrives even when this app has been swiped
 * out of recents - which is exactly the case the 2 minute alarm could not cover. The service itself
 * only has two jobs: keep the device token in Supabase, and draw the alert when the console is on
 * screen (the system leaves that to the app in the foreground).
 */
class CebMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        if (token.isBlank()) return
        saveToken(this, token)
        pushToken(this, token)
    }

    override fun onMessageReceived(message: RemoteMessage) {
        val data = message.data
        val title = message.notification?.title ?: data["title"] ?: return
        val body = message.notification?.body ?: data["body"] ?: ""
        if (data["ce_silent"] == "1") return
        val store = SessionStore(this)
        if (!store.alertsEnabled) return
        val id = (data["purchase_id"] ?: message.messageId ?: title).hashCode()
        OrderAlerts.post(this, id, title, body, silent = store.isAppForegroundNow())
    }

    companion object {
        private const val PREFS = "ce_push"

        fun saveToken(context: Context, token: String) {
            context.applicationContext
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("fcm_token", token).apply()
        }

        fun storedToken(context: Context): String =
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString("fcm_token", "").orEmpty()

        /** Called on start and on every resume: makes sure Supabase has the current token. */
        fun sync(context: Context) {
            val app = context.applicationContext
            val known = storedToken(app)
            if (known.isNotBlank()) {
                pushToken(app, known)
                return
            }
            try {
                FirebaseMessaging.getInstance().token.addOnSuccessListener { token ->
                    if (!token.isNullOrBlank()) {
                        saveToken(app, token)
                        pushToken(app, token)
                    }
                }
            } catch (_: Throwable) {
            }
        }

        private fun pushToken(context: Context, token: String) {
            val app = context.applicationContext
            val store = SessionStore(app)
            if (!store.isLoggedIn() || !store.alertsEnabled) return
            val version = try {
                app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val access = SupabaseApi.ensureFreshToken(store) ?: return@launch
                    SupabaseApi.upsertDeviceToken(access, token, version)
                } catch (_: Throwable) {
                }
            }
        }
    }
}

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
        OrderAlerts.post(this, id, title, body, silent = store.isAppForegroundNow(), purchaseId = data["purchase_id"])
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

        /** 1.6.9: the app now says out loud what happened to the push token, instead of failing silently. */
        fun note(context: Context, status: String) {
            context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString("push_status", status).apply()
        }

        /** 1.7.0: the outcome of every sync attempt goes to the server, so it can be read without
            a screenshot. It never throws and never blocks: a failed report changes nothing. */
        private fun report(context: Context, status: String) {
            note(context, status)
            try {
                val app = context.applicationContext
                val store = SessionStore(app)
                if (!store.isLoggedIn()) return
                val version = try {
                    app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
                } catch (_: Throwable) { "" }
                val deviceId = try {
                    android.provider.Settings.Secure.getString(
                        app.contentResolver, android.provider.Settings.Secure.ANDROID_ID
                    ).orEmpty()
                } catch (_: Throwable) { "" }
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        val access = SupabaseApi.ensureFreshToken(store) ?: return@launch
                        SupabaseApi.upsertPushDiagnostic(
                            access, deviceId.ifBlank { "unknown" }, version, status
                        )
                    } catch (_: Throwable) { }
                }
            } catch (_: Throwable) { }
        }

        fun statusText(context: Context): String {
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val st = p.getString("push_status", "").orEmpty()
            val tok = p.getString("fcm_token", "").orEmpty()
            val tail = if (tok.length >= 6) tok.takeLast(6) else ""
            return when {
                st.isNotBlank() -> st + (if (tail.isNotBlank()) " · token …" + tail else "")
                tok.isNotBlank() -> "token …" + tail + ", not confirmed by the server yet"
                else -> "no token yet"
            }
        }

        /** Called on start and on every resume: makes sure Supabase has the current token. */
        fun sync(context: Context) {
            val app = context.applicationContext
            val known = storedToken(app)
            if (known.isNotBlank()) {
                pushToken(app, known)
                return
            }
            try {
                FirebaseMessaging.getInstance().token
                    .addOnSuccessListener { token ->
                        if (!token.isNullOrBlank()) {
                            saveToken(app, token)
                            pushToken(app, token)
                        } else {
                            report(app, "Firebase returned an empty token")
                        }
                    }
                    .addOnFailureListener { e ->
                        report(app, "token failed: " + (e.message ?: e.javaClass.simpleName))
                    }
            } catch (e: Throwable) {
                report(app, "token failed: " + (e.message ?: "unknown"))
            }
        }

        private fun pushToken(context: Context, token: String) {
            val app = context.applicationContext
            val store = SessionStore(app)
            if (!store.isLoggedIn()) { report(app, "not logged in, token not sent"); return }
            if (!store.alertsEnabled) { report(app, "alerts switch is off, token not sent"); return }
            val version = try {
                app.packageManager.getPackageInfo(app.packageName, 0).versionName.orEmpty()
            } catch (_: Throwable) {
                ""
            }
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    val access = SupabaseApi.ensureFreshToken(store)
                    if (access == null) { report(app, "session expired, token not sent"); return@launch }
                    val ok = SupabaseApi.upsertDeviceToken(access, token, version)
                    report(app, if (ok) "registered with the server" else "server rejected the token")
                } catch (_: Throwable) {
                }
            }
        }
    }
}

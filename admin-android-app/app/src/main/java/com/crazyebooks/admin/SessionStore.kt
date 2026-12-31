package com.crazyebooks.admin

import android.content.Context
import org.json.JSONObject

class SessionStore(context: Context) {
    private val prefs = context.getSharedPreferences("ce_admin_session", Context.MODE_PRIVATE)

    var accessToken: String?
        get() = prefs.getString("access_token", null)
        set(v) = prefs.edit().putString("access_token", v).apply()

    var refreshToken: String?
        get() = prefs.getString("refresh_token", null)
        set(v) = prefs.edit().putString("refresh_token", v).apply()

    var email: String?
        get() = prefs.getString("email", null)
        set(v) = prefs.edit().putString("email", v).apply()

    var expiresAtMs: Long
        get() = prefs.getLong("expires_at_ms", 0L)
        set(v) = prefs.edit().putLong("expires_at_ms", v).apply()

    /** The siren switch in the header. On by default, like the old always-ring behaviour. */
    var sirenEnabled: Boolean
        get() = prefs.getBoolean("siren_enabled", true)
        set(v) = prefs.edit().putBoolean("siren_enabled", v).apply()

    /** True while the console is on screen, so a background notification does not also ring. */
    var appInForeground: Boolean
        get() = prefs.getBoolean("app_foreground", false)
        set(v) = prefs.edit()
            .putBoolean("app_foreground", v)
            .putLong("app_foreground_at", System.currentTimeMillis())
            .apply()

    /**
     * 1.6.7: the on-screen flag is only trusted for 90 seconds. If the process is killed while the
     * console is open, onPause never runs and the stored flag stayed true forever, so every later
     * alert was posted silent.
     */
    fun isAppForegroundNow(): Boolean {
        if (!prefs.getBoolean("app_foreground", false)) return false
        val at = prefs.getLong("app_foreground_at", 0L)
        return at > 0L && System.currentTimeMillis() - at < 90_000L
    }

    var alertsEnabled: Boolean
        get() = prefs.getBoolean("alerts_enabled", true)
        set(v) = prefs.edit().putBoolean("alerts_enabled", v).apply()

    var seeded: Boolean
        get() = prefs.getBoolean("orders_seeded", false)
        set(v) = prefs.edit().putBoolean("orders_seeded", v).apply()

    /** 1.8.1: the alert walkthrough runs once per install, and the OEM auto-start page once. */
    var setupSeen: Boolean
        get() = prefs.getBoolean("setup_seen", false)
        set(v) = prefs.edit().putBoolean("setup_seen", v).apply()

    var autoStartDone: Boolean
        get() = prefs.getBoolean("autostart_done", false)
        set(v) = prefs.edit().putBoolean("autostart_done", v).apply()

    fun isLoggedIn(): Boolean =
        !accessToken.isNullOrBlank() && email.equals(SupabaseApi.ADMIN_EMAIL, ignoreCase = true)

    fun saveAuth(token: String, refresh: String, userEmail: String, expiresInSec: Long) {
        prefs.edit()
            .putString("access_token", token)
            .putString("refresh_token", refresh)
            .putString("email", userEmail.lowercase().trim())
            .putLong("expires_at_ms", System.currentTimeMillis() + (expiresInSec - 60).coerceAtLeast(60) * 1000L)
            .apply()
    }

    fun getSeenStatuses(): MutableMap<String, String> {
        val raw = prefs.getString("seen_order_statuses", null) ?: return mutableMapOf()
        return try {
            val obj = JSONObject(raw)
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                map[k] = obj.optString(k, "")
            }
            map
        } catch (_: Exception) {
            mutableMapOf()
        }
    }

    fun saveSeenStatuses(map: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        prefs.edit().putString("seen_order_statuses", obj.toString()).putBoolean("orders_seeded", true).apply()
    }

    /** Privacy blur: hides the account email and the buyer's WA digits on screen. */
    var privacyBlur: Boolean
        get() = prefs.getBoolean("privacy_blur", false)
        set(v) = prefs.edit().putBoolean("privacy_blur", v).apply()

    /** App lock gate (PIN). */
    var lockEnabled: Boolean
        get() = prefs.getBoolean("app_lock_enabled", false)
        set(v) = prefs.edit().putBoolean("app_lock_enabled", v).apply()

    var lockPinHash: String?
        get() = prefs.getString("app_lock_pin", null)
        set(v) = prefs.edit().putString("app_lock_pin", v).apply()

    /** Last successful Supabase sync, for the ingest health pill. */
    var lastSyncMs: Long
        get() = prefs.getLong("last_sync_ms", 0L)
        set(v) = prefs.edit().putLong("last_sync_ms", v).apply()

    fun clear() {
        prefs.edit().clear().apply()
    }
}

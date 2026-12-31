package com.crazyebooks.admin

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reliable near-instant payment & order alert engine:
 *  1) Persistent Supabase Realtime WebSocket (<1s push for INSERT/UPDATE on purchases & sales_log)
 *  2) Automatic reconnect on socket drop or network change (ConnectivityManager.NetworkCallback)
 *  3) 20s safety HTTP poll with short (max 6s) partial WakeLock only while fetching
 *  4) Doze-safe AlarmManager heartbeat (OrderAlarmReceiver) keeps delivery alive in deep sleep
 */
class OrderWatchService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null
    private var hbJob: Job? = null
    private var reconnectJob: Job? = null
    private var ws: WebSocket? = null
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private val refSeq = AtomicInteger(1)
    private var backoffMs = 2_000L

    private val wsClient by lazy {
        OkHttpClient.Builder()
            .pingInterval(20, TimeUnit.SECONDS)
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        /* 1.8.4: a real foreground service again. Android keeps a process that shows a foreground
           notification alive when the app is swiped out of Recents, which is exactly the moment the
           alert matters. The notification is low importance, silent and permanent, and it never
           looks like an order: it only says the watcher is running. */
        try {
            createChannel()
            startForeground(NOTIF_ID, buildWatcherNotification())
        } catch (_: Throwable) { }
        OrderAlarmReceiver.scheduleNext(this)
        registerNetworkCallback()
        connectRealtime()
        if (pollJob == null) pollJob = scope.launch { pollLoop() }
        if (hbJob == null) hbJob = scope.launch { heartbeatLoop() }
        return START_STICKY
    }

    private suspend fun pollLoop() {
        while (currentCoroutineContext().isActive) {
            try { tick() } catch (_: Exception) { }
            delay(POLL_MS)
        }
    }

    private suspend fun heartbeatLoop() {
        while (currentCoroutineContext().isActive) {
            delay(25_000L)
            try {
                val activeWs = ws
                if (activeWs != null && isLiveConnected) {
                    val hb = JSONObject()
                        .put("topic", "phoenix")
                        .put("event", "heartbeat")
                        .put("payload", JSONObject())
                        .put("ref", refSeq.getAndIncrement().toString())
                    activeWs.send(hb.toString())
                } else {
                    connectRealtime()
                }
            } catch (_: Exception) {
            }
        }
    }

    private suspend fun tick() {
        val store = SessionStore(this)
        if (!store.isLoggedIn() || !store.alertsEnabled) return
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CrazyEBooks:OrderPoll")
        try { wl?.acquire(6_000L) } catch (_: Exception) { }
        try {
            val token = SupabaseApi.ensureFreshToken(store) ?: return
            val orders = SupabaseApi.fetchPurchases(token).getOrNull() ?: return
            OrderWatch.check(this, store, orders)
        } finally {
            try { if (wl?.isHeld == true) wl.release() } catch (_: Exception) { }
        }
    }

    private fun connectRealtime() {
        if (ws != null) return
        val store = SessionStore(this)
        if (!store.isLoggedIn() || !store.alertsEnabled) return
        scope.launch {
            if (ws != null) return@launch
            val token = SupabaseApi.ensureFreshToken(store) ?: run {
                scheduleReconnect()
                return@launch
            }
            val wsUrl = SupabaseApi.SUPABASE_URL.replace("https://", "wss://") +
                "/realtime/v1/websocket?apikey=${SupabaseApi.SUPABASE_ANON_KEY}&vsn=1.0.0"
            val req = Request.Builder().url(wsUrl).build()
            ws = wsClient.newWebSocket(req, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    isLiveConnected = true
                    backoffMs = 2_000L
                    /* status is shown in the app, not in a notification */
                    val joinPurchases = JSONObject()
                        .put("topic", "realtime:public:purchases")
                        .put("event", "phx_join")
                        .put("ref", refSeq.getAndIncrement().toString())
                        .put("payload", JSONObject().apply {
                            put("config", JSONObject().apply {
                                put("postgres_changes", JSONArray().put(
                                    JSONObject()
                                        .put("event", "*")
                                        .put("schema", "public")
                                        .put("table", "purchases")
                                ))
                            })
                            put("access_token", token)
                        })
                    webSocket.send(joinPurchases.toString())
                    val joinSales = JSONObject()
                        .put("topic", "realtime:public:sales_log")
                        .put("event", "phx_join")
                        .put("ref", refSeq.getAndIncrement().toString())
                        .put("payload", JSONObject().apply {
                            put("config", JSONObject().apply {
                                put("postgres_changes", JSONArray().put(
                                    JSONObject()
                                        .put("event", "*")
                                        .put("schema", "public")
                                        .put("table", "sales_log")
                                ))
                            })
                            put("access_token", token)
                        })
                    webSocket.send(joinSales.toString())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val obj = JSONObject(text)
                        if (obj.optString("event") != "postgres_changes") return
                        // Trigger an authoritative quick check immediately (<1s alert via shared OrderWatch rules)
                        scope.launch {
                            try { tick() } catch (_: Exception) { }
                        }
                    } catch (_: Exception) {
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    isLiveConnected = false
                    if (ws === webSocket) ws = null
                    /* status is shown in the app, not in a notification */
                    scheduleReconnect()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    isLiveConnected = false
                    if (ws === webSocket) ws = null
                    scheduleReconnect()
                }
            })
        }
    }

    private fun scheduleReconnect() {
        reconnectJob?.cancel()
        val wait = backoffMs
        backoffMs = (backoffMs * 2).coerceAtMost(30_000L)
        reconnectJob = scope.launch {
            delay(wait)
            connectRealtime()
        }
    }

    private fun registerNetworkCallback() {
        if (netCb != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                backoffMs = 2_000L
                scope.launch {
                    connectRealtime()
                    try { tick() } catch (_: Exception) { }
                }
            }
        }
        try {
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            cm.registerNetworkCallback(req, cb)
            netCb = cb
        } catch (_: Exception) {
        }
    }

    
    override fun onDestroy() {
        isLiveConnected = false
        try { netCb?.let { (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(it) } } catch (_: Exception) { }
        netCb = null
        try { ws?.close(1000, "stopped") } catch (_: Exception) { }
        ws = null
        reconnectJob?.cancel()
        hbJob?.cancel()
        pollJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun buildWatcherNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_WATCH)
            .setSmallIcon(R.drawable.ic_stat_order)
            .setContentTitle("Watching orders live")
            .setContentText("Alerts on")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setShowWhen(false)
            .setSilent(true)
            .setContentIntent(open)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_WATCH) != null) return
        /* 1.8.5: the quietest a foreground service is allowed to be. IMPORTANCE_MIN keeps it out
           of the status bar, silent, with no badge - Android still requires the service to show
           something, and the user can hide it entirely on Android 13+ from the notification itself. */
        val ch = NotificationChannel(
            CHANNEL_WATCH,
            "Live Order Watcher",
            NotificationManager.IMPORTANCE_MIN
        ).apply {
            description = "Keeps the instant payment alert stream connected."
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            lockscreenVisibility = Notification.VISIBILITY_SECRET
        }
        nm.createNotificationChannel(ch)
    }

    
    companion object {
        const val NOTIF_ID = 4711
        private const val CHANNEL_WATCH = "ce_order_watch_min"
        private const val POLL_MS = 15_000L
        @Volatile var isLiveConnected: Boolean = false

        fun start(context: Context) {
            val intent = Intent(context, OrderWatchService::class.java)
            try {
                /* 1.8.4: startForegroundService on Oreo and later. A plain startService from the
                   background is refused there, which is why the watcher used to die with the app. */
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                try { context.startService(intent) } catch (_: Exception) { }
            }
        }

        fun stop(context: Context) {
            isLiveConnected = false
            try { context.stopService(Intent(context, OrderWatchService::class.java)) } catch (_: Exception) { }
        }
    }
}

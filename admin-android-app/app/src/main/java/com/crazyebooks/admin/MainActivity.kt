package com.crazyebooks.admin

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.chip.ChipGroup
import kotlinx.coroutines.launch
import java.text.DecimalFormat

class MainActivity : AppCompatActivity() {

    private lateinit var store: SessionStore
    private lateinit var adapter: OrdersAdapter
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var tvEmpty: TextView
    private lateinit var tvGwActiveLabel: TextView
    private lateinit var tvGwSource: TextView
    private lateinit var tvAlertLiveState: TextView
    private lateinit var btnGwFamPay: Button
    private lateinit var btnGwNavi: Button
    private lateinit var btnToggleAlerts: Button
    private lateinit var tvStatTotal: TextView
    private lateinit var tvStatPending: TextView
    private lateinit var tvStatPaid: TextView
    private lateinit var tvStatRevenue: TextView

    private val ordersChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val shouldRing = intent?.getBooleanExtra(OrderWatch.EXTRA_RING, false) == true
            if (shouldRing && store.alertsEnabled && store.sirenEnabled) {
                startSiren()
            }
            paintAlertLiveState()
            refreshAll(silentRefresh = true)
        }
    }
    private var receiverRegistered = false
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            paintAlertLiveState()
            statusHandler.postDelayed(this, 5_000L)
        }
    }

    private var allOrders: List<PurchaseOrder> = emptyList()
    private var currentFilter: String = "All"
    private var currentConfig = PaymentConfig("fampay", "8887514125@fam", "Crazy E-Book", "default")
    private val fmt = DecimalFormat("#.##")
    private lateinit var tvLifetime: android.widget.TextView
    private var toneGen: ToneGenerator? = null
    private var sirenPlayer: MediaPlayer? = null
    private var sirenHandler: Handler? = null
    private var sirenRun: Runnable? = null

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            OrderAlerts.schedule(this)
            if (store.alertsEnabled) OrderWatchService.start(this)
            toast("Siren ready: alerts are on")
        } else {
            /* A refusal is not an error: the console keeps working, the in-app siren keeps
               working, and we say plainly what is missing instead of switching everything off. */
            toast("Siren needs notification permission. Turn it on in Settings > Apps > Crazy E-Books Admin > Notifications.")
        }
        paintAlertsButton()
    }

    private fun notificationsAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    /** Straight to this app's notification settings, where the switch actually lives. */
    private fun openNotificationSettings() {
        try {
            startActivity(
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            )
        } catch (_: Exception) {
            toast("Open Settings > Apps > Crazy E-Books Admin > Notifications")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val savedTheme = getSharedPreferences("ce_ui", MODE_PRIVATE).getString("theme", "dark")
        val wantNight = savedTheme != "light"
        val nowNight = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        if (wantNight != nowNight) {
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                if (wantNight) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            )
        }
        super.onCreate(savedInstanceState)
        store = SessionStore(this)
        if (!store.isLoggedIn()) {
            goLogin()
            return
        }
        setContentView(R.layout.activity_main)

        val tvSubtitle = findViewById<TextView>(R.id.tvAdminSubtitle)
        tvSubtitle.text = store.email ?: SupabaseApi.ADMIN_EMAIL

        btnToggleAlerts = findViewById(R.id.btnToggleAlerts)
        val btnRefresh = findViewById<Button>(R.id.btnRefresh)
        val btnThemeToggle = findViewById<com.google.android.material.button.MaterialButton>(R.id.btnThemeToggle)
        tvLifetime = findViewById(R.id.tvLifetime)
        val swSiren = findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swSiren)
        val ivLogo = findViewById<android.widget.ImageView>(R.id.ivLogo)
        tvGwActiveLabel = findViewById(R.id.tvGwActiveLabel)
        tvGwSource = findViewById(R.id.tvGwSource)
        tvAlertLiveState = findViewById(R.id.tvAlertLiveState)
        tvAlertLiveState.setOnClickListener {
            if (!isIgnoringBatteryOptimizations()) {
                requestBatteryExemption()
            } else {
                paintAlertLiveState()
                toast(if (OrderWatchService.isLiveConnected) "Realtime WebSocket connected · Battery unrestricted" else "Syncing every 20s + 2m Doze heartbeat")
            }
        }
        btnGwFamPay = findViewById(R.id.btnGwFamPay)
        btnGwNavi = findViewById(R.id.btnGwNavi)
        tvStatTotal = findViewById(R.id.tvStatTotal)
        tvStatPending = findViewById(R.id.tvStatPending)
        tvStatPaid = findViewById(R.id.tvStatPaid)
        tvStatRevenue = findViewById(R.id.tvStatRevenue)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        tvEmpty = findViewById(R.id.tvEmpty)
        val rvOrders = findViewById<RecyclerView>(R.id.rvOrders)
        val chipGroup = findViewById<ChipGroup>(R.id.chipGroupFilter)

        adapter = OrdersAdapter { order, action -> handleOrderAction(order, action) }
        rvOrders.layoutManager = LinearLayoutManager(this)
        rvOrders.adapter = adapter

        swipeRefresh.setColorSchemeColors(0xFF7FD3E0.toInt(), 0xFF10B981.toInt())
        swipeRefresh.setProgressBackgroundColorSchemeColor(0xFF171F46.toInt())
        swipeRefresh.setOnRefreshListener { refreshAll() }
        wireRefreshStrip()

        btnRefresh.setOnClickListener { refreshAll() }
        btnThemeToggle.setOnClickListener { toggleTheme() }
        val nightNow = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        btnThemeToggle.setIconResource(if (nightNow) R.drawable.ic_sun else R.drawable.ic_moon)

        swSiren.isChecked = store.sirenEnabled
        paintSirenSwitch(swSiren)
        swSiren.setOnCheckedChangeListener { _, on ->
            store.sirenEnabled = on
            paintSirenSwitch(swSiren)
            if (!on) stopSiren()
            toast(if (on) "Siren on" else "Siren off")
        }
        /* Long press on the same switch plays the test siren. */
        swSiren.setOnLongClickListener {
            toast("Siren test")
            startSiren()
            true
        }

        ivLogo.setOnLongClickListener { showAccountSheet(); true }
        btnToggleAlerts.setOnClickListener {
            if (!notificationsAllowed()) {
                /* Nothing to toggle until the permission is on: say so and open the switch. */
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openNotificationSettings()
                }
                return@setOnClickListener
            }
            store.alertsEnabled = !store.alertsEnabled
            paintAlertsButton()
            if (store.alertsEnabled) {
                ensureNotificationAndStartMonitor()
                OrderWatchService.start(this)
                toast("Order alerts on")
            } else {
                OrderAlerts.cancel(this)
                OrderWatchService.stop(this)
                toast("Order alerts paused")
            }
        }

        btnGwFamPay.setOnClickListener { switchGateway("fampay") }
        btnGwNavi.setOnClickListener { switchGateway("fampay") }

        chipGroup.setOnCheckedStateChangeListener { _, checkedIds ->
            currentFilter = when (checkedIds.firstOrNull()) {
                R.id.chipPending -> "Pending"
                R.id.chipPaid -> "Paid"
                R.id.chipDelivered -> "Delivered"
                R.id.chipRejected -> "Rejected"
                else -> "All"
            }
            applyFilter()
        }

        listOf(
            R.id.navAll to "All", R.id.navPending to "Pending", R.id.navPaid to "Paid",
            R.id.navDelivered to "Delivered", R.id.navRejected to "Rejected"
        ).forEach { (id, name) -> findViewById<android.view.View>(id).setOnClickListener { pickFilter(name) } }
        pickFilter("All")

        paintAlertsButton()
        paintGateway()
        paintAlertLiveState()
        ensureNotificationAndStartMonitor()
        if (store.alertsEnabled && notificationsAllowed()) {
            OrderWatchService.start(this)
            OrderAlarmReceiver.scheduleNext(this)
        }
        refreshAll()
    }

    /**
     * Bottom strip: swipe up on it (or tap it) to refresh. The list keeps its own
     * pull-down, so the two gestures never fight each other.
     */
    /** The cash-register cha-ching, about 1.6 s, played once per event: no loop, no long tail. */
    private fun startSiren() {
        stopSiren()
        try {
            val player = MediaPlayer.create(this, R.raw.cash_register) ?: throw IllegalStateException("no clip")
            player.isLooping = false
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            player.setVolume(1f, 1f)
            player.setOnCompletionListener { stopSiren() }
            player.start()
            sirenPlayer = player
            val handler = Handler(Looper.getMainLooper())
            sirenHandler = handler
            val stop = Runnable { stopSiren() }
            sirenRun = stop
            /* The clip is 2.0 s; this timer is only a safety net if completion never fires. */
            handler.postDelayed(stop, 2_400L)
        } catch (_: Exception) {
            /* If the clip cannot play, fall back to a short tone so the test button never does nothing. */
            val tg = try { ToneGenerator(AudioManager.STREAM_ALARM, 95) } catch (_: Exception) { null } ?: return
            toneGen = tg
            tg.startTone(ToneGenerator.TONE_PROP_ACK, 400)
        }
    }

    private fun stopSiren() {
        sirenRun?.let { sirenHandler?.removeCallbacks(it) }
        sirenRun = null
        try { sirenPlayer?.stop() } catch (_: Exception) { }
        try { sirenPlayer?.release() } catch (_: Exception) { }
        sirenPlayer = null
        try { toneGen?.stopTone() } catch (_: Exception) { }
        try { toneGen?.release() } catch (_: Exception) { }
        toneGen = null
    }

    /**
     * The coin alert, once per event:
     *  - a buyer reaches the payment page (a new order appears, still unpaid) - he can watch it land;
     *  - a payment completes (an order turns Paid).
     * Both moments ring, one ring per event, and never two rings for the same order: a buyer who
     * pays instantly rings once, and refreshing the page cannot re-ring anything because what has
     * been seen is stored, not held in memory.
     */
    private fun ringForNewActivity(orders: List<PurchaseOrder>) {
        val seen = store.getSeenStatuses()
        val firstSeed = !store.seeded || seen.isEmpty()
        var arrived = false
        var paid = false
        for (o in orders) {
            val sig = "${o.paymentStatus}|${o.orderStatus}"
            val prev = seen[o.purchaseId]
            if (prev == null) {
                seen[o.purchaseId] = sig
                if (!firstSeed) {
                    if (o.paymentStatus.equals("Paid", true)) paid = true else arrived = true
                }
            } else if (prev != sig) {
                val wasPaid = prev.startsWith("Paid|", ignoreCase = true)
                val nowPaid = o.paymentStatus.equals("Paid", true)
                seen[o.purchaseId] = sig
                if (!wasPaid && nowPaid) paid = true
            }
        }
        store.saveSeenStatuses(seen)
        if ((arrived || paid) && store.alertsEnabled && store.sirenEnabled) startSiren()
    }

    private fun wireRefreshStrip() {
        val strip = findViewById<View>(R.id.refreshStrip)
        val threshold = (28 * resources.displayMetrics.density).toInt()
        var downY = 0f
        var alreadyFired = false
        strip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downY = e.rawY
                    alreadyFired = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!alreadyFired && downY - e.rawY >= threshold) {
                        alreadyFired = true
                        v.performClick()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!alreadyFired) v.performClick()
                    true
                }
                else -> false
            }
        }
        strip.setOnClickListener { refreshAll() }
    }

    private fun ensureNotificationAndStartMonitor() {
        if (!store.alertsEnabled) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this, Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                return
            }
        }
        try {
            OrderAlerts.schedule(this)
        } catch (_: Exception) {
        }
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
        val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return try { pm.isIgnoringBatteryOptimizations(packageName) } catch (_: Exception) { false }
    }

    private fun requestBatteryExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            toast("Battery optimization not active on this Android version")
            return
        }
        try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                .setData(Uri.parse("package:$packageName"))
            startActivity(intent)
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast("Open Settings > Apps > Crazy E-Books Admin > Battery > Unrestricted")
            }
        }
    }

    private fun paintAlertLiveState() {
        if (!::tvAlertLiveState.isInitialized) return
        val enabled = store.alertsEnabled && notificationsAllowed()
        val live = enabled && OrderWatchService.isLiveConnected
        val unrestricted = isIgnoringBatteryOptimizations()
        val (label, textColor, bgColor, strokeColor) = when {
            !enabled -> listOf("Alerts Off", 0xFF94A3B8.toInt(), 0x2294A3B8, 0x5594A3B8)
            !unrestricted -> listOf("Doze Fix", 0xFFFBBF24.toInt(), 0x28FBBF24, 0x80FBBF24.toInt())
            live -> listOf("Live WS", 0xFF34D399.toInt(), 0x2810B981, 0x8010B981.toInt())
            else -> listOf("Sync 20s", 0xFF7FD3E0.toInt(), 0x281FA5B3, 0x801FA5B3.toInt())
        }
        tvAlertLiveState.text = label as String
        tvAlertLiveState.setTextColor(textColor as Int)
        val bg = tvAlertLiveState.background?.mutate()
        if (bg is GradientDrawable) {
            bg.setColor(bgColor as Int)
            bg.setStroke((1 * resources.displayMetrics.density).toInt().coerceAtLeast(1), strokeColor as Int)
        }
    }

    private fun paintAlertsButton() {
        if (store.alertsEnabled) {
            btnToggleAlerts.text = getString(R.string.alerts_on)
            btnToggleAlerts.backgroundTintList = ColorStateList.valueOf(0xFF065F46.toInt())
        } else {
            btnToggleAlerts.text = getString(R.string.alerts_off)
            btnToggleAlerts.backgroundTintList = ColorStateList.valueOf(0xFF334155.toInt())
        }
        paintAlertLiveState()
    }

    private fun paintGateway() {
        val isFam = true
        tvGwActiveLabel.text = if (isFam) {
            "Active: FamPay (Primary · Auto-Verify)"
        } else {
            "Active: FamPay (Auto-Verify · 8887514125@fam)"
        }
        tvGwActiveLabel.setTextColor(if (isFam) 0xFF34D399.toInt() else 0xFFFBBF24.toInt())
        tvGwSource.text = "Synced via Supabase (${currentConfig.source})"

        val activeBg = ColorStateList.valueOf(if (isFam) 0xFF059669.toInt() else 0xFFD97706.toInt())
        val inactiveBg = ColorStateList.valueOf(0xFF1E293B.toInt())

        btnGwFamPay.backgroundTintList = if (isFam) activeBg else inactiveBg
        btnGwNavi.backgroundTintList = if (!isFam) activeBg else inactiveBg
        btnGwFamPay.setTextColor(if (isFam) 0xFFFFFFFF.toInt() else 0xFF94A3B8.toInt())
        btnGwNavi.setTextColor(if (!isFam) 0xFFFFFFFF.toInt() else 0xFF94A3B8.toInt())
    }

    private fun switchGateway(target: String) {
        if (currentConfig.activeGateway == target) return
        val label = "FamPay (Primary)"
        btnGwFamPay.isEnabled = false
        btnGwNavi.isEnabled = false
        tvGwSource.text = "Switching to $label..."
        lifecycleScope.launch {
            val token = SupabaseApi.ensureFreshToken(store)
            if (token.isNullOrBlank()) {
                goLogin()
                return@launch
            }
            val res = SupabaseApi.setActiveGateway(
                token,
                target,
                currentConfig.naviUpiId,
                currentConfig.naviPayeeName
            )
            btnGwFamPay.isEnabled = true
            btnGwNavi.isEnabled = true
            res.onSuccess { src ->
                currentConfig = currentConfig.copy(activeGateway = target, source = src)
                paintGateway()
                toast("Live checkout switched to $label")
            }.onFailure { err ->
                paintGateway()
                toast(err.message ?: "Failed to switch gateway")
            }
        }
    }

    private fun refreshAll(silentRefresh: Boolean = false) {
        if (!silentRefresh) swipeRefresh.isRefreshing = true
        lifecycleScope.launch {
            val token = SupabaseApi.ensureFreshToken(store)
            if (token.isNullOrBlank()) {
                swipeRefresh.isRefreshing = false
                goLogin()
                return@launch
            }
            currentConfig = SupabaseApi.fetchPaymentConfig(token)
            paintGateway()
            paintAlertLiveState()

            val res = SupabaseApi.fetchPurchases(token)
            swipeRefresh.isRefreshing = false
            res.onSuccess { orders ->
                allOrders = orders
                updateStats()
                applyFilter()
                ringForNewActivity(orders)
                /* Lifetime earnings: summed by the database from the same purchases table,
                   with the loaded rows as the fallback if that call fails. */
                lifecycleScope.launch {
                    val lifetime = SupabaseApi.fetchLifetimeRevenue(token)
                        ?: orders.filter { it.paymentStatus.equals("Paid", true) }.sumOf { it.price }
                    tvLifetime.text = "\u20B9" + fmt.format(lifetime)
                }
            }.onFailure { err ->
                if (!silentRefresh) toast(err.message ?: "Failed to load orders")
                if (err.message?.contains("401") == true) {
                    goLogin()
                }
            }
        }
    }

    private fun pickFilter(name: String) {
        currentFilter = name
        val ids = mapOf(
            "All" to R.id.navAll, "Pending" to R.id.navPending, "Paid" to R.id.navPaid,
            "Delivered" to R.id.navDelivered, "Rejected" to R.id.navRejected
        )
        ids.forEach { (key, id) ->
            val item = findViewById<android.view.View>(id)
            val on = key == name
            item.isSelected = on
            item.alpha = if (on) 1f else 0.6f
            item.setBackgroundResource(if (on) R.drawable.bg_nav_active else android.R.color.transparent)
        }
        applyFilter()
    }

    private fun paintCounts() {
        val delivered = allOrders.count { it.orderStatus.equals("Delivered", true) }
        val rejected = allOrders.count {
            it.paymentStatus.equals("Rejected", true) || it.orderStatus.equals("Rejected", true)
        }
        val paid = allOrders.count {
            it.paymentStatus.equals("Paid", true) && !it.orderStatus.equals("Delivered", true)
        }
        findViewById<android.widget.TextView>(R.id.tvCntAll).text = allOrders.size.toString()
        findViewById<android.widget.TextView>(R.id.tvCntPending).text = allOrders.count { it.paymentStatus.equals("Pending", true) }.toString()
        findViewById<android.widget.TextView>(R.id.tvCntPaid).text = paid.toString()
        findViewById<android.widget.TextView>(R.id.tvCntDelivered).text = delivered.toString()
        findViewById<android.widget.TextView>(R.id.tvCntRejected).text = rejected.toString()
    }

    private fun paintSirenSwitch(sw: com.google.android.material.materialswitch.MaterialSwitch) {
        sw.alpha = if (sw.isChecked) 1f else 0.55f
        sw.contentDescription = if (sw.isChecked) "Siren on. Long press to hear it." else "Siren off. Long press to hear it."
    }

    private fun toggleTheme() {
        val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
        getSharedPreferences("ce_ui", MODE_PRIVATE).edit().putString("theme", if (dark) "light" else "dark").apply()
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (dark) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
        )
    }

    /** Quiet account sheet: who is signed in, a test ring, and sign out. Opened by a long press on the logo. */
    private fun showAccountSheet() {
        val dialog = android.app.Dialog(this)
        dialog.setContentView(R.layout.dialog_account)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt()
        dialog.window?.setLayout(w, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.findViewById<android.widget.TextView>(R.id.tvAccountEmail).text =
            store.email ?: SupabaseApi.ADMIN_EMAIL
        dialog.findViewById<android.widget.TextView>(R.id.btnAccountClose).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<android.widget.LinearLayout>(R.id.rowTestSiren).setOnClickListener {
            toast("Siren test")
            startSiren()
        }
        val tvBat = dialog.findViewById<TextView>(R.id.tvBatteryState)
        val okBat = isIgnoringBatteryOptimizations()
        tvBat.text = if (okBat) "On" else "Fix"
        tvBat.setTextColor(if (okBat) 0xFF34D399.toInt() else 0xFFFBBF24.toInt())
        dialog.findViewById<android.widget.LinearLayout>(R.id.rowBatteryOpt).setOnClickListener {
            dialog.dismiss()
            requestBatteryExemption()
        }
        dialog.findViewById<android.widget.LinearLayout>(R.id.rowSignOut).setOnClickListener {
            dialog.dismiss()
            OrderAlerts.cancel(this)
            OrderWatchService.stop(this)
            store.clear()
            goLogin()
        }
        dialog.show()
    }

    private fun updateStats() {
        val total = allOrders.size
        val pending = allOrders.count { it.paymentStatus.equals("Pending", true) }
        val paidList = allOrders.filter { it.paymentStatus.equals("Paid", true) }
        val revenue = paidList.sumOf { it.price }
        tvStatTotal.text = total.toString()
        tvStatPending.text = pending.toString()
        tvStatPaid.text = paidList.size.toString()
        tvStatRevenue.text = "₹${fmt.format(revenue)}"
        paintCounts()
    }

    private fun applyFilter() {
        val filtered = when (currentFilter) {
            "Pending" -> allOrders.filter { it.paymentStatus.equals("Pending", true) }
            "Paid" -> allOrders.filter {
                it.paymentStatus.equals("Paid", true) && !it.orderStatus.equals("Delivered", true)
            }
            "Delivered" -> allOrders.filter { it.orderStatus.equals("Delivered", true) }
            "Rejected" -> allOrders.filter {
                it.paymentStatus.equals("Rejected", true) || it.orderStatus.equals("Rejected", true)
            }
            else -> allOrders
        }
        adapter.submit(filtered)
        tvEmpty.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun handleOrderAction(order: PurchaseOrder, action: String) {
        val (title, msg, paySt, ordSt) = when (action) {
            "approve" -> Quad("Approve Payment?", "Mark #${order.purchaseId} (₹${fmt.format(order.price)}) as Paid & Approved?", "Paid", "Approved")
            "reject" -> Quad("Reject Order?", "Mark #${order.purchaseId} as Rejected?", "Rejected", "Rejected")
            "delete" -> Quad("Delete this order?", "Delete #${order.purchaseId} for good? This removes the row from the database and cannot be undone.", "", "")
            else -> Quad("Mark Delivered?", "Mark #${order.purchaseId} as Delivered?", "Paid", "Delivered")
        }
        if (action == "delete") {
            AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(msg)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    lifecycleScope.launch {
                        val token = SupabaseApi.ensureFreshToken(store) ?: return@launch
                        SupabaseApi.deleteOrder(token, order.purchaseId).onSuccess {
                            toast("Order deleted")
                            refreshAll()
                        }.onFailure { err ->
                            toast(err.message ?: "Delete failed")
                        }
                    }
                }
                .show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm") { _, _ ->
                lifecycleScope.launch {
                    val token = SupabaseApi.ensureFreshToken(store) ?: return@launch
                    val res = SupabaseApi.updateOrderStatus(token, order.purchaseId, paySt, ordSt)
                    res.onSuccess {
                        toast("Order updated: $paySt · $ordSt")
                        refreshAll()
                    }.onFailure { err ->
                        toast(err.message ?: "Update failed")
                    }
                }
            }
            .show()
    }

    private fun goLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    override fun onResume() {
        super.onResume()
        store.appInForeground = true
        if (!receiverRegistered) {
            val filter = IntentFilter(OrderWatch.ACTION_ORDERS_CHANGED)
            ContextCompat.registerReceiver(this, ordersChangedReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        if (store.isLoggedIn() && store.alertsEnabled && notificationsAllowed()) {
            OrderWatchService.start(this)
            OrderAlarmReceiver.scheduleNext(this)
        }
        paintAlertLiveState()
        statusHandler.removeCallbacks(statusTicker)
        statusHandler.postDelayed(statusTicker, 5_000L)
    }

    override fun onPause() {
        store.appInForeground = false
        statusHandler.removeCallbacks(statusTicker)
        if (receiverRegistered) {
            try { unregisterReceiver(ordersChangedReceiver) } catch (_: Exception) { }
            receiverRegistered = false
        }
        super.onPause()
    }

    override fun onDestroy() {
        stopSiren()
        statusHandler.removeCallbacks(statusTicker)
        super.onDestroy()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private data class Quad(val title: String, val msg: String, val paySt: String, val ordSt: String)
}

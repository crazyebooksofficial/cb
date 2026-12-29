package com.crazyebooks.admin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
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
    private lateinit var btnGwFamPay: Button
    private lateinit var btnGwNavi: Button
    private lateinit var btnToggleAlerts: Button
    private lateinit var tvStatTotal: TextView
    private lateinit var tvStatPending: TextView
    private lateinit var tvStatPaid: TextView
    private lateinit var tvStatRevenue: TextView

    private var allOrders: List<PurchaseOrder> = emptyList()
    private var currentFilter: String = "All"
    private var currentConfig = PaymentConfig("fampay", "akki2009@naviaxis", "Akash", "default")
    private val fmt = DecimalFormat("#.##")
    private val seenPaid = mutableSetOf<String>()
    private var toneGen: ToneGenerator? = null
    private var sirenHandler: Handler? = null
    private var sirenRun: Runnable? = null

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && store.alertsEnabled) {
            OrderAlerts.schedule(this)
            toast("Order alerts enabled")
        } else if (!granted) {
            store.alertsEnabled = false
            paintAlertsButton()
            toast("Allow notifications in Settings for instant payment alerts")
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
        val btnSettings = findViewById<Button>(R.id.btnSettings)
        tvGwActiveLabel = findViewById(R.id.tvGwActiveLabel)
        tvGwSource = findViewById(R.id.tvGwSource)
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
        findViewById<android.view.View>(R.id.btnTheme).setOnClickListener {
            val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
            getSharedPreferences("ce_ui", MODE_PRIVATE).edit().putString("theme", if (dark) "light" else "dark").apply()
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                if (dark) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            )
        }
        findViewById<Button>(R.id.btnSirenTest).setOnClickListener {
            toast("Siren test")
            startSiren(6)
        }
        btnSettings.setOnClickListener { showSettings() }
        btnToggleAlerts.setOnClickListener {
            store.alertsEnabled = !store.alertsEnabled
            paintAlertsButton()
            if (store.alertsEnabled) {
                ensureNotificationAndStartMonitor()
            } else {
                OrderAlerts.cancel(this)
                toast("Order alerts paused")
            }
        }

        btnGwFamPay.setOnClickListener { switchGateway("fampay") }
        btnGwNavi.setOnClickListener { switchGateway("navi") }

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
        ensureNotificationAndStartMonitor()
        refreshAll()
    }

    /**
     * Bottom strip: swipe up on it (or tap it) to refresh. The list keeps its own
     * pull-down, so the two gestures never fight each other.
     */
    /** Two-tone siren, no sound file needed: alternating alert tones for [seconds]. */
    private fun startSiren(seconds: Int = 6) {
        stopSiren()
        val tg = try { ToneGenerator(AudioManager.STREAM_ALARM, 95) } catch (_: Exception) { null } ?: return
        toneGen = tg
        val handler = Handler(Looper.getMainLooper())
        sirenHandler = handler
        var high = true
        var elapsed = 0
        val step = 350
        val run = object : Runnable {
            override fun run() {
                try {
                    tg.startTone(if (high) ToneGenerator.TONE_CDMA_HIGH_L else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, step)
                } catch (_: Exception) {
                }
                high = !high
                elapsed += step
                if (elapsed >= seconds * 1000) stopSiren() else handler.postDelayed(this, step.toLong())
            }
        }
        sirenRun = run
        handler.post(run)
    }

    private fun stopSiren() {
        sirenRun?.let { sirenHandler?.removeCallbacks(it) }
        sirenRun = null
        try { toneGen?.stopTone() } catch (_: Exception) { }
        try { toneGen?.release() } catch (_: Exception) { }
        toneGen = null
    }

    /** Ring when a newly PAID order appears (not on first load). */
    private fun ringForNewPaidOrders(orders: List<PurchaseOrder>) {
        val paidIds = orders.filter { it.paymentStatus.equals("Paid", true) }.map { it.purchaseId }
        if (seenPaid.isEmpty()) {
            seenPaid.addAll(paidIds)
            return
        }
        val fresh = paidIds.filter { !seenPaid.contains(it) }
        seenPaid.addAll(paidIds)
        if (fresh.isNotEmpty() && store.alertsEnabled) startSiren(8)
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

    private fun paintAlertsButton() {
        if (store.alertsEnabled) {
            btnToggleAlerts.text = getString(R.string.alerts_on)
            btnToggleAlerts.backgroundTintList = ColorStateList.valueOf(0xFF065F46.toInt())
        } else {
            btnToggleAlerts.text = getString(R.string.alerts_off)
            btnToggleAlerts.backgroundTintList = ColorStateList.valueOf(0xFF334155.toInt())
        }
    }

    private fun paintGateway() {
        val isFam = currentConfig.activeGateway != "navi"
        tvGwActiveLabel.text = if (isFam) {
            "Active: FamPay (Primary · Auto-Verify)"
        } else {
            "Active: Navi UPI (Backup · ${currentConfig.naviUpiId})"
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
        val label = if (target == "navi") "Navi UPI (Backup)" else "FamPay (Primary)"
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

    private fun refreshAll() {
        swipeRefresh.isRefreshing = true
        lifecycleScope.launch {
            val token = SupabaseApi.ensureFreshToken(store)
            if (token.isNullOrBlank()) {
                swipeRefresh.isRefreshing = false
                goLogin()
                return@launch
            }
            currentConfig = SupabaseApi.fetchPaymentConfig(token)
            paintGateway()

            val res = SupabaseApi.fetchPurchases(token)
            swipeRefresh.isRefreshing = false
            res.onSuccess { orders ->
                allOrders = orders
                updateStats()
                applyFilter()
                ringForNewPaidOrders(orders)
            }.onFailure { err ->
                toast(err.message ?: "Failed to load orders")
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

    /** Everything that is not an order lives here, sign-out included. */
    private fun showSettings() {
        val pad = (18 * resources.displayMetrics.density).toInt()
        val box = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        val who = android.widget.TextView(this).apply {
            text = "Signed in as " + (store.email ?: SupabaseApi.ADMIN_EMAIL)
            setTextColor(getColor(R.color.ce_muted))
            textSize = 12.5f
        }
        val alertsBtn = com.google.android.material.button.MaterialButton(this).apply {
            text = if (store.alertsEnabled) "Order alerts: ON" else "Order alerts: OFF"
            setOnClickListener {
                store.alertsEnabled = !store.alertsEnabled
                paintAlertsButton()
                if (!store.alertsEnabled) OrderAlerts.cancel(this@MainActivity)
                text = if (store.alertsEnabled) "Order alerts: ON" else "Order alerts: OFF"
            }
        }
        val themeBtn = com.google.android.material.button.MaterialButton(this).apply {
            text = "Switch light / dark"
            setOnClickListener {
                val dark = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
                getSharedPreferences("ce_ui", MODE_PRIVATE).edit().putString("theme", if (dark) "light" else "dark").apply()
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                    if (dark) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
                    else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
                )
            }
        }
        val signOut = com.google.android.material.button.MaterialButton(this).apply {
            text = "Sign out"
            setTextColor(getColor(R.color.ce_rose))
            setOnClickListener {
                OrderAlerts.cancel(this@MainActivity)
                store.clear()
                goLogin()
            }
        }
        box.addView(who)
        box.addView(alertsBtn)
        box.addView(themeBtn)
        box.addView(signOut)
        android.app.AlertDialog.Builder(this)
            .setTitle("Settings")
            .setView(box)
            .setNegativeButton("Close", null)
            .show()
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
            "decline" -> Quad("Decline this payment?", "Close #${order.purchaseId} without taking the payment. The order is marked Rejected.", "Rejected", "Rejected")
            else -> Quad("Mark Delivered?", "Mark #${order.purchaseId} as Delivered?", "Paid", "Delivered")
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

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private data class Quad(val title: String, val msg: String, val paySt: String, val ordSt: String)
}

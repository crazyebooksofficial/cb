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
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.text.DecimalFormat

class MainActivity : AppCompatActivity() {

    private lateinit var store: SessionStore
    private var adapter: OrdersAdapter? = null
    private var swipeRefresh: SwipeRefreshLayout? = null
    private var rvOrders: RecyclerView? = null
    private var emptyState: View? = null
    private var tvEmpty: TextView? = null
    private var navBar: View? = null

    /* Header */
    private var tvHeaderEmail: TextView? = null
    private var btnPrivacy: View? = null
    private var ivPrivacyIcon: ImageView? = null
    private var btnLock: View? = null
    private var ivLockIcon: ImageView? = null
    private var btnToggleAlerts: View? = null
    private var tvAlertsState: TextView? = null
    private var ivAlertsIcon: ImageView? = null

    /* Operations card */
    private var tvGwActiveLabel: TextView? = null
    private var tvIngestPill: TextView? = null
    private var tvCapValue: TextView? = null
    private var meterFill: View? = null
    private var meterSpacer: View? = null
    private var etSearch: EditText? = null
    private var chipHideExpired: TextView? = null
    private var chipTestOnly: TextView? = null

    /* KPI strip */
    private var tvStatTotal: TextView? = null
    private var tvStatPending: TextView? = null
    /** 1.6.8: FamPay allows 20 accepted payments per day. */
    private val DAILY_CAP = 20
    /* NPCI full-KYC ceiling for a UPI handle in a rolling 24 hours. */
    private val MONEY_CAP = 100000.0

    private var tvStatToday: TextView? = null
    private var tvStatLifetime: TextView? = null

    /* Theme switch, sync strip, nav indicator */
    private var btnThemeToggle: View? = null
    private var ivThemeIcon: ImageView? = null
    private var tvSyncState: TextView? = null
    private var btnSyncRetry: View? = null
    private var navIndicator: View? = null

    /* Lock gate */
    private var lockGate: View? = null
    private var etLockPin: EditText? = null
    private var tvLockError: TextView? = null

    private var allOrders: List<PurchaseOrder> = emptyList()
    private var currentFilter: String = "All"
    private var searchQuery: String = ""
    private var hideExpired: Boolean = false
    private var testOnly: Boolean = false
    private val archivedIds = mutableSetOf<String>()
    private var privacyOn: Boolean = false
    private var unlockedThisSession: Boolean = false
    private var currentConfig = PaymentConfig("fampay", "8887514125@fam", "Crazy E-Book", "default")
    private val fmt = DecimalFormat("#.##")

    private var toneGen: ToneGenerator? = null
    private var sirenPlayer: MediaPlayer? = null
    private var sirenHandler: Handler? = null
    private var sirenRun: Runnable? = null

    private val archiveHandler = Handler(Looper.getMainLooper())
    private var pendingArchive: Runnable? = null

    private val ordersChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val shouldRing = intent?.getBooleanExtra(OrderWatch.EXTRA_RING, false) == true
            if (shouldRing && store.alertsEnabled && store.sirenEnabled) {
                startSiren()
            }
            paintIngestPill()
            refreshAll(silentRefresh = true)
        }
    }
    private var receiverRegistered = false
    private val statusHandler = Handler(Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            paintIngestPill()
            statusHandler.postDelayed(this, 5_000L)
        }
    }

    private val notifPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            OrderAlerts.schedule(this)
            if (store.alertsEnabled) OrderWatchService.start(this)
            toast("Siren ready: alerts are on")
        } else {
            toast("Siren needs notification permission. Turn it on in Settings > Apps > Crazy E-Books Admin > Notifications.")
        }
        paintAlertsPill()
        try { maybeRunAlertSetup() } catch (_: Throwable) { }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = SessionStore(this)
        if (!store.isLoggedIn()) {
            goLogin()
            return
        }

        /* The screen is built in named steps. A step that throws is recorded with its stack trace
           and the rest of the console still comes up, so one bad section can never turn into
           "keeps stopping". The recorded text is shown with a Copy button. */
        try {
            setContentView(R.layout.activity_main)
        } catch (t: Throwable) {
            dieOnStartup(t, "setContentView")
            return
        }
        privacyOn = store.privacyBlur

        step("header") { bindHeader() }
        step("feed") { bindFeed() }
        step("operations card") { wireOperationsCard() }
        step("lock gate") { bindLockGate() }
        step("bottom nav") { bindNav() }

        step("alerts pill") { paintAlertsPill() }
        step("gateway pill") { paintGateway() }
        step("rail switch") { bindRailSwitch() }
        step("ingest pill") { paintIngestPill() }
        step("privacy") { paintPrivacy() }
        step("lock icon") { paintLockIcon() }
        step("filters") { paintFilters() }
        step("first filter") { pickFilter("All") }

        step("notification monitor") { ensureNotificationAndStartMonitor() }
        step("watch service") {
            if (store.alertsEnabled && notificationsAllowed()) {
                OrderWatchService.start(this)
                OrderAlarmReceiver.scheduleNext(this)
            }
        }
        step("push token") { try { CebMessagingService.sync(this) } catch (_: Throwable) { } }
        step("first sync") { refreshAll() }
        step("notification target") { openNotificationTarget(intent) }
        step("app lock") { if (store.lockEnabled && !unlockedThisSession) showLockGate() }

        if (startupErrors.isNotEmpty() || notes.isNotEmpty()) reportStartupErrors()
    }

    private val startupErrors = StringBuilder()
    private val notes = mutableListOf<String>()

    private fun resName(id: Int): String = try {
        resources.getResourceEntryName(id)
    } catch (_: Throwable) {
        id.toString()
    }

    /** Find a view by id and remember it if it is not there, instead of throwing later. */
    private fun <T : View> find(id: Int): T? {
        val view = findViewById<T>(id)
        if (view == null) notes.add("missing view: " + resName(id))
        return view
    }

    private fun <T : View> inRoot(root: View?, id: Int): T? {
        val view = root?.findViewById<T>(id)
        if (view == null) notes.add("missing in header: " + resName(id))
        return view
    }

    private fun step(name: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            startupErrors
                .append("--- step: ").append(name).append(" ---\n")
                .append(android.util.Log.getStackTraceString(t)).append("\n\n")
        }
    }

    private fun reportStartupErrors() {
        val text = buildString {
            append("CRAZY E-BOOKS ADMIN - startup report\n")
            append("android: ").append(android.os.Build.VERSION.RELEASE)
                .append(" (API ").append(android.os.Build.VERSION.SDK_INT).append(")\n")
            append("device: ").append(android.os.Build.MANUFACTURER).append(' ')
                .append(android.os.Build.MODEL).append("\n\n")
            if (notes.isNotEmpty()) {
                append("notes:\n")
                for (n in notes) append("- ").append(n).append('\n')
                append('\n')
            }
            append(startupErrors)
        }
        CrashReporter.save(this, text)
        /* Never block the console: the report is saved and reachable from the login screen. */
        toast("Some console sections could not load. Login screen > Login diagnostics has the report.")
    }

    private fun dieOnStartup(t: Throwable, where: String) {
        val text = CrashReporter.describe(this, t, "MainActivity / $where")
        CrashReporter.save(this, text)
        toast("The console could not draw. Login screen > Login diagnostics has the report.")
        finish()
    }

    /* ------------------------------------------------------------------ header */

    private fun bindHeader() {
        tvHeaderEmail = find(R.id.tvHeaderEmail)
        btnPrivacy = find(R.id.btnPrivacy)
        ivPrivacyIcon = find(R.id.ivPrivacyIcon)
        btnLock = find(R.id.btnLock)
        ivLockIcon = find(R.id.ivLockIcon)
        btnToggleAlerts = find(R.id.btnToggleAlerts)
        tvAlertsState = find(R.id.tvAlertsState)
        ivAlertsIcon = find(R.id.ivAlertsIcon)
        navBar = find(R.id.navBar)
        btnThemeToggle = find(R.id.btnThemeToggle)
        ivThemeIcon = find(R.id.ivThemeIcon)
        paintThemeIcon()
        btnThemeToggle?.setOnClickListener { toggleTheme() }

        tvHeaderEmail?.text = store.email ?: SupabaseApi.ADMIN_EMAIL
        find<View>(R.id.ivLogo)?.setOnLongClickListener { showAccountSheet(); true }

        btnPrivacy?.setOnClickListener {
            privacyOn = !privacyOn
            store.privacyBlur = privacyOn
            paintPrivacy()
            toast(if (privacyOn) "Privacy blur on" else "Privacy blur off")
        }

        btnLock?.setOnClickListener {
            if (!store.lockEnabled) {
                /* 1.7.2: a phone with a fingerprint turns the lock on with that fingerprint.
                   A phone without one keeps the PIN setup exactly as it was. */
                if (biometricReady()) {
                    promptBiometric(
                        "Turn on app lock",
                        "Confirm your fingerprint to lock this console",
                        onSuccess = {
                            store.lockEnabled = true
                            unlockedThisSession = true
                            paintLockIcon()
                            toast("App lock on. Fingerprint unlocks it.")
                        },
                        onFallback = { promptSetPin() }
                    )
                } else {
                    promptSetPin()
                }
            } else {
                unlockedThisSession = false
                showLockGate()
            }
        }
        btnLock?.setOnLongClickListener {
            if (store.lockEnabled) {
                AlertDialog.Builder(this)
                    .setTitle("Turn off app lock?")
                    .setMessage("The console will open without a PIN on this device.")
                    .setNegativeButton("Keep lock", null)
                    .setPositiveButton("Turn off") { _, _ ->
                        store.lockEnabled = false
                        unlockedThisSession = true
                        hideLockGate()
                        paintLockIcon()
                        toast("App lock off")
                    }
                    .show()
            } else {
                toast("App lock is off. Tap the lock to set a PIN.")
            }
            true
        }

        btnToggleAlerts?.setOnClickListener { toggleAlerts() }
        btnToggleAlerts?.setOnLongClickListener {
            toast("Alert test")
            startSiren()
            true
        }
    }

    private fun toggleAlerts() {
        if (!notificationsAllowed()) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                openNotificationSettings()
            }
            return
        }
        store.alertsEnabled = !store.alertsEnabled
        paintAlertsPill()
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

    private fun paintAlertsPill() {
        val on = store.alertsEnabled
        btnToggleAlerts?.setBackgroundResource(if (on) R.drawable.bg_pill_ok else R.drawable.bg_pill_warn)
        tvAlertsState?.text = if (on) "ON" else "OFF"
        val color = ContextCompat.getColor(this, if (on) R.color.ce_ok_text else R.color.ce_warn_text)
        tvAlertsState?.setTextColor(color)
        ivAlertsIcon?.imageTintList = ColorStateList.valueOf(color)
        btnToggleAlerts?.contentDescription =
            if (on) "Order alerts on. Tap to pause, long press to hear the alert."
            else "Order alerts off. Tap to turn on."
    }

    private fun paintPrivacy() {
        val email = store.email ?: SupabaseApi.ADMIN_EMAIL
        tvHeaderEmail?.text = if (privacyOn) Ui.maskEmail(email) else email
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                /* Isolated in Blur.kt: never referenced on pre-12 devices. */
                tvHeaderEmail?.applyPrivacyBlur(privacyOn)
            } catch (_: Throwable) {
                /* the mask alone already hides the address */
            }
        }
        ivPrivacyIcon?.setImageResource(if (privacyOn) R.drawable.ic_eye_off else R.drawable.ic_eye)
        btnPrivacy?.contentDescription = if (privacyOn) "Privacy blur on. Tap to show." else "Privacy blur off. Tap to hide."
        adapter?.privacyOn = privacyOn
        adapter?.notifyDataSetChanged()
    }

    /* --------------------------------------------------------- operations card */

    private fun wireOperationsCard() {
        tvIngestPill?.setOnClickListener { showIngestSheet() }

        etSearch?.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty()
                applyFilter()
            }
        })

        chipHideExpired?.setOnClickListener {
            hideExpired = !hideExpired
            paintFilters()
            applyFilter()
        }
        chipTestOnly?.setOnClickListener {
            testOnly = !testOnly
            paintFilters()
            applyFilter()
        }
    }

    private fun paintFilters() {
        chipHideExpired?.setBackgroundResource(if (hideExpired) R.drawable.bg_chip_on_blue else R.drawable.bg_chip_soft)
        chipHideExpired?.setTextColor(ContextCompat.getColor(this, if (hideExpired) R.color.ce_blue_text else R.color.ce_muted))
        chipTestOnly?.setBackgroundResource(if (testOnly) R.drawable.bg_chip_on_warn else R.drawable.bg_chip_soft)
        chipTestOnly?.setTextColor(ContextCompat.getColor(this, if (testOnly) R.color.ce_warn_text else R.color.ce_muted))
    }

    private fun darkNow(): Boolean =
        (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private fun paintThemeIcon() {
        ivThemeIcon?.setImageResource(if (darkNow()) R.drawable.ic_sun else R.drawable.ic_moon)
        btnThemeToggle?.contentDescription =
            if (darkNow()) "Dark mode on. Tap for light mode." else "Light mode on. Tap for dark mode."
    }

    private fun toggleTheme() {
        val goDark = !darkNow()
        getSharedPreferences("ce_ui", MODE_PRIVATE).edit()
            .putString("theme", if (goDark) "dark" else "light").apply()
        androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
            if (goDark) androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES
            else androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO
        )
    }

    private fun paintGateway() {
        /* One gateway, stated once: no gateway switch, no Supabase caption on this screen. */
        tvGwActiveLabel?.text = "FAMPAY AUTO-VERIFY \u00B7 ACTIVE"
        tvGwActiveLabel?.setTextColor(ContextCompat.getColor(this, R.color.ce_ok_text))
    }

    private fun paintIngestPill() {
        val pill = tvIngestPill ?: return
        val last = store.lastSyncMs
        val age = if (last == 0L) -1L else System.currentTimeMillis() - last
        val (label, bgRes, colorRes) = when {
            age < 0L -> Triple("INGEST: NO-MATCH", R.drawable.bg_pill_bad, R.color.ce_bad_text)
            age < 120_000L -> Triple("INGEST: OK \u00B7 " + Ui.shortAge(age), R.drawable.bg_pill_ok, R.color.ce_ok_text)
            age < 900_000L -> Triple("INGEST: DELAYED", R.drawable.bg_pill_warn, R.color.ce_warn_text)
            else -> Triple("INGEST: NO-MATCH", R.drawable.bg_pill_bad, R.color.ce_bad_text)
        }
        pill.text = label
        pill.setBackgroundResource(bgRes)
        pill.setTextColor(ContextCompat.getColor(this, colorRes))
    }

    /* --------------------------------------------------- 1.8.6 FamPay / Navi rail */

    private var tvRailSwitch: TextView? = null
    private var activeRail: String = "famapp"

    private fun bindRailSwitch() {
        val label = tvGwActiveLabel ?: return
        val row = label.parent as? ViewGroup ?: return
        val card = row.parent as? ViewGroup ?: return
        val tv = TextView(this)
        tv.textSize = 11f
        tv.setPadding(0, 8, 0, 0)
        tv.setOnClickListener { toggleRail() }
        card.addView(tv)
        tvRailSwitch = tv
        paintRailSwitch()
        lifecycleScope.launch {
            try {
                val token = SupabaseApi.ensureFreshToken(store)
                activeRail = SupabaseApi.fetchQrProfile(token)
                paintRailSwitch()
            } catch (_: Throwable) { }
        }
    }

    private fun paintRailSwitch() {
        val tv = tvRailSwitch ?: return
        val navi = activeRail.equals("navi", true)
        tv.text = if (navi) "Payment rail: Navi (manual) \u00B7 tap to switch to FamPay"
                   else "Payment rail: FamPay (auto) \u00B7 tap to switch to Navi"
        tv.setTextColor(ContextCompat.getColor(this, if (navi) R.color.ce_warn_text else R.color.ce_ok_text))
    }

    private fun toggleRail() {
        val next = if (activeRail.equals("navi", true)) "famapp" else "navi"
        lifecycleScope.launch {
            try {
                val token = SupabaseApi.ensureFreshToken(store)
                if (token.isNullOrBlank()) { toast("Sign in again to switch the rail"); return@launch }
                SupabaseApi.setQrProfile(token, next).onSuccess {
                    activeRail = next
                    paintRailSwitch()
                    toast(if (next == "navi") "Navi is live: checkout shows the Navi QR and orders need your approval" else "FamPay is live: checkout auto-verifies again")
                }.onFailure { toast("Could not switch: " + (it.message ?: "unknown error")) }
            } catch (e: Throwable) { toast("Could not switch: " + (e.message ?: "unknown error")) }
        }
    }

    private fun paintCapMeter(base: List<PurchaseOrder>) {
        val capValue = tvCapValue ?: return
        /* 1.8.8: the UPI cap is a ROLLING 24-hour window (NPCI rule), not a calendar day, so there is
           no midnight reset to show. Approved payments only - a Pending checkout never moves it. */
        val windowStart = System.currentTimeMillis() - 24L * 60L * 60L * 1000L
        val recent = base.filter {
            it.paymentStatus.equals("Paid", true) && !Ui.isTestOrder(it) &&
                Ui.parseCreatedAt(it.createdAt) >= windowStart
        }
        val used = recent.size.coerceIn(0, DAILY_CAP)
        val money24 = recent.sumOf { it.price }
        capValue.text = when {
            used >= DAILY_CAP -> "$used/$DAILY_CAP in last 24h \u00B7 Limit reached \u2014 switch to Navi"
            money24 >= MONEY_CAP -> Ui.rupees(money24) + " in last 24h \u00B7 Limit reached \u2014 switch to Navi"
            else -> "$used/$DAILY_CAP in last 24h \u00B7 " + Ui.rupees(money24)
        }

        val fill = meterFill
        val spacer = meterSpacer
        val fillParams = fill?.layoutParams as? LinearLayout.LayoutParams
        if (fill != null && fillParams != null) {
            fillParams.weight = used.toFloat()
            fill.layoutParams = fillParams
        }
        val spacerParams = spacer?.layoutParams as? LinearLayout.LayoutParams
        if (spacer != null && spacerParams != null) {
            spacerParams.weight = (DAILY_CAP - used).toFloat()
            spacer.layoutParams = spacerParams
        }

        /* 1.6.8: the daily FamPay cap is 20. 0-13 green, 14-19 amber, 20 crimson. */
        val color = when {
            used >= DAILY_CAP -> 0xFFE11D48.toInt()
            used >= 14 -> 0xFFD97706.toInt()
            else -> 0xFF16A34A.toInt()
        }
        fill?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * resources.displayMetrics.density
            setColor(color)
        }
    }

    private fun showIngestSheet() {
        val sheet = BottomSheetDialog(this)
        val v = layoutInflater.inflate(R.layout.layout_ingest_sheet, null)
        sheet.setContentView(v)
        v.findViewById<TextView>(R.id.tvSheetEndpoint)?.text = "famapp-gateway-46f4.onrender.com"
        val last = store.lastSyncMs
        v.findViewById<TextView>(R.id.tvSheetLastSync)?.text =
            if (last == 0L) "no successful sync yet"
            else Ui.clock(last) + " \u00B7 " + Ui.shortAge(System.currentTimeMillis() - last) + " ago"
        v.findViewById<TextView>(R.id.tvSheetLabel)?.text = "CEB_Processed"
        v.findViewById<TextView>(R.id.tvSheetRealtime)?.text = when {
            !store.alertsEnabled -> "Alerts off"
            OrderWatchService.isLiveConnected -> "Live WS"
            else -> "Sync 20s"
        }
        v.findViewById<View>(R.id.btnDozeFix)?.setOnClickListener {
            sheet.dismiss()
            requestBatteryExemption()
        }
        v.findViewById<View>(R.id.btnSheetClose)?.setOnClickListener { sheet.dismiss() }
        sheet.show()
    }

    /* -------------------------------------------------------------------- KPI */

    /* 1.8.9: the stat tiles size their own text. The count tiles only ever hold a couple of
       digits, so they run at a fixed size; the rupee tiles carry an amount that grows, so their
       text shrinks to whatever fits the tile instead of ending in "...". */
    private val STAT_COUNT_MAX_SP = 17f
    private val STAT_COUNT_MIN_SP = 12f
    private val STAT_MONEY_MAX_SP = 18f
    private val STAT_MONEY_MIN_SP = 8f

    /**
     * Put [text] in a one line stat tile at the largest size that still fits its width.
     *
     * The layout used to rely on autoSizeTextType, which did not shrink the amount on the phone
     * (the tiles showed "₹1568...."), so the size is worked out here from the real measured width
     * of the text: start at [maxSp], scale down by the ratio of available width to text width,
     * stop at [minSp]. Ellipsis is cleared so a tile can never show dots - the number shrinks.
     */
    private fun fitStat(tv: TextView?, text: String, maxSp: Float, minSp: Float, retry: Boolean = true) {
        tv ?: return
        try {
            if (tv.text?.toString() != text) tv.text = text
            tv.ellipsize = null
            tv.maxLines = 1
            val scaled = resources.displayMetrics.scaledDensity
            val maxPx = maxSp * scaled
            val minPx = minSp * scaled
            val avail = (tv.width - tv.paddingLeft - tv.paddingRight).toFloat()
            if (avail <= 0f) {
                /* The first paint can land before the header row is laid out; fit it once the tile
                   has a width instead of guessing a size. One retry only. */
                if (retry) tv.post { fitStat(tv, text, maxSp, minSp, false) }
                return
            }
            var px = maxPx
            tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            var guard = 0
            while (guard++ < 24) {
                val w = tv.paint.measureText(text)
                if (w <= avail || px <= minPx) break
                val next = (px * (avail / w) * 0.98f).coerceAtLeast(minPx)
                if (next >= px) break
                px = next
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, px)
            }
        } catch (t: Throwable) {
            notes.add("stat fit failed: " + android.util.Log.getStackTraceString(t))
        }
    }

    /* ------------------------------------------------------------------- feed */

    /**
     * Inflate a feed header against the list.
     *
     * A RecyclerView can only generate LayoutParams once it has a LayoutManager, so the manager is
     * set before this is ever called. If it still refuses, the header is inflated without a parent
     * (LayoutParams are then created by the list itself) rather than losing the whole card.
     */
    private fun inflateHeader(layout: Int, parent: ViewGroup?): View? {
        return try {
            layoutInflater.inflate(layout, parent, false)
        } catch (t: Throwable) {
            notes.add("header inflate against the list failed for " + resName(layout) + ": " + android.util.Log.getStackTraceString(t))
            try {
                layoutInflater.inflate(layout, null, false)
            } catch (t2: Throwable) {
                notes.add("header inflate failed for " + resName(layout) + ": " + android.util.Log.getStackTraceString(t2))
                null
            }
        }
    }

    private fun bindFeed() {
        swipeRefresh = find(R.id.swipeRefresh)
        rvOrders = find(R.id.rvOrders)
        emptyState = find(R.id.emptyState)
        tvEmpty = find(R.id.tvEmpty)

        /* LayoutManager FIRST: a RecyclerView cannot hand out LayoutParams without one, and the
           header inflation below asks it for exactly that. Manager, then headers, then adapter. */
        val list = rvOrders
        try {
            list?.layoutManager = LinearLayoutManager(this)
            list?.itemAnimator = null
        } catch (t: Throwable) {
            notes.add("layout manager failed: " + android.util.Log.getStackTraceString(t))
        }

        val opsHeader = inflateHeader(R.layout.item_ops_header, list)
        val kpiHeader = inflateHeader(R.layout.item_kpi_header, list)

        /* The header views are bound first, on their own, so the pills and the KPI tiles still
           work even if anything below in the list setup goes wrong. */
        tvGwActiveLabel = inRoot(opsHeader, R.id.tvGwActiveLabel)
        tvIngestPill = inRoot(opsHeader, R.id.tvIngestPill)
        tvCapValue = inRoot(opsHeader, R.id.tvCapValue)
        meterFill = inRoot(opsHeader, R.id.meterFill)
        meterSpacer = inRoot(opsHeader, R.id.meterSpacer)
        etSearch = inRoot(opsHeader, R.id.etSearch)
        chipHideExpired = inRoot(opsHeader, R.id.chipHideExpired)
        chipTestOnly = inRoot(opsHeader, R.id.chipTestOnly)
        tvStatTotal = inRoot(kpiHeader, R.id.tvStatTotal)
        tvStatPending = inRoot(kpiHeader, R.id.tvStatPending)
        tvStatToday = inRoot(kpiHeader, R.id.tvStatToday)
        tvStatLifetime = inRoot(kpiHeader, R.id.tvStatLifetime)
        navIndicator = find(R.id.navIndicator)
        tvSyncState = find(R.id.tvSyncState)
        btnSyncRetry = find(R.id.btnSyncRetry)

        try {
            val headers = listOfNotNull(opsHeader, kpiHeader)
            adapter = OrdersAdapter { order, action -> handleOrderAction(order, action) }
            adapter?.setHeaders(headers)
            list?.adapter = adapter

            swipeRefresh?.setColorSchemeColors(0xFF38BDF8.toInt(), 0xFF16A34A.toInt())
            swipeRefresh?.setProgressBackgroundColorSchemeColor(ContextCompat.getColor(this, R.color.ce_surface))
            swipeRefresh?.setOnRefreshListener { refreshAll() }
            swipeRefresh?.setOnChildScrollUpCallback { _, _ -> rvOrders?.canScrollVertically(-1) ?: false }

            find<View>(R.id.btnResetFilters)?.setOnClickListener { resetFilters() }
            find<View>(R.id.btnEmptySync)?.setOnClickListener { refreshAll() }
            wireRefreshStrip()
        } catch (t: Throwable) {
            notes.add("list setup failed: " + android.util.Log.getStackTraceString(t))
        }
    }

    private fun resetFilters() {
        searchQuery = ""
        etSearch?.setText("")
        hideExpired = false
        testOnly = false
        paintFilters()
        pickFilter("All")
    }

    private fun bindNav() {
        listOf(
            R.id.navAll to "All", R.id.navPending to "Pending", R.id.navPaid to "Paid",
            R.id.navDelivered to "Delivered", R.id.navRejected to "Rejected"
        ).forEach { (id, name) -> find<View>(id)?.setOnClickListener { pickFilter(name) } }
    }

    private fun pickFilter(name: String) {
        currentFilter = name
        val ids = mapOf(
            "All" to Triple(R.id.navAll, R.id.ivNavAll, R.id.tvLblAll),
            "Pending" to Triple(R.id.navPending, R.id.ivNavPending, R.id.tvLblPending),
            "Paid" to Triple(R.id.navPaid, R.id.ivNavPaid, R.id.tvLblPaid),
            "Delivered" to Triple(R.id.navDelivered, R.id.ivNavDelivered, R.id.tvLblDelivered),
            "Rejected" to Triple(R.id.navRejected, R.id.ivNavRejected, R.id.tvLblRejected)
        )
        ids.forEach { (key, trip) ->
            val on = key == name
            find<View>(trip.first)?.let { item ->
                item.isSelected = on
                item.setBackgroundColor(0)
                if (on) {
                    /* The glossy pill slides to the selected tab instead of blinking on. */
                    if (item.width == 0) item.post { moveNavIndicator(item) } else moveNavIndicator(item)
                }
            }
            val color = ContextCompat.getColor(this, if (on) R.color.ce_blue_active else R.color.ce_muted)
            find<ImageView>(trip.second)?.imageTintList = ColorStateList.valueOf(color)
            find<TextView>(trip.third)?.setTextColor(color)
        }
        applyFilter()
    }

    private fun moveNavIndicator(tab: View) {
        val ind = navIndicator ?: return
        val margin = (5 * resources.displayMetrics.density).toInt()
        val targetW = tab.width + margin * 2
        val targetX = (tab.left - margin).toFloat()
        val lp = ind.layoutParams
        if (lp.width != targetW) {
            val previousX = ind.translationX
            lp.width = targetW
            ind.layoutParams = lp
            ind.translationX = previousX
        }
        ind.animate().translationX(targetX).setDuration(220)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    /** Paint the new status straight away so the KPI numbers move before the next sync. */
    private fun applyLocalStatus(order: PurchaseOrder, paySt: String, ordSt: String) {
        allOrders = allOrders.map {
            if (it.purchaseId == order.purchaseId) it.copy(paymentStatus = paySt, orderStatus = ordSt) else it
        }
        updateStats()
        applyFilter()
    }

    private fun baseOrders(): List<PurchaseOrder> = allOrders.filter { it.purchaseId !in archivedIds }

    private fun updateStats() {
        val base = baseOrders()
        val now = System.currentTimeMillis()
        val pending = base.count {
            it.paymentStatus.equals("Pending", true) &&
                !Ui.isExpired(Ui.parseCreatedAt(it.createdAt), true, now)
        }
        /* 1.8.2: the headline counts approved payments only - a checkout that is still Pending,
           abandoned or unpaid must never move it. Pending has its own tile. */
        val paidList = base.filter { it.paymentStatus.equals("Paid", true) }
        val total = paidList.size
        val todayStart = Ui.startOfToday()
        val today = paidList
            .filter { Ui.parseCreatedAt(it.createdAt) >= todayStart && !Ui.isTestOrder(it) }
            .sumOf { it.price }
        fitStat(tvStatTotal, total.toString(), STAT_COUNT_MAX_SP, STAT_COUNT_MIN_SP)
        fitStat(tvStatPending, pending.toString(), STAT_COUNT_MAX_SP, STAT_COUNT_MIN_SP)
        fitStat(tvStatToday, Ui.rupees(today), STAT_MONEY_MAX_SP, STAT_MONEY_MIN_SP)
        fitStat(
            tvStatLifetime,
            Ui.rupees(paidList.filter { !Ui.isTestOrder(it) }.sumOf { it.price }),
            STAT_MONEY_MAX_SP, STAT_MONEY_MIN_SP
        )
        paintCounts(base)
        paintCapMeter(base)
    }

    private fun paintCounts(base: List<PurchaseOrder>) {
        val delivered = base.count { it.orderStatus.equals("Delivered", true) }
        val rejected = base.count {
            it.paymentStatus.equals("Rejected", true) || it.orderStatus.equals("Rejected", true)
        }
        val paid = base.count {
            it.paymentStatus.equals("Paid", true) && !it.orderStatus.equals("Delivered", true)
        }
        val pending = base.count { it.paymentStatus.equals("Pending", true) }
        find<TextView>(R.id.tvCntAll)?.text = base.size.toString()
        find<TextView>(R.id.tvCntPending)?.text = pending.toString()
        find<TextView>(R.id.tvCntPaid)?.text = paid.toString()
        find<TextView>(R.id.tvCntDelivered)?.text = delivered.toString()
        find<TextView>(R.id.tvCntRejected)?.text = rejected.toString()
    }

    private fun applyFilter() {
        val now = System.currentTimeMillis()
        var list = baseOrders()
        if (testOnly) list = list.filter { Ui.isTestOrder(it) }
        if (hideExpired) {
            list = list.filter {
                !Ui.isExpired(Ui.parseCreatedAt(it.createdAt), it.paymentStatus.equals("Pending", true), now)
            }
        }
        val needle = searchQuery.trim().lowercase().replace("\u20B9", "").trim()
        if (needle.isNotEmpty()) {
            list = list.filter { o ->
                val hay = (
                    o.purchaseId + " " + o.bookId + " " + o.whatsapp + " " + o.telegram + " " +
                        o.customerName + " " + fmt.format(o.price) + " " + o.bookTitle
                    ).lowercase()
                hay.contains(needle)
            }
        }
        list = when (currentFilter) {
            "Pending" -> list.filter { it.paymentStatus.equals("Pending", true) }
            "Paid" -> list.filter {
                it.paymentStatus.equals("Paid", true) && !it.orderStatus.equals("Delivered", true)
            }
            "Delivered" -> list.filter { it.orderStatus.equals("Delivered", true) }
            "Rejected" -> list.filter {
                it.paymentStatus.equals("Rejected", true) || it.orderStatus.equals("Rejected", true)
            }
            else -> list
        }
        adapter?.submit(list)
        if (list.isEmpty()) {
            emptyState?.visibility = View.VISIBLE
            tvEmpty?.text = if (baseOrders().isEmpty()) "No orders yet. Tap the strip above to sync."
            else "No orders match this filter."
        } else {
            emptyState?.visibility = View.GONE
        }
    }

    /* ------------------------------------------------------------------- sync */

    private fun wireRefreshStrip() {
        val strip = find<View>(R.id.refreshStrip) ?: return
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
        find<View>(R.id.btnSyncRetry)?.setOnClickListener { refreshAll() }
    }

    private fun setSyncState(text: String, retry: Boolean) {
        tvSyncState?.text = text
        btnSyncRetry?.visibility = if (retry) View.VISIBLE else View.GONE
    }

    private fun refreshAll(silentRefresh: Boolean = false) {
        if (!silentRefresh) swipeRefresh?.isRefreshing = true
        setSyncState("Syncing\u2026", retry = false)
        lifecycleScope.launch {
            try {
            val token = SupabaseApi.ensureFreshToken(store)
            if (token.isNullOrBlank()) {
                swipeRefresh?.isRefreshing = false
                goLogin()
                return@launch
            }
            currentConfig = SupabaseApi.fetchPaymentConfig(token)
            paintGateway()

            val res = SupabaseApi.fetchPurchases(token)
            swipeRefresh?.isRefreshing = false
            res.onSuccess { orders ->
                setSyncState("\u2191  Swipe up or tap to sync orders", retry = false)
                allOrders = orders
                store.lastSyncMs = System.currentTimeMillis()
                updateStats()
                applyFilter()
                paintIngestPill()
                ringForNewActivity(orders)
                lifecycleScope.launch {
                    val lifetime = SupabaseApi.fetchLifetimeRevenue(token)
                        ?: orders.filter { it.paymentStatus.equals("Paid", true) }.sumOf { it.price }
                    fitStat(tvStatLifetime, Ui.rupees(lifetime), STAT_MONEY_MAX_SP, STAT_MONEY_MIN_SP)
                }
            }.onFailure { err ->
                /* A failed fetch is shown, not a silent kick back to the login screen: the message
                   carries the HTTP status and the response body. Only a dead session (no token at
                   all) sends the console back to login. */
                val msg = err.message ?: "Failed to load orders"
                if (!silentRefresh) toast(msg)
                notes.add("orders fetch failed: " + msg)
                setSyncState("Sync failed \u00b7 " + msg.take(60), retry = true)
                paintIngestPill()
            }
            } catch (t: Throwable) {
                swipeRefresh?.isRefreshing = false
                notes.add("sync failed: " + android.util.Log.getStackTraceString(t))
            }
        }
    }

    /**
     * The coin alert, once per event: a new order appears, or an order turns Paid.
     * What has been seen is stored, so refreshing cannot re-ring anything.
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

    /* ------------------------------------------------------------------ siren */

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
            handler.postDelayed(stop, 2_400L)
        } catch (_: Exception) {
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

    /* ------------------------------------------------------------- permissions */

    private fun notificationsAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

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

    /* --------------------------------------------------------------- app lock */

    private fun bindLockGate() {
        lockGate = find(R.id.lockGate)
        etLockPin = find(R.id.etLockPin)
        tvLockError = find(R.id.tvLockError)
        find<View>(R.id.btnUnlock)?.setOnClickListener { tryUnlock() }
        find<View>(R.id.tvLockSignOut)?.setOnClickListener {
            hideLockGate()
            signOut()
        }
    }

    private fun paintLockIcon() {
        ivLockIcon?.setImageResource(if (store.lockEnabled) R.drawable.ic_lock else R.drawable.ic_lock_open)
        btnLock?.contentDescription =
            if (store.lockEnabled) "App lock on. Tap to lock now, long press to turn it off."
            else "App lock off. Tap to set a PIN."
    }

    private fun showLockGate() {
        val gate = lockGate ?: return
        etLockPin?.setText("")
        tvLockError?.text = ""
        gate.visibility = View.VISIBLE
        /* 1.7.2: when the phone has a fingerprint, the gate asks for it and keeps the PIN out of
           sight. The PIN only appears when biometrics is missing, fails, or he taps Use PIN. */
        val bio = biometricReady()
        etLockPin?.visibility = if (bio) View.GONE else View.VISIBLE
        find<View>(R.id.btnUnlock)?.visibility = if (bio) View.GONE else View.VISIBLE
        if (bio) {
            promptBiometric(
                "Unlock Crazy E-Books Admin",
                "Use your fingerprint",
                onSuccess = {
                    unlockedThisSession = true
                    hideLockGate()
                    paintLockIcon()
                },
                onFallback = { showPinFallback() }
            )
        } else {
            etLockPin?.requestFocus()
        }
    }

    private fun showPinFallback() {
        etLockPin?.visibility = View.VISIBLE
        find<View>(R.id.btnUnlock)?.visibility = View.VISIBLE
        etLockPin?.requestFocus()
    }

    private fun biometricReady(): Boolean = try {
        androidx.biometric.BiometricManager.from(this)
            .canAuthenticate(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    } catch (_: Throwable) {
        false
    }

    private fun promptBiometric(
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFallback: () -> Unit
    ) {
        try {
            if (!biometricReady()) { onFallback(); return }
            val prompt = androidx.biometric.BiometricPrompt(
                this,
                androidx.core.content.ContextCompat.getMainExecutor(this),
                object : androidx.biometric.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: androidx.biometric.BiometricPrompt.AuthenticationResult) {
                        onSuccess()
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        onFallback()
                    }
                }
            )
            val info = androidx.biometric.BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setNegativeButtonText("Use PIN")
                .setAllowedAuthenticators(androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK)
                .setConfirmationRequired(false)
                .build()
            prompt.authenticate(info)
        } catch (_: Throwable) {
            onFallback()
        }
    }

    /** 1.8.0: an alert tapped from the notification shade opens the console on that order. */
    private fun openNotificationTarget(from: Intent?) {
        try {
            val target = from?.getStringExtra(OrderAlerts.EXTRA_PURCHASE_ID).orEmpty()
            if (target.isBlank()) return
            etSearch?.setText(target)
            etSearch?.setSelection(etSearch?.text?.length ?: 0)
            toast("Showing order " + target)
        } catch (_: Throwable) {
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openNotificationTarget(intent)
    }

    private fun hideLockGate() {
        val gate = lockGate ?: return
        gate.visibility = View.GONE
    }

    private fun hashPin(pin: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(pin.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    private fun tryUnlock() {
        val saved = store.lockPinHash
        if (saved.isNullOrBlank()) {
            if (biometricReady()) {
                unlockedThisSession = true
                hideLockGate()
                paintLockIcon()
                return
            }
            store.lockEnabled = false
            unlockedThisSession = true
            hideLockGate()
            paintLockIcon()
            return
        }
        val typed = etLockPin?.text.toString()
        if (hashPin(typed) == saved) {
            unlockedThisSession = true
            hideLockGate()
            toast("Unlocked")
        } else {
            tvLockError?.text = "Wrong PIN. Try again."
            etLockPin?.setText("")
        }
    }

    private fun promptSetPin() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val p1 = EditText(this).apply {
            hint = "4-8 digit PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        val p2 = EditText(this).apply {
            hint = "Repeat PIN"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            maxLines = 1
        }
        box.addView(p1)
        box.addView(p2)
        AlertDialog.Builder(this)
            .setTitle("Set app lock PIN")
            .setMessage("The console asks for this PIN each time it is opened.")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val a = p1.text.toString().trim()
                val b = p2.text.toString().trim()
                when {
                    a.length < 4 -> toast("PIN must be at least 4 digits")
                    a != b -> toast("PINs do not match")
                    else -> {
                        store.lockPinHash = hashPin(a)
                        store.lockEnabled = true
                        paintLockIcon()
                        unlockedThisSession = false
                        showLockGate()
                        toast("App lock on")
                    }
                }
            }
            .show()
    }

    /* ------------------------------------------------------------ order actions */

    private fun handleOrderAction(order: PurchaseOrder, action: String) {
        when (action) {
            "approve" -> confirmStatus(order, "Approve payment?", "Mark #${order.purchaseId} as Paid & Approved?", "Paid", "Approved")
            "reject" -> confirmStatus(order, "Reject order?", "Mark #${order.purchaseId} as Rejected?", "Rejected", "Rejected")
            "deliver" -> confirmStatus(order, "Mark delivered?", "Mark #${order.purchaseId} as Delivered?", "Paid", "Delivered")
            "delete" -> confirmArchive(order)
        }
    }

    private fun confirmStatus(order: PurchaseOrder, title: String, msg: String, paySt: String, ordSt: String) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Confirm") { _, _ ->
                lifecycleScope.launch {
                    val token = SupabaseApi.ensureFreshToken(store) ?: return@launch
                    SupabaseApi.updateOrderStatus(token, order.purchaseId, paySt, ordSt)
                        .onSuccess {
                            applyLocalStatus(order, paySt, ordSt)
                            toast("Order updated: $paySt \u00B7 $ordSt")
                            refreshAll(silentRefresh = true)
                        }
                        .onFailure { err -> toast(err.message ?: "Update failed") }
                }
            }
            .show()
    }

    private fun confirmArchive(order: PurchaseOrder) {
        AlertDialog.Builder(this)
            .setTitle("Archive this order?")
            .setMessage("#${order.purchaseId} \u00B7 ${Ui.rupees(order.price)}\n\nIt hides now and is removed for good in 5 seconds unless you undo.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Archive") { _, _ -> archiveOrder(order) }
            .show()
    }

    /** Hide now, delete from the database only after the 5 second undo window closes. */
    private fun archiveOrder(order: PurchaseOrder) {
        archivedIds.add(order.purchaseId)
        updateStats()
        applyFilter()

        /* A second archive inside the 5 second window commits the first one right away
           instead of leaving it hidden forever. */
        pendingArchive?.let { previous ->
            archiveHandler.removeCallbacks(previous)
            previous.run()
        }
        val commit = Runnable {
            pendingArchive = null
            lifecycleScope.launch {
                val token = SupabaseApi.ensureFreshToken(store) ?: return@launch
                SupabaseApi.deleteOrder(token, order.purchaseId)
                    .onSuccess { refreshAll(silentRefresh = true) }
                    .onFailure { err ->
                        toast(err.message ?: "Delete failed")
                        archivedIds.remove(order.purchaseId)
                        updateStats()
                        applyFilter()
                    }
            }
        }
        pendingArchive = commit
        archiveHandler.postDelayed(commit, 5_000L)

        val root = find<View>(R.id.rootFrame)
        if (root != null) {
            val bar = Snackbar.make(root, "Order archived", 5_000)
            bar.setAction("Undo") { undoArchive(order) }
            navBar?.let { bar.setAnchorView(it) }
            bar.setBackgroundTint(ContextCompat.getColor(this, R.color.ce_surface))
            bar.setTextColor(ContextCompat.getColor(this, R.color.ce_text))
            bar.setActionTextColor(ContextCompat.getColor(this, R.color.ce_blue_active))
            bar.show()
        }
    }

    private fun undoArchive(order: PurchaseOrder) {
        pendingArchive?.let { archiveHandler.removeCallbacks(it) }
        pendingArchive = null
        archivedIds.remove(order.purchaseId)
        updateStats()
        applyFilter()
        toast("Order restored")
    }

    /* ----------------------------------------------------------------- account */

    private fun showAccountSheet() {
        val dialog = android.app.Dialog(this)
        dialog.setContentView(R.layout.dialog_account)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val w = (resources.displayMetrics.widthPixels * 0.92f).toInt()
        dialog.window?.setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.findViewById<TextView>(R.id.tvAccountEmail)?.text = store.email ?: SupabaseApi.ADMIN_EMAIL
        /* 1.8.5: the three alert states live here now, one line each, tap to fix the ones that are off. */
        try {
            val host = dialog.findViewById<TextView>(R.id.tvAccountEmail)?.parent as? ViewGroup
            if (host != null) {
                fun stateLine(label: String, ok: Boolean, fix: () -> Unit) {
                    val tv = TextView(this)
                    tv.text = label + ": " + (if (ok) "on" else "fix now")
                    tv.textSize = 11f
                    tv.setPadding(0, 10, 0, 2)
                    tv.setTextColor(ContextCompat.getColor(this, if (ok) R.color.ce_ok_text else R.color.ce_warn_text))
                    if (!ok) tv.setOnClickListener { try { fix() } catch (_: Throwable) { } }
                    host.addView(tv)
                }
                stateLine("Notifications", notificationsAllowed()) {
                    notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                stateLine("Background running", isIgnoringBatteryOptimizations()) {
                    requestBatteryExemption()
                }
                stateLine("Registered with server", tokenRegistered()) {
                    CebMessagingService.sync(this)
                    toast("Checking the push token now")
                }
            }
        } catch (_: Throwable) { }

        /* 1.6.9: push has to say what it did. One line, the live state, and a tap to try again. */
        try {
            val host = dialog.findViewById<TextView>(R.id.tvAccountEmail)?.parent as? ViewGroup
            if (host != null) {
                val tvPush = TextView(this).apply {
                    text = "Push: " + CebMessagingService.statusText(this@MainActivity)
                    textSize = 11f
                    setPadding(0, 10, 0, 2)
                }
                host.addView(tvPush)
                val btnPush = TextView(this).apply {
                    text = "Retry push registration"
                    textSize = 11f
                    setPadding(0, 2, 0, 10)
                    setTextColor(0xFF1D4ED8.toInt())
                    setOnClickListener {
                        CebMessagingService.sync(this@MainActivity)
                        tvPush.text = "Push: " + CebMessagingService.statusText(this@MainActivity)
                        toast("Checking the push token again")
                    }
                }
                host.addView(btnPush)
            }
        } catch (_: Throwable) {}
        dialog.findViewById<TextView>(R.id.btnAccountClose)?.setOnClickListener { dialog.dismiss() }
        dialog.findViewById<View>(R.id.rowTestSiren)?.setOnClickListener {
            toast("Siren test")
            startSiren()
        }

        val sw = dialog.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.swSiren)
        if (sw != null) {
            sw.isChecked = store.sirenEnabled
            dialog.findViewById<View>(R.id.rowSiren)?.setOnClickListener { sw.isChecked = !sw.isChecked }
            sw.setOnCheckedChangeListener { _, on ->
                store.sirenEnabled = on
                if (!on) stopSiren()
            }
        }

        val tvBat = dialog.findViewById<TextView>(R.id.tvBatteryState)
        val okBat = isIgnoringBatteryOptimizations()
        if (tvBat != null) {
            tvBat.text = if (okBat) "On" else "Fix"
            tvBat.setTextColor(
                ContextCompat.getColor(
                    this,
                    if (okBat) R.color.ce_ok_text else R.color.ce_warn_text
                )
            )
        }
        dialog.findViewById<View>(R.id.rowBatteryOpt)?.setOnClickListener {
            dialog.dismiss()
            requestBatteryExemption()
        }
        dialog.findViewById<View>(R.id.rowSignOut)?.setOnClickListener {
            dialog.dismiss()
            signOut()
        }
        dialog.show()
    }

    private fun signOut() {
        OrderAlerts.cancel(this)
        OrderWatchService.stop(this)
        store.clear()
        goLogin()
    }

    private fun goLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }

    /* ---------------------------------------------------------------- lifecycle */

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
            try { CebMessagingService.sync(this) } catch (_: Throwable) { }
        }
        paintIngestPill()
        try { maybeRunAlertSetup() } catch (_: Throwable) { }
        paintThemeIcon()
        statusHandler.removeCallbacks(statusTicker)
        statusHandler.postDelayed(statusTicker, 5_000L)
        if (store.lockEnabled && !unlockedThisSession) showLockGate()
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

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    /* ------------------------------------------- 1.8.1: alert health, three pills */

    private var lastPromptStep = ""

    private fun tokenRegistered(): Boolean =
        try { CebMessagingService.statusText(this).startsWith("registered") } catch (_: Throwable) { false }

    /** Walks him through the three switches once, in order, each with its own system prompt. */
    private fun maybeRunAlertSetup() {
        if (!store.isLoggedIn()) return
        val step = when {
            !notificationsAllowed() -> "notif"
            !isIgnoringBatteryOptimizations() -> "bg"
            Health.isOemDevice() && !store.autoStartDone -> "oem"
            else -> ""
        }
        if (step.isEmpty()) { store.setupSeen = true; return }
        if (step == lastPromptStep) return
        lastPromptStep = step
        when (step) {
            "notif" -> AlertDialog.Builder(this)
                .setTitle("Allow alerts")
                .setMessage("Android needs your permission before any order alert can appear. Tap Allow on the next screen.")
                .setPositiveButton("Allow") { _, _ -> notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }
                .setNegativeButton("Later", null)
                .show()
            "bg" -> AlertDialog.Builder(this)
                .setTitle("Let it run in the background")
                .setMessage("Without this, " + Health.oemLabel() + " freezes the app and alerts stop arriving. Choose Allow on the next screen.")
                .setPositiveButton("Open") { _, _ -> requestBatteryExemption() }
                .setNegativeButton("Later", null)
                .show()
            else -> AlertDialog.Builder(this)
                .setTitle("Allow auto-start")
                .setMessage(Health.oemLabel() + " stops apps from starting on their own. On the next screen turn on auto-start for Crazy E-Books Admin.")
                .setPositiveButton("Open") { _, _ ->
                    store.autoStartDone = true
                    if (!Health.openAutoStart(this)) toast("Open Settings > Apps > Crazy E-Books Admin > Auto-start")
                }
                .setNegativeButton("Later", null)
                .show()
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

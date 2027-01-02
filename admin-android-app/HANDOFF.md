# Admin APK hand-off

Last hand-off marker: 2026-12-30T09:38:15Z

This file exists so the build workflow runs when a hand-off is requested: the workflow only
starts for pushes that touch admin-android-app/**, and an empty commit does not.

Phase 1 marker: 2026-12-30T10:01:04Z

Phase 2/3/4 hand-off marker: 2026-12-30T10:33:04Z

## 1.6.1 phase 2-4 (the UI spec)

- Header rebuilt to the spec: 58dp, 38x38 logo, name + account line with privacy blur
  (blur + c***@gmail.com mask), privacy button, app lock button, alerts ON/OFF pill.
  The old refresh / lifetime / siren-switch / theme-toggle row is gone from the header.
- Operations card replaces the old switch card: FAMPAY AUTO-VERIFY pill, ingest health pill
  (OK / DELAYED / NO-MATCH, tap opens the sheet), 24h cap meter (0-7 green, 8-9 amber,
  10 crimson), search box, Hide Expired and Test Only chips.
- KPI strip: four 64dp tiles (Orders / Pending / Paid / Revenue), reactive.
- Order cards: five rows (id + amount pill, title + status badge, name/WA + time,
  Approve/Reject, Copy/Chat/Delete). Delete = confirm + 5 second undo snackbar; the row is
  only removed from the database when the window closes.
- Sync strip and the 58dp five tab bottom nav with counts, active tab in #38BDF8.
- Ingest health bottom sheet holds the endpoint, last successful sync, the label check,
  the realtime state, and the Doze Fix button (relocated off the main canvas).
- App lock gate: 4-8 digit PIN, full screen overlay, auto locks on resume.

## 1.6.2 - crash on launch fix attempt and self-reporting startup

- versionCode 18, versionName 1.6.2.
- Startup is now built in named steps (header, feed, operations card, lock gate, nav, pills,
  filters, watch service, first sync, app lock). A step that throws is recorded with its stack
  trace and the rest of the console still comes up, so a single bad section can no longer turn
  into "keeps stopping".
- CebApp installs an uncaught exception handler that writes the exception and full stack trace
  to files/crash-last.txt.
- CrashActivity shows that text in a scrollable screen with a "Copy crash report" button and a
  way back into the console. LoginActivity shows it first if the previous run died.
- Removed the AppCompatDelegate night mode call from MainActivity.onCreate (the theme is already
  dark-only); the privacy blur call is now wrapped so it cannot throw.

### Likely cause of the 1.6.1 crash on launch

`MainActivity.paintPrivacy()` referenced `android.graphics.RenderEffect` directly. That class only
exists from Android 12 (API 31), and older ART builds can fail to verify a method that mentions a
missing class, which kills the app at launch with NoClassDefFoundError even though the call itself
sat behind an SDK_INT check. The blur now lives in its own file (`Blur.kt`, annotated
`@RequiresApi(31)`) and is only touched after the SDK check, so pre-12 devices never load it. The
masked address (c***@gmail.com) is unaffected and is the real protection.

1.6.2 hand-off marker: 2026-12-30T11:07:51Z

## 1.6.3 - the lateinit crash, fixed properly

The crash was `lateinit property tvGwActiveLabel has not been initialized`, thrown from the sync
coroutine. Every view property in MainActivity is now nullable (`TextView?`, `View?`) and every
paint call skips itself when its view is missing, so no view lookup can throw again.

- New `find(id)` / `inRoot(root, id)` helpers: they return null and record "missing view: <name>"
  instead of leaving a lateinit property unset.
- bindFeed now binds the operations-card and KPI views FIRST, before any adapter or RecyclerView
  work, and wraps the header inflate and the list setup in their own try/catch. A failure in one
  cannot leave the pills unbound.
- The sync coroutine is wrapped in try/catch: a UI problem during a sync is recorded, never thrown.
- The ingest sheet, the account sheet and the order card adapter all use null-safe lookups; a row
  that fails to bind is logged and skipped instead of killing the list.
- Anything missing or failing is listed in the startup report, which the crash screen shows with
  the Copy button.
- versionCode 19, versionName 1.6.3.

1.6.3 hand-off marker: 2026-12-30T11:23:26Z

## 1.6.4 - the header inflate crash, fixed

His 1.6.3 startup report named it exactly:

    header inflate failed: android.view.InflateException: Binary XML file line #9 in
    layout/item_ops_header ... Caused by: java.lang.IllegalStateException: RecyclerView has no
    LayoutManager at RecyclerView.generateLayoutParams

The header layouts contain no RecyclerView (checked: 0 in both). The failure was the inflate
*call*: `inflate(item_ops_header, rvOrders, false)` asks the list for LayoutParams, and a
RecyclerView refuses to generate them until it has a LayoutManager. The manager was being set
after the headers were inflated, so the first inflate threw and every header view after it was
missing - which is why the lateinit crash followed.

Fixed order in bindFeed: LayoutManager first, then itemAnimator, then the two headers, then the
adapter. `inflateHeader()` also falls back to inflating without a parent if the list ever refuses,
so the card cannot be lost.

Static checks run before the push (not assumed):
- item_ops_header.xml and item_kpi_header.xml contain 0 RecyclerView tags.
- every id bindFeed looks up (17) is declared in exactly one of activity_main.xml,
  item_ops_header.xml, item_kpi_header.xml.
- no id is declared twice across those three files.
- no id used in MainActivity is missing from every layout.
Result: PASS.

versionCode 20, versionName 1.6.4.

1.6.4 hand-off marker: 2026-12-30T13:07:32Z

## 1.6.5 - login was being blocked by my own crash screen

Diff against the 1.6.0 login path (git diff 7c2c3ba): LoginActivity, SessionStore, SupabaseApi and
activity_login.xml are otherwise unchanged. SessionStore only gained new fields; no field was
renamed, and saveAuth/isLoggedIn are byte-identical. So the login call itself was never broken.

What was broken: 1.6.3 added a "show the crash report before anything else" branch at the top of
LoginActivity.onCreate. Any crash file on disk (and the 1.6.3 crash wrote one) sent every launch to
the crash screen instead of the login form, and MainActivity could write a new report on every
start, so the loop kept coming back. That is gone:

- LoginActivity always shows the login form. The saved report is behind a quiet "Login diagnostics"
  button under Sign In, and only opens when tapped.
- MainActivity no longer opens the crash screen by itself: it saves the report and shows a toast.
  A startup failure that stops the console from drawing finishes the activity back to login.
- A failed orders fetch no longer bounces to login on any 401. The message (HTTP status plus the
  response body) is shown as a toast and saved in the report; only a missing session goes to login.
- A failed sign-in now shows the full reason on screen: "Sign-in failed (HTTP 400). Invalid login
  credentials" and so on, with the status and body, and the same text is saved for copying.

Checked from outside the app: the Supabase project answers with the app's anon key
(GET payment_settings returned 200), and the auth endpoint returns HTTP 400 invalid_credentials for
a deliberately wrong password, so the endpoint and key are healthy and reachable.

versionCode 21, versionName 1.6.5.

1.6.5 hand-off marker: 2026-12-30T14:22:17Z

## 1.6.6 - light/dark switch, glossy surfaces, and the rest of the round

Login is untouched: 1.6.5's LoginActivity, SessionStore and SupabaseApi are exactly as they were.

Theme
- values/colors.xml is now the LIGHT token set and values-night/colors.xml the DARK one, same token
  names, so every surface flips together. Theme parent is Theme.Material3.DayNight.NoActionBar with
  windowLightStatusBar set per mode.
- The saved choice is applied in CebApp before any activity exists (no flash, no recreate loop).
- New light/dark button in the header (34dp, sun/moon icon) next to the lock button; it writes the
  preference and calls setDefaultNightMode, so the whole app switches.
- Order status badges, snackbar, sync spinner and the account sheet now read their colours from the
  theme tokens instead of hard-coded hex, so light mode keeps its contrast.

Gloss
- Every surface is a layered glass drawable: translucent surface, specular sheen across the top,
  hairline rim. Cards 18dp, KPI tiles 14dp, inputs and soft buttons 11-12dp, sheet 24dp, nav
  indicator 14dp, pills 999dp. The order card is a transparent card shell around the glass panel.

Notifications
- The foreground service no longer runs as a foreground service and no longer posts the permanent
  "Payment Alerts Active" notification. It keeps the live feed connected while the console is open;
  the 2 minute alarm does the background check. Both paths post a notification only for a new order
  or an order turning Paid, which is what OrderWatch already enforced.
- CebApp cancels the old notification id once, so upgrades clear it.

Revenue
- KPI strip is now Orders | Pending | Today | Lifetime, with the 0/10 FamPay cap meter still in the
  operations card. Today is the sum of paid orders created today; Lifetime comes from the database
  total with the loaded rows as fallback.

Order cards
- Delivery link button (visible once an order is Paid or Delivered) copies a ready-to-send message:
  order id, book title and the store link. There is no per-order page on the site, so no fake URL.
- "DELIVERY DONE" pill next to the status badge when the order is delivered.
- Chat opens WhatsApp with the buyer's number and the order id plus book name already written.
- Approve / Reject / Mark Delivered paint the new status locally first, so the KPI numbers move
  immediately, then the silent sync confirms it.

Nav and feed
- Bottom bar is a glossy bar with a sliding pill indicator that animates to the selected tab.
- Empty state has Reset Filters and Sync Now.
- Sync strip shows "Syncing…" while a refresh runs, the normal hint when idle, and "Sync failed · …"
  with a one-tap Retry when a fetch fails.

Already there, verified rather than rebuilt
- Ingest pill opens the health sheet with last sync, gateway endpoint and Doze Fix.
- 15 minute Expired badge without deleting.
- Delete asks first, then archives with a 5 second Undo; the row is only removed when the window ends.

versionCode 22, versionName 1.6.6.

1.6.6 hand-off marker: 2026-12-30T15:44:17Z

## 1.8.9 - the stat tiles stop cutting the amount off

His screenshot showed "₹1568...." in the Today and Lifetime tiles: the number was ellipsised
instead of shrinking. The layout had autoSizeTextType on those TextViews, but it did not shrink
the amount on the phone, so the size is now worked out in code.

- `MainActivity.fitStat(tv, text, maxSp, minSp)`: sets the text, clears the ellipsis, then measures
  the real text width at maxSp and scales the size down (0.98 safety margin) until it fits the
  tile, never below minSp. If the tile has no width yet on the first paint it re-runs once after
  layout. A longer amount simply gets a smaller number; a tile can never show "...".
- Count tiles (Approved, Pending): fixed 17sp, weight 0.82 - a count is never long.
- Rupee tiles (Today, Lifetime): 18sp max, 8sp floor, weight 1.18 - the wider share goes to the
  amounts, so a lakh-scale number still reads.
- Row spacing: 8dp above the row, 8dp between tiles, 66dp tall, 1dp between number and label.
- Nothing else changed: header, operations card, order cards, buttons, bottom bar untouched.
- versionCode 38, versionName 1.8.9, same signing key as 1.8.8.

1.8.9 hand-off marker: 2027-01-02T11:15:00Z

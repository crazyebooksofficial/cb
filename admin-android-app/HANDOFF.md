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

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

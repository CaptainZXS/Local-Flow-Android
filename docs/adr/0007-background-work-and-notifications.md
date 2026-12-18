# ADR 0007 — Background work, notifications, and alert dedupe

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §3.9.2, §3.9, Q12 default; Android battery/background restrictions

## Decision

1. Monitor Mode runs **no foreground service** and does not request battery-optimization exemptions. Network
   observation and an in-process fallback ticker run while the app process is alive.
2. `MonitorSnapshotWorker` is a best-effort `CoroutineWorker` scheduled as unique periodic work
   `localflow_background_check` with intervals from `backgroundCheckMinutes` (Off / 15 / 30 / 60 / 360 minutes; default
   30). It performs a lightweight reconcile/state snapshot, never runs reachability probes for all rules, and returns
   success/failure without retry loops. Android may delay or skip runs (Doze/OEM); the UI states this.
3. Notification channel `localflow_alerts` is created in `Application.onCreate`. `POST_NOTIFICATIONS` (API 33+) is
   requested contextually from Settings with rationale; denial is handled gracefully and core functionality does not
   depend on it. In-app Snackbars/banners always work.
4. Alert policy is pure and deduped: notify only when the failure fingerprint (managed packages that are missing,
   need baseline review, or have `BLOCKED_OR_FAILED` status; invalid stored IP rules) is non-empty and differs from the
   last-notified fingerprint persisted in DataStore. Initial load and unchanged failures do not notify; recovery then
   recurrence notifies again.
5. `autoRecovery` is persisted for Windows-bundle compatibility; in Monitor Mode it has no routing effect and Settings
   says so.
6. Settings actions "Run verification now" and "Reapply policies now" re-evaluate Monitor Mode state and never claim
   route installation.

## Consequences

- No persistent notification is shown in normal Monitor Mode use.
- Background notifications may be delayed/skipped by the OS; this is documented, not hidden.

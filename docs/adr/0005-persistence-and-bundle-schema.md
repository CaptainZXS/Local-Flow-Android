# ADR 0005 — Persistence and configuration bundle schema

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §3.11, §5.4, Q12/Q14 defaults; Windows reference §11.1–11.3

## Decision

1. **Settings** use DataStore Preferences (`localflow_settings`) with explicit keys and normalization:
   `log_level` (`debug/info/warn/error`, default `info`), `notify_on_failure` (true), `auto_recovery` (true),
   `foreground_poll_seconds` (30, clamp 5–3600), `background_check_minutes` (0, 15, 30, 60, 360; default 30),
   `operating_mode` (`MONITOR` only in this build), `tunnel_scope` (`ALL_EXCEPT_WI_FI_ONLY`), plus internal
   `last_notified_failure_fingerprint`.
2. **IP rules** and **app rules** live in Room (schema version 1) with unique indexes on `ip` and `packageName`,
   epoch-millis timestamps, and no runtime status columns. IDs are 16 lowercase hex characters from 8 secure random
   bytes. App rules are capped at 256. Schema JSON is exported to `core/data/schemas`; future schema changes require a
   documented `Migration`.
3. **Diagnostic history** is a bounded Room table capped at 50 reports and excluded from export.
4. **Logs** rotate at 2 MiB with one backup in app-private storage plus a 300-entry memory ring; activity keeps 150
   entries in memory. Logs contain no secrets, payloads, credentials, SSID/BSSID/MAC, or location.
5. **Bundle format** is the flexible LocalFlow `version: 1` JSON shape:
   `app`, `version`, `exportedAt`, `config.settings` (Windows-known keys plus Android keys), `rules`, `appRules`.
   Import uses `ignoreUnknownKeys = true`, validates `app` empty or `LocalFlow`, rejects versions > 1, rejects > 2048
   raw IP rules or > 4096 raw app rules, sanitizes invalid/duplicate entries with counts, and replaces settings + rules
   wholesale with rollback on failure.
6. Window-only app rules (`path`, no `packageName`) are **skipped** with a summary line
   (`N app policies skipped (platform-specific executable paths are not portable)`); they are never converted to fake
   package names. Android app rules include `packageName`; Windows importers may skip them likewise.
7. Export/import use the Storage Access Framework off the main thread; import reads with a 2 MiB cap; no runtime
   network/VPN status, logs, history, or secrets are exported. `android:allowBackup="false"`.

## Consequences

- Windows-origin bundles import shared settings and IP rules faithfully and report skipped app policies.
- Round-trip export/import of Android bundles is lossless for settings, IP rules, and app rules.

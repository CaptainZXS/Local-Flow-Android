# ADR 0002 — Monitor Mode only in the first release; LocalFlow VPN Mode deferred

- **Status:** Accepted (Q1 default applied)
- **Date:** 2026-12-18
- **Decision drivers:** Android single-VPN-slot rule, guide §0.2, §3.4.2, §3.7.3, §6 Q1/Q4/Q5/Q6; product safety

## Decision

1. The first Android release is **Monitor Mode only**.
2. No `VpnService` is declared, started, or requested for consent. No VPN permission prompt is shown. There is no
   drop-only TUN and no placeholder VPN toggle.
3. `SUPPORTS_LOCALFLOW_VPN = false` is a documented build-level feature flag. `OperatingMode.LOCALFLOW_VPN` exists in
   the domain model and import schema for forward compatibility, but selecting it is rejected with a
   `PlatformUnsupported` error and the Settings UI shows the option as **UNAVAILABLE IN THIS BUILD**.
4. Imported bundles requesting `LOCALFLOW_VPN` are normalized to `MONITOR` and reported in the import summary.
5. A future LocalFlow VPN Mode requires an explicit product decision, a selected and security-reviewed encrypted
   upstream tunnel engine, verified `excludeRoute` semantics (API 33+), foreground-service type validation, and device
   proof of fail-closed no-leak behavior. None of these are claimed now.

## Consequences

- Dashboard, IP Rules, App Selection, VPN Detection, Settings, and About all state the Monitor Mode boundary honestly.
- IP rules stay `CONFIGURED`/`PLANNED`/`DISABLED`; app policies stay `CONFIGURED`/`DISABLED` (or `BLOCKED_OR_FAILED` for
  missing packages/invalid data); `ROUTE_APPLIED` and `CONNECTIVITY_VERIFIED` are never assigned to rule cards.
- The engine/status classifier still encodes future VPN-mode branches, but no code path can activate them in this build.

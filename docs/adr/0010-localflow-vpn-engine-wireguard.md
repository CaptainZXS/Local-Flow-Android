# ADR 0010 — LocalFlow-owned VPN via the official WireGuard Android tunnel library

- **Status:** Accepted and implemented (JVM/build verified; real-device verification BLOCKED — no adb/device/emulator)
- **Date:** 2026-12-20
- **Implementation correction (2026-12-20):** While LocalFlow's own WireGuard VPN service is
  running, `GoBackend` exposes `isAlwaysOn()` and `isLockdownEnabled()`; the controller queries
  them and stores nullable `alwaysOn`/`lockdownEnabled` values in the runtime snapshot
  (`lockdownStateObservable = lockdownEnabled != null`). They remain null/unobservable when
  disconnected or if the query fails, and are never inferred from another VPN. Earlier text
  saying lockdown is not observable at all is superseded by this correction.
- **Decision drivers:** product requirement for genuine per-app VPN inclusion/exclusion and
  real tunnel forwarding; guide §3.5; AGENTS.md “no fake VPN / no unvetted dependency”;
  Android one-VPN-per-profile constraint.
- **Amends:** ADR 0002 (“Monitor Mode only; no VpnService”) — Monitor Mode remains the default
  and safe mode, but LocalFlow VPN Mode is now backed by a real tunnel engine and user consent.

## Context

The previous build only saved app policies and the evaluator never returned `ENFORCED`.
Android's public networking APIs (Option A) cannot move another application's traffic or change
another VPN. A LocalFlow-owned `VpnService` (Option B) can system-enforce per-app VPN
inclusion/exclusion, but only if packet forwarding is performed by a real upstream tunnel
engine. Inventing a protocol or shipping a drop-only TUN is forbidden by project policy.

## Decision

Integrate the **official WireGuard Android tunnel library**
`com.wireguard.android:tunnel:1.0.20260102` (Maven Central, Apache-2.0) as the upstream tunnel
engine.

- The library ships `GoBackend` and its own `GoBackend$VpnService`
  (`BIND_VPN_SERVICE`, `exported=false`, minSdk 24) and native `wireguard-go` libraries for
  `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`.
- It implements real WireGuard encryption/forwarding, `VpnService.prepare()` consent checks,
  TUN establishment, `protect()` for tunnel sockets, DNS/MTU/route configuration, and
  `IncludedApplications`/`ExcludedApplications` per-app lists through Android's official
  `addAllowedApplication` / `addDisallowedApplication`.
- LocalFlow compiles its persisted app policies into a single allowed or disallowed list
  (legacy `ALL_EXCEPT_WI_FI_ONLY` wire value = disallowed scope for `BYPASS_VPN` apps plus
  LocalFlow; `ONLY_THROUGH_VPN` = allowed scope for `THROUGH_VPN` apps), always excluding
  LocalFlow's own package from its tunnel.
- WireGuard profiles are user-supplied, validated, and encrypted at rest with an Android
  Keystore AES/GCM key; secrets are never logged or exported.
- LocalFlow does not add a duplicate foreground VPN service. The library's service is the
  actual VPN owner and its lifecycle/callbacks drive LocalFlow's runtime state.

## Alternatives rejected

- **Implement a tunnel protocol ourselves:** unsafe and unnecessary; no custom crypto/protocol.
- **Drop-only or placeholder TUN:** forbidden; would fake a VPN.
- **Root/privileged workarounds / accessibility abuse / shell route manipulation:** forbidden.
- **Controlling another VPN app (Option C):** Android exposes no supported API; provider internal
  hooks (e.g. WireGuard client's internal broadcast receiver) are undocumented for third parties
  and not used. Standard WireGuard `.conf` import is accepted as upstream configuration instead.
- **Device owner (Option D):** requires full managed-device provisioning; documented only.

## Known limitations accepted

- No `excludeRoute()` hook in `GoBackend`: IP-rule `BYPASS_VPN` destination exclusions inside
  LocalFlow VPN are not enforced; rules remain configuration-only and must say so.
- No upstream transport pinning: `GoBackend` sets underlying networks to null and does not
  expose its tunnel socket; per-app `WIFI_ONLY` / `MOBILE_DATA_ONLY` remain unsupported (blocked
  when the transport is unavailable), and VPN + network combos are `PARTIALLY_SUPPORTED`.
- The engine has no per-app traffic verification API. `ENFORCED` means the package is
  included in / excluded from the established Android VPN interface plan (system-enforced
  package routing), not packet-capture proof.
- Lockdown/always-on state is exposed by the engine only while LocalFlow's own VPN service
  runs; when disconnected or the query fails it is reported as not observable, never assumed.

## Consequences

- LocalFlow VPN Mode is available when a valid WireGuard profile is imported and the user
  grants consent; Monitor Mode remains available and default until the user selects VPN Mode.
- New dependency and native libraries increase APK size (~5.6 MB compressed AAR; native ABIs for
  four architectures).
- `VpnRuntimeSnapshot` is runtime-only state; never persisted or exported.
- Verification completed in this environment: 177 test executions / 123 unique test methods
  passed (`./gradlew test`), `./gradlew lint` passed with 0 errors across modules
  (`network:vpn` 0 issues), and `assembleDebug` produced
  `app/build/outputs/apk/debug/app-debug.apk`. Real-device install/consent/tunnel/packet
  verification is BLOCKED (no `adb`, device, or emulator) and is not claimed.
- Policy edits while connected trigger plan recompilation and interface re-establishment; apply
  failures are surfaced, not silently discarded.

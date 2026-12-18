# LocalFlow Android — Requirements Checklist

Status labels: **IMPLEMENTED**, **PARTIALLY IMPLEMENTED**, **PLANNED**, **NOT SUPPORTED**, **VERIFIED**, **NOT VERIFIED**.
This checklist is updated as the implementation and verification progress.

## Phase 0 — Discovery and architecture

| Requirement | Status | Evidence |
|---|---|---|
| Read `ANDROID_DEVELOPMENT_GUIDE.md` completely | VERIFIED | Read all 2,486 lines |
| Read `BACKEND_AND_NETWORKING.md` completely | VERIFIED | Read all 1,011 lines |
| Read `AGENTS.md`; note missing `README.md` | VERIFIED | `README.md` absent; created during Phase 0 |
| Inspect repository and Git history | VERIFIED | 3 existing commits, branch `main`, remote `origin` |
| Verify Android SDK/JDK/Gradle | VERIFIED | JDK 17.0.20.1, Gradle 8.14.3, SDK 36, build-tools 35.0.0; `adb` is a 0-byte stub, no device |
| Package `com.localflow.android`, version `1.0.0`, code `1` | VERIFIED | `app/build.gradle.kts` |
| SDK `compileSdk/targetSdk 36`, `minSdk 29`, Java 17 | VERIFIED | Version catalog + app build |
| Monitor Mode as initial release scope | VERIFIED | ADR 0002, engine, UI copy |
| LocalFlow VPN Mode deferred / unavailable | VERIFIED | ADR 0002; feature flag false; no `VpnService` declared/started |
| ADRs recorded | VERIFIED | `docs/adr/0001`–`0009` |
| Localhost preview mechanism verified | VERIFIED | `web-preview/` served on `0.0.0.0:4173` via `start-preview.sh` |

## Phase 1 — Foundation and design system

| Requirement | Status | Notes |
|---|---|---|
| Gradle multi-module project, version catalog, wrapper | IMPLEMENTED | Modules under `core/`, `network/`, `feature/`, `app/` |
| Kotlin 1.9.22, Compose compiler 1.5.10, AGP 8.11.0 | IMPLEMENTED | Workspace-mandated toolchain |
| Compose + Material 3 + Navigation Compose + Lifecycle | IMPLEMENTED | Single Activity, Navigation Compose |
| Hilt dependency injection | IMPLEMENTED | App graph + ViewModels |
| DataStore settings with normalization | IMPLEMENTED | `SettingsRepository` |
| Room IP rules, app rules, diagnostic history | IMPLEMENTED | DB v1, exported schemas, unique indexes |
| LocalFlow palette, typography, shapes, components | IMPLEMENTED | `core/designsystem` exact hex tokens |
| Adaptive navigation (compact/medium/expanded) | IMPLEMENTED | Bottom bar / rail / permanent drawer; 7 exact names on expanded |
| Edge-to-edge, insets, predictive back, no orientation lock | IMPLEMENTED | `enableEdgeToEdge`, Compose insets |
| Brand adaptive icon, splash, in-app logo | IMPLEMENTED | Vector S-curve mark, gradient background, dark splash |
| Rotating log system + activity ring | IMPLEMENTED | 2 MiB × 1 backup + 300-entry ring; 150 activity ring |
| Configuration import/export codec | IMPLEMENTED | Bundle v1, unknown-field tolerance, Windows app-rule skip summary |

## Phase 2 — REAL network observation

| Requirement | Status | Notes |
|---|---|---|
| `ConnectivityManager` callbacks registered app-scoped once | IMPLEMENTED | Default + Wi-Fi/Cellular/Ethernet/USB + VPN-capable request |
| `NetworkCapabilities` mapping (transports, validated, metered, etc.) | IMPLEMENTED | No deprecated `NetworkInfo` |
| `LinkProperties` mapping (addresses, routes, DNS, MTU, private DNS, proxy) | IMPLEMENTED | Nullable fields shown as "Not reported" |
| Wi-Fi `WifiInfo` safe fields only | IMPLEMENTED | Link speed, frequency, RSSI, standard; no SSID/BSSID/MAC/location |
| Ethernet / USB / cellular observation | IMPLEMENTED | USB guarded API 31+ |
| VPN transport observation with owner category | IMPLEMENTED | Transport-level only; no provider guessing |
| Detection limitations displayed honestly | IMPLEMENTED | VPN Detection screen capability lists |
| Network state reconciliation, lifecycle cleanup | IMPLEMENTED | `AndroidNetworkDataSource` singleton, idempotent updates |
| Dashboard live network + banners | IMPLEMENTED | Real engine view |
| Network Adapters screen | IMPLEMENTED | Cards, expandable technical details, VPN group |
| VPN Detection screen | IMPLEMENTED | Caveat, status card, active VPN card, other networks, capabilities |

## Phase 3 — Core product functionality

| Requirement | Status | Notes |
|---|---|---|
| IP Rules CRUD, enable/disable, search/filter, details | IMPLEMENTED | Room persistence + validation |
| IPv4 validation parity (trim, reject CIDR/IPv6/unspecified/loopback/multicast/255.255.255.255) | IMPLEMENTED | Unit-tested |
| Duplicate IP rejection | IMPLEMENTED | Repository check + unique index |
| Rule status per Monitor Mode (`CONFIGURED`, `PLANNED`, `DISABLED`) | IMPLEMENTED | Never `ROUTE_APPLIED`/`CONNECTIVITY_VERIFIED` |
| Install-app discovery via PackageManager + launcher `<queries>` | IMPLEMENTED | No `QUERY_ALL_PACKAGES` |
| App policies CRUD, enable/disable, baseline review/Approve | IMPLEMENTED | Version/update baseline; missing package blocked |
| Policy names and stored values exact | IMPLEMENTED | `THROUGH_VPN`, `WI-FI_ONLY`, `DEFAULT` |
| Monitor Mode enforcement limitation copy | IMPLEMENTED | App Selection + Settings + About |
| Real TCP diagnostics with `Network.bindSocket` | IMPLEMENTED | Fresh socket, connect timeout, local address capture |
| Unbound control only on bind/permission failure | IMPLEMENTED | Not run on timeout/refused |
| Error classification (timeout/refused/unreachable/permission/bind/reset/other) | IMPLEMENTED | Pure classifier + unit tests |
| Diagnostic history persistence + clear | IMPLEMENTED | Room, capped at 50, excluded from export |
| UDP send observation (optional, never proof) | IMPLEMENTED | Off by default; text says delivery not proven |
| ICMP / gateway control shown unavailable | IMPLEMENTED | No `InetAddress.isReachable()` |
| Settings (mode info, monitoring, notifications, timeout, logs, export/import, clear history, about) | IMPLEMENTED | Persisted via DataStore |
| Export/import via SAF with validation, size cap, confirm, summary | IMPLEMENTED | CreateDocument/OpenDocument |
| WorkManager periodic snapshot (best effort) | IMPLEMENTED | Unique periodic work, no-network handled |
| Notification channel + POST_NOTIFICATIONS context flow | IMPLEMENTED | Graceful denial; in-app banners remain |
| Logging without secrets | IMPLEMENTED | Local rotating log |
| No root/shell/hidden APIs/iptables | VERIFIED | Source review |

## Phase 4 — Stabilization

| Requirement | Status | Notes |
|---|---|---|
| Unit tests executed and passing | VERIFIED | See final report |
| Repository/Robolectric tests executed and passing | VERIFIED/NOT VERIFIED | See final report |
| Lint executed | VERIFIED | See final report |
| Debug APK built | VERIFIED | `app/build/outputs/apk/debug/app-debug.apk` |
| Release APK built (unsigned) | VERIFIED | `app/build/outputs/apk/release/app-release-unsigned.apk` |
| APK installed and launched on device/emulator | NOT VERIFIED | No device; `adb` is 0-byte stub |
| Instrumented/Compose device tests compiled | VERIFIED | Not run — no device |
| Localhost preview running | VERIFIED | `http://localhost:4173/` on `0.0.0.0` |

## Intentionally unavailable / not supported on Android

| Feature | Status | Reason |
|---|---|---|
| Override third-party VPN routing / `/32` routes | NOT SUPPORTED | No public Android API for ordinary apps |
| Read third-party VPN provider/owner/routes/split-tunnel/kill switch | NOT SUPPORTED | Not exposed to ordinary apps |
| Force app outside third-party VPN | NOT SUPPORTED | Only the VPN app's own split tunneling can |
| LocalFlow VPN Mode (`VpnService`) | PLANNED | Requires selected, reviewed encrypted upstream; deferred by ADR 0002 |
| IP-rule `ROUTE_APPLIED`/`CONNECTIVITY_VERIFIED` in Monitor Mode | NOT SUPPORTED | No routing enforcement in Monitor Mode |
| Per-app policy enforcement in Monitor Mode | NOT SUPPORTED | Saved preferences only |
| Raw ICMP echo / gateway control probe | NOT SUPPORTED | No public ICMP API; `isReachable` not authoritative |
| SSID/BSSID/MAC/Wi-Fi location details | NOT SUPPORTED | Requires location/nearby permissions; intentionally omitted |
| Fake running-process counts | NOT SUPPORTED | Android does not expose reliable per-app running state |
| Windows tray/autostart/UAC/PowerShell options | NOT SUPPORTED | Platform-specific; not ported |
| Discover all installed packages | PARTIALLY IMPLEMENTED | Launcher-visible catalog unless Play-approved `QUERY_ALL_PACKAGES` |

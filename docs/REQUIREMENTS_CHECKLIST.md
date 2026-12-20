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
| Monitor Mode as initial release scope | VERIFIED | ADR 0002; remains the default and safe mode |
| LocalFlow VPN Mode deferred in initial build | AMENDED | ADR 0010 supersedes ADR 0002 for opt-in LocalFlow VPN Mode backed by the reviewed WireGuard tunnel engine |
| ADRs recorded | VERIFIED | `docs/adr/0001`–`0010` |

## Phase 1 — Foundation and design system

| Requirement | Status | Notes |
|---|---|---|
| Gradle multi-module project, version catalog, wrapper | IMPLEMENTED | Modules under `core/`, `network/`, `feature/`, `app/` |
| Kotlin 1.9.22, Compose compiler 1.5.10, AGP 8.11.0 | IMPLEMENTED | Workspace-mandated toolchain |
| Compose + Material 3 + Navigation Compose + Lifecycle | IMPLEMENTED | Single Activity, Navigation Compose |
| Hilt dependency injection | IMPLEMENTED | App graph + ViewModels |
| DataStore settings with normalization | IMPLEMENTED | `SettingsRepository` |
| Room IP rules, app rules, diagnostic history | IMPLEMENTED | DB v2 (migration 1→2), exported schemas, unique indexes |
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
| Independent policy dimensions persisted | IMPLEMENTED | `networkPolicy` + `vpnPolicy` columns/fields (ADR 0009) |
| Room 1→2 migration preserves legacy policies | IMPLEMENTED | `AppDatabaseMigrationTest` 2/2; `THROUGH_VPN`→`SYSTEM_DEFAULT`+`THROUGH_VPN`, `WI_FI_ONLY`→`WIFI_ONLY`+`BYPASS_VPN`, `DEFAULT`→`SYSTEM_DEFAULT`+`DEFAULT` |
| Combination policy evaluator + conflict detection | IMPLEMENTED | `AppPolicyEvaluatorTest`, `AppPolicyVpnRuntimeTest`; never reports `ENFORCED` in Monitor Mode; in LocalFlow VPN Mode only for established interface membership with current plan |
| Per-app policy details screen | IMPLEMENTED | Configuration / enforcement / verification shown separately |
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

## Phase 5–8 — LocalFlow VPN Mode, per-app routing, networking capabilities (ADR 0010)

| Requirement | Status | Evidence / limits |
|---|---|---|
| Reviewed upstream tunnel engine | IMPLEMENTED | Official `com.wireguard.android:tunnel:1.0.20260102` (Apache-2.0), `GoBackend` + native `wireguard-go` AAR libs for 4 ABIs |
| VPN service ownership / manifest | IMPLEMENTED | Library `GoBackend$VpnService` merged: `BIND_VPN_SERVICE`, `exported=false`; no manifest permission added; not a foreground service |
| Consent via `VpnService.prepare()` | IMPLEMENTED | Settings confirm dialog then system consent; connect only after `RESULT_OK`/null; backend re-checks consent (`VPN_NOT_AUTHORIZED`) |
| Explicit connect/disconnect, no auto-connect | IMPLEMENTED | Mode selection/profile import never connect; Monitor Mode reconcile disconnects LocalFlow VPN |
| Encrypted profile at rest | IMPLEMENTED | Keystore AES-256-GCM envelope (`VpnProfileEnvelopeTest` round-trip/IV/tamper/wrong-key); profile excluded from bundles/logs/UI |
| Profile validation | IMPLEMENTED | `WireGuardConfigToolTest`: single peer, endpoint, `0.0.0.0/0`, IPv6 address/`::/0` consistency, DNS required, MTU bounds, pre-existing app lists rejected; errors sanitized |
| Per-app interface plan compilation | IMPLEMENTED | `VpnPolicyCompilerTest`: disallowed scope = LocalFlow + enabled installed BYPASS apps; allowed scope = enabled installed THROUGH apps; own package excluded; empty allowed list fatal; stable fingerprint |
| Per-app VPN enforcement in LocalFlow VPN Mode | IMPLEMENTED (JVM/build verified; device BLOCKED) | Android allowed/disallowed list via WireGuard `Interface`; `ENFORCED` means interface-plan membership, not packet capture; stale plan/blocked/disconnected never `ENFORCED` |
| Automatic re-establishment on policy/catalog change | IMPLEMENTED | Engine reconcile recompiles fingerprint and calls `applyPlan`; fatal plan tears down tunnel fail-safe and reports blocked |
| Package install/removal handling in plan | IMPLEMENTED | Missing packages excluded and warned; app catalog changes trigger reconcile; package baseline changes require review |
| Fail-safe engine/errors | IMPLEMENTED | Profile decrypt/validation, TUN/consent/DNS errors mapped sanitized; unexpected service DOWN reported as disconnected; no secret logging |
| Runtime stats/handshake | IMPLEMENTED | `GoBackend.getStatistics` polls 2 s while active; handshake timestamp/bytes shown; no fake stats |
| Lockdown/always-on visibility | IMPLEMENTED (limited) | Read from LocalFlow's own running service via backend `isLockdownEnabled()`/`isAlwaysOn()`; nullable and labeled unobservable when disconnected/absent |
| Network policy independence | IMPLEMENTED | `NetworkPolicy` never transformed into VPN decision; combined verdict `PARTIALLY_SUPPORTED` when VPN enforced and transport unsupported |
| Per-app Wi-Fi/cellular transport pinning | NOT SUPPORTED | No public Android API to pin another app; WireGuard backend exposes no underlying-network/socket hook; `WIFI_ONLY`/`MOBILE_DATA_ONLY` reported `UNSUPPORTED` or `BLOCKED` |
| IP-rule destination exclusions inside LocalFlow VPN | NOT SUPPORTED | WireGuard `GoBackend` has no `excludeRoute` hook; IP rules stay `CONFIGURED`/`PLANNED` and say so |
| Third-party VPN provider identity | NOT SUPPORTED | Transport only; UI says “VPN detected — provider unknown.” |
| Modify another VPN's split tunnel/routes/kill switch | NOT SUPPORTED | No public API; LocalFlow never silently stops another VPN; user consent required to replace |
| Real-device install/launch/Logcat/packet verification | BLOCKED | No adb/device/emulator in environment |
| JVM unit tests for phases 5–8 | PASSED | `core:model:test` 61 tests; `network:vpn:testDebugUnitTest` 15 unique tests |
| Full `./gradlew test`, `lint`, `assembleDebug` | PASSED | 2026-12-20; see `DEVELOPMENT_LOG.md` entries |

## Phase 4 — Stabilization

| Requirement | Status | Notes |
|---|---|---|
| Unit tests executed and passing | VERIFIED | See final report |
| Repository/Robolectric tests executed and passing | VERIFIED | `RepositoryTest` 6/6 pass on Linux aarch64 with Robolectric 4.18.1 |
| Lint executed | VERIFIED | See final report |
| Debug APK built | VERIFIED | `app/build/outputs/apk/debug/app-debug.apk` |
| Release APK built (unsigned) | VERIFIED | `app/build/outputs/apk/release/app-release-unsigned.apk` |
| APK installed and launched on device/emulator | NOT VERIFIED | No device; `adb` is 0-byte stub |
| Instrumented/Compose device tests compiled | VERIFIED | Not run — no device |

## Intentionally unavailable / not supported on Android

| Feature | Status | Reason |
|---|---|---|
| Override third-party VPN routing / `/32` routes | NOT SUPPORTED | No public Android API for ordinary apps |
| Read third-party VPN provider/owner/routes/split-tunnel/kill switch | NOT SUPPORTED | Not exposed to ordinary apps |
| Force app outside third-party VPN | NOT SUPPORTED | Only the VPN app's own split tunneling can |
| LocalFlow VPN Mode (`VpnService`) | IMPLEMENTED (device verification BLOCKED) | WireGuard library own `VpnService`; requires imported profile + user consent; replaces existing VPN; no FGS; no device/adb available |
| IP-rule `ROUTE_APPLIED`/`CONNECTIVITY_VERIFIED` in Monitor Mode | NOT SUPPORTED | No routing enforcement in Monitor Mode |
| Per-app policy enforcement in Monitor Mode | NOT SUPPORTED | Saved preferences only; combination evaluator never claims `ENFORCED` |
| Per-app VPN include/exclude via LocalFlow-owned VPN | IMPLEMENTED (device verification BLOCKED) | Android interface allowed/disallowed list compiled from app policies; `ENFORCED` = interface-plan membership, not packet capture |
| Per-app VPN enforcement against a third-party VPN | NOT SUPPORTED | Only the active VPN service can configure its interface |
| Per-app Wi-Fi/cellular transport selection | NOT SUPPORTED | No public API binds another app to a network; `Network.bindSocket` affects LocalFlow's own sockets only |
| Modify a third-party VPN's split tunnel / kill switch | NOT SUPPORTED | Only the VPN app itself can reconfigure its interface |
| Raw ICMP echo / gateway control probe | NOT SUPPORTED | No public ICMP API; `isReachable` not authoritative |
| SSID/BSSID/MAC/Wi-Fi location details | NOT SUPPORTED | Requires location/nearby permissions; intentionally omitted |
| Fake running-process counts | NOT SUPPORTED | Android does not expose reliable per-app running state |
| Windows tray/autostart/UAC/PowerShell options | NOT SUPPORTED | Platform-specific; not ported |
| Discover all installed packages | PARTIALLY IMPLEMENTED | Launcher-visible catalog unless Play-approved `QUERY_ALL_PACKAGES` |

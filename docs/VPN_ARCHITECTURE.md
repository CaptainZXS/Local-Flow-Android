# LocalFlow Android — VPN and Per-App Routing Architecture

**Status:** Investigation and implementation completed 2026-12-20 (see
[`DEVELOPMENT_LOG.md`](../DEVELOPMENT_LOG.md)). JVM unit tests, lint, and Debug APK build passed;
real-device execution is **BLOCKED** in this environment (no `adb`, device, or emulator).
**Scope:** Android `minSdk 29`, `compileSdk`/`targetSdk 36`, Kotlin 1.9.22, AGP 8.11.0.
**Related:** ADR 0002 (original Monitor-Mode-only scope), ADR 0009 (independent app policy
dimensions), ADR 0010 (WireGuard tunnel engine).

This document records what Android actually permits, what the selected engine actually does, and
which policy combinations are genuinely enforceable. Nothing here is a claim of runtime
verification on a physical device; real-device verification is tracked separately in the
development log.

---

## 1. Architecture options compared

### Option A — Android public networking APIs only

| Aspect | Finding |
|---|---|
| APIs | `ConnectivityManager` (`registerDefaultNetworkCallback`, `registerNetworkCallback`, `NetworkRequest`, `NetworkCapabilities`, `LinkProperties`, `bindProcessToNetwork`), `Network` (`bindSocket`, `getSocketFactory`, `getByName`, `getAllByName`), `PackageManager`. |
| Capability | **Full observation** of networks, transports, internet/validated/metered/roaming capabilities, VPN transport presence, IP addresses, routes, DNS, private DNS, MTU, proxy; **LocalFlow-local** socket/process binding to a chosen `Network`; network-specific DNS resolution for **LocalFlow's own** sockets. |
| What it cannot do | Move or pin **another application's** traffic to a transport; add routes to the system or another VPN; read/modify another VPN's allowed-app list, routes, kill switch, or provider identity. `bindProcessToNetwork()` is process-scoped to LocalFlow. |
| Permissions | `INTERNET`, `ACCESS_NETWORK_STATE`. No VPN consent. |
| Root / device owner | Not required. |
| Verdict | **Keep for Monitor Mode, network observation and diagnostics.** Insufficient for per-app transport selection or per-app VPN policy. |

### Option B — LocalFlow-owned `VpnService`

| Aspect | Finding |
|---|---|
| APIs | `VpnService.prepare(context)`, `VpnService.Builder` (`addAddress`, `addRoute`, `addDnsServer`, `addSearchDomain`, `addAllowedApplication`, `addDisallowedApplication`, `allowBypass`, `allowFamily`, `excludeRoute` API 33+, `setMtu`, `setMetered`, `setBlocking`, `setSession`, `setConfigureIntent`, `setUnderlyingNetworks`, `establish`), `VpnService.protect()`, `isAlwaysOn()`, `isLockdownEnabled()`, `onRevoke()`. |
| Capability | System-enforced **per-app inclusion/exclusion** for the VPN interface LocalFlow owns: allowed list **or** disallowed list (never both on one Builder), fixed at `establish()`; IPv4/IPv6 routes; DNS; MTU; system-visible VPN indicator; replace an existing VPN only through the system consent dialog. |
| Requirements | Real upstream tunnel engine (TUN packets must actually be carried somewhere), user consent via `VpnService.prepare`, one VPN slot per user/profile, interface re-establishment on app-list changes. |
| Limitations | Excluded apps use Android's normal underlying networking; LocalFlow cannot pin an excluded app to Wi-Fi/cellular. Only the VPN app itself can configure its interface. Always-on/lockdown are system VPN settings (the app can query `isAlwaysOn()`/`isLockdownEnabled()` only while its own service is running). |
| Permissions | User consent (system dialog) + existing `INTERNET`; foreground-service type/permission only if an FGS is actually started. |
| Root / device owner | Not required. |
| Verdict | **Primary architecture — selected.** Combined with a vetted real tunnel engine it delivers genuine per-app VPN inclusion/exclusion. |

### Option C — Integration with external VPN providers / clients

| Aspect | Finding |
|---|---|
| Verified public integration surface | Android exposes no API for one app to enumerate, reconfigure, or split-tunnel another VPN app. WireGuard's **supported embeddable integration** is its Apache-2.0 `tunnel` library, not control of its client app. Internal broadcast/permission hooks of provider apps are undocumented automation surfaces and are out of bounds for this project (the WireGuard client manifest's `CONTROL_TUNNELS` receiver is an app-internal mechanism, not a documented third-party API). |
| Provider SDKs | No provider SDK was selected. Adding a proprietary SDK would add unknown licensing/telemetry and still would not let LocalFlow own split-tunneling for unrelated apps. |
| Portable configuration | Standard WireGuard `.conf` import is a documented, interoperable format. A provider that offers a WireGuard endpoint/profile can be used as the upstream for LocalFlow's own VPN after the user imports that profile; the provider's own client app cannot stay simultaneously active as a separate VPN. |
| Verdict | **Not used as an automation dependency.** WireGuard profile import is the supported user-supplied upstream configuration path. |

### Option D — Managed-device / device-owner capabilities

| Aspect | Finding |
|---|---|
| Requirements | Fully managed device (DPC provisioned via factory reset/QR/zero-touch/enterprise enrollment) or profile owner. Not obtainable silently. |
| Public APIs inspected in SDK 36 (`DevicePolicyManager`) | `setAlwaysOnVpnPackage(ComponentName, String, boolean[, Set<String>])`, `getAlwaysOnVpnPackage`, `isAlwaysOnVpnLockdownEnabled`, `getAlwaysOnVpnLockdownWhitelist`, `setConfiguredNetworksLockdownState`, `hasLockdownAdminConfiguredNetworks`. |
| Capability | A DPC can enforce which VPN package is always-on, enable lockdown, and specify a lockdown allowlist. It can help a managed deployment keep a real LocalFlow VPN package active. |
| What remains impossible | Reading/modifying another VPN app's internal split-tunnel configuration; pinning another app's transport per app; bypassing Android's one-VPN-per-profile rule; overriding another app's kill switch without device-owner control. |
| Verdict | **Documented deployment option only.** Not needed for normal use; LocalFlow never attempts silent elevation or accessibility abuse. |

---

## 2. Selected design

```
UI (Compose) → ViewModels → LocalFlowEngine
                                  │
                 ┌────────────────┴─────────────────┐
                 │                                  │
      VpnPolicyCompiler (pure)             VpnControl interface
      core:model                           core:data platform boundary
                 │                                  │
                 └──────────┬───────────────────────┘
                            │
                 WireGuardVpnController (network:vpn)
                            │
          ┌─────────────────┼──────────────────────┐
          │                 │                      │
  WireGuardConfigTool  VpnProfileStore     GoBackend (official Apache-2.0)
  parse / validate /   Android Keystore   GoBackend$VpnService (AAR manifest)
  managed config       AES-GCM file       wireguard-go native tunnel
```

### 2.1 Upstream engine

- Dependency: `com.wireguard.android:tunnel:1.0.20260102` (Maven Central, Apache-2.0).
- Native libraries shipped for `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`.
- Uses `com.wireguard.android.backend.GoBackend`, which owns its own `VpnService`
  (`GoBackend$VpnService`, declared in the library manifest with `BIND_VPN_SERVICE`,
  `exported=false`). LocalFlow does not declare a fake/drop-only TUN service.
- The engine performs real WireGuard encryption/forwarding in `wireguard-go`; it checks VPN
  consent, builds the TUN interface, protects its UDP sockets, and reports state callbacks to
  the `Tunnel` object LocalFlow supplies.

### 2.2 Tunnel profiles and secrets

- The user imports a standard WireGuard configuration (`.conf` text / file).
- Validation (`WireGuardConfigTool`):
  - parses with the library's `Config.parse` (rejects malformed/unsupported configs);
  - requires at least one interface address and one peer;
  - requires each peer to have a public key and endpoint;
  - requires **exactly one peer** and a full IPv4 default route (`0.0.0.0/0`) so the engine's
    kill-switch/fail-closed path is used for tunneled apps; profiles without a default route
    are rejected because the library would otherwise call `allowFamily(AF_INET, AF_INET6)` and
    let traffic fall through outside the tunnel;
  - rejects profiles that already contain `IncludedApplications` or
    `ExcludedApplications` (LocalFlow owns the app scope);
  - IPv6 is tunneled only when the profile configures an IPv6 address and `::/0`; otherwise
    the engine's single-peer full-tunnel path blocks IPv6 for tunneled apps (fail-closed).
- Storage: encrypted with an Android Keystore AES/GCM key under `filesDir`; plaintext config
  is never persisted, logged, displayed, exported in bundles, or included in diagnostics.
- Changing the profile while the tunnel is active is refused; the user disconnects first.

### 2.3 Per-app policy compilation

- Policy inputs are the persisted `AppRule` records (two independent dimensions: `networkPolicy`
  and `vpnPolicy`), the installed package catalog, and `Settings.tunnelScope`.
- Only enabled rules whose packages are installed (and visible under Android package visibility
  rules) enter the list. Missing packages are reported and excluded.
- The LocalFlow package is always excluded from its own tunnel:
  - disallowed-list scope: added to the disallowed list;
  - allowed-list scope: never added to the allowed list.
- `TunnelScope.ALL_EXCEPT_WI_FI_ONLY` (legacy wire name retained for bundle compatibility)
  compiles to a **disallowed list** = LocalFlow + enabled installed apps with
  `VpnPolicy.BYPASS_VPN`. All other apps (including `DEFAULT` and `THROUGH_VPN`) are inside
  LocalFlow VPN.
- `TunnelScope.ONLY_THROUGH_VPN` compiles to an **allowed list** = enabled installed apps with
  `VpnPolicy.THROUGH_VPN`. If this list is empty, the tunnel is not established (fail-safe).
- Android's Builder never receives both lists; the WireGuard `Interface.Builder` enforces the
  same invariant.
- Policy changes while connected recompile the plan and call the engine to re-establish the
  interface. On failure the library restores the previous config where possible; LocalFlow
  records the apply error and marks the affected policies as not applied to the current plan.

### 2.4 Network selection capability (honest scope)

| NetworkPolicy | Verified capability |
|---|---|
| `SYSTEM_DEFAULT` | No LocalFlow restriction requested. Android selects the network. Tunneled apps' traffic enters LocalFlow VPN; the WireGuard engine sends upstream traffic over Android's protected/default network. |
| `WIFI_ONLY` | **NOT SUPPORTED** as a per-app pin. Android has no public per-app transport API. The selected engine (`GoBackend`) sets `setUnderlyingNetworks(null)` and does not expose its tunnel socket for `Network.bindSocket()`. The network dimension is reported `UNSUPPORTED`; when the transport is unavailable it is `BLOCKED`. |
| `MOBILE_DATA_ONLY` | **NOT SUPPORTED** for the same reasons. Metered/roaming status is observed and displayed, not enforced. |

If a connected LocalFlow VPN policy combines an unsupported network restriction with an enforced
VPN policy, the combined verdict is **`PARTIALLY_SUPPORTED`** — VPN inclusion/exclusion is
system-enforced, transport pinning is not.

### 2.5 Routing matrix (actual status)

| Network policy | VPN policy | Intended behavior | Actual status |
|---|---|---|---|
| Wi-Fi Only | Through VPN | App enters LocalFlow VPN; tunnel uses Wi-Fi | **PARTIALLY_SUPPORTED** — VPN inclusion enforced (when connected in a scope that tunnels it); Wi-Fi pinning of the app/tunnel unsupported. With Wi-Fi unavailable: **BLOCKED**. |
| Mobile Data Only | Through VPN | App enters LocalFlow VPN; tunnel uses cellular | **PARTIALLY_SUPPORTED** — same; cellular pinning unsupported. With cellular unavailable: **BLOCKED**. |
| System Default | Through VPN | Tunnel uses system-selected underlying network | **ENFORCED** when LocalFlow VPN is established with a current plan that tunnels the app (system-enforced interface membership; not per-app packet capture). Monitor Mode: **SAVED**. |
| Wi-Fi Only | Bypass VPN | App uses Wi-Fi outside LocalFlow VPN | **PARTIALLY_SUPPORTED** in disallowed-list scope (bypass enforced via Android disallowed list; Wi-Fi pinning unsupported). Allowlist scope: app is outside tunnel; bypass effective, but no per-app transport pin. |
| Mobile Data Only | Bypass VPN | App uses cellular outside LocalFlow VPN | **PARTIALLY_SUPPORTED** (same). |
| System Default | Bypass VPN | App follows Android's normal non-VPN network behavior | **ENFORCED** in disallowed-list scope via explicit disallowed list; **blocked** if LocalFlow VPN lockdown is enabled (reported `BLOCKED`). Allowlist scope: app is not allowed into the tunnel and uses underlying networking. Monitor Mode: **SAVED**. |
| any | Default VPN Policy | Follows resulting scope; no explicit per-app exception | **SAVED** (configuration only; no per-app exception requested). |
| any | THROUGH/BYPASS | any, when disabled / package missing / package changed | DISABLED / BLOCKED_OR_FAILED / review required. |

Always unenforced / unsupported:
- `WIFI_ONLY` / `MOBILE_DATA_ONLY` per-app transport pinning.
- IP-rule `BYPASS_VPN` destination exclusions inside LocalFlow VPN (`GoBackend` has no
  `excludeRoute`/route-exclusion hook).
- IP-rule `THROUGH_VPN` (still reserved/`PLANNED`).
- Modifying any third-party VPN's split tunneling, kill switch, routes, or provider identity.
- Raw ICMP/gateway control diagnostics.

---

## 3. Threat model

| Threat | Mitigation |
|---|---|
| Private key exposure | WireGuard config encrypted at rest with Android Keystore AES/GCM key; not logged, not exported in configuration bundles, not displayed in summaries; input field masks secret; only endpoint/address/DNS/MTU metadata shown. |
| Traffic leak outside tunnel for tunneled apps | Validator requires single peer + `0.0.0.0/0` so `GoBackend` takes its no-`allowFamily` path; unconfigured IPv6 is blocked for tunneled apps; IPv6 only tunnels when explicitly configured (address + `::/0`); LocalFlow's own package excluded from tunnel. Profiles with multiple peers or without default route rejected. |
| Tunnel recursion (LocalFlow traffic entering own TUN) | Own package always in disallowed list or absent from allowed list; engine protects tunnel UDP sockets with `VpnService.protect`. |
| Secret leakage via logs/export/bundle | Tunnel profiles live outside settings/bundle; engine logs include only state transitions and sanitized errors; exception messages that could contain config text are not logged verbatim. |
| Replacing another VPN without consent | User must confirm a dialog and complete the Android `VpnService.prepare` system dialog; cancel leaves LocalFlow disconnected; LocalFlow never stops another VPN app programmatically. |
| Lockdown conflicts | While LocalFlow's own VPN service is running, the controller queries the WireGuard backend's `isAlwaysOn()` and `isLockdownEnabled()` and exposes them as nullable runtime fields; while disconnected (or if the query fails) they are reported as not observable. No value is ever inferred from another VPN. If LocalFlow VPN lockdown is reported enabled, `BYPASS_VPN` apps are `BLOCKED`; if null, an INFO conflict tells the user bypass cannot be guaranteed under unknown lockdown. LocalFlow never disables another VPN's security. |
| Policy apply failure leaving unknown state | Compile/validate before applying; on re-establish failure surface `ApplyError`, keep/roll back previous plan where the engine does; runtime state reports last error and active plan fingerprint. |
| Stale UI claiming enforcement | Enforcement results require runtime established state, current plan fingerprint match, and package membership; otherwise report saved/blocked/verification required. |

---

## 4. Verification plan

- **JVM unit tests:** WireGuard config parsing/validation (reject missing default route, multiple
  peers, both app lists, malformed config); managed config builder (only one app list, own
  package excluded, DNS/MTU/addresses preserved); `VpnPolicyCompiler` (both scopes, disabled,
  missing/duplicate packages, own-package protection, stable ordering); `AppPolicyEvaluator`
  matrix in Monitor and VPN modes (no `ENFORCED` without an established current plan, no
  enforcement claims for unsupported transport pinning); `VpnObservationClassifier` provider
  unknown wording.
- **JVM envelope tests:** AES-256-GCM envelope round-trip, fresh IVs, tamper rejection, wrong
  key, malformed envelope (`VpnProfileEnvelopeTest`). Android Keystore key creation itself is
  device-only and has not been executed here; no native `wireguard-go` load in JVM tests.
- **Build:** `./gradlew test`, `./gradlew lint`, `./gradlew assembleDebug`.
- **Evidence executed on 2026-12-20:** `./gradlew test` passed (177 test executions / 123 unique
  test methods across `core:common`, `core:data`, `core:model`, `feature:onboarding`,
  `network:android`, `network:vpn`); `./gradlew lint assembleDebug` passed (0 lint errors; 41
  warnings existing/UI-related, `network:vpn` 0 issues); Debug APK produced at
  `app/build/outputs/apk/debug/app-debug.apk` (42 MB, includes WireGuard native libs for all four
  ABIs; manifest contains only the existing six permissions, no new VPN permission, and the
  library's non-exported `BIND_VPN_SERVICE` service).
- **Real-device tests (BLOCKED in this environment):** install debug APK, import a test
  WireGuard profile, verify consent dialog, establish tunnel, confirm VPN indicator, per-app
  inclusion/exclusion via real apps (Brave, Cloudflare 1.1.1.1, local media/file-sharing app,
  second browser), network switching Wi-Fi/cellular, DNS/IPv4/IPv6 behavior, process
  recreation, safe disconnect. Verification must use tunnel/interface state and controlled
  server-side evidence where possible, never LocalFlow's own unbound socket as proof of
  another app's route. **No such verification has been executed yet.**


---

## 5. Implementation status (actual, 2026-12-20)

### 5.1 Modules and files

- `network/vpn`:
  - `WireGuardConfigTool.kt` — validates WireGuard `.conf` text and builds the managed
    allowed/disallowed app-list config for a compiled plan. Validation errors never echo keys or
    raw config.
  - `VpnProfileStore.kt` — `VpnProfileStorage` + `EncryptedFileVpnProfileStore` using an
    Android Keystore AES-256-GCM key and `v1:<iv>:<ciphertext>` envelope; `VpnProfileEnvelope`
    is the JVM-testable envelope.
  - `WireGuardVpnController.kt` — Hilt `@Singleton` implementation of `VpnControl` using the
    library's `GoBackend` and a single `Tunnel` named `localflow`. Handles bootstrap profile
    load, consent-checked connect/reconnect, plan re-application, fail-safe teardown, callback
    handling for unexpected DOWN, sanitized backend error mapping, lockdown/always-on query,
    and 2-second statistics polling only while active.
- `core/model`:
  - `VpnRuntimeModels.kt` — plan, session, profile summary, runtime snapshot models and honest
    labels (nullable lockdown/always-on/observability flag).
  - `VpnPolicyCompiler.kt` — pure policy → interface-list compiler with fingerprint, missing
    package warnings, own-package exclusion, fatal empty allowlist.
  - `AppPolicyModels.kt` — independent dimension evaluator with `ENFORCED` only for current,
    established interface-plan membership; `PARTIALLY_SUPPORTED` when VPN is enforced but
    transport pinning is unsupported; third-party VPN and lockdown conflicts.
- `core/data`: `VpnControl` platform boundary in `PlatformInterfaces.kt`;
  `SettingsRepository` preserves both `OperatingMode` values and both `TunnelScope` values;
  bundle import still force-normalizes `operatingMode` to `MONITOR` for safety (and reconcile
  disconnects an active LocalFlow tunnel), while preserving the saved `tunnelScope`.
- `core/domain`: `DefaultLocalFlowEngine` bootstraps the engine, collects runtime, disconnects
  on Monitor Mode, recompiles/reapplies the plan when policy/catalog changes while active, and
  feeds runtime/plan into classifiers. `connectVpn()` requires LocalFlow VPN Mode and a valid
  profile/plan; it never obtains consent itself.
- `feature/settings`: WireGuard profile import (SAF up to 64 KiB), paste, confirm, remove;
  operating mode selector; tunnel-scope selector; explicit Connect confirmation with the
  system `VpnService.prepare()` consent launch (connect called only after `RESULT_OK` or null
  intent); Disconnect. No auto-connect.
- `feature/apps`, `feature/network`, `app`: show LocalFlow VPN session, upstream/handshake,
  interface plan, bytes, lockdown/always-on when observable, and honest limitation copy. VPN
  detection for a non-LocalFlow VPN shows `VPN detected — provider unknown.`

### 5.2 Permissions

No new manifest permission was added. APK manifest: `ACCESS_NETWORK_STATE`, `INTERNET`,
`POST_NOTIFICATIONS`, `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED`, `FOREGROUND_SERVICE` (existing
baseline) plus the AndroidX dynamic-receiver permission. VPN use is granted by the user through
the `VpnService.prepare()` system dialog; `QUERY_ALL_PACKAGES` and location/Wi-Fi permissions
are not requested. The WireGuard library's `GoBackend$VpnService` is merged with
`android.permission.BIND_VPN_SERVICE` and `exported=false`.

### 5.3 Honest capability summary

| Capability | Actual status |
|---|---|
| Real encrypted WireGuard tunnel with established interface | IMPLEMENTED in code; JVM/build verified; real-device execution BLOCKED |
| Per-app VPN include/exclude for LocalFlow's tunnel | IMPLEMENTED via Android allowed/disallowed interface lists; `ENFORCED` = system-enforced interface membership, not per-app packet proof |
| Per-app Wi-Fi/cellular transport selection | NOT SUPPORTED (no public API; engine exposes no socket/underlying-network hook) |
| IP-rule destination exclusion inside LocalFlow VPN | NOT SUPPORTED (no `excludeRoute` hook in engine) |
| Always-on/lockdown state | Observable only while LocalFlow's own VPN service is running (nullable); not observable when disconnected or for another VPN |
| Modify another VPN's routes/kill switch/split tunnel/provider identity | NOT SUPPORTED |
| Persistent background/foreground keep-alive | NOT IMPLEMENTED — library's `VpnService` is not a foreground service and does not post a notification; OEM/Android background limits can stop it; UI reports external disconnect |

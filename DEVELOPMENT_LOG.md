# LocalFlow Networking and VPN Development Log

> This file is the append-only technical history of LocalFlow Android's networking and VPN
> architecture, starting with the networking/VPN architecture development phase.
> Earlier product phases (foundation, Monitor Mode, diagnostics, persistence) are documented in
> [`docs/REQUIREMENTS_CHECKLIST.md`](./docs/REQUIREMENTS_CHECKLIST.md) and
> [`docs/adr/`](./docs/adr/) and are not rewritten here.
>
> Future agents working on networking or VPN functionality must read this log before changing
> code. See [Log maintenance rules](#log-maintenance-rules).

---

## Current Development Objective

LocalFlow Android must move from a **network monitor that only saves per-application
preferences** to a **genuine per-application network and VPN controller** built from Android's
supported public APIs and a real, vetted upstream tunnel engine.

The concrete objective for this phase is:

1. Investigate the strongest technically viable architecture across four options:
   - **Option A** — Android public networking APIs (`ConnectivityManager`, `NetworkRequest`,
     `NetworkCallback`, `NetworkCapabilities`, `LinkProperties`, `Network.bindSocket()`,
     `VpnService`-independent routing controls).
   - **Option B** — a LocalFlow-owned `VpnService`.
   - **Option C** — integration with external VPN providers.
   - **Option D** — managed-device / device-owner capabilities.
2. Implement real per-application VPN inclusion/exclusion through a LocalFlow-owned
   `VpnService` and a real upstream tunnel engine, instead of reporting every non-trivial
   policy combination as `UNSUPPORTED`.
3. Keep network selection (`SYSTEM_DEFAULT`, `WIFI_ONLY`, `MOBILE_DATA_ONLY`) and VPN routing
   (`DEFAULT`, `THROUGH_VPN`, `BYPASS_VPN`) independent, and report the *actual* capability of
   each combination honestly.
4. Keep Monitor Mode intact, keep fail-safe behavior explicit, and never claim enforcement or
   per-app verification that the platform and real probes did not provide.

---

## Development Entries

### Entry 1 — 2026-12-20 08:34 UTC — Phase 1: Architecture investigation

- **Development phase:** Phase 1 — architecture investigation and decision.
- **Objective:** Read all mandatory documentation, inspect the existing implementation, evaluate
  architecture options A–D with authoritative API/source evidence, and select the strongest
  technically viable foundation for real VPN and per-app routing.
- **Files created:**
  - `DEVELOPMENT_LOG.md` (this file).
  - `docs/VPN_ARCHITECTURE.md` — architecture comparison, routing matrix, threat model, and
    verification plan.
  - `docs/adr/0010-localflow-vpn-engine-wireguard.md` — accepted ADR for the selected engine.
- **Files modified:** none in this entry.
- **APIs and permissions introduced:** none yet (investigation only).
- **Dependencies introduced or changed:** none yet (engine evaluation inspected the published
  artifact metadata and source of `com.wireguard.android:tunnel:1.0.20260102`).
- **Architecture decisions:**
  - Selected **Option B (LocalFlow-owned `VpnService`) backed by the official WireGuard
    Android tunnel library** (`com.wireguard.android:tunnel`, Apache-2.0, latest
    `1.0.20260102`) as the upstream tunnel engine. Rationale, alternatives rejected, and
    limitations are recorded in `docs/VPN_ARCHITECTURE.md` and ADR 0010.
  - Rejected inventing a tunnel protocol, shipping a drop-only TUN, or reverse-engineering
    another VPN app's internal interfaces.
  - Kept Option A for observation and LocalFlow-local socket binding only; it cannot move
    third-party application traffic.
  - Kept Option D documented as a managed-device deployment option, not something LocalFlow
    attempts to obtain silently.
- **Actual behavior implemented:** none yet; investigation and documentation only.
- **Tests executed:** existing baseline before changes:
  - `./gradlew test assembleDebug` — **PASSED** (BUILD SUCCESSFUL, 1m 43s; debug APK built at
    `app/build/outputs/apk/debug/app-debug.apk`).
- **Test results:** baseline unit tests and debug build **PASSED**. No VPN functionality existed
  to test yet.
- **Build results:** baseline debug APK exists (29,842,382 bytes, pre-VPN integration).
- **Known limitations discovered:**
  - An ordinary Android app cannot modify another VPN application's routing table, per-app
    lists, kill switch, or provider identity.
  - Android allows one active VPN per user profile; starting LocalFlow's VPN replaces the
    active VPN through the system consent dialog.
  - The WireGuard tunnel library owns its own `VpnService` (`GoBackend$VpnService`) and does not
    expose hooks for `excludeRoute` (IP-rule exclusions), underlying-network socket binding, or
    a foreground notification. IP-rule enforcement inside the tunnel and per-app Wi-Fi/cellular
    pinning therefore remain unsupported and are reported as such.
  - No Android device or emulator is attached/available in this environment (`adb` is absent,
    no system images are installed), so real-device installation and packet-level verification
    are **BLOCKED** and will be reported as such, never as passed.
- **Potential regressions:** none yet; baseline build verified before edits.
- **Outstanding problems:** implementation phases 2–8 remain (see Remaining Work).

---

## Networking Architecture Decisions

### Decision N-001 — Observation uses Android public networking APIs only (Option A)

- `ConnectivityManager` callbacks observe Wi-Fi, cellular, Ethernet, USB, and VPN transport
  networks and the system default network.
- `Network.bindSocket()` / `Network.getByName()` / `Network.getSocketFactory()` can bind
  **LocalFlow's own** diagnostic sockets to a selected network. They cannot move another
  application's traffic.
- `ConnectivityManager.bindProcessToNetwork()` affects only LocalFlow's process.
- `LinkProperties` supplies addresses, routes, DNS servers, private DNS state, MTU, and proxy
  information for observation.
- Network ownership/provider identity is not exposed reliably to ordinary apps. Where a VPN
  transport is observed and LocalFlow does not own it, the UI must say
  **“VPN detected — provider unknown.”**

### Decision N-002 — Real per-app VPN inclusion/exclusion requires LocalFlow to own the VPN slot (Option B)

- Android applies `VpnService.Builder.addAllowedApplication()` / `addDisallowedApplication()`
  to the VPN interface owned by that service. A `Builder` may use **either** an allowed list
  **or** a disallowed list, never both, and lists are fixed at `establish()` time.
- `VpnService` consent is always obtained through `VpnService.prepare(context)` and the system
  dialog. LocalFlow never silently stops another VPN app.
- LocalFlow excludes its own package from its tunnel (disallowed list or absence from the
  allowed list) so its diagnostics and tunnel management stay outside the TUN.
- Changing a policy list requires re-establishing the interface; the engine must surface
  apply failures and keep the previous plan where possible.

### Decision N-003 — Selected upstream tunnel engine: official WireGuard Android tunnel library (Apache-2.0)

- Artifact: `com.wireguard.android:tunnel:1.0.20260102`
  (published on Maven Central; POM license Apache-2.0; artifact inspected on 2026-12-20).
- Contents inspected: AAR manifest and native libraries (`arm64-v8a`, `armeabi-v7a`, `x86`,
  `x86_64`) and sources (`GoBackend`, `WGQuickBackend`, `Config`, `Interface`, `Peer`,
  `BackendException`).
- The library ships `com.wireguard.android.backend.GoBackend$VpnService` (declared in the AAR
  manifest with `android.permission.BIND_VPN_SERVICE`, `exported=false`, minSdk 24) and
  `GoBackend` which:
  - checks `VpnService.prepare(context) == null` and fails with `VPN_NOT_AUTHORIZED` otherwise;
  - applies `Interface.includedApplications` / `excludedApplications` through Android's
    `addAllowedApplication` / `addDisallowedApplication` (the library builder rejects configs
    containing both lists);
  - adds addresses, DNS servers, search domains, and routes derived from peer `AllowedIPs`;
  - sets MTU from config (default 1280), blocking mode, and `setUnderlyingNetworks(null)`;
  - protects the tunnel UDP sockets via `VpnService.protect(fd)`;
  - rejects/limits IPv6 fall-through: for a single-peer full-tunnel config (default route
    present) it does **not** call `allowFamily`, so unconfigured address families are blocked
    fail-closed; for other configs it calls `allowFamily(AF_INET/AF_INET6)`.
- **Known engine limitations (must be displayed, never hidden):**
  - No hook to add `excludeRoute()` entries → LocalFlow IP-rule `BYPASS_VPN` exclusion inside
    LocalFlow VPN is **not enforced** by this engine.
  - No hook to bind the upstream UDP socket to a specific `Network` or set non-null underlying
    networks → LocalFlow cannot pin LocalFlow VPN's upstream transport to Wi-Fi or cellular.
  - The library's VPN service is not a foreground service and does not post a notification; it
    does not declare or request foreground-service permissions. LocalFlow does not add a fake
    or duplicate foreground VPN service to simulate one.
  - No provider-identity or per-app traffic verification API; LocalFlow reports system-enforced
    interface plan membership, not packet capture proof for another app.

### Decision N-004 — Single-list per-app policy compilation

- Per-app VPN policies are compiled into **one** list per established interface:
  - `TunnelScope.ALL_EXCEPT_WI_FI_ONLY` (wire value retained for bundle compatibility) =
    **disallowed-list scope**: disallowed packages = LocalFlow's own package + every enabled,
    installed app with `VpnPolicy.BYPASS_VPN`. `DEFAULT` and `THROUGH_VPN` apps remain inside
    the tunnel.
  - `TunnelScope.ONLY_THROUGH_VPN` = **allowed-list scope**: allowed packages = every enabled,
    installed app with `VpnPolicy.THROUGH_VPN`; LocalFlow's own package is never allowed.
- Missing/uninstalled packages are validated out of the list and reported; invalid/duplicate
  package names are never passed to the Builder.
- `NetworkPolicy` remains independent. `WIFI_ONLY` / `MOBILE_DATA_ONLY` are **not** transformed
  into VPN decisions and are **not** claimed as per-app transport enforcement.

### Decision N-005 — Honest combined policy evaluation

- `AppPolicyEvaluator` only returns `ENFORCED` for a VPN dimension when LocalFlow owns the
  established VPN interface, the active plan was built from the current configuration, and the
  package is actually included/excluded by Android's interface plan.
- `ENFORCED` means “included in / excluded from the established Android VPN interface plan”
  (system-enforced package routing). It does **not** mean per-app packet capture verification.
- `WIFI_ONLY` / `MOBILE_DATA_ONLY` remain `UNSUPPORTED` (or `BLOCKED` when the transport is
  unavailable) because neither public Android APIs nor the selected engine provide per-app or
  upstream transport selection. When the VPN dimension is genuinely enforced and the network
  dimension is unsupported, the combined verdict is `PARTIALLY_SUPPORTED` instead of
  `UNSUPPORTED`.

### Decision N-006 — Managed-device option (Option D) is not used for normal operation

- Device-owner APIs could set an always-on VPN package and lockdown
  (`DevicePolicyManager.setAlwaysOnVpnPackage(...)`), but require full managed-device
  provisioning and an actual VPN app. They do not grant access to another VPN app's internals
  or per-app transport pinning. LocalFlow does not attempt silent elevation or accessibility
  abuse.

---

## Permission Changes

| Date (UTC) | Permission | Change | Why | Requested when | If denied |
|---|---|---|---|---|---|
| 2026-12-20 | — | None added in Phase 1 | Investigation only | — | — |

Existing baseline permissions (unchanged): `INTERNET`, `ACCESS_NETWORK_STATE` (from
`:network:android` manifest), `POST_NOTIFICATIONS` (notifications), `RECEIVE_BOOT_COMPLETED`
(background checks). VPN user consent is requested through `VpnService.prepare(context)` and a
later phase will document any new permission (currently the selected WireGuard library service
does not require a foreground-service permission or a new manifest permission).

---

## Known Risks and Potential Errors

| Risk | Current status / mitigation |
|---|---|
| Android API compatibility (minSdk 29, target 36) | WireGuard tunnel AAR declares minSdk 24; APIs used are guarded; `excludeRoute` needs API 33 and is not used. |
| Manufacturer-specific behavior | OEM background killers can stop the tunnel process; the library's `VpnService` is system-bound while active; no device verification available yet. |
| VPN conflicts | Starting LocalFlow VPN replaces an active VPN after user consent; never silently stops another VPN. |
| DNS leaks | DNS comes from the user's WireGuard profile; tunneled-app DNS goes through TUN routes; if no IPv6 upstream, IPv6 is blocked fail-closed by the engine's full-tunnel path. |
| IPv6 leaks | Profile validation requires a full-tunnel IPv4 default route and exactly one peer; IPv6 only tunnels when configured, otherwise blocked for tunneled apps. Documented in architecture doc. |
| Battery consumption | No foreground service added by library integration; stats polling only while established and stops on disconnect. |
| Tunnel instability / network switch | WireGuard engine handles roaming for its protected UDP socket; Android system default network is used for upstream. No unsupported claims of pinned Wi-Fi/cellular upstream. |
| Data loss risks | Engine re-establishment failure must surface an apply error and preserve/restore the previous plan (library rolls back previous config on failure); settings/profile changes are explicit. |
| Security / secrets | WireGuard private key is stored encrypted with an Android Keystore-backed AES-GCM key, never exported, never logged. Reject profiles with pre-existing Included/ExcludedApplications because LocalFlow manages scope. |

---

## Testing and Verification

| Date (UTC) | Check | Result | Evidence |
|---|---|---|---|
| 2026-12-20 08:34 | Baseline `./gradlew test assembleDebug` | PASSED | BUILD SUCCESSFUL in 1m 43s; debug APK produced |
| 2026-12-20 | Real-device install / Logcat / packet verification | BLOCKED | `adb` absent, no emulator/system image available in environment |

Status vocabulary: **PASSED**, **FAILED**, **BLOCKED**, **NOT RUN**.

---

## Remaining Work

- [ ] Phase 2 — Network controller verification/extension where needed.
- [ ] Phase 3 — Record engine license, architecture, threat model (documented in this phase;
      wire native dependency in build).
- [ ] Phase 4 — VPN service foundation: WireGuard engine integration, consent/connect/disconnect,
      encrypted profile storage, session state, stats/handshake reporting, fail-safe handling.
- [ ] Phase 5 — Per-app routing: compile allowlist/denylist, validate installed packages,
      re-establish on policy changes, handle package changes, rollback/apply errors.
- [ ] Phase 6 — Network selection capabilities: implement what is possible, report Wi-Fi/cellular
      pinning limitations honestly.
- [ ] Phase 7 — Integration and verification: diagnostics/VPN detection UI, real-device test
      (blocked in this environment), unit tests.
- [ ] Phase 8 — Stabilization: full test suite, lint, `assembleDebug`, docs update, inspect
      limitations.

---

## Log maintenance rules

1. Append entries; do not silently erase previous entries.
2. Do not record planned functionality as implemented.
3. Do not claim successful routing without real verification.
4. Record errors even when they are fixed.
5. Record important decisions and why alternatives were rejected.
6. Update this log after each significant implementation phase.
7. Future agents working on networking or VPN functionality must read this log before making
   changes.

---

### Entry 2 — 2026-12-20 09:39 UTC — Phase 2: Network observation and VPN detection verification

- **Development phase:** Phase 2 — network observation foundation verification.
- **Objective:** Verify that the existing public-API network observation layer is a sound input
  for policy evaluation and for the new LocalFlow VPN runtime, and identify any code changes
  required before adding an engine.
- **Files created:** none.
- **Files modified:** none in the observation layer itself during this entry.
- **APIs and permissions introduced:** none. Existing observation continues to use
  `ConnectivityManager`, `NetworkCallback`, `NetworkCapabilities`, `LinkProperties`, `Network`,
  `PackageManager`, `INTERNET`, and `ACCESS_NETWORK_STATE`.
- **Dependencies introduced or changed:** none.
- **Architecture decisions:** Reaffirmed Decision N-001. Android observation is transport-level;
  when a VPN transport is present and LocalFlow does not own the active LocalFlow VPN session,
  the classifier/UI reports **“VPN detected — provider unknown.”** rather than guessing a
  provider from package names, interface names, or installed apps.
- **Actual behavior implemented:** No new phase-2 backend behavior was required. The existing
  `AndroidNetworkDataSource`, catalog, VPN observation classifier, and probe runner were
  inspected and their tests were included in the final suite.
- **Tests executed:** `network:android` unit tests (7 unique methods) and `core:model`
  observation/classifier tests (including `VpnObservationTest`) were executed as part of
  `./gradlew test`.
- **Test results:** PASSED (all executed; no failures in network observation tests).
- **Build results:** Covered by the full build in Entry 8; Debug APK built successfully.
- **Known limitations discovered:** Observation can confirm `TRANSPORT_VPN` only; it cannot
  reveal provider identity, another VPN's routes, split-tunnel list, or kill switch. Observation
  is not proof that a VPN carries any specific app's traffic.
- **Potential regressions:** None observed in network observation tests.
- **Outstanding problems:** Real network-switch and device callback tests remain BLOCKED (no
  device/emulator).

---

### Entry 3 — 2026-12-20 09:39 UTC — Phase 3: VPN engine boundary, runtime models, and honest mode separation

- **Development phase:** Phase 3 — engine interface/model foundation.
- **Objective:** Define the runtime contract and pure models that allow Monitor Mode to remain
  default while LocalFlow VPN Mode is backed by a real engine, without persisting runtime state
  or claiming enforcement prematurely.
- **Files created:**
  - `core/model/src/main/java/com/localflow/android/model/VpnRuntimeModels.kt` —
    `VpnAppScopeKind`, `VpnPolicyPlan`, `VpnSessionState`, `VpnProfileSummary`,
    `VpnRuntimeSnapshot` with nullable lockdown/always-on/observability fields and honest labels.
  - `core/model/src/main/java/com/localflow/android/model/VpnPolicyCompiler.kt` — pure,
    deterministic policy-to-interface-list compiler with SHA-256 fingerprint.
- **Files modified:**
  - `core/model/src/main/java/com/localflow/android/model/EngineModels.kt` — `EngineView` carries
    live runtime/plan for UI.
  - `core/model/src/main/java/com/localflow/android/model/Settings.kt`,
    `core/data/src/main/java/com/localflow/android/data/repository/SettingsRepository.kt` —
    both `OperatingMode` values and both `TunnelScope` values are preserved in normal settings
    reads/writes; bundle import still force-normalizes operating mode to `MONITOR` for safety
    (and reconcile disconnects an active LocalFlow tunnel after import), while preserving the
    saved tunnel scope and reporting the change.
  - `core/data/src/main/java/com/localflow/android/data/platform/PlatformInterfaces.kt` — added
    `VpnControl` boundary (`runtime`, `bootstrap`, `saveProfile`, `clearProfile`, `connect`,
    `applyPlan`, `disconnect`).
  - `core/domain/src/main/java/com/localflow/android/domain/LocalFlowEngine.kt` and
    `DefaultLocalFlowEngine.kt` — VPN engine actions on the domain contract and injection of
    `VpnControl`.
  - `core/model/src/main/java/com/localflow/android/model/Enums.kt` — mode/scope/policy copy
    updated to match actual capabilities.
- **APIs and permissions introduced:** no new Android permission. `VpnControl` is a platform
  boundary only; no Android calls from UI.
- **Dependencies introduced or changed:** none in this entry (engine artifact wired in Entry 4).
- **Architecture decisions:** Decision N-002 (LocalFlow must own the VPN slot for per-app
  inclusion/exclusion), N-004 (one explicit list per established interface), and N-005 (honest
  evaluation). `NetworkPolicy` remains independent from `VpnPolicy`.
- **Actual behavior implemented:** Runtime state is live-only and never persisted/exported.
  Settings preserve both modes/scopes. `DefaultLocalFlowEngine` bootstraps the VPN boundary,
  collects its runtime, and exposes engine actions.
- **Tests executed:** `core:model:test` plus full suite later; settings normalization tests
  updated to assert preservation of `LOCALFLOW_VPN`/`ONLY_THROUGH_VPN` and force-Monitor import.
- **Test results:** PASSED after updating pre-existing tests that expected the old forced
  defaults (documented in Entry 7 failures).
- **Build results:** Covered by Entry 8; compile and build succeeded.
- **Known limitations discovered:** Earlier Entry 1/ADR language saying lockdown is completely
  unobservable is superseded: the backend exposes `isAlwaysOn()`/`isLockdownEnabled()` while
  LocalFlow's own service is running, so fields are nullable and observable only when active.
  Runtime cannot be persisted as truth across process death.
- **Potential regressions:** Any code expecting settings to force Monitor/ALL_EXCEPT scope had
  to be updated; repository/bundle tests were revised accordingly.
- **Outstanding problems:** Engine implementation pending until Entry 4.

---

### Entry 4 — 2026-12-20 09:39 UTC — Phase 4: Real WireGuard VPN engine, consent, and encrypted profiles

- **Development phase:** Phase 4 — LocalFlow VPN engine integration.
- **Objective:** Add a genuine tunnel engine behind the `VpnControl` boundary, with explicit
  system consent, encrypted profile storage, profile validation, and fail-safe teardown.
- **Files created:**
  - `network/vpn/build.gradle.kts`, `network/vpn/src/main/AndroidManifest.xml`
  - `network/vpn/src/main/java/com/localflow/android/network/vpn/WireGuardConfigTool.kt`
  - `network/vpn/src/main/java/com/localflow/android/network/vpn/VpnProfileStore.kt`
  - `network/vpn/src/main/java/com/localflow/android/network/vpn/WireGuardVpnController.kt`
  - Tests: `WireGuardConfigToolTest.kt` (11 unique tests), `VpnProfileEnvelopeTest.kt` (4).
- **Files modified:**
  - `settings.gradle.kts` — includes `:network:vpn`.
  - `gradle/libs.versions.toml` — `wireguardTunnel = "1.0.20260102"` and alias.
  - `app/build.gradle.kts` — depends on `:network:vpn`.
  - `app/src/main/java/com/localflow/android/di/AppModule.kt` — binds
    `WireGuardVpnController` → `VpnControl` and `EncryptedFileVpnProfileStore` →
    `VpnProfileStorage`.
  - `feature/settings/.../SettingsViewModel.kt`, `SettingsScreen.kt` — profile import/paste/
    remove, confirm and connect through `VpnService.prepare()` consent launcher, disconnect.
  - `core/domain/.../DefaultLocalFlowEngine.kt` — profile/connect/disconnect methods and
    Monitor-Mode disconnect safety.
- **APIs and permissions introduced:** library-owned `GoBackend$VpnService` is merged into the
  APK manifest with `android.permission.BIND_VPN_SERVICE`, `exported=false`; **no new
  `uses-permission` was added**. User grant comes only from `VpnService.prepare(context)` and
  the system consent dialog. Profile storage uses `AndroidKeyStore` AES-256-GCM,
  `KeyGenParameterSpec`, `Cipher`, app-private `filesDir`.
- **Dependencies introduced or changed:** `com.wireguard.android:tunnel:1.0.20260102`
  (Maven Central, Apache-2.0), bringing native `libwg.so`, `libwg-go.so`, `libwg-quick.so` for
  `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` (verified in APK).
- **Architecture decisions:** Decision N-003 / ADR 0010. The official WireGuard backend owns
  TUN creation, UDP socket protection, encryption, and app-list application. No root,
  iptables, hidden APIs, drop-only TUN, custom crypto, or third-party client hooks.
- **Actual behavior implemented:**
  - Strict profile validation: non-empty/max 64 KiB, at least one address and DNS server,
    exactly one peer with endpoint and `0.0.0.0/0`, MTU 576–65535, IPv6 address and `::/0`
    together, pre-existing Included/ExcludedApplications rejected, sanitized errors.
  - Managed config preserves keys/addresses/DNS/search domains/listen port/MTU/peer and adds
    exactly one list type from the compiled plan.
  - AES-256-GCM envelope `v1:<base64 iv>:<base64 ciphertext>` with fresh IV per save, tamper
    and wrong-key rejection tested on JVM; Android Keystore supplies the key in production.
  - Connect only after UI consent path; backend re-checks consent. Changing profile while
    active is refused; failed establish/apply tears down fail-safe and maps backend reasons
    without secret exposure. Unexpected DOWN is reported as externally disconnected.
  - Statistics polled every 2 s only while active; lockdown/always-on queried from the running
    backend and stored nullable (`lockdownStateObservable = lockdown != null`).
- **Tests executed:** `:network:vpn:testDebugUnitTest` and full `./gradlew test`.
- **Test results:** PASSED — 15 unique unit tests for this module; full suite 177 executions /
  123 unique test methods, 0 failed, 0 skipped.
- **Build results:** Debug APK includes all four ABI native WireGuard libraries; manifest
  inspection confirmed no new permissions. Build covered in Entry 8.
- **Known limitations discovered:** No foreground notification/keep-alive from the library's
  `VpnService`; Android/OEM background limits may stop it. No `excludeRoute` hook and no
  underlying-network/socket hook. Android Keystore key-creation path could not be executed
  on a device here; only envelope logic is JVM-tested. Lockdown/always-on are observable only
  while LocalFlow's own service runs.
- **Potential regressions:** New Hilt binding required `VpnProfileStorage` binding (caught and
  fixed by full test/build compile). App remains Monitor Mode by default and never auto-connects.
- **Outstanding problems:** Real-device consent/tunnel tests BLOCKED (no adb/device/emulator).

---

### Entry 5 — 2026-12-20 09:39 UTC — Phase 5: Per-app routing compilation, evaluation, and UI

- **Development phase:** Phase 5 — per-application VPN include/exclude and policy honesty.
- **Objective:** Turn saved independent app policies into Android's single allowed/disallowed
  interface list, validate packages, handle changes, and report only real enforcement.
- **Files created:**
  - `core/model/src/main/java/com/localflow/android/model/AppPolicyModels.kt` (expanded evaluator)
  - Tests: `core/model/src/test/.../AppPolicyVpnRuntimeTest.kt`,
    `VpnPolicyCompilerTest.kt`.
- **Files modified:**
  - `core/model/.../Classifiers.kt` — IP/app status classification uses VPN runtime and current
    compiled plan; `ENFORCED`/partial apply only when VPN membership is actually applied;
    own package/IP rules never claim route application.
  - `app/.../LocalFlowApp.kt`, `feature/apps/.../AppsScreen.kt`,
    `feature/apps/.../AppPolicyDetailsScreen.kt`, `feature/apps/.../AppsViewModel.kt`,
    `feature/network/.../NetworkScreen.kt` — show session/plan/profile/interface membership and
    honest limits.
- **APIs and permissions introduced:** none; consumes Android `VpnService.Builder` behavior
  through the library's `Interface.excludedApplications`/`includedApplications`.
- **Dependencies introduced or changed:** none.
- **Architecture decisions:** Decision N-004/N-005. Disallowed scope
  (`ALL_EXCEPT_WI_FI_ONLY`, wire name retained) uses LocalFlow + enabled installed
  `BYPASS_VPN` apps; allowed scope (`ONLY_THROUGH_VPN`) uses enabled installed `THROUGH_VPN`
  apps; empty allowed list is fatal. Own package always excluded. Missing/disabled/duplicate
  rules are handled with warnings; catalog changes recompile through engine reconcile.
  `ENFORCED` means current established interface-plan membership only.
- **Actual behavior implemented:**
  - Plan fingerprint stable across rule order and changes with explicit list/scope.
  - Policy edits/catalog changes while active trigger `applyPlan` and re-establishment;
    fatal plans stop the tunnel fail-safe and surface blocked state; no silent stale plan.
  - Evaluator returns `PARTIALLY_SUPPORTED` when VPN is enforced and network transport request
    is unsupported; `BLOCKED` for lockdown-enabled bypass, fatal/stale/blocked-state plans,
    own package, missing package; `CONFIGURED_ONLY` when disabled/disconnected; third-party
    active VPN yields verification-required/unsupported with warnings and never ownership.
  - Lockdown/always-on display uses actual nullable backend values; BYPASS reason reports
    “system lockdown disabled” only when explicitly reported false, otherwise unobservable.
- **Tests executed:** `core:model:test`, then full `./gradlew test`.
- **Test results:** PASSED — `VpnPolicyCompilerTest` 7 unique, `AppPolicyVpnRuntimeTest` 8
  unique, updated `AppPolicyEvaluatorTest`/`ClassifiersTest`/bundle tests all pass.
- **Build results:** Covered by Entry 8; compile/build succeeded.
- **Known limitations discovered:** Per-app transport pinning (`WIFI_ONLY`/`MOBILE_DATA_ONLY`)
  unsupported; IP-rule destination exclusion unsupported; third-party VPN behavior cannot be
  changed or verified; lockdown only observable while LocalFlow VPN is active. Cannot verify
  actual other-app packet routing from LocalFlow.
- **Potential regressions:** Existing tests expecting “never enforced” or forced settings were
  updated; all passed after fixes.
- **Outstanding problems:** Real-device per-app include/exclude verification BLOCKED.

---

### Entry 6 — 2026-12-20 09:39 UTC — Phase 6: Network selection capabilities (honest limits)

- **Development phase:** Phase 6 — Wi-Fi/cellular selection capability.
- **Objective:** Evaluate whether per-app transport selection or upstream transport pinning is
  possible, implement only what is real, and report the rest honestly.
- **Files created:** none.
- **Files modified:** `core/model/.../AppPolicyModels.kt`, `core/model/.../Enums.kt`,
  `core/model/.../NetworkModels.kt`, `feature/network/.../NetworkScreen.kt`,
  `feature/settings/.../SettingsScreen.kt`, `feature/onboarding/.../OnboardingTestSteps.kt`.
- **APIs and permissions introduced:** none.
- **Dependencies introduced or changed:** none.
- **Architecture decisions:** `NetworkPolicy` remains independent from `VpnPolicy`. Android
  public APIs provide no per-app transport pinning; `GoBackend` calls
  `setUnderlyingNetworks(null)` and exposes no tunnel socket binding hook. Therefore
  `WIFI_ONLY`/`MOBILE_DATA_ONLY` stay saved preferences reported `UNSUPPORTED`, or `BLOCKED`
  when the requested transport is observed unavailable.
- **Actual behavior implemented:** No fake transport enforcement. If the VPN dimension is
  enforced and the user also requested a transport policy, the combined result is
  `PARTIALLY_SUPPORTED` with clear copy (“VPN plan applied · transport selection unsupported”).
  `SYSTEM_DEFAULT` is neutral and delegates to Android network selection. Copy in Settings,
  App Selection, Network VPN tab, and onboarding explains limits and lockdown visibility.
- **Tests executed:** `AppPolicyVpnRuntimeTest` (partial support, unavailable transport,
  lockdown cases, third-party cases), `VpnObservationTest`, full `./gradlew test`.
- **Test results:** PASSED — all executed tests passed; no test claims transport pinning is
  enforced.
- **Build results:** Covered by Entry 8; build succeeded.
- **Known limitations discovered:** Actual tunnel upstream follows Android's default network;
  LocalFlow cannot pin LocalFlow VPN's WireGuard UDP socket to Wi-Fi or cellular. No public API
  can pin another app. `GoBackend` lacks `excludeRoute()` so IP-rule destinations cannot be
  excluded from LocalFlow VPN.
- **Potential regressions:** UI/label changes only; tests passed.
- **Outstanding problems:** Real Wi-Fi↔cellular switch behavior cannot be tested here (BLOCKED).

---

### Entry 7 — 2026-12-20 09:39 UTC — Phase 7: Integration, verification workflow, and test fixes

- **Development phase:** Phase 7 — integration, UI wiring, diagnostics/settings, and tests.
- **Objective:** Wire engine/runtime/policy into every relevant screen and verify with repeated
  tests, fixing failures before stabilization.
- **Files created:** none beyond tests listed in Entries 4–5.
- **Files modified:** `feature/settings/...`, `feature/apps/...`, `feature/network/...`,
  `feature/onboarding/.../OnboardingTestSteps.kt`, `app/.../LocalFlowApp.kt`,
  `core/domain/.../DefaultLocalFlowEngine.kt`, docs.
- **APIs and permissions introduced:** none.
- **Dependencies introduced or changed:** none.
- **Architecture decisions:** Confirmed no auto-connect after mode selection/import; confirm
  dialog explains replacing an existing VPN after system consent; Monitor Mode selection
  disconnects LocalFlow's own VPN and logs it; bundles remain secret-free (profile excluded;
  import forces Monitor Mode).
- **Actual behavior implemented:** Full UI path from profile import/paste → encrypted save →
  mode selection → explicit Connect confirm → `VpnService.prepare()` consent → engine connect
  → live runtime/plan/status cards → Disconnect. VPN Detection tab shows LocalFlow session plan
  and accurate third-party wording. Diagnostics remain TCP-only and never claim another app's
  routing.
- **Tests executed:** Iterative runs of `:core:model:test`, `:network:vpn:testDebugUnitTest`,
  full `./gradlew test`; build/lint later.
- **Test results:** Initial failures found and fixed:
  1. Old classifier/evaluator tests expected “not available in this build” / no upstream engine
     in Monitor/VPN-Never mode; updated to assert honest new semantics plus disconnected,
     stale plan, blocked, third-party, lockdown, and partial-support behavior.
  2. Old settings/bundle tests expected forced `ALL_EXCEPT_WI_FI_ONLY` and tunnel-scope repair;
     updated to assert scope preservation and retained force-Monitor safety repair.
  3. Old VPN observation test expected “Third-party VPN: detected”; updated to assert
     “VPN detected — provider unknown.”
  4. Test config builder bug doubled `AllowedIPs =`; fixed test fixture.
  5. Evaluator ordering could mislabel a blocked LocalFlow session as third-party when owner
     observation conflicted; fixed ordering/logic and re-ran.
  6. Hilt compile initially failed because `VpnProfileStorage` had no binding; added binding
     in `AppModule`; full test compile then succeeded.
  7. Failing full-test assertion in `BundleCodecTest` expected old scope normalization; updated.
  After fixes: **PASSED** — 177 executions / 123 unique methods, 0 failed, 0 skipped.
- **Build results:** covered in Entry 8.
- **Known limitations discovered:** None new beyond entries 4–6. LocalFlow's own diagnostics
  socket tests prove only LocalFlow's sockets; device packet verification is still required for
  any stronger claim and is BLOCKED here.
- **Potential regressions:** Hilt binding and test fixture revisions checked by full suite.
- **Outstanding problems:** Device installation/launch/Logcat/real endpoint tests BLOCKED.

---

### Entry 8 — 2026-12-20 09:39 UTC — Phase 8: Stabilization, docs, tests, lint, and APK

- **Development phase:** Phase 8 — stabilization and final verification.
- **Objective:** Run full test/lint/build after all changes, inspect the APK/manifest, align all
  documentation with implementation truth, and report honest device status.
- **Files created/modified:** This log, `README.md`, `docs/VPN_ARCHITECTURE.md`,
  `docs/adr/0010-localflow-vpn-engine-wireguard.md`, `docs/REQUIREMENTS_CHECKLIST.md`,
  `ANDROID_DEVELOPMENT_GUIDE.md` (implementation addendum); plus all implementation files from
  Entries 3–7. `DEVELOPMENT_LOG.md` is append-only.
- **APIs and permissions introduced:** none new; APK manifest permissions verified as existing
  baseline only (no VPN or QUERY_ALL_PACKAGES permission). `VpnService.prepare()` user consent
  is the runtime VPN grant.
- **Dependencies introduced or changed:** final new dependency is the reviewed Apache-2.0
  WireGuard tunnel artifact from Entry 4.
- **Architecture decisions:** Lockdown observability correction documented: backend reports
  always-on/lockdown while LocalFlow's VPN service is running; nullable otherwise. Device
  verification is BLOCKED and never claimed.
- **Actual behavior implemented:** All phases wired; no placeholder buttons left in Settings/
  App Selection/Network VPN UI; profile and runtime states are honest and fail-safe.
- **Tests executed:**
  - `./gradlew -Dorg.gradle.jvmargs="-Xmx2g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8" test`
  - `./gradlew ... lint assembleDebug`
- **Test results:** **PASSED** — full `test`: BUILD SUCCESSFUL; 177 test executions (includes
  debug+release unit-test variants for Android modules) / 123 unique test methods; 0 failed,
  0 skipped. Modules exercised: `core:common` 8, `core:data` 50 executions (25 unique),
  `core:model` 61, `feature:onboarding` 14 executions (7 unique), `network:android` 14
  executions (7 unique), `network:vpn` 30 executions (15 unique). New tests include
  `VpnProfileEnvelopeTest` (4), `WireGuardConfigToolTest` (11), `VpnPolicyCompilerTest` (7),
  `AppPolicyVpnRuntimeTest` (8).
- **Build results:** **PASSED** — `lint`: 0 errors; 41 warnings total (38 in `app`, 2 in
  `core:designsystem`, 1 in `feature:onboarding`; all pre-existing/UI style categories;
  `network:vpn` 0 issues; 2 hints). `assembleDebug`: **PASSED**; APK at
  `app/build/outputs/apk/debug/app-debug.apk` (42 MB, 6 permissions, native WireGuard libs for
  arm64-v8a/armeabi-v7a/x86/x86_64, merged `GoBackend$VpnService` with
  `BIND_VPN_SERVICE`/`exported=false`).
- **Known limitations discovered:** No Android device/emulator or usable `adb` in environment;
  Android Keystore key creation, system consent dialog, actual interface establishment,
  `wireguard-go` tunnel traffic, real handshake/byte counters, Wi-Fi↔cellular switching, and
  real-app per-app routing verification are **BLOCKED** and NOT RUN. Lint has no errors.
  Engine has no foreground notification/keep-alive, no `excludeRoute`, no underlying-network
  binding; per-app transport pinning remains unsupported and reported honestly.
- **Potential regressions:** None remaining in executed tests/lint/build. Compose/device UI
  behavior remains unverified on hardware (BLOCKED), not claimed.
- **Outstanding problems:** Device verification BLOCKED; recommended next step is installing
  the APK on physical Android 10+ devices with a test WireGuard endpoint, verifying consent,
  interface establishment, WireGuard handshake/tunnel traffic, per-app include/exclude with
  Brave / Cloudflare 1.1.1.1 / local media app / second browser and server-side evidence, plus
  Wi-Fi/cellular transitions, DNS/IPv6 fail-closed behavior, revocation/recovery, and Logcat.

---

### Entry 9 — 2026-12-20 10:02 UTC — Final re-verification after wording correction (and memory note)

- **Development phase:** Phase 8 (stabilization follow-up).
- **Objective:** Re-run full tests, lint, and Debug build after a final honesty wording fix
  (`BYPASS_VPN` reason distinguishes reported lockdown-disabled from unobservable lockdown) and
  after updating documentation.
- **Files created:** none.
- **Files modified:** `core/model/.../AppPolicyModels.kt`,
  `network/vpn/.../WireGuardVpnController.kt` (removed an unnecessary safe call),
  `core/model/src/test/.../AppPolicyVpnRuntimeTest.kt`,
  `docs/VPN_ARCHITECTURE.md`, `docs/REQUIREMENTS_CHECKLIST.md`,
  `docs/adr/0010-localflow-vpn-engine-wireguard.md`, `README.md`,
  `ANDROID_DEVELOPMENT_GUIDE.md`, and this log entry.
- **APIs and permissions introduced:** none.
- **Dependencies introduced or changed:** none.
- **Architecture decisions:** none new; lockdown wording corrected to match the nullable
  observable fields and tests.
- **Actual behavior implemented:** BYPASS_VPN enforcement text now states “LocalFlow's VPN
  service reports system lockdown disabled” when the backend explicitly reports false, and
  “not currently observable” when null. No behavioral enforcement changed.
- **Tests executed:** targeted `:core:model:test :network:vpn:testDebugUnitTest` after the
  wording change; then `./gradlew ... test lint assembleDebug`.
- **Test results:** **PASSED** — targeted run passed (61 model tests + 15 unique network:vpn
  tests); final full run 177 executions / 123 unique methods, 0 failed, 0 skipped.
- **Build results:** **PASSED** — final combined run completed with
  `-Dorg.gradle.jvmargs="-Xmx3g -XX:MaxMetaspaceSize=1536m -Dfile.encoding=UTF-8"`.
  Note recorded honestly: an intermediate combined `test lint assembleDebug` attempt with
  `-Xmx2g -XX:MaxMetaspaceSize=1g` failed during `:feature:onboarding:compileReleaseKotlin`
  with `java.lang.OutOfMemoryError: Metaspace` (environment/memory, not a source error); the
  run above with a clean daemon and higher metaspace passed completely. Lint remained 0 errors
  (41 warnings, 2 hints, `network:vpn` 0 issues); APK rebuilt at
  `app/build/outputs/apk/debug/app-debug.apk` (42 MB, timestamp 2026-12-20 10:01 UTC).
- **Known limitations discovered:** none new.
- **Potential regressions:** none in executed suite.
- **Outstanding problems:** real-device verification remains **BLOCKED** (no `adb`, device, or
  emulator); all device-dependent claims remain unverified.

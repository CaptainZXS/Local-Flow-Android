# LocalFlow Android — Planned Features Progress

**Snapshot date:** 2026-12-20  
**Repository:** `CaptainZXS/Local-Flow-Android`  
**Baseline inspected:** `main` at commit `fba2d23` (`Add WireGuard-backed VPN engine, per-app policies, and network selection foundation`). Remote `main` advanced from `f646f0c` to `fba2d23` during this task; this pack was updated to the latest commit before committing.  
**Scope:** actual progress on the planned/unfinished work in [Planned Implementation.md](./Planned Implementation.md), based on source inspection and the evidence below.

> **Honesty rule used here:** code present in the checkout is not automatically "verified on Android." This file separates implemented source behavior, JVM/build evidence, blocked device verification, not-supported platform/engine limits, and deferred work. No planned verification or extension is marked implemented.

## 1. Evidence collected for this snapshot

### 1.1 Documentation read

Read completely or at the changed sections relevant to this snapshot:

- `README.md`
- `AGENTS.md`
- `ANDROID_DEVELOPMENT_GUIDE.md` plus its 2026-12-20 implementation addendum
- `BACKEND_AND_NETWORKING.md`
- `DEVELOPMENT_LOG.md` (all entries, including the final re-verification entry)
- `docs/VPN_ARCHITECTURE.md`
- `docs/REQUIREMENTS_CHECKLIST.md`
- ADRs `0001`-`0010`

No separate transcript of the referenced ChatGPT conversation was present in the workspace; the plan was grounded in the repository's authoritative documentation, the current source, and the visible task request.

### 1.2 Source and test assets inspected

- VPN engine: `network/vpn/src/main/java/com/localflow/android/network/vpn/WireGuardVpnController.kt`, `WireGuardConfigTool.kt`, `VpnProfileStore.kt`, `network/vpn/src/main/AndroidManifest.xml`, `network/vpn/build.gradle.kts`.
- Policy/runtime models: `core/model/.../VpnPolicyCompiler.kt`, `VpnRuntimeModels.kt`, `AppPolicyModels.kt`, `Classifiers.kt`, `RuleModels.kt`, `Enums.kt`, `EngineModels.kt`.
- Domain/data wiring: `LocalFlowEngine.kt`, `DefaultLocalFlowEngine.kt` VPN/profile/policy/reconcile paths; `PlatformInterfaces.kt`; `AppDatabase.kt`; `Entities.kt`; `RuleRepositories.kt`; `SettingsRepository.kt`; `BundleCodec.kt`; Room schema `2.json`.
- UI wiring: `SettingsScreen.kt` / `SettingsViewModel.kt` (profile import/paste/remove, consent launcher, connect/disconnect), `AppsScreen.kt` / `AppsViewModel.kt` / `AppPolicyDetailsScreen.kt`, `NetworkScreen.kt`, `LocalFlowApp.kt`.
- Guided setup baseline: `feature/onboarding/*`, `OnboardingModels.kt`, `OnboardingRepository.kt`, `ConnectivityTestModels.kt`, `AndroidProbeRunner.kt`, `ServerSocketTester.kt`, Dashboard/Settings hooks.
- Observation: `AndroidNetworkDataSource.kt`, `AndroidNetworkMapper.kt`, `AndroidAppCatalog.kt`.
- Tests: all 14 test files under `app/core/feature/network`, plus build configuration (`settings.gradle.kts`, `gradle/libs.versions.toml`, module build files).

### 1.3 Test execution for this snapshot

Independent runs on Windows against `fba2d23`, using Temurin JDK `17.0.21.1+2` and the Gradle `8.14.3` wrapper:

- `.\gradlew.bat :core:common:test :core:model:test --console=plain --no-daemon` → **PASSED** (`BUILD SUCCESSFUL` in 3m 5s): **69 tests, 0 failures, 0 errors, 0 skipped** (`IpV4Test` 8; `core:model` 61 across 9 test classes).
- `.\gradlew.bat :network:vpn:testDebugUnitTest :network:android:testDebugUnitTest --console=plain --no-daemon` → **PASSED** (`BUILD SUCCESSFUL` in 9m 8s): **22 tests, 0 failures, 0 errors, 0 skipped** (`VpnProfileEnvelopeTest` 4, `WireGuardConfigToolTest` 11, `ServerSocketTesterTest` 7).
- **Combined independent execution: 91 tests, 0 failures, 0 errors, 0 skipped** across `core:common`, `core:model`, `network:vpn`, and `network:android`.

Limits of this snapshot's execution:

- A single full `.\gradlew.bat test --console=plain --no-daemon` attempt on the same checkout was terminated by the 600-second command limit while compiling `:core:designsystem:compileDebugKotlin`, before any test task ran; the full suite was not reproduced in one command here.
- `core:data` (25 tests, including Robolectric) and `feature:onboarding` (7 tests) were not independently re-run in this snapshot. `DEVELOPMENT_LOG.md` records the implementation agent's full run as 177 executions / 123 unique test methods, all passed.
- No instrumented or real-device tests were run; no `androidTest` source exists.

### 1.4 Not executed for this snapshot

- Real-device/emulator installation, launch, UI interaction, system VPN consent, Android Keystore key creation, interface establishment, WireGuard tunnel traffic, packet-level per-app routing, DNS/IPv6 leak checks, network handover, or Logcat verification: **BLOCKED** (no Android device/emulator attached; no `androidTest` source exists).
- `lint`, `assembleDebug`, `assembleRelease`: not run in this docs-only task. `DEVELOPMENT_LOG.md` records earlier runs by the implementation agent (see Section 1.5); those are historical records, not re-executed here.

### 1.5 Historical evidence recorded in `DEVELOPMENT_LOG.md`

The implementation agent recorded on 2026-12-20:

- Full `./gradlew test`: **PASSED**, 177 executions / 123 unique test methods, 0 failed, 0 skipped.
- `lint`: **PASSED** with 0 errors, 41 warnings, 2 hints.
- `assembleDebug`: **PASSED**, debug APK with WireGuard native libs for four ABIs.
- Real-device checks: **BLOCKED** (no `adb`, device, or emulator).

This snapshot independently re-read the test sources and attempted the JVM suite on the latest commit; see Section 1.3 for the result actually observed here.

## 2. Planned-feature status summary

| ID | Planned feature or remaining gap | Status | Source/evidence | Why unfinished |
|---|---|---|---|---|
| PF-01 | Real-device verification of WireGuard VPN, consent, Keystore, per-app routing, DNS/IPv6, lifecycle | **BLOCKED / NOT VERIFIED** | Engine, config tool, envelope encryption, compiler, UI wiring, and unit tests exist; `DEVELOPMENT_LOG.md` Entry 8/9 says device checks are BLOCKED. | No device/emulator/`adb`; no `androidTest` source; Android Keystore, `VpnService.prepare`, TUN, native `wireguard-go`, packet routing, handover, and OEM background behavior have never been executed on Android here. |
| PF-02 | Background resilience: foreground notification/keep-alive decision | **PLANNED / NEEDS DESIGN** | README and `docs/VPN_ARCHITECTURE.md` state the WireGuard library's `GoBackend$VpnService` is not a foreground service and posts no notification; `WireGuardVpnController` reports unexpected `DOWN` as external disconnect. | No ADR/design yet; adding an FGS must remain honest and cannot duplicate or fake the VPN service. The current limitation is documented, not implemented. |
| PF-03 | IP-rule destination exclusion inside LocalFlow VPN (`BYPASS_VPN`/`excludeRoute`) | **BLOCKED by engine; NOT SUPPORTED** | `StatusClassifier.classifyIpRule` explicitly reports `BYPASS_VPN` as configuration-only; README/ADR 0010/log state `GoBackend` has no `excludeRoute` hook; `THROUGH_VPN` IP rules remain `PLANNED`. | Selected upstream engine offers no hook; requires a reviewed engine/architecture change and API 33+ routing proof before any claim. |
| PF-04 | Per-app Wi-Fi/cellular transport selection enforcement | **BLOCKED by platform + engine; NOT SUPPORTED** | `NetworkPolicy` is persisted and evaluated; `AppPolicyEvaluator` returns `UNSUPPORTED`/`BLOCKED`, combined `PARTIALLY_SUPPORTED`; README/log state `GoBackend` uses `setUnderlyingNetworks(null)` and exposes no socket-binding hook. | Android has no public API to pin another app's transport, and the current engine cannot pin its own upstream. Needs a different architecture if product requires it. |
| PF-05 | Guided setup / Setup Assistant / server connectivity hardening and device validation | **PARTIALLY IMPLEMENTED / NOT VERIFIED** | Eight-step flow, DataStore persistence, target CRUD/validation, real multi-path TCP tester, Dashboard My Server, Settings Setup Assistant/reset, 31 directly related JVM tests. | No engine/ViewModel/Compose UI tests, no `androidTest`, no device runs, docs omit the feature, and UI/device behavior under real VPN/network transitions is unverified. |
| PF-06 | Verification and CI hardening | **PARTIALLY IMPLEMENTED / NOT VERIFIED** | 14 test files / 123 unique `@Test` methods; `DEVELOPMENT_LOG.md` records test/lint/build PASSED; source has no tests for `DefaultLocalFlowEngine`, `WireGuardVpnController`, ViewModels, Compose UI, or Android integration. | Missing test layers and `androidTest` sources; no CI/device matrix evidence in this checkout; this snapshot's JVM run is recorded below. |
| PF-07 | Explicit USB transport callback and observation parity | **PARTIALLY IMPLEMENTED** | `AndroidNetworkMapper` maps `TRANSPORT_USB` on API 31+; `AndroidNetworkDataSource` registers only default, Wi-Fi, cellular, Ethernet, and VPN-capable callbacks. | No dedicated USB callback; docs currently claim it. No USB device test. |
| PF-08 | Documentation and evidence consistency | **PLANNED** | See Section 5 discrepancies. | Separate authorized docs change needed; this task was limited to the three files in `Planned Features/`. |
| PF-09 | Optional post-1.0 enhancements | **DEFERRED** | Not in source; listed only as backlog candidates in the guide. | Post-1.0 product/privacy/security decisions required. |

## 3. Implemented source baseline (so planned work is not confused with existing features)

| Capability | Source evidence | Current verification status |
|---|---|---|
| Monitor Mode observation, IP-rule/app-policy persistence, diagnostics, settings, import/export, logs, background snapshots | `AndroidNetworkDataSource`, `AndroidProbeRunner`, Room/DataStore repositories, `BundleCodec`, `BackgroundCheckWorker`, feature screens | JVM tests for pure/repository pieces; Android/device behavior NOT VERIFIED. |
| LocalFlow VPN Mode with real WireGuard engine | `:network:vpn` `WireGuardVpnController`, `WireGuardConfigTool`, `VpnProfileStore`; `GoBackend$VpnService` from `com.wireguard.android:tunnel:1.0.20260102` | Source wired; JVM/build evidence in `DEVELOPMENT_LOG.md`; real-device consent/Keystore/tunnel/packet behavior BLOCKED/NOT VERIFIED. |
| Per-app VPN include/exclude plan compilation | `VpnPolicyCompiler`, `WireGuardConfigTool.buildManagedConfig`, `DefaultLocalFlowEngine.reconcileLocked`, `applyPlan` | Pure unit tests cover scopes, installed/missing/duplicate/own package, fingerprints, managed config lists; actual Android interface lists NOT VERIFIED. |
| Independent app policy dimensions + honest evaluator | `AppPolicyModels.kt`, `StatusClassifier`, `AppPolicyDetailsScreen`, Room migration 1→2 | 61 `core:model` tests + 2 migration tests; `ENFORCED` only with established current plan; device behavior NOT VERIFIED. |
| Encrypted profile storage | `EncryptedFileVpnProfileStore`, `VpnProfileEnvelope` (AES-256-GCM; Android Keystore key) | Envelope JVM tests cover round-trip/fresh IV/tamper/wrong key/malformed; Android Keystore path itself NOT RUN on device. |
| Guided setup, server targets, multi-path TCP server test, Setup Assistant | `feature/onboarding/*`, `OnboardingRepository`, `AndroidProbeRunner.testServer`, `ServerSocketTester`, Dashboard/Settings hooks | 31 related JVM tests (flow/models/repository/socket/evaluator); no UI/engine/device tests. |
| Lockdown/always-on visibility | `VpnRuntimeSnapshot` nullable fields; `WireGuardVpnController` queries backend only while active; evaluator warns/blocks honestly | Pure evaluator tests; real backend flags NOT VERIFIED. |

### Honest capability limits already implemented in copy/logic

- `WIFI_ONLY`/`MOBILE_DATA_ONLY` are saved preferences only; there is no per-app transport pin. Combined with genuinely enforced VPN routing they report `PARTIALLY_SUPPORTED`.
- `BYPASS_VPN` IP rules remain `CONFIGURED` configuration-only in LocalFlow VPN Mode; `THROUGH_VPN` IP rules remain `PLANNED`.
- `ENFORCED` for app VPN policy means the app is in/excluded from Android's established interface list and the active plan matches the current plan fingerprint. It does not claim per-app packet capture.
- Guided setup's sharing-app selection is metadata only, and its protocol choice is descriptive only; the server test performs plain TCP.
- Third-party VPN provider identity, routes, split tunnel, and kill switch remain unavailable to LocalFlow.

## 4. Detailed progress against planned work

### PF-01 — Real-device verification (blocked)

- **Source complete enough to test:** WireGuard engine controller, strict config validation, encrypted profile store, consent launcher in Settings, connect/disconnect, plan apply/re-establish, fail-safe teardown, runtime stats, nullable lockdown/always-on, per-app evaluator, app details UI.
- **Historical record:** `DEVELOPMENT_LOG.md` Entry 8/9 records JVM tests, lint, and debug APK success; explicitly marks device install/consent/Keystore/TUN/packet/handover checks BLOCKED.
- **Not done:** every Android-runtime verification listed in PF-01. There are no `androidTest` sources. No server-side/companion-app proof exists.
- **Why unfinished:** environment has no usable Android device/emulator; tests cannot substitute for system consent, Keystore hardware/service, native `wireguard-go`, or real app routing.

### PF-02 — Background keep-alive/notification (planned/needs design)

- **Current truth:** library's `GoBackend$VpnService` is not a foreground service; no LocalFlow notification/keep-alive is provided; OEM/Android background limits can stop the tunnel process; unexpected DOWN is reported as externally disconnected.
- **Not done:** ADR/decision, any legitimate FGS/notification implementation, Play declarations, device battery/background testing.
- **Why unfinished:** requires a design that preserves a single real VPN service and honest lifecycle; adding a fake/duplicate service is prohibited.

### PF-03 / PF-04 — IP exclusion and transport pinning (blocked/not supported)

- **Current truth:** `GoBackend` lacks `excludeRoute()` and underlying-network/socket hooks. The evaluator and UI already label these capabilities `UNSUPPORTED`/`BLOCKED`/`CONFIGURED_ONLY`/`PARTIALLY_SUPPORTED` rather than claiming enforcement.
- **Not done:** engine-level support, device routing proof, any new architecture.
- **Why unfinished:** blocked by platform and selected engine; cannot be implemented honestly inside the current `GoBackend` contract. Revisit only if product requires and a reviewed alternative exists.

### PF-05 — Setup hardening (partial)

- **Done:** eight steps, validation, persistence, saved targets, real multi-path TCP test, evaluator outcomes, Dashboard/Settings wiring, 31 related JVM tests.
- **Not done:** engine/ViewModel/Compose UI/instrumented tests; real-device runs with third-party/LocalFlow VPN active; README/checklist documentation.
- **Why unfinished:** UI/Android layers have no test coverage and no device evidence; docs were not updated for onboarding.

### PF-06 — Verification hardening (partial)

- **Done:** 123 unique JVM test methods across 14 files covering IPv4, classifiers, policy compiler/evaluator, onboarding models/flow/repo, server socket tester, bundle codec, Room repositories, migration 1→2, WireGuard config tool, and profile envelope.
- **Not done:** tests for `WireGuardVpnController`, `DefaultLocalFlowEngine` VPN/profile/reconcile paths, ViewModels, Compose UI, Android callbacks/SAF/WorkManager/Keystore/VPN service, device matrix, CI, full re-run of lint/release build for this snapshot.
- **Why unfinished:** missing test layers and device infrastructure; see actual JVM run result below.

### PF-07 — USB callback (partial)

- **Done:** USB enum/label and API 31+ capability mapping.
- **Not done:** explicit `TRANSPORT_USB` callback; real-device USB tethering test.
- **Why unfinished:** not added in source; docs overstate the callback set.

### PF-08 — Documentation consistency (planned)

- **Observed discrepancies:** see Section 5.
- **Not done:** correcting them in this task due explicit scope of adding only the three files in `Planned Features/`.
- **Why unfinished:** needs a separate authorized documentation change after verifying the exact intended wording/evidence.

## 5. Documentation inconsistencies and gaps found

1. **README module layout** omits `feature/onboarding` and does not describe guided setup, Setup Assistant, My Server, or server targets.
2. **Requirements checklist** has no rows for those setup/onboarding/server-test features.
3. **Instrumented test claim:** checklist line 118 marks "Instrumented/Compose device tests compiled" as `VERIFIED`, but no `androidTest` source directory exists in the checkout. No instrumented test can be compiled from this source.
4. **ADR 0009 is stale:** it states `ENFORCED` is unreachable and LocalFlow VPN Mode has no upstream engine, contradicting ADR 0010, README, checklist, and source. It needs an amendment/cross-reference.
5. **Development log stale checklist:** `DEVELOPMENT_LOG.md` "Remaining Work" still leaves Phase 2-8 unchecked while later entries claim those phases completed and verified. Append a correction rather than erasing history.
6. **USB callback overstatement:** ADR 0004 and checklist say the fixed callback set includes USB (API 31+); `AndroidNetworkDataSource` registers no USB callback. Only the mapper labels USB if delivered through another callback.
7. **Weak recovery test:** `OnboardingRepositoryTest.corruptedJsonDoesNotCrash` does not actually inject malformed JSON; it only reads a fresh repository.
8. **Permission wording nuance:** README/checklist/log refer to no new manifest permission and six existing merged permissions; LocalFlow's own `app/src/main/AndroidManifest.xml` lists three (`ACCESS_NETWORK_STATE`, `INTERNET`, `POST_NOTIFICATIONS`), with others contributed by dependencies. Documentation should state the exact verified merged set when reporting APK evidence.
9. **Historical environment statements:** checklist references JDK 17.0.20.1/Gradle 8.14.3/Linux aarch64 and a 0-byte adb stub from an earlier environment; these are historical, not current environment facts.

## 6. Test coverage observed (static inspection)

| Module | Test file | `@Test` methods | Focus | Main gaps |
|---|---|---:|---|---|
| `core:common` | `IpV4Test.kt` | 8 | IPv4 validation, optional ports, IDs, package validation, time round-trip | — |
| `core:data` | `BundleCodecTest.kt` | 9 | Round-trip, unknown fields, Windows skip, sanitize/limits, rejection, sensitive exclusion | No SAF/URI integration |
| `core:data` | `AppDatabaseMigrationTest.kt` | 2 | Robolectric migration 1→2 mapping and empty table/index | No larger migration history (v2 latest) |
| `core:data` | `OnboardingRepositoryTest.kt` | 8 | Setup progress, targets CRUD/validation/duplicates, report clearing, reset, recovery smoke | Malformed JSON not actually injected |
| `core:data` | `RepositoryTest.kt` | 6 | Room CRUD, replaceAll, app baseline/limit, history, settings | Device persistence/restart not tested |
| `core:model` | `AppPolicyEvaluatorTest.kt` | 14 | Independent dimensions, unsupported/blocked/partial, conflicts, third-party VPN | Pure only |
| `core:model` | `AppPolicyVpnRuntimeTest.kt` | 8 | Established-plan enforcement, stale/blocked/third-party/lockdown/allowlist | Pure only; no real interface lists |
| `core:model` | `ClassifiersTest.kt` | 23 | Status classification, evidence, summaries, alerts, diagnostics, VPN observation, baseline | Pure only |
| `core:model` | `OnboardingModelsTest.kt` | 9 | Host/target validation, VPN detection state, server evaluator, serialization | No Android Network binding |
| `core:model` | `VpnPolicyCompilerTest.kt` | 7 | Both scopes, missing/duplicate/own package, empty allowlist, fingerprint | Pure only |
| `feature:onboarding` | `OnboardingFlowTest.kt` | 7 | Step clamping/progress, VPN mismatch, continue rules | No Compose UI tests |
| `network:android` | `ServerSocketTesterTest.kt` | 7 | Real local TCP success/refused, DNS, bind failure, unavailable, callbacks | No `AndroidProbeRunner.testServer` or Android `Network` test |
| `network:vpn` | `VpnProfileEnvelopeTest.kt` | 4 | AES-GCM round-trip, fresh IV, tamper/wrong key, malformed | No Android Keystore device execution |
| `network:vpn` | `WireGuardConfigToolTest.kt` | 11 | Validation, single peer/default route/DNS/MTU/IPv6, managed lists | No `WireGuardVpnController`/GoBackend lifecycle test |
| **Total** | **14 files** | **123 unique** | | **No tests in `:app`, `:core:domain`, `:core:designsystem`, or other feature modules; no `androidTest` source** |

`DEVELOPMENT_LOG.md` reports 177 executions because Android library modules run debug and release unit-test variants (123 unique methods). This snapshot's own execution result is recorded below.

### Test execution result

- **Independent targeted execution on `fba2d23`: PASSED** — 91 tests, 0 failures/errors/skipped (`core:common` 8, `core:model` 61, `network:vpn` 15, `network:android` 7).
- **Full single-command `test`: NOT COMPLETED in this snapshot** — the 600-second tool limit stopped the run during compilation before any test task executed. `core:data` (25 including Robolectric) and `feature:onboarding` (7) remain independently unexecuted here.
- **Historical implementation record (`DEVELOPMENT_LOG.md`, Entry 9): PASSED** — full `test` 177 executions / 123 unique methods, 0 failed, 0 skipped; `lint` 0 errors; `assembleDebug` succeeded.
- **Instrumentation/device tests: BLOCKED / NOT RUN** — no device/emulator and no `androidTest` source.

## 7. Recommended next work

1. **Obtain Android device/emulator access and execute PF-01.** Verify Keystore, consent, real WireGuard tunnel, companion-app routing in both scopes, fail-closed DNS/IPv6, lockdown, revoke/other VPN, process death, and handover. Record dated evidence and fix any failures before claiming completion.
2. **Add PF-06 layers:** engine tests with fake `VpnControl`, ViewModel/Compose UI tests, `androidTest` sources, CI, and device matrix.
3. **Make PF-02 decision:** foreground notification/keep-alive ADR or explicitly keep and highlight the background-limitation copy.
4. **Finish PF-05 and PF-08:** setup UI/device tests, docs alignment, ADR 0009 amendment, DEVELOPMENT_LOG correction, USB callback parity (PF-07).
5. **Only if product requires PF-03/PF-04:** research a reviewed engine/architecture that can genuinely provide them; otherwise keep them NOT SUPPORTED.

## 8. Bottom line

- **Implemented in source and JVM/build tested by the implementation log:** Monitor Mode; WireGuard-backed LocalFlow VPN engine; encrypted profile envelope; strict profile validation; single-list per-app VPN policy compiler/evaluator; Room 1→2 migration; guided setup/server-target/socket-tester baseline.
- **Implemented in source but NOT device-verified (BLOCKED):** actual VPN consent/Keystore/TUN/`wireguard-go` traffic, real per-app routing, lockdown/always-on observation, UI flows, Android callbacks/SAF/WorkManager.
- **Planned/needs design:** background keep-alive/foreground notification decision; test/CI hardening; setup hardening; documentation repair.
- **Blocked/not supported by current platform+engine:** IP-rule destination exclusion inside LocalFlow VPN, per-app Wi-Fi/cellular transport pinning; optional post-1.0 backlog deferred.
- **No planned feature is marked implemented or verified.**

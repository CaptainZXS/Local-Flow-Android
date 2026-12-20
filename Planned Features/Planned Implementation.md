# LocalFlow Android — Planned Implementation

> **Document basis (2026-12-20).** This plan was written from the current task, the repository's authoritative documents, and direct inspection of `main` at commit `fba2d23` (`Add WireGuard-backed VPN engine, per-app policies, and network selection foundation`). A separate transcript of the referenced ChatGPT conversation was not present in this workspace; no requirement has been invented beyond the repository documentation and the visible request. Actual completion status and test evidence are in [Progress.md](./Progress.md).

## 1. Purpose and planning baseline

LocalFlow Android now contains two operating modes:

- **Monitor Mode (default):** observes networks and VPN transports, stores IP rules and app policies, runs bound-socket TCP diagnostics, and never creates a VPN interface.
- **LocalFlow VPN Mode (opt-in):** uses the official Apache-2.0 WireGuard Android tunnel library (`com.wireguard.android:tunnel:1.0.20260102`, `GoBackend`) with a user-imported profile, explicit confirmation, and Android `VpnService.prepare()` consent. Per-app VPN inclusion/exclusion is compiled from saved app policies into one allowed or disallowed interface list.

The previous "LocalFlow VPN Mode is unavailable" plan is superseded by ADR 0010. What remains planned is the work needed to **verify, harden, document, and selectively extend** this implementation. Nothing in this document is evidence that an item is complete.

### Status vocabulary

| Label | Meaning |
|---|---|
| **IMPLEMENTED** | Source exists, is wired into the app, and has the verification recorded in `Progress.md`. |
| **PARTIALLY IMPLEMENTED** | A real code path exists but lacks required verification or does not cover every documented requirement. |
| **PLANNED** | Agreed or identified future work; not implemented. |
| **BLOCKED** | Cannot proceed until a named device, engine, product, or security gate is satisfied. |
| **NOT SUPPORTED** | Not possible or deliberately excluded under the current platform/engine constraints. |
| **NOT VERIFIED** | Code/test assets exist, but the required execution evidence is missing. |

**Important distinction:** "not yet verified on hardware" is not the same as "not implemented." Likewise, "saved preference" is not "enforced."

## 2. Non-negotiable guardrails

1. **Honesty over completeness.** `ENFORCED`/`ROUTE_APPLIED` for app rules means membership in the established LocalFlow VPN interface plan, not packet-capture proof for another app. Never show enforcement while disconnected, in Monitor Mode, or with a stale plan.
2. **No fake VPN or fake keep-alive.** Do not add a drop-only TUN, placeholder toggle, duplicate mock VPN service, or a foreground service that is not genuinely tied to an active tunnel.
3. **No third-party VPN control.** LocalFlow cannot read or modify another VPN's provider, routes, split tunnel, or kill switch. Connecting LocalFlow VPN replaces another VPN only through user confirmation and Android consent.
4. **No root or privileged workarounds.** No `su`, `iptables`, shell routing, hidden APIs, accessibility abuse, or device-owner assumptions.
5. **Least privilege and secret safety.** WireGuard private keys stay encrypted with Android Keystore AES-256-GCM, never appear in logs/exports/UI, and are excluded from bundles. Do not add permissions without a tested requirement.
6. **Keep the saved-vs-enforced separation.** `NetworkPolicy` and `VpnPolicy` remain independent dimensions. `WIFI_ONLY`/`MOBILE_DATA_ONLY` are not silently converted into VPN decisions.
7. **Planned work is never marked implemented.** Update code, tests, device evidence, and docs together.

## 3. Planned feature register

| ID | Planned feature or remaining gap | Priority | Gate | Current status |
|---|---|---|---|---|
| PF-01 | Real-device verification of WireGuard VPN, consent, Keystore, per-app routing, DNS/IPv6, and lifecycle | P0 | Android device/emulator with `adb`; test WireGuard endpoint; companion test apps | BLOCKED / NOT VERIFIED |
| PF-02 | Background resilience: foreground notification/keep-alive decision for LocalFlow VPN | P1/P2 | Architecture decision that preserves the single real `VpnService`; Play/FGS declaration if applicable | PLANNED / NEEDS DESIGN |
| PF-03 | IP-rule destination exclusion inside LocalFlow VPN (`BYPASS_VPN` / `excludeRoute`) | P2 | Reviewed engine with an exclusion hook plus API 33+ routing proof | BLOCKED by selected engine; currently NOT SUPPORTED |
| PF-04 | Per-app Wi-Fi/cellular transport selection enforcement | P2 | Viable Android/engine architecture for transport pinning | BLOCKED by platform + selected engine; currently NOT SUPPORTED |
| PF-05 | Guided setup / Setup Assistant / server connectivity hardening and device validation | P1 | Device/emulator; UI and engine tests | PARTIALLY IMPLEMENTED / NOT VERIFIED |
| PF-06 | Verification and CI hardening: engine, ViewModel, Compose UI, instrumentation, device matrix | P0/P1 | Device/emulator and CI runner | PLANNED / NOT VERIFIED |
| PF-07 | Explicit USB transport callback and observation parity | P2 | API 31+ device/emulator test | PARTIALLY IMPLEMENTED |
| PF-08 | Documentation and evidence consistency | P1 | None; requires authorized documentation change | PLANNED |
| PF-09 | Optional post-1.0 enhancements | P5 | Product/privacy/security decision | DEFERRED |

`THROUGH_VPN` for **IP rules** remains intentionally `PLANNED` (configuration-only); `BYPASS_VPN` IP rules are also configuration-only in LocalFlow VPN Mode because the selected `GoBackend` has no `excludeRoute()` hook.

## 4. Detailed plans and acceptance criteria

### PF-01 — Real-device verification of LocalFlow VPN and per-app policies

**Why this is first.** The WireGuard controller, policy compiler, config tool, envelope encryption, and UI wiring exist and pass JVM/build checks, but no physical device/emulator has run them. Android Keystore key creation, system consent, TUN establishment, native `wireguard-go`, real packet routing, and OEM background behavior cannot be proven by JVM tests.

**Required work.**

1. Install the debug APK on physical/emulated devices covering API 29, 33, 35, and 36, including at least one OEM with aggressive background management.
2. Verify Android Keystore AES-256-GCM creation, profile save, app restart/decrypt, tamper/corrupt-profile recovery, and removal. Confirm no plaintext key/config appears in logs, exports, backups, or UI.
3. Verify profile import via SAF and paste: valid single-peer full-tunnel profile, dual-stack profile, malformed/multi-peer/non-default/pre-existing-app-list profiles, and size limit.
4. Verify the full connect flow: explicit confirm dialog → `VpnService.prepare()` system dialog → cancel/deny leaves disconnected; approve reaches `ESTABLISHED`; another active VPN is replaced only after consent; LocalFlow never silently stops another VPN.
5. Verify actual WireGuard tunnel traffic with a controlled endpoint: handshake timestamp, tx/rx statistics, DNS behavior, IPv4-only fail-closed IPv6 (blocked for tunneled apps), and dual-stack behavior when IPv6 is configured.
6. Verify per-app VPN scope with companion test packages and server-side evidence, not LocalFlow's own socket:
   - Disallowed-list scope (`ALL_EXCEPT_WI_FI_ONLY` wire value): LocalFlow + enabled installed `BYPASS_VPN` apps excluded; `DEFAULT` and `THROUGH_VPN` tunneled. `THROUGH_VPN` and `DEFAULT` stay tunneled; `BYPASS_VPN` uses underlying networking unless lockdown blocks it.
   - Allowed-list scope (`ONLY_THROUGH_VPN`): only enabled installed `THROUGH_VPN` apps tunneled; empty list does not establish; LocalFlow and all others outside the tunnel.
7. Verify policy edits, installs/removals, baseline changes, and tunnel-scope changes while connected trigger re-establishment; confirm apply failures tear down fail-safe and never leave a stale plan marked `ENFORCED`.
8. Verify lock-down and always-on flags are read only from the running LocalFlow service, nullable/unobservable otherwise, and produce `BLOCKED`/warning states as documented.
9. Verify external stop/revocation/another VPN selection, process death, reboot/always-on behavior (if configured), Wi-Fi↔cellular handover, DNS failure, and Logcat for crashes/secret leakage.
10. Verify native WireGuard `.so` page alignment (16 KB requirement) and all package/ABI checks; confirm the merged manifest/service and permissions.

**Acceptance criteria.**

- Dated device evidence exists for every item above, including packet/server-side proof for tunneled vs bypassed apps.
- No false `ENFORCED`, no leak when the tunnel stops or is blocked, and no stale "connected" state after revocation/process death.
- Any failed or unsupported behavior is recorded and the corresponding claim/copy is corrected or disabled.

### PF-02 — Background resilience and foreground notification decision

**Gap.** The WireGuard library owns `GoBackend$VpnService`, which is not a foreground service and posts no ongoing notification. Android/OEM background limits may stop the tunnel process. The app currently reports unexpected DOWN as externally disconnected; it does not claim persistent background keep-alive.

**Planned work.**

- Record an ADR deciding whether LocalFlow adds any keep-alive/notification UX and how it remains honest without creating a second or fake VPN service.
- If a foreground notification/service is added, verify it is legitimately tied to the active tunnel, uses the correct foreground-service type/permission, has immutable PendingIntents, and satisfies Play policy if distributed via Play.
- Alternatively, keep the current no-FGS behavior, make the limitation prominent in Settings/About/README, and verify recovery/error copy on OEMs.
- Never leave a permanent notification when no tunnel is active and never call an unverified keep-alive "connected."

**Acceptance criteria.** ADR accepted; device evidence covers backgrounding, screen-off, Doze/OEM killing, disconnect/revoke, and notification behavior (if added).

### PF-03 — IP-rule destination exclusion inside LocalFlow VPN

**Current gap.** `GoBackend` exposes no `excludeRoute()` hook. LocalFlow's `BYPASS_VPN` IP rules are saved as `CONFIGURED` watch targets and explicitly state that the selected engine does not exclude them from the tunnel; `THROUGH_VPN` IP rules remain `PLANNED`.

**Planned work (only if product requires it).**

- Evaluate a reviewed tunnel engine/library that exposes route exclusion or a maintained, documented extension; do not fork or hand-roll crypto casually.
- If an engine hook becomes available, compile enabled `BYPASS_VPN` `/32` rules into the established interface plan only on API 33+, maintain plan revisions, handle lockdown, and prove with a tunneled companion app that excluded destinations bypass the TUN.
- Keep `THROUGH_VPN` IP rules `PLANNED`; do not silently implement them.
- Without engine support and proof, keep this capability **NOT SUPPORTED** and configuration-only in UI/docs.

**Acceptance criteria.** Engine decision recorded; routing proof on API 33+ and unsupported behavior on API 29-32; no leak when upstream is down; no `CONNECTIVITY_VERIFIED` rule claims without per-app path proof.

### PF-04 — Per-app Wi-Fi/cellular transport selection enforcement

**Current gap.** Android has no public API to pin another app to Wi-Fi or cellular. The selected WireGuard engine sets underlying networks to null and exposes no tunnel socket binding hook. LocalFlow saves `WIFI_ONLY`/`MOBILE_DATA_ONLY` as preferences and reports them `UNSUPPORTED` (or `BLOCKED` when the requested transport is unavailable); combined with enforced VPN routing the verdict is `PARTIALLY_SUPPORTED`.

**Planned work (only if product requires it).**

- Treat this as an architecture research item, not a UI toggle fix. Evaluate whether any reviewed engine or supported API can bind/pin the tunnel upstream and whether system-level constraints make per-app pinning impossible.
- Never simulate enforcement or use root/shell/device-owner workarounds in the ordinary app.
- If no viable path exists, keep the current honest `UNSUPPORTED`/`PARTIALLY_SUPPORTED` reporting and document it as a platform limitation.

**Acceptance criteria.** Feasibility ADR with authoritative API/engine evidence; either proven enforcement with device tests or explicit permanent NOT SUPPORTED status.

### PF-05 — Guided setup / Setup Assistant and server-connectivity hardening

**Current state.** Source contains an eight-step setup flow, DataStore persistence for VPN declaration/sharing app/server targets/last report, target validation, real multi-path TCP testing, a Dashboard My Server card, and a Settings Setup Assistant with reset. It is wired and unit-tested at the pure/repository/socket levels, but not verified in Compose/device tests and not documented in README/checklist.

**Planned work.**

- Add engine-level tests for onboarding orchestration and ViewModel tests for Dashboard/Settings.
- Add Compose UI tests for all eight steps, skip/resume, target CRUD, validation, progress/cancel/error, result, finish, and reset.
- Add real-device tests on API 29/33/35/36 with Wi-Fi, cellular default + Wi-Fi, hostname, IPv6 literal, loopback, no network, third-party VPN, and active LocalFlow VPN. Verify setup VPN detection does not misclassify LocalFlow's own tunnel and that server tests report VPN context honestly.
- Keep the protocol field descriptive only: the test is a plain TCP connect, not an HTTP/HTTPS/FTP/SMB handshake.
- Keep the sharing-app selection metadata-only; it does not prove or control that app's route.
- Update README and checklist (PF-08).

**Acceptance criteria.** Full flow passes on at least one real device, UI/engine tests pass, no result is shown without a real report, and docs match source.

### PF-06 — Verification and CI hardening

**Required work.**

1. Add engine tests using fake `VpnControl`, probe runner, network source, and repositories for connect/disconnect/fail-safe/apply-plan/onboarding/import rollback/background check.
2. Add ViewModel and Compose UI tests for Settings VPN profile/consent/connect/disconnect, App policy detail/editor, Dashboard test connection, Setup Assistant, adaptive layouts, and accessibility semantics.
3. Add `androidTest` sources for real `ConnectivityManager` callbacks, `PackageManager` visibility, SAF import/export, WorkManager, Room persistence after restart, and VPN service consent/lifecycle (emulator/device).
4. Run the full matrix: `./gradlew test`, `lint`, `assembleDebug`, `assembleRelease`; record exact versions/results; add CI where available.
5. Add security checks: merged manifest permissions/exported components, no secrets in logs/bundles, PendingIntent flags, backup exclusion, 16 KB native alignment, no root/shell/hidden API use.
6. Never claim tests compiled/passed unless the source exists and the command actually ran.

**Acceptance criteria.** Every VERIFIED/IMPLEMENTED claim maps to a committed test or dated manual evidence with device/API details. Missing layers are labeled NOT RUN/NOT VERIFIED.

### PF-07 — Explicit USB transport callback

**Current gap.** `AndroidNetworkMapper` maps `TRANSPORT_USB` on API 31+, but `AndroidNetworkDataSource.start()` registers callbacks only for default network, Wi-Fi, cellular, Ethernet, and VPN-capable requests. USB is observed only when delivered by default/VPN-capable callbacks.

**Planned work.** Add a `TRANSPORT_USB` callback guarded for API 31+, in the same fixed callback/unregister lifecycle; verify no duplicates/leaks on USB tethering and test API 29/31/33/35/36.

**Acceptance criteria.** Dedicated callback works on a real/emulated USB network and docs accurately describe the callback set.

### PF-08 — Documentation and evidence consistency

**Known discrepancies to resolve in a separate authorized docs change.**

1. `README.md` module layout omits `feature/onboarding` and does not describe guided setup, Setup Assistant, server targets, or My Server.
2. `docs/REQUIREMENTS_CHECKLIST.md` has no rows for onboarding/setup/server-test features.
3. The checklist marks "Instrumented/Compose device tests compiled" as `VERIFIED`, but no `androidTest` source directory exists; the statement is unsupported.
4. ADR 0009 still says `ENFORCED` is unreachable and LocalFlow VPN Mode is unavailable, contradicting ADR 0010, README, checklist, and source. Add an explicit amendment/cross-reference.
5. `DEVELOPMENT_LOG.md` "Remaining Work" still leaves Phase 2-8 checkboxes open while Entries 2-9 claim they completed; append a correction or update status without erasing history.
6. ADR 0004 and the checklist claim USB callback registration that the source does not perform.
7. `OnboardingRepositoryTest.corruptedJsonDoesNotCrash` does not inject malformed JSON.
8. Clarify the permission wording: LocalFlow's own manifest adds no new permission, while the merged APK includes dependency-contributed permissions. State the exact verified set from the built manifest.

**Acceptance criteria.** Each statement about setup, test status, callback coverage, permissions, and VPN availability matches current source and evidence.

### PF-09 — Optional post-1.0 backlog (deferred)

Wi-Fi SSID/name via permission, per-app "recently used" via Usage Access, background reachability probes, Quick Settings tile, Android TV/desktop layouts, Wear OS, LocalSend/multicast/service discovery, DNS policy/blocklists, IPv6 IP rules, and signing-digest baseline attestation remain deferred and require explicit product/privacy/security decisions.

## 5. Sequencing

1. **Now (P0):** execute PF-01 device verification and PF-06 test-layer/build/security checks; no new large features before the core VPN path is proven on hardware.
2. **P1:** finish PF-05 setup UI/device validation; resolve PF-08 documentation discrepancies; make the PF-02 keep-alive/notification decision.
3. **P2:** close PF-07 USB parity; evaluate PF-03/PF-04 only if product requires those capabilities and a reviewed engine architecture exists.
4. **Later:** PF-09 backlog items only after Monitor Mode + LocalFlow VPN are stable and documented.

## 6. Explicit non-goals / do-not-ship list

- Do not claim a third-party VPN can be inspected, bypassed, or modified; do not claim LocalFlow controls another VPN's split tunneling or kill switch.
- Do not ship a placeholder/drop-only TUN, plaintext tunnel, second fake VPN service, or root/shell workaround.
- Do not claim per-app packet verification, `ENFORCED`, or `ROUTE_APPLIED` from plan membership alone or from LocalFlow's own socket tests.
- Do not present `WIFI_ONLY`/`MOBILE_DATA_ONLY` as enforced or `BYPASS_VPN` IP rules as excluded from the current WireGuard tunnel.
- Do not enable/attach an FGS or always-on/lockdown switch without a real implementation, required permissions/Play declaration, and device proof.
- Do not mark items IMPLEMENTED/VERIFIED from code or screens alone.

## 7. Traceability

| Source | Role in this plan |
|---|---|
| `README.md` | Current product scope, VPN limits, module layout, toolchain. |
| `AGENTS.md` | Mandatory workflow, honesty/testing rules, Git safety, final report. |
| `ANDROID_DEVELOPMENT_GUIDE.md` | Blueprint plus 2026-12-20 implementation addendum and Q1-Q17 decisions. |
| `BACKEND_AND_NETWORKING.md` | Windows reference and cross-platform limits. |
| `DEVELOPMENT_LOG.md` | Append-only implementation history and recorded test/lint/build/device-block status. |
| `docs/VPN_ARCHITECTURE.md` | Options, selected WireGuard design, threat model, routing matrix, verification plan. |
| `docs/REQUIREMENTS_CHECKLIST.md` | Requirement status matrix (with noted gaps). |
| `docs/adr/0002`, `0004`, `0009`, `0010` | Mode/VPN scope, observation design, independent policy dimensions, WireGuard engine decision. |
| `network/vpn`, `core/model/VpnPolicyCompiler.kt`, `AppPolicyModels.kt`, `VpnRuntimeModels.kt`, `feature/onboarding` | Source evidence for implemented vs unfinished behavior. |

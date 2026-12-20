# LocalFlow Android — Instructions for Planned-Feature Work

> **Audience.** Coding agents and maintainers continuing LocalFlow Android after the 2026-12-20 documentation snapshot (`main` at `fba2d23`). Read this together with [Planned Implementation.md](./Planned Implementation.md) and [Progress.md](./Progress.md).

## 1. Read before changing anything

Read these completely at the start of every task:

1. `README.md`
2. `ANDROID_DEVELOPMENT_GUIDE.md` (including the 2026-12-20 implementation addendum)
3. `BACKEND_AND_NETWORKING.md`
4. `AGENTS.md`
5. `DEVELOPMENT_LOG.md`
6. `docs/VPN_ARCHITECTURE.md`
7. `docs/REQUIREMENTS_CHECKLIST.md`
8. Every ADR in `docs/adr/` (0001-0010)
9. `Planned Features/Planned Implementation.md`, `Progress.md`, and this file

Then inspect current source, tests, `git status`, and recent commits. Documentation, `DEVELOPMENT_LOG.md`, and source disagree in several places (see PF-08); investigate before choosing a behavior. Do not silently assume an old statement is still true.

**Source-of-truth order.** The current user request and authoritative repository docs define requirements; source plus executed tests/device evidence define actual progress. This `Planned Features` pack tracks that truth and must be updated when facts change.

## 2. Current product boundary (do not regress it)

- **Monitor Mode is the default** and never starts a VPN service or changes routing.
- **LocalFlow VPN Mode is implemented in source** using `com.wireguard.android:tunnel:1.0.20260102` (`GoBackend`, its non-exported `GoBackend$VpnService`). A valid user-imported WireGuard profile plus explicit confirmation and `VpnService.prepare()` consent is required. Real-device/packet verification is still **BLOCKED/NOT VERIFIED**.
- **App policies have two independent saved dimensions:** `networkPolicy` (`SYSTEM_DEFAULT`, `WIFI_ONLY`, `MOBILE_DATA_ONLY`) and `vpnPolicy` (`DEFAULT`, `THROUGH_VPN`, `BYPASS_VPN`). Room schema v2 and bundle migration preserve legacy values.
- **Per-app VPN inclusion/exclusion** is compiled into one allowed or disallowed interface list and enforced by Android for LocalFlow's own tunnel. `ENFORCED` means established interface-plan membership with the current plan fingerprint, never per-app packet-capture proof.
- **Not supported by current platform/engine:** per-app Wi-Fi/cellular transport pinning; IP-rule `excludeRoute()` destination exclusion inside the WireGuard tunnel; modifying any third-party VPN; raw ICMP/gateway control. These must remain honestly labeled.
- **No foreground notification/keep-alive** is provided by the WireGuard library service; OEM/Android background limits can stop it. Do not add a fake/duplicate FGS.

## 3. Hard rules

1. **Never present planned or unverified work as implemented.** Use `IMPLEMENTED`, `PARTIALLY IMPLEMENTED`, `PLANNED`, `BLOCKED`, `NOT SUPPORTED`, `NOT VERIFIED` precisely.
2. **No fake backend or fake VPN.** Every displayed status comes from real state. A screen/button is not implementation evidence.
3. **No drop-only TUN, placeholder VPN toggle, second fake VPN service, or plaintext tunnel.**
4. **Never claim third-party VPN control.** LocalFlow can observe VPN transport only; provider/owner/routes/split tunnel/kill switch of another VPN are unavailable.
5. **No root, `su`, `iptables`/`ndc`, shell routing, hidden/non-SDK APIs, accessibility abuse, or device-owner assumptions.**
6. **No new permissions without a tested requirement.** VPN consent comes from `VpnService.prepare()`, not a manifest permission. The WireGuard library contributes its own protected service.
7. **Secret handling.** WireGuard profiles are encrypted with Android Keystore AES-256-GCM. Never log, display, export, or diagnose the private key/config text; error messages must stay sanitized.
8. **Do not promote statuses without evidence.** Monitor Mode rules stay `CONFIGURED`/`PLANNED`/`DISABLED`; `ENFORCED`/`ROUTE_APPLIED` only with an established current VPN plan and package membership; a successful server test proves only LocalFlow's own TCP reachability.
9. **Keep unrelated files untouched.** Preserve existing uncommitted work. Do not commit build outputs, caches, secrets, or local configuration.
10. **Commit and push only when the user asks.** Verify the pushed result when requested.

## 4. Work order

### Step 0 — Baseline and safety

- Record current commit/branch/working tree.
- Read the mandatory docs and source for the area.
- Run narrow tests first, then the required full set.
- Record exact commands/results; label unexecuted checks `NOT RUN` or `BLOCKED` with the real reason.

### Step 1 (P0) — Real-device and packet-level verification (PF-01, PF-06)

Do this before expanding scope:

1. Build and install the debug APK on API 29/33/35/36 devices/emulators (including an OEM with aggressive background limits if available).
2. Verify Android Keystore profile save/decrypt/delete, consent cancel/approve, interface establishment, WireGuard handshake/stats, tunnel traffic, DNS and IPv4/IPv6 fail-closed behavior.
3. Use companion test packages and controlled server-side/TUN evidence to prove allowed/disallowed scope, `THROUGH_VPN`/`DEFAULT`/`BYPASS_VPN`, policy reapply, missing/updated packages, lockdown, revoke/other VPN, process death, and Wi-Fi↔cellular handover.
4. Add missing engine, ViewModel, Compose UI, and `androidTest` sources; run `test`, `lint`, `assembleDebug`, `assembleRelease`.
5. Check merged manifest permissions/components, secret leakage, PendingIntent flags, backup rules, 16 KB native alignment, and Logcat.

**Exit criteria:** every VPN/per-app/security claim has dated device evidence or is corrected/disabled. No hardware claims from JVM tests alone.

### Step 2 (P1) — Setup/UI hardening, docs, and background decision (PF-05, PF-08, PF-02)

1. Add engine/ViewModel/Compose/instrumented tests for the eight-step guided setup, Setup Assistant, My Server card, target CRUD, server test, and reset. Verify with third-party VPN and LocalFlow VPN active.
2. Keep the sharing-app selection metadata-only and protocol field descriptive-only; the test is plain TCP.
3. In a separately authorized docs change, fix README/checklist/ADR 0009/DEVELOPMENT_LOG gaps listed in PF-08.
4. Decide and record whether LocalFlow adds any honest foreground notification/keep-alive without duplicating the real VPN service; otherwise keep the limitation prominent.

### Step 3 (P2) — Limited extensions

- **PF-07:** add the API 31+ USB transport callback if the fixed callback set is required; test on real/emulated USB tethering.
- **PF-03/PF-04:** evaluate IP-rule destination exclusion and transport pinning only if product requires them and a reviewed engine/architecture can genuinely support them. Never fake either capability; otherwise keep them NOT SUPPORTED.
- **PF-09:** defer post-1.0 items until core VPN + Monitor Mode are stable and documented.

## 5. Required testing and build discipline

From the repository root after meaningful code changes:

```bash
./gradlew test
./gradlew lint
./gradlew assembleDebug
./gradlew assembleRelease
```

Use `gradlew.bat` on Windows. If memory is limited, a safe override (documented in README) is:

```bash
./gradlew -Dorg.gradle.jvmargs="-Xmx2g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8" test lint assembleDebug
```

Testing rules:

- Report `PASSED`, `FAILED`, `BLOCKED`, or `NOT RUN`; never claim execution without the command/evidence.
- JVM tests do not replace real `ConnectivityManager`, `VpnService`, Keystore, SAF, notification, or WorkManager verification.
- A compiled test source set is not executed tests. If no `androidTest` source exists, do not claim instrumented tests compiled.
- For docs-only changes, validate Markdown/diff/links and git scope; run relevant tests only if code changed.
- Keep logs free of keys, config text, payloads, SSID/BSSID/MAC, and location.

## 6. Documentation maintenance

When behavior or evidence changes:

- Update `Progress.md` with status, source paths, exact test/device evidence, and date.
- Update `Planned Implementation.md` if scope/gates/acceptance criteria change.
- Update this file if workflow changes.
- Update `README.md`, `docs/REQUIREMENTS_CHECKLIST.md`, `DEVELOPMENT_LOG.md` (append-only), ADRs, and `docs/VPN_ARCHITECTURE.md` as appropriate in the same change when authorized.
- Never edit a status to `IMPLEMENTED`/`VERIFIED` without source and evidence. Never erase earlier development-log entries; append corrections.

## 7. Git and delivery workflow

1. `git status` and `git diff` before editing; preserve unrelated work.
2. Limit changes to requested files/modules.
3. Verify on disk and run checks.
4. Stage only intended files; inspect `git diff --cached` and `git diff --cached --stat`.
5. Commit with a focused message once authorized; fetch/rebase if the remote advanced; push only to the requested branch.
6. Verify pushed files on GitHub when the task requires it.

## 8. Standard final report

Include the sections required by `AGENTS.md`:

- **Documentation:** mandatory docs read; inconsistencies found; docs changed.
- **Investigation:** files/components inspected; architecture findings.
- **Implementation:** what changed and what did not; known limitations.
- **Testing:** exact tests executed, passed, failed, blocked, not run.
- **Build:** debug/release status, APK paths, install/launch verification if applicable.
- **Remaining work:** unfinished features, platform/engine limits, next task.
- **Git/verification:** commit, branch, remote, and GitHub-visible result for pushed files.

Never exaggerate completion. If an item remains planned, blocked, unsupported, or unverified, say so explicitly and explain why.

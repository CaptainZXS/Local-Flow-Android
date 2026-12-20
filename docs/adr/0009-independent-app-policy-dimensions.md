# ADR 0009 — Independent app policy dimensions (network selection and VPN routing)

- **Status:** Accepted
- **Date:** 2026-12-19
- **Decision drivers:** product requirement (independent network/VPN policy), guide §2.4/§3.4/§3.5, AGENTS.md
  "never claim enforcement that the platform did not provide", ADR 0002 (Monitor Mode only)

## Context

The first implementation stored one combined `AppPolicy` per application (`THROUGH_VPN`,
`WI_FI_ONLY`, `DEFAULT`). That conflated two independent questions:

1. **Which network should the application use?** (Wi-Fi, cellular, or Android's default)
2. **Should the application be inside or outside a VPN?**

`WI_FI_ONLY` implicitly meant "Wi-Fi + bypass VPN", so a user could not express "Wi-Fi + through VPN"
or "mobile data + bypass VPN". The combined value was also ambiguous when read back from the
database or a shared bundle.

## Decision

`AppRule` stores two independent values:

| Dimension | Values |
|---|---|
| `networkPolicy` | `SYSTEM_DEFAULT`, `WIFI_ONLY`, `MOBILE_DATA_ONLY` |
| `vpnPolicy` | `DEFAULT`, `THROUGH_VPN`, `BYPASS_VPN` |

They are persisted in separate Room columns, exported as separate bundle fields, and shown in
separate sections of the policy dialog. Selecting a network never changes the VPN selection and
vice versa.

A central pure-Kotlin `AppPolicyEvaluator` (`core/model`) evaluates both dimensions against a
runtime `PolicyEvaluationContext` (transport availability, VPN observation, package state,
ownership of the active VPN) and returns a `PolicyExecutionResult` with a reason:

`ENFORCED`, `PARTIALLY_SUPPORTED`, `CONFIGURED_ONLY`, `BLOCKED`, `UNSUPPORTED`,
`VERIFICATION_REQUIRED`.

`ENFORCED` is unreachable in this build: there is no LocalFlow VPN and no upstream tunnel engine.

## Legacy data mapping (Room v1 → v2, bundle schema v1)

| Legacy value | New network policy | New VPN policy | Rationale |
|---|---|---|---|
| `THROUGH_VPN` | `SYSTEM_DEFAULT` | `THROUGH_VPN` | The old value described VPN inclusion only; it said nothing about a transport. |
| `WI_FI_ONLY` | `WIFI_ONLY` | `BYPASS_VPN` | The legacy product label was literally "WI-FI ONLY (BYPASS VPN)" and its explanation was "keep the app on the local network and bypass a VPN". Bypass was explicit, not inferred from Wi-Fi. |
| `DEFAULT` | `SYSTEM_DEFAULT` | `DEFAULT` | "Leave the app on the system's normal routing." |
| unknown / missing | `SYSTEM_DEFAULT` | `DEFAULT` | Conservative fallback; nothing is lost because the unknown value carried no meaning. |

The migration is a table rebuild (`app_rules_new` → rename → recreate the unique index), because
`ALTER TABLE ... DROP COLUMN` is not reliable across the supported API range. No row is dropped and
all other columns (baseline, timestamps, description, enabled) are copied unchanged.

## Feasibility assessment (Android platform)

- **Per-app network selection is NOT SUPPORTED for an ordinary app.** `ConnectivityManager`,
  `NetworkRequest`, `NetworkCallback`, `NetworkCapabilities`, `Network.getSocketFactory()` and
  `Network.bindSocket()` can select and bind **LocalFlow's own sockets**. They cannot change the
  transport used by another installed application. There is no public, non-root, non-device-owner
  API for that. Even a LocalFlow-owned `VpnService` controls only tunnel membership, not the
  underlying transport of a non-tunneled app.
- **VPN routing is NOT SUPPORTED while another VPN owns the slot.** Android allows one VPN per
  user profile, and `VpnService.Builder.addAllowedApplication` / `addDisallowedApplication` /
  `allowBypass` configure **LocalFlow's own** VPN interface only. A third-party VPN's allowlist,
  denylist, kill switch and provider are not exposed to ordinary apps.
- **LocalFlow VPN Mode remains unavailable** (ADR 0002): there is no reviewed upstream tunnel
  engine in this build, so no `VpnService` is started, no consent is requested, and no empty or
  drop-only TUN is created.
- **VPN lockdown cannot be read.** If always-on lockdown is enabled, Android blocks traffic outside
  the VPN. LocalFlow reports this as an unverifiable risk rather than claiming bypass works.

## Consequences

- Both dimensions are saved for every managed app, and the UI explains the actual execution
  result for the selected combination with a badge and a reason.
- Monitor Mode statuses stay `CONFIGURED`/`DISABLED`; missing packages are `BLOCKED_OR_FAILED`.
  A saved policy is never presented as enforced.
- The per-app details screen separates **configuration** (Room), **enforcement** (evaluator
  verdict), and **verification** (LocalFlow's own bound-socket diagnostics only).
- Bundle export keeps the legacy `policy` field as a best-effort projection for the Windows
  application and adds `networkPolicy`/`vpnPolicy`; Android decoders prefer the explicit fields.
- Future LocalFlow VPN work can consume the same evaluator by setting
  `localFlowVpnAvailable`/`localFlowOwnsActiveVpn` once a real tunnel exists; no UI or data model
  change will be needed to distinguish "saved" from "enforced".

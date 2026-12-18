# ADR 0006 — Diagnostics semantics

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §3.12.1–3.12.3, §3.8, Windows reference §8

## Decision

1. Diagnostics run only real TCP connects using a fresh `java.net.Socket`, optionally bound with
   `Network.bindSocket(socket)` before `connect`, with connect timeout and `soTimeout` (default 2000 ms, configurable in
   Settings within 500–10000 ms). Work runs off the main thread and sockets close in `finally`.
2. Destination is validated as a canonical literal IPv4 address; no DNS resolution, no `InetAddress.getByName(host)`.
   Port is optional (1–65535). No port means no TCP probe and no `CONNECTIVITY_VERIFIED` outcome.
3. An unbound system-default control probe runs **only** when a network-bound TCP attempt fails with a
   permission/security/bind error before or during connect. It is never run for timeout, refused, or unreachable.
4. Error classes: `timeout`, `refused`, `unreachable`, `network_down`, `permission_denied`, `bind_failed`, `reset`,
   `network_unavailable`, `other`. Classification is exception/message-based and documented as heuristic.
5. Failure layers: `probe_bind`, `local_filter`, `network`, `destination`, `route`, `localflow_tunnel`, `none`, with the
   guide's Android labels. A bound non-VPN failure with a successful system-default control is attributed to
   `local_filter` (never claimed as proof of a kill switch) and remains `BLOCKED_OR_FAILED`, not verified.
6. `CONNECTIVITY_VERIFIED` is reported by a diagnostic only when a TCP port was tested and the primary selected socket
   path succeeded. A TCP success proves reachability of that port from this device/network at that time only.
7. No ICMP echo and no gateway control probe; `InetAddress.isReachable()` is never used. Optional UDP send is a
   secondary observation only ("send accepted, delivery not proven") and can never produce a verified outcome.
8. Diagnostic outcomes are independent of IP-rule status. In Monitor Mode, IP rules never become
   `CONNECTIVITY_VERIFIED` from a diagnostic; rule cards remain `CONFIGURED`/`PLANNED`/`DISABLED`.
9. History stores up to 50 reports locally; clear action available in Settings and Diagnostics; never exported.

## Consequences

- A failed bound probe with an active third-party VPN may be caused by VPN lockdown/per-app policy/device restrictions,
  and the UI says so without overclaiming.

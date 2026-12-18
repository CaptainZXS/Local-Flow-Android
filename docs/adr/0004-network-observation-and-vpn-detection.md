# ADR 0004 — Network observation and VPN detection

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §3.2, §3.3, §4.1, §4.2, Q7 defaults

## Decision

1. `AndroidNetworkDataSource` is application-scoped and registers one fixed set of `ConnectivityManager` callbacks:
   `registerDefaultNetworkCallback`, transport callbacks for Wi-Fi, cellular, Ethernet, USB (API 31+), and one
   VPN-capable request built with `removeCapability(NET_CAPABILITY_NOT_VPN)`.
2. Every callback event is merged into an in-memory map keyed by an ephemeral runtime key derived from `Network`
   identity plus interface/transport. Network handles are never persisted and never placed in `EngineView`.
3. Snapshots are mapped from public APIs only: `NetworkCapabilities` and `LinkProperties`. Deprecated `NetworkInfo` and
   `getAllNetworks()` are not used. Missing fields are displayed as "Not reported".
4. Transports observed: VPN, Wi-Fi, cellular, Ethernet, USB, plus optional Bluetooth/satellite/Wi-Fi Aware/Thread/Lowpan
   labels when reported. Any network with `TRANSPORT_VPN` is always classified as a VPN network.
5. Wi-Fi details are limited to permission-free `WifiInfo` fields from `NetworkCapabilities.getTransportInfo()`
   (link speed, frequency, RSSI, Wi-Fi standard, rx/tx link speed). No SSID, BSSID, MAC, location, or nearby permission.
6. VPN detection is transport-level: an observed network with `TRANSPORT_VPN`, or a default network whose capabilities
   report `TRANSPORT_VPN`. VPN owner is `THIRD_PARTY_OR_UNKNOWN` when observed and LocalFlow's own VPN runtime is
   inactive; `NONE` when not observed. No provider identity is inferred from interface names, processes, or packages.
7. "VPN transport not observed" is never presented as proof that no VPN is installed or active for other apps.
8. Diagnostics bind sockets to a live `Network` looked up by runtime key at probe time. `bindProcessToNetwork` is never
   called. If the selected network disappeared, the probe fails early with `network_unavailable`.
9. Android 16 Local Network Protection: no location/nearby permissions are requested now; this will be revisited before
   a Play release if LAN socket access becomes permission-gated.

## Consequences

- Third-party VPNs are reported honestly with their limitations; no provider table or client-process list exists.
- Callback registration is idempotent and cleaned up via `close()` for tests; no per-screen registration.

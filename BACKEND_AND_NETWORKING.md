# LocalFlow Windows — Backend and Networking Reference

> **Scope:** This document describes the actual LocalFlow 1.0.0 Windows implementation in `D:\Project\LocalFlow` as inspected from source on 2026-12-18. It is a technical handover reference for engineers building LocalFlow for Android. It does not describe planned features as if they exist.

| Item | Value |
|---|---|
| Product | **LocalFlow** — “VPN-Independent Local Network Manager” / “Direct LAN routing” |
| Version | `1.0.0` (`config.AppVersion`, PE `FileVersion 1.0.0.0`) |
| Platform | Windows 10/11 x64 (source and README report testing on Windows 10 Pro 22H2, build 19045) |
| Language / UI | Go `1.27.5`, Fyne `v2.8.5`; CGO required with MinGW-w64 GCC |
| Windows bindings | `golang.org/x/sys v0.51.0` plus direct `iphlpapi.dll`, `shell32.dll`, `user32.dll`, `gdi32.dll`, `ole32.dll` calls |
| Runtime helpers | Windows PowerShell 5.1+ with built-in `NetSecurity` module; elevated token inherited by helper |
| Entry point | `main.go`; GUI build `dist\LocalFlow.exe`, console build `dist\localflow-cli.exe` |
| Data directory | `%LOCALAPPDATA%\LocalFlow\` |

## Status vocabulary

| Label | Meaning in this document |
|---|---|
| **IMPLEMENTED** | Source exists, is wired into the running application, and is reachable from the UI and/or CLI. Live-elevation caveats are recorded separately in [Verification status](#16-verification-status-and-test-gaps). |
| **PARTIALLY IMPLEMENTED** | A real code path exists but covers only part of the behavior implied by the feature name, or only some policies/protocols are enforced. |
| **PLANNED** | Recognized in the data model/UI/configuration but deliberately not enforced. |
| **NOT SUPPORTED** | No implementation exists, or the platform mechanism cannot provide the behavior. |

## 1. Product summary and implementation status

LocalFlow keeps selected IPv4 destinations on the local physical network while a VPN is connected. It does this by installing `/32` IPv4 host routes pinned to the physical adapter and its next hop, verifying the routes Windows actually selects, and running real TCP/ICMP reachability probes. Windows longest-prefix matching makes a correct `/32` route win over a VPN default route. LocalFlow does **not** create or configure a VPN, change VPN client settings, install a driver/service, or bypass a VPN kill switch/WFP filter.

A second subsystem, **App Selection**, implements per-application policies by creating temporary Windows Firewall block rules scoped to an exact executable path and interface alias. This is a fail-closed *blocking* mechanism, not socket binding or redirection.

| Feature | Status | Evidence and scope |
|---|---|---|
| Single Elevated Administrator Mode | **IMPLEMENTED** | `main.go:main`; `network.IsAdmin`, `network.Elevate`. Every invocation, including `--version`, requests UAC before flags are handled. |
| IPv4 host-route IP exclusions (`BYPASS_VPN`) | **IMPLEMENTED** | `engine.reconcileLocked` → `routes.Manager.Ensure` → `network.InstallHostRoute` / `ReplaceHostRoute` / `RemoveRoute`. Runtime routes only, not persistent. |
| Route ownership, external-route detection, conflict avoidance, orphan cleanup | **IMPLEMENTED** | `routes.Manager`; `state.json`; ownership keyed by destination IP with interface index + next hop; direct pre-existing routes are never modified. |
| Route verification and real reachability tests | **IMPLEMENTED** | `diagnostics.Run`, `HostRouteState`, `TestTCP`, `Ping` / `PingFrom`. Probe results determine rule status. |
| `THROUGH_VPN` IP rules | **PLANNED** | Stored and shown as `PLANNED`; `reconcileLocked` makes no route change for them. `diagnostics.PolicySupported` returns true only for `BYPASS_VPN`. |
| Physical/Wi-Fi adapter discovery | **IMPLEMENTED, heuristic** | `network.Discover` uses `GetAdaptersAddresses`. Wi-Fi is recognized only by `IF_TYPE_IEEE80211` (71). Adapter classification is keyword/type/MAC based. |
| VPN detection | **IMPLEMENTED, heuristic** | `vpn.Detect`: interface keywords/type/default routes plus a running-process snapshot. Provider identity comes from adapter description/name keywords only. |
| Per-app `THROUGH_VPN` | **IMPLEMENTED (fail-closed blocking)** | `appfilter.ComputeDesired` creates outbound block filters on every non-VPN, non-loopback interface alias for the exact executable path. |
| Per-app `WI-FI_ONLY (BYPASS VPN)` | **PARTIALLY IMPLEMENTED** | Blocks the executable on detected VPN interface aliases. When a VPN owns the IPv4 default route, genuine bypass is **NOT SUPPORTED** by Windows Firewall alone; LocalFlow reports `BLOCKED_OR_FAILED` with fail-closed filters. |
| Per-app `DEFAULT` | **IMPLEMENTED** | No LocalFlow firewall filter; normal Windows/VPN routing. |
| App discovery, running-process counts, icon extraction, executable baseline review | **IMPLEMENTED** | `apps.Scan`, `apps.RunningProcessCounts`, `apps.IconPNG`, `engine.DiscoverApps`, `inspectAppFile`. Icons are cached in memory only. |
| DNS policy | **NOT SUPPORTED** | No DNS interception or DNS rules exist. App firewall scope naturally includes the app's own UDP/TCP 53 traffic, but there is no DNS-specific policy. |
| IPv6 IP exclusions/routing | **NOT SUPPORTED** | Route enumeration, host routes, probes, and IP rules are IPv4-only. Per-app firewall creation is claimed to cover IPv4 and IPv6 TCP/UDP because `New-NetFirewallRule` is not restricted to IPv4. |
| UDP support | **INDIRECT** | Routing and firewall rules are IP/interface based, so routed UDP follows the route and app block rules apply to interfaces. LocalFlow's active probes are TCP and ICMP only. |
| Kill-switch/WFP bypass | **NOT SUPPORTED** | Detected and reported as `BLOCKED_OR_FAILED` with layer `local_filter`; never bypassed. |
| Multicast/broadcast/LocalSend-style discovery | **NOT IMPLEMENTED** | Product documentation explicitly makes no claim that `/32` host routes fix multicast/broadcast discovery. |
| Windows service host | **NOT IMPLEMENTED** | No service; one UAC prompt per interactive launch. Start with Windows is an HKCU `Run` entry that triggers UAC at sign-in. |
| Single-instance enforcement | **NOT IMPLEMENTED** | Launching multiple copies is not blocked. |
| In-app elevation / standard-user mode | **NOT SUPPORTED (intentionally removed)** | Only Elevated Administrator Mode exists. A defense-in-depth check in the engine refuses firewall changes if elevation disappears at runtime. |

## 2. Architecture and technology stack

### 2.1 Layers

```text
┌─────────────────────────────────────────────────────────────────────┐
│ main.go                                                             │
│  UAC self-elevation → flag parsing → CLI commands or Fyne UI        │
└───────────────────────────────┬─────────────────────────────────────┘
                                │
              ┌─────────────────┴──────────────────┐
              │                                    │
      ┌───────▼────────┐                  ┌────────▼─────────┐
      │ internal/ui    │                  │ CLI handlers      │
      │ Fyne dark UI   │                  │ (main.go)         │
      │ 7 pages, tray  │                  └────────┬─────────┘
      └───────┬────────┘                           │
              └─────────────────┬──────────────────┘
                                │ only through engine
                     ┌──────────▼─────────────────────────────────────┐
                     │ internal/engine                                │
                     │ Reconcile, CRUD, statuses, activity, settings, │
                     │ export/import, app-policy sync, autostart      │
                     └──┬────────┬────────┬─────────┬────────┬────────┘
                        │        │        │         │        │
             ┌──────────▼─┐ ┌────▼────┐ ┌─▼──────┐ ┌▼──────┐ ┌▼──────────┐
             │ config     │ │network  │ │routes  │ │diag-  │ │appfilter  │
             │ Store      │ │Discover,│ │Manager │ │nostics│ │PowerShell │
             │ JSON files │ │Win32    │ │own/sec │ │probes │ │ActiveStore│
             └────────────┘ └────┬────┘ └───┬────┘ └───┬───┘ └─────┬─────┘
                                │          │          │           │
                         ┌──────▼──────────▼──────────▼───┐   ┌───▼─────────────┐
                         │ Windows IP Helper / Winsock /  │   │ powershell.exe  │
                         │ NetSecurity ActiveStore        │   │ NetSecurity     │
                         └────────────────────────────────┘   └─────────────────┘
             supporting packages: vpn (provider registry + processes),
             apps (discovery/icons/process counts), monitor (notifications),
             logging (rotating file + ring)
```

The UI never calls Win32 or route APIs directly; it calls `engine.Engine` from background goroutines and refreshes from an immutable `engine.View` snapshot every 1.2 seconds (`internal/ui/app.go:tickLoop`). CLI handlers also call the same engine methods.

### 2.2 Package responsibilities

| Package | Path | Responsibility |
|---|---|---|
| `main` | `main.go` | Single-mode UAC elevation; flag/CLI handling; JSON/text output; constructing engine; stopping engine with or without filter cleanup. |
| `config` | `internal/config/config.go` | Data directory; settings, IP-rule, app-rule and owned-route persistence; validation/sanitization; export/import bundle; atomic JSON writes. |
| `logging` | `internal/logging/logging.go` | Rotating file logger (`2 MiB`, one backup) and in-memory ring of 300 entries. |
| `network` | `internal/network/winapi.go`, `adapters.go`, `routeops.go`, `notify.go` | Win32 IP Helper bindings; adapter/route snapshot and classification; route install/replace/remove; best-route/best-interface lookup; change notifications; elevation helpers. |
| `routes` | `internal/routes/manager.go` | Ownership-safe `/32` route ensure/update/remove and orphan cleanup; records owned routes in `state.json`. |
| `vpn` | `internal/vpn/detect.go` | Extensible provider keyword registry; detects VPN-like interfaces and recognized running client processes. |
| `diagnostics` | `internal/diagnostics/diagnostics.go` | Expected-path calculation, route verification, TCP connect and ICMP echo probes, failure classification/layer attribution. |
| `apps` | `internal/apps/apps.go`, `shortcut.go`, `icon.go` | Installed-app discovery from registry/Start Menu/App Paths; executable path safety; running process image paths; 32×32 icon extraction. |
| `appfilter` | `internal/appfilter/appfilter.go`, `ps.go` | Computes deterministic firewall block-rule set; applies it in Windows Firewall `ActiveStore` through hidden PowerShell; verifies read-back. |
| `monitor` | `internal/monitor/monitor.go` | Subscribes to Windows interface/route notifications, debounces bursts for 500 ms, and runs periodic fallback checks. |
| `engine` | `internal/engine/engine.go`, `app_rules.go`, `autostart.go` | Orchestration; immutable view; reconciliation; summary/status classification; app-policy synchronization; app CRUD; settings; bundle import/export; HKCU Run autostart. |
| `ui` | `internal/ui/*.go` | Fyne desktop shell, navigation, dark theme, seven pages, dialogs, tray and in-app toasts. |

### 2.3 Build and runtime dependencies

- `build.ps1` locates Go and MinGW `gcc`/`windres`, sets `CGO_ENABLED=1` and `CC=gcc`, compiles `resources\localflow.rc` to `rsrc_windows_amd64.syso`, runs unit tests for non-UI packages, then builds:
  - `dist\LocalFlow.exe` with `-trimpath -ldflags '-s -w -H=windowsgui -X main.buildGUI=true'`.
  - `dist\localflow-cli.exe` with `-trimpath -ldflags '-s -w -X main.buildGUI=false'`.
- `build.bat` is a thin wrapper around `build.ps1`. `Local Flow Dev.bat` self-elevates, builds `dist\LocalFlow-dev.exe` (GUI, debug symbols), and starts it.
- `resources\localflow.rc` embeds `assets\icon.ico` and version metadata (`CompanyName`, `ProductName` = LocalFlow; description “LocalFlow - VPN-independent local network routes”).
- `tools\genicon\main.go` generates the app icon with stdlib only: a rounded square with a diagonal indigo-blue `#4F8CFF` to cyan `#22D3EE` gradient, a dark `#090D16` S-shaped bezier path and two circular nodes. It writes `internal\ui\assets\icon.png` (256×256) and `assets\icon.ico` (16/24/32/48/64/128/256 PNG frames).
- The Fyne UI requires OpenGL/GLFW through CGO; a plain `go test ./...` without CGO cannot compile the root or `internal/ui` packages, while the backend packages are ordinary Go plus Windows syscall bindings. No cross-compilation target other than Windows is meaningful for the backend: it directly loads Windows DLLs.
- Runtime helper: Windows PowerShell (`%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe`, falling back to `powershell.exe` on `PATH`) with `NetSecurity`. The helper is launched hidden with `-NoLogo -NoProfile -NonInteractive -EncodedCommand`, a UTF-16LE/base64-encoded script; the JSON payload is base64 and sent on stdin.

## 3. Process entry, elevation, CLI, and lifetime

### 3.1 Single Elevated Administrator Mode

`main.go:main` runs before flag parsing:

1. `network.IsAdmin()` calls `shell32!IsUserAnAdmin`.
2. If false, it resolves `os.Executable()` and calls `network.Elevate(exe, quoteWindowsArgs(os.Args[1:]))`.
3. `Elevate` calls `ShellExecuteW(0, "runas", exe, args, 0, SW_SHOWNORMAL)`. The custom `quoteWindowsArg` / `quoteWindowsArgs` implement `CommandLineToArgvW` quoting for spaces, tabs, quotes, and trailing backslashes, so the elevated child sees identical flags.
4. On `ShellExecuteW` return value `<= 32` (cancel/failure), the unelevated stub prints/exhibits “LocalFlow runs only in Elevated Administrator Mode…”, using `MessageBoxW` for the GUI build (`buildGUI == "true"`) and stderr for the console build, then exits with **1223 (`ERROR_CANCELLED`)**. It never continues unelevated.
5. On success, the elevated child starts and the stub returns. The child passes `IsAdmin()` and enters `run()`.

The executable manifest remains `asInvoker`; elevation is explicit, not auto-elevate. Every launch mode (GUI, CLI, tray/minimized, `--version`, `--diagnose`) goes through this same check. There is no in-app elevation button and no standard-user UI. If elevation is lost at runtime, `reconcileAppFiltersLocked` fails closed: filtered apps are not claimed as applied and no PowerShell call is made.

### 3.2 `run()` and CLI dispatch

`run()` parses Go `flag` flags and handles `--version` before opening the data directory. Otherwise it opens the data directory, creates an `Engine` (`engine.New`), then dispatches:

| Flag(s) | Behavior | Process exit |
|---|---|---|
| *(none)* | `ui.Run(eng, minimized)`; Fyne desktop app with tray | UI exit; errors call `eng.Stop()` then exit 1 |
| `--minimized` | Same as GUI, start hidden in tray if tray is available | UI exit |
| `--version` | Print `LocalFlow 1.0.0` (still requires UAC first) | 0 |
| `--diagnose IP [--port N] [--json]` | Complete diagnostic suite for one IPv4 destination/port; text or JSON | 0 after a completed report (even `BLOCKED_OR_FAILED`); 2 on input/engine error |
| `--reapply [--json]` | `eng.ForceReapply()`, print rule/app results from `eng.View()` | 0 |
| `--apps-scan [--json]` | Discover installed apps and annotate running/managed state | 0; 2 on error |
| `--app-add EXE [--app-policy P] [--app-name N] [--app-description D]` | Add managed app (default policy `DEFAULT`), reconcile | 0; 2 on validation/error |
| `--app-set TARGET [--app-policy P] [--app-name N] [--app-description D]` | Update name/policy/description; target resolved by full ID, path, or unique ID prefix | 0; 2 |
| `--app-remove`, `--app-enable`, `--app-disable`, `--app-approve TARGET` | Mutate an app rule; approve current executable baseline | 0; 2 |
| `--app-list [--json]` | Reconcile then print managed policies/status | 0 |

CLI one-shot commands call `eng.StopPreserveFilters()`: monitoring is stopped and the log closed, but applied runtime firewall filters are intentionally left in place. Only the desktop UI's normal quit calls `eng.Stop()` which removes LocalFlow's firewall filter group (best effort). `--app-*`, `--diagnose`, and `--reapply` all create an engine before dispatch; they do not call `eng.Start()`, so no monitor or startup goroutine is started, but reconciliation inside the called method still performs the full network/app-filter pass.

JSON outputs use `cliReport` (`--diagnose`), an object with `admin`, `rules`, `appRules`, `appSummary`, `activity` (`--reapply`), or `cliAppOutput` (`ok`, `message`, `rule`, `appSummary`, `appRules`, `apps`, `warnings`, `error`).

### 3.3 Engine start/stop

- `engine.New(dir)` opens the store, loads log settings, creates the logger, route manager and PowerShell backend, initializes empty view snapshots and test seams (`adminFn = network.IsAdmin`, `bestIface = network.BestInterface`), and logs startup with admin state and data directory.
- `Start()` is guarded by `sync.Once`: sets `started`, calls `restartMonitor()`, then after a 200 ms delay runs `Reconcile(nil, "startup")` on a goroutine.
- `restartMonitor()` stops any existing monitor and calls `monitor.Start(poll, log, func(reason){ e.Reconcile(nil, reason) })`.
- `Stop()` is guarded by `sync.Once`: stops monitor, then if cleanup is requested removes runtime app filters under `opMu`, logs “LocalFlow stopping”, closes the logger.
- `StopPreserveFilters()` performs the same stop without firewall cleanup. `cleanupAppFiltersLocked` returns immediately if no filters were applied; it warns and leaves filters if admin is unavailable; otherwise calls backend `Apply(ctx, nil)` with a 15 s timeout.

### 3.4 Tray and UI lifecycle

- Fyne app ID: `com.localflow.desktop`; window title: “LocalFlow — VPN-Independent Local Network Manager”; initial size 1320×880.
- Tray menu: **Open LocalFlow**, **Check network now** (async `Reconcile(nil, "tray request")`), separator, **Quit LocalFlow**. Tray icon uses embedded `internal/ui/assets/icon.png`.
- Closing the window hides to tray when `MonitorInBackground` is true and a tray is available; otherwise it quits. If `startMinimized` (flag or setting) is true and tray is ready, the window is not shown initially.
- The UI refreshes the current page and sidebar from `eng.View()` every 1.2 s. New rule/app failures compared with the previous view cause a 5.2 s warning toast when `NotifyOnFailure` is enabled. There are no OS toast notifications; “notifications” are in-app overlays.
- The UI is dark-only. A single fixed desktop layout is used; it is not designed as an adaptive small-window interface.

## 4. Network discovery, Wi-Fi and physical adapters

### 4.1 Win32 data acquisition

`internal/network/winapi.go` mirrors native structures for x64 and calls IP Helper functions through `windows.NewLazySystemDLL("iphlpapi.dll")`:

- `GetAdaptersAddresses(AF_UNSPEC, flags=SKIP_ANYCAST|SKIP_MULTICAST|SKIP_DNS_SERVER|INCLUDE_PREFIX|INCLUDE_GATEWAY, ...)` enumerates adapters. It starts with a 16 KiB buffer, retries up to six times when the API returns `ERROR_BUFFER_OVERFLOW` (111), and passes the API-updated size back on retry.
- `GetIpForwardTable2(AF_INET, ...)` enumerates the **IPv4** route table; `FreeMibTable` frees it.
- The Go structs mirror the leading fields of `IP_ADAPTER_ADDRESSES_LH`, `MIB_IPFORWARD_ROW2` (104 bytes on x64), `SOCKADDR_INET` (28 bytes), `IP_ADAPTER_UNICAST_ADDRESS_LH`, and `IP_ADAPTER_GATEWAY_ADDRESS_LH`. A MinGW header ABI check is recorded in the README.

### 4.2 `Adapter` model and discovery

`enumerateAdapters()` fills `network.Adapter`:

| Field | Source / meaning |
|---|---|
| `Index` | IPv4 `IfIndex` from `GetAdaptersAddresses`. |
| `LUID` | Adapter `Luid`, stored alongside the index and used when creating routes. |
| `Name` | Friendly name (e.g. `Wi-Fi`); falls back to description if empty. |
| `Description` | Adapter description (driver/product string). |
| `MAC` | Physical address hex string if `PhysicalAddressLength > 0`, capped at 8 bytes. |
| `IfType` | NDIS interface type; ordinary values used by helpers: 6 Ethernet, 23 PPP, 24 Loopback, 71 IEEE 802.11 (Wi-Fi), 131 Tunnel, 243/244 WWAN. |
| `OperStatus`, `Up` | `OperStatus` and `Up = (OperStatus == 1)`. |
| `IPv4` | Slice of `*net.IPNet` built from unicast addresses. IPv6 addresses are skipped. Prefix length outside 1–32 is clamped to a host mask (`/32`). |
| `Gateways` | IPv4 gateway addresses from the adapter's gateway list. |
| `Ipv4Metric`, `Mtu` | Adapter IPv4 metric and MTU. |
| `Virtual`, `VirtualReason`, `VpnHint` | Results of `classifyAdapter`. |
| `DefaultRoute` | Pointer to the lowest-metric `0.0.0.0/0` route in the snapshot for this adapter (set later by `Discover`, not by `GetAdaptersAddresses`). |

`Adapter` helpers: `PrimaryIPv4()` returns the first non-link-local IPv4 address, falling back to the first IPv4; `Contains(ip)` checks the adapter's IPv4 subnets; `TotalMetric()` is `DefaultRoute.Metric + Ipv4Metric` when a default route exists, otherwise `Ipv4Metric`; `IPv4Strings()`, `GatewayString()`, `IfTypeName()`, `Describe()`.

### 4.3 Adapter classification (`classifyAdapter`)

Classification is purely heuristic; there is no WLAN/NDIS driver query beyond `GetAdaptersAddresses`.

1. `IfType == Loopback` → `Virtual = true`, `VirtualReason = "Loopback interface"`, return.
2. `IfType == Tunnel` → `Virtual = true`, `VirtualReason = "Tunnel interface"` (continues to keyword checks).
3. Lowercase `Description + " " + Name` is searched against `vpnKeywords`, in this order:
   `wireguard`, `wintun`, `openvpn`, `proton`, `windscribe`, `nordlynx`, `nordvpn`, `tailscale`, `zerotier`, `anyconnect`, `fortinet`, `globalprotect`, `pulse secure`, `juniper`, `softether`, `sangfor`, `vpn`, `tap-windows`, `tap adapter`, `tun adapter`, `wireguard tunnel`.
   A match sets `Virtual = true`, sets `VpnHint = keyword`, and sets `VirtualReason = "VPN adapter (<keyword>)"` only if no earlier reason (so tunnel adapters keep “Tunnel interface” while still getting `VpnHint`). Returns.
4. If already virtual, return.
5. Search `virtualKeywords`: `virtual`, `hyper-v`, `vmware`, `virtualbox`, `docker`, `bluetooth`, `teredo`, `isatap`, `wi-fi direct`, `npcap`, `loopback`, `miniport`, `pseudo`, `kernel debug`, `wan miniport`, followed by all `vpnKeywords`. A match sets `VirtualReason = "Virtual adapter (<keyword>)"`.
6. If no MAC address and `IfType` is neither Ethernet (6) nor IEEE 802.11 (71), mark virtual with reason “No physical address”.

Consequences: a VPN adapter with an unusual name/type may be treated as physical if it has a MAC and no keyword; a virtual switch/filter driver with a MAC may be treated as physical; Wi-Fi is recognized only by interface type `71` and is never further queried for SSID, BSSID, signal, or radio state.

### 4.4 Wi-Fi and physical adapter selection

`network.Discover()` builds `Snapshot` from adapters and routes:

- Enumerates adapters, then IPv4 forward rows. On either error it returns a snapshot with `snap.Error` set and the error (it does not continue with partial adapters if route enumeration failed).
- Converts every forward row with `rowToRoute`: destination prefix (prefix length clamped to 0–32, address masked), next hop, interface index/LUID, metric, protocol, and `OnLink = NextHop == 0.0.0.0`.
- Sorts routes by destination string then metric.
- Collects `DefaultRoutes` (`0.0.0.0/0` routes). For each adapter, remembers its lowest-metric default route. If an adapter has a default route with a nonzero next hop but no gateway from `GetAdaptersAddresses`, the default route's next hop is appended to `Gateways` as a fallback.
- Builds `VPNAdapters` if `VpnHint != ""` **or** `IfType == Tunnel` **or** (`Virtual && DefaultRoute != nil`). This intentionally broad rule means any virtual adapter that owns a default route is inspected as VPN-like.
- Builds `Physical`: adapters with `!Virtual && Up && PrimaryIPv4() != nil`.
- Sorts `Physical` by: owns a default route first; then lower `TotalMetric()`; then lower `Index`. `Primary` is the first entry, or nil.
- `IfTypeName()` maps 6→“Ethernet”, 71→“Wi-Fi”, 131→“Tunnel”, 24→“Loopback”, 23→“PPP”, 243/244→“Mobile”, otherwise `Type N`.

**Wi-Fi detection therefore means:** a physical, up adapter with an IPv4 address whose `IfType` is 71, not matching VPN/virtual keywords, and normally having a MAC. There is no dedicated Wi-Fi API, no SSID, no BSSID, no radio/connection state, no 802.11 band/channel/signal, and no WLAN service dependency. Ethernet uses type 6; other physical-looking types can appear in the physical list.

### 4.5 Per-destination adapter selection and next hop

- `Snapshot.SelectAdapterFor(dest)`: iterate `Physical` (in primary order); choose the first adapter whose IPv4 subnet contains `dest`; otherwise return `Primary` if one exists; otherwise false.
- `Snapshot.NextHopFor(adapter, dest)`:
  1. If `adapter.Contains(dest)` → on-link `0.0.0.0`, true.
  2. Else if `adapter.DefaultRoute != nil` and its next hop is nonzero → that next hop, true.
  3. Else if adapter has any gateway → first gateway, true.
  4. Else false.
- This means a destination in a secondary physical adapter's subnet is steered to that adapter; remote destinations use the selected adapter's default gateway; a remote destination without a gateway is a blocked condition.
- `HostRoutes(dest)` returns every `/32` in the snapshot whose destination equals `dest`.
- `RouteInterfaceName(index)` returns the adapter name or `interface <index>`.

## 5. VPN detection

`internal/vpn/detect.go` is heuristic and registry-driven. It does not query VPN client APIs, drivers, named pipes, or tunnel state.

### 5.1 Provider registry

`vpn.Providers` is an ordered slice of `{Name, AdapterKws, ProcessKws}`:

| Provider | Adapter keywords | Process keywords (matched as `<kw>.exe`) |
|---|---|---|
| WireGuard | `wireguard`, `wintun` | `wireguard` |
| OpenVPN | `openvpn`, `tap-windows`, `tap adapter` | `openvpn` |
| Proton VPN | `proton` | `protonvpn`, `proton` |
| Windscribe | `windscribe` | `windscribe` |
| NordVPN | `nordlynx`, `nordvpn` | `nordvpn` |
| Tailscale | `tailscale` | `tailscale` |
| ZeroTier | `zerotier` | `zerotier` |
| Cisco AnyConnect | `anyconnect` | `vpnui`, `vpnagent` |
| Fortinet | `fortinet`, `fortissl` | `forticlient` |
| GlobalProtect | `globalprotect`, `paloalto` | `pangpa`, `pangps` |
| SoftEther | `softether` | `vpnclient` |

Process keywords are stored without `.exe`; `KnownProcesses()` returns `kw + ".exe"` for display.

### 5.2 `vpn.Detect(snap)`

1. Takes a Toolhelp32 process snapshot (`CreateToolhelp32Snapshot(TH32CS_SNAPPROCESS)`), walks `Process32First/Next`, lowercases each `ExeFile`, strips `.exe`, and keeps names present in the process-keyword set. Failure to read processes is non-fatal (`Detection.Processes` stays empty). Running a VPN client process is reported, but **does not** mark a tunnel connected.
2. Iterates `snap.VPNAdapters` (deduplicated by interface index). For each:
   - `combined = lower(Description + " " + Name + " " + VpnHint)`.
   - Provider = first registry entry with any adapter keyword contained in `combined`; else `"Generic tunnel adapter"` if `combined` contains `tunnel`; else `"Unknown virtual adapter"`.
   - `connected = a.Up && (len(a.IPv4) > 0 || a.DefaultRoute != nil)`.
   - `State`: `"Connected"` if connected; `"Up (no IPv4)"` if up but not connected; otherwise `"Disconnected"`.
   - `IsTunnel = (IfType == 131)`.
   - `HasDefaultRoute = (a.DefaultRoute != nil)`; `DefaultGateway` = default route's nonzero next hop, else first adapter gateway.
   - `Reason = a.VirtualReason`.
3. `Detection.Active` is true if any detected VPN-like interface is connected. `ScannedAt` is local time.

Known gaps: provider identification uses adapter text; the process list does not influence provider naming. Virtual adapters with a default route (including non-VPN virtualization adapters) become detected VPN interfaces and may be labeled “Generic tunnel adapter” or “Unknown virtual adapter.” A custom/renamed VPN adapter can be misclassified. A running client can exist while disconnected, and a connected tunnel is reported only through the detected interface heuristic.

### 5.3 Engine's notion of active VPN and default-route ownership

`Engine.detectActiveVPN(snap, det)` (in `internal/engine/app_rules.go`) is separate from `vpn.Detect` and is used for app-policy decisions:

- Collects every `det.Interfaces[i].InterfaceIndex` into `vpnIdx` (connected or not).
- For each `Connected` interface: sets `active = true`, appends its `Name`, and takes the first connected interface's `Provider` as the single `provider`.
- `label` is `strings.Join(names, ", ")`, with `" · " + provider` appended when a provider is known.
- If active and `bestIface != nil`, calls `bestIface(1.1.1.1)` (`network.BestInterface` → `GetBestInterfaceEx`) and sets `ownsDefault = true` iff the returned interface index is in `vpnIdx` (any detected VPN index, not only connected ones). On error, `ownsDefault` stays false.

Thus “VPN owns default” is operationalized as “Windows' best interface for 1.1.1.1 is one of the detected VPN-like interfaces,” not a direct inspection of a `0.0.0.0/0` route. This is normally equivalent for full-tunnel VPNs but is a useful nuance for split-tunnel or custom configurations.

### 5.4 VPN Detection page

`internal/ui/vpn.go` shows: a purple caveat banner (LocalFlow never claims universal VPN compatibility; kill switches/WFP filters cause `BLOCKED_OR_FAILED`); counts of VPN-like interfaces, connected interfaces, and recognized processes; an active-connection warning banner or idle/absent state; a card per detected interface (name, provider, state, description, interface index, IPv4, default-route presence/gateway, tunnel flag, classification reason); running client-process badges or a “none running” card with recognized names; and static provider coverage chips from `vpn.Providers`.
## 6. IP exclusions, host routes, and routing tables

### 6.1 Rule model and validation

An IP exclusion is a `config.Rule` stored in `rules.json`:

```json
{
  "id": "6f1c2a9e4b7d4c1e",
  "name": "MediaServer",
  "ip": "192.168.0.104",
  "port": 8096,
  "policy": "BYPASS_VPN",
  "description": "Living-room media server",
  "enabled": true,
  "createdAt": "2026-12-18T10:00:00Z",
  "updatedAt": "2026-12-18T10:00:00Z"
}
```

- `port` is optional (`omitempty`; 0 means absent). It is used **only** as the TCP reachability-test port. Windows routing is destination-IP based; the port never scopes a route.
- `policy` is one of `BYPASS_VPN` or `THROUGH_VPN`. Only `BYPASS_VPN` is enforced.
- `config.NormalizeIP(s)` trims whitespace, rejects `/` (subnets), parses with `net.ParseIP`, requires IPv4 (`To4() != nil`), rejects `0.0.0.0` (`IsUnspecified`), any loopback address, multicast addresses, and `255.255.255.255`. It returns the canonical dotted-quad (`v4.String()`). It does not reject subnet broadcast addresses such as `192.168.0.255`, link-local addresses, or all other unicast IPv4 addresses.
- `AddRule`: defaults empty policy to `BYPASS_VPN`; rejects any other unknown policy; accepts port 0–65535 (the error text says 1–65535 even though 0 is accepted); trims name and falls back to the IP; rejects duplicate IPs; generates a 16-hex-character ID from 8 crypto-random bytes; sets UTC timestamps. Persistence failure rolls back the in-memory append.
- `UpdateRule`: resolves/normalizes IP; defaults name; validates port; forces any policy other than `THROUGH_VPN` to `BYPASS_VPN` (an invalid policy is silently normalized on update, unlike Add); rejects duplicate IP among other rules; preserves `CreatedAt`, updates `UpdatedAt`; rolls back on write failure.
- `SetRuleEnabled`/`DeleteRule`: mutate and persist with rollback on failure; missing ID returns `rule not found`.
- `THROUGH_VPN` IP rules can be added, edited, enabled/disabled, and deleted, but reconciliation always emits `PLANNED` and changes no route.

### 6.2 Route table representation and native primitives

`network.Discover` reads the entire IPv4 table via `GetIpForwardTable2(AF_INET)`. Each `network.Route` contains destination prefix and string, next hop and string, interface index, interface LUID, metric, protocol, and `OnLink` (next hop unspecified). `IsDefault()` tests `0.0.0.0/0`; `IsHost()` tests `/32`.

`internal/network/routeops.go` and `winapi.go` expose:

| Function | Native call | Behavior |
|---|---|---|
| `HostRoutes(dest)` | `GetIpForwardTable2` | Fresh route-table read; returns every `/32` whose destination IP equals `dest`. |
| `BestRoute(dest)` | `GetBestRoute2(0,0,NULL,dest,0,&best,&source)` | Returns Windows' selected route and source address. |
| `BestInterface(dest)` | `GetBestInterfaceEx(dest,&idx)` | Independent outgoing-interface choice used for diagnostics and VPN default-ownership checks. |
| `InstallHostRoute(dest, ifIndex, luid, nextHop, metric)` | `InitializeIpForwardEntry` then `CreateIpForwardEntry2` | Builds a row with destination `/32`, `InterfaceLUID`, `InterfaceIndex`, next hop, metric, and protocol `MIB_IPPROTO_NETMGMT` (3). `ERROR_OBJECT_ALREADY_EXISTS` (5010) is returned as an error and is never recorded as owned. |
| `ReplaceHostRoute(existing, ifIndex, luid, nextHop, metric)` | `SetIpForwardEntry2`; fallback `DeleteIpForwardEntry2` + `InstallHostRoute` | Re-reads the table, finds the host route by destination IP and existing interface index, copies the row, updates interface/LUID/next hop/metric/protocol, calls Set. If Set fails (some drivers reject changing the interface of a live route), deletes the row and installs a fresh one. Caller must own the route. |
| `RemoveRoute(route)` | `DeleteIpForwardEntry2` | Re-reads the table and deletes only the host route matching destination IP, interface index, and next hop exactly. `ERROR_NOT_FOUND` (1168) is treated as success. |

Routes have no persistence flag and are not written to the Windows persistent route store. They are runtime entries created with metric **1**, protocol **NETMGMT**, and remain until removed, the adapter/stack removes them, or the system reboots. `InitializeIpForwardEntry` supplies the remaining default row fields; LocalFlow supplies no explicit lifetime. LocalFlow relies on the Windows routing table's prefix length and metric behavior: a matching `/32` on the physical adapter is preferred over a less-specific VPN default route.

### 6.3 Ownership-safe route manager (`internal/routes/manager.go`)

`routes.Manager` is created with the store and logger. On creation it loads `store.State().OwnedRoutes` into `owned map[string]config.OwnedRoute` keyed by destination IP. Each `OwnedRoute` records `ruleId`, `ip`, `interfaceIndex`, `interfaceLuid`, `nextHop`, `metric`, `createdAt`. `saveLocked` rewrites `state.json` from the map; persistence errors are logged but do not abort route operations.

#### `Ensure(ruleID, dest, adapter, nextHop) (Outcome, error)`

Under a mutex:

1. Validates IPv4 destination, nonzero adapter index, and IPv4 next hop.
2. Reads current `/32` routes for the destination with `network.HostRoutes`.
3. Loads ownership record `rec` for that IP.
4. Classifies each current `/32` route:
   - **ours** — matches the stored record's `InterfaceIndex` and `NextHop`. These are the only routes LocalFlow may update or delete.
   - **direct** — pre-existing route on the expected adapter that already sends traffic out of that adapter. It is direct if `r.InterfaceIndex == adapter.Index` and either `r.NextHop == nh`, or the expected next hop is on-link (`0.0.0.0`) and the actual next hop is either `0.0.0.0` or an address inside the adapter's subnet (the gateway is resolved by ARP on that same adapter).
   - **other** — any `/32` for the destination matching neither category. The first such route is retained only for reporting the conflict.
5. **If `ours` exists:**
   - If its interface and next hop already equal the expected values, refresh stale bookkeeping (`InterfaceLUID`, `RuleID`, `Metric`) and save if changed; return `Outcome{Owned:true, Message:"already installed"}`.
   - Otherwise call `network.ReplaceHostRoute`, update the ownership record (interface index/LUID, next hop, metric 1, rule ID), save, and return `Outcome{Owned:true, Updated:true}`.
6. **If the record exists but no current route matches it:** delete the stale ownership record and save. This guarantees LocalFlow will not later delete a route it no longer recognizes.
7. If a **direct** route exists: return `Outcome{External:true}` with “pre-existing … LocalFlow did not create it and will not delete it.” No ownership is recorded.
8. If an **other** route exists: return an error `conflict: existing /32 route for <ip> points at interface <n>, which LocalFlow does not own; left untouched`. No route is changed.
9. Otherwise install a new `/32` via `network.InstallHostRoute`, record it in `owned` and `state.json`, and return `Outcome{Created:true, Owned:true}`.

`Owned(dest)` and `OwnedCount()` expose ownership bookkeeping under lock. The engine's view uses `routes.Owned(dest)` to label “Created by LocalFlow” versus “Pre-existing · not owned.”

#### `Remove(dest)` and `CleanupOrphans(valid)`

- `Remove(dest)` looks up the ownership record; if present, re-reads `/32` routes and deletes every route whose interface index and next hop match the record, then removes the record and saves. Missing record returns `(false, nil)`. It does not delete a route on a different interface/next hop.
- `CleanupOrphans(valid map[string]bool)` runs each reconciliation after processing enabled `BYPASS_VPN` rules. For every owned IP **not** in `valid`, it re-reads host routes and deletes all matching owned identities. If the table cannot be read, it retains ownership so a later pass retries. If a delete fails, it retains ownership so LocalFlow never forgets a route that may still exist. If no owned route remains (including “already gone”), the ownership record is removed. Returned removed IPs are logged and added to activity: “Removed LocalFlow-owned route for <ip> (rule no longer active).”
- `valid` is populated with every rule that is enabled, has policy `BYPASS_VPN`, and has a valid IPv4 destination, **regardless of `AutoRecovery`** and regardless of whether the adapter or next hop was available in this pass. Disabling, deleting, or changing a rule to `THROUGH_VPN` makes its previous owned route an orphan and removes it. Disabling automatic recovery does not orphan still-enabled rules.

### 6.4 Reconciliation algorithm (`Engine.reconcileLocked`)

`Reconcile(force, reason)` takes `opMu`, serializing reconciliation and all mutations, then calls `reconcileLocked`. The pass:

1. Reads current settings and rules from the store.
2. Calls `network.Discover()`. If discovery errors, logs the error and stores `snap.Error`, then continues with the partial/empty snapshot. Runs `vpn.Detect(snap)`.
3. For each rule, constructs a plan:
   - If enabled, policy `BYPASS_VPN`, and destination parses as IPv4: adds IP to `valid`; calls `snap.SelectAdapterFor(dest)`; if an adapter was selected, calls `snap.NextHopFor(adapter, dest)`.
   - `applyAllowed = settings.AutoRecovery || force[rule.ID]`.
   - If adapter exists, next hop exists, and `applyAllowed`, calls `e.routes.Ensure(rule.ID, dest, adapter, nextHop)`. Ensure errors set `plan.ensureErr` and are logged. Created/Updated outcomes set `changed`.
4. Calls `e.routes.CleanupOrphans(valid)`; removed routes are logged and added to activity; any removal sets `changed`.
5. If routes changed, calls `network.Discover()` and `vpn.Detect()` again so UI/verification reflects the updated table. If rediscovery fails, records `snap.Error` and logs a warning.
6. Builds a `RuleView` per rule with `LastCheck = now`, using this decision order:

| Condition (first match wins) | Status | Detail |
|---|---|---|
| Destination doesn't parse as IPv4 | `BLOCKED_OR_FAILED` | “Stored IP address is invalid.” |
| Rule disabled | `DISABLED` | Disabled; any LocalFlow-owned route is removed while disabled. |
| Policy `THROUGH_VPN` | `PLANNED` | Policy is planned and not enforced; no route changed. |
| Enabled, bypass, but no physical adapter selected | `BLOCKED_OR_FAILED` | `noPhysicalDetail`: discovery error text, or “No active physical network adapter with an IPv4 address and default gateway was found…”. |
| Physical adapter exists but no next hop | `BLOCKED_OR_FAILED` | Adapter has no default gateway; route cannot be built; reconnect/renew DHCP. |
| `Ensure` returned an error (conflict, access denied, create/update failure) | `BLOCKED_OR_FAILED` | `routeErrorText`: friendly text for access denied/code 5 and conflict code 5010, otherwise raw error. Interface/next hop/metric displayed where known. |
| Otherwise | Result of `diagnostics.Run(snap, dest, rule.Port, 1500ms)` classified by `classifyReport(rep, applyAllowed)`; interface index/name, next hop, metric 1 filled from the plan, then overwritten from the ownership record when owned. | See below. If `applyAllowed`, Ensure succeeded, but the report says `!RouteInstalled`, the status is forced to `BLOCKED_OR_FAILED` with “The host route could not be confirmed in the routing table after installation.” |

`classifyReport(rep, applyAllowed)` is the authoritative status mapping for IP rules:

| Condition (order matters) | Status | Detail summary |
|---|---|---|
| `rep.RouteVerified && rep.Reachable` | `CONNECTIVITY_VERIFIED` | Reachability detail plus diagnosis. |
| `rep.RouteVerified && !rep.Reachable` | `BLOCKED_OR_FAILED` | Reachability detail plus diagnosis; if no diagnosis but kill switch suspected, appends “route is correct, but a local filter … refused the traffic; LocalFlow cannot bypass it.” |
| `rep.RouteInstalled` (not fully verified) | `ROUTE_APPLIED` | Route detail + reachability detail. This can apply even when the destination is unreachable; “installed” is not “working.” |
| `!applyAllowed` (route not installed) | `CONFIGURED` | “Route not installed: automatic recovery is disabled in Settings.” If destination answers, adds that it is not enforced. |
| `rep.Reachable` (route not installed) | `CONFIGURED` | Destination answers, but no `/32` host route is installed; bypass is not enforced. |
| Otherwise | `BLOCKED_OR_FAILED` | Host route not installed, with route and reachability detail. |

Important model details:

- `StatusRouteVerified = "ROUTE_VERIFIED"` exists as a constant and has a badge color (`statusColors`), but **no current engine classification path publishes `ROUTE_VERIFIED` as a rule status**. The effective statuses are `DISABLED`, `CONFIGURED`, `ROUTE_APPLIED`, `CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, and `PLANNED`. `ROUTE_VERIFIED` is an intermediate report boolean (`Report.RouteVerified`).
- `Summary` counts: `Working` = `CONNECTIVITY_VERIFIED`; `Failed` = `BLOCKED_OR_FAILED`; `Disabled`; `Planned`; `Pending` = everything else, including `CONFIGURED` and `ROUTE_APPLIED`; `Total` = all rules; `VPNActive` = `Detection.Active`; `VPNCount` = number of connected detected VPN interfaces; `Admin` = result of `adminFn()` (normally true because of the launcher, re-checked each pass).
- Status transitions are logged only when a rule's status changes. Activity entries retain the latest 150; log ring retains 300. A newly seen `DISABLED` rule is not added to activity on first observation, though its transition is logged to the file by the normal path above the `continue` (the transition code logs first, then skips only `addActivity` for an unseen disabled rule).
- `ForceReapply()` (manual reapply / `--reapply`) sets `filterReapply = true`, builds a `force` map for every enabled `BYPASS_VPN` rule, and reconciles with reason `manual reapply`. This applies routes even if `AutoRecovery` is false and forces an app-filter re-apply.
- CRUD wrappers (`AddRule`, `UpdateRule`, `DeleteRule`, `SetRuleEnabled`) persist first, then reconcile with a reason; Add/Update/Enable pass a one-element force map so the newly saved rule is applied immediately even when automatic recovery is off. Delete and Disable pass nil force.
- When `AutoRecovery` is false, existing owned routes are still inspected and verified, and owned routes for still-enabled bypass rules are not orphaned; missing/incorrect owned routes are not repaired automatically. If an existing owned route points at the wrong interface after a DHCP change, Ensure is not called, so `CleanupOrphans` keeps the record, diagnostics checks the expected adapter, and the rule will generally show `BLOCKED_OR_FAILED` or `CONFIGURED` until manual reapply/auto recovery repairs it.

### 6.5 `TestRule` and on-demand checks

`Engine.TestRule(id)` takes `opMu`, reloads the rule, runs `network.Discover()`, executes `diagnostics.Run(snap, dest, rule.Port, 2s)`, annotates VPN warnings, updates only that rule in the published view, recomputes IP-rule summary, logs, adds activity, and returns the report. It **does not** install or repair a route. It calls `classifyReport(rep, true)`, i.e. treats apply as allowed for status text. The activity message is built by `rvStatusFromReport` (`CONNECTIVITY_VERIFIED` for verified+reachable, `BLOCKED_OR_FAILED` for installed+verified but unreachable, `ROUTE_APPLIED` for installed but not verified, else `BLOCKED_OR_FAILED`).

## 7. How VPN bypass and direct LAN routing work

### 7.1 Mechanism

1. LocalFlow discovers the physical adapters and the route table, picks the physical adapter for a destination (subnet match first, otherwise the primary physical adapter), and derives the next hop (on-link for a directly connected destination, otherwise the physical adapter's default gateway/first gateway).
2. It installs an IPv4 `/32` route for the exact destination IP on that physical adapter, using interface index + LUID, with metric 1 and protocol NETMGMT.
3. A VPN client's usual `0.0.0.0/0` route has prefix length 0; the `/32` is more specific. When Windows performs longest-prefix match, traffic to that destination selects the `GetBestRoute2`/`GetBestInterfaceEx` physical adapter and next hop, independent of the VPN default route.
4. The route is verified twice: the table is checked for a `/32` on the expected physical adapter, and Windows' best-route selection must choose the expected adapter, a `/32` destination, and an acceptable next hop. `GetBestInterfaceEx` independently cross-checks the interface. Real source-bound TCP and ICMP probes then test whether traffic actually works.

### 7.2 What “direct LAN” means in this implementation

- It is per IPv4 host address, not per subnet, port, protocol, application, or hostname. A `/32` for `192.168.0.104` affects all traffic to that IP on all ports and all IP-based protocols that consult the Windows routing table.
- “On-link” destinations inside the physical adapter's subnet use next hop `0.0.0.0`. A pre-existing `/32` via a gateway inside the same subnet is accepted as direct, because Windows resolves that gateway with ARP on that physical adapter.
- Remote destinations (not in the adapter's subnet) are intentionally routed via the physical adapter's default gateway. This is useful when the “local” resource is reached through a routed LAN segment; it is still a host route out of the physical adapter.
- Routes are runtime-only and disappear if LocalFlow stops and they are removed, if the adapter/stack removes them, or at reboot. Re-application relies on startup, notifications, fallback polling, and manual reapply.
- LocalFlow only creates a route when no other `/32` exists for that destination. A pre-existing direct route is reported as external/satisfied and left alone; a pre-existing non-direct `/32` is a conflict and left alone.
- After a VPN or network change, the same reconciliation recomputes adapter/next hop and updates only owned routes. If a VPN client deletes or replaces LocalFlow's route, `Ensure` sees that the owned route is missing (removes stale ownership) and either reinstalls it or classifies a foreign replacement as direct/conflict.
- A correct route does not imply traffic is permitted. If a VPN kill switch, WFP callout, Windows Firewall rule, or network policy refuses source-bound or unbound traffic, LocalFlow reports `BLOCKED_OR_FAILED` with layer `local_filter`. It never changes VPN kill-switch/filter configuration.

### 7.3 Observed scenarios documented by the project

| Scenario | Actual behavior / status |
|---|---|
| VPN connected, `/32` installed on Wi-Fi, traffic succeeds | `CONNECTIVITY_VERIFIED` if TCP/ICMP probe succeeds. |
| VPN connected, `/32` installed and selected on Wi-Fi, traffic refused locally | `BLOCKED_OR_FAILED`; `KillSwitchSuspected=true`, `failureLayer=local_filter`; explanation that LocalFlow cannot bypass kernel/WFP filtering. |
| VPN connected, no `/32` for destination | Route not installed; rule `BLOCKED_OR_FAILED` unless another mechanism gives reachability, in which case optional status logic can show `CONFIGURED`. |
| VPN disconnected, `/32` remains on physical adapter | Continues verifying; generally works because physical default route is now selected; route still owned by LocalFlow. |
| DHCP/adapter/gateway change while VPN reconnects | Owned route is updated to the new physical adapter/next hop when Ensure runs; notifications/fallback trigger reconciliation. |
| Pre-existing direct `/32` (e.g. added by user) | `External=true`, `RouteOwned=false`, “Pre-existing · not owned”; never modified/deleted. |
| Pre-existing `/32` pointing at another interface | Ensure returns conflict error; rule `BLOCKED_OR_FAILED`; foreign route untouched. |
| Automatic recovery disabled | Routes not repaired; if a valid route is present and works it can still be `CONNECTIVITY_VERIFIED`; if missing and reachable, `CONFIGURED` with “not enforced”; if missing and unreachable, `BLOCKED_OR_FAILED`. Manual reapply still forces repair. |

## 8. Diagnostics and reachability testing

### 8.1 Diagnostic report model

`diagnostics.Report` contains: destination, optional port, check time, expected interface index/name, expected next hop, all matching host-route descriptions, best route (`GetBestRoute2`) and best source, best interface name, `GetBestInterfaceEx` outgoing interface index/name and whether it matches expected, `SelectedViaVPN` (best route's adapter is virtual in the snapshot), `RouteInstalled`, `RouteVerified`, route detail, gateway and gateway ICMP result, TCP result and optional unbound TCP control, ICMP result and optional unbound ICMP control, `Reachable`, reachability detail, `KillSwitchSuspected`, failure kind/layer/label, diagnosis text, and warnings.

`TCPResult` records attempted, address, configured local address, actual local address, success, error text/kind/code, `Blocked`, and duration. `ICMPResult` records attempted, local address, success, RTT, error text/kind/code, and `Blocked`.

### 8.2 Expected path and route verification

- `Expected(snap, dest)` returns `(adapter, nextHop, true)` only if both `SelectAdapterFor` and `NextHopFor` succeed; if an adapter exists but has no next hop, it returns that adapter, nil next hop, false, and a warning is appended.
- `HostRouteState(snap, dest, adapter, expectedNextHop)`:
  1. Reads `/32` routes from the snapshot for `dest`. None → installed=false, verified=false, “No /32 host route is present…”.
  2. Picks the lowest-metric `/32` route on the expected adapter. If none, reports the first `/32` route's interface instead and returns installed=false, verified=false.
  3. Calls `network.BestRoute(dest)` (`GetBestRoute2`). If it errors → installed=true, verified=false with error text.
  4. Requires the best route's interface index == expected adapter; requires destination mask to be `/32`; requires `nextHopAcceptable(adapter, expectedNextHop, best.NextHop)`.
  5. `nextHopAcceptable`: true if actual equals expected, or if expected is on-link (`0.0.0.0`) and actual is either unspecified (`0.0.0.0`) or an address contained in the adapter's subnet. Otherwise false.
  6. On success: installed=true, verified=true, detail includes adapter, interface index, gateway/on-link, route metric.
- `GetBestInterfaceEx` is recorded separately (`OutgoingInterfaceIndex/Name`, `OutgoingMatchesExpected`); it does not by itself set `RouteVerified`, but is surfaced in reports/CLI/UI and `SelectedViaVPN`.

### 8.3 Probe sequence in `Run(snap, dest, port, timeout)`

Default timeout is 1500 ms when `timeout <= 0`; engine rule reconciliation uses 1500 ms; `TestRule` and `Diagnose` use 2 s.

1. Compute expected adapter/next hop and warnings. List snapshot `/32` routes for the destination.
2. Call `GetBestRoute2`; set best route/source/interface and `SelectedViaVPN` if the selected adapter is virtual. On error add warning.
3. Call `GetBestInterfaceEx`; record outgoing interface and expectation match. On error add warning.
4. If expected adapter and next hop exist, run `HostRouteState`; else set “Cannot verify a physical route…”.
5. **TCP** (only if `port > 0 && port <= 65535`): `TestTCP(dest, port, localIP, timeout)` where `localIP = adapter.PrimaryIPv4()`. It uses `net.Dialer{Timeout: timeout, LocalAddr: &net.TCPAddr{IP: localIP}}` with network `tcp4` and a context timeout; on success records actual local address, duration, closes the connection. If the bound attempt fails with `ErrorKind` `permission_denied` or `source_bind_failed`, it runs an unbound control `TestTCP(dest, port, nil, timeout)`. Refused/timeout failures do **not** trigger a TCP control in this code.
6. **ICMP**: always runs `PingFrom(dest, localIP, timeout)` using `IcmpCreateFile` + `IcmpSendEcho2Ex` with the physical IPv4 as source (or `IcmpSendEcho` for unbound control). If the primary ICMP fails and is `Blocked`, `source_bind_failed`, or `other`, it runs an unbound control `Ping(dest, timeout)`.
7. **Gateway control**: if an expected adapter exists, `adapterGateway(adapter)` (default route's nonzero next hop, else first nonzero adapter gateway) is non-nil and not equal to the destination, pings the gateway from `localIP` with timeout capped at 900 ms.
8. `evaluateReachability` and `finalizeDiagnosis`, then appends contextual warnings (selected via VPN, route correct but locally refused, route correct but destination/network failure, or destination reachable without a verified `/32` when no port was supplied).

`IcmpSendEcho2Ex` is called with Event and APC pointers both zero so it waits synchronously like `IcmpSendEcho`. The code passes the source IPv4 as a little-endian 32-bit value in the low bits of the source-address argument, sends payload `"LocalFlow"`, and parses `ICMP_ECHO_REPLY` status at reply offset 4 and RTT at offset 8.

### 8.4 Reachability aggregation (`evaluateReachability`)

Primary results are a source-bound TCP probe (if a port is configured) and a source-bound ICMP echo. Controls are unbound probes. The rules:

1. If TCP succeeded, **or** TCP failed but unbound TCP control succeeded: `Reachable = true`. If control was used, detail says unbound control succeeded and adds a warning that source binding caused the probe failure. On normal success, detail includes TCP address, duration, source; if ICMP also succeeded, appends RTT; if ICMP was refused locally, notes TCP is authoritative; if only unbound ICMP answered, notes that.
2. Else if TCP was attempted and failed: `Reachable = false`; detail includes TCP failure, unbound TCP control failure if any, and notes if the host answered ICMP (host reachable but port did not accept). A successful ICMP does **not** override a failed TCP test when a port was configured.
3. Else (no TCP test): if ICMP succeeded, or ICMP failed but unbound ICMP control succeeded: `Reachable = true`; detail distinguishes direct reply and unbound-control-only reply (the latter adds a source-binding warning).
4. Else: `Reachable = false`; detail says the destination did not respond to ICMP echo and includes error/control information.

### 8.5 Error classification

**TCP / Winsock (`classifyDialError`)** extracts a Windows errno from the error chain, with a fallback that recognizes numeric codes in error strings. Recognized codes:

| Code | `ErrorKind` | `Blocked` | Meaning |
|---|---|---|---|
| 10013 `WSAEACCES` | `permission_denied` | true | Blocked by a local Windows filter (socket permissions). |
| 10061 `WSAECONNREFUSED` | `refused` | false | Host reachable, port rejected connection. |
| 10060 `WSAETIMEDOUT` | `timeout` | false | Connection timed out. |
| 10065 / 10064 `WSAEHOSTUNREACH` / `WSAEHOSTDOWN` | `unreachable` | false | Host unreachable. |
| 10051 `WSAENETUNREACH` | `unreachable` | false | Network unreachable. |
| 10049 `WSAEADDRNOTAVAIL` | `source_bind_failed` | false | Local source address unavailable. |
| 10050 `WSAENETDOWN` | `network_down` | false | Network down. |
| 10054 / 10052 / 10058 `WSAECONNRESET` / `WSAENETRESET` / `WSAESHUTDOWN` | `reset` | false | Connection reset/aborted by remote or network. |
| other | `other` | false | Raw error text. |

Text fallbacks recognize “forbidden by its access permissions”/“wsaeacces”, “refused”, “timed out”/“i/o timeout”, “unreachable”, “cannot assign requested address”/“bind”, “network is down”.

**ICMP (`classifyIcmpError`)** maps status codes: 11010 / `WSAETIMEDOUT` → `timeout`; 11050 / 31 (`IP_GENERAL_FAILURE` / `ERROR_GEN_FAILURE`) → `filtered` with `Blocked=true` (“refused locally, typically by a VPN kill switch or WFP/firewall filter”); 11002/11004/11005/`WSAENETUNREACH` → `unreachable`; 11003/`WSAEHOSTUNREACH`/`WSAEHOSTDOWN` → `unreachable`; 11013 → `unreachable` (TTL expired in transit); 10013 `WSAEACCES` → `permission_denied` blocked; 10049 → `source_bind_failed`; 10050 → `network_down`; 11001 → `other` (reply buffer too small). Empty status 0 error is treated as timeout if no text; other codes/text are mapped by text or `other`.

### 8.6 Failure evidence, layer attribution, and diagnosis (`finalizeDiagnosis`)

**Local-filter evidence (`filterEvidence`)** is collected from: TCP `Blocked` (WSAEACCES); unbound TCP control `Blocked` (notes binding is not the cause); ICMP `Blocked` (general failure); unbound ICMP control `Blocked`; gateway control probe `Blocked` (indicating a machine-wide filter).

Decision order in `finalizeDiagnosis`:

1. **Route problem first:** if `!RouteInstalled || !RouteVerified`, failure layer = `route`; kind = `route_missing` if not installed, `route_mismatch` if installed but not verified. Diagnosis says the bypass is not established, adding “destination answers, but bypass is not enforced” when `Reachable`. Returns.
2. If `Reachable`: if a source-bound probe failed while its unbound control succeeded (TCP first, then ICMP), failure layer = `local_bind`, kind = failed probe's kind, diagnosis says source binding caused the probe failure and traffic is not blocked. Otherwise no failure layer/kind; label set. Returns.
3. Not reachable:
   - If `filterEvidence` is non-empty: `KillSwitchSuspected = true`; layer = `local_filter`; kind = first blocked result's kind in order TCP, TCP control, ICMP, ICMP control, gateway control; diagnosis enumerates evidence, says the route is correct and Windows selects the physical adapter, but a local Windows filter—most likely a VPN kill switch or WFP/firewall rule—refused traffic before it left the machine; LocalFlow cannot bypass it without weakening VPN security. Returns.
   - Otherwise `KillSwitchSuspected = false` and classify by first applicable condition: TCP refused → layer `destination`, kind `refused` (service not listening or host firewall rejects); TCP source-bind failure → `local_bind`; TCP timeout → `destination` (offline/firewalled/silent drop); TCP/ICMP unreachable → `network`; other TCP failure → `destination`; ICMP timeout → `destination` (offline/drops ICMP; configure TCP port); ICMP source-bind → `local_bind`; other ICMP failure → `network`; fallback `destination`/`other`.

| Layer constant | UI label | Meaning |
|---|---|---|
| `route` | LocalFlow route / physical adapter | Missing or mismatched `/32` route. |
| `local_filter` | Windows or VPN filter — outside LocalFlow | Route verified, but local filter refused traffic. |
| `local_bind` | LocalFlow probe source binding | Probe could not bind to physical IPv4 (or only unbound control worked). |
| `network` | Network route / link | Windows reports network/host unreachable, TTL expired, etc. |
| `destination` | Destination device or port | Refused port, timeout, offline device, or destination firewall. |

`VPNContext(det)` produces a warning string (“Active VPN interface(s): …”) appended by `Engine.annotateReport` when a VPN is active and either `SelectedViaVPN` or `KillSwitchSuspected`. `PolicySupported(policy)` returns true only for `BYPASS_VPN`.

### 8.7 CLI mapping (`main.go:runDiagnose`)

- `--diagnose` validates via `Engine.Diagnose` (IPv4 `NormalizeIP`, port 0–65535; port 0 allowed; timeout 2 s).
- CLI outcome mapping in `runDiagnose` is: verified+reachable → `CONNECTIVITY_VERIFIED`; verified+not reachable → `BLOCKED_OR_FAILED`; installed (not verified) → `ROUTE_APPLIED`; everything else → `BLOCKED_OR_FAILED` (even when reachable without a route). Text output includes all report fields and warnings; `--json` emits `cliReport` with camelCase keys (destination, port, expected interface/next hop, hostRoutes, bestRoute, bestSource, outgoing interface, outgoingMatchesExpected, selectedViaVpn, routeInstalled, routeVerified, reachable, killSwitchOrFilterSuspected, routeDetail, reachabilityDetail, tcp, tcpControl, icmp, icmpControl, gateway, gatewayIcmp, failureKind, failureLayer, failureLayerLabel, diagnosis, warnings, outcome).
- A completed diagnostic returns process exit code 0 even when the outcome is `BLOCKED_OR_FAILED`; invalid input/engine failure returns 2 (JSON `{"error":"…"}`).

### 8.8 Diagnostics page

`internal/ui/diagnostics.go` has IPv4 destination and optional TCP port fields, a Run button and inline validation. It displays the physical context, a colored verdict card (`CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `ROUTE_APPLIED`, or `CONFIGURED` when reachable without a route), warning banners, route-verification card (expected interface/next hop, host routes, Windows-selected route/source, best interface via Ex API, selected via VPN, installed/verified flags, route detail), reachability card (TCP test/source/result, TCP unbound control, ICMP test/result, ICMP control, gateway control, reachability detail), failure card (failure kind, layer label, diagnosis) with warning/danger tinting, and a footer noting that routing is IP-based and applies to all ports.

## 9. Per-application routing (App Selection)

### 9.1 What Windows can and cannot do

Windows Firewall rules can **block** an executable's traffic on selected interfaces. They cannot bind sockets, redirect an app into a VPN, or move a connection from the VPN interface to Wi-Fi. LocalFlow therefore implements policies as fail-closed outbound block rules in its own runtime `ActiveStore` firewall group; it does not alter VPN client settings, kill switches, firewall profiles, or rules outside its group.

| Policy (stored value) | UI label | Enforcement intent | Actual mechanism and honesty |
|---|---|---|---|
| `THROUGH_VPN` | `THROUGH VPN` | Keep the app's traffic on the active VPN. | Blocks the exact executable on every non-VPN, non-loopback interface. If an active VPN owns the default route, allowed egress follows the VPN (status `ROUTE_APPLIED`). If VPN is inactive, fail-closed filters remain and status is `ROUTE_APPLIED` with detail that the app has no egress. If VPN is active but does not own default, status is `BLOCKED_OR_FAILED` because Windows cannot redirect into the VPN. |
| `WI-FI_ONLY` | `WI-FI ONLY (BYPASS VPN)` / short badge `WI-FI ONLY (BYPASS)` | Keep the app off the VPN and on the physical network. | Blocks the exact executable on detected VPN interface aliases. If no VPN is active and no VPN interface filters are needed, `CONFIGURED` (normal physical route, no filter). If VPN-like interfaces exist but no tunnel is active, filters are installed for them (`CONFIGURED` with count). If VPN is active and owns the IPv4 default route, genuine bypass is impossible with Windows Firewall alone: status `BLOCKED_OR_FAILED`, fail-closed filters on VPN interfaces prevent leakage, and the user is told to use VPN-client split tunneling. If active VPN does not own default, `ROUTE_APPLIED` with filters on VPN interfaces. |
| `DEFAULT` | `DEFAULT` | No LocalFlow involvement. | No firewall filter; normal Windows/VPN routing; status `CONFIGURED`. |

### 9.2 Persisted app rule model

`config.AppRule` in `app_rules.json`: `id`, `name`, `path` (normalized absolute `.exe`), `policy`, `description`, `enabled`, optional `fileSize` and `fileModTime` baseline, `createdAt`, `updatedAt`. Runtime enforcement status is never stored. At most **256** app rules (`maxAppRules`). IDs are 16 hex chars. `NormalizeAppPath`: trims, strips one pair of surrounding quotes, rejects empty, NUL, relative path, non-`.exe` extension, or length > 1024, then `filepath.Clean`. Duplicate detection is case-insensitive cleaned path. `sanitizeAppRules` drops invalid/duplicate paths, clamps count to 256, normalizes policy (invalid → `DEFAULT`), cleans name (fallback to filename stem, max 120 runes) and description (max 500 runes), regenerates missing/duplicate IDs, fills missing timestamps, and keeps missing executables so the UI can flag them. `UpdateAppRule` keeps the path, enabled state, file baseline, and creation time immutable; edits name/policy/description. `AcceptAppFile` records current size/modtime as the new baseline.

### 9.3 File baseline review (`inspectAppFile`)

| Condition | `FileState` | `available` | Effect |
|---|---|---|---|
| `os.Stat` fails (missing or unreadable) or path is not a regular file | `MISSING` | false | Rule status becomes `BLOCKED_OR_FAILED` (unless disabled, which is `DISABLED`), no filter desired, warning explains re-add/remove. |
| No baseline (`FileSize == 0 && FileModTime.IsZero()`) | `CHANGED` | true | Warning asks to review/approve; filters are still computed because the file exists. `NeedsReview` increments. |
| Size or UTC modtime differs from baseline | `CHANGED` | true | Warning shows approved vs current size/time; filters are still computed for the current executable at the same path. `NeedsReview` increments. |
| Baseline matches | `OK` | true | No warning. |

`Approve` / `ApproveAppFile` stats the path, rejects missing/dir/non-regular, records size/modtime UTC, logs, adds activity, reconciles. Approval is a review flag, not a cryptographic authenticity check; the executable path is still the identity used by the firewall filter.

### 9.4 Executable/path validation (`apps.ValidateExecutablePath`)

`AddAppRule` calls this before storing:

1. `config.NormalizeAppPath`.
2. Refuse LocalFlow itself: basename `localflow.exe`, any basename starting `localflow-` and ending `.exe`, or path equal (case-insensitively) to current `os.Executable()`.
3. Refuse Windows core process basenames in `criticalExecutables`: `smss.exe`, `csrss.exe`, `wininit.exe`, `winlogon.exe`, `services.exe`, `lsass.exe`, `lsaiso.exe`, `svchost.exe`, `dwm.exe`, `fontdrvhost.exe`, `sihost.exe`, `taskhostw.exe`, `ctfmon.exe`, `explorer.exe`.
4. `os.Stat`; error if missing, directory, or not regular.
5. Normalize policy (empty → `DEFAULT`; reject unknown; `THROUGH_VPN`, `WI-FI_ONLY`, `DEFAULT`).
6. Stat current baseline, store enabled rule, set `filterReapply = true`, log, add activity, reconcile.

`UpdateAppRule`, `DeleteAppRule`, `SetAppRuleEnabled`, `SetAppRulePolicy`, and `ApproveAppFile` each persist, set reapply where relevant, log/activity, and reconcile. The UI/CLI use `UpdateAppRule` for policy changes; `SetAppRulePolicy` is also implemented.

### 9.5 Computing desired firewall filters (`appfilter.ComputeDesired`)

Inputs are `AppInput{ID, Name, Path, Policy, Enabled, Available}`, plus `Adapter{Name, IsVPN, Loopback}` derived by `Engine.buildFilterAdapters`:

- `vpnNames` = lowercase trimmed `Name` of every interface in `vpn.Detection.Interfaces` (detected VPN-like adapters).
- For every snapshot adapter with a nonempty trimmed name: `IsVPN = vpnNames[lower(trim(name))]`; `Loopback = (IfTypeName()=="Loopback") || description lower-case contains "software loopback"`.
- Note interface membership is matched by adapter **name**, not index.

For each app, skipped unless enabled, `Available`, and path nonempty:

- `THROUGH_VPN`: aliases = every adapter name where `!Loopback && !IsVPN && name != ""`. (Because names are deduplicated case-insensitively, each non-VPN interface alias gets one filter.)
- `WI-FI_ONLY`: aliases = every adapter name where `!Loopback && IsVPN && name != ""`.
- `DEFAULT` (or any other policy): no filters.
- Each alias yields one `FilterRule`:
  - `Name = "LocalFlow-App-" + appID + "-" + hex(sha1(lower(alias))[:4])` (deterministic, 8 hex chars from alias).
  - `DisplayName = "LocalFlow: <appName> — block <alias>"`, truncated to 120 runes (appName falls back to executable basename).
  - `Description = "Managed by LocalFlow (<reason>). Temporary runtime rule; removed when disabled, removed, or LocalFlow quits."`, truncated to 240 runes; reason is `THROUGH_VPN (block non-VPN egress)` or `WI-FI_ONLY (block VPN egress)`.
  - `Program = app.Path`, `InterfaceAlias = alias`.
- Output is sorted by rule `Name`; duplicate names are suppressed. There is one block rule per app per interface alias. The PowerShell layer creates it with `-Profile Any -Direction Outbound -Action Block -Program <path> -InterfaceAlias <alias>` and **does not pass `-Protocol`**; the product's stated/verified claim is scoped to IPv4/IPv6 TCP and UDP, and it does not claim ICMP or other protocols.

`Engine.fingerprintRules` is SHA-256 over the JSON-encoded desired rules. `joinAliases` produces a deduped comma-separated alias list for detail text.

### 9.6 PowerShell ActiveStore backend (`appfilter.PowerShellBackend.Apply`)

1. Marshals `{group, rules}` JSON, base64-encodes it, and writes it to the child's stdin.
2. Resolves PowerShell path as described in §2.3; spawns with hidden window (`HideWindow: true`, `CreationFlags: 0x08000000`), stdout/stderr buffers, and the caller's context.
3. Runs the embedded UTF-16LE/base64 script (`psScript` in `internal/appfilter/ps.go`). Script behavior:
   - `$ErrorActionPreference='Stop'`; UTF-8 output encoding; initializes `@{ok=$false; error='unknown error'; rules=@()}` and blank group.
   - Reads/decodes stdin JSON; imports `NetSecurity`.
   - `Get-NetFirewallProfile -PolicyStore ActiveStore`: collects names of profiles with `Enabled` false. If any exist, throws “Windows Firewall is disabled for profile(s): … LocalFlow never enables or changes Windows Firewall, so outbound block filters cannot be enforced until the firewall is enabled.”
   - `Get-LocalFlowRules` runs `Get-NetFirewallRule -Group $group -PolicyStore ActiveStore`; a “No MSFT_NetFirewallRule objects found” error is treated as an empty array; other errors throw.
   - **Removes every existing rule in the group** in ActiveStore, then creates each desired rule with `New-NetFirewallRule -Name ... -DisplayName ... -Description ... -Group $group -PolicyStore ActiveStore -Enabled True -Profile Any -Direction Outbound -Action Block -Program $program -InterfaceAlias $alias`.
   - Reads back every rule in the group; for each, gets first `Get-NetFirewallApplicationFilter` and `Get-NetFirewallInterfaceFilter` to return `{name, enabled, direction, action, program, interfaceAlias}`.
   - On any error: catch attempts (best effort, silently) to remove every rule in the group, then returns `ok=false` with message. Script writes compressed JSON to stdout and exits 0 regardless of success so Go parses the structured result.
4. Go parses the **last stdout line** as JSON. If invalid/empty, returns an error (`firewall helper failed: …` with stderr/stdout detail, or invalid response/no response). If `ok=false`, returns `resp.Error` (or “unknown Windows Firewall error”). Otherwise decodes `rules` (null/empty → empty slice; array; single object accepted) and returns `[]ActualRule`.
5. Context: normal reconcile calls use a 30 s timeout; cleanup on stop uses 15 s. Removing/recreating all group rules is not transactional; failure mid-way can leave partial rules, but the script's catch and the engine's fail-closed handling remove or refuse to claim them as verified.

### 9.7 Read-back verification (`appfilter.VerifyActual`)

Compares desired and actual by count and rule name (case-insensitive). For each desired rule: must exist; `Enabled` must equal “True” (case-insensitive, trimmed); `Direction` must be “Outbound”; `Action` must be “Block”; `Program` must equal the desired path under `sameWindowsPath` (trim spaces/quotes, lower-case `filepath.Clean`); `InterfaceAlias` must match desired case-insensitively. It does **not** verify `Profile`, `Protocol`, displayed name/description, or underlying address-family/protocol filters. Any count/field mismatch returns an error.

### 9.8 Engine filter synchronization (`reconcileAppFiltersLocked`)

Called at the end of every reconcile pass, after IP-rule status computation and after `detectActiveVPN`.

1. Loads app rules; builds `AppSummary` base (`Total`, `Admin`); computes `detectActiveVPN`; fills `VPNActive`, `VPNNames`, `VPNProvider`, `ActiveVPN`, `VPNOwnsDefault`, physical interface name and primary IPv4.
2. If there are app rules, runs `apps.RunningProcessCounts()` (errors ignored → counts nil); counts are matched by canonical lower-case cleaned full image path.
3. Inspects every app file, builds `appfilter.AppInput`s and `fileInfos`; `adapters = buildFilterAdapters(snap, det)`; computes `desired` and SHA-256 fingerprint.
4. **If `!admin`:** if desired filters exist or filters were previously applied, sets `filterLastError` to “Administrator privileges are required to apply or remove per-app Windows Firewall filters. LocalFlow requires Elevated Administrator Mode.” and `syncOK=false`; otherwise clears error. Sets `filterReapply=false`. No backend call is made. (Reachable only if privilege is lost after launch in production; source tests exercise it.)
5. **If admin:** `needApply` is true when any of: `filterReapply`; `filterLastError != ""`; desired nonempty and (`!filterApplied` or fingerprint differs); desired empty and `filterApplied`; or desired nonempty and `time.Since(filterVerifiedAt) >= 2 minutes`.
   - If applying: call `filter.Apply(ctx30s, desired)`. If `Apply` succeeds, call `VerifyActual(desired, actual)`. If verification fails, immediately call `filter.Apply(ctx30s, nil)` best-effort to avoid leaving unverified filters, and treat as verify failure.
   - `aerr != nil`: error text “Could not apply firewall filters: …”; set `filterLastError`, clear applied/fingerprint/desired/actual, `syncOK=false`.
   - `verr != nil`: error text “Could not verify firewall filters: …”; same fail-closed clearing, `syncOK=false`.
   - Success: clear `filterLastError`; store copies of `desired` and `actual`; set fingerprint; `filterApplied = len(desired) > 0`; set `filterVerifiedAt = now`; `syncOK = true`; log sync if filter count changed or an error was cleared. If the error text changed from the previous pass and is nonempty, log warning and add warning activity. Clear `filterReapply`.
   - If not applying: for nonempty desired, `syncOK = filterApplied && no error && fingerprint matches`; if not sync, set `applyErrText` to last error or “Firewall filters are not verified.” For empty desired, `syncOK = no error && !filterApplied`; `applyErrText = filterLastError`.
   - `summary.ApplyError = applyErrText`.
6. Maps desired rules by app ID; `verifiedByApp = desiredByApp` only when `syncOK` is true. Thus a global apply/verify failure leaves every filtered app unverified and blocked in its view.
7. Builds each `AppRuleView` with filename, running/process count, file state/warning, `Status` initial `CONFIGURED`, `FilterCount` and `BlockedInterfaces` from verified rules, `LastCheck=now`. Adds `NeedsReview` when a warning exists and `Running` when running. Then status switch (first matching case):

| Case order | Result |
|---|---|
| Rule disabled | `DISABLED`; detail: no filters apply. |
| File `MISSING` | `BLOCKED_OR_FAILED`; detail: executable missing/unreadable, no filter can be verified. This applies even to `DEFAULT` rules. |
| Policy `DEFAULT` | `CONFIGURED`; no filters; normal Windows/VPN routing. |
| Policy `THROUGH_VPN` | (a) not admin or not `syncOK` → `BLOCKED_OR_FAILED` with apply/verify error + “No VPN routing or protection is claimed for this app.” (b) verified count 0, VPN active, VPN owns default, adapters nonempty: if every adapter is loopback or VPN, `ROUTE_APPLIED` with “only VPN interfaces are present … Traffic follows active VPN … child processes from other .exe files are separate”; otherwise `BLOCKED_OR_FAILED` “No non-VPN firewall filters were installed; enforcement cannot be verified.” (c) verified count 0 otherwise → `BLOCKED_OR_FAILED` “No non-VPN network interfaces were found to filter.” (d) VPN not active → `ROUTE_APPLIED`, fail-closed filters verified on N non-VPN interfaces; app has no egress until VPN active. (e) VPN active, not owns default → `BLOCKED_OR_FAILED`: active VPN doesn't own default; fail-closed filters block non-VPN interfaces but Windows cannot redirect into VPN. (f) VPN active and owns default → `ROUTE_APPLIED`: filters verified on N non-VPN interfaces; app follows active VPN default route; only exact executable path covered. |
| Policy `WI-FI_ONLY` | (a) VPN inactive, no desired rules for this app, no filters applied globally, and (not admin or `syncOK`) → `CONFIGURED`: VPN not active, app uses normal physical route, no VPN interface needs filtering. (b) not admin or not `syncOK` → `BLOCKED_OR_FAILED` with error + “No bypass or protection is claimed for this app.” (c) VPN inactive (but filters/desired exist) → `CONFIGURED`: app uses normal physical route; if verified filters exist, says N VPN-interface filters are installed for when VPN connects; otherwise no VPN interface needs filtering. (d) VPN active and owns default → `BLOCKED_OR_FAILED`: genuine bypass unsupported with owning full-tunnel VPN; fail-closed filters block app on VPN interface(s); app cannot reach internet until VPN disconnects or VPN provides per-app split tunneling. (e) verified count 0 → `BLOCKED_OR_FAILED`: VPN doesn't own default but no VPN interfaces could be filtered. (f) otherwise → `ROUTE_APPLIED`: VPN doesn't own default; filters block app on N VPN interfaces so it uses physical default route; destinations routed into VPN fail closed. |
| Unknown stored policy | `BLOCKED_OR_FAILED`; no enforcement applied. |

8. Summary counters: for enabled rules, `AssignedVPN`/`WifiOnly`/`Default` by policy (unknown enabled adds none); disabled rules increment `Disabled`. `Failures` = views with `BLOCKED_OR_FAILED`; `Applied` = views with `ROUTE_APPLIED`; `Filters` += each view's `FilterCount`; `NeedsReview` counted per warning; `Running` per running view. (So a `THROUGH_VPN` app with a filter can count in `AssignedVPN` and `Applied` while `Filters` totals per-interface rules, e.g. 2 interfaces = 2 filters.)
9. App status transitions are logged only on change, same activity pattern as IP rules (new unseen disabled entries are logged but not added to activity).

Key consequences:

- There is **one global firewall filter set**. If any `Apply`/`VerifyActual` fails, all filtered apps are shown blocked/unverified, not just one.
- A `CHANGED` file baseline produces a warning and `NeedsReview` but does not stop filters for the existing path; a `MISSING` file does.
- `DEFAULT` rules require no firewall privilege and can still be `CONFIGURED` under non-admin if the file exists; `WI-FI_ONLY` can be `CONFIGURED` with no filters and no admin when VPN is inactive and no desired filters exist.
- A `THROUGH_VPN` app when VPN is absent is intentionally blocked on non-VPN interfaces and shown `ROUTE_APPLIED` (not “working”). This is a fail-closed state, not a VPN tunnel.
- Filters are desired-state-driven: if network discovery stops reporting a VPN interface, its `WI-FI_ONLY` filters are removed by the next successful apply; if a new adapter appears, filters are re-applied after fingerprint changes.

### 9.9 Filter cleanup and persistence

- Desktop app graceful quit (`Engine.Stop()` → `cleanupAppFiltersLocked`): if filters were desired or applied, and admin is available, calls `Apply(ctx15s, nil)` to remove all LocalFlow-group ActiveStore rules; on success clears all filter state and logs “Removed LocalFlow app firewall filters”. If admin unavailable, warns that runtime filters may remain. Backend errors only warn; cleanup never blocks exit.
- CLI one-shot commands (`StopPreserveFilters`) intentionally leave filters applied.
- `app_rules.json` stores only policy definitions, baselines, and metadata; firewall rules are runtime ActiveStore entries and are not persisted. A crash, power loss, or killed process can leave LocalFlow-group rules until an elevated LocalFlow run reconciles/cleans them.
- Re-application occurs at startup, on any reconcile trigger after fingerprint/desired changes (VPN, interface, route, policy, executable changes), after errors, and when two minutes have elapsed since last verification. The README notes that live elevated filter apply/read-back/removal and actual per-app traffic behavior were **NOT TESTED** in the recorded test session; unit tests use a fake backend. This is a verification gap, not an alternate code path.

### 9.10 Installed-application discovery (`apps.Scan`)

`apps.Scan` performs a bounded scan; it never walks whole drives. It returns sorted entries deduplicated by canonical lower-case cleaned path and sorted warnings. Each `apps.Entry` has `Name`, `Path`, `FileName`, `Source`, `Running`, `ProcessCount`.

1. **Registry uninstall entries:** opens HKLM 64-bit `SOFTWARE\Microsoft\Windows\CurrentVersion\Uninstall` (`WOW64_64KEY`), HKLM `SOFTWARE\WOW6432Node\...\Uninstall`, HKCU `Software\Microsoft\Windows\CurrentVersion\Uninstall`, HKCU `Software\WOW6432Node\...\Uninstall`. Skips entries with `SystemComponent == 1`, nonempty `ParentKeyName`, or `ReleaseType` containing “update”/“hotfix”/“security”. Requires `DisplayName` and at least one of `DisplayIcon`, `InstallLocation`, `UninstallString`.
   - Expands `%VAR%` and environment variables; strips `\\?\`; normalizes/validates `.exe`; skips self, LocalFlow-named executables, critical executables, and non-regular/missing files.
   - Source preference: `DisplayIcon` executable → icon file's folder → `InstallLocation` → uninstaller command's folder. `parseIconPath` strips quotes and trailing `,index`; `parseCommandExecutable` handles quoted and progressively shorter unquoted `.exe` prefixes. For a directory, `findBestExe` does a bounded WalkDir (depth < 2, at most 600 files, skips locales/logs/log/cache/caches/temp/tmp/resources/node_modules/.git), filters auxiliary exe names (`unins`, `uninstall`, `setup`, `installer`, `update`, `updater`, `crash`, `reporter`, `repair`, `helper`, `elevate`, `vc_redist`, `dxsetup`, `notification`, `telemetry`, `bugreport`, `feedback`, `cleanup`, `maintenancetool`, `diagnostic`), critical and LocalFlow exes, then ranks `.exe` candidates by normalized alphanumeric similarity to display name, shallower depth, larger size, path. Empty candidates skipped.
2. **Start Menu shortcuts:** roots `%ProgramData%\Microsoft\Windows\Start Menu\Programs` and `%APPDATA%\Microsoft\Windows\Start Menu\Programs`. Walks each (skips subdirs deeper than 8, skips `startup`/`startup folder`, stops after 4000 `.lnk` files); skips shortcut names containing uninstall/readme/help/website/license/documentation/release notes/repair/homepage/manual/what's new/changelog. COM is initialized on a locked OS thread with `CoInitializeEx(COINIT_APARTMENTTHREADED)`, `CoCreateInstance(CLSID_ShellLink, IID_IShellLinkW)`, `QueryInterface(IID_IPersistFile)`, `IPersistFile.Load`, `IShellLinkW.GetPath`; if empty, calls `Resolve(0, SLR_NO_UI)` and retries `GetPath`. Accepts only `.exe` targets, skips targets under `\windows\installer\` and auxiliary names, adds as “Start Menu shortcut”. If COM init fails, warns and skips shortcuts.
3. **App Paths registry:** HKLM 64-bit `SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths`, HKLM WOW6432Node variant, HKCU `Software\Microsoft\Windows\CurrentVersion\App Paths`; reads default value per subkey, uses subkey name without extension as display name, source “App Paths registry”.
4. **Dedup/merge:** on duplicate path, prefers the longer display name when it differs from filename; keeps first source. Sorts entries by lower-case name then path. `Scan` fails only when no source could be queried at all; otherwise source errors become warnings.

`engine.DiscoverApps` calls `apps.Scan`, gets `apps.RunningProcessCounts`, annotates each `DiscoveredApp` with running count and managed state (`Managed`, `RuleID`, `Policy`, `RuleEnabled` matched by canonical path against store app rules), sorts already done, returns entries and warnings. UI scans lazily the first time the App Selection page refreshes and on **Refresh installed**; it filters managed and installed lists by whitespace-separated tokens across name/path/filename/policy/description/source; installed list pages 50 at a time with “Show more”; warnings appear in a banner; scan notice reports count and “no full-disk scan”.

### 9.11 Running processes and icons

- `apps.RunningProcesses` uses Toolhelp32; for each PID other than 0 and 4 it calls `OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION)` and `QueryFullProcessImageNameW` into a 1024-UTF-16 buffer. Processes that cannot be opened (protected/system/other user) are silently skipped, so counts are lower bounds for protected processes. `RunningProcessCounts` maps canonical lower-case cleaned path → count and caches the last map in `procCache` (only counts are exposed); `CountForPath` looks up canonical path.
- `apps.IconPNG(path)`: normalizes to absolute cleaned path; checks in-memory `sync.Map` canonical path → PNG bytes. On miss: `SHGetFileInfoW(SHGFI_ICON | SHGFI_LARGEICON)`, gets desktop DC, creates compatible DC and 32×32 32-bit top-down DIB section via GDI, selects bitmap, `DrawIconEx(DI_NORMAL)`, `GdiFlush`, converts BGRA pixels to NRGBA PNG (for icons with no alpha, treats non-black pixels as opaque), frees GDI objects/icon/DC, stores PNG bytes in memory. No on-disk icon cache exists despite the README's “icon cache” wording; cache is process-lifetime memory only. UI caches Fyne static resources by path separately, falling back to generic app icon on failure.
- Runtime state (`Running`, process counts, filter counts, file state) is never persisted.

### 9.12 App Selection UI and CLI surface

The page (`internal/ui/apps.go`) contains a primary info banner (“enforces app policies at runtime with Windows Firewall filters matched to the exact executable path and network interfaces (IPv4 and IPv6)…”), five stat cards (`MANAGED APPS`, `ASSIGNED VPN`, `WI-FI ONLY`, `DEFAULT`, `APP FAILURES`), a **Policy network & enforcement** card (physical interface, active VPN and default-route ownership, runtime filter count in ActiveStore, app rule status counts, apply-error banner, a WI-FI_ONLY/full-tunnel warning, and a scope/limitations caption when filters exist), managed policy cards, a search field, and an installed-app list. Each managed card shows icon, name, filename/path, description, policy/enabled/running/status badges, executable path, baseline warning with **Approve current file**, live detail text, metadata (policy, runtime running/process count, file state, verified filter count), blocked interfaces, a **Change policy** dropdown with `THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT`, and **Edit**, **Disable/Enable**, **Remove** actions. Add/Edit dialogs validate path (Browse `.exe` picker; existing path disabled), name, policy, description, show policy-specific explanation and scope text inline. The installed list shows icon/name/filename/path, running/managed badges, and Add…/Edit actions.

CLI `--app-*` commands operate on the same engine methods; targets resolve by exact ID, case-insensitive cleaned path, or unique lower-case ID prefix. `--app-add` defaults policy to `DEFAULT`; `--app-set` preserves name/policy when flags are omitted; `--app-remove` prints rule removal; enable/disable/approve mutate and reconcile.

### 9.13 Explicit app-scope limitations

- Filter identity is the **exact executable path**. Same-path child processes are covered by Windows Firewall's program scope; helper processes/background executables with different filenames/paths are not covered automatically. Windows services are not covered unless their service executable path is added explicitly as its own policy, and services generally do not run in the interactive user's VPN context.
- The firewall rules are interface/program block rules, not a WFP callout or socket binder. They cannot enforce a particular VPN adapter, select a route, or redirect DNS. For `THROUGH_VPN`, correctness depends on the active VPN owning the default route; for `WI-FI_ONLY`, a full-tunnel VPN owning the default route is reported as unsupported.
- The project claims IPv4/IPv6 TCP and UDP coverage; ICMP and other protocols are not claimed. Because the PowerShell script omits `-Protocol`, the effective Windows default protocol scope is whatever `New-NetFirewallRule` applies; do not present a protocol-level guarantee beyond the product's stated TCP/UDP scope without a live traffic test.
- No DNS-specific policy exists. DNS queries made by the selected executable (UDP/TCP 53) fall within the same per-executable firewall scope; there is no DoH/DoT awareness. Child/helper DNS is not covered unless its executable is selected.
- Kill switches, Always-On/tunnel lockdown, WFP filters, third-party firewall/EDR rules, or Windows Firewall profile state can override or defeat LocalFlow's intent. If any ActiveStore firewall profile is disabled, the PowerShell backend refuses to claim enforcement. LocalFlow never enables/changes Windows Firewall.
- Filter/route changes are serialized and synchronous within reconciliation; many apps/interfaces mean many firewall rules and a slower pass.
## 10. Background monitoring and automatic recovery

### 10.1 Windows change notifications (`internal/network/notify.go`)

`network.NewNotifier()`:

- Allocates `events chan struct{}` with capacity 1.
- Creates two `windows.NewCallback` callbacks. Each callback performs a non-blocking send to `events` and returns 0, coalescing bursts.
- Calls `NotifyIpInterfaceChange(AF_UNSPEC, ifaceCallback, 0, 0, &ifaceHandle)` and `NotifyRouteChange2(AF_INET, routeCallback, 0, 0, &routeHandle)`. Initial notification is not requested (flags=0 / initialNotification=0). If route notification registration fails, it calls `CancelMibChangeNotify2` on the interface handle and returns the error.
- `Events()` returns the receive-only channel.
- `Close()` idempotently calls `CancelMibChangeNotify2` for each nonzero handle. Callback closures remain alive for process lifetime; the notifier holds references until close.
- `InterfaceCount()` is a small diagnostic helper around `enumerateAdapters`.

### 10.2 Monitor loop (`internal/monitor/monitor.go`)

`monitor.Start(poll, log, onChange)`:

- Clamps `poll < 5s` to 5 s. Spawns one goroutine.
- Attempts `network.NewNotifier()`. On failure, logs “Windows change notifications unavailable, using periodic checks only: …” and uses only the ticker. On success subscribes `notifyCh` and defers `notifier.Close()`.
- Creates a `time.Ticker(poll)` and a single debounce timer. On each notification it resets the debounce to **500 ms**. Only when the debounce fires does it call `onChange("Windows network change")`. Bursts collapse into one reconcile.
- On each ticker tick calls `onChange("periodic check")` directly.
- `onChange` runs synchronously in the monitor goroutine and may block while reconciliation runs; `Engine.Reconcile` holds `opMu` for the entire pass. `Stop()` closes a stop channel once and waits for the goroutine to finish, stopping the debounce timer if active. A nil monitor Stop is a no-op.
- If polling setting changes, `Engine.UpdateSettings` launches `go e.restartMonitor()`, replacing the monitor. `Start()` calls `restartMonitor` once.

### 10.3 Reconciliation triggers

| Trigger | Reason string | Force / notes |
|---|---|---|
| 200 ms after UI `Start()` | `startup` | `force=nil`; obeys `AutoRecovery`. |
| Tray “Check network now” | `tray request` | Async `Reconcile(nil, …)`. |
| Dashboard “Refresh now” | `manual refresh` | Async. |
| Settings “Run verification now” | `manual verification` | Async. |
| Settings “Reapply all routes now” | `manual reapply` | `ForceReapply`: forces all enabled bypass rules and `filterReapply=true`. |
| Windows interface/route change (≤ every 500 ms burst) | `Windows network change` | `force=nil`. |
| Fallback ticker (`PollSeconds`, default 30 s, normalized 5–3600 s) | `periodic check` | `force=nil`; UI offers 10/15/30/60/120/300 s choices. |
| IP rule add/update/enable | `rule added` / `rule updated` / `rule enabled` | One-rule force map so the rule applies even if auto recovery is off. |
| IP rule delete/disable | `rule removed` / `rule disabled` | `force=nil`; orphan cleanup removes owned route. |
| Settings changed | `settings changed` | Full reconcile; `filterReapply` is not set unless another mutation set it, but fingerprint/desired/interval logic still runs. |
| Configuration imported | `configuration imported` | Sets `filterReapply=true`; force map for every enabled bypass rule; clears status maps; restarts monitor; reapplies log level/autostart. |
| App rule add/update/policy change/remove/enable/disable, file approved | `app policy added` / `app policy updated` / `app policy changed` / `app policy removed` / `app policy enabled` / `app policy disabled` / `app file approved` | `filterReapply=true` before reconcile. |
| `--app-list` | `cli app list` | Explicit `eng.Reconcile(nil, "cli app list")` then print. |
| `--diagnose` / `--reapply` / other one-shot CLI | internal reasons | CLI methods construct engine but never start monitor. |

`Engine.Reconcile` refreshes network state, applies/repairs routes, updates app filters, logs status transitions, updates activity, increments `ReconcileCount`, and publishes a new immutable `View` under `viewMu` (`Snapshot`, `Rules`, `AppRules`, `AppSummary`, `Detection`, `Summary`, `Config`, `DataDir`, `Version`, `Activity`, `Logs`, `ReconcileReason`, `LastReconcile`, `ReconcileCount`, `FirstReconcile`). `View()` returns a shallow copy of the struct; slices inside are replaced rather than mutated after publication.

### 10.4 Automatic route recovery behavior

- `AutoRecovery` defaults true. When true, every enabled `BYPASS_VPN` rule with a valid destination, selected physical adapter, and next hop calls `routes.Ensure` on every pass. Missing owned routes are recreated; owned routes whose adapter/next hop changed are updated; pre-existing direct routes remain unowned; conflicts error and are displayed.
- When `AutoRecovery` is false, normal reconciliation does not call `Ensure`; it still computes expected path, cleans orphans for rules no longer valid, verifies whatever routes exist, and can report `CONNECTIVITY_VERIFIED` if an existing route still works. Re-enabling auto recovery or pressing “Reapply all routes now”/`--reapply` repairs.
- App firewall filters are governed by their own sync logic (fingerprint, desired set, apply errors, 2-minute re-verification), not directly by `AutoRecovery`, despite the Settings description grouping them. `ForceReapply` explicitly forces both route repair and `filterReapply`.
- Route ownership failure handling is conservative: if the table cannot be read or deletion fails during orphan cleanup, ownership is retained for a future retry. If LocalFlow's recorded route disappears, only the stale record is dropped before deciding whether to install/direct/conflict.
- Change notifications are a latency optimization; fallback polling is required because registration can fail or notifications can be coalesced/lost. The README notes a racing VPN client can still win temporarily.

### 10.5 No service host; tray/background semantics

There is no Windows service, scheduled task, or elevated broker. The process stays alive only while the app or a CLI invocation runs. With `MonitorInBackground=true` (default), closing the window hides it to the tray and monitoring continues. Quitting from tray ends monitoring and removes LocalFlow's runtime firewall filters. One-shot CLI operations preserve filters but stop monitoring and exit, so no route repair occurs after they exit until another elevated LocalFlow run. “Start with Windows” writes a per-user Run entry and relies on UAC approval at sign-in.

## 11. Configuration, persistence, and autostart

### 11.1 Data directory and files

`config.DataDir()` uses `%LOCALAPPDATA%\LocalFlow`, falling back to `os.UserConfigDir()` if `LOCALAPPDATA` is unset, and creates `<dir>\logs`. `config.Open(dir)` initializes defaults, loads files, and sanitizes rules. The directory contains:

| File | Written by | Contents | Load behavior |
|---|---|---|---|
| `config.json` | `Store.UpdateSettings`, bundle import | `{ "version": 1, "settings": { … } }` | Invalid JSON is fatal to startup (`config.json is invalid: …`). Missing file uses defaults. Version 0 normalized to 1. Settings normalized (loglevel default `info`; `pollSeconds` clamped 5–3600). |
| `rules.json` | IP-rule CRUD, bundle import | `{ "version": 1, "rules": [Rule…] }` | Invalid JSON fatal. Missing allowed. Entries sanitized: invalid/duplicate IP dropped; blank name → IP; port outside 0–65535 → 0; policy kept only if `THROUGH_VPN`, otherwise `BYPASS_VPN`; empty/duplicate ID regenerated; timestamps left as stored (not defaulted); no hard rule-count cap on load (bundle pre-check permits up to 2048 raw). |
| `app_rules.json` | App-rule CRUD, baseline approval, bundle import | `{ "version": 1, "rules": [AppRule…] }` | Invalid JSON fatal. Missing allowed. Entries sanitized by `sanitizeAppRules`: invalid/duplicate path dropped, count capped 256, policy normalized (invalid → `DEFAULT`), name/description cleaned/truncated, IDs regenerated if missing/duplicate, missing timestamps filled with now, missing executables kept. |
| `state.json` | `routes.Manager.saveLocked` | `{ "version": 1, "ownedRoutes": [OwnedRoute…] }` | Read errors and invalid JSON are silently ignored (defaults to empty ownership). If readable, version 0 → 1 (other versions accepted as-is). Contains only LocalFlow-owned route records, not arbitrary routes. |
| `logs\localflow.log` | `logging.Logger` | Rotating plaintext application log. | Created/appended. Rotation at >2,097,152 bytes: remove `localflow.log.1`, rename current to `.1`, reopen new. One backup. |
| `logs\localflow.log.1` | Logger rotation | Previous log segment. | Created by rotation. |

No credentials, VPN secrets, tokens, or passwords are stored. Export bundles are written wherever the user chooses and contain settings, IP rules, app rules, and `app`/`version`/`exportedAt`; they do **not** contain `state.json` or logs.

### 11.2 Settings model

```json
{
  "version": 1,
  "settings": {
    "startWithWindows": false,
    "startMinimized": false,
    "monitorInBackground": true,
    "autoRecovery": true,
    "logLevel": "info",
    "pollSeconds": 30,
    "notifyOnFailure": true
  }
}
```

| Setting | Default | Normalization / behavior |
|---|---|---|
| `startWithWindows` | false | Engine writes/removes HKCU Run value when changed; if registry operation fails, setting is rolled back and error returned. |
| `startMinimized` | false | UI starts hidden if tray is available and flag or setting says minimized. |
| `monitorInBackground` | true | UI close intercept hides to tray when true; false makes close quit. |
| `autoRecovery` | true | Controls normal-pass route `Ensure`; see §10.4. |
| `logLevel` | `info` | `debug`/`info`/`warn`/`error` (ParseLevel also accepts `warning`; normalize allows only the four canonical values and falls back to `info`). Updates live logger level. |
| `pollSeconds` | 30 | Clamped 5–3600; UI choices 10/15/30/60/120/300. Changing restarts monitor goroutine. |
| `notifyOnFailure` | true | Enables UI toast when IP rule failure count or app failure count increases versus previous view. No OS toast notifications. |

`UpdateSettings` runs under `opMu`, updates store, compares old/new fields, performs side effects (autostart with rollback; log level; monitor restart goroutine; activity messages), then runs `reconcileLocked(nil, "settings changed")`.

### 11.3 Export/import bundle

`Store.ExportBundle` marshals with two-space indentation: `app: "LocalFlow"`, `version: 1`, `exportedAt` (UTC), `config` (full config including settings), `rules`, `appRules` (omitempty if empty). `Engine.ExportFile` writes bytes with mode 0644 directly to the chosen path (not via temp+rename), logs and adds activity.

`Store.ImportBundle`:

- Unmarshals JSON; `app` must be empty or exactly `"LocalFlow"`.
- Rejects more than 2048 raw rules or more than 4096 raw app rules.
- Sanitizes rules and app rules; app-rule sanitizer truncates to 256, so 257–4096 raw app rules are accepted and truncated.
- Replaces settings, rules, and app rules wholesale (does not merge); settings normalized.
- Writes `config.json`, then `rules.json`, then `app_rules.json`. On any write failure it restores in-memory old settings/rules/app rules and attempts to rewrite already-written files to their prior state (best effort; the primary returned error is from the failed write).
- Legacy bundles without `appRules` therefore clear existing app rules on import.

`Engine.ImportFile` reads the file under `opMu`, imports, applies log level, calls `SetAutoStart` (on failure only logs a warning; import still succeeds), resets status maps, sets `filterReapply`, force-maps all enabled bypass rules, logs/activity, starts `go e.restartMonitor()`, and runs `reconcileLocked(force, "configuration imported")`.

### 11.4 Autostart (`internal/engine/autostart.go`)

- Key: `HKCU\Software\Microsoft\Windows\CurrentVersion\Run`, value name `LocalFlow`.
- Enable: resolve current executable path, write `"<exe>" --minimized` as a string value. Disable: delete value, ignoring `ErrNotExist`. Missing key/values handled as expected.
- `AutoStartEnabled` opens the key read-only and reports true if the value contains `localflow` case-insensitively. `AutoStartCommand` returns the registered command for Settings display.
- The Run entry itself needs no admin rights; at sign-in Windows launches the unelevated process with `--minimized`, `main()` requests UAC, and nothing starts if declined. There is no scheduled-task/service-based elevation.

### 11.5 Logging and activity

- Logger ring: max 300 entries, all levels appended to memory regardless of configured file threshold; `Entries(n)` returns a copy of last n (n ≤ 0 or > len → all). Engine view includes last 120.
- File: only entries with level ≥ configured level are written. Line format: `YYYY-MM-DD HH:MM:SS.mmm LEVEL message` (local time). Write errors are ignored; `Close` closes and nils the file. Rotation errors are ignored/best effort.
- Activity ring: max 150 entries (`{Time, Level, Message}`) maintained by engine for status transitions and user-visible events; view publishes all. The Dashboard shows newest 9 with `HH:MM:SS`; rule/app status changes log truncated detail (~180 runes).
- Logs may contain interface names, IPv4/MAC addresses, app executable paths, rule names, and raw OS/PowerShell error text. Review before sharing. No secret-stripping is implemented.

## 12. Protocol behavior: DNS, IPv4, IPv6, TCP, UDP, ICMP

| Area | Actual behavior |
|---|---|
| **IPv4** | The only supported address family for discovery (IPv4 fields/routes), adapter selection, `/32` host routes, IP rules, verification, and diagnostics. `NormalizeIP` rejects IPv6 and CIDR. IPv4 unicast only; no subnets, ranges, multicast, loopback, `0.0.0.0`, or `255.255.255.255`; subnet broadcast and link-local are not specially rejected. |
| **IPv6** | Route enumeration is `AF_INET` only; adapters only collect IPv4 unicast addresses; ICMP echo probe is IPv4. No IPv6 exclusions/routes/diagnostics. Per-app firewall rules are created without an address-family restriction, so the project states IPv4 and IPv6 TCP/UDP coverage for the exact executable/interface scope; this is not a separate IPv6 policy engine. |
| **TCP** | No proxy, redirect, binding of other apps, or listener. Routing is IP-based so TCP flows to a ruled destination use the `/32` path (subject to local filters). Diagnostics optionally perform a real `tcp4` connect to the configured port, source-bound to the physical adapter's IPv4, with an unbound control on permission/source-bind failure. The first port only is configurable; port 0 means no TCP test. |
| **UDP** | No UDP probe or UDP-specific handling. A host route steers UDP to the destination according to the IP route; app firewall block rules are interface/program scoped (product claim scoped to UDP/TCP). DNS and QUIC use UDP and are not treated specially. |
| **ICMP** | Use of ICMP echo via `IcmpCreateFile` / `IcmpSendEcho2Ex` / `IcmpSendEcho` for reachability and gateway control. Source binding is attempted to the physical IPv4. ICMP refusal/general failure is treated as local-filter evidence. App firewall scope does not claim ICMP coverage. |
| **DNS** | LocalFlow does not intercept, proxy, override, or set DNS servers, and has no DNS cache/hosts-file logic. Normal Windows resolver settings apply to the system and apps; app policies' firewall scope can block or allow the app's own DNS traffic only as part of its executable+interface rules. Hostname-based exclusions are not supported. Whether a VPN's DNS policy blocks LAN hostname resolution is outside LocalFlow. |
| **Multicast / broadcast / discovery** | Not supported by `/32` host routes; no mDNS/SSDP/LLMNR/NetBIOS/LocalSend logic. Project docs explicitly make no claim of fixing discovery traffic. |
| **Ports** | A rule's optional port is diagnostic only. `NormalizeIP` and `AddRule` accept port 0–65535; the form says “optional”; invalid form port shows “between 1 and 65535, or left empty”. The route and firewall block rules are never scoped to the port. |

## 13. Windows APIs, services, drivers, permissions, and dependencies

### 13.1 Native APIs used directly

| DLL / source | APIs | Used by |
|---|---|---|
| `iphlpapi.dll` | `GetAdaptersAddresses`, `GetIpForwardTable2`, `FreeMibTable`, `InitializeIpForwardEntry`, `CreateIpForwardEntry2`, `SetIpForwardEntry2`, `DeleteIpForwardEntry2`, `GetBestRoute2`, `GetBestInterfaceEx`, `NotifyIpInterfaceChange`, `NotifyRouteChange2`, `CancelMibChangeNotify2` | `internal/network/winapi.go`, `adapters.go`, `routeops.go`, `notify.go` |
| `iphlpapi.dll` | `IcmpCreateFile`, `IcmpSendEcho`, `IcmpSendEcho2Ex`, `IcmpCloseHandle` | `internal/diagnostics/diagnostics.go` |
| `shell32.dll` | `IsUserAnAdmin`, `ShellExecuteW`, `SHGetFileInfoW` | `winapi.go`, `icon.go` |
| `user32.dll` | `MessageBoxW`, `GetDC`, `ReleaseDC`, `DrawIconEx`, `DestroyIcon` | `winapi.go`, `icon.go` |
| `gdi32.dll` | `CreateCompatibleDC`, `DeleteDC`, `CreateDIBSection`, `SelectObject`, `DeleteObject`, `GdiFlush` | `apps/icon.go` |
| `ole32.dll` | `CoInitializeEx`, `CoUninitialize`, `CoCreateInstance` (ShellLink CLSID, IShellLinkW/IID_IPersistFile vtables) | `apps/shortcut.go` |
| Kernel32 via `golang.org/x/sys/windows` | Toolhelp32 snapshot/process enumeration, `OpenProcess`, `QueryFullProcessImageNameW`, `CloseHandle`, UTF-16 helpers, `NewCallback`, errno values | `vpn/detect.go`, `apps/apps.go`, `network/notify.go`, diagnostics |
| Registry via `golang.org/x/sys/windows/registry` | HKCU/HKLM uninstall, App Paths, HKCU Run | `apps/apps.go`, `engine/autostart.go` |
| Winsock through Go `net` | `net.Dialer.DialContext("tcp4", …)` with `LocalAddr` → Winsock TCP connect, error errnos | `diagnostics.TestTCP` |
| PowerShell + NetSecurity | `Get-NetFirewallProfile`, `Get-NetFirewallRule`, `Remove-NetFirewallRule`, `New-NetFirewallRule`, `Get-NetFirewallApplicationFilter`, `Get-NetFirewallInterfaceFilter` against `-PolicyStore ActiveStore` | `appfilter/ps.go` |

No WinINet/WinHTTP/WLAN API, WFP user-mode callout engine, NDIS IOCTL, named-pipe VPN client API, or Remote Desktop/PowerShell remoting is used. Windows Firewall itself is the enforcement mechanism for app policies; LocalFlow only drives its built-in NetSecurity cmdlets in the runtime ActiveStore.

### 13.2 Services, drivers, and OS components

- **Installed by LocalFlow:** none. No Windows service, no kernel driver, no WFP callout driver, no DLL injection, no scheduled task, no proxy, no background broker, no network listener, no custom firewall rule outside its ActiveStore group.
- **Required/consumed OS components:** IP Helper API (`iphlpapi.dll`), TCP/IP stack/routing table, Windows Firewall/Base Filtering Engine and its `ActiveStore` (NetSecurity), Windows PowerShell 5.1+ with `NetSecurity`, COM Shell Link, Shell/GDI for icons, user32 message box, current-user registry hives, Fyne/GLFW/OpenGL subsystem via CGO. The process uses the user's elevated admin token for routes and PowerShell.
- **VPN products:** only observed as adapters and process names; LocalFlow never calls their APIs, edits their config, stops/starts their services, or reads credentials.
- **Build-time only:** Go 1.27.5+, MinGW-w64 GCC/windres with CGO, Fyne/GLFW/OpenGL C dependencies, Windows amd64 SDK headers/libraries.

### 13.3 Permissions and privileges

- **Administrator/elevated token:** mandatory for the entire process and inherited by the hidden PowerShell helper. Required to create/update/delete IPv4 routes and to create/remove `ActiveStore` firewall rules. The app uses UAC `runas` each launch; declining UAC exits 1223.
- **Standard-user actions not used as a mode:** HKCU Run writes and `%LOCALAPPDATA%` writes technically need no admin, but the single-mode launcher runs them elevated. `IsUserAnAdmin` and the engine's defense-in-depth check are the only runtime privilege tests.
- **Process image reads:** `PROCESS_QUERY_LIMITED_INFORMATION`; protected processes may be skipped.
- **Firewall state:** requires that all ActiveStore firewall profiles are enabled. LocalFlow does not enable them and refuses enforcement when any is disabled.
- **No special VPN network capability / driver signing / SeLoadDriverPrivilege:** not requested or used.

## 14. Error handling, diagnostics, limitations, and security

### 14.1 Error-handling patterns

- **Fail closed where claims matter:** UAC declined → exit 1223, nothing runs. Config/rules/app_rules invalid JSON → engine creation fails → startup error. Route conflicts/failures → `BLOCKED_OR_FAILED` with friendly reason. PowerShell apply fails, verify fails, profile disabled, or admin unavailable → filters cleared/not claimed, all filtered apps blocked/unverified. Verify failure triggers a cleanup `Apply(nil)` attempt.
- **Defense in depth:** even though the launcher refuses standard mode, `reconcileAppFiltersLocked` checks `adminFn()` before calling PowerShell. `Engine.IsAdmin` is checked again for summary and cleanup. Command-line execution is hidden/non-interactive with encoded script; JSON payload is passed via stdin, not interpolated into command-line source.
- **User-facing errors:** `routeErrorText` translates access denied/code 5 into an Elevated Administrator Mode explanation and code 5010 into a concurrent-route explanation; UI shows danger banners/toasts and rule detail text; CLI text/JSON includes errors and exit code 2 for command failures; completed diagnostics still return 0 with an `outcome`.
- **Discovery failures:** `network.Discover` returns partial snapshot `{Error}` on enumeration failure; engine logs, stores `Snapshot.Error`, UI shows red discovery banners and no false success; rules become blocked due no adapter. `vpn.Detect` ignores process enumeration errors. App icon/scan source failures degrade to warnings/generic icons.
- **Timeouts/blocking:** filter apply/verify each 30 s; cleanup 15 s; rule diagnostics 1500 ms timeout; manual test/diagnose 2 s; gateway ICMP capped at 900 ms. All reconciliation and mutations are serialized by `opMu`; active pass may take multiple seconds due to probes and PowerShell.
- **Rollback:** store mutations roll back in-memory slices on write failure; import attempts rollback of files; settings autostart failure rolls back setting. Export file writing is not atomic. Route/startup changes are not transactional across rules; each rule is handled independently.
- **No panic recovery middleware:** errors are returned/logged; unexpected runtime panics rely on Go defaults.

### 14.2 Known limitations (implementation facts)

1. **Third-party VPN kill switches/WFP filters cannot be bypassed.** LocalFlow only verifies the route and honestly reports a local-filter block. Some VPNs may change/delete routes concurrently; monitor repairs on the next pass, so a racing client may win temporarily.
2. **No VPN ownership/control.** LocalFlow does not know or control a VPN's internal routes, split-tunnel policy, DNS policy, or per-app settings. It only sees adapters and selected routes.
3. **VPN/adapter detection is heuristic and Windows-specific.** Provider names depend on adapter keyword matching; virtual adapters with default routes can be false positives; unrecognized VPNs can look physical or generic; running processes do not imply connection.
4. **Wi-Fi details are absent.** No SSID/BSSID, radio state, signal, channel, band, link speed, DHCP lease, or Wi-Fi Direct handling; only NDIS interface type/classification and IP/route data.
5. **IPv4-only routing and diagnostics.** Single host addresses only; no CIDR/range/port-scoped IP policies, IPv6 routes, multicast/broadcast, LocalSend/discovery work, or DNS policy. `THROUGH_VPN` for IP rules is planned, not enforced. TCP probe is optional and port-specific; ICMP may be blocked by devices.
6. **App policies are block-only and path-scoped.** No socket binding/redirection into VPN/Wi-Fi; genuine `WI-FI_ONLY` bypass under a full-tunnel default-owning VPN is unsupported and reported blocked; helper/child processes with different executable paths and services are not covered automatically; DNS follows app's executable scope only; ICMP/other protocols are not claimed. Verification reads back only name/enabled/direction/action/program/interface alias (not profile/protocol).
7. **App filter state is runtime-only and global.** It is not persisted, can remain after a crash/kill, and a single apply/verify failure blocks all filtered apps' statuses until a later pass succeeds. Live elevated apply/readback/cleanup and real-traffic behavior are not validated in the recorded test session (see §16).
8. **No service/always-on broker.** Start with Windows requires UAC approval at sign-in; declining restores nothing; CLI one-shot commands leave filters but stop monitoring; there is no single-instance guard; two elevated instances could both reconcile, with ownership/desired-state logic mitigating but not eliminating races.
9. **Build/UI constraints.** Fyne/CGO + MinGW is required; root/UI packages cannot be tested without CGO; Windows 11 was untested in the recorded verification (Windows 10 22H2 only); UI is a fixed desktop layout and not adaptive for small windows or accessibility scaling beyond Fyne defaults. No crash reporter/analytics/auto-update exists.
10. **Icon cache wording:** only in-memory icon caches are implemented, not persistent disk icons.
11. **No explicit protocol parameter on firewall rules:** the README's guarantee is limited to IPv4/IPv6 TCP/UDP; because the script omits `-Protocol`, exact handling of ICMP/other protocols should be confirmed by traffic testing before making stronger claims.

### 14.3 Security notes and residual risks

- **Explicit consent:** every launch requires UAC. No self-elevation background trigger, scheduled task, service, or saved credentials. `asInvoker` manifest + explicit `ShellExecuteW("runas")`; the launcher never runs with standard privileges by design.
- **Least persistence:** routes and firewall rules are runtime-only; ownership state makes LocalFlow delete only routes matching its own recorded interface/next-hop identity; app filters are only in the `LocalFlow App Policy` ActiveStore group; profile settings and existing firewall rules are untouched. No boot-persistent route entries.
- **PowerShell hardening:** fixed script is embedded at build time, passed as UTF-16LE base64 `-EncodedCommand`; child is hidden; payload uses JSON/base64 over stdin so app names/paths are not concatenated into script text; `$ErrorActionPreference='Stop'`; context timeout kills runaway helper. Residual risk remains: elevated child process, environment/PATH resolution only if the expected system path is missing, and PowerShell module availability. The payload includes arbitrary app display names/descriptions in rule DisplayName/Description; script uses typed `[string]` casts and cmdlet parameters rather than string-built commands.
- **App identity is path-based, not signature-based.** A user/attacker who can replace an executable at the approved path (or an app that updates in place) runs under that path's policy. Baseline size/mtime is a review warning, not tamper-proof attestation. The app warns on changes and asks for approval, but changed files remain enforced while warning.
- **Critical-system protection is a denylist only.** LocalFlow refuses its own executables and a fixed list of core Windows process names; it does not prevent selecting other system binaries, services, or security software. Firewall rules only block egress on interfaces; they do not grant privilege. Users should verify the displayed path before enabling a rule.
- **Privilege boundary:** both route operations and PowerShell firewall helper run as administrator. Any local process able to modify LocalFlow's data directory, config, or writable executable path could influence elevated behavior; default `%LOCALAPPDATA%` ACLs and Program Files installation are the practical protections. There is no code signing/update verification in this source tree.
- **No secrets, but sensitive metadata:** config/rules/app_rules and logs contain local paths, IP addresses, interface names, and activity; export files should be handled accordingly. Logs do not include VPN credentials because none are read.
- **Network exposure:** LocalFlow opens no listening sockets. Its TCP probes are outbound connections to user-specified destinations; ICMP/gateway probes are outbound. JSON CLI output may include paths/routes; use `localflow-cli.exe` in trusted shells.
- **Cleanup caveat:** a hard crash/power loss before `Engine.Stop` can leave ActiveStore filter rules from LocalFlow's group; the next elevated LocalFlow apply pass replaces/removes group rules, and the backend only removes rules in its own group. Signing out/shutting down Windows normally clears ActiveStore runtime state.

## 15. Important source files and functions

| File | Important symbols | Responsibility |
|---|---|---|
| `main.go` | `main`, `run`, `quoteWindowsArgs`, `quoteWindowsArg`, `runDiagnose`, `runReapply`, `runAppsScan`, `cliAppAdd/Set/Remove/Enabled/Approve/List`, `resolveAppTarget`, `emitAppState`, `cliReport`, `cliAppOutput` | Elevation-first entry; flags/CLI output; constructing engine; stop mode. |
| `main_test.go` | `TestQuoteWindowsArgs` | Windows command-line quoting tests. |
| `internal/config/config.go` | constants (`AppName`, `AppVersion`, policies, `maxAppRules`), `Settings`, `DefaultSettings`, `normalize`, `Rule`, `AppRule`, `OwnedRoute`, `Store`, `DataDir`, `Open`, `UpdateSettings`, rule/app-rule CRUD, `SetAppRulePolicy`, `AcceptAppFile`, `sanitizeRules`, `sanitizeAppRules`, `NormalizeIP`, `NormalizeAppPath`, `ValidAppPolicy`, `ExportBundle`, `ImportBundle`, `writeLocked`, `newID` | All persistence, validation, sanitization, bundle import/export, atomic writes. |
| `internal/logging/logging.go` | `Level`, `ParseLevel`, `Logger`, `New`, `log`, `rotateLocked`, `Entries`, `Close` | 2 MiB rotation + 300-entry memory ring. |
| `internal/network/winapi.go` | native struct mirrors, `enumerateAdapters`, `listForwardRows`, `addForwardRow`, `setForwardRow`, `deleteForwardRow`, `newForwardRow`, `bestRouteFor`, `bestInterfaceFor`, `IsAdmin`, `Elevate`, `ShowError` | IP Helper/Shell/UAC bindings. |
| `internal/network/adapters.go` | `Adapter`, `Route`, `Snapshot`, `vpnKeywords`, `virtualKeywords`, `classifyAdapter`, `rowToRoute`, `Discover`, `PrimaryIPv4`, `Contains`, `TotalMetric`, `IfTypeName`, `SelectAdapterFor`, `NextHopFor`, `HostRoutes`, `RouteInterfaceName` | Adapter/route discovery, classification, snapshot selection logic. |
| `internal/network/routeops.go` | `HostRoutes`, `BestRoute`, `BestInterface`, `InstallHostRoute`, `ReplaceHostRoute`, `RemoveRoute` | Native route table operations. |
| `internal/network/notify.go` | `Notifier`, `NewNotifier`, `Events`, `Close`, `InterfaceCount` | Interface/route notifications. |
| `internal/routes/manager.go` | `HostRouteMetric` (`hostRouteMetric=1`), `Outcome`, `Manager`, `NewManager`, `saveLocked`, `Owned`, `Ensure`, `Remove`, `CleanupOrphans` | Ownership-safe host route lifecycle. |
| `internal/vpn/detect.go` | `Provider`, `Providers`, `Interface`, `Detection`, `Detect`, `providerForAdapter`, `KnownProcesses`, `runningProcesses` | VPN-like interface/provider/process heuristics. |
| `internal/diagnostics/diagnostics.go` | `TCPResult`, `ICMPResult`, `Report`, failure/layer constants, `LayerLabel`, `Expected`, `nextHopAcceptable`, `HostRouteState`, `Run`, `evaluateReachability`, `filterEvidence`, `finalizeDiagnosis`, `TestTCP`, `classifyDialError`, `Ping`, `PingFrom`, `classifyIcmpError`, `VPNContext`, `PolicySupported` | Route verification, probes, error/failure attribution, status inputs. |
| `internal/apps/apps.go` | `Entry`, `Process`, `criticalExecutables`, `IsCriticalExecutable`, `ValidateExecutablePath`, `expandEnvVars`, `collector`, `Scan`, `scanUninstallRegistry`, `readUninstallEntry`, `parseIconPath/Executable`, `parseCommandExecutable`, `scanAppPaths`, `findBestExe`, `RunningProcesses`, `processImagePath`, `RunningProcessCounts`, `CountForPath` | Installed app discovery, executable safety, running counts. |
| `internal/apps/shortcut.go` | `resolveShortcut`, `comCall`, `hresultFailed`, `scanStartMenu`, `skipShortcutName` | COM `.lnk` resolution and Start Menu scan. |
| `internal/apps/icon.go` | `IconPNG`, `extractIconPNG`, `iconCache` | Shell icon extraction to in-memory PNG cache. |
| `internal/appfilter/appfilter.go` | `GroupName` (`LocalFlow App Policy`), `FilterRule`, `ActualRule`, `Backend`, `ComputeDesired`, `ruleName`, `VerifyActual`, `sameWindowsPath`, `Adapter`, `AppInput` | Desired firewall rule computation and read-back verification. |
| `internal/appfilter/ps.go` | `PowerShellBackend`, `NewPowerShellBackend`, `Apply`, `decodeActual`, `powershellPath`, `psScript`, `encodedScript` | Hidden PowerShell ActiveStore backend. |
| `internal/monitor/monitor.go` | `Monitor`, `Start`, `Stop` | Notification debounce + periodic fallback loop. |
| `internal/engine/engine.go` | status constants, `RuleView`, `Summary`, `Activity`, `View`, `Engine`, `New`, `newWithFilter`, `Start`, `Stop`, `StopPreserveFilters`, `restartMonitor`, `Reconcile`, `classifyReport`, `reconcileLocked`, `trackEnvironment`, `AddRule`, `UpdateRule`, `DeleteRule`, `SetRuleEnabled`, `ForceReapply`, `TestRule`, `Diagnose`, `UpdateSettings`, `ExportFile`, `ImportFile` | Orchestration, IP-rule lifecycle, status/summary, diagnostics integration, settings/import/export. |
| `internal/engine/app_rules.go` | `AppRuleView`, `AppSummary`, `DiscoveredApp`, `inspectAppFile`, `buildFilterAdapters`, `detectActiveVPN`, `fingerprintRules`, `reconcileAppFiltersLocked`, `cleanupAppFiltersLocked`, `AddAppRule`, `UpdateAppRule`, `DeleteAppRule`, `SetAppRuleEnabled`, `SetAppRulePolicy`, `ApproveAppFile`, `DiscoverApps` | App policy sync/state machine, CRUD, file baseline, filter cleanup, app discovery annotation. |
| `internal/engine/autostart.go` | `SetAutoStart`, `AutoStartEnabled`, `AutoStartCommand` | HKCU Run integration. |
| `internal/ui/theme.go` | palette vars, `lfTheme`, `newTheme`, `Color`, `Font`, `Size` | Dark theme, tokens, Segoe UI/Consolas loading with Fyne fallback. |
| `internal/ui/app.go` | `navDefs`, `Run`, `buildShell`, `setupTray`, `onClose`, `selectPage`, `tickLoop`, `applyView`, `updateSidebar`, `showToast`, `runAction` | Shell, navigation, tray, refresh loop, toasts, sidebar status. |
| `internal/ui/widgets.go` | `inset`, `tLabel`, `monoText`, `caption`, `card`, `stackCard`, `tintedCard`, `makeBadge`, `statusColors`, `statusBadge`, `banner`, `kv`, `divider`, `sectionTitle`, `navItem`, `statCard`, `emptyState`, `ruleSummary` | Reusable visual components. |
| `internal/ui/dashboard.go` | `newDashboardPage`, `refresh` | Dashboard stats/cards/activity. |
| `internal/ui/rules.go` | `newRulesPage`, `ruleCard`, `confirmDelete`, `reachabilitySummary`, `reportHeadline`, `policyBadge` | IP Rules page. |
| `internal/ui/apps.go` | `newAppsPage`, `scan`, `managedCard`, `installedRow`, `showAppDialog`, `confirmRemove`, policy options/badges, icon resource cache | App Selection page and dialogs. |
| `internal/ui/adapters.go` | `newAdaptersPage`, `refresh`, `adapterCard` | Network Adapters page. |
| `internal/ui/vpn.go` | `newVPNPage`, `refresh`, `vpnCard` | VPN Detection page. |
| `internal/ui/diagnostics.go` | `newDiagnosticsPage`, `run`, `reportObjects`, `verdictCard` | Diagnostics page. |
| `internal/ui/settings.go` | `newSettingsPage`, `refresh`, export/import dialogs, `openFolder` | Settings page. |
| `internal/ui/dialogs.go` | `showRuleDialog`, `confirmDialog`, `formField` | Add/Edit IP dialog and confirm modal. |
| `internal/ui/icons.go` | embedded icon, inline SVG logo and nav/status icons | Brand/icon resources. |
| `internal/ui/assets/icon.png`, `assets/icon.ico`, `resources/localflow.rc`, `tools/genicon/main.go` | icon assets, PE resource/version, generator | Build/branding resources. |
| `build.ps1`, `build.bat`, `Local Flow Dev.bat`, `scripts/run-elevated.ps1` | build/test/resource pipeline; elevated dev launcher; elevated CLI wrapper | Tooling (not runtime core). |
| `README.md`, `examples\*.json` | feature/verification/limitations documentation and example configs | Product reference; where README and code differ, this document notes the nuance. |

## 16. Verification status and test gaps

### 16.1 Automated tests and source review

- Backend test packages present: `internal/config`, `internal/network`, `internal/vpn`, `internal/diagnostics`, `internal/engine`, `internal/apps`, `internal/appfilter` (plus `main_test.go` for argument quoting). `internal/routes`, `internal/logging`, and `internal/monitor` have no test files. Coverage includes IP validation/normalization, CRUD/atomic persistence/duplicate/corrupt files/bundle import/export, adapter classification/selection/next hop, VPN provider/process heuristics, next-hop acceptance, real loopback TCP/source-bind failure, Winsock/ICMP classification, failure-layer attribution, report-to-status mapping, app discovery/path validation/scan/running counts/icon extraction, firewall rule computation/dedupe/limits/verification and PowerShell encoding, and engine app-policy statuses with a fake filter backend (full-tunnel active/inactive/reconnect, VPN active not default, apply/verify failures/retry, standard-user fail-closed, `WI-FI_ONLY` without VPN needing no filter, changed/missing/no-baseline executables, cleanup, add validation, persistence across restart, discovery annotation).
- During source inspection for this document, `go test` on the internal backend packages passed (`appfilter`, `apps`, `config`, `diagnostics`, `engine`, `network`, `vpn`; `logging`, `routes`, `monitor` have no tests; `tools/genicon` no tests). Root `localflow` and `internal/ui` could not be compiled in that shell because CGO/GL headers/toolchain were not enabled (`go-gl/gl` build constraints); this is an environment limitation, not a test failure. The README records a full verified build/test run on the project's configured Go 1.27.5 + MinGW-w64 GCC 16.2.0 setup.

### 16.2 Documented live verification from README (2026-12-18)

- `go vet ./...` clean; ten test packages pass in the project's verified build environment; Windows ABI struct size/offset check with MinGW headers passed; PE resource inspection showed seven icon sizes, version info and one manifest; `localflow-cli.exe --version` printed `LocalFlow 1.0.0`.
- Test machine: Windows 10 Pro 22H2 build 19045 x64, 1920×1080; physical Wi-Fi Intel Dual Band Wireless-AC 3165, ifIndex 17, `192.168.0.110/24`, gateway `192.168.0.1`; WireGuard 1.1.1 tunnel `client_00036` ifIndex 45 `10.0.0.37/24` with on-link default route and kill-switch filtering; pre-existing external `/32` `192.168.0.104` via `192.168.0.1` left untouched.
- Non-elevated installed-app discovery found 111 apps with 0 warnings in ~1.0 s; process counts grouped 40 image paths in ~11.5 ms; validation/duplicate/policy errors behaved as coded; edit/enable/disable/remove/approve and standard-user fail-closed defenses were observed. These CLI checks were against a pre-single-mode build and isolated `%LOCALAPPDATA%`, so they validate backend logic rather than current UAC launcher behavior.
- PowerShell backend as non-elevated returned `Access is denied.` in ~1.3–2.6 s; ActiveStore profiles reported Domain/Private/Public enabled with default outbound Allow; persistent store showed DefaultOutboundAction NotConfigured; LocalFlow never writes profile settings.
- Live diagnostics under WireGuard: `192.168.0.104:8096` had a pre-existing Wi-Fi `/32` verified by best route, source-bound and unbound TCP failed with WSAEACCES 10013, ICMP and gateway control ping failed, classified `permission_denied` / `local_filter` / `BLOCKED_OR_FAILED` consistently in CLI JSON, GUI Diagnostics, and IP rule card. Without a `/32`, `192.168.0.105` was not route-verified/blocked. With a local listener on `192.168.0.110:18097` while VPN connected, TCP connected in 2 ms (source `192.168.0.110`) and ICMP replied 0 ms → `CONNECTIVITY_VERIFIED`. After VPN reconnect, route verified true with local-filter attribution; logs recorded VPN connect/disconnect.
- GUI pages, dark theme, window 1336×919, App Selection scan/paging/search/policy/edit/enable/disable/remove dialogs, add-IP validation, tray-close behavior, and the elevated dev launcher were exercised as described in README. The in-app UAC restart button was removed after earlier testing; only single-mode launch exists now.

### 16.3 Explicitly NOT TESTED live in the recorded session

- Live **elevated** application of LocalFlow ActiveStore firewall filters, read-back, and removal on quit. The PowerShell backend was exercised live only on its non-elevated `Access is denied` path and by unit tests for encoding/constraints; engine app-policy logic uses a fake backend in unit tests.
- Actual browser-through-VPN vs another app on Wi-Fi while VPN is connected (outgoing interface and public IP). The code fails closed and reports `BLOCKED_OR_FAILED` for `WI-FI_ONLY` under a full-tunnel default-owning VPN; genuine per-app bypass is not claimed.
- App-filter re-application on VPN disconnect/reconnect and persistence across restart with real Windows Firewall (covered by engine tests with fake backend and non-elevated CLI persistence of `app_rules.json`).
- Real-traffic DNS and IPv4/IPv6 behavior of app filters; no packet capture was run.
- Real-traffic child-process coverage (same-path child processes are covered by Windows Firewall program scope in principle; differently named helpers/services are explicitly not covered).
- Simultaneous elevated app-filter + IP-exclusion traffic testing.
- A live elevated LocalFlow-owned route create/verify/update/delete cycle and post-reboot `state.json` cleanup (unit-tested; live elevation not exercised in that session).
- Gateway-change/DHCP-renewal auto-recovery, conflict with a non-owned `/32` on another interface, Windows 11, tray menu actions, and export/import dialogs via the GUI (unit-tested or UI-rendered; live scripted flow not tested).
- Automatic post-login re-application with “Start with Windows” and no manual elevated restart (not implemented as a service; requires UAC approval at sign-in).

### 16.4 Open engineering questions for the Windows codebase

These are not answered by the source and should be decided by product/engineering rather than assumed by an Android port: whether to add an elevated service/broker (and if so how to secure IPC), explicit `-Protocol` and address-family firewall scoping, single-instance enforcement, a persistent icon cache, whether changed-executable baselines should block instead of warn, whether to add IPv6 route support, DNS policy, subnet/range rules, and whether `LocalFlow` should ever integrate an actual VPN tunnel (it currently does not; Android per-app routing raises a similar upstream-tunnel product question).

## 17. Handover invariants for the Android implementation

The Android app is a **separate native implementation** and is specified in `ANDROID_DEVELOPMENT_GUIDE.md` in this folder. It must not assume Windows APIs exist on Android. In particular:

1. **Honesty is product behavior.** Never show a success/verified state without evidence. A status such as `BLOCKED_OR_FAILED` is a first-class, detailed result, not an error to hide. Distinguish “configured”, “route applied”, “verified”, “disabled”, “planned”, and “blocked”.
2. **Keep the product name, vocabulary, and status strings.** `LocalFlow`, `IP Rules`, `App Selection`, `VPN Detection`, `Network Adapters`, `Diagnostics`, `Settings`, `Dashboard`, policies `BYPASS_VPN` / `THROUGH_VPN` / `WI-FI_ONLY` / `DEFAULT`, UI labels `THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT`, and statuses `DISABLED`, `CONFIGURED`, `ROUTE_APPLIED`, `ROUTE_VERIFIED` (model), `CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `PLANNED` are shared product language. Where Android cannot reproduce a state, use the existing status plus an explicit Android-specific detail instead of inventing a false success.
3. **No universal VPN bypass or kill-switch bypass.** On Windows LocalFlow only owns `/32` routes and its own temporary firewall group. On Android an ordinary app cannot take over a third-party VPN's routing; the Android guide explains what `VpnService` can and cannot do.
4. **Runtime state vs persisted configuration stay separate.** Persist settings and rule definitions; never persist a claimed live enforcement result as truth. Derive status live from current capabilities and mark unsupported/disabled features explicitly.
5. **Brand identity is shared; platform architecture is not.** Use the palette, logo, line-icon style, typography hierarchy, card/badge/status language, and dark premium network-console feel from `internal/ui/theme.go`, `widgets.go`, `icons.go`, and `tools/genicon/main.go`, but implement Android with native Kotlin/Android APIs and touch patterns.
6. **The Android document is authoritative for Android.** It marks every Android feature as planned/blueprint, identifies what needs `VpnService`/special permissions, what is impossible for an ordinary app, and lists unresolved product decisions (especially whether LocalFlow Android should include its own upstream VPN tunnel for per-app IP routing).



# LocalFlow Android — Development Guide and Technical Blueprint

> **Implementation addendum (2026-12-20):** The Android project now exists in this repository
> and the blueprint below has been implemented through the documented networking/VPN phases.
> Where this blueprint describes a proposal or "planned" capability, the current verified status
> is recorded in [`README.md`](./README.md), [`docs/REQUIREMENTS_CHECKLIST.md`](./docs/REQUIREMENTS_CHECKLIST.md),
> [`docs/VPN_ARCHITECTURE.md`](./docs/VPN_ARCHITECTURE.md), [`DEVELOPMENT_LOG.md`](./DEVELOPMENT_LOG.md),
> and ADRs 0001–0010. Key deltas from the original proposal:
> - **Monitor Mode** remains the default and never starts a VPN service.
> - **LocalFlow VPN Mode** is implemented using the official Apache-2.0 WireGuard Android tunnel
>   library (`com.wireguard.android:tunnel:1.0.20260102`, `GoBackend`), with user-supplied
>   WireGuard profiles encrypted at rest via Android Keystore AES-GCM and explicit user
>   confirmation plus the `VpnService.prepare()` system consent dialog. Connecting replaces any
>   existing VPN; LocalFlow never silently stops another VPN. The library owns
>   `GoBackend$VpnService` (`BIND_VPN_SERVICE`, `exported=false`); no new manifest permission was
>   added and the library's service is not a foreground service (no LocalFlow foreground
>   notification/keep-alive is claimed).
> - **Per-app VPN inclusion/exclusion** (`THROUGH_VPN` / `BYPASS_VPN`) is enforced by Android's
>   single allowed-or-disallowed interface list for LocalFlow's own tunnel. `ENFORCED` means
>   interface-plan membership, never per-app packet capture.
> - **Per-app Wi-Fi/cellular transport selection** remains NOT SUPPORTED; the network dimension
>   stays independent and yields `PARTIALLY_SUPPORTED` when combined with enforced VPN routing.
> - **IP-rule destination exclusions** inside LocalFlow VPN remain NOT SUPPORTED because
>   `GoBackend` exposes no `excludeRoute()` hook.
> - **Always-on/lockdown flags** are readable from the running backend while LocalFlow's own
>   VPN service is active and are nullable/unobservable otherwise.
> - Real-device install/launch/Logcat/packet verification is **BLOCKED** in this environment
>   (no `adb`, device, or emulator); JVM tests, lint, and Debug APK build are recorded in
>   `DEVELOPMENT_LOG.md`.
>

> **Status of this document:** Technical blueprint and handover specification for a **new** LocalFlow Android application. As of 2026-12-18 there is **no Android source code, Gradle project, or APK** in `D:\Project\LocalFlow`; everything described for Android is **planned** unless explicitly labeled as an Android platform fact. The existing product is the Windows Go/Fyne application documented in [`BACKEND_AND_NETWORKING.md`](./BACKEND_AND_NETWORKING.md) (referred to below as the *Windows reference*).

| Item | Proposed / required value |
|---|---|
| Product | **LocalFlow** for Android — same brand, terminology, statuses and design language as LocalFlow Windows |
| Primary language | **Kotlin**, with Java interoperability where needed |
| UI toolkit | Jetpack Compose + Material 3, single-activity, dark brand theme |
| Architecture | MVVM + unidirectional data flow, layered modules, Kotlin Coroutines/Flow |
| SDK | `compileSdk = 36`, `targetSdk = 36` (Android 16); recommended `minSdk = 29` (Android 10) with API guards for 33+ features |
| Package proposal | `com.localflow.android` (verify domain ownership before publishing) |
| App ID / product version | Keep product version aligned with Windows (`1.0.0` for first release); Android `versionCode` managed separately |
| Networking modes | **Monitor Mode** (no `VpnService`, observation/diagnostics only) and optional **LocalFlow VPN Mode** (`VpnService`, sole VPN slot, requires a real upstream tunnel; design below) |
| Required native privileges | **No root, no privileged system app, no shell hacks.** VPN Mode requires user consent through `VpnService.prepare()` and a foreground service. Monitor Mode requires only normal permissions |

> **Android platform facts used throughout.** These are from the public Android SDK documentation (Android Developers) and are constraints of the platform, not LocalFlow choices:
> - There is only **one active VPN connection per user/profile**; establishing a new one deactivates the existing interface. `VpnService.prepare()` returns a consent `Intent` or `null`, and only one app can be the currently prepared VPN service. ([VpnService](https://developer.android.com/reference/android/net/VpnService), [VPN guide](https://developer.android.com/develop/connectivity/vpn))
> - A `VpnService.Builder` may use **either** `addAllowedApplication()` **or** `addDisallowedApplication()`, **not both**. Allowed/disallowed lists must be set before `establish()`; changing them requires re-establishing the interface. ([VpnService.Builder](https://developer.android.com/reference/android/net/VpnService.Builder))
> - An app can detect the active network's `TRANSPORT_VPN` capability and observe non-VPN networks, but public APIs do **not** let an ordinary app read or modify another VPN app's routes, allowed-app list, split-tunnel rules, kill switch, or provider identity. `NetworkCapabilities.getOwnerUid()` is populated only for the network owner. ([NetworkCapabilities](https://developer.android.com/reference/android/net/NetworkCapabilities))
> - Android 16 (`targetSdk = 36`) enforces edge-to-edge (no opt-out), enables predictive back by default, ignores orientation/resizability/aspect-ratio restrictions on displays with smallest width ≥ 600dp, and deprecates `elegantTextHeight`. ([Android 16 behavior changes](https://developer.android.com/about/versions/16/behavior-changes-16))
> - Continuous foreground work is restricted: Android 14+ requires a declared foreground service type and permission; `dataSync` has a 6-hour-in-24-hour limit on Android 15+; `systemExempted` is reserved for specific categories including VPN apps configured in system VPN settings. ([FGS types](https://developer.android.com/develop/background-work/services/fgs/service-types), [FGS timeouts](https://developer.android.com/develop/background-work/services/fgs/timeout), [Android 15 changes](https://developer.android.com/about/versions/15/behavior-changes-15))

---

## 0. Executive summary and non-negotiable platform facts

### 0.1 What LocalFlow must feel like on Android

LocalFlow Android is not a generic VPN client skinned blue, and it is not a Windows route-table utility forced into touch widgets. It is the Android edition of one product:

- **Name and voice:** LocalFlow, “Direct LAN routing”, “VPN-Independent Local Network Manager”, “VPN-independent direct routes to your local network.”
- **Core concepts:** *IP Rules* (IPv4 exclusions), *App Selection* (per-application policies), *VPN Detection*, *Network Adapters*, *Diagnostics*, *Settings*, *Dashboard*.
- **Policy vocabulary:** `THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT`; stored values `THROUGH_VPN`, `WI-FI_ONLY`, `DEFAULT`; IP-rule policies `BYPASS_VPN` and `THROUGH_VPN`.
- **Status honesty:** `DISABLED`, `CONFIGURED`, `ROUTE_APPLIED`, `ROUTE_VERIFIED` (model-only/reserved), `CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `PLANNED`. Never display a success/verified state without a real capability and a real test behind it. When Android cannot enforce or cannot observe something, say so in the rule/app detail and keep the honest status.
- **Visual identity:** premium dark network console; deep navy-black canvas, layered slate panels, thin blue-slate borders, electric blue/cyan accents, semantic green/amber/red/purple status colors, compact uppercase section labels, clear face-weight hierarchy, rounded 12dp cards, 6dp status badges, line icons with 24-unit geometry and rounded caps/joins, and the gradient rounded-square S-curve LocalFlow mark.

### 0.2 Hard Android constraints (do not design around them as if they do not exist)

1. **Third-party VPNs cannot be overridden by an ordinary LocalFlow app.** If a third-party VPN is active, LocalFlow can report that the default network has `TRANSPORT_VPN`, inspect public `NetworkCapabilities`/`LinkProperties`, and run its own sockets bound to a non-VPN network. It **cannot** install `/32` routes that override the third-party VPN, cannot put another app on Wi-Fi while that VPN owns its traffic, cannot read the VPN's allowed-app list, and cannot force the VPN to keep LAN traffic direct. This must be visible in the Android UI and in every per-app policy state.
2. **`VpnService` makes LocalFlow the VPN, not a sidecar to another VPN.** When LocalFlow establishes its TUN interface, Android deactivates the previous VPN interface. LocalFlow then controls routing only through the routes/DNS/allowed-app/disallowed-app settings passed to its `Builder` and through how it processes raw IP packets from the TUN file descriptor. It cannot pass traffic through an already-running third-party VPN; it needs its own real upstream tunnel to carry traffic. A `VpnService` that only creates a TUN and drops packets is not a working VPN and must not be shipped as one.
3. **Per-app VPN selection is native only relative to LocalFlow's own `VpnService`.** `addDisallowedApplication()` can make chosen apps bypass LocalFlow's tunnel and use underlying Wi-Fi/cellular; `addAllowedApplication()` can make only chosen apps use LocalFlow's tunnel. Neither call affects a third-party VPN.
4. **Fail-closed per-app blocking is not a general Android feature.** Without an active VPN, an ordinary app cannot firewall another app's egress per interface. Android's always-on VPN lockdown is a user/system setting tied to the selected VPN, not a per-app LocalFlow firewall. LocalFlow can refuse to leak while its own VPN service is running and has no upstream (by not forwarding packets), but if the user or system stops the VPN, allowed apps fall back to normal networking.
5. **Root is not part of the design.** No `su`, no shell `ip`/`iptables`/`ndc`, no hidden/non-SDK APIs, no privileged system signature. Rooted-device experiments are out of scope and would break Play/distribution and security expectations.
6. **No public raw-ICMP or system routing-table control for third-party traffic.** Diagnostics use real TCP connects through explicitly selected `Network`s; UDP can be a secondary send observation; ICMP echo and gateway control probing are not generally available like Windows `IcmpSendEcho2Ex`/`GetBestRoute2`.
7. **Monitor Mode is the safe default and the first shippable product.** LocalFlow VPN Mode is a later, optional phase gated on an explicit product decision about an upstream tunnel (see §6). Do not fake VPN Mode with a drop-only TUN.

### 0.3 Quick capability matrix

| Capability | Windows LocalFlow (actual) | Android Monitor Mode (no tunnel) | Android LocalFlow VPN Mode (sole VPN + own upstream) |
|---|---|---|---|
| Detect an active third-party VPN | Heuristic adapter/provider + processes + best interface | Yes: `TRANSPORT_VPN` on active/default network; no provider/owner identity | Only when LocalFlow is not the VPN; if LocalFlow VPN is active, third-party VPN cannot coexist |
| Identify VPN provider / client process | Heuristic keywords / Toolhelp process names | No | Own LocalFlow tunnel only; provider field shows “LocalFlow” |
| Keep `/32` LAN targets direct while a third-party VPN is connected | Yes: host routes pinned to physical adapter | **No** — cannot modify third-party VPN routing | **Not applicable to third-party VPN**; LocalFlow is the VPN and can only manage its own tunnel routes/allowed apps |
| View Wi-Fi / physical / cellular networks | Detailed NICs, gateway, metrics, MAC, ifIndex, LUID | Networks + transports + `LinkProperties` + limited Wi-Fi info; no raw route table, NIC metrics, MAC | Same as Monitor Mode plus LocalFlow VPN network |
| Add IP exclusion rules | Enforced `/32` route | Saved as watch/diagnostic targets; `CONFIGURED`, not enforced | Can apply excluded `/32` routes to LocalFlow's TUN via `excludeRoute` (API 33+) once upstream/tunnel exists; no third-party VPN bypass |
| Per-app `THROUGH VPN` | Block exact `.exe` on non-VPN interfaces; follow VPN default; fail-closed when VPN inactive | Not enforced; `CONFIGURED` (saved policy only) | Tunnel scope (all apps except disallowed, or allowlist-only variant); no per-app firewall; fail-closed only while LocalFlow VPN service runs without upstream |
| Per-app `WI-FI ONLY (BYPASS VPN)` | Blocks app on VPN interfaces; genuine bypass under full-tunnel VPN reports `BLOCKED_OR_FAILED` | Not enforced | Genuinely reproducible **relative to LocalFlow VPN**: `addDisallowedApplication` makes chosen apps use underlying network; cannot bypass a third-party VPN |
| Per-app `DEFAULT` | No LocalFlow filter; normal Windows/VPN routing | Saved; no effect | Follows LocalFlow VPN; in disallowed-list mode identical to `THROUGH_VPN` (both tunnel); in allowlist mode identical to `WI_FI_ONLY` (both bypass) |
| Background monitoring / recovery | Notifications + fallback poll; no service; UAC prompt at sign-in | Best-effort while process alive + WorkManager periodic snapshots; no indefinite FGS | Kept alive by VPN foreground service while tunnel active; notifications can reconnect upstream if allowed |
| Export/import configuration | JSON bundle with settings, IP rules, app rules | Yes: compatible JSON schema plus Android-only fields; export via Storage Access Framework | Same |
| Root/privileged access | Administrator/UAC required | None | None; user VPN consent + foreground service; no root |

### 0.4 Recommended build order

1. **Phase 0 — product/architecture spikes** (no user-facing promises): confirm package name, Play vs sideload distribution, package-visibility strategy, FGS behavior for a prototype `VpnService` on Android 16 and at least two OEMs, `excludeRoute` semantics, and whether LocalFlow Android will ever ship an upstream VPN tunnel. If the upstream answer is “no,” freeze the product as Monitor Mode + Diagnostics + config planning and do not build a TUN.
2. **Phases 1–4 — Monitor Mode application**: design system, config/persistence, network/VPN observation, Dashboard, Network Adapters/VPN Detection, IP Rules watch targets, App Selection metadata (no enforcement), Diagnostics, Settings, logs, export/import, tests.
3. **Phase 5 — LocalFlow VPN decision gate**: choose upstream tunnel engine (e.g., a maintained userspace WireGuard library or another vetted protocol/proxy architecture; not yet chosen). Only after a working, encrypted upstream data path and a fail-closed packet policy exist should `VpnService` be exposed in production.
4. **Phases 6–8 — LocalFlow VPN Mode**: `VpnService`, per-app allowed/disallowed lists, TUN route/exclusion management, lifecycle/always-on decision, DNS/IPv6 policy, battery/notification UX, release hardening.

---

## 1. Technology stack

### 1.1 Language, SDK, and toolchain

| Area | Recommendation | Notes |
|---|---|---|
| Primary language | **Kotlin** (current stable 2.x toolchain) | Coroutines, sealed classes/enums, Flow, Kotlin Serialization; idiomatic Android. |
| Java interoperability | **Java 17 source/target compatible**; Java where it adds value | Use Java for existing/vendor SDK integrations, generated interfaces, or low-level callback code if needed. New app code stays Kotlin. See §1.6. |
| IDE | **Android Studio** (current stable; e.g., Narwhal-or-newer generation) | Use SDK Manager for API 36 platform/build-tools, emulator images, and 16 KB page-size test images where available. |
| `compileSdk` | **36** | Compile against Android 16 APIs. |
| `targetSdk` | **36** | Opt into Android 16 behaviors: mandatory edge-to-edge, predictive back, adaptive large-screen rules, 16 KB page-size requirements for native code, etc. |
| `minSdk` | **29** (Android 10) recommended | Covers modern devices without carrying pre-2019 WebView/network/battery behavior. API 29 gives `NetworkCapabilities.getTransportInfo()`, `VpnService.Builder.setMetered()`, modern FGS/notification channels, and non-deprecated `LinkProperties` usage. API 33+ is required for `VpnService.Builder.excludeRoute(IpPrefix)` and `addRoute(IpPrefix)`; gate those features with `Build.VERSION.SDK_INT >= 33`. If product insists on IP exclusions inside LocalFlow VPN on all supported devices, consider `minSdk = 33` or declare API 29–32 as Monitor Mode-only; this is a product decision (§6). |
| Build system | Gradle Kotlin DSL, version catalog (`libs.versions.toml`) | Use current stable Android Gradle Plugin supporting API 36; do not copy old AGP/Compose versions from blog posts. |
| Java toolchain | Java 17 | Required by modern AGP; set `compileOptions` and Kotlin `jvmTarget` consistently. |
| Native code | Avoid initially | If an upstream tunnel library ships `.so` files, require 16 KB-aligned native libs (AGP 8.5.1+/NDK r28+ or vendor 16 KB builds) and test on 16 KB page-size devices. Pure Kotlin/Java apps already support 16 KB pages. |
| Package name | `com.localflow.android` (proposal) | Windows app ID is `com.localflow.desktop`; verify domain/package ownership and Play uniqueness before code generation. |

**SDK choice rationale.** `minSdk 29` keeps the modern `ConnectivityManager`/`NetworkCapabilities`/`VpnService` model available and avoids legacy `NetworkInfo` paths. Features that exist only on newer APIs must be capability-gated at runtime and described honestly in the UI rather than silently hidden: `excludeRoute(IpPrefix)` is API 33+; `WifiInfo` via `NetworkCapabilities.getTransportInfo()` is API 29+; notification runtime permission is API 33+; newer foreground-service restrictions matter on API 34/35/36 devices. A lower `minSdk` (26) is technically possible but adds legacy branches for FGS, notification channels, and network info without advancing the core design; a higher `minSdk` (33) simplifies IP-exclusion VPN routing. Choose one and record it in the README and UI “About” screen.

### 1.2 Architecture: MVVM + unidirectional data flow

Use **MVVM with unidirectional data flow (UDF)** and clear boundaries:

```text
┌──────────────────────────── UI layer (Compose) ─────────────────────────────┐
│ MainActivity / LocalFlowApp → LocalFlowNavHost → feature screens            │
│ Each screen has a ViewModel exposing immutable UiState via StateFlow          │
│ UI sends events (OnAddRule, OnRunDiagnostic, OnSelectPolicy, OnConnectVpn)   │
│ UI reads no Android networking APIs, no sockets, no VpnService directly.     │
└──────────────────────────────────┬──────────────────────────────────────────┘
                                   │ events / StateFlow
┌──────────────────────────── Domain layer (Kotlin) ──────────────────────────┐
│ Engine / use cases: Reconcile, IpRules, AppPolicies, NetworkObservation,     │
│ Diagnostics, VpnPolicyCompiler, StatusClassifier, ExportImport               │
│ Pure Kotlin models: IpRule, AppRule, Policy, RuleStatus, AppView, ViewState  │
└───────────────┬───────────────────────────────────┬─────────────────────────┘
                │                                   │
┌───────────────▼──────────── Data layer ───────────▼─────────────────────────┐
│ SettingsRepository (DataStore) · RulesRepository (Room) · LogRepository     │
│ BundleCodec (JSON) · AndroidNetworkDataSource (ConnectivityManager)          │
│ AndroidVpnDataSource · AppCatalogDataSource (PackageManager) · ProbeRunner   │
└───────────────┬───────────────────────────────────┬─────────────────────────┘
                │ platform APIs                     │ bound service / intents
┌───────────────▼────────────────────┐   ┌──────────▼──────────────────────────┐
│ Android framework: Connectivity,    │   │ LocalFlowVpnService : VpnService     │
│ PackageManager, WifiManager (opt),  │   │ (only in LocalFlow VPN Mode)          │
│ java.net sockets, Network.bindSocket│   │ Foreground notification, TUN, upstream│
└─────────────────────────────────────┘   └───────────────────────────────────────┘
```

Rules:

- **UI → ViewModel → Engine/use cases → repositories/data sources.** Composables never call `ConnectivityManager`, `VpnService`, `Socket`, or `PackageManager` directly in production.
- **Single source of truth:** an application-scoped `LocalFlowEngine` (injected via Hilt) owns the combined `StateFlow<EngineView>` and serializes commands through a `Mutex`/single-threaded dispatcher, mirroring the Windows `Engine.opMu` serialization concept. ViewModels map slices of `EngineView` into screen-specific `UiState` and forward user intents.
- **Runtime state is never persisted as truth.** `Settings`, `IpRule`, `AppRule` are stored; live network, status, diagnostics, VPN runtime, and tunnel state are derived from current platform state and engine observations.
- **Single app process, single Activity.** `LocalFlowVpnService` runs in the same process as the UI/engine (no `android:process`), so runtime state is shared through an injected singleton `VpnRuntime`/`Engine` with `StateFlow`. Control messages to the service are explicit `Intent` actions; persistent truth remains repositories/system state, not in-memory Binder state. If the process is recreated, the Application, Hilt container, engine, and service runtime rebuild cleanly from storage + system state.
- **Mode separation is explicit in the domain layer.** `OperatingMode { MONITOR, LOCALFLOW_VPN }` is a persisted user setting, but effective mode also depends on VPN consent/capability and runtime state. Status classifiers take the mode/capability as input; they never hard-code “Android behaves like Windows.”

### 1.3 Required libraries and dependencies

Use current stable versions resolved through the version catalog; exact versions are intentionally not frozen in this blueprint because the Android ecosystem and API 36 tooling move quickly. The table identifies the dependency, its role, and constraints.

| Dependency / API | Layer | Why it is needed | Notes / constraints |
|---|---|---|---|
| **Kotlin stdlib + Coroutines** (`kotlinx-coroutines-android`, `-core`) | all | Structured concurrency, Flow, `StateFlow`, dispatchers, timeouts | Never block main thread with sockets/diagnostics/DB. |
| **AndroidX Core KTX**, **Lifecycle Runtime/ViewModel/Compose** | app/UI | Lifecycle-aware state, `collectAsStateWithLifecycle`, ViewModel scoping | Use `repeatOnLifecycle` semantics through Compose lifecycle integration. |
| **Jetpack Compose** (`compose-bom`, `ui`, `foundation`, `material3`, `ui-tooling-preview`, `ui-test-junit4`) | UI | Declarative UI, Material 3 components, previews, UI tests | Single Activity; use `Scaffold`, insets, adaptive navigation components. |
| **Material 3 adaptive / window size class** (e.g., `material3-adaptive`, `androidx.window`) | UI | Compact/Medium/Expanded layouts, `NavigationSuiteScaffold`/`NavigationBar`/`NavigationRail`/`NavigationDrawer` choices | Do not hard-code phone orientation; respond to window size classes so Android 16 large-screen rules work. |
| **Navigation Compose** (type-safe routes) | UI | Destinations, back stack, deep links, predictive back | Use NavHost with route objects; no fragment navigation. |
| **Activity Compose** (`ComponentActivity`, `enableEdgeToEdge`) | app | Edge-to-edge host Activity | Handle insets in every screen/scaffold. |
| **Hilt** (`hilt-android`, `hilt-compiler`, `hilt-navigation-compose`) | app/DI | Application-scoped engine, repositories, dispatchers, service injection | `@HiltAndroidApp`, `@AndroidEntryPoint` on Activity and `VpnService`; alternative is manual `AppContainer` if minimizing build complexity, but Hilt is the default recommendation. |
| **Kotlin Serialization JSON** (`kotlinx-serialization-json`) | data/domain | Config schemas, export/import bundle, diagnostics report serialization, enum serial names | Use explicit `@SerialName` for product values (`BYPASS_VPN`, `THROUGH_VPN`, `WI-FI_ONLY`, status strings). |
| **DataStore Preferences** (or Proto DataStore) | data | Settings persistence, schema version/migration | Transactions/atomic writes built in; no SharedPreferences for new code. |
| **Room** (`room-runtime`, `room-ktx`, `room-compiler`) | data | IP rules, app rules, maybe activity/diagnostic history; queries and migrations | Store enums as strings, timestamps as epoch millis/ISO; never store runtime status. If team prefers JSON files, use a single serialized store with temp+fsync+atomic rename; Room is recommended for structured lists and UI observation. |
| **WorkManager** (`work-runtime-ktx`) | background | Periodic fallback snapshots/notifications in Monitor Mode, app-update baseline checks when app not running | Minimum periodic interval is ~15 minutes and inexact; not real-time. Use expedited where allowed; never promise Windows-style 30 s fallback in background. |
| **Android `ConnectivityManager`, `NetworkCapabilities`, `LinkProperties`, `Network`, `NetworkRequest`, `WifiManager`/`WifiInfo`** (platform) | data/platform | Network/VPN/transport observation, socket binding, capability info | `ACCESS_NETWORK_STATE`; see §3. |
| **Android `VpnService`, `VpnService.Builder`, `ParcelFileDescriptor`** (platform) | VPN mode | TUN creation, user consent, per-app lists, routes/DNS, foreground lifecycle | Platform API; no separate Jetpack VPN library needed for the service shell. |
| **`java.net`/`javax.net` sockets, `android.system.Os` (optional constants)** | diagnostics | TCP connect, optional UDP datagram probe, timeouts, `SocketException` handling | Use `Network.bindSocket(socket)` before connect for network-specific probes. No OkHttp needed for raw TCP tests. |
| **PackageManager, LauncherApps (optional)** | app catalog | Installed/launchable app discovery, icons, labels, version baselines | Package visibility rules apply (§3.6, §5.7). |
| **`androidx.core:core-splashscreen`** | UI | Consistent dark launch screen on Android 12+ | Use brand background/icon. |
| **Logging:** `android.util.Log` + custom file sink (or Timber facade) | data | Logcat + local rotating log file for Diagnostics/Settings export | Avoid sensitive data; debug-only verbose logging. |
| **Testing:** JUnit 4/5 (choose one and be consistent), `kotlinx-coroutines-test`, Turbine, MockK or Mockito-Kotlin, Robolectric, AndroidX Test (`runner`, `core-ktx`, `rules`), Compose UI Test, Espresso where needed, optional Roborazzi/Paparazzi for screenshot tests, optional Macrobenchmark | test | Unit, fake-platform, Compose, instrumentation, screenshot, performance | Robolectric is useful for `ConnectivityManager`/`PackageManager` shadows, but real `VpnService` must be tested on devices/emulators. |
| **Optional upstream tunnel engine** | VPN mode only | Real WireGuard or other protocol data path | **Not selected in this blueprint.** Must be a maintained, vetted implementation; never hand-roll cryptography. Evaluate license, 16 KB native libs, battery, always-on support, and security before adoption. |

Deliberately **not** required: root libraries, shell command wrappers, hidden-API reflection, analytics/ads SDKs, account/auth SDKs, location SDKs, a server backend, or a Windows-style PowerShell bridge.

### 1.4 Proposed Android Studio project structure

Use a multi-module Gradle project so the design system and networking domain can be tested independently of Android UI. Keep modules pragmatic; do not create empty modules just for diagram symmetry.

```text
LocalFlow-Android/
├─ settings.gradle.kts
├─ build.gradle.kts
├─ gradle/libs.versions.toml
├─ gradle.properties
├─ app/
│  ├─ build.gradle.kts
│  └─ src/main/
│     ├─ AndroidManifest.xml
│     ├─ java/com/localflow/android/
│     │  ├─ LocalFlowApplication.kt
│     │  ├─ MainActivity.kt
│     │  ├─ LocalFlowApp.kt                 # Compose root, theme, navigation host
│     │  └─ di/AppModule.kt
│     └─ res/                               # themes, strings, adaptive icons, XML backup rules
├─ core/
│  ├─ model/        # pure Kotlin serializable models, enums, status rules, policy names
│  ├─ common/       # Result/error types, time/format helpers, IPv4 validation, logging facade
│  ├─ designsystem/ # LocalFlowTheme, colors, type, shapes, dimensions, reusable Composables
│  ├─ data/         # Room DB/DAOs, DataStore settings, repositories, bundle import/export
│  └─ testing/      # test fakes, fixture builders, MainDispatcherRule, fake clock
├─ network/
│  ├─ android/      # ConnectivityManager/NetworkCallbacks source, Network model mapper, VPN detection, probe runner
│  └─ vpn/          # LocalFlowVpnService, VpnPolicyCompiler, VpnRuntime, VpnController, tunnel adapter interface
├─ feature/
│  ├─ dashboard/    # DashboardScreen + DashboardViewModel + components
│  ├─ rules/        # IP Rules screen, add/edit sheet, rule card
│  ├─ apps/         # App Selection screen, app picker, policy editor
│  ├─ network/      # Network hub + VPN Detection tab + Network Adapters tab
│  ├─ diagnostics/  # Diagnostics form, report cards, history
│  └─ settings/     # Settings groups, export/import launchers, about
└─ docs/            # copies/links of these handover docs (optional, not required inside app repo)
```

Suggested Gradle modules/dependencies: `:app` → all features + core + network; each `:feature:*` → `:core:designsystem`, `:core:model`, `:core:common` and (for ViewModels) `:core:data`/`network:android` via interfaces or a thin `:core:domain` module. If a feature needs the whole engine, inject an interface from `:core:domain` rather than depending on Room/ConnectivityManager directly. Keep pure model/policy code in `:core:model` and `:network:vpn` compiler logic free of Android imports so JVM unit tests are fast.

### 1.5 Gradle configuration baseline

Use a version catalog; the following illustrates intent and must be aligned with the current stable Android Studio/AGP/Kotlin/Compose releases.

```kotlin
// app/build.gradle.kts (shape, not a frozen version pin)
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.dagger.hilt.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.localflow.android"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.localflow.android"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables { useSupportLibrary = true }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) } // or kotlinOptions { jvmTarget = "17" } with current AGP guidance

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        // If native libraries are later added:
        // jniLibs { useLegacyPackaging = false } // requires 16 KB-compatible libs + AGP 8.5.1+
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            isMinifyEnabled = false
            // Use a distinct debug icon/name if installing alongside release builds.
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
}
```

Additional build guidance:

- **KSP vs kapt:** prefer KSP for Room and Hilt annotation processing where supported; keep versions aligned with Kotlin.
- **R8/ProGuard:** keep Kotlin Serialization serializers, Room entities/DAOs, Hilt-generated classes via their consumer rules; add explicit keep rules for any reflection-based tunnel library; do not disable R8 in release.
- **Signing:** use Play App Signing or a secure release keystore outside the repo; never commit keystores/passwords. CI signs release builds from secrets.
- **SDK 36 / 16 KB:** until native `.so` files are introduced, Java/Kotlin-only builds are already 16 KB page-size compatible; verify the final APK/AAB with APK Analyzer and a 16 KB emulator/device (`adb shell getconf PAGE_SIZE` → `16384`) before Play submission. Starting with apps targeting API 35+, Google Play requires 16 KB support for 64-bit devices, with enforcement dates documented by Android (updates without support blocked from 2027-02-01).
- **Lint/format:** enable Android Lint (`NewApi`, `UnsafeOptInUsageError`, `PermissionImpliesUnsupportedChromeOsHardware` carefully), ktlint/detekt or Spotless, and a strict warnings policy for coroutine/global-scope and Compose state misuse.

### 1.6 Java interoperability guidelines

Kotlin is primary, but Java interoperability is required where Android/third-party pieces are Java-only or where a coding agent needs to integrate existing Java components. Use these rules so mixed code stays clean:

| Need | Kotlin side | Java side |
|---|---|---|
| Expose a Kotlin constant/static helper to Java | `@JvmField`, `@JvmStatic`, `const val` | Import like a Java static member |
| Provide multiple defaults from Kotlin to Java | `@JvmOverloads` | Call the overload that exists |
| Call Java callbacks/annotations | Use Kotlin lambdas for single-method interfaces; keep Java interfaces where framework contracts require | Java platform types must be null-checked at the boundary; annotate with `@Nullable`/`@NonNull` where you own the Java code |
| Checked exceptions in Java SDKs | Do not annotate every method with `@Throws` unless Java callers need it; catch SDK exceptions explicitly | Do not swallow exceptions; wrap in domain `LocalFlowError` at the data layer |
| Suspend functions vs Java | Prefer Kotlin callers; if a Java caller must call a suspend function, provide a callback/`CompletableFuture` adapter in Kotlin, not raw `Continuation` in Java | Keep Java off coroutine internals |
| Framework subclasses (`VpnService`, `Service`, `BroadcastReceiver`, `NetworkCallback`) | Implement in Kotlin unless a proven bug/vendor SDK requires Java | Java subclasses are fine; avoid duplicating logic in both languages |
| Native/JNI if an upstream tunnel is added | Thin Kotlin adapter over the library’s tunnel API | JNI/NDK calls belong only in the tunnel adapter module, never in UI/domain classes |

Suggested package convention: `com.localflow.android.<layer>.<feature>`; directories reflect modules, not technical suffixes everywhere. Avoid inheritance-heavy patterns; use sealed interfaces/enums and composition so the pure domain layer stays JVM-testable.
---

## 2. Android frontend and UI design

### 2.1 Brand identity audit from the Windows application

The Windows UI is a premium, dark, dense-but-calm network console. Its visual identity comes from these concrete source choices (`internal/ui/theme.go`, `widgets.go`, `icons.go`, `app.go`, `tools/genicon/main.go`):

| Dimension | Windows source fact | Android translation |
|---|---|---|
| Canvas | `#0B0E14` background; sidebar `#0D1119`; cards `#111722`; hover/selected `#1D2739`/`#171F2E`; 1px borders `#222D40`, soft dividers `#1A2333` | Use the same hex values as Compose color tokens; Material 3 `background/surface/surfaceVariant/outline` map to them. Avoid default purple Material dynamic color and tonal elevation palettes. |
| Accent | Electric blue `#5B8DEF` primary/deep `#3B6FE0`, cyan `#22D3EE`, purple `#A78BFA` | Material `primary = #5B8DEF`, `secondary = #22D3EE`, `tertiary = #A78BFA`; selection indicators/tints use brand values, not wallpaper dynamic color. |
| Semantics | Success `#34D399` on `#102A22`; warning `#FBBF24` on `#2B2211`; danger `#F87171` on `#2D181A`; primary tint `#15223A`; cyan tint `#0F262D`; purple tint `#221C38`; gray tint `#1A202C`; white text `#FFFFFF` on primary | Add a custom `LfExtendedColors` CompositionLocal for success/warning/info/purple/faint plus opaque tinted containers. Use same text-on-tint pairs. |
| Text | Text `#E8ECF4`, muted `#8B96A9`, faint `#647085`; badge text is bold and small; metadata labels are tiny uppercase faint bold | Compose typography + `LfExtendedColors.faint`; keep uppercase eyebrows/labels with letter spacing; use `sp` and respect `fontScale`. |
| Typography | Windows loads `segoeui*.ttf` for body/headings and `consola*.ttf` for mono, falling back to Fyne fonts; hierarchy: page title 24 bold, brand 20 bold, tagline 11.5, card/group title 15 bold, body 14, caption 11.5, edge eyebrow 9.5–11 bold uppercase, stat value 27 bold, badge 10.5 bold | **Do not bundle or redistribute Windows fonts** (Segoe UI/Consolas are Microsoft-licensed platform fonts and are not present on Android). Use `FontFamily.SansSerif` (Roboto/system font) for all UI text and `FontFamily.Monospace` for IPs, paths, durations, and technical values. Preserve hierarchy, weights, sizes, uppercase label treatment, and mono usage so the products read as siblings. If brand owners later license a custom font, swap the `FontFamily` tokens in one place. |
| Shape/spacing | Base padding 8; card radius 12, 12/16–18 inner padding; border 1; badge radius 6; nav item height 42, radius 9, selected left bar 3; button/input radius 8; dialog radius 12 | Compose: cards 12dp radius/16dp padding/1dp border; badges/chips 6dp radius (compact, not oversized pill rows); buttons/inputs 8dp; dialogs 12dp; 16dp screen horizontal margins, 8/12/16dp vertical rhythm; touch targets ≥48dp. |
| Logo | In-app SVG logo: 64×64 rounded square rx 15, fill `#4F8CFF`, dark `#0B0E14` S-curve with two nodes. App icon generator: gradient `#4F8CFF` → `#22D3EE`, dark `#090D16` glyph, rounded corners, sizes 16–256. Version resource: Company/Product “LocalFlow”, description “LocalFlow - VPN-independent local network routes”. | Android adaptive launcher icon (foreground vector S-curve + nodes inside the 66dp safe zone; background gradient `#4F8CFF`→`#22D3EE` or solid brand blue fallback), monochrome themed icon (API 33+), dark splash screen, in-app `LocalFlowLogo` composable (flat `#4F8CFF` square with dark glyph at small sizes for legibility). Notification small icon must be a flat white silhouette, never the gradient icon. |
| Iconography | 24×24 viewBox, `fill=none`, `stroke=#A3AFC4`, `stroke-width=1.8`, round caps/joins; custom nav icons for Dashboard, IP Rules, App Selection, Network Adapters, VPN Detection, Diagnostics, Settings; alert, check, plus, search, shield, empty | Convert the seven nav SVGs and brand glyphs into vector drawables (`android:tint`/Compose `Icon` tint instead of fixed stroke). Use Material Symbols Outlined only for generic actions (edit, delete, refresh, share, expand, overflow) at matching stroke weight. Keep icons simple, line-based, no filled emoji/illustrative clip-art. |
| Personality | Honest, technical, calm, high-information cards, explicit state badges and banners; no gradients on panels except the app mark; no playful mascots | Carry through copy, status chips, banners with icon + message + optional action, subtle tonal layers. Avoid “AI glow” gradients, glassmorphism, large empty illustrations, and generic VPN shield marketing. |
| Density | Desktop uses multi-column stat grids and side-by-side cards; lists show many metadata fields | Mobile: 2-column stat grids; single-column cards; metadata flows in 2×2 grids; tables become labeled rows; use progressive disclosure (expandable details) rather than shrinking text or horizontal scrolling. Expanded/tablet can use multi-column grids close to Windows density. |

### 2.2 Design tokens and Material 3 mapping

#### Color palette (exact hex; source-aligned)

| Token | Hex | Material 3 role / custom role |
|---|---|---|
| `LfBg` | `#0B0E14` | `background`, `onBackground = LfText` |
| `LfSidebar` | `#0D1119` | Navigation surfaces / top app bar / `surfaceContainerLowest` |
| `LfSurface` | `#111722` | `surface`, card default |
| `LfSurfaceAlt` | `#171F2E` | `surfaceVariant` / elevated card / selected container |
| `LfHover` | `#1D2739` | pressed/hover/selected interactive container |
| `LfBorder` | `#222D40` | `outline` / card stroke |
| `LfBorderSoft` | `#1A2333` | `outlineVariant` / dividers |
| `LfInput` | `#0E131D` | text field container / `surfaceContainerLowest` |
| `LfText` | `#E8ECF4` | `onSurface`, `onBackground` |
| `LfMuted` | `#8B96A9` | `onSurfaceVariant`, secondary text |
| `LfFaint` | `#647085` | placeholder, eyebrow/meta labels (use only for non-critical text; check contrast) |
| `LfPrimary` | `#5B8DEF` | `primary` |
| `LfPrimaryDeep` | `#3B6FE0` | pressed primary / `LfPrimaryContainer` accent |
| `LfOnPrimary` | `#FFFFFF` | `onPrimary` |
| `LfPrimaryContainer` | `#15223A` | `primaryContainer`; primary tint background |
| `LfCyan` | `#22D3EE` | `secondary`; informational/technical accent |
| `LfCyanContainer` | `#0F262D` | `secondaryContainer` |
| `LfPurple` | `#A78BFA` | `tertiary`; VPN/THROUGH_VPN/PLANNED accent |
| `LfPurpleContainer` | `#221C38` | `tertiaryContainer` |
| `LfSuccess` | `#34D399` | custom `success` |
| `LfSuccessContainer` | `#102A22` | custom `successContainer` |
| `LfWarning` | `#FBBF24` | custom `warning` |
| `LfWarningContainer` | `#2B2211` | custom `warningContainer` |
| `LfDanger` | `#F87171` | `error` |
| `LfDangerContainer` | `#2D181A` | `errorContainer` |
| `LfGrayContainer` | `#1A202C` | neutral/disabled container |
| `LfOnSuccess` / `LfOnWarning` / `LfOnDanger` | `#061F16` / `#1F1602` / `#280909` | Text on solid semantic containers; on dark tint containers use the semantic foreground itself |
| `LfSelection` | `#243B6B` | text selection highlight |
| `LfOverlay` | `#070A10` at ~95% | modal scrim / dim layer |
| `LfScrim` | `#000000` | standard Material scrim |

Status → foreground/container mapping must remain identical to Windows `statusColors`: `CONNECTIVITY_VERIFIED` = success/successContainer; `ROUTE_VERIFIED` = cyan/cyanContainer; `ROUTE_APPLIED` = warning/warningContainer; `CONFIGURED` = primary/primaryContainer; `BLOCKED_OR_FAILED` = danger/dangerContainer; `PLANNED` = purple/purpleContainer; `DISABLED`/unknown = muted/grayContainer. Policy badge mapping: `THROUGH VPN` purple/purpleContainer; `WI-FI ONLY (BYPASS)` cyan/cyanContainer; `DEFAULT` muted/grayContainer; IP `BYPASS VPN` primary/primaryContainer; IP `THROUGH VPN · PLANNED` purple/purpleContainer.

#### Typography scale (sp; use platform sans and monospace)

| Token | Size / line height / weight | Usage |
|---|---|---|
| `statValue` | 27 / 32 / Bold | Dashboard/stat card numbers |
| `pageTitle` | 24 / 30 / Bold | Screen title in large top app bar (or 22 on compact if title is long) |
| `brandName` | 20 / 24 / Bold | Logo lockup, About |
| `brandTagline` | 11.5 / 16 / Normal | “Direct LAN routing” |
| `cardTitle` | 15 / 20 / Bold | Card and group titles |
| `body` | 14 / 20 / Normal | Primary text, buttons, list titles; list titles may use Bold |
| `bodySmall` | 13 / 18 / Normal | Subtitles, supporting card copy |
| `caption` | 11.5 / 16 / Normal | Descriptions, scope notes, timestamps |
| `eyebrow` | 10.5 / 14 / Bold, uppercase, letterSpacing ~0.08em | Metadata labels (“INTERFACE”, “NEXT HOP”), section headings |
| `badge` | 10.5 / 14 / Bold, letterSpacing ~0.02em | Status/policy badges, pills |
| `button` | 14 / 20 / SemiBold | Primary/tonal/outlined/text buttons |
| `mono` | 12.5 / 18 / Normal or Bold | IPv4 addresses, package names if technical, durations, route lines; `FontFamily.Monospace` |
| `navLabel` | 12 / 16 / Medium (selected Bold) | Bottom navigation labels |

Android does not have a legal copy of Segoe UI. Keep the **system** font for native feel and accessibility (Roboto/OEM default), with `FontFamily.Monospace` for technical strings. Do not embed Windows font binaries in the APK.

#### Shape, elevation, spacing, motion

- **Shapes:** extraSmall 6dp (badges/meta chips), small 8dp (buttons, text fields, nav selection), medium 12dp (cards, dialogs, bottom sheet top corners, banners 10dp), large 16dp (optional hero/mode cards only where needed), full pill only for Material navigation active indicator and tiny dot-like chips where necessary. Windows badges are 6px rectangles; do not turn every badge into a large pill.
- **Borders/elevation:** cards use `LfSurface` fill + 1dp `LfBorder` stroke and **no heavy drop shadow**; dialogs/sheets may use subtle shadow + border. Banners use tinted opaque container + 1dp semantic stroke (or 0.6–1dp). Selected cards can switch stroke toward primary/border and add a thin leading accent or container tint.
- **Spacing:** base unit 4dp; common 4/8/12/16/24. Screen content padding 16dp compact, 24dp medium, 24–32dp expanded with max content width ~1200dp. Card padding 16dp (14–18 for dense cards on expanded). Section spacing 20–24dp; card internal item spacing 8–12dp. FAB/primary action spacing should respect nav bar/insets via `Scaffold` padding.
- **Touch:** every interactive element ≥48×48dp; visual chips may be 28–32dp tall but receive `minimumInteractiveComponentSize`; do not put two small icon buttons closer than 8dp; destructive actions use overflow/confirmation rather than tiny inline red buttons. Swipe actions are optional, never the only way to trigger edit/delete.
- **Motion:** 150–250 ms standard ease for expand/collapse and content crossfade; nav transitions use Navigation Compose defaults; no looping/decorative animations. Use an explicit “checking…” skeleton/progress row with static caption. Snackbars animate from the bottom above navigation/IME; respect system “Remove animations”/animator scale. Optional light haptic feedback only on destructive confirmation and successful manual refresh; do not overuse.
- **Dark-only first release:** LocalFlow’s identity is dark. Do not enable Material You dynamic colors. If a light theme is ever required by product, derive a separate palette intentionally; do not auto-invert the brand tokens.

### 2.3 Compose theme foundation

```kotlin
// core/designsystem/src/main/java/com/localflow/android/designsystem/theme/LfColors.kt
package com.localflow.android.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

object LfPalette {
    val bg = Color(0xFF0B0E14)
    val sidebar = Color(0xFF0D1119)
    val surface = Color(0xFF111722)
    val surfaceAlt = Color(0xFF171F2E)
    val hover = Color(0xFF1D2739)
    val border = Color(0xFF222D40)
    val borderSoft = Color(0xFF1A2333)
    val input = Color(0xFF0E131D)
    val text = Color(0xFFE8ECF4)
    val muted = Color(0xFF8B96A9)
    val faint = Color(0xFF647085)
    val primary = Color(0xFF5B8DEF)
    val primaryDeep = Color(0xFF3B6FE0)
    val onPrimary = Color(0xFFFFFFFF)
    val primaryContainer = Color(0xFF15223A)
    val cyan = Color(0xFF22D3EE)
    val cyanContainer = Color(0xFF0F262D)
    val purple = Color(0xFFA78BFA)
    val purpleContainer = Color(0xFF221C38)
    val success = Color(0xFF34D399)
    val successContainer = Color(0xFF102A22)
    val onSuccess = Color(0xFF061F16)
    val warning = Color(0xFFFBBF24)
    val warningContainer = Color(0xFF2B2211)
    val onWarning = Color(0xFF1F1602)
    val danger = Color(0xFFF87171)
    val dangerContainer = Color(0xFF2D181A)
    val onDanger = Color(0xFF280909)
    val grayContainer = Color(0xFF1A202C)
    val selection = Color(0xFF243B6B)
}

@Immutable
data class LfExtendedColors(
    val sidebar: Color = LfPalette.sidebar,
    val hover: Color = LfPalette.hover,
    val borderSoft: Color = LfPalette.borderSoft,
    val input: Color = LfPalette.input,
    val faint: Color = LfPalette.faint,
    val success: Color = LfPalette.success,
    val successContainer: Color = LfPalette.successContainer,
    val onSuccess: Color = LfPalette.onSuccess,
    val warning: Color = LfPalette.warning,
    val warningContainer: Color = LfPalette.warningContainer,
    val onWarning: Color = LfPalette.onWarning,
    val cyan: Color = LfPalette.cyan,
    val cyanContainer: Color = LfPalette.cyanContainer,
    val purple: Color = LfPalette.purple,
    val purpleContainer: Color = LfPalette.purpleContainer,
    val grayContainer: Color = LfPalette.grayContainer,
    val selection: Color = LfPalette.selection,
)

val LocalLfColors = staticCompositionLocalOf { LfExtendedColors() }
```

```kotlin
// core/designsystem/.../theme/LfTheme.kt
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider

private val LfDarkColorScheme = darkColorScheme(
    primary = LfPalette.primary,
    onPrimary = LfPalette.onPrimary,
    primaryContainer = LfPalette.primaryContainer,
    onPrimaryContainer = LfPalette.text,
    inversePrimary = LfPalette.primaryDeep,
    secondary = LfPalette.cyan,
    onSecondary = Color(0xFF061F26),
    secondaryContainer = LfPalette.cyanContainer,
    onSecondaryContainer = Color(0xFFCFFAFF),
    tertiary = LfPalette.purple,
    onTertiary = Color(0xFF1B1233),
    tertiaryContainer = LfPalette.purpleContainer,
    onTertiaryContainer = Color(0xFFE9E1FF),
    background = LfPalette.bg,
    onBackground = LfPalette.text,
    surface = LfPalette.surface,
    onSurface = LfPalette.text,
    surfaceVariant = LfPalette.surfaceAlt,
    onSurfaceVariant = LfPalette.muted,
    surfaceContainerLowest = LfPalette.sidebar,
    surfaceContainerLow = LfPalette.surface,
    surfaceContainer = LfPalette.surface,
    surfaceContainerHigh = LfPalette.surfaceAlt,
    surfaceContainerHighest = LfPalette.hover,
    outline = LfPalette.border,
    outlineVariant = LfPalette.borderSoft,
    error = LfPalette.danger,
    onError = LfPalette.onDanger,
    errorContainer = LfPalette.dangerContainer,
    onErrorContainer = Color(0xFFFFDAD6),
    scrim = Color(0xFF000000),
    surfaceTint = Color.Transparent,
)

@Composable
fun LocalFlowTheme(content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalLfColors provides LfExtendedColors()) {
        MaterialTheme(
            colorScheme = LfDarkColorScheme,
            typography = LfTypography,
            shapes = LfShapes,
            content = content,
        )
    }
}
```

Typography: define `LfTypography` by starting from `Typography()` and overriding the needed roles, or expose an `LfType` object and use named styles (`MaterialTheme.typography.headlineMedium` for page title, `titleMedium` for card title, `bodyMedium`, `bodySmall`, `labelSmall` for eyebrows/badges, `displaySmall` for stat values). Keep explicit named `TextStyle`s in the design-system module so screens do not invent sizes. Monospace text uses `TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.5.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold)` for IPs. Shapes: define `LfShapes = Shapes(extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(8.dp), medium = RoundedCornerShape(12.dp), large = RoundedCornerShape(16.dp))`.

### 2.4 Iconography, logo, and component styling

- **Adaptive icon:** `ic_launcher.xml` foreground vector drawn on a 108×108dp adaptive canvas with the glyph kept inside the central 66×66dp safe zone (>18dp inset per side). Foreground paths mirror the generator: cubic S-curve from top-left node to bottom-right node plus two circular nodes, dark glyph `#090D16`; background is a gradient `#4F8CFF` → `#22D3EE` (or a solid `#4F8CFF` fallback). Add `monochrome` drawable for API 33+ themed icons using the glyph shape. `ic_launcher_round` uses the same foreground/background. Splash uses the icon on `#0B0E14`.
- **In-app logo:** `LocalFlowLogo(modifier = Modifier.size(36.dp))` — rounded square 6dp corner radius (at 36dp approximates the 64-unit `rx=15` source), fill `#4F8CFF`, dark `#0B0E14` S-curve with two 4.5dp-radius endpoints (source: 4.5/64 ≈ 7% of size). Lockup: logo + column(`LocalFlow` 20sp Bold, `Direct LAN routing` 11.5sp muted).
- **Navigation icons:** draw vector paths from `internal/ui/icons.go`: Dashboard = four rounded squares; IP Rules = three horizontal lines with bullet dots; App Selection = four rounded squares plus short horizontal strokes inside the top pair and bottom pair; Network Adapters = two stacked rounded rectangles with status dots and short lines; VPN Detection = shield with check; Diagnostics = heartbeat/pulse polyline; Settings = gear outline with center circle. Source stroke 1.8 at 24 viewport, round caps/joins, no fill. Use tint = selected primary / unselected muted.
- **Generic icons:** filled Material Symbols only when they match the thin-line feel, or use outlined variants at 20–24dp. Alert = triangle with exclamation; check = circle with check; plus, search, shield are already source-defined. Empty state = thin circle with minus line, or a simple contextual line composite.
- **Badges:** `Row(horizontalArrangement = 6.dp, verticalAlignment = CenterVertically)` inside a `Surface(shape = RoundedCornerShape(6.dp), color = bg)` with 8dp horizontal/3–4dp vertical padding and `Text(style = badge)`; optional 5dp status dot; never rely on color alone — always include the status/policy text.
- **Buttons:** Primary = filled `primary` with white text; tonal = `surfaceAlt`/primaryContainer with primary text; outlined = transparent with `outline` border; text = transparent; destructive = dangerContainer fill with danger text or danger outline, always behind confirmation. High-emphasis actions per screen: one primary button/FAB, secondary actions tonal/outlined, destructive actions in overflow or outlined danger. FABs use brand primary `#5B8DEF` with a white plus icon for “Add IP” (an extended FAB labelled “Add IP” when width permits). Keep visible labels for primary actions; icon-only buttons need content descriptions and tooltips on long-press where appropriate.
- **Text fields:** outlined or filled with `LfInput` background, 8dp radius, `LfBorder` outline, focused 2dp primary border/label, error border/text + supporting error text. Use `KeyboardOptions(keyboardType = Uri/Number/Text)` and proper IME actions. IPv4 fields use monospace.

### 2.5 Navigation, adaptive layouts, and system integration

#### Navigation structure

Windows has a persistent left sidebar with seven destinations in this order: **Dashboard, IP Rules, App Selection, Network Adapters, VPN Detection, Diagnostics, Settings**. Android should not cram seven items into a phone bottom bar. Use adaptive navigation while preserving all seven names:

| Window size class | Primary navigation | Settings access | Network group |
|---|---|---|---|
| **Compact** (< 600dp width, phones, split-screen narrow) | `NavigationBar` with five destinations: **Dashboard**, **IP Rules**, **App Selection**, **Network**, **Diagnostics** | Gear icon button in top app bar on every top-level destination (content description “Settings”) → Settings route | **Network** route shows `PrimaryTabRow` with tabs **Network Adapters** and **VPN Detection** (default Network Adapters) |
| **Medium** (600–839dp, tablets/foldables portrait, split-screen wide) | `NavigationRail` with the five primary destinations + Settings at the bottom | Rail Settings item or top-bar gear | Network route tabs (or rail-equivalent adaptive layout) |
| **Expanded** (≥ 840dp, tablets landscape, desktop windowing) | `NavigationDrawer` (permanent, `#0D1119`) or `NavigationRail` with **all seven destinations named exactly as Windows** in Windows order | Included as seventh drawer item plus top-bar gear optional (avoid duplicate selected states) | Network Adapters and VPN Detection are direct destinations in the drawer; a Network-hub route still exists for deep links and compact→expanded state continuity |

Implementation: `LocalFlowApp` wraps `LocalFlowTheme` and a root `Scaffold`/`NavigationSuiteScaffold` driven by `WindowSizeClass` (use `currentWindowAdaptiveInfo()`/`calculateWindowSizeClass` from current Material 3 adaptive/window APIs; don't rely on `Configuration.screenWidthDp` alone on Android 15+ because it includes system bars). Use a single `NavHost` with type-safe routes: `Dashboard`, `IpRules`, `AppSelection`, `NetworkHub(initialTab)`, `NetworkAdapters`, `VpnDetection`, `Diagnostics`, `Settings`, plus optional `DiagnosticReport(id)`/`RuleEditor(id?)`/`AppPolicyEditor(packageName?)` if editors are separate routes rather than sheets. On expanded, selecting a drawer destination navigates to its direct route; on compact, Network hub is selected for both tab routes. Preserve per-tab state (`saveState`/`restoreState`, `rememberSaveable` for form drafts, `SavedStateHandle` for process death). Use a shared `AppState`/nav state holder so resizing or foldable posture changes do not lose the current destination or duplicate back-stack entries.

Deep links (optional but useful for notifications and docs): `localflow://dashboard`, `localflow://rules`, `localflow://apps`, `localflow://network/adapters`, `localflow://network/vpn`, `localflow://diagnostics`, `localflow://settings`; manifest intent filter with `VIEW`/`BROWSABLE`; validate URIs before navigation (no arbitrary routes/arguments). VPN notification tap opens Dashboard (or Network Hub/VPN tab); notification “Disconnect” uses an explicit service `PendingIntent` action, not a deep link. Avoid multiple launcher activities and exported deep-link targets beyond MainActivity.

#### Edge-to-edge, insets, predictive back, and adaptive behavior (Android 16 requirements)

- `MainActivity` calls `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(...))` before `setContent`; use light icons on dark backgrounds. Insets are consumed by `Scaffold` (`contentWindowInsets`), `TopAppBar`, `NavigationBar`, `NavigationDrawer`, `Modifier.imePadding()`, `navigationBarsPadding()`, `statusBarsPadding()`; never hard-code status/nav bar heights. Backgrounds may draw behind system bars, but text/controls must not be obscured. Draw the app background `#0B0E14` and give navigation surfaces `#0D1119`; bottom navigation should receive navigation-bar inset and sit above the gesture handle.
- **No edge-to-edge opt-out.** Do not set `windowOptOutEdgeToEdgeEnforcement` (deprecated/disabled on API 36). Verify on Android 16 emulator/device with gesture and 3-button navigation and display cutouts.
- **Predictive back:** target 36 has predictive back enabled by default; `onBackPressed` is not called for apps targeting 36. Navigation Compose handles back through its back stack and `BackHandler`/`PredictiveBackHandler`; migrate any custom back interception (e.g., close search, discard unsaved edits, exit selection mode) to supported predictive back APIs. Do not set `android:enableOnBackInvokedCallback="false"` as a permanent workaround.
- **Large screens:** for `targetSdk 36`, orientation, `resizeableActivity`, aspect-ratio restrictions, and `setRequestedOrientation()` are ignored on displays with smallest width ≥ 600dp. Do not lock portrait, do not disable resizing, and do not design only for one aspect ratio. Use window size classes, `BoxWithConstraints` at the content level when needed, and test phone portrait/landscape, tablet portrait/landscape, unfolded foldable, split-screen, and freeform/desktop windowing. Android 16 also changes fixed-rate `ScheduledExecutorService.scheduleAtFixedRate` catch-up behavior (at most one missed run executes when returning to a valid lifecycle); do not rely on missed periodic runs catching up—use explicit reconciliation on resume/network callbacks.
- **Fonts/complex scripts:** `elegantTextHeight` is deprecated/ignored at target 36; never fix text heights to single-line pixel assumptions where scripts with taller metrics or large `fontScale` could clip. Use `sp`, `lineHeight`, flexible row heights, and test at 200% font scale.
- **Keyboard/IME:** add/import dialogs and search fields use `imePadding`; long forms should be scrollable; back first dismisses IME/sheet, then navigates. Physical keyboards on tablets/desktop windowing should work with Tab/focus order and Enter actions.

### 2.6 Android screen specifications

All screens use `LocalFlowTheme`, dark surfaces, consistent top app bar (`LfTopAppBar`), pull-to-refresh optional in addition to an explicit refresh action, and adaptive width. Each screen renders an explicit loading state until the first observation, an error/empty state where applicable, and never fakes runtime values. The screen descriptions below are the product contract for terminology and components; exact spacing may be refined visually, but colors, hierarchy, labels and honesty rules are fixed.

#### 2.6.1 Dashboard

**Purpose:** At-a-glance health and context for LocalFlow on this device: whether enforcement is active, what networks/VPN are present, how IP rules and app policies are doing, and what changed recently.

**Top bar:** page title **Dashboard**; subtitle **VPN-independent direct routes to your local network.**; trailing refresh icon button (content description “Refresh now”, tooltip on long-press) and a `lastUpdated` label (“Updated 14:03:22” / “Waiting for first check…”). On compact, place refresh in top-bar actions; on medium/expanded, a tonal/primary **Refresh now** button may appear beside the last-updated text.

**Content (top → bottom):**

1. **Mode/attention banner stack** (only when relevant, ordered by importance):
   - Danger/warning: active VPN detected and LocalFlow is in Monitor Mode → “VPN connection detected. LocalFlow is not changing its routing on Android. Third-party VPN settings are managed outside LocalFlow.” (mention no provider identity is exposed, optionally).
   - Warning: LocalFlow VPN Mode selected but consent missing/revoked/service not running → “LocalFlow VPN is not active. IP rules and app policies are not being enforced. Open Settings to connect.” with action **Open Settings**.
   - Warning: LocalFlow VPN active but upstream is down/reconnecting → “LocalFlow VPN has no upstream tunnel. Tunneled apps are blocked fail-closed until it reconnects.” (or the actual runtime state).
   - Info (primary colors): Monitor Mode with no VPN → “Monitor Mode — LocalFlow is observing networks and running diagnostics. It is not installing routes or changing other apps' traffic.” This Monitor Mode banner is always visible on Dashboard (not dismissible); Settings has the full explanation.
   - Error: `AppSummary.ApplyError`/engine error → danger banner with message and **Open Settings**/**Diagnostics** action as relevant.
   - File warnings/needs review: warning banner with count and **Review** action → App Selection.
2. **Primary stats** (`LfStatCard`, 2 columns compact, 4 columns ≥ 600dp): **ACTIVE EXCLUSIONS** (enforced/working count out of total; Monitor Mode value `0 / N` with sub “N saved target(s) · Monitor Mode does not enforce rules”; LocalFlow VPN `working / total`), **NEEDS ATTENTION** (IP rule failure count; green dot when 0), **VPN CONNECTIONS** (Android reports at most one active VPN network at a time; display `1` with “Active VPN network” / “LocalFlow VPN active” and warning accent, or `0` with “No active VPN detected”; idle/not connected ≠ adapter present), **ENFORCEMENT MODE** (value `Monitor` / `LocalFlow VPN` / `Needs setup`; sub “No root · user-controlled VPN” / “Foreground VPN service” / “VPN consent required”; accent success for active LocalFlow VPN, primary for Monitor, warning for setup).
3. **App policy stats** (`LfStatCard`, 2 columns compact with last card spanning or 3/2 wrap, 5 columns expanded): **MANAGED APPS** (total; enabled/disabled), **ASSIGNED VPN** (enabled THROUGH_VPN), **WI-FI ONLY** (enabled WI-FI_ONLY), **DEFAULT** (enabled DEFAULT), **APP FAILURES** (failures; if zero and needs-review > 0, warning accent and “N package(s) need review”; else success “no app policy failures”). In Monitor Mode, make it visually clear elsewhere that policy counts are configured, not enforced; the counts themselves remain truthful counts of saved policies.
4. **Physical network card** (primary surface card): if no non-VPN network → `LfEmptyState("No active physical network", "Connect to Wi-Fi or cellular data. LocalFlow uses Android network callbacks for the underlying internet network.")`; if error → `LfInfoBanner` danger with actual message. Otherwise header: network label (e.g., **Wi-Fi**, **Cellular**, **Ethernet**) + `ACTIVE`/`DEFAULT` badge (success/primary) + transport badge; description/interface name if reported. Rows: IPv4 address(es), IPv6 address(es) (or “Not reported”), Default gateway (if default route gateway reported; else “Not reported by Android”), DNS servers, Private DNS (On/Off + hostname if reported), Interface, Capabilities (chips: `INTERNET`, `VALIDATED`, `NOT_METERED`/`METERED`, `VPN` when applicable). If active VPN is not LocalFlow, append a warning banner inside/under card: “A VPN is active. This underlying network is observed separately; LocalFlow cannot pin routes inside a third-party VPN.”
5. **App Selection overview card**: rows “Physical network” (network label · IPv4), “Active VPN” (“Not connected” / “LocalFlow VPN · LocalFlow-owned tunnel” / “Third-party VPN · provider not exposed on Android”), “Managed app policies” (`N total · X through VPN · Y Wi-Fi only · Z default · D disabled`), “Tunnel enforcement” (“Not enforced in Monitor Mode” / “Disallowed list: N app(s) bypass LocalFlow VPN” or “Allowlist: N app(s) use LocalFlow VPN” / “No scope configured”), and primary/tonal button **Open App Selection**. Add attention banner(s) for failures/needs-review/app apply error exactly as Windows does conceptually.
6. **Exclusion health card**: if no rules → empty state with “Add a local IP address in IP Rules. In LocalFlow VPN Mode, LocalFlow can exclude it from its own tunnel on Android 13+; Monitor Mode only observes reachability.”; else up to 6 compact rows: status badge + rule name + IP (monospace); if more: “+ N more configured rules”. Row tap navigates to IP Rules (optional).
7. **Recent activity card**: last 9 entries newest first, mono time `HH:mm:ss` + message in muted text, separated by soft dividers; empty → “No activity recorded yet.”
8. Footer caption (muted, 11.5sp): honest summary adapted by mode: Monitor Mode — “LocalFlow on Android is in Monitor Mode: it observes networks and runs diagnostics and does not change routing. Use app-level VPN split tunneling in your VPN client to keep local traffic direct while a third-party VPN is connected.” LocalFlow VPN Mode — “LocalFlow owns the device VPN connection. THROUGH VPN and DEFAULT apps use LocalFlow's tunnel; WI-FI ONLY apps bypass it. Android allows only one VPN at a time; third-party VPNs cannot run alongside LocalFlow.”

**States/actions:** first load skeleton for stats + “Checking network state…”; engine error banner; refresh triggers `engine.reconcile(Trigger.MANUAL_REFRESH)` with progress on button and Snackbar “Network state refreshed”/error; `lastUpdated` from `ViewState.lastReconcile`. Every card is read-only except explicit actions.

#### 2.6.2 App Selection

**Purpose:** Discover installed apps, assign each a LocalFlow policy (`THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT`), review package-version changes, and see exactly what LocalFlow can and cannot enforce in the current mode.

**Top bar:** title **App Selection**; subtitle **Per-application routing policy: send apps through the VPN, keep them on Wi-Fi, or leave system routing unchanged.** (use a shorter supporting line on compact if needed); actions: refresh icon (“Refresh installed”, content description). The Android enforcement info banner is always visible at the top of the content rather than hidden behind an overflow action. There is no `Add EXE` button because Android apps are packages, not arbitrary executable paths.

**Content:**

1. **Android enforcement banner** (primary tint): “LocalFlow enforces app policies only relative to its own VPN connection in LocalFlow VPN Mode. Android does not let an ordinary app change a third-party VPN's routing or block another app's traffic outside LocalFlow's VPN. In Monitor Mode these policies are saved preferences only.” Include a “Learn more”/expandable caption listing the selected tunnel scope and the third-party limitation.
2. **Stat cards:** the same five as Windows/Dashboard (`MANAGED APPS`, `ASSIGNED VPN`, `WI-FI ONLY`, `DEFAULT`, `APP FAILURES`).
3. **Policy network & enforcement card** (`LfSectionCard("Policy network & enforcement")`): header/status block; rows: “Physical network” (underlying network · IPv4), “Active VPN” (“Not connected” / “LocalFlow VPN · active · owned by LocalFlow” / “Third-party VPN · LocalFlow cannot control it”), “Tunnel scope” (Monitor Mode: “Not enforced”; disallowed-list mode: “All apps except WI-FI ONLY (N app(s) bypass)”; allowlist mode: “Only THROUGH VPN apps (N app(s) tunnel)”; setup needed: “No upstream configured”), “Runtime policy” (e.g., “2 app(s) disallowed from LocalFlow VPN” / “Not enforced in Monitor Mode” / “No LocalFlow VPN session active”), “App rule status” (`N applied · N failing · N package warning(s) · N disabled`). Danger banner if `ApplyError`/tunnel reinstate error; warning banner for Monitor Mode/third-party VPN/unsupported API level. Caption: “Android applies app selection when LocalFlow's VPN interface is established. Changing policies re-establishes the LocalFlow VPN interface. Third-party VPNs cannot run at the same time as LocalFlow VPN.”
4. **Search field** (`LfSearchField`, placeholder “Search managed and installed apps by name or package…”), filters both managed and installed sections client-side with token AND semantics over name/package/label/description/policy.
5. **Managed app policies** heading + caption “Apps explicitly assigned a LocalFlow policy. Runtime status is live and never faked.” Cards (reusing `LfManagedAppCard`): 
   - Header: app icon (`LfAppIcon(packageName, 40.dp)` with fallback monogram/line glyph), display name (editable custom name), package name + installed versionName/versionCode (mono), description (if any), badge row: policy badge (`THROUGH VPN`, `WI-FI ONLY (BYPASS)`, `DEFAULT`), `ENABLED`/`DISABLED`, state badge (`CONFIGURED`, `ROUTE_APPLIED`, `BLOCKED_OR_FAILED`, etc. — in Monitor Mode likely `CONFIGURED` or `DISABLED`), optional file/package review warning badge.
   - Package baseline warning block (`LfWarningBanner` inside card): text explaining the installed version/signature/update time differs from the approved baseline, with **Approve current version** button (primary/tonal).
   - Detail text from engine (`statusDetail`), danger color when blocked, otherwise muted/medium.
   - Metadata grid (2 columns compact, 4 columns expanded): **PACKAGE** (package name, max 2 lines), **VERSION** (installed vs approved baseline), **INSTALL STATE** (“Approved baseline matches” / “Updated since approval — review required” / “Not installed”), **ENFORCEMENT** (“LocalFlow VPN · bypassed via disallowed list” / “LocalFlow VPN · tunneled via disallowed-list scope” / “Not enforced · Monitor Mode” / “Not enforced · no LocalFlow VPN session” / “Not enforced · API < 33 cannot exclude routes” as appropriate). Avoid “Running: … / process count” because Android does not expose reliable per-app running status to ordinary apps.
   - Secondary metadata (caption/expandable): installed versionName (versionCode), lastUpdateTime formatted, and baseline approved timestamp. Do not add category, target SDK, or installer-label fields in v1; keep the card focused. 
   - Actions row: primary/tonal **Change policy** button opening a bottom sheet with three radio rows (each with title, badge-accurate label, 1–2 line explanation and a check for current selection); overflow menu: **Edit details**, **Disable**/**Enable**, **Remove** (danger). On expanded, the policy control may be a segmented control inline; on compact use bottom sheet to preserve touch targets.
   - Note: if package uninstalled, card remains with warning and actions **Remove**/reinstall handling; baseline remapping only for same package name.
6. **Installed apps** heading with count; caption “Showing installed apps visible to LocalFlow. Android package visibility rules may limit this list.” When scanning first time: loading card “Scanning installed applications…” / “Reading launchable apps through PackageManager. No file-system scan is performed.” Warnings from catalog source as warning banner if any. Rows (`LfInstalledAppRow`): icon 36dp, label, package name + versionName (or “System app” chip; system apps hidden behind a “Show system apps” toggle/filter chip by default), optional “MANAGED · POLICY” badge; trailing **Add** tonal/primary button for unmanaged, or **Edit** for managed. Sort alphabetically by label, then package, regardless of managed state. Use a `LazyColumn` with stable keys `packageName`; no fixed 50-row paging cap is required on Android.
   - If list is empty: empty state “No installed apps discovered — Package visibility may be restricted. Make sure LocalFlow can query launchable apps (or QUERY_ALL_PACKAGES where policy permits), then refresh.” (Do not expose internal manifest wording verbatim; a simple explanation is fine.)
7. **Footer honesty caption:** “Enforced only by LocalFlow's own VPN interface. THROUGH VPN/DEFAULT apps use LocalFlow's tunnel while it is connected; WI-FI ONLY apps bypass LocalFlow VPN via Android's disallowed-app list. LocalFlow cannot apply these policies to a third-party VPN or block an app when LocalFlow VPN is not active. All processes of a selected package are covered; work-profile apps are separate. There is no root access, no firewall, and no per-app traffic verification of another app in the first release.”

**Add/Edit policy flow:**

- **Add:** tapping **Add** on an installed row opens a full-screen sheet or separate route **Add app policy** (bottom sheet on expanded, full-screen dialog/sheet with `imePadding` on compact). Read-only header: app icon, label, package, version; policy radio list (`THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT`) default `DEFAULT` with per-policy dynamic explanation; optional **Display name** prefilled from label (editable), **Description** (multiline, optional, max 500 chars); dashed/tinted preview box explaining the chosen policy on Android and current mode; inline error under fields/save; primary **Add policy**, text **Cancel**. Saving calls `engine.addAppRule(packageName, label, policy, description)`; policy baseline recorded from `PackageInfo`; Snackbar result; returns to App Selection with card visible (scroll/expand if needed).
- **Edit:** package is immutable; fields display name, policy, description editable; existing baseline preserved; save calls `engine.updateAppRule(id, …)`; policy change triggers engine policy compile/reconcile and, if LocalFlow VPN active, interface re-establishment (show progress/toast; if fails, old policy/interface state must be reported honestly, not silently rolled back without notice).
- **Remove confirmation** (`LfConfirmDialog`): “Remove the app policy for ‘<name>’ (<package>)? LocalFlow removes the saved policy and, if LocalFlow VPN is active, updates its VPN interface so this app is no longer governed by LocalFlow. Other apps and the third-party VPN are untouched.” Confirm danger **Remove** / **Cancel**.
- **Approve baseline:** calls `engine.approveAppPackage(id)`; updates installed metadata baseline; Snackbar “Approved current version for <name>”; if package missing, error Snackbar + card warning remains.

#### 2.6.3 IP Rules

**Purpose:** Manage IPv4 host exclusions, understand whether they are actually enforced in the current mode, and run real diagnostics per target.

**Top bar:** title **IP Rules**; subtitle **Direct /32 host routes for selected IPv4 destinations.** For Android, keep the product title and use subtitle **IPv4 host exclusions for direct local-network access.** (or the exact Windows subtitle plus a caption; avoid promising routes that Monitor Mode cannot install). Primary action **Add IP** (top-bar filled button on expanded, small FAB/extended FAB on compact). Use `LfTopAppBar` with actions.

**Content:**

1. **Info banner (primary tint):** mode-aware but same message core: “Each rule targets one IPv4 host. In LocalFlow VPN Mode, BYPASS_VPN excludes the host from LocalFlow's own VPN interface on Android 13+ so it uses the underlying physical network; it cannot override a third-party VPN. The optional TCP port is used only for real reachability tests — routing is IP-based, not port-based. An IP rule with THROUGH_VPN is reserved and not enforced.” In Monitor Mode prefix: “Monitor Mode: rules are saved diagnostic targets and are not enforced. …”
2. **Summary line** (`LfSummaryText`): “No rules configured yet” (muted) or “<total> rules · <working> working · <failing> failing · <pending> pending · <disabled> disabled” (danger color if failing > 0). Add a compact `LfModeChip` beside summary or rely on banner.
3. **Rule cards** (`LfRuleCard`, single column, `LazyColumn` with stable keys):
   - Header: name (16sp Bold), IP in mono (13.5sp Bold muted), policy badge (`BYPASS VPN` primary; `THROUGH VPN · PLANNED` purple), trailing status badge (`CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `ROUTE_APPLIED`, `CONFIGURED`, `DISABLED`, `PLANNED`) aligned trailing/wrapped on narrow screens. On narrow devices put badges in a `FlowRow` below the title rather than squeezing name + status.
   - Description caption (if present).
   - Detail paragraph: danger color when `BLOCKED_OR_FAILED`, otherwise muted/medium; wraps fully.
   - Metadata grid (2 columns compact, 4 columns expanded): **NETWORK** (underlying network name + interface or “Not enforced” / “LocalFlow VPN exclusion” depending mode; avoid claiming an interface when monitor only), **NEXT HOP** (`gateway` / `on-link` / “Not controlled on Android” in Monitor Mode), **ENFORCEMENT** (“LocalFlow VPN exclusion (API 33+)” / “Not enforced · Monitor Mode” / “Not applicable · rule disabled” / “Not applied — VPN not active”), **LAST VERIFIED** (`HH:mm:ss` or “Never”). If rule is disabled, metadata shows dashes/—.
   - Reachability line (when a diagnostic has run): “Reachability: TCP <ip>:<port> connected in <n> ms · verified on <network>” or failure text, colored success/danger/low based on status.
   - Actions: `LfTextButton` **Test** (search icon) with inline progress while running; **Edit**; **Disable**/**Enable**; overflow menu **Delete** (danger, confirm dialog). On compact, arrange Test/Edit/Enable in a `FlowRow` and keep Delete in overflow; never tiny icon-only controls for these.
4. **Empty state card:** icon + “No IP exclusions configured” + “Choose ‘Add IP’ to track a local device such as 192.168.0.104. LocalFlow validates the IPv4 address, shows what the current Android mode can enforce, and in LocalFlow VPN Mode can keep it outside LocalFlow's own tunnel on Android 13+.” Button optional **Add IP**.
5. **Footer caption** (mode-aware, honest): Monitor Mode — “Monitor Mode does not install routes or change how any app reaches this address. Diagnostics use LocalFlow's own bound sockets and do not verify another app's path.” LocalFlow VPN Mode — “Android does not let LocalFlow inspect or modify a third-party VPN's route table. Exclusions here apply only to the LocalFlow VPN interface and depend on Android 13+ exclude-route support.”

**Add/Edit IP sheet/dialog:**

- Title **Add IP exclusion** / **Edit IP exclusion**; primary **Add rule** / **Save changes**; Cancel text button; full-screen or large bottom sheet with scroll + `imePadding`.
- Fields: **NAME** (optional; placeholder “MediaServer”); **IPv4 ADDRESS** (placeholder `192.168.0.104`, monospace, keyboard URI/number); **TEST PORT (OPTIONAL — FOR TCP REACHABILITY ONLY)** (placeholder `8096 (optional)`, number keyboard); **DESCRIPTION** (multiline, placeholder “Living-room media server”); **ROUTING ACTION** (radio/segmented option rows rather than a dropdown):
  - `Bypass VPN — keep this host on the physical network (BYPASS_VPN)`, supporting “In LocalFlow VPN Mode on Android 13+, excluded from LocalFlow's own tunnel. Never overrides a third-party VPN.”
  - `Through VPN — planned, not enforced by LocalFlow (THROUGH_VPN)`, supporting “Saved and shown as PLANNED. No route or tunnel change.”
- **Dynamic preview card** (primary-tinted, 10dp radius): updates on IP/policy/mode change. Examples: THROUGH_VPN → warning tint “THROUGH_VPN is a reserved policy. The rule will be stored and shown as PLANNED; LocalFlow will not modify routes or the LocalFlow tunnel for it.” Invalid/empty IPv4 → “Route preview: enter a valid IPv4 address to see what this Android mode can do.” Monitor Mode with valid IP → “Monitor preview: <ip> is saved as an observation target only. LocalFlow will not install a route or change another app's path. Diagnostic probes will use a network you select.” LocalFlow VPN Mode (API 33+) → “LocalFlow VPN preview: <ip> will be excluded from LocalFlow's own VPN interface so tunneled apps use the underlying network directly. This requires LocalFlow VPN to be active and does not affect a third-party VPN.” API < 33 → error/warning “Android 12 and lower cannot exclude individual routes from a LocalFlow VPN interface; this rule cannot be enforced on this device.” Third-party VPN active → warning “A third-party VPN is currently active. LocalFlow cannot override it; this rule will take effect only if LocalFlow VPN becomes the active VPN.”
- Validation: normalize IP with the shared IPv4 validator (same rules as Windows: single IPv4, no CIDR, reject unspecified/loopback/multicast/`255.255.255.255`; duplicate IP rejection); port empty or integer 1–65535; name fallback to IP; description trimmed. Inline errors in danger text directly above actions; sheet stays open on error. On save, dismiss, run engine mutation, show Snackbar (`Rule added: <name> (<ip>) — reconciling`, or PLANNED-specific message, or error). Editing preserves enabled state and ID; switching policy to BYPASS from THROUGH_PLANNED triggers reconcile; changing IP requires re-check duplicate and reconcile (old rule removed/new applied atomically at config level, runtime status recomputed).
- Delete confirmation: “Remove the exclusion ‘<name>’ (<ip>)? LocalFlow deletes the saved rule and, in LocalFlow VPN Mode, removes its exclusion from the LocalFlow VPN interface. It never modifies a third-party VPN or system routing table.” Danger **Remove** / **Cancel**.

#### 2.6.4 VPN Detection

**Purpose:** Report what Android can truthfully observe about VPN state, explain the platform limits, show a third-party VPN or LocalFlow VPN separately, and show LocalFlow's own VPN permission/runtime state.

**Top bar:** title **VPN Detection**; subtitle **What Android exposes about the active VPN connection, and what LocalFlow can and cannot see.** (Compact: 2 lines; keep screen name exact.)

**Content:**

1. **Caveat banner** (purple tint, shield icon): “Android tells apps whether the active network uses a VPN transport. It does not expose a third-party VPN's provider, owning app, route table, split-tunnel app list, or kill-switch state to ordinary apps. LocalFlow never claims it can change or bypass another VPN. Unsupported or blocked states are reported as BLOCKED_OR_FAILED or clearly marked unavailable.”
2. **Summary line:** e.g. “Active VPN network: 1 · LocalFlow VPN: not connected · Third-party VPN: detected” or “No active VPN network detected.” Avoid a fake “0 VPN-like interfaces” count based on NIC enumeration; use network transport facts.
3. **Status banner/card:**
   - Active VPN and owned by LocalFlow (`LocalFlowVpnService` session active + network transport VPN): success/primary tinted card with check icon “LocalFlow VPN is active — LocalFlow owns the device's VPN connection.” plus session details.
   - Active VPN and not LocalFlow (default network has `TRANSPORT_VPN` and no active LocalFlow session): warning tinted banner with shield icon “VPN tunnel active — Android reports an active VPN transport. This is not LocalFlow VPN, so LocalFlow cannot identify the VPN app or alter its routing. LocalFlow remains in Monitor Mode.” (If LocalFlow VPN Mode was requested but another VPN is active: warning “Another VPN is active. Connecting LocalFlow VPN will require replacing it through Android's VPN consent dialog.”)
   - No VPN: success-tinted card with check icon “No active VPN detected — The current default network is not using TRANSPORT_VPN.”
4. **Active VPN network card** (shown when active): header **Active VPN network** + purple `VPN` badge + state badge `ACTIVE`; sub “Android VPN transport” (or “LocalFlow VPN” for own); metadata grid: **DEFAULT NETWORK** (Yes/No), **OWNER** (“LocalFlow” if own; otherwise “Not exposed to ordinary apps”), **INTERFACE** (name if reported by `LinkProperties`, else “Not reported”), **INTERNET CAPABILITY** (Yes/No), **VALIDATED** (Yes/No/Unknown), **UNDERLYING NETWORK** (“Not exposed directly; observed via non-VPN network list” — Android does not expose a third-party VPN's underlying-network list to ordinary apps), **LINK ADDRESSES** (IPv4/IPv6 if reported), **DNS SERVERS** (if reported, or “Via system/underlying network”). Use conditional “Reported by Android” labels where fields can be absent/redacted. For own LocalFlow VPN add rows: **SESSION** `LocalFlow`, **VPN CONSENT** Granted, **FOREGROUND SERVICE** Running (systemExempted type), **UPSTREAM** Connected/Reconnecting/Blocked/Not configured, **ALWAYS-ON (LOCALFLOW VPN)** Yes/No from `VpnService.isAlwaysOn()` only on own service, **LOCKDOWN (LOCALFLOW VPN)** Yes/No from `isLockdownEnabled()` only on own service, **APP SCOPE** Disallowed list · N apps / Allowlist · N apps / All apps.
5. **LocalFlow VPN (own service) status card** (always visible, even if not active): state (`Not configured` / `Consent required` / `Disconnected` / `Connecting` / `Connected (upstream: …)` / `Reconnecting` / `Blocked fail-closed` / `Disconnecting`), buttons **Connect LocalFlow VPN** (disabled/absent unless feature flag/upstream configured) or **Disconnect**, **Open VPN settings** (system VPN settings via intent, with fallback if no handler), explanatory caption: user must select LocalFlow VPN in system VPN settings for always-on; system starts/kills/configures; if another VPN is active, system consent dialog will replace it. If LocalFlow VPN Mode is not available in the build: show neutral card “LocalFlow VPN Mode is not available in this build. LocalFlow is in Monitor Mode and does not create a VPN interface.” Do not show a disabled fake toggle without this explanation.
6. **Other networks while VPN is active** (if any): compact list of observed non-VPN networks: transport badge + label + IPv4 + interface, with caption “Observed via network callbacks. Android does not let LocalFlow ask the third-party VPN which underlying networks it uses.”
7. **“Detection capabilities on Android” card** (replaces Windows provider signature chips and process list): a two-column or grouped list:
   - **Detected:** active VPN transport on the default network; LocalFlow's own VPN session/consent/foreground state; own always-on and lockdown flags while LocalFlow VPN is active; non-VPN networks available to LocalFlow; socket reachability bound to a selected network.
   - **Not available to an ordinary app:** third-party VPN provider/product name; third-party VPN owner/package; third-party VPN routes or default-route ownership details; third-party allowed/disallowed app lists; third-party kill switch/lockdown setting; running VPN client process list; a Windows-style list of installed VPN adapters; changing another VPN's routing.
   - Caption: “Android exposes transport-level facts and public link/capability data only. Fields reported as ‘Not reported’ are absent or restricted by the OS/OEM, not inferred.”
8. No process list and no “Recognized provider signatures” Windows table. Optional future “If you are the VPN developer” documentation link is out of scope.

**Refresh:** automatic on network callbacks; manual refresh icon in top bar re-queries `ConnectivityManager` active/default network and updates ViewState. Empty state is the “No active VPN detected” card. Errors reading network state show danger banner with exception text (sanitized, no stack traces).

#### 2.6.5 Network Adapters

**Purpose:** Give an Android-native view of all networks LocalFlow can observe: active/default network, non-VPN networks (Wi-Fi, cellular, Ethernet, USB, etc.), and VPN networks, including addresses, routes, DNS, capabilities, interface names, and LocalFlow's own VPN interface when active. It preserves the Windows screen name but accurately describes Android's network model.

**Top bar:** title **Network Adapters**; subtitle **Networks and interfaces visible through Android's ConnectivityManager.**; refresh icon button.

**Content:**

1. **Summary line:** “<n> networks observed · active default: <Wi-Fi/Cellular/…> · VPN: <none / active / LocalFlow>” or “Gathering network state…”. If error → danger-colored summary + banner.
2. **Group heading “Wi-Fi, cellular & wired networks”** with caption “Non-VPN networks reported by Android. Transport labels come from NetworkCapabilities; addresses, routes, DNS and interface names come from LinkProperties.” List of network cards sorted by default first, then rank: Wi-Fi, Ethernet, USB, Cellular, other; stable tie-breaker on interface name/hash (do not show unstable hash to user; use stable ordering label).
   - **Network card** (`LfNetworkCard`): header network label (e.g., `Wi-Fi`, `Cellular`, `Ethernet`, `USB`, `Bluetooth`, `Satellite`, `Other network`) + badge `ACTIVE DEFAULT` if it is the system default network that LocalFlow currently uses (success) + capability chips `INTERNET`, `VALIDATED`, `NOT_METERED`/`METERED`, `NOT_ROAMING`, `VPN`; optional type chip e.g. `Wi-Fi` primary/primaryContainer. Description/interface: “Interface: wlan0” if reported, else “Interface not reported”. Metadata grid (2 cols compact, 4 cols expanded): **IPv4 ADDRESSES** (joined `LinkAddress` IPv4 strings or “None reported”), **IPv6 ADDRESSES** (or “None reported”), **GATEWAY** (default route gateway if `RouteInfo` default route has one; else “Not reported”), **DNS SERVERS** (joined or “None reported / system private DNS”), **INTERFACE** (name or —), **MTU** (reported `LinkProperties.mtu` if > 0, else “System default”), **PRIVATE DNS** (“Strict: <name>” / “Automatic” / “Off/Unknown” from `isPrivateDnsActive`/`getPrivateDnsServerName`), **PROXY** (HTTP proxy host:port if reported, else “None”), **ROUTES** (count of unicast routes, expandable list of destination → gateway/interface if user taps “Show routes”), **CAPABILITIES** (summary). Use expandable “Technical details” to avoid overloading mobile cards; primary card shows IPv4/gateway/DNS/interface/type.
   - **Wi-Fi optional details** when this network has a `WifiInfo` transport info: SSID (if the app holds required location/nearby permissions and the OS returns a real value; otherwise omit or show “Hidden — not requested” rather than asking for location in initial release), BSSID/MAC usually unavailable/randomized (do not request and never show a fake `02:00:00:00:00:00` as real), link speed (`linkSpeed` Mbps or unknown), frequency (MHz), RSSI dBm, Wi-Fi standard (API 30+ if available). Initial release recommendation: show **link speed, frequency, RSSI, Wi-Fi standard** only; omit SSID/BSSID/MAC from MVP to avoid location/nearby permissions. State that in the card caption/tooltip.
   - Cellular detail: do not claim carrier/radio type (5G/LTE) unless a permitted Telephony API is added; label by transport and capabilities.
3. **Group heading “VPN networks”** with caption “VPN network(s) reported by Android. Only one VPN connection can be active at a time. Third-party VPN providers and configuration are not exposed to LocalFlow.” Cards:
   - Active VPN network card (if any): header `VPN network` / “LocalFlow VPN” when own + `VPN` purple badge + `ACTIVE DEFAULT` if default; metadata: **OWNER** (“LocalFlow” / “Not exposed to ordinary apps”), **INTERFACE**, **IPv4/IPv6** if reported, **DNS SERVERS** if reported, **ROUTES** count/expandable if `LinkProperties` reports routes (if not reported, say “Not reported by Android”), **UNDERLYING NETWORKS** “Not exposed directly” (unless it is LocalFlow's own session: show own configured upstream interface/underlying network summary from `VpnRuntime`), **LOCALFLOW SESSION** if own (Connected/Reconnecting/Blocked).
   - If no VPN network: empty card “No active VPN network” / “No VPN transport is reported on the current default network. VPN apps that are installed but disconnected are not enumerable here.”
   - **When LocalFlow VPN is active (own interface)**: an additional `LocalFlow VPN interface` detail card from `VpnRuntime`/own builder snapshot: TUN interface name (if obtainable from own `LinkProperties` lookup for the VPN network; otherwise “Assigned by system”), session name “LocalFlow”, IPv4/IPv6 addresses assigned to TUN, route mode (`0.0.0.0/0` + optional `::/0`), excluded `/32` prefixes (IP rules), DNS servers assigned, app scope (`Disallowed list` with WI-FI_ONLY packages + own package; or `Allowlist` with THROUGH_VPN packages), upstream transport state (not credentials), underlying networks selected/protected sockets note. **Never show upstream credentials/keys here or in logs.**
4. **Footer caption:** “Android reports networks, not a raw Windows-style adapter table. Interface indices, LUIDs, metrics, and static adapter types are not public APIs. Fields disappear when the OS/OEM does not report them; LocalFlow never fabricates them.”
5. **States:** loading skeleton cards; empty non-VPN networks (rare: VPN only or airplane mode) with empty state; discovery error banner; auto-updating cards keep scroll position using stable keys derived from network identity (`Network` hashCode/interfaceName+transport, kept in memory only) so the list doesn't jump on capability updates every second.

#### 2.6.6 Diagnostics

**Purpose:** Let the user test an IPv4 destination with an optional TCP port, verify real reachability through an explicitly selected network using LocalFlow's own sockets, and get a plain-language diagnosis with honest attribution. It does not modify routing or test another app's sockets.

**Top bar:** title **Diagnostics**; subtitle **Verify network binding and test real reachability to any IPv4 destination.**; refresh not needed; context line under header or in form card.

**Content:**

1. **Form card `Test a destination`:**
   - **IPv4 DESTINATION** text field (placeholder `192.168.0.104`, monospace, error inline).
   - **TEST PORT (OPTIONAL, FOR TCP)** number field (placeholder `8096 (optional)`).
   - **NETWORK TO TEST** selector (exposed as radio rows/chips or dropdown; default = preferred active non-VPN network, falling back to system default if none):
     - Each observed non-VPN network: label e.g. `Wi-Fi · wlan0 · 192.168.0.110 (bound socket)`. In LocalFlow VPN Mode the selector still lists underlying non-VPN networks with a bound socket, plus **System default (may use active VPN; unbound control)**. It does **not** offer a “via LocalFlow VPN” option in v1: LocalFlow excludes its own app from its VPN tunnel, so an own-app socket cannot honestly represent tunneled-app traffic. An IP-rule exclusion is verified only where the engine has actual proof; the Diagnostics form shows a note when a matching IP rule exists (“Rule status reflects LocalFlow VPN plan evidence; this diagnostic tests LocalFlow's own socket on the selected network”), and the rule card's **Test** runs the same bound-path diagnostic on the best available non-VPN network. Do not claim the app's socket used the LocalFlow TUN when it did not.
     - **System default / unbound control**: label “System default (uses Android's default network, possibly a VPN) — unbound control”; helper caption changes based on active default transport.
   - **Run diagnostics** primary button (search icon), trailing/below fields on compact; disabled while running with progress indicator. Field errors inline; no modal.
   - Caption below: “LocalFlow validates the /32 host rule only in LocalFlow VPN Mode. On Android, diagnostics test real TCP reachability from LocalFlow's own socket bound to the selected network (or from the system default network for the unbound control). They do not inspect another app's traffic, raw routing table, or third-party VPN configuration. A port test proves only that the destination accepted LocalFlow's connection; no port means there is no TCP probe.”
2. **Context row:** selected network label + active default/VPN status + rule existence hint (“IP rule: enabled BYPASS_VPN” or “No matching IP rule” — if matching, show chip/link to IP Rules). If no non-VPN networks exist, the selector offers only System default and a warning caption “No underlying non-VPN network was observed; only an unbound system-default test is available. If a VPN is active, this tests the VPN path.”
3. **Status line:** idle “Idle — enter a destination and run diagnostics.”; running “Running diagnostics for <ip>…”; done “Completed at HH:mm:ss · <OUTCOME>” colored by outcome; invalid “Invalid destination: …” / “Invalid test port: …” danger text; engine error danger.
4. **Result cards** (shown newest run; optional history list below):
   - **Verdict card** (`LfVerdictCard`): large status badge and title + one-paragraph plain explanation. Status vocabulary: `CONNECTIVITY_VERIFIED` (probe succeeded on the intended path and, for LocalFlow VPN rules, the rule/path was verified), `BLOCKED_OR_FAILED` (test failed or intended path could not be verified), `ROUTE_APPLIED` (LocalFlow VPN interface/tunnel configured and active for the rule, but end-to-end reachability was not proven), `CONFIGURED` (reachable/checked in Monitor Mode without enforcement, or no enforcement path exists). In Monitor Mode, the verdict card must include a neutral chip/caption “Diagnostic observation · no routing enforcement”; reaching a host does not claim LocalFlow bypassed anything. In LocalFlow VPN Mode, a successful bound-probe result that isn't for the LocalFlow TUN path must not be labeled as verifying the LocalFlow tunnel for the rule.
   - **Warnings card** (warning tint; danger stroke when blocked): bullet warnings from engine (e.g., “A third-party VPN is active. LocalFlow cannot verify or change its routes.”).
   - **Selected path & binding card:** rows Destination; Test scope (“LocalFlow socket only”); Path kind (“Network-bound socket” / “Unbound system default” / “LocalFlow VPN interface” for own-rule checks only); Selected network (label + interface if known); Default network type (“Wi-Fi”/“Cellular”/“VPN network”/…); VPN transport active (Yes/No); Socket bound to selected network (Yes/No; “Failed: <error>” if not); Local socket address (actual local IP:port captured after connect, else —); Expected physical/underlying network (label); Expected gateway (if known; else “Not reported by Android”).
   - **Actual destination connectivity card:** TCP test rows: destination `ip:port`, selected network, TCP result (“Connected in N ms · actual source <local ip:port>” or “FAILED — <friendly message>”); Unbound control result only when the bound TCP attempt fails due to permission/bind restrictions: label “System default control (unbound socket)”, result. If failed due to timeout/refused, mark “Not run (failure is not a permission/binding error)” or omit row; do not imply control was run. Optional **UDP send test** row only if enabled: “Sent N bytes to ip:port · send accepted; delivery not proven” or failure; no “success” status. **ICMP echo** row: info text “Not available to ordinary Android apps. Add a TCP test port for a definitive service probe.” **Gateway control probe** row: “Not available on Android (no public ICMP/ARP helper).” Separate paragraph `reachabilityDetail` from engine.
   - **Diagnosis card** (if `failureKind`/`failureLayer` present): tinted card (danger for platform/VPN policy, warning otherwise); rows Failure kind (product token, e.g., `permission_denied`, `filtered`, `bind_failed`, `timeout`, `refused`, `unreachable`, `network_down`, `tunnel_unavailable`, `route_missing`, `route_not_enforced`), Failure layer label, Diagnosis paragraph. Android labels: `probe_bind` → “LocalFlow probe / network binding”; `local_filter` → “Active VPN, lockdown or platform restriction — outside LocalFlow”; `localflow_tunnel` → “LocalFlow VPN tunnel / upstream”; `route` → “LocalFlow rule / tunnel path”; `network` → “Network route / link”; `destination` → “Destination device or port”; `none` → “None”.
   - **Report footer:** “Checked <date time>. Sockets used by this test belong to LocalFlow; Android routing for other apps is not changed. A TCP success proves only reachability from this device/network to that port at this time.”
5. **History (optional, recommended):** “Recent diagnostics on this device” card listing last 5–10 runs (destination, port, network label, outcome badge, time), tap to reload report from Room/history; “Clear history” in overflow/Settings. History is local-only and excluded from export bundle.
6. **Empty/initial state:** before first run, no result cards; help caption and form; if opened via deep link with a prefilled IP rule, optionally prefill destination/port from a selected rule but still require Run. If engine already has a latest rule test report, offer “Last result” card (not auto-run).

#### 2.6.7 Settings

**Purpose:** Configure operating mode, Android VPN consent/session controls, background/notification behavior, logging, configuration export/import, and view honest platform limitations/about information. Only show controls that do something real.

**Top bar:** title **Settings**; subtitle **Operating mode, VPN connection, monitoring, notifications, privacy and configuration files.** on compact use two lines; scrollable grouped column (max width ~840dp centered/expanded).

**Content (cards in this order):**

1. **Operating mode card** (replace Windows “Startup & background”/“Elevated Administrator Mode” conceptual group):
   - Status summary row/hero: current effective mode badge (`MONITOR MODE` primary/primaryContainer or `LOCALFLOW VPN MODE` success/successContainer) + one-sentence meaning.
   - Mode selector: two large `LfRadioRow`s / cards:
     - **Monitor Mode** — “Observe networks, detect VPN transports and run diagnostics. LocalFlow does not create a VPN interface and does not change any app's traffic. No VPN permission is needed.”
     - **LocalFlow VPN Mode** — “LocalFlow becomes the device's only VPN connection using Android VpnService. Requires your consent and a configured upstream tunnel; Android will replace any other active VPN.” The row is selectable only when the build has LocalFlow VPN enabled **and** an upstream tunnel profile is configured. If the feature flag is off, show the row disabled with badge `UNAVAILABLE IN THIS BUILD`; if enabled but no upstream profile exists, show it disabled with badge `SETUP REQUIRED` and caption “An upstream tunnel profile is required before LocalFlow VPN can be enabled.” Do not allow saving VPN Mode without the ability to configure it, and never auto-connect or auto-replace another VPN.
   - When switching to LocalFlow VPN Mode: confirmation dialog explaining one-VPN-at-a-time and third-party VPN replacement; persist mode only after confirm; if already prepared/active VPN handling per §3.11. Switching to Monitor Mode while LocalFlow VPN active must disconnect LocalFlow VPN first (confirm; action stops service, system restores network).
   - **LocalFlow VPN session sub-card** (if feature enabled; otherwise info card):
     - Rows/status: **VPN PERMISSION** (`Granted` / `Not granted` / `Revoked` / `Prepared` nuance — display from `VpnService.prepare` result and own runtime, not persisted as permanent truth), **SESSION** (Disconnected/Connecting/Connected/Reconnecting/Blocked fail-closed/Disconnecting), **UPSTREAM** (Connected/Connecting/Reconnecting/Unavailable/Not configured), **FOREGROUND SERVICE** (Running — VPN type / Stopped), **ALWAYS-ON (LOCALFLOW VPN)** (On/Off/Unknown when disconnected; only trustworthy from own `isAlwaysOn()` while active), **LOCKDOWN (LOCALFLOW VPN)** (On/Off; own `isLockdownEnabled()`).
     - Primary action **Connect LocalFlow VPN** / tonal **Disconnect** (disabled while transitioning). Connect flow: if another VPN active, system `VpnService.prepare` UI handles consent/replacement; on result OK, start foreground service with `ACTION_CONNECT`; if canceled, stay disconnected and show Snackbar “VPN permission was not granted; LocalFlow VPN was not started.” Never start service without prepare OK.
     - Secondary text action **Open Android VPN settings** (or “VPN settings” deep link via `Settings.ACTION_VPN_SETTINGS` wrapped in try/catch; if unavailable show Snackbar). Another text action **Open app battery settings** (`Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` or application details; do not silently request exemption).
     - Captions: “Android allows one active VPN connection per user profile. Connecting LocalFlow VPN replaces another active VPN through the system dialog. Third-party VPN apps cannot run simultaneously with LocalFlow VPN. Always-on and ‘Block connections without VPN’ are controlled by Android Settings, not by LocalFlow; LocalFlow cannot enable them programmatically.” Also “If LocalFlow VPN disconnects, apps return to normal Android networking; per-app fail-closed blocking cannot be guaranteed without the VPN service running.”
2. **Tunnel scope card** (LocalFlow VPN Mode only; hidden or info in Monitor Mode):
   - Recommended default **All apps except WI-FI ONLY** (disallowed list): “Every app uses LocalFlow VPN except apps marked WI-FI ONLY and LocalFlow itself. DEFAULT and THROUGH VPN both use LocalFlow's tunnel. WI-FI ONLY apps genuinely bypass LocalFlow VPN.” Radio option alternative **Only THROUGH VPN apps** (allowlist; only if product approves): “Only apps marked THROUGH VPN use LocalFlow VPN; WI-FI ONLY and DEFAULT bypass it. Fewer apps are tunneled, but DEFAULT no longer follows LocalFlow VPN.” Changing scope requires re-establishing the LocalFlow VPN interface; confirm dialog with impact text; disabled in Monitor Mode with caption “Scope is applied only while LocalFlow VPN is active.”
   - API capability warning when LocalFlow VPN Mode selected on API < 33: “IP rule exclusions inside the LocalFlow tunnel require Android 13 (API 33) or newer (`excludeRoute`). On this device, BYPASS_VPN IP rules remain configured but cannot be enforced in LocalFlow VPN Mode.” (If minSdk raised to 33, omit.)
   - Caption: “Disallowed or allowed app lists are fixed when the VPN interface is established. LocalFlow re-establishes its VPN interface after policy edits. Selected packages are validated as installed; missing packages cannot be added.”
3. **Background, monitoring & notifications card:**
   - **Background monitoring** explanatory row, not a deceptive switch: Monitor Mode cannot run a real-time indefinite service; engine monitors while the app process is alive and schedules WorkManager periodic snapshots. Provide **Periodic background check** selector: `Off`, `Every 15 minutes`, `Every 30 minutes`, `Every 1 hour`, `Every 6 hours` (WorkManager minimum ~15 min, execution inexact, subject to Doze/OEM battery management; show “Best effort — Android may delay or skip runs”). Persist as `backgroundCheckMinutes`; reschedule unique periodic work. In LocalFlow VPN Mode with an active VPN foreground service, live callbacks run while the service is alive; background WorkManager is primarily for when VPN is off or app process dead.
   - **Warn when an exclusion fails** switch (`notifyOnFailure`, default true) + notification permission status row. If `POST_NOTIFICATIONS` is not granted on API 33+, show caption “Android notification permission is off. LocalFlow cannot post failure notifications until you allow notifications.” with **Allow notifications** button that requests permission via launcher; if denied/permanently denied, offer **Open app notification settings**. In-app Snackbars/banners work regardless.
   - **Automatic recovery** switch (`autoRecovery`, default true): caption in Monitor Mode “No routes are installed in Monitor Mode; this setting has no effect there.” In VPN Mode: “When LocalFlow VPN is active, reconnect the upstream tunnel and re-establish the LocalFlow VPN interface after network changes; while the VPN foreground service is alive. Android may stop any app; if the VPN is stopped, normal networking resumes.” Do not claim Windows-style route repair.
   - **Foreground VPN notification** fixed info row (when feature enabled): “While LocalFlow VPN is active, Android requires an ongoing notification. You can disconnect from the notification or system VPN dialog. Do not disable the channel if you want direct disconnect access.” Button **Notification settings** opens `Settings.ACTION_APP_NOTIFICATION_SETTINGS` for the app.
   - **Start with Android / Always-on VPN** info row (instead of fake “Start with Windows”): “LocalFlow cannot register itself as Android's always-on VPN. To start LocalFlow VPN automatically, select LocalFlow in Android Settings → Network & internet → VPN → LocalFlow → Always-on VPN. Android starts the service; LocalFlow does not control the switch. Block connections without VPN is a device-wide user setting and can interrupt apps not using the VPN.” Button **Open VPN settings** (same intent as above).
4. **Monitoring, logging & diagnostics card:**
   - **LOG LEVEL** selector `debug`, `info`, `warn`, `error` (default `info`) with caption “Debug records detailed state transitions. Logs are stored locally on this device; review before sharing.” **Log retention** info (e.g., local rotating file up to 2 MiB × 1 backup + in-memory recent entries, matching Windows concept) or selector if implemented.
   - Actions: **Run verification now** (tonal, search icon; calls `reconcile(Trigger.MANUAL_VERIFICATION)`), **Reapply policies now** (tonal, shield icon; Monitor Mode re-evaluates; LocalFlow VPN Mode re-establishes the tunnel interface when the VPN session is active; the button is disabled with supporting text “Requires LocalFlow VPN to be active to reapply tunnel settings” while the session is inactive), **Export logs** (outlined, share via SAF `CreateDocument("text/plain")` or share sheet with FileProvider; never log credentials). Optional **Clear diagnostic history**.
5. **Configuration files card:**
   - Data storage row: “Stored privately in this app's internal storage” + actual `filesDir` path in selectable mono text or omit path (less useful on Android). Show “Schema version 1 · No VPN credentials or secrets are stored.”
   - Caption: “Files: settings (DataStore), ip_rules and app_rules (Room), logs, and optional diagnostic history. Export creates a LocalFlow JSON bundle containing settings, IP rules and app policies. Runtime VPN/session status, route/tunnel state and logs are not included. All local writes are transactional/atomic; export writes through Android's document picker.”
   - Buttons in 1-column compact/2-column expanded: **Export configuration…** (primary/tonal, download icon; launches `ActivityResultContracts.CreateDocument("application/json")`, suggested name `localflow-config.json`; writes bundle JSON off main thread; on error preserve user file state and show Snackbar error) and **Import configuration…** (outlined, upload icon; launches `OpenDocument` with JSON MIME; read with size cap e.g. 2 MiB, parse/validate before replacing; on success show `LfConfirmDialog`: “Import ‘<file>’? Existing settings, IP rules and app policies are replaced. Runtime VPN state is not included. If the file is invalid, nothing changes.” Confirm **Import** / **Cancel**; on success engine imports + reconciles, Snackbar “Configuration imported from <file>”; on failure show specific validation error and leave existing config unchanged). A **Reset settings/rules** action is not included in v1 (export/import and manual deletion cover migration/cleanup).
   - Schema compatibility note in caption or expandable: “Bundles follow the LocalFlow bundle shape (`app`, `version`, `exportedAt`, `config`, `rules`, `appRules`). Windows-origin bundles import where fields are valid; Android-only fields are ignored/normalized; invalid rules are dropped or defaulted consistently and reported in the import result summary.” (Actual import result summary should list counts imported/skipped; implement as part of engine import.)
6. **About LocalFlow card:**
   - Version (`BuildConfig.VERSION_NAME` + versionCode), Platform (“Android <release> · API <sdkInt>”), Device (“<manufacturer> <model>” maybe Build.MODEL), Package (`applicationId`), Operating mode.
   - “Network observation” row: “Android ConnectivityManager NetworkCallbacks, NetworkCapabilities, LinkProperties; no root.”
   - “Diagnostics engine” row: “Bound TCP sockets via Network.bindSocket, optional unbound system-default control; UDP secondary observation only if enabled; ICMP unavailable to ordinary apps.”
   - “VPN engine” row: “Android VpnService with foreground notification (LocalFlow VPN Mode only). One VPN per user profile; LocalFlow cannot modify third-party VPN routing. Upstream: <Configured engine name / Not configured / Not available in this build>.” (No secrets.)
   - “Not supported” row/list: “Controlling or reading a third-party VPN's routes or app split tunneling; overriding a third-party VPN while it is active; fail-closed blocking of another app when LocalFlow VPN is not running; raw ICMP diagnostics; Windows-style adapter/route-table installation; binding another app's sockets to Wi-Fi; root-based workarounds.” Keep honest.
   - Honesty paragraph: “LocalFlow does not claim universal VPN compatibility. On Android, only LocalFlow's own VPN interface is under LocalFlow's control; third-party VPN behavior is outside LocalFlow. Anything not verified is reported as CONFIGURED, ROUTE_APPLIED or BLOCKED_OR_FAILED with a reason.”
   - Links (optional): Open-source licenses (list dependencies), Privacy (local-only data statement), Send feedback/mailto only if product has address (do not invent contact details). No fake social links.
7. **Footer:** “LocalFlow <version> · Direct LAN routing” muted; tappable logo may scroll to top/no-op, not a fake action.

**Settings behavior rules:** every switch/selector reads from `Settings` in `StateFlow` and writes via `engine.updateSettings`; use a local `sync` guard or state-driven UI so recomposition doesn't bounce toggles. Disable a control while its async update is in flight, show Snackbar success/failure, and roll back the UI to actual persisted state on error. Side-effect toggles (mode switch, tunnel scope, WorkManager schedule, notification permission) call explicit engine/use-case methods, not raw repository writes from the composable. Deep links to system settings guard against `ActivityNotFoundException` and show a Snackbar fallback.

### 2.7 Reusable component catalog

| Component | Purpose / key parameters | Visual rules |
|---|---|---|
| `LocalFlowTheme` | Wraps M3 + extended colors, typography, shapes | Dark-only; no dynamic color; edge-to-edge safe. |
| `LfTopAppBar` | Screen title (and optional subtitle), navigation icon for drawer/back, actions, mode chip | `#0D1119` or background surface, light icons, title 22–24sp Bold, supporting text 13sp muted if two-line large bar; apply status bar insets. |
| `LfScreenScaffold` | Standard content padding/insets/scroll/background/snackbar host | `#0B0E14` background; accounts for nav bar, IME, cutouts; optional pull-to-refresh. |
| `LfStatCard` | Eyebrow label, 27sp Bold value, caption/subtext, accent dot, optional click | Surface #111722, radius 12, 1dp #222D40, 16dp padding, 10dp accent dot; equal heights in grid; `semantics(mergeDescendants)` so TalkBack reads label+value+sub. |
| `LfSectionCard` / `LfCard` | Optional title (15sp Bold) + content slot | Surface, radius 12, border, 16dp padding; no heavy shadow; vertical spacing 8–12. |
| `LfTintedCard` / `LfInfoBanner` | Semantic container for info/success/warning/danger/primary/purple | Tinted opaque container, 1dp semantic stroke, optional icon, message, optional trailing action/link; radius 10; message wraps; icon 18–20dp; do not rely on color alone. |
| `LfBadge` / `LfStatusBadge` / `LfPolicyBadge` | Small label + optional dot; status/policy semantic colors | 6dp radius; bold 10.5sp; padding 8×3–4dp; text always included; use `FlowRow` for multiple badges. |
| `LfKeyValueRow` | Label (left/top) and selectable value (right/bottom) | Eyebrow label (or 12.5sp muted on wide layouts), value body/bodySmall; compact stacks vertically label above value; expanded may use 160–180dp label column. Values wrap, monospace when technical. |
| `LfMetaGrid` | 2×2 or 4-column metadata blocks used on cards | Eyebrow label + 12.5–13sp value; 2 columns compact, 4 columns ≥ 600dp when content permits, otherwise 2; horizontal dividers optional. |
| `LfNetworkBadge` / transport chips | Wi-Fi/Cellular/Ethernet/USB/VPN capability chips | PrimaryContainer / semantic containers; uppercase small badges or compact chips 6dp radius. |
| `LfPrimaryButton`, `LfTonalButton`, `LfOutlinedButton`, `LfTextButton`, `LfDangerButton` | Consistent button hierarchy with loading state | Height ≥48dp, 8dp radius, icons 18dp leading, label + optional progress replaces icon while loading and disables repeated taps. |
| `LfIconButton` | Icon-only action with contentDescription and optional tooltip | ≥48dp touch target; used for top-bar refresh/settings; not for primary/destructive list actions on compact. |
| `LfSearchField` | Search with leading search icon, clear action, placeholder | `LfInput` fill, 8dp radius, 48dp min height, IME search, persists across recomposition; contentDescription. |
| `LfAppIcon` | App icon loader from PackageManager with memory/disk cache + monogram fallback | 40dp list / 36dp row / 48dp picker; rounded 10dp `clip`; adaptive icon foreground/background compose correctly; fallback first letter/monogram on SurfaceAlt with primary text; no network image loading. |
| `LfPolicyRadioList` | Policy selector for add/edit sheets with title + explanation + badge | Entire row selectable ≥56dp; radio button at start; semantic `Role.RadioButton`; selected row container tint + primary border; two disabled/explained options only when relevant. |
| `LfRoutePreview` | Live preview card inside IP editor | PrimaryContainer fill; updates from mode + validation + draft; warning/purple tint when PLANNED/unsupported; never a fake success. |
| `LfWarningBox` | Inline warning inside cards with optional **Approve** action | WarningContainer fill, warning stroke; warning icon + wrapping text + action that wraps below on narrow widths. |
| `LfEmptyState` | Icon, title, message, optional action | Centered within card, 28dp line icon, title 14sp Bold, caption centered, generous padding 20–26dp. |
| `LfConfirmDialog` | Title, content slot, confirm/cancel labels, danger flag | M3 AlertDialog styled with surface/radius 12; danger confirm uses danger button; confirm action dismisses before suspending work; no blocking UI. |
| `LfEditorSheet` / full-screen editor scaffold | Form container with top app bar, scroll, `imePadding`, sticky actions | Compact: full-screen dialog or `ModalBottomSheet` with expanded state; actions at bottom or in top bar, scrollable content, unsaved-edit draft in `SavedStateHandle`; predictive back closes sheet. |
| `LfSnackbarHost` | App-wide ephemeral notifications and errors | Uses `SnackbarHostState` above nav bar/IME; warning/error variants use semantic colors; replace Windows toast copy logic (“Done” fallback → meaningful action result). |
| `LfProgressRow` / skeleton | Indeterminate loading for refresh/scan/diagnostics | Small circular indicator + label; skeleton blocks for stat cards on first load; no blocking modal spinner. |
| `LfCopyableValue` | Selectable/copyable technical text (IP, package, logs) | `SelectionContainer` + optional copy icon with contentDescription; monospace for technical values. |

### 2.8 Accessibility, content, and interaction standards

- **Contrast:** body text `#E8ECF4` on `#0B0E14`/`#111722` is strong; muted `#8B96A9` is for supporting text; faint `#647085` must not be the only color for essential information (use at ≥12sp bold for non-critical eyebrows, prefer muted when in doubt). Semantic badges pair color with explicit text and, where useful, icon/dot. Test with Android Accessibility Scanner/TalkBack and UI Automator contrast checks.
- **Touch & semantics:** 48dp minimum targets, 8dp separation; `contentDescription` for icon-only controls, app icons described by adjacent label or null if decorative; `semantics { heading() }` on page/card titles; `stateDescription` for switches/radios; status cards merged so TalkBack reads label + value + sub; `liveRegion` on Snackbar/status line for async diagnostics; `testTag`s for stable tests. Do not use color alone for selected nav; selected label/icon is bold/primary and `selected` semantics set.
- **Font scaling & long text:** test at 200% font scale; no fixed-height containers that clip multiline text; badges and rows wrap via `FlowRow`; long package/interface names use `maxLines` with ellipsis only for non-critical secondary labels, and full value available via copy/expand/details. IP/port/technical lines should not break mid-address if avoidable; use `softWrap=false` + horizontal scroll/copy in monospace rows where necessary.
- **Orientation/hardware:** no orientation locks; support portrait/landscape, tablets/foldables, split screen, keyboard, RTL (use `start/end`, `padding(start=…)` rather than absolute left/right; icons mirror where directional). LocalFlow copy is English initially, but place all strings in `res/strings.xml` with plurals; avoid concatenated sentences and support future localization. UDP/technical units use locale-independent formatting for IPs/ports/durations.
- **Feedback:** action results use Snackbar with specific result text from engine (never silent success); blocking errors use inline banners/cards, not toast-only; destructive actions always confirm; refresh/probe buttons show loading state and prevent duplicate submission; monitor refresh updates are subtle (last-updated text) and never steal focus or spam TalkBack.
- **Content voice:** short, factual, technical; no marketing hyperbole; status copy explains the “why” (e.g., “Because Android allows only one VPN at a time, connecting LocalFlow VPN will replace the active VPN.”). Keep Windows terms and strings where meaning survives. When Android differs, write Android-specific detail but never reuse a Windows claim that is false on Android.

### 2.9 Frontend ↔ backend communication contract

#### Commands, state, and flows

```text
Compose screen ──(event)──▶ ViewModel ──(engine method)──▶ LocalFlowEngine
      ▲                                                        │
      └──────── collectAsStateWithLifecycle(UiState) ◀── StateFlow<EngineView>
                                                               │
     Repositories / AndroidNetworkDataSource / ProbeRunner / VpnController
                                                               │
                         LocalFlowVpnService (same process) ◀──┘ intents + shared StateFlow runtime
```

- **Engine facade:** `LocalFlowEngine` is an interface in a domain module with production implementation in `core/data` or `network` wiring. It exposes `val view: StateFlow<EngineView>`, suspend functions for commands (`reconcile(trigger)`, `addIpRule`, `updateIpRule`, `deleteIpRule`, `setIpRuleEnabled`, `testIpRule`, `diagnose`, `addAppRule`, `updateAppRule`, `setAppRuleEnabled`, `deleteAppRule`, `approveAppPackage`, `updateSettings`, `setOperatingMode`, `setTunnelScope`, `reapplyAll`, `exportBundle`, `importBundle`, `refreshInstalledApps`), and `suspend fun awaitIdle()` only for tests. VPN connect/disconnect are driven through the small `VpnSessionUseCase` + `VpnController` pair (because system consent is an Activity result, not a pure suspend call); they still update the same engine/runtime state flows and are validated against the engine's current view. Commands return a typed `EngineResult<T>` (success value or `LocalFlowError` with user message + optional technical detail) and never throw raw exceptions to UI.
- **State ownership:** `LocalFlowEngine` receives platform events from `AndroidNetworkDataSource` (callbacks), `LocalFlowVpnService` runtime updates, and repositories (settings/rules changes). It serializes reconcile/mutations with a `Mutex` and recomputes `EngineView` (immutable data classes with `persistentList`/copies). Each screen's ViewModel maps via pure `toXUiState()` functions and combines one-off UI events. This mirrors Windows UI → `engine.Engine` + 1.2 s `applyView` refresh, but replaces polling with `StateFlow` updates while still scheduling UI refresh labels from `lastReconcile`.
- **UiState shape:** immutable data classes with explicit `Loading`/`Content`/`Error` or nullable content + `isLoading`; no Android `Context`, `Network`, `Socket`, or framework objects in UiState. Example:

```kotlin
data class DashboardUiState(
    val isLoading: Boolean = true,
    val mode: OperatingMode = OperatingMode.MONITOR,
    val vpnSession: VpnSessionUi = VpnSessionUi.Inactive,
    val activeVpn: VpnObservation = VpnObservation.None,
    val primaryNetwork: NetworkCardUi? = null,
    val ipSummary: IpSummaryUi = IpSummaryUi.Empty,
    val appSummary: AppSummaryUi = AppSummaryUi.Empty,
    val appRulesPreview: List<AppRulePreviewUi> = emptyList(),
    val ruleHealth: List<RuleHealthUi> = emptyList(),
    val banners: List<BannerUi> = emptyList(),
    val activity: List<ActivityUi> = emptyList(),
    val lastUpdatedLabel: String = "Waiting for first check…",
)

class DashboardViewModel @Inject constructor(
    private val engine: LocalFlowEngine,
    private val formatTime: TimeFormatter,
) : ViewModel() {
    val uiState: StateFlow<DashboardUiState> =
        engine.view.map { it.toDashboardUiState(formatTime) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    fun onRefresh() = viewModelScope.launch {
        when (val result = engine.reconcile(Trigger.MANUAL_REFRESH)) {
            is EngineResult.Success -> engine.emitUiMessage("Network state refreshed")
            is EngineResult.Failure -> engine.emitUiMessage(result.error.userMessage, UiMessageKind.ERROR)
        }
    }
}
```

Composable side:

```kotlin
@Composable
fun DashboardRoute(viewModel: DashboardViewModel = hiltViewModel(), onOpenSettings: () -> Unit, onOpenApps: () -> Unit, onOpenRules: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val message by viewModel.messages.collectAsStateWithLifecycle()
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it.text); viewModel.messagesConsumed(it.id) } }
    DashboardScreen(state = state, snackbarHostState = snackbar, onRefresh = viewModel::onRefresh, onOpenSettings = onOpenSettings, onOpenApps = onOpenApps, onOpenRules = onOpenRules)
}
```

- **UI messages:** `LocalFlowEngine` exposes `SharedFlow<UiMessage>`/channel (or each ViewModel maps command results) for ephemeral Snackbars. The engine also records meaningful events in `Activity` for Dashboard and logs; Snackbar text must come from the command's actual result (e.g., “Configuration imported: 3 IP rules, 2 app policies; 1 rule skipped”), not a generic “Done.”
- **Navigation communication:** ViewModels emit navigation intents as state (e.g., `openRuleId`/`openReportId` consumed via `LaunchedEffect` + `onConsumed`) or Composables call navigation lambdas passed from the NavHost; no `Context.startActivity` from ViewModels. For system flows (`VpnService.prepare`, SAF export/import, notification permission, VPN settings), an Activity-scoped `ActivityResultLauncher` lives in the Composable/route and sends the resulting data/URI back to the ViewModel as a typed event (`VpnConsentResult`, `ExportUri`, `ImportUri`, `NotificationPermissionResult`). This keeps Activity results lifecycle-correct and testable via fakes.
- **Concurrency:** engine mutation/reconcile work runs on an injected single-thread/limited dispatcher (or `Dispatchers.IO` plus `Mutex`); diagnostics and export run off main; Room/DataStore suspend APIs; no `GlobalScope`; ViewModel launches only viewModelScope; service owns its own `CoroutineScope(SupervisorJob() + Dispatchers.IO)` and cancels it on destroy/revoke. Use `withTimeout` for probes and backend calls; stale events after navigation are ignored via structured cancellation.
- **Error model:** `LocalFlowError` sealed categories (`Validation`, `Storage`, `Permission`, `VpnConsent`, `VpnRuntime`, `Probe`, `PlatformUnsupported`, `Unexpected`) with `userMessage` and `debugDetail` (full detail only in logs, never stack traces in UI). ViewModels map to inline field errors, banners, or Snackbars.
- **Service communication:** same-process `VpnRuntime` singleton (`StateFlow<VpnRuntimeState>`) injected by Hilt into both `LocalFlowEngine` and `LocalFlowVpnService`. `VpnController` exposes `prepareIntent(context)` (delegating to `VpnService.prepare`) and sends explicit intents to `LocalFlowVpnService` (`ACTION_CONNECT`, `ACTION_DISCONNECT`, `ACTION_RECONNECT`, `ACTION_APPLY_POLICY`). `LocalFlowVpnService.onStartCommand` validates the action, transitions runtime state, and returns `START_NOT_STICKY` for manual sessions (system always-on restarts are handled by the system calling the service; if always-on support is offered, return `START_STICKY` as appropriate and always rebuild from persisted config). Intent extras are non-sensitive primitives (desired generation/policy version), never configs with user data if avoidable; service loads config from repository. No Binder is required; if a future separate-process design is chosen, replace this with an explicit AIDL/Messenger contract and document it here.
- **Persistence across process death:** Compose form drafts use `SavedStateHandle`/`rememberSaveable`; engine rebuilds ViewState from repositories + ConnectivityManager + service runtime on process start; UI never assumes an in-memory command result survived.
---

## 3. Android networking backend

### 3.1 Platform model: what LocalFlow can observe and what it can control

Android networking is network-oriented, not adapter/route-table-oriented. Apps get `Network` objects from `ConnectivityManager` callbacks; the system chooses a default network per app/UID, which may be a VPN network. Public APIs expose `NetworkCapabilities` (transports, capabilities, link estimates, optionally transport-specific info) and `LinkProperties` (interface name, link addresses, routes, DNS, MTU, private DNS, proxy). There is no public Windows-style API for an app to enumerate every NIC with ifIndex/LUID/metric, read or rewrite the system IPv4 routing table, or ask “which route would another app's socket use.”

`VpnService` is the one sanctioned control point: an app with user consent can create a TUN interface, describe routes/addresses/DNS and allowed/disallowed packages to the system, and then read/write raw IP packets on the TUN fd. The system installs the VPN interface as the default VPN network, and all apps except those disallowed (or only those allowed, depending on list mode) route through it. The VPN app must itself carry packets to a remote gateway (or intentionally handle them; dropping them is a blackhole, not a VPN).

**One VPN slot per user/profile.** Establishing a new `VpnService` interface deactivates the active one; `VpnService.prepare()` stops the prepared status of another VPN app and returns a consent intent. There is no public API for an ordinary app to run as a sidecar to another VPN, to add routes to another VPN's interface, or to add a package to another VPN's allowed/disallowed list. Work profiles are separate users; LocalFlow installed in the personal profile cannot manage work-profile apps or the work-profile VPN, and vice versa.

**Modes in this blueprint:**

| Aspect | **Monitor Mode** (first release, default) | **LocalFlow VPN Mode** (optional later phase; feature-flagged) |
|---|---|---|
| Creates `VpnService` | No | Yes, `LocalFlowVpnService` is the sole active VPN while connected |
| Works alongside third-party VPN | Yes, as an observer/diagnostic tool only | No; third-party VPN cannot coexist |
| Needs upstream tunnel | No | **Yes** — a real, encrypted upstream (protocol/library not selected in this blueprint). A drop-only TUN is not a shippable mode. |
| Can affect routes for other apps | No | Only through LocalFlow's own VPN interface: default-route tunnel, `excludeRoute` IP exclusions (API 33+), allowed/disallowed app lists, DNS/tunnel policy |
| Can apply app policies | No (`CONFIGURED`, saved only) | Yes relative to LocalFlow VPN: disallowed-list mode gives real `WI-FI_ONLY` bypass; `THROUGH_VPN`/`DEFAULT` tunnel; allowlist variant optional |
| Background lifetime | Process alive + WorkManager best-effort snapshots; no indefinite FGS | VPN foreground service keeps process/service alive while active; system-managed always-on optional later |
| Fail-closed behavior | None (no enforcement claims) | While service is up without upstream, tunneled packets are not forwarded (drop/block); if user/system stops the VPN, allowed apps return to normal networking (not fail-closed) |
| Root/privileged | None | None; consent via `VpnService.prepare()`, foreground service |

### 3.2 VPN detection on Android

#### 3.2.1 Observation design

`AndroidNetworkDataSource` (application-scoped) holds a single set of `ConnectivityManager` callback registrations and emits immutable `NetworkObservation` snapshots to the engine. VPN detection uses **three signals**, in order of authority:

1. **LocalFlow's own VPN runtime** (`VpnRuntime`): whether `LocalFlowVpnService` has an established interface, its lifecycle state, upstream state, and the session's VPN network callbacks. This is authoritative for “LocalFlow VPN is active/connected/active fail-closed.” If LocalFlow VPN Mode is selected but the service is not established/running, `isLocalFlowVpnActive = false` regardless of stored preference.
2. **VPN-transport network observation:** a callback registered with a `NetworkRequest` for VPN transport (start from `NetworkRequest.Builder().removeCapability(NET_CAPABILITY_NOT_VPN)` and add/validate `TRANSPORT_VPN` matching per SDK; `NetworkRequest` defaults normally include `NOT_VPN`, so it must be removed to match VPN networks). Callbacks (`onAvailable`, `onCapabilitiesChanged`, `onLinkPropertiesChanged`, `onLost`) identify active VPN network(s). Treat VPN transport as present when any currently available observed network has `hasTransport(TRANSPORT_VPN)` or lacks `NET_CAPABILITY_NOT_VPN` on the VPN transport. **Spike required:** verify on API 29, 33, 35, and 36 and multiple OEMs whether an app that is disallowed from a VPN (including LocalFlow's own VPN, where LocalFlow excludes itself) still receives VPN-network callbacks; if not, rely on the default-network transport fallback and own runtime, and document reduced third-party detection under per-app exclusion.
3. **App default-network fallback:** `registerDefaultNetworkCallback` gives the app's current default network. If its `NetworkCapabilities.hasTransport(TRANSPORT_VPN)` is true, VPN is active. Because the app's default network is per-UID, a VPN that excludes LocalFlow from its tunnel may yield an underlying non-VPN default for LocalFlow even though other apps use the VPN; this is why signal 2 is also tracked. Conversely, lockdown may remove usable networks; `activeNetwork` can be `null`.
4. **Correlation rule:** `vpnActive = observedVpnNetworks.isNotEmpty() || defaultNetworkHasVpnTransport || localFlowVpnRuntime.isActive`. `activeVpnOwner = LOCALFLOW` when LocalFlow runtime reports an established/connecting service and the observed active VPN aligns with it (own runtime is authoritative; if another VPN replaces it, system calls `onRevoke()` and runtime leaves active state). Otherwise, when a VPN is detected and LocalFlow runtime isn't active, classify as `THIRD_PARTY_OR_UNKNOWN` (the UI says “Active VPN network” / “provider not exposed”; it does not guess).
5. During transitions (connecting, revoking, switching VPNs), events can arrive out of order. Keep `VpnObservation` fields separately (`vpnTransportObserved`, `defaultNetworkIsVpn`, `localFlowSessionState`, `localFlowEstablished`) and derive UI state from engine reconciliation rather than hiding transient mismatches. Do not claim “LocalFlow VPN connected” solely from `TRANSPORT_VPN` if the own runtime isn't established.

#### 3.2.2 What is deliberately not attempted

- **No provider identification.** LocalFlow does not inspect `tun0`/interface names, process names, package lists, or VPN app signatures to identify WireGuard/OpenVPN/Proton/etc. The VPN Detection screen has no provider table and no client-process list. The own provider string for LocalFlow-owned sessions is simply `LocalFlow`.
- **No third-party owner lookup.** `NetworkCapabilities.getOwnerUid()` is public in modern APIs but is populated only if the caller is the network owner (and for WiFi suggestor apps with location conditions); it does not reveal another VPN app's UID. `NetworkCapabilities` offers no supported “VPN package name” or transport info for third-party VPNs. Do not use `VpnManager` (platform built-in VPN profile management) or privileged `NetworkManagement`/`Vpn` system services to enumerate third-party VPNs.
- **No installed-VPN-app enumeration as a feature.** Querying services for `android.net.VpnService` is not needed for detection and is subject to package visibility/OEM behavior; UI reports current VPN state, not “VPN adapters present, idle” (Android cannot list inactive VPN apps this way).
- **Always-on/lockdown only for LocalFlow's own active service.** `VpnService.isAlwaysOn()` and `isLockdownEnabled()` are methods on the service instance and describe LocalFlow's own service when running. For a third-party VPN, their always-on/lockdown state is unknown; never display a guessed value.
- **VPN connection count:** because Android permits one active VPN network per user/profile, the Dashboard's `VPN CONNECTIONS` is `1` when active (with owner category) and `0` when none; do not sum imaginary interfaces.

#### 3.2.3 Public data LocalFlow may display for VPN networks

For each observed VPN network, `NetworkCapabilities` and `LinkProperties` can provide transports/capabilities (INTERNET, VALIDATED, NOT_METERED, FOREGROUND, etc.), interface name, link addresses, routes, DNS servers, MTU, private DNS state, and proxy. Fields may be missing, redacted, or OEM-dependent; mark them “Not reported” rather than infer. The app's default-network `Network` object may differ from the VPN network object; keep `networkKey` internal and never persist `Network` handles.

### 3.3 Wi-Fi, cellular, and physical/underlying network interfaces

#### 3.3.1 Registration strategy

Create the data source in the `Application` scope; register callbacks once, not per screen. A small fixed set of callbacks (well below Android's per-app callback limits):

1. `registerDefaultNetworkCallback(defaultCb)` — app default network and its capabilities/link changes.
2. `registerNetworkCallback(Request.transport(WIFI), wifiCb)` — Wi-Fi networks, including transport-specific info (`WifiInfo`).
3. `registerNetworkCallback(Request.transport(CELLULAR), cellularCb)` — cellular networks.
4. `registerNetworkCallback(Request.transport(ETHERNET), ethernetCb)` and `USB` callback (API 31+ constant guarded; older devices simply skip) — wired/tethered networks.
5. VPN callback from §3.2.2 for VPN networks.
6. Optionally one general non-VPN `INTERNET` callback if the four transport-specific callbacks fail to cover a transport on a device; validate callback availability on API 29–36. Keep requests minimal and document whether each transport-only request matches local-only Wi-Fi without `NET_CAPABILITY_INTERNET`.

`NetworkRequest` transport-only requests intentionally do not require `NET_CAPABILITY_VALIDATED` (local Wi-Fi without internet is still useful for LAN diagnostics), but real “internet” contexts should surface the `VALIDATED` capability so the UI can explain failures. All callbacks run on a `ConnectivityManager` thread; marshal them to a single-threaded engine dispatcher and publish immutable snapshots. On `onLost`, remove the network immediately; do not use lost `Network` objects. On capability/link updates, replace that network's snapshot by identity.

`Network` identity: `Network` objects are process/session-local handles; their `hashCode`/`toString` are not stable user-visible identifiers and must not be persisted. Runtime keys like `networkKey = "${network.hashCode()}:${interfaceName.orEmpty()}:${primaryTransport}"` are for in-memory list stability. Persist no network identifiers except what the user typed into rules (IPv4) and optional human-readable labels in diagnostics history (fine to store label only as historical text, not as a live handle).

#### 3.3.2 Mapping `NetworkCapabilities` and `LinkProperties`

`AndroidNetworkDataSource` maps each observed network to a domain `NetworkInfoSnapshot`:

- **Transports** (ordered for labels): `VPN`, `WIFI`, `CELLULAR`, `ETHERNET`, `USB` (API 31+), then optional `BLUETOOTH`, `SATELLITE` (API 35+), `WIFI_AWARE`, `LOWPAN`, `THREAD`, `WIFI_P2P`, fallback “Other/Unknown”. Display label: Wi-Fi, Cellular, Ethernet, USB, VPN, etc. Multiple transports: prefer primary transport for the title and show chips for others (e.g., “VPN · Cellular underlying” is not assumed; just list transports reported). **A network with `hasTransport(TRANSPORT_VPN)` is always classified as VPN, never as a non-VPN/underlying network, even if callbacks also report other transports for it.**
- **Capabilities**: `INTERNET`, `VALIDATED`, `NOT_METERED` (UI badge `UNMETERED` vs `METERED` when absent), `NOT_ROAMING` (`ROAMING` when absent), `NOT_SUSPENDED`, `NOT_VPN`/`VPN`, `FOREGROUND` (internal only), `LOCAL_NETWORK` (internal), link bandwidth estimates optional. Do not use deprecated `NetworkInfo`/`ConnectivityManager.activeNetworkInfo`/`getAllNetworks()`.
- **Link properties**: `interfaceName`, `linkAddresses` split IPv4/IPv6 (show address with prefix length, e.g., `192.168.0.110/24` using `LinkAddress.toString()`), `routes` mapped to `RouteUi(destination, gateway?, interface?, isDefault)`, `dnsServers`, `domains`, `mtu` (if > 0), `privateDnsActive` and `privateDnsServerName`, `httpProxy`, `dhcpServerAddress` (API 30+ optional), `nat64Prefix` (API 30+ optional). Nullable gateway: `RouteInfo.gateway` may be null for directly connected/default routes on some transports; display “Not reported” or “On-link/unspecified” rather than `null`.
- **Network label/description**: `Interface: wlan0` if name non-null, plus transport title; no invented adapter descriptions, NIC model, MAC, ifIndex, LUID, link speed (unless Wi-Fi optional `WifiInfo`), operational `UP/DOWN` (a network delivered available is up; use `Available`/`Lost` internal status and `SUSPENDED` capability for display).
- **Default distinction:** the app's default network label is “Active default” only when it equals the app default network handle (for LocalFlow, which is excluded from its own VPN, this may be an underlying network while the VPN network is observed separately). For a non-VPN network observed while a third-party VPN is active, do not label it “underlying” as a proven fact; label it “Non-VPN network observed” and caption that Android doesn't expose a third-party VPN's underlying list. For LocalFlow's own VPN, `TunnelEngine`/builder knows which non-VPN networks it chooses as underlying, so those can be labeled “LocalFlow underlying network.”

#### 3.3.3 Wi-Fi specifics

- Use `NetworkCapabilities.getTransportInfo()` (API 29+) cast to `WifiInfo` for a Wi-Fi network. Do **not** depend on `WifiManager.connectionInfo` (deprecated pattern) or `WifiInfo.getIpAddress()` (deprecated API 31; IPv4 addresses come from `LinkProperties`).
- Safe, non-location Wi-Fi fields (no runtime permission): `linkSpeed` (Mbps; `-1` unknown), `frequency` (MHz; convert to band label 2.4/5/6 GHz only if standard mapping is certain, otherwise show MHz), `rssi` (dBm; for display, not signal bars if `calculateSignalLevel` semantics change), `rxLinkSpeedMbps`/`txLinkSpeedMbps` (API 29+, `-1` unknown), `wifiStandard` (API 30+, map `ScanResult.WIFI_STANDARD_*` to Wi-Fi 4/5/6/6E/7/unknown—handle unknown values defensively), `currentSecurityType` (API 31+, map known constants, do not claim security quality). `WifiInfo` fields may be redacted; mark unknown.
- **Location-sensitive fields omitted in MVP:** SSID (`getSSID()` returns `WifiManager.UNKNOWN_SSID` without required permissions/location), BSSID (`02:00:00:00:00:00` placeholder), MAC (`02:00:00:00:00:00` placeholder unless `LOCAL_MAC_ADDRESS` + fine location), network ID, Passpoint FQDN, information elements, MLO details. LocalFlow should not request location/`NEARBY_WIFI_DEVICES` just to show a network name in v1. If product later adds optional “Show Wi-Fi name,” gate it on explicit permission rationale, treat unknown placeholders as unavailable, and always provide a permission-free fallback.
- Wi-Fi transport presence does not mean internet connectivity; surface `VALIDATED`/`INTERNET` capabilities. Wi-Fi may be local-only (captive portal, LAN-only AP), which is exactly when local diagnostics matter.
- **Android 16 Local Network Protection (LNP):** Android 16 introduces an opt-in compatibility phase for local-network access (outgoing/incoming TCP/UDP to RFC1918/link-local/CGNAT/multicast/broadcast addresses, mDNS `.local` resolution), planned to be enforced in a later release under the Nearby devices permission group (the Android 16 docs describe 25Q2/26Q2 phases and eventual permission enforcement). When enforced, LocalFlow's LAN TCP diagnostics and any local-network access will need the appropriate permission (`NEARBY_WIFI_DEVICES` at the documented stage) and a user rationale; normal internet requests continue to work. Track current Android documentation and test with the platform compatibility flag; do not assume LAN sockets always work without permission on future releases.

#### 3.3.4 Cellular, Ethernet, USB, other transports

- **Cellular:** present as `TRANSPORT_CELLULAR`; show IPv4/IPv6/interface/gateway/DNS from `LinkProperties` and capabilities. LocalFlow cannot toggle mobile data, choose a SIM/subscription, or force a particular cellular network; do not request telephony/phone-state permissions. Do not label 4G/5G/LTE from transport alone; if carrier/radio details are ever needed, that is a separate product/privacy decision.
- **Ethernet/USB:** `TRANSPORT_ETHERNET` (API 21+ constant) and `TRANSPORT_USB` (API 31+; guard constant usage with `Build.VERSION.SDK_INT >= 31`, because static constants are inlined but semantics still matter) are treated like Wi-Fi/underlying networks: link addresses, routes, DNS, capabilities. Android TV/desktop/tablet devices may have these; the UI uses the same network card with transport label.
- **Other transports** (Bluetooth, satellite, Wi-Fi Aware, Thread, Lowpan, Wi-Fi P2P): primarily for Diagnostics target selection and counts; LocalFlow does not add special routing logic. The “underlying physical network” picker prioritizes non-VPN networks with `INTERNET` and Wi-Fi/Ethernet/USB/Cellular; local-only networks may still be selectable for LAN tests.
- **No direct hardware enumeration:** `NetworkInterface.getNetworkInterfaces()` can enumerate OS interfaces/addresses, but does not provide Android routing semantics or gateway/VPN ownership reliably, may be restricted/redacted by OEMs, and is unnecessary for the first release. Do not use it as a substitute for `ConnectivityManager`.
- **Binding sockets:** use `network.bindSocket(socket)` before `connect`/`send` for per-network tests; create a fresh socket for each attempt. Do not call `ConnectivityManager.bindProcessToNetwork()` in app/UI code—it changes the whole process's network/routing, can break VPN upstream sockets/engine callbacks, and is not needed for probes. `Network.getSocketFactory()` is acceptable if a library requires socket factories, but raw bound `Socket` is simplest for TCP tests. `network.getAllByName(host)` resolves DNS on that network; LocalFlow inputs are literal IPv4 addresses, so DNS resolution is not used for rule/diagnostic targets.

### 3.4 Operating modes and enforcement semantics

#### 3.4.1 Monitor Mode

Monitor Mode does not instantiate or start `LocalFlowVpnService`, never calls `VpnService.prepare()` for connecting, and never asks the system to route traffic. It:

- observes networks/VPN transports and publishes `EngineView`;
- stores/edits IP rules and app policies as user configuration (watch/preference lists);
- runs diagnostics on explicit user request using LocalFlow's own bound sockets;
- runs optional background snapshots/notifications via WorkManager, and updates UI while the process is alive;
- reports IP-rule status as `CONFIGURED` (not enforced) and app status as `CONFIGURED`/`DISABLED` (not enforced), with explicit detail text; `THROUGH_VPN` IP rules remain `PLANNED` as a reserved policy.

Monitor Mode is fully useful for users whose VPN client already offers LAN/split-tunnel settings: LocalFlow can tell them whether a VPN transport is active, test whether an address is reachable through a chosen underlying network, and keep a documented list of targets/policies. It must never claim it changed routing or firewall behavior.

#### 3.4.2 LocalFlow VPN Mode (gated)

LocalFlow VPN Mode is only exposed when all are true:

1. Product has chosen and integrated a real upstream tunnel engine (or another concrete data plane that forwards TUN traffic with encryption/authentication appropriate to the claimed VPN service). No such engine is selected in this blueprint (§6).
2. The build feature flag `SUPPORTS_LOCALFLOW_VPN` is true and an upstream profile/configuration exists.
3. The user has consented to LocalFlow VPN through the system `VpnService.prepare()` dialog and started the foreground VPN service.

When active, LocalFlow is the system VPN for the user/profile. Its semantics are defined by the policy compiler in §3.6 and §3.7, not by Windows firewall emulation. In particular:

- There is no per-app firewall in LocalFlow VPN Mode relative to a third-party VPN; all enforcement is relative to LocalFlow's own tunnel.
- `THROUGH_VPN`/`DEFAULT` do not receive Windows-style fail-closed blocking when the VPN service is stopped. While the service is active without a usable upstream, the tunnel data plane must not forward/drop packets in a way that leaks them; fail-closed means dropping tunneled packets, which causes app timeouts/errors. If the user disconnects or the system revokes the VPN, Android restores normal networking; policies are no longer enforced. Surface this in Settings/About and status details.
- LocalFlow's own app is excluded from its tunnel (added to disallowed list or simply absent from allowlist) so its engine/diagnostics/upstream management stay outside the TUN. Upstream sockets must additionally be protected with `VpnService.protect()`.

### 3.5 `LocalFlowVpnService` architecture

#### 3.5.1 Manifest and component contract

Illustrative manifest (finalize foreground service type and `exported` with a platform test in Phase 0):

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED" />
<uses-permission android:name="android.permission.POST_NOTIFICATIONS" />

<application ...>
    <activity android:name=".MainActivity" android:exported="true" ...>
        <intent-filter>
            <action android:name="android.intent.action.MAIN" />
            <category android:name="android.intent.category.LAUNCHER" />
        </intent-filter>
    </activity>

    <service
        android:name=".vpn.LocalFlowVpnService"
        android:exported="true"
        android:permission="android.permission.BIND_VPN_SERVICE"
        android:foregroundServiceType="systemExempted">
        <intent-filter>
            <action android:name="android.net.VpnService" />
        </intent-filter>
        <meta-data
            android:name="android.net.VpnService.SUPPORTS_ALWAYS_ON"
            android:value="false" />
    </service>
</application>
```

Notes:

- `android:permission="android.permission.BIND_VPN_SERVICE"` ensures only the system (holder of the signature-level binding permission) can bind/start the service through the VPN interface. `android:exported="true"` is the conventional declaration for a `VpnService` with the `android.net.VpnService` intent filter; do not remove the binding permission. Verify on API 36 that explicit app-internal starts to this service still work and that no other app can bind without the permission (it cannot hold it). An alternative is a separate non-exported controller service/bound interface for app commands, with the VpnService only started via explicit intents from your own package; choose the simplest verified design.
- **Foreground service type:** Android 14+ requires a declared FGS type and permission. The official FGS type table reserves `systemExempted` for specific categories including “VPN apps (configured using Settings > Network & Internet > VPN)”. Use `systemExempted` + `FOREGROUND_SERVICE_SYSTEM_EXEMPTED` for the production VPN service once LocalFlow is configured/selected as a VPN. AOSP's current ToyVpn sample demonstrates an alternative `specialUse` type with property `android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE` value `vpn`; `specialUse` requires Play Console review/declaration. **Phase 0 task:** prototype `startForeground(..., FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)` on API 34–36 with `VpnService.prepare()` consent and on always-on start; confirm it is accepted on target devices; if an OEM rejects `systemExempted` before VPN configuration, document/fallback deliberately (not by suppressing crashes). Do not start the VPN FGS for Monitor Mode.
- Always-on metadata is `false` until the service correctly handles system-initiated starts, has no interactive “disconnect” assumptions, and reconnects from persisted config; then set `true` so Settings can offer Always-on VPN. `LocalFlowVpnService` can call `isAlwaysOn()`/`isLockdownEnabled()` when running.
- `POST_NOTIFICATIONS` is a runtime permission on API 33+; request it from Settings/onboarding with rationale. The foreground service can start without it, but the notification may not be visible in the drawer (it remains in the Task Manager); request for proper transparency. Never block VPN startup solely on notification permission if the system permits FGS without it—show status and guide the user.

#### 3.5.2 Consent and connect flow

```kotlin
// UI / ViewModel route, simplified
suspend fun requestVpnConsent(context: Context): VpnConsentOutcome {
    val consentIntent = VpnService.prepare(context) // always call; another app may have become prepared
    return if (consentIntent == null) VpnConsentOutcome.AlreadyPrepared
    else VpnConsentOutcome.NeedsDialog(consentIntent) // launch with ActivityResultContracts.StartActivityForResult
}
// Activity result: RESULT_OK -> controller.startConnect(); otherwise -> UI reports "not granted", engine stays disconnected
```

Rules:

1. **Always call `VpnService.prepare(context)` immediately before connecting**, even if LocalFlow was prepared before; the user may have selected another VPN since. It returns `null` when LocalFlow is currently prepared, or an `Intent` to launch the system consent dialog. Use an Activity-scoped launcher (`StartActivityForResult`) and inspect `RESULT_OK`; a canceled dialog or `RESULT_CANCELED` must leave LocalFlow disconnected with an honest message.
2. If another VPN is active/prepared, the system dialog covers replacing it. Do not try to programmatically stop the other VPN. The UI warns before launching consent that connecting LocalFlow VPN will replace the active VPN.
3. After consent OK, start the foreground service explicitly: `ContextCompat.startForegroundService(context, Intent(context, LocalFlowVpnService::class.java).setAction(ACTION_CONNECT))`. The service calls `startForeground(...)` immediately in `onStartCommand` (within the ANR-safe window) before establishing or any long I/O. Preconditions (upstream configured, a valid tunnel scope, permission/profile) must be checked before starting; if invalid, do not start the service, show a validation error.
4. `ACTION_DISCONNECT` calls service disconnect path: close TUN fd, cancel upstream, remove foreground notification, stopSelf. System Settings/user revocation may call `onRevoke()` instead; handle both without fighting the revocation.
5. After `onRevoke`, do not automatically re-establish in response. If the user explicitly taps Connect again, repeat `prepare`; if system always-on is enabled later, the system controls restart.

#### 3.5.3 Interface plan and builder

Separate **pure policy compilation** from **Android Builder calls** so policy logic is JVM-testable:

```kotlin
data class VpnInterfacePlan(
    val sessionName: String = "LocalFlow",
    val addresses: List<IpCidr>,           // IPv4 TUN address; IPv6 only if upstream engine supports it
    val routes: List<IpPrefix>,             // 0.0.0.0/0 and optionally ::/0
    val excludedRoutes: List<IpPrefix>,     // enabled BYPASS_VPN IP rules as /32 (requires API 33+ excludeRoute)
    val dnsServers: List<InetAddress>,      // from upstream config; empty -> document system default behavior
    val mtu: Int?,                          // from upstream engine/profile or omit for OS default
    val appScope: VpnAppScope,              // Disallowed(packages) or Allowed(packages); never both
    val blocking: Boolean = true,
    val metered: Boolean = false,           // false = inherit underlying meteredness (target Q+ default otherwise metered)
    // No PendingIntent here: the pure plan stays Android-free; VpnInterfaceFactory attaches the configure intent.
)
sealed interface VpnAppScope {
    data class Disallowed(val packages: List<String>) : VpnAppScope // includes LocalFlow's own package + WI-FI_ONLY
    data class Allowed(val packages: List<String>) : VpnAppScope    // THROUGH_VPN only; LocalFlow own package not included
}
```

`VpnInterfaceFactory.apply(builder, plan, configureIntent, underlyingNetworks)` calls (guarded by API level):

```kotlin
val builder = VpnService.Builder()
// addresses + routes
plan.addresses.forEach { builder.addAddress(it.address, it.prefixLength) }
plan.routes.forEach { builder.addRoute(it.address, it.prefixLength) }
// API 33+: excluded /32 routes; never call on lower APIs; compiler marks IP-rule enforcement unavailable there
if (Build.VERSION.SDK_INT >= 33) {
    plan.excludedRoutes.forEach { prefix -> builder.excludeRoute(IpPrefix(prefix.address, prefix.prefixLength)) }
}
// DNS differs by upstream config; only addDnsServer for non-empty, validated DNS servers
plan.dnsServers.forEach { builder.addDnsServer(it) }
plan.mtu?.let { builder.setMtu(it) }
// app scope: ONLY one of these branches; packages validated installed & non-own before this point
when (val scope = plan.appScope) {
    is VpnAppScope.Disallowed -> scope.packages.forEach { builder.addDisallowedApplication(it) }
    is VpnAppScope.Allowed -> scope.packages.forEach { builder.addAllowedApplication(it) }
}
builder.setSession(plan.sessionName)
builder.setConfigureIntent(configureIntent) // immutable PendingIntent to LocalFlow Dashboard built by Android layer
builder.setBlocking(plan.blocking)
builder.setMetered(plan.metered)
// Do NOT call allowBypass() when fail-closed THROUGH_VPN behavior is desired.
builder.setUnderlyingNetworks(underlyingNetworks.takeIf { it.isNotEmpty() }?.toTypedArray())
val tun: ParcelFileDescriptor? = builder.establish() // null -> not prepared/revoked; handle as cancel, stop service
```

Builder/API notes and pitfalls:

- At least one `addAddress` is required. Adding an address/route/DNS of a family implicitly allows that family; for a family not configured, Android blocks that family for VPN-routed apps. If the upstream supports IPv4 only, do **not** call `allowFamily(AF_INET6)` unless product deliberately accepts IPv6 fall-through outside the tunnel; leaving IPv6 unconfigured blocks IPv6 for tunneled apps (fail-closed, not a leak). Supporting IPv6 in LocalFlow VPN Mode requires an IPv6 TUN address, `::/0` route (or upstream-pushed routes), IPv6-capable upstream engine, DNS considerations, and tests. `allowFamily` is only meaningful when you want traffic of a family without VPN routes to fall through; see §3.8.
- **`excludeRoute(IpPrefix)` exists only on API 33+.** If `minSdk 29`, the compiler emits `UnsupportedOnDevice` for BYPASS_VPN enforcement inside LocalFlow VPN on API 29–32; IP rules remain configurable/watch-only. Decide whether to raise `minSdk` to 33 for enforcing builds or document the split.
- **`excludeRoute` interaction must be validated in Phase 0/6:** public docs state it excludes a network route from the VPN interface and that the longest prefix takes precedence, and `addRoute` for the same destination overrides it. Verify on device that with `addRoute(0.0.0.0/0)` + `excludeRoute(192.168.0.104/32)`, packets from a tunneled (allowed/non-disallowed) app to that `/32` leave through the selected underlying network rather than the TUN, including while another `WI-FI_ONLY` disallowed app is present and on Wi-Fi + cellular handover. If the behavior differs or cannot be verified, do not claim `ROUTE_APPLIED` for IP rules; mark as unresolved and fall back to Monitor Mode for IP exclusion claims.
- **`allowBypass()` omitted:** without it, apps routed through the VPN cannot deliberately side-step it via `bindProcessToNetwork`/`Network.bindSocket`; that supports fail-closed THROUGH_VPN intent. Disallowed apps and apps outside an allowlist already use underlying networking “as if the VPN wasn't running” per Android docs. Calling `allowBypass()` weakens THROUGH_VPN and should only be an explicit, documented product choice.
- **`setMetered(false)`:** VPN apps targeting Android Q+ are considered metered by default; passing `false` lets the VPN network inherit underlying meteredness. If product wants to treat the tunnel as metered regardless, use `true` and explain in UI; default recommendation is `false`.
- **`setBlocking(true)`** makes reads on the TUN fd blocking; use a dedicated reader thread/coroutine dispatcher and close/unblock on teardown. If using non-blocking mode, use a `FileChannel`/selector loop. Never perform blocking TUN I/O on the main thread.
- `setUnderlyingNetworks` accepts `Network[]` or null (system default). Update via `VpnService.setUnderlyingNetworks(...)` when the selected underlying non-VPN network changes. Upstream sockets must use `protect(socket/int fd)` so tunnel packets do not loop back into the TUN. The upstream engine integration must route through these protected sockets; protect every new upstream socket and DNS socket the engine creates.
- **Seamless re-establishment:** per `establish()` docs, a new interface can be created while an old one exists; the old is deactivated when the new one succeeds, and if the new one fails the old interface/fd remain untouched. For policy changes, build the new interface before closing the old, switch the data plane, drain/close old; if creation fails, keep/report the old active policy and surface `ApplyError` (do not claim the new policy is active). If the upstream library cannot hand over the TUN, a brief reconnect may be required; measure and document the interruption.
- **No upstream, no service:** do not start/establish if `TunnelEngine` isn't configured/ready. If upstream fails after establishment, keep the TUN service alive in a blocked/fail-closed state only if product/implementation can drop packets reliably and notify the user clearly; otherwise stop the VPN (fail-open when stopped) and report that clearly. Dropping in a TUN while no upstream exists is never presented as “connected VPN.”

#### 3.5.4 Data plane and foreground lifecycle

```text
                  ┌──────────────────────── LocalFlowVpnService (same process) ───────────────────────┐
                  │ onStartCommand(ACTION_CONNECT)                                                      │
                  │   1. startForeground(NOTIF_ID, notif, chosenFgsType)                               │
                  │   2. load settings/rules/app rules/upstream profile → VpnPolicyCompiler → plan      │
                  │   3. Builder.apply(plan) → establish() → ParcelFileDescriptor tun                  │
                  │   4. TunnelEngine.connect(profile, tun, underlyingNetworks, protect = VpnService::protect) │
                  │        upstream sockets: protect() → UDP/TCP/TLS/protocol → remote gateway            │
                  │   5. packet pump: TUN read raw IP → engine; engine → TUN write raw IP                 │
                  │      if upstream unavailable: do not forward/drop tunneled packets; state BLOCKED     │
                  │   6. network callbacks: setUnderlyingNetworks(), engine.reconnect() on handover       │
                  │   7. onRevoke(): close TUN, engine.close(), stopForeground(REMOVE), stopSelf()        │
                  └──────────────────────────────────────────────────────────────────────────────────────┘
                         │ TUN fd (raw IP packets; no sockets are created from packet bytes directly)
                         ▼
                 Protected upstream socket(s) (outside LocalFlow's own VPN; app excluded from TUN)
```

`TunnelEngine` interface proposal (adapt to the chosen library; it may own or require the Builder/TUN instead of accepting an fd):

```kotlin
interface TunnelEngine {
    val state: StateFlow<TunnelEngineState> // Disconnected/Connecting/Connected/Reconnecting/Failed(reason)
    fun isConfigured(profile: TunnelProfile?): Boolean
    fun validate(profile: TunnelProfile?): List<ValidationIssue>
    suspend fun connect(
        profile: TunnelProfile,
        tun: ParcelFileDescriptor,
        underlying: List<Network>,
        protect: (Int) -> Boolean, // delegates to VpnService.protect(fd)
    ): TunnelEngineResult
    suspend fun updateUnderlyingNetworks(networks: List<Network>)
    suspend fun reconnect()
    suspend fun disconnect()
}
```

- If the selected library provides its own `VpnService`/Builder/TUN integration, either make `LocalFlowVpnService` the thin service that delegates policy/builder customization through the library's supported hooks, or let the library's service call the pure `VpnPolicyCompiler` and `VpnRuntime` to obtain the same plan. Do not duplicate two VPN services or two foreground notifications. The architecture contract (single engine, single service, compiled plan, runtime StateFlow, no mixed allowed/disallowed) stays.
- The service is injected with `LocalFlowEngine`/repositories, `AndroidNetworkDataSource`, `VpnPolicyCompiler`, `TunnelEngine`, notification helper, and `VpnRuntime`. `VpnRuntime` is a process-singleton state holder; on service destroy it resets to inactive. `LocalFlowEngine` observes it and system network events to reconcile the `EngineView`.
- **Notification:** create channel `localflow_vpn` (IMPORTANCE_LOW, no sound/vibration), ongoing, category `CATEGORY_SERVICE`, visibility `VISIBILITY_PUBLIC` with non-sensitive text (“LocalFlow VPN is active” / “LocalFlow VPN is connecting” / “LocalFlow VPN: tunneled apps are paused”), small white silhouette icon, content intent → MainActivity Dashboard (immutable/update-current), action **Disconnect** → service PendingIntent `ACTION_DISCONNECT` (immutable, explicit component, request code unique). Update notification on state changes (connected/reconnecting/blocked). Remove with `stopForeground(STOP_FOREGROUND_REMOVE)` when disconnecting. The system also shows its own VPN key/notification/dialog; LocalFlow cannot and must not suppress that.
- **Foreground start timing:** call `startForeground` immediately after entering `onStartCommand` for ACTION_CONNECT, before network/upstream I/O. If the service was started by the system in always-on mode, it still becomes foreground. Catch/record any `ForegroundServiceStartNotAllowedException`/`SecurityException`/`ForegroundServiceTypeNotAllowedException` from the caller/service boundary, log, reset runtime, and show actionable error; never crash silently.
- **`onRevoke()`:** may not run on the main thread. Cancel upstream and close fd resources safely; close TUN without needing to drain (docs); update runtime and engine; remove foreground notification; call `stopSelf`. Do not reconnect automatically in onRevoke.
- **Config changes while connected:** engine compiles a new plan (policy revision + package list + exclusions). Service receives `ACTION_APPLY_POLICY` (or observes `EngineView` via injected coordinator) and re-establishes with the new plan. If the new interface fails, keep old interface and report pending/active revision mismatch; if upstream config changed, reconnect upstream deliberately. Debounce bursts from package broadcasts.
- **Process death:** if the app process is killed, the TUN fd closes and the system removes the VPN interface/restores networking automatically. On restart, runtime starts inactive; do not persist a “connected” boolean as truth. WorkManager/UI query ConnectivityManager and service runtime afresh. Always-on (when supported) causes the system to restart the service; rebuild from persisted config.

### 3.6 Application selection and per-app VPN routing

#### 3.6.1 App catalog and model

Android identity is the **package name** (`applicationId` as installed), not an `.exe` path. LocalFlow's `AppRule` stores `packageName` as the immutable key, a user-editable display name, policy, description, enabled flag, and an approval baseline. All processes/UIDs belonging to the package are affected by Android's VPN allowed/disallowed package filtering (normally the OS applies it per UID/package); helper processes running under the same package/UID are therefore covered by the VPN list—unlike Windows's exact-exe firewall scope. Work-profile copies are separate user profiles and are not managed from the personal profile.

**Package visibility:** from Android 11 (API 30), package queries are filtered. Two strategies:

1. **Preferred, Play-friendly:** declare a `<queries>` intent for launcher activities:
   ```xml
   <queries>
       <intent>
           <action android:name="android.intent.action.MAIN" />
           <category android:name="android.intent.category.LAUNCHER" />
       </intent>
   </queries>
   ```
   Discover launchable apps via `PackageManager.queryIntentActivities(mainLauncherIntent, PackageManager.MATCH_ALL | PackageManager.MATCH_DEFAULT_ONLY flags)` (API 33+ use `ResolveInfoFlags`), dedupe by package name, and get labels/icons via `ResolveInfo.loadLabel`/`loadIcon` or `PackageManager.getApplicationInfo` for those packages. This covers user-facing apps without `QUERY_ALL_PACKAGES`. It excludes apps without launcher activities (some background/system apps, services, accessibility tools) and may exclude packages in some work/profile/OEM scenarios; document this as a product limitation.
   - `addAllowedApplication`/`addDisallowedApplication` validates that the package is installed via PackageManager internals; whether it accepts a package not visible to LocalFlow is not guaranteed. For packages already managed (stored in rules) and visible, fine; for arbitrary non-launchable apps, the catalog limitation applies. Do not assume VPN list APIs bypass package visibility. Test adding a stored non-launchable package after reinstall.
2. **`QUERY_ALL_PACKAGES`:** declaring this normal permission (not runtime-granted) shows all installed packages, but Google Play restricts it to apps whose core functionality requires broad package visibility, with a Play Console declaration/review. A VPN app may qualify for VPN-related app interception, but LocalFlow should not assume approval; if product chooses this path, document the Play declaration, limit data use, and still offer the launcher-query mode when permission/visibility is reduced. Sideload/enterprise builds may use it without Play review.
3. Optional manual package entry is **not** a substitute: arbitrary package names cannot be added to the VPN list unless installed, and user-entered arbitrary package strings create privacy/error risk. The picker is the source of truth; package immutability after adding avoids target-swap mistakes.

Catalog flow: `PackageManager` queries happen on `Dispatchers.IO`; results are cached in memory keyed by package with baseline metadata: label, `versionName`, `longVersionCode` (API 28+; `versionCode` fallback), and `lastUpdateTime` (signing digest is a possible future field per Q13, not v1). Icons are loaded lazily on IO with memory/disk LRU using `ApplicationInfo.loadIcon` (or `Icon` APIs API 33+ if adaptive), never on main thread. Exclude LocalFlow's own package from the add list. System apps are hidden by default behind a “Show system apps” toggle; if shown, label them “System” and show the caption “Managing system packages can affect core device functions; add only if you know the package.” There is no hardcoded Windows-style critical-process denylist beyond excluding LocalFlow itself; system packages are the user's responsibility with this explicit warning.

#### 3.6.2 Compiling app policies into a tunnel scope (`VpnPolicyCompiler`)

A single `VpnService.Builder` cannot mix allowed and disallowed lists. The compiler takes `enabled installed app rules` + `TunnelScope` + `ownPackageName` and returns `VpnAppScope`:

| TunnelScope setting | Compiler output | App behavior while LocalFlow VPN is active |
|---|---|---|
| **`ALL_EXCEPT_WI_FI_ONLY` (recommended default)** | `VpnAppScope.Disallowed(packages)` where packages = `ownPackageName` + every **enabled, installed, WI-FI_ONLY** app package (deduped, sorted). Never call `addAllowedApplication`. If there are zero WI-FI_ONLY apps, the list still contains `ownPackageName` (valid disallowed-list mode; all other apps use the tunnel). | `THROUGH_VPN` → tunneled by LocalFlow; `DEFAULT` → tunneled by LocalFlow (default follows system VPN, consistent with Windows default following an active system VPN); `WI-FI_ONLY` → **genuinely bypasses LocalFlow VPN**, uses underlying network, unless LocalFlow VPN lockdown blocks non-VPN traffic. LocalFlow app → bypasses own tunnel. |
| **`ONLY_THROUGH_VPN` (optional advanced/allowlist)** | `VpnAppScope.Allowed(packages)` where packages = every **enabled, installed, THROUGH_VPN** app package. Do not include own package. If the resulting set is empty, compiler returns `VpnCompileResult.NoTunneledApps` and the service must not establish a TUN (unless local source-only diagnostic allowed-list is intentionally used; not recommended). Never call `addDisallowedApplication`. | `THROUGH_VPN` → tunneled; `WI-FI_ONLY` → bypasses LocalFlow VPN (not in allowed list); `DEFAULT` → also bypasses LocalFlow VPN (not in allowed list; **no longer follows system VPN**); LocalFlow app bypasses. Fewer apps tunneled, but the semantic difference between `WI-FI_ONLY` and `DEFAULT` disappears at the VPN layer. |

Rules and edge cases:

- **Disabled rules** are not added to either list. In disallowed scope, a disabled `WI-FI_ONLY` app follows `DEFAULT` (tunneled); in allowlist scope, a disabled `THROUGH_VPN` app bypasses. Summaries/details must reflect effective scope, not just stored policy.
- **Missing/uninstalled packages:** skip `addDisallowedApplication`/`addAllowedApplication` (it throws `PackageManager.NameNotFoundException` if not installed). Mark that app's rule `BLOCKED_OR_FAILED`/needs reinstall or remove; keep compiling the rest. If the allowlist mode ends up with zero installed allowed packages, do not establish a VPN interface; report setup failure. For disallowed mode, own package is always installed so list is never structurally empty.
- **Own package:** always excluded from the LocalFlow tunnel. In disallowed scope include `context.packageName`; in allowlist scope it is naturally not allowed. Do not let a user add LocalFlow to app rules. Upstream engine sockets are additionally `protect()`ed; own-app engine traffic is outside TUN by app scope.
- **Changes require re-establishment.** After any add/edit/enable/disable/remove/approve that changes packages in `VpnAppScope`, compile a new plan and re-establish the interface (using seamless handover if possible). A baseline approval that does not change installed metadata/package list doesn't require rebuild, only baseline state update. Package install/remove/replace broadcasts (`ACTION_PACKAGE_ADDED/REMOVED/REPLACED`, data scheme `package`) trigger catalog refresh + recompile + reconcile; debounce bursts. When a managed package is installed/reinstalled, the VPN plan can now include it.
- **System always-on lockdown:** if LocalFlow's own service reports `isLockdownEnabled() == true`, Android blocks non-VPN traffic. Disallowed `WI-FI_ONLY` apps and excluded IP routes cannot use the physical network; report `WI-FI_ONLY` rules as blocked/affected (see §3.13), show a warning banner in Settings/App Selection, and link to system VPN settings. LocalFlow cannot disable lockdown. This is a key difference from Windows where a VPN's split-tunnel rules typically cooperate.
- **Allowed-list mode with own diagnostics:** own package is not in the allowed list, so it uses underlying networks and can bind sockets for diagnostics.
- **No per-app enforcement when VPN service not active:** config is saved; status `CONFIGURED`; never claim `THROUGH_VPN` or `WI-FI_ONLY` is enforced. Do not attempt to block apps through Android's app ops/usage/network policy APIs; an ordinary app cannot.

#### 3.6.3 Per-app routing status semantics

Detailed status mapping (also see §3.13) while LocalFlow VPN Mode is effective and the service is established/active:

| Stored policy | Scope | Condition | Status | Detail content (examples) |
|---|---|---|---|---|
| `THROUGH_VPN` | either | package missing | `BLOCKED_OR_FAILED` | Installed package not found; uninstall/reinstall/remove. |
| `THROUGH_VPN` | disallowed | upstream connected & service active | `ROUTE_APPLIED` | “Uses LocalFlow VPN tunnel via disallowed-list scope; LocalFlow cannot verify another app's traffic per-app in v1.” |
| `THROUGH_VPN` | allowlist | package in allowed list, upstream connected | `ROUTE_APPLIED` | “Included in LocalFlow VPN allowed-app list; uses LocalFlow tunnel.” |
| `THROUGH_VPN` | either | service active, no usable upstream (blocked fail-closed) | `BLOCKED_OR_FAILED` | “LocalFlow VPN has no upstream; tunneled apps are blocked fail-closed while the service remains active. Disconnect/reconnect VPN or fix upstream.” |
| `THROUGH_VPN` | either | LocalFlow VPN not active / not consented / not configured | `CONFIGURED` | “Saved policy is not enforced while LocalFlow VPN is inactive. In Monitor Mode, policies are saved only.” |
| `WI-FI_ONLY` | disallowed | service active, upstream connected, lockdown off, installed and in disallowed list | `ROUTE_APPLIED` | “Disallowed from LocalFlow VPN; Android routes this package over underlying networks. Does not affect a third-party VPN.” |
| `WI-FI_ONLY` | disallowed | service active, own `isLockdownEnabled()` true | `BLOCKED_OR_FAILED` | “LocalFlow VPN lockdown blocks non-VPN traffic, so Android cannot let this disallowed app use Wi-Fi/cellular. Turn off ‘Block connections without VPN’ in system VPN settings or change scope.” |
| `WI-FI_ONLY` | allowlist | installed | `CONFIGURED` | “Not in LocalFlow VPN allowed-app list, so it bypasses LocalFlow VPN and uses underlying networking. No disallowed list is needed in allowlist scope.” (If LocalFlow VPN inactive: same plus “LocalFlow VPN inactive”.) |
| `DEFAULT` | disallowed | installed | `CONFIGURED` | “No LocalFlow exception: follows Android's default network, which is LocalFlow VPN while active; tunneled if LocalFlow VPN is connected and upstream is available.” |
| `DEFAULT` | allowlist | installed | `CONFIGURED` | “No LocalFlow exception: in allowlist scope, only THROUGH VPN apps use LocalFlow VPN; this app uses underlying networking.” |
| any | any | rule disabled | `DISABLED` | “No LocalFlow app policy is applied; package follows the resulting scope/defaults.” |
| any | any | enabled, Monitor Mode | `CONFIGURED` | “Saved policy only — Monitor Mode does not enforce app routing. LocalFlow cannot change a third-party VPN's app list.” |
| `THROUGH_VPN`/`WI-FI_ONLY` dependency missing | — | e.g., LocalFlow VPN Mode selected but API/unsupported upstream/etc. | `CONFIGURED` or `BLOCKED_OR_FAILED` per condition above | Never show `ROUTE_APPLIED` if TUN isn't established or the package wasn't included in the established plan revision. |

The runtime must track a `policyRevision`/`activePlanRevision`: an app can be reported `ROUTE_APPLIED` only if the service's active established plan corresponds to the current compiled list. If a policy edit is pending re-establishment or re-establishment failed, keep the old active plan's status but detail it as `ApplyPending`/`ApplyFailed` (e.g., `BLOCKED_OR_FAILED` with “new policy not active; previous interface remains”) rather than claiming the new policy. For the first release, avoid over-engineering per-app proof; state clearly that enforcement status means “included/excluded in Android's VPN interface plan,” which is system-enforced package routing, not a packet capture per app.

### 3.7 VPN bypass and IP exclusions on Android

#### 3.7.1 Why Windows-style IP exclusions cannot be layered over a third-party VPN

On Windows, LocalFlow adds `/32` entries to the OS routing table alongside a third-party VPN's default route. On Android:

- An app without VPN ownership has no API to add routes to the system or to another VPN's interface.
- The active third-party VPN controls its own TUN routes (`Builder.addRoute`/`excludeRoute`) and its own per-app list. If that VPN sends all IPv4/IPv6 traffic into its TUN, a `/32` LocalFlow rule does not exist in that VPN's route set and cannot compete with it.
- Even if a VPN exposes a “LAN bypass,” it is configured inside that VPN client, not by LocalFlow; LocalFlow cannot assume it or query it for third parties. UI copy may suggest checking the VPN client's own split-tunneling/“allow local network” option, but must not promise that such an option exists.

Therefore, **in Monitor Mode while a third-party VPN is active, all enabled `BYPASS_VPN` IP rules are `CONFIGURED`/not enforced**, and the UI explains “Third-party VPN routing is outside LocalFlow on Android.” Diagnostics can still test reachability via LocalFlow's own socket bound to a non-VPN network; this is an observation, not a fix.

#### 3.7.2 IP exclusions inside LocalFlow VPN Mode

When LocalFlow owns the VPN, it can shape the VPN interface itself:

- The TUN plan has default routes (`0.0.0.0/0`, and `::/0` only if IPv6 upstream is supported). Enabled `BYPASS_VPN` IP rules become `excludeRoute(IpPrefix(dest, 32))` entries (API 33+ only). For tunneled apps, the excluded `/32` is not routed into LocalFlow's TUN and should use underlying networking; apps already outside the tunnel (disallowed `WI-FI_ONLY` in disallowed scope, all non-allowed apps in allowlist scope) already use the physical network. The system VPN's routing decides; LocalFlow does not see packets for excluded destinations in the TUN.
- **Scope of effect:** depending on tunnel scope, exclusions affect `THROUGH_VPN` and `DEFAULT` apps (disallowed scope) or allowed `THROUGH_VPN` apps (allowlist scope). `WI-FI_ONLY` disallowed apps are unaffected by IP rules because they are already outside the tunnel. There is no per-IP-rule app filter in Android; Windows's IP rule applies to all apps, whereas Android's excluded route effectively applies to apps whose traffic uses the LocalFlow VPN.
- **Requires API 33+ and device verification** (§3.5.3). On API 29–32, `excludeRoute` is unavailable: LocalFlow cannot enforce `/32` exclusions inside its TUN. Rules remain saved/watch-only and their status must say not supported on this Android version; do not claim `ROUTE_APPLIED`.
- **Lockdown:** if the LocalFlow VPN is in system lockdown (`Block connections without VPN`), non-VPN traffic is blocked for apps that are not excluded/disallowed; excluded `/32` traffic and `WI-FI_ONLY` apps may be blocked by the platform despite the route plan. Detect `isLockdownEnabled()` in the own service and mark bypass/exclusion statuses blocked with an explanation; never hide this.
- **No per-rule next hop or interface metric:** Android chooses the underlying network automatically (system default / networks LocalFlow provides via `setUnderlyingNetworks`/upstream engine). LocalFlow cannot pin an excluded `/32` to a specific Wi-Fi network when cellular is also active. The Windows concepts “Next hop”, “Route ownership”, “Interface index”, and “External route” do not have direct Android equivalents; IP rule cards show Android-appropriate fields (network scope, enforcement, tunnel exclusion, last test).
- **Rule state on non-LocalFlow VPN / no VPN:** config still saved. On API 33+ with LocalFlow VPN Mode not active, enabled BYPASS rules are `CONFIGURED` (“not enforced; LocalFlow VPN is inactive”). When LocalFlow VPN becomes active and the exclusion is accepted into an established plan, they can become `ROUTE_APPLIED` (not `CONNECTIVITY_VERIFIED` automatically; see §3.13 for proof limits). On failure/unsupported/lockdown, `BLOCKED_OR_FAILED`.
- **`THROUGH_VPN` IP rules:** remain `PLANNED`, not enforced, even in LocalFlow VPN Mode in the first Android implementation. (A future release could define per-destination forced tunnel behavior, but only when LocalFlow owns the tunnel and only if product explicitly scopes it; do not implement silently.)
- **No routing around an active third-party VPN:** if LocalFlow VPN Mode is selected while another VPN is active, the app must not pretend exclusions apply; it offers the system consent flow to replace the third-party VPN with LocalFlow VPN (explicit user confirmation), and until then all LocalFlow rules are not enforced.

#### 3.7.3 Rejected alternative: local TUN relay without a remote VPN

One might imagine establishing a local `VpnService` TUN with routes for IP rules only and relaying packets to the physical network via protected user-space TCP/UDP proxies, without a remote tunnel. Do **not** implement this in v1:

- It still consumes the single VPN slot and stops any third-party VPN, so it cannot provide the Windows “keep LAN direct while third-party VPN stays connected” behavior.
- It requires a full user-space TCP/IP stack and NAT/proxy relay, DNS/ICMP handling, and careful security isolation; closing the fd or crashes can alter routing for all apps.
- It offers little value over normal direct networking when no VPN is in use, while adding high risk and likely Play/VPN policy scrutiny as a “VPN” that does not encrypt traffic to a gateway.

If a future product wants per-IP local relay behavior, treat it as a separate architecture/security project, not a shortcut.

### 3.8 DNS, IPv4, IPv6, TCP, UDP, and ICMP handling

| Area | Android platform behavior | LocalFlow blueprint |
|---|---|---|
| **IPv4** | `LinkProperties` exposes IPv4 addresses/routes; `VpnService.Builder` adds IPv4 TUN address/routes; sockets support `Inet4Address`; `Network.bindSocket` binds IPv4 sockets to a Network. | Same single-host validation as Windows (`NormalizeIP`: reject CIDR, unspecified, loopback, multicast, `255.255.255.255`; accept other unicast IPv4); diagnostics TCP are `tcp4`, literal IPv4 only; no hostname rules. |
| **IPv6** | `LinkProperties` reports IPv6 `LinkAddress`/routes/DNS; `Builder` supports IPv6 addresses/routes/excluded IPv6 `IpPrefix`; VPN traffic of a family with no address/route/DNS is blocked by default for VPN-routed apps unless `allowFamily` is called (which lets it fall through/use underlying family, a potential leak). | Monitor Mode observes/displays IPv6. IP rules/diagnostics remain IPv4-only in v1 (no IPv6 exclusion UI). LocalFlow VPN: tunnel IPv6 only if upstream engine supports it end-to-end (TUN IPv6 address, `::/0` or upstream routes, IPv6 DNS/exclusions as needed). If IPv4-only upstream: do **not** add IPv6 TUN config and do **not** call `allowFamily(AF_INET6)` for tunneled apps; Android blocks their IPv6 (fail-closed, no leak), and UI/captions state “IPv6 is not carried by LocalFlow VPN; tunneled apps cannot use IPv6 while connected.” `WI-FI_ONLY`/disallowed apps are outside LocalFlow VPN and use underlying IPv6 normally (unless lockdown). Supporting both protocols is a product decision (§6). |
| **DNS** | System resolver uses each network's `LinkProperties.getDnsServers()`; private DNS (DoT, strict/opportunistic) is reflected via `isPrivateDnsActive()`/`getPrivateDnsServerName()`, and apps implementing their own lookups must honor it; VPN can push DNS via `addDnsServer` or omit it, in which case the system default network's DNS servers are used; apps using DoH/DoT or hardcoded resolvers may ignore VPN DNS. | Monitor Mode: display DNS servers/private DNS state from `LinkProperties`; no DNS changes; diagnostics never resolve hostnames (input is IPv4); default system resolution applies. LocalFlow VPN: upstream profile/engine supplies DNS servers; builder adds validated DNS servers if the tunnel design requires it. If no DNS servers are added, document that system uses underlying/default DNS and that DNS traffic from tunneled apps follows the tunnel routes and may fail or leak depending on upstream—test, don't assume. A full tunnel should use DNS pushed by the upstream (and ensure DNS traffic is tunneled or deliberately excluded); a split/IP-only configuration must choose and document DNS behavior. No DNS policy/blocklists/DNS interception in v1. Captive portals/private DNS remain user/system concerns. |
| **TCP** | Raw sockets through `java.net.Socket`; binding via `Network.bindSocket(socket)` before `connect`; VPN TUN carries raw TCP packets for tunneled apps and requires a real TCP/IP stack/upstream engine to carry them. | Diagnostics: optional TCP connect test (`tcp4`, reuse address not needed, fresh socket, `soTimeout`, `connect(InetSocketAddress(dest, port), timeoutMs)`), capture `localSocketAddress` after success, always close. Only the selected `Network` bound socket (or unbound system default) is tested; a TCP connect proves reachability on that path, not that another app uses it or that the rule is enforced for another app. LocalFlow VPN data plane: forwarded only by the upstream tunnel engine; do not hand-implement TCP. |
| **UDP** | `DatagramSocket`/`DatagramChannel`; can bind a socket to a Network; UDP is connectionless, so a successful send proves only that the local stack accepted/emitted the datagram, not delivery. DNS/QUIC/games use UDP. | No UDP policy engine. Optional secondary diagnostic “UDP send test” (off by default or clearly secondary): send a small datagram to `dest:port`, report “send accepted; delivery not proven” or the send exception; never use it to claim `CONNECTIVITY_VERIFIED`. UDP flows of tunneled apps are carried only through the upstream tunnel (when supported); excluded routes/WI-FI_ONLY apps use underlying networking like any IP traffic. |
| **ICMP** | Ordinary apps cannot open raw ICMP sockets without special/privileged capabilities; there is no public `IcmpSendEcho2Ex` equivalent. `InetAddress.isReachable(timeout)` is implementation-dependent (may use ICMP if permitted or TCP echo port 7) and returning `false` is not proof the host is down; Android docs/OEM behavior differ. | Diagnostics must **not** use `isReachable` as authoritative reachability or gateway control. UI shows “ICMP echo: not available to ordinary Android apps — configure a TCP test port” and “Gateway control probe: not available (no public ICMP/ARP API).” Upstream tunneled traffic may carry ICMP if the tunnel engine supports it, but LocalFlow does not claim ICMP diagnostics. |
| **Multicast / broadcast / service discovery** | mDNS/SSDP/LLMNR/broadcast behavior differs by transport, AP/client isolation, power mode, and VPN; `WifiManager.MulticastLock` would be needed for some multicast receive scenarios; no LocalFlow support. | No discovery features in v1. Do not claim `/32` IP rules or LocalFlow VPN improve mDNS/SSDP/broadcast; LocalSend-style work remains unimplemented on Windows and is not ported. Android 16 LNP (eventual enforcement) also gates local-network operations; track it. |
| **Ports** | Port only scopes sockets (TCP test port), not VPN routes or app package lists. | Same as Windows: optional TCP test port is diagnostic only; IP rules and app policies are not port-specific. |

### 3.9 Permissions, foreground services, battery restrictions, and Android 16 compatibility

#### 3.9.1 Permissions

| Permission / component | Type | Needed? | Purpose and constraints |
|---|---|---|---|
| `android.permission.INTERNET` | Normal (install-time) | Yes | Diagnostics sockets, upstream tunnel sockets. |
| `android.permission.ACCESS_NETWORK_STATE` | Normal | Yes | `ConnectivityManager` callbacks, capabilities, link properties. |
| `android.permission.FOREGROUND_SERVICE` | Normal | Yes if LocalFlow VPN Mode ships | Foreground `VpnService`. Base permission required for all FGS since API 28/34 rules. |
| `android.permission.FOREGROUND_SERVICE_SYSTEM_EXEMPTED` | Normal (type-specific) | Yes if using `systemExempted` VPN FGS | Required alongside `FOREGROUND_SERVICE` for that FGS type (see type choice discussion §3.5.1). If using `specialUse` instead, use `FOREGROUND_SERVICE_SPECIAL_USE` and Play declaration. |
| `android.permission.POST_NOTIFICATIONS` | Runtime (API 33+) | Request with rationale | Failure warnings and foreground notification visibility. Denial does not prevent app use; degrade to in-app banners and explain. Check `shouldShowRequestPermissionRationale` and handle permanent denial with app notification settings link. |
| `android.permission.BIND_VPN_SERVICE` | Signature/system, declared on service only | Not requested | Ensures only system can bind the VpnService; never request it at runtime. |
| `android.permission.QUERY_ALL_PACKAGES` | Normal but Play-restricted special access | Optional; avoid unless Play approved | Full installed-app visibility. Prefer `<queries>` launcher intent (no permission). If used, document Play declaration and privacy. |
| `android.permission.RECEIVE_BOOT_COMPLETED` | Normal | Not needed for MVP | Do not add unless a concrete boot receiver is implemented. Always-on VPN is managed by the system; WorkManager reschedules itself. A monitor-mode boot receiver cannot start an indefinite FGS for dataSync/specialUse without restrictions/justification. |
| `android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Normal | **Do not request** | Play-policy restricted; battery optimization is not a prerequisite for VpnService. Provide an optional link to app battery settings only; never block functionality on exemption. |
| `ACCESS_FINE_LOCATION`, `ACCESS_BACKGROUND_LOCATION`, `NEARBY_WIFI_DEVICES` | Runtime | **Not for MVP** | Not needed for network/VPN/transport diagnostics via `ConnectivityManager`; SSID/BSSID/MAC are omitted. Revisit only for an explicitly justified Wi-Fi-name feature or future LNP enforcement (see §3.3.3). |
| `READ_PHONE_STATE`, `ACCESS_WIFI_STATE`, `CHANGE_NETWORK_STATE`, `CHANGE_WIFI_STATE` | Various | **Not needed** | LocalFlow does not toggle networks, read carrier state, or bind/configure Wi-Fi; avoiding these keeps permissions minimal and avoids Play justification. |
| `USE_FULL_SCREEN_INTENT`, `SYSTEM_ALERT_WINDOW`, `SCHEDULE_EXACT_ALARM`, `FOREGROUND_SERVICE_DATA_SYNC` | — | **No** | Not part of the design. Do not use `dataSync` for continuous monitoring (Android 15+ 6h/24h timeout, Play scrutiny). |

Declare only permissions actually used by shipped features; if LocalFlow VPN Mode is feature-flagged off in a build, its FGS permission/service can remain declared but unused or be isolated by build variant—decide during release hardening to minimize permission surface.

#### 3.9.2 Foreground services and background execution

- **VPN service (LocalFlow VPN Mode only):** `VpnService` started via `startForegroundService`/`startService`, immediately `startForeground` with the chosen VPN-appropriate FGS type (`systemExempted` recommended; validate `specialUse` alternative) and ongoing notification. While active, it legitimately keeps the process alive to process TUN packets and upstream traffic. Android shows its own system VPN UI too. When disconnected, stop foreground and service; never keep the VPN FGS alive without an active TUN.
- **Monitor Mode:** no indefinite foreground service is justified by the core function. Accept that `ConnectivityManager` callbacks and in-process polling stop when the process is killed. WorkManager periodic work (minimum ~15 minutes, inexact, subject to Doze/App Standby/OEM battery managers) refreshes a snapshot, evaluates failure notifications, and may persist last activity. If product wants “always running” Monitor Mode, that requires an explicit foreground service type with Play policy justification and user-visible ongoing notification; `dataSync` is time-limited on Android 15+ (6h/24h) and `specialUse` needs review. Do not quietly ship a fake or untyped FGS. Recommendation: Monitor Mode is foreground-app-first + best-effort WorkManager in v1; Settings copy explains this honestly.
- **Doze/App Standby/OEM killers:** periodic WorkManager runs can be deferred; callbacks pause when process is frozen/killed. Do not disable battery optimization programmatically; add a text action “Open battery settings” for users who want fewer background limits. Foreground VPN service is the only design that needs continuous real-time packet processing; OEMs may still kill apps, so runtime must recover from process death and not persist false “connected” state.
- **Notifications:** create channels `localflow_vpn` (low importance, ongoing) and `localflow_alerts` (default importance for failure notifications) in `Application.onCreate` (API 26+). Check `POST_NOTIFICATIONS` (API 33+) before posting failure alerts; if denied, skip OS notifications, keep in-app banners/Snackbar, and show Settings row with “Notifications are off.” Do not trigger runtime permission dialog cold at first launch without context; request when user enables failure notifications or connects VPN, with rationale.
- **WorkManager setup:** unique periodic work name `localflow_background_check` with `ExistingPeriodicWorkPolicy.UPDATE`/`KEEP` per product; input data only non-sensitive enums; use no network constraint (`NOT_REQUIRED`) for snapshots and handle no-network inside the worker (so the worker can record “no network”/review states instead of being skipped). Worker constructs engine/repositories, waits for first observation with timeout, runs reconcile/snapshot, posts notification on new failures if permitted, returns success/retry. Do not run diagnostics probes for all rules in background on every 15-minute run by default; only lightweight snapshot/state check (or user-enabled target tests with clear battery note).

#### 3.9.3 Android 16 compatibility checklist

| Android 15/16 behavior | LocalFlow requirement | Verification |
|---|---|---|
| Edge-to-edge enforced at target 35+, opt-out deprecated/disabled at target 36 | Use `enableEdgeToEdge`, Compose insets/Scaffold, no `windowOptOutEdgeToEdgeEnforcement`; test gesture + 3-button + cutout | Android 16 emulator/device screenshots; no controls under system bars. |
| Predictive back enabled by default at target 36; `onBackPressed`/`KEYCODE_BACK` no longer dispatched | Navigation Compose back stack + `PredictiveBackHandler` where custom; do not disable `enableOnBackInvokedCallback` long-term | Test back from sheets/dialogs/search/nested Network tabs; back preview animation. |
| Orientation/resizability/aspect restrictions ignored on sw≥600dp | No portrait locks, no `resizeableActivity=false`, no fixed aspect ratio; responsive layouts with window size classes | Foldable/tablet resize, split-screen, desktop windowing; state preserved on rotation/resize. |
| `elegantTextHeight` deprecated/ignored at target 36 | Flexible text heights, `sp`, lineHeight, no clipping at large font scale/complex scripts | Font scale 200%, long strings, accessibility tests. |
| Fixed-rate scheduling backlog change (at most one missed `scheduleAtFixedRate` task runs on lifecycle return) | Do not rely on catch-up periodic jobs; trigger explicit reconcile on app resume/network callbacks; WorkManager handles periodic background separately | No unit test depends on coalesced missed ticks; resume triggers refresh. |
| 16 KB memory page-size devices | Java/Kotlin-only build is fine; any upstream library's `.so` files must be 16 KB-aligned (AGP 8.5.1+, NDK r28+, vendor-compliant); test APK/AAB | `adb shell getconf PAGE_SIZE` = 16384 on test image/device; APK Analyzer alignment, zipalign `-P 16`. |
| Local Network Protection (opt-in phase in Android 16, future enforcement) | Track official docs; diagnostics to LAN addresses may need Nearby devices permission when enforced; provide rationale/migration; do not assume LAN sockets unchanged | Test with compatibility flag once target build available; add permission flow as required when Android announces enforcement. |
| Foreground service types/timeouts (Android 14/15+) | Declare correct VPN-like FGS type/permission; no `dataSync` for continuous monitoring; handle start exceptions; declare Play FGS use; test `onTimeout` only if using limited types | API 34–36 emulator/device, background and boot/always-on starts, Play pre-launch report. |
| Notification permission (API 33+) and Android 16 posting rules | Request at contextual moment, handle denial/permanent denial, keep foreground notification compliant; test channels | Permission grant/deny/revoke; notification task manager visibility. |

### 3.10 VPN lifecycle and network-change monitoring

#### 3.10.1 State machine

```text
                 ┌────────────┐  user selects LocalFlow VPN Mode / config valid
                 │ DISCONNECTED│◀──────────────────────────────────────────────┐
                 └─────┬──────┘                                                │
       connect()       │  VpnService.prepare(context)                          │
                       ▼                                                       │
                 ┌────────────┐  non-null Intent  ┌──────────────────┐        │ cancel / deny / error
                 │ PREPARING  ├──────────────────▶│ CONSENT_REQUIRED │────────┤
                 └─────┬──────┘                   └────────┬─────────┘        │
          null (already│prepared)                          │ RESULT_OK        │
                       └──────────────┬────────────────────┘                  │
                                      ▼                                         │
                 ┌────────────┐  startForeground + load plan  ┌──────────────┐  │
                 │  STARTING  ├─────────────────────────────▶│ ESTABLISHING │──┤ establish()==null / exception
                 └─────┬──────┘                               └──────┬───────┘  │
                       │                                             │ tun != null & upstream Connected
                       │                                             ▼
                       │                                      ┌──────────────┐  upstream lost   ┌────────────────────┐
                       │                                      │   CONNECTED  ├─────────────────▶│ BLOCKED_NO_UPSTREAM│
                       │                                      │ (policy rev) │◀─────────────────┤ (service alive,    │
                       │                                      └───┬──────┬───┘  reconnect ok    │ tunneled packets   │
                       │                    policy/package/rule │      │ underlying handover    │ not forwarded)     │
                       │                    changed             │      └─────────────┐            └─────────┬──────────┘
                       │                                          ▼                    ▼                      │ disconnect/stop
                       │                                      ┌──────────────────────────┐                 │
                       │                                      │ REBUILDING_POLICY /      │                 │
                       │                                      │ RECONNECTING (new iface │                 │
                       │                                      │ before closing old; keep │                 │
                       │                                      │ old on failure)          │                 │
                       │                                      └────────────┬─────────────┘                 │
                       │                                                   │ success                        │
                       │                                                   ▼                                ▼
                       │                                      ┌──────────────────────────┐         ┌──────────────────┐
                       └──────────────────────────────────────┤ CONNECTED / DISCONNECTING│────────▶│    DISCONNECTED  │
                           user disconnect / system onRevoke  └──────────────────────────┘  close  └──────────────────┘
```

State names are runtime enum values (`VpnSessionState`), not persisted configuration. `VpnRuntimeState` includes: `state`, `isPrepared` (best-effort; always re-check with prepare before connect), `sessionId`/`policyRevision`/`activePlanRevision`, `localFlowOwnedVpn`, `upstreamState`, `activeAppScope`, `excludedPrefixes`, `assignedAddresses`, `dnsServers`, `isAlwaysOn`/`isLockdownEnabled` (own service only, while running), `lastError`, `startedAt`, `connectedAt`, `lastEvent`. The UI derives labels from state + engine view.

#### 3.10.2 Triggers and reactions

| Trigger | Monitor Mode | LocalFlow VPN Mode (service active unless noted) |
|---|---|---|
| App process starts / Activity resumes | Register callbacks if needed, wait first observation, reconcile; refresh `lastUpdated`. | Engine observes runtime + network callbacks; reconcile; if service is dead and mode persisted, show “not active” + Connect action; never auto-establish without prepare unless system always-on started service. |
| Default network changes (Wi-Fi↔cellular, VPN on/off, capability/link changes) | Update snapshot, re-evaluate IP/app statuses (`CONFIGURED`), post failure notifications if enabled, update UI. Debounce ~250–500 ms. | Update non-VPN networks; call upstream `updateUnderlyingNetworks`/`VpnService.setUnderlyingNetworks`; request upstream reconnect/handover; keep TUN if possible; recompute statuses. If default becomes another VPN while own service not active, observe only; if own service active and replaced, system calls `onRevoke()`. |
| Observed non-VPN networks changed (underlying lost/gained) | Snapshot update; diagnostics selector updates (remove lost networks; do not keep stale bound sockets). | Same; upstream engine tries new underlying networks; if no underlying network, tunnel remains active but all upstream/tunneled traffic times out → show `BLOCKED_OR_FAILED`/no underlying warning; no fake recovery. |
| IP rule config change (add/edit/delete/enable) | Validate/persist; recompute rule views; statuses remain `CONFIGURED`/`DISABLED`/`PLANNED`; Snackbar. | Validate/persist; if LocalFlow VPN active and API 33+ and BYPASS rules changed, compile new plan with updated excluded prefixes, re-establish/rebuild; update statuses after active plan revision changes. |
| App policy change (add/edit/remove/enable/disable/approve) | Validate/persist; catalog refresh; statuses `CONFIGURED`/`DISABLED`; Snackbar. | Validate/persist; if active, compile new app scope/exclusions and re-establish (new interface before closing old; keep old on failure); update catalog/rules; policy-only metadata edits that don't change scope need no rebuild. |
| Tunnel scope / operating mode change | Persist; UI/Settings re-render; no service. | Switching scope while active requires re-establish; switching to Monitor disconnects LocalFlow VPN first (confirm dialog). |
| Package added/removed/replaced/changed | Refresh catalog; managed package rules update baseline warnings/missing state; statuses config-only. | Also recompile app scope; if a managed package was removed from the list, re-establish with remaining packages; if allowlist becomes empty, stop/fail setup; if managed package newly installed, re-establish to include it (subject to scope) and mark baseline changed/review. |
| Upstream connection lost / upstream error | N/A | Runtime transitions to `BLOCKED_NO_UPSTREAM` (tunneled packets not forwarded); if `autoRecovery` true, exponential backoff reconnect (e.g., 1s, 2s, 4s… capped 30–60s, reset on success; exact schedule a product choice) while service alive; on success return to `CONNECTED`. If recovery disabled, stay blocked until manual reconnect/disconnect. Never leak packets to underlying. |
| User taps Disconnect / notification Disconnect | No-op. | Close TUN fd and upstream, cancel timers/scope, update runtime, remove foreground notification, stopSelf → Disconnected. |
| System revoke (`onRevoke`) / VPN Settings forget / another VPN replaces LocalFlow | N/A | `onRevoke()` closes resources, transitions Disconnected (reason `revoked`), does not re-establish in response. UI explains “LocalFlow VPN was disconnected or replaced by the system/user.” |
| System always-on starts service (if enabled) | N/A | Service detects an unflagged/unplanned start and treats it as system-initiated: rebuild from persisted profile and start foreground, without launching interactive consent from the service (`VpnService.prepare` is an Activity/context consent API that shows UI). Always-on selection in system Settings is the user's authorization. If `establish()` returns null/not prepared, log/notify and stop; do not loop. Until own always-on support is implemented and tested, metadata `false` disables this path. |
| Device boot | WorkManager reschedules; no boot FGS. | Always-on VPN (if supported and selected by user) is started by system; otherwise nothing automatic; manual connect requires user/prepare. |
| WorkManager periodic worker | Runs a lightweight engine snapshot with timeout; updates data/activity; posts failure notifications if permitted; no continuous loops. | Worker avoids duplicating active VPN service work (if runtime active/service owns process, worker can just record/last-check snapshot or skip). |

Reconciliation in Android is event-driven plus an in-process fallback timer while the UI/service is alive (`foregroundPollSeconds`, default 30 s, normalized 5–3600 s, only a fallback; do not create a wake lock just to poll). WorkManager handles background cadence separately. Coalesce/debounce config/package/network bursts in the engine, serialize mutations with a `Mutex`, and publish one consistent `EngineView`.

### 3.11 Configuration storage and persistence

- **Settings:** DataStore Preferences (or Proto DataStore) with a schema version. Fields shared semantically with Windows: `logLevel` (`debug/info/warn/error`, default `info`), `notifyOnFailure` (true), `autoRecovery` (true), `foregroundPollSeconds` (30; clamp 5–3600), plus Android-specific: `operatingMode` (`MONITOR` default, `LOCALFLOW_VPN`), `tunnelScope` (`ALL_EXCEPT_WI_FI_ONLY` default; `ONLY_THROUGH_VPN` retained in the enum for future use and hidden from UI in v1), `backgroundCheckMinutes` (0=off, or 15/30/60/360; default 30 per §6 Q12), and `lastNotifiedFailureFingerprint` (internal alert-dedupe state). Automatic VPN reconnection reuses `autoRecovery`; there is no separate `lastCatalogScanAt` persisted setting (derived/not needed). Windows-only fields (`startWithWindows`, `startMinimized`, `monitorInBackground`, `pollSeconds` as Windows UI meaning) are not persisted on Android; if importing a Windows bundle, ignore unknown keys safely and map shared `logLevel`/`notifyOnFailure`/`autoRecovery`; map `pollSeconds` to `foregroundPollSeconds` only if in range, otherwise default. Upstream tunnel profiles/credentials are NOT part of this schema yet; when an upstream is added, store non-secret profile metadata in DataStore/Room and secrets (private keys/passwords/tokens) in Android Keystore-backed encrypted storage (e.g., `EncryptedSharedPreferences`/`EncryptedFile` per current AndroidX Security guidance, or library-provided secure storage), never in Room plaintext, export bundle, logs, or backups.
- **IP rules:** Room entity `IpRuleEntity` mirroring shared fields (`id` 16-hex random, `name`, `ip` canonical IPv4, `port` 0 when absent, `policy`, `description`, `enabled`, `createdAt`, `updatedAt` epoch millis/ISO). DAO exposes `Flow<List<IpRuleEntity>>`; repository maps to domain `IpRule` and validates with the shared IPv4 normalizer before insert/update. Unique index on `ip`; duplicate IPs fail with friendly error. IDs generated with `SecureRandom` 8 bytes hex (match Windows shape); collision check/retry. Sanitization on import/load: invalid/duplicate IP dropped or error summary; policy only `BYPASS_VPN`/`THROUGH_VPN`; blank name→IP; port invalid→0; timestamps preserved/defaulted consistently. No runtime status columns.
- **App rules:** Room entity keyed by `id`, unique `packageName`; fields `name`, `description`, `policy`, `enabled`, baseline (`baselineVersionCode: Long?`, `baselineVersionName: String?`, `baselineLastUpdateTime: Long?`, optional `baselineSigningDigest: String?` if added later), timestamps. Package identity immutable after add; edit updates name/policy/description and preserves baseline/enabled/createdAt. Limit app rules to 256 (mirroring Windows) or a documented Android limit; package name max 255 chars/validated by PackageManager; display name ≤120 runes, description ≤500. On import, resolve labels/icons from installed packages; keep missing packages as rules with missing state and warning. Baseline first recorded from actual installed `PackageInfo` on add; approving updates baseline. Treat `versionCode` mismatch, `lastUpdateTime` mismatch, or missing recorded fields as `CHANGED`/review warning; missing package as `MISSING`. This is a review flag, not a cryptographic attestation; if signing digest is added, document its semantics and Play App Signing rotation handling before shipping it.
- **Atomicity/transactions:** Room transactions for rule + related metadata; DataStore atomic. Export writes via SAF `ContentResolver.openOutputStream(uri, "wt")` off the main thread. Because SAF cannot atomically rename inside an arbitrary document provider, serialize and validate the complete bundle to a local temp file first, then copy those bytes to the user-selected URI and report any copy failure (a partial destination document is possible; live LocalFlow config remains untouched). For import, read to memory with a size cap (e.g., 2 MiB), validate/parse fully and compute sanitized replacement; apply to DataStore + Room in a transaction-like sequence with rollback of in-memory/persisted old values if a step fails (store snapshots, restore; Room `withTransaction`; DataStore edit is atomic per file; document that cross-store import is best-effort rollback and verify imported result). Never leave half-imported rules visible.
- **Logs and activity:** local rotating log file in app internal storage (e.g., `filesDir/logs/localflow.log`, up to 2 MiB × 1 backup) + in-memory ring 300 entries; engine Activity ring max 150 published in `EngineView`, persisted optionally in Room bounded (e.g., last 200) if needed for Dashboard after process restart (Windows activity is in-memory only; persisting a bounded recent activity/history is an Android product choice, document if enabled). Logs include interface/net labels, IPs, package names, error text—no packet payloads, no credentials/keys/SSID/BSSID/MAC by default; review before export. Clear logs action in Settings (optional).
- **Diagnostics history:** optional local Room table with size cap (e.g., 50 reports) and clear action; stored report includes destination, port, labels, outcome, failure tokens, timestamps, no raw sockets handles; excluded from export bundle. If not implemented, Diagnostics shows only the current/last report in memory and reset on process death; either is acceptable, decide in Phase 2.
- **Backups:** set `android:allowBackup="false"` or data-extraction rules to exclude logs/history and (once added) secret storage; config export via SAF is the explicit user path. If Auto Backup is enabled for rules/settings, document it; default recommendation for a network/security utility: disable cloud backup or explicitly exclude sensitive runtime/log data, with export/import as the supported migration path.
- **Schema versioning:** bundle `version: 1`, `app: "LocalFlow"`. Android codec uses `Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false }` for imports, validates `app` empty or `LocalFlow`, rejects unsupported future version >1 with a clear error, rejects excessive counts (e.g., rules >2048 raw, appRules >4096 raw before sanitizing/truncating, mirroring Windows bounds), sanitizes, and reports counts imported/skipped/repaired. Export writes `app`, `version`, `exportedAt`, `config` (settings), `rules`, `appRules`; optional `android` block if extra Android-only values are not representable in shared `settings` (but keep bundle parseable by future tools; document fields). No runtime status, no logs, no secrets, no upstream credentials.

### 3.12 Error handling and diagnostics

#### 3.12.1 Diagnostics flow (Monitor Mode and common path)

```kotlin
sealed interface PathKind { data object NetworkBound : PathKind; data object SystemDefault : PathKind /* data object LocalFlowTunnel : PathKind if own-rule verification is added */ }

data class AndroidDiagnosticRequest(
    val destination: String,          // canonical IPv4
    val port: Int?,                   // 1..65535 or null
    val selectedNetworkKey: String?,  // null => SystemDefault/unbound; must be a non-VPN Network currently available for NetworkBound
    val selectedNetworkLabel: String, // display snapshot only
    val pathKind: PathKind,
    val timeoutMs: Long = 2_000,
    val udpProbeEnabled: Boolean = false, // optional, secondary only
)

data class AndroidDiagnosticReport(
    val id: String, val checkedAt: Long, val destination: String, val port: Int?,
    val pathKind: PathKind, val selectedNetworkLabel: String?, val selectedInterfaceName: String?,
    val defaultNetworkLabel: String?, val defaultTransportIsVpn: Boolean, val vpnActive: Boolean,
    val observedVpnOwner: VpnOwnerCategory, // LOCALFLOW / OTHER_OR_UNKNOWN / NONE
    val boundToSelectedNetwork: Boolean, val bindError: String?,
    val localSocketAddress: String?, val tcp: TcpProbeResult?, val unboundControl: TcpProbeResult?,
    val udpSend: UdpSendObservation?, // only if requested; "send accepted, delivery not proven"
    val icmpAvailable: Boolean = false, val gatewayControlAvailable: Boolean = false,
    val reachable: Boolean, val outcome: DiagnosticOutcome, // CONNECTIVITY_VERIFIED / CONFIGURED / BLOCKED_OR_FAILED / ROUTE_APPLIED
    val failureKind: String?, val failureLayer: FailureLayer?, val diagnosis: String?, val warnings: List<String>,
    val matchingIpRuleId: String? = null, val latestRuleTest: Boolean = false,
)
```

Probe algorithm (runs on `Dispatchers.IO`, never main thread):

1. Validate destination with the shared IPv4 normalizer and port 0/empty or 1–65535. Resolve a fresh `Network` handle from the data source by `selectedNetworkKey` for `NetworkBound`; if the selected network was lost since selection, fail early (`network_unavailable`, layer `probe_bind`/`network`) and ask the user to choose again. For `SystemDefault`, use an unbound socket.
2. **TCP primary (if port present):** create a fresh `Socket()`. If `NetworkBound`, call `network.bindSocket(socket)` inside try/catch before connecting (catch `IOException`, `SecurityException`, `IllegalArgumentException`). Set `soTimeout` via `connect(InetSocketAddress(dest, port), timeoutMs)` (and/or `soTimeout`), measure elapsed ms. On success, capture `socket.localSocketAddress` (IP + port) as evidence of binding/path, close in `use`/finally. Do not use `InetAddress.isReachable`, raw sockets, or TCP echo tricks.
3. **Classification:** timeouts → `SocketTimeoutException`/message containing “timeout”/“timed out” → `timeout`; connection refused (`ConnectException` message “refused”/“ECONNREFUSED”) → `refused`; no route/host unreachable (`NoRouteToHostException`/`SocketException` “unreachable”/“ENETUNREACH”/“EHOSTUNREACH”) → `unreachable`; network down (“ENETDOWN”/“network is down”) → `network_down`; permission/security/bind errors (`SecurityException`, messages “EACCES”, “EPERM”, “Permission denied”, “Operation not permitted”, bind failure before connect) → `permission_denied`/`bind_failed`; connection reset → `reset`; anything else → `other` with raw message in debug detail only. Keep the raw exception text out of primary UI where it is noisy, but include a friendly explanation. Java/Android does not expose Winsock codes; do not display WSAE* error numbers.
4. **Unbound system-default control:** run only when a `NetworkBound` TCP attempt failed with a permission/bind/security error before or during connect (an unbound control is not run on timeout/refused failures; a user can instead re-run the diagnostic with **System default** selected). Create a fresh unbound `Socket` and attempt the same TCP connect with the same timeout. Label it clearly “System default control (unbound; may use the active VPN).” Interpretation: if bound-to-non-VPN failed but the default control succeeded, the system-default path (possibly VPN) works; the selected underlying path was blocked or unavailable to LocalFlow. Attribute failure to `local_filter` (label: “Active VPN, lockdown or platform restriction — outside LocalFlow”; not proof of a kill switch) and add a warning “If you expected the selected Wi-Fi network to work, a VPN lockdown, per-app VPN exclusion, or device policy may be blocking non-VPN traffic.” If both fail, classify the primary exception (timeout/refused/unreachable/etc.). If `SystemDefault` is selected, no separate control is run.
5. **Reachability aggregation:** TCP success on the primary selected path → `reachable = true`; primary TCP failure (even if UDP send succeeded or unbound control succeeded) → `reachable = false` for the selected path while a port is configured. No port/only UDP → there is no primary TCP probe, so report “No TCP test port configured”, `reachable=false`, outcome `CONFIGURED` (no `CONNECTIVITY_VERIFIED`). With a port and primary TCP success, outcome is `CONNECTIVITY_VERIFIED` for the diagnostic path. If the bound path fails and the unbound system-default control succeeds, keep `reachable=false`, `outcome=BLOCKED_OR_FAILED`, layer `local_filter`, and a diagnosis explaining both (“Selected network path was blocked; system default control succeeded (may use the active VPN or another path)”).
6. **UDP send (optional, only if enabled):** create `DatagramSocket`, bind to `Network` if NetworkBound, send a tiny payload (e.g., zero bytes or `"LocalFlow"`) to `dest:port`; mark `sendAccepted=true` on success or error token on exception. Never treats send success as reachability/delivery; UI row says “UDP datagram sent — delivery not proven.” No UDP control/gateway probe.
7. **ICMP/gateway:** not attempted; report unavailable info rows. No `InetAddress.isReachable`. On future Android versions with a supported public API (none assumed), revisit as a separate feature.
8. **Attribution/diagnosis:** if the selected path is LocalFlow VPN–related only when an own-tunnel probe feature exists; initial Diagnostics tests LocalFlow's own bound sockets outside the tunnel, so its failure layers are `probe_bind` (LocalFlow selected-network binding failed), `local_filter` (selected underlying path blocked by active VPN/lockdown/device restriction — outside LocalFlow), `network` (no route/host unreachable), `destination` (timeout/refused/reset/other), `none` (success). When the active default network is VPN and a non-VPN bound probe fails while the unbound control succeeds, this is NOT evidence that LocalFlow's TCP source binding is wrong; it is consistent with VPN lockdown or per-app VPN policy blocking non-VPN traffic; attribute `local_filter` and explain. Do not blame the destination when the selected network itself was blocked; if both bound and unbound fail, classify primary result and add context that a VPN is active.
9. **Rule context:** `matchingIpRuleId` is informational. In Monitor Mode, the Diagnostics verdict card always includes the chip “Diagnostic observation · no routing enforcement” and states that LocalFlow did not change routing. Diagnostic **report** outcome is `CONNECTIVITY_VERIFIED` only when a TCP port was tested and the primary selected socket path succeeded; otherwise it is `CONFIGURED` (no port) or `BLOCKED_OR_FAILED` (failed test/blocked path). This report outcome does not change the IP rule's own status: in Monitor Mode every enabled BYPASS_VPN IP rule stays `CONFIGURED`; rule cards never become `CONNECTIVITY_VERIFIED` from a diagnostic observation. A “Test” action from an IP rule card shows the report/Snackbar result while the rule status remains governed by §3.12.3.
10. **Timeout/cancellation:** whole diagnostic capped (e.g., TCP timeout 2 s per attempt + 2 s control max; no more than ~5 s); collector ties to viewModelScope; closing/cancelling cancels coroutine and closes socket in `finally`. No parallel probes from the same screen; button disabled while running. Input validation occurs before launching IO.

#### 3.12.2 Failure layers and labels (Android)

| `FailureLayer` token | Android UI label | Typical causes |
|---|---|---|
| `route` | LocalFlow rule / tunnel path | Own VPN interface/plan/inclusion missing or unsupported when LocalFlow VPN enforcement is expected. Not used for third-party VPNs. |
| `localflow_tunnel` | LocalFlow VPN tunnel / upstream | Own upstream disconnected/reconnecting, TUN/upstream error, blocked tunneled apps while fail-closed. |
| `local_filter` | Active VPN, lockdown or platform restriction — outside LocalFlow | Non-VPN bound socket denied/unusable while a VPN is active (third-party or own lockdown), device policy/OEM restrictions, selected network not available to LocalFlow. Equivalent Android wording for Windows's `local_filter`, but do **not** claim a kill switch unless evidence is strong; say “likely/consistent with VPN lockdown/per-app VPN policy or device restrictions.” |
| `probe_bind` | LocalFlow probe / network binding | Selected network handle lost, `bindSocket` failed, invalid network, LocalFlow could not set up the test socket. (Replaces Windows `local_bind`; use `local_bind` only if maintaining a shared status enum alias.) |
| `network` | Network route / link | Unreachable network/host, no route, underlying network changed/lost. |
| `destination` | Destination device or port | Connection refused, timeout, reset, service not listening, host firewall/AP isolation, offline device. |
| `none` | None | Success/no failure. |

Product/failure tokens: reuse `permission_denied`, `filtered`, `timeout`, `refused`, `unreachable`, `network_down`, `reset`, `other` where meaningful; Android-specific additions `bind_failed`, `network_unavailable`, `route_missing`, `route_not_enforced`, `tunnel_unavailable`, `vpn_consent_denied`, `vpn_revoked`, `package_missing`, `unsupported_on_api`. Document that Android error classification is exception/message-based and therefore heuristic; avoid over-precise root-cause claims. `blockedOrFailed` is a status, not a synonym for one errno.

#### 3.12.3 Engine status mapping for IP rules (Android)

| Mode / condition | Rule state | Status | Key detail |
|---|---|---|---|
| Any mode, rule disabled | disabled | `DISABLED` | Owned route/exclusion not applied; no enforcement for this rule. |
| Any mode, policy `THROUGH_VPN` (IP rule) | enabled | `PLANNED` | Reserved policy; not enforced; no route/tunnel change. |
| **Monitor Mode**, policy `BYPASS_VPN` | enabled | `CONFIGURED` | “Monitor Mode saves this as an IPv4 observation target; LocalFlow is not installing routes or changing other apps' traffic. Latest diagnostic: <result or not run>.” No auto `CONNECTIVITY_VERIFIED` rule status. |
| LocalFlow VPN Mode, BYPASS, VPN inactive/consent missing/upstream not configured | enabled | `CONFIGURED` | “Saved; not enforced while LocalFlow VPN is inactive.” If a third-party VPN is active, add detail that LocalFlow cannot override it. |
| LocalFlow VPN Mode, BYPASS, **API < 33** | enabled, active | `BLOCKED_OR_FAILED` | “This Android version cannot exclude individual `/32` routes from LocalFlow's VPN interface (requires Android 13/API 33). Rule cannot be enforced in LocalFlow VPN Mode.” |
| LocalFlow VPN Mode, BYPASS, API 33+, active, lockdown on | enabled | `BLOCKED_OR_FAILED` | “LocalFlow VPN lockdown blocks non-VPN traffic; excluded routes cannot reliably use the underlying physical network. Turn off Block connections without VPN in system VPN settings or use Monitor Mode.” |
| LocalFlow VPN Mode, BYPASS, API 33+, active plan includes exclusion, upstream connected, no app-path proof | enabled | `ROUTE_APPLIED` | “Excluded from the established LocalFlow VPN interface (Android excludeRoute). LocalFlow has not proven another app's traffic for this `/32`; run diagnostics for reachability on the underlying network.” |
| LocalFlow VPN Mode, BYPASS, API 33+, active, re-establishment failed / new plan not active | enabled | `BLOCKED_OR_FAILED` | “New VPN interface could not be established; previous interface remains in effect. The rule is not claimed applied to the new plan. <error>” |
| LocalFlow VPN Mode, BYPASS, API 33+, active, upstream down | enabled | `ROUTE_APPLIED` (if interface is established with the exclusion in the active plan) | “Excluded from the established LocalFlow VPN interface. LocalFlow VPN upstream is down, so tunneled apps are blocked fail-closed; the IP exclusion itself remains in the active plan.” If the interface or service failed/stopped instead, the row above or the inactive row applies (`BLOCKED_OR_FAILED` / `CONFIGURED`), never a stale `ROUTE_APPLIED`. |
| Unexpected invalid stored IP/policy | enabled | `BLOCKED_OR_FAILED` | Data error; remove/re-import. |

`CONNECTIVITY_VERIFIED` is **not** automatically assigned to Android IP-rule cards in v1 because LocalFlow cannot observe another app's path through its own TUN/excluded route without additional proof. It remains reserved for future verified probes (e.g., an owned test harness that sends traffic from a tunneled test package and confirms it bypasses/enters the TUN as intended); if added, document the exact proof method. Diagnostic reports use their own outcome as specified in §3.12.1 with diagnostic-only qualifiers in Monitor Mode. `ROUTE_VERIFIED` remains a reserved model value and is not published for Android rules unless a true verification mechanism is implemented.

#### 3.12.4 App policy error handling summary

- Invalid package name/not installed on add → validation error Snackbar/inline; do not save.
- Duplicate package policy → friendly error “An app policy for <package> already exists.”.
- Policy change while LocalFlow VPN inactive → save; status `CONFIGURED`; no tunnel actions.
- Policy change while active → new plan compiled; re-establish; on failure keep old interface, surface `ApplyError` in engine view/App Selection banner/Settings, mark affected app rules/details as not applied to current revision until retry succeeds. Retry on reconnect/next reconcile/manual reapply; never silently discard the error.
- Package uninstalled → rule remains with `MISSING` warning and `FileState/PackageState = MISSING`; enabled rule status is `BLOCKED_OR_FAILED` in every mode (matching Windows missing-executable behavior, including Monitor Mode, to prompt cleanup). Disabled missing rule = `DISABLED`. When reinstalled, update installed metadata, compare baseline (likely `CHANGED`/review), and recompile scope.
- Upstream consent denied/revoked → `VpnConsentDenied`/`Revoked` runtime event. If consent was denied before any session started, rules are saved but not enforced → `CONFIGURED` with detail “LocalFlow VPN was not started; policies are not enforced” plus an attention banner. If the VPN was revoked/stopped during an active session, the VPN is no longer active, so app policies stop being enforced; rule status returns to `CONFIGURED` with detail “LocalFlow VPN was stopped or revoked by the system/user; policies are not enforced” and Dashboard/Settings shows a warning event (never claim an active-session failure after the session has ended).
- Foreground start/type exception, `establish()` null, `SecurityException` → stop service, reset runtime, persist no connected state, log with context, UI error banner with actionable message (“Android did not allow LocalFlow VPN to start (foreground service/VPN permission). Check VPN consent and battery/background restrictions.”). No retry loop from background.

#### 3.12.5 Security notes specific to Android

- **VPN consent is explicit and revocable.** Always call `VpnService.prepare`; never start `VpnService` in background without user action unless system always-on (supported) initiated it. Do not fight `onRevoke` or another VPN selection.
- **Upstream data path must be real cryptography.** If LocalFlow VPN Mode ships, use a maintained protocol/library; require authentication/encryption, protect upstream sockets, validate server identity, handle key storage via Android Keystore/secure storage, and never log keys/traffic payloads. LocalFlow must not call itself a VPN if the TUN just drops or forwards plaintext to a remote without encryption. (Windows LocalFlow is not a VPN; Android VPN Mode changes that product/security scope.)
- **Least privilege:** no root, no shell, no hidden APIs, no accessibility abuse, no `QUERY_ALL_PACKAGES` unless Play-approved and necessary, no location for MVP, no battery-optimization whitelist request. Use `PendingIntent.FLAG_IMMUTABLE` (and explicit component/request codes) for notification/configure intents. Mark non-launcher components `exported=false` except the VpnService (protected by `BIND_VPN_SERVICE`) and launcher Activity; validate all deep-link URIs.
- **Data minimization:** logs/diagnostic history avoid Wi-Fi SSID/BSSID/MAC, precise location, carrier/phone identifiers, payload content; IP/package metadata remains local unless user exports. Disable cloud backup or exclude log/history/secret stores. Clear data wipes Room/DataStore/files; export files are user-controlled via SAF.
- **Third-party code:** Hilt/Compose/Room/WorkManager are standard; if adding an upstream tunnel or parser library, pin versions, review licenses/CVEs, keep native libs 16 KB aligned, and avoid unmaintained VPN/“packet tunnel” libraries from unknown publishers. No analytics/ads.
- **Known attribution limits:** Android diagnostics cannot prove a packet was filtered by a kill switch; labels should say “consistent with VPN lockdown/per-app policy/device restriction,” and no LocalFlow feature should attempt to defeat device-management or VPN security policies.

---

---

## 4. Windows-to-Android feature mapping

### 4.1 Summary matrix

Legend: **Direct?** = can the Windows *user-facing outcome* be reproduced on Android at all? “Partial” means only under stated conditions or relative to LocalFlow's own VPN. **Root/privileged/special** lists what an ordinary implementation would need beyond normal permissions; “No” means ordinary app APIs suffice, with user VPN consent noted where relevant.

| Feature | Windows LocalFlow (actual) | Android blueprint | Direct? | Different Android implementation? | Root / privileged / special access? | Android restriction or verdict |
|---|---|---|---|---|---|---|
| App launch & privilege model | GUI/CLI; always requires UAC admin; single Elevated Administrator Mode; no standard-user mode | Normal Android app; Monitor Mode no special access; VPN Mode user consent + foreground VPN service; no root/admin analog | Partial (different privilege concept) | Yes — `VpnService.prepare()` + FGS instead of UAC; no elevation of LocalFlow itself | No root; VPN user consent; FGS type/permission; notifications runtime permission | There is no “administrator” mode that grants control over other apps' networking. Do not display a fake “Elevated” status; show **Enforcement Mode** and VPN permission/session. |
| IP exclusion `BYPASS_VPN` | Installs owned IPv4 `/32` runtime route on physical adapter; verifies best route; updates/removes own route | Monitor Mode: saved watch/diagnostic target, `CONFIGURED`, never enforced. LocalFlow VPN Mode: TUN default route + `excludeRoute(/32)` (API 33+) for enabled rules; `ROUTE_APPLIED` when included in established plan (if device validation passes) | **No** alongside a third-party VPN; **Partial** only inside LocalFlow's own VPN and API 33+ | Yes — `VpnService.Builder.excludeRoute` instead of OS route APIs; no `/32` system route ownership | No root; VPN user consent + FGS; API 33+ for `excludeRoute` | **Cannot override or insert routes into an active third-party VPN.** On API 29–32, LocalFlow cannot enforce per-host exclusions inside its own TUN; rule stays watch-only/unsupported. Lockdown can block excluded routes. |
| IP policy `THROUGH_VPN` | Stored/displayed `PLANNED`; no route changes; `PolicySupported` true only for BYPASS | Same: `PLANNED`, no enforcement in v1; valid to keep as reserved policy | Yes (as non-enforced state) | No implementation needed; preserve model status and copy | None | Intentionally not implemented in either product; do not quietly force it in VPN Mode. |
| Physical / Wi-Fi / cellular network discovery | `GetAdaptersAddresses` + `GetIpForwardTable2`; detailed NIC index/LUID/metrics/MAC/gateways/routes; primary selection heuristic | `ConnectivityManager` default + transport callbacks for Wi-Fi/Cellular/Ethernet/USB; `NetworkCapabilities` + `LinkProperties`; network cards | Partial (different data model) | Yes — callback-based `Network` model; no raw adapter/route-table enumeration | `ACCESS_NETWORK_STATE` (normal); optional permissions for Wi-Fi names not requested in MVP | No public ifIndex/LUID/route metric/static adapter table; fields can be missing/redacted/OEM-dependent. Wi-Fi transport ≠ internet connectivity; use capabilities. |
| Wi-Fi details (SSID/BSSID/MAC/signal) | No SSID/BSSID/signal; only `IfType=71` + classification, IP/route/metrics/MAC | Transport label Wi-Fi via `TRANSPORT_WIFI`; safe `WifiInfo` fields (link speed/frequency/RSSI/standard) from `transportInfo`; SSID/BSSID/MAC omitted in MVP | No (Windows lacks these too); Partial for safe Android Wi-Fi stats | Yes — `WifiInfo` via `NetworkCapabilities.getTransportInfo()`, not WLAN/NDIS | No permission for safe fields; SSID/BSSID/MAC would need location/nearby permissions and are omitted | Do not ask for location just to show SSID; never display placeholder BSSID/MAC as real. Wi-Fi details vary by OEM/redaction. |
| VPN detection | Heuristic VPN-like adapters (keywords/type/default route) + running client process names; provider registry | Own runtime + VPN-transport network observation + default-network `TRANSPORT_VPN` fallback; 0/1 active VPN network; no installed/inactive VPN app enumeration | Partial | Yes — transport-level `ConnectivityManager` detection; no client process list | `ACCESS_NETWORK_STATE`; no special VPN-inspection permission | Cannot identify installed-but-disconnected VPN apps/adapters. Per-app VPN exclusion/UID behavior may affect which networks an app sees; validate VPN callback behavior (Phase 0 spike). |
| VPN provider / client process identification | Maps adapter keywords to WireGuard/OpenVPN/Proton/etc.; lists matching running processes via Toolhelp | **Not available** for third-party VPNs. Show “Provider not exposed on Android”; own sessions show “LocalFlow” | No | No Android implementation can provide third-party provider names reliably via public APIs | Would require privileged/system access not available to ordinary apps | Do not guess from interface names/process lists. No provider signature chips or process cards on Android. |
| VPN owns IPv4 default route | `GetBestInterfaceEx(1.1.1.1)` index matches detected VPN interface | Own VPN: runtime established + system VPN transport as default for user; third-party: cannot inspect its routes/default ownership in detail | No (third-party); Yes for own VPN (LocalFlow is the system VPN) | Yes — own runtime/plan state and observed default transport, not `GetBestInterfaceEx` | None | Cannot tell whether another VPN is “full tunnel” or split tunnel from public APIs; never claim. On Android the active system VPN is the default for tunneled apps by design. |
| **Keep LAN direct while a third-party VPN is connected (core Windows feature)** | `/32` physical routes win over VPN default route; verified independently of VPN | Monitor Mode: cannot change routing; optionally test reachability on underlying network with LocalFlow-bound socket, but cannot make other apps bypass the VPN. LocalFlow VPN Mode: **replaces** the third-party VPN, so not the same scenario | **No** (alongside third-party VPN) | Not implementable as a sidecar; only VPN client's own split-tunnel/LAN bypass setting or LocalFlow owning VPN and controlling its own routes can help | Root would be required for system routing hacks; explicitly out of scope | Make this limitation prominent in Android onboarding/Dashboard/IP Rules/VPN Detection/About. Do not market Android as “bypassing a connected VPN.” |
| App discovery & selection | Registry uninstall, Start Menu `.lnk`, App Paths; running process counts; 32×32 shell icons; manual `.exe` add; 50-row paging | PackageManager launcher `<queries>` catalog (or Play-approved `QUERY_ALL_PACKAGES`), labels + icons, version baseline; system-app toggle; search; package picker; no manual exe path | Partial (different identity) | Yes — package catalog instead of executable discovery; icons via PackageManager; baseline versionCode/versionName/lastUpdateTime | No runtime permission for launcher query; `QUERY_ALL_PACKAGES` optional Play-restricted; package visibility limits | Cannot see every installed package without Play-restricted permission; no reliable per-app “running”/process count (omit, don't fake); work-profile packages separate. |
| Per-app `THROUGH_VPN` | Outbound block on non-VPN interfaces for exact `.exe`; follows VPN default when active; fail-closed while filters applied; status `ROUTE_APPLIED`/`BLOCKED` | Monitor: saved, `CONFIGURED`, not enforced. LocalFlow VPN (disallowed scope): app uses LocalFlow tunnel; allowlist scope: app in allowed list uses tunnel. Status `ROUTE_APPLIED` only when active plan/upstream established; `BLOCKED` if upstream down while service active, missing package, API/consent problems | **Partial** — direct only relative to LocalFlow's own VPN | Yes — VPN app scope lists + tunnel data plane; **no per-app firewall** | No root; VPN consent + FGS | Cannot make an app use a third-party VPN's tunnel or block it from Wi-Fi while a third-party VPN is active. Not fail-closed if LocalFlow VPN service is stopped; no per-app traffic proof in v1. |
| Per-app `WI-FI_ONLY (BYPASS VPN)` | Blocks exact `.exe` on detected VPN interfaces; genuine bypass when full-tunnel VPN owns default is **not supported** → `BLOCKED_OR_FAILED`; works only when VPN doesn't own default | Monitor: not enforced (`CONFIGURED`). LocalFlow VPN disallowed scope: **genuinely reproducible** — add app to disallowed list so Android sends it over underlying network as if VPN absent; `ROUTE_APPLIED` while active (blocked if system lockdown on). Allowlist scope: app bypasses by not being in allowed list, `CONFIGURED` | **Partial** — genuinely yes relative to LocalFlow VPN; no against third-party VPN | Yes — `addDisallowedApplication` (or allowlist omission), which is native Android split tunneling | No root; VPN consent + FGS | Cannot bypass a third-party VPN. Even relative to LocalFlow VPN, system lockdown can block non-VPN traffic; if VPN stops, app uses normal network. Real bypass is simpler and more honest on Android than Windows when LocalFlow owns the VPN. |
| Per-app `DEFAULT` | No filter; normal Windows/VPN routing (`CONFIGURED`) | Monitor: no effect, saved policy (`CONFIGURED`). Disallowed LocalFlow scope: follows Android default = LocalFlow VPN while active, so tunneled (not a per-app exception); allowlist scope: bypasses LocalFlow VPN because only THROUGH_VPN apps are allowed | Partial (semantics depend on tunnel scope) | Yes — defined by scope compiler, no extra list call | None | Cannot make DEFAULT mean “follow a third-party VPN” while LocalFlow VPN is also active, because they cannot coexist. In disallowed mode DEFAULT behaves like THROUGH_VPN at the network layer; in allowlist mode like WI-FI_ONLY. State this in UI/help. |
| Fail-closed when VPN down / per-app blocking | Firewall filters remain until removed; THROUGH_VPN blocked on non-VPN while VPN inactive; WI_FI_ONLY never leaks; engine refuses claims if no admin/firewall disabled | While LocalFlow VPN service is alive without usable upstream, tunnel data plane must not forward tunneled packets (drop/block). When VPN service is stopped/revoked, Android restores normal networking: apps are not blocked; statuses stop claiming enforcement. No general per-app firewall. | **No** (cannot guarantee per-app fail-closed when VPN inactive/stopped) | Only partial inside own VPN data plane; requires robust tunnel drop policy and honest UX. System always-on lockdown is user-controlled and device-wide, not per-app. | No root; VPN consent/FGS | Do not promise Windows-style fail-closed blocking. Clearly say “Tunneled apps are blocked only while LocalFlow VPN remains active without upstream; disconnecting VPN restores normal networking.” |
| Helper/child executables & services | Exact `.exe` path only; same-path children covered in principle; different-name helpers/services not covered automatically; DNS follows executable scope | Package-level VPN scope covers all processes/UIDs of the selected package; system apps optionally selectable with warning; work-profile copies separate; no services-vs-app distinction in UI | Partial (actually better for same-package processes, different identity) | Yes — package/UID scope instead of path | VPN FGS/consent | No per-exe path control; cannot manage another profile's packages; shared-UID/system packages behave as Android defines. "Running" status not shown. |
| Package/executable baseline review | File size + modtime baseline; missing file → blocked; changed file → warning + Approve button, still enforced at path while warning | Package baseline: versionCode, versionName, lastUpdateTime (optional signing digest later); missing package → warning/blocked + reinstall prompt; changed version/update → warning + **Approve current version** button; invalidates when package removed/reinstalled | Yes conceptually | Yes — `PackageInfo` baseline instead of file stat; package uninstall/reinstall broadcasts trigger refresh | None | Version changes on every app update (normal); approval is a review flag, not a security attestation. No file-path replacement attack, but package update trust is OS/app-store based. |
| Route ownership, external routes, conflict avoidance, orphan cleanup | `state.json` owned routes; pre-existing direct routes external; foreign `/32` conflict untouched; cleanup only owned; runtime paths not persistent | No route ownership to manage in Monitor Mode. LocalFlow VPN: owned interface is LocalFlow's own TUN; no foreign OS route entries created. Excluded prefixes are deterministic from enabled rules and current plan; package scope recomputed; stale state impossible after restart because TUN interface disappears when fd closes. | No direct analog needed | Yes — declarative `VpnInterfacePlan` recompiled from config/current packages instead of imperative ownership store | None | Cannot claim or clean system/third-party routes; system automatically removes VPN interface on fd close/process crash. `state.json` not needed on Android; keep runtime plan revision instead. |
| DNS handling | No DNS interception/policy; resolver is system; app firewall scope includes app's own UDP/TCP 53; no DNS-specific policy | Monitor: read `LinkProperties` DNS/private DNS state; system resolver untouched. LocalFlow VPN: upstream engine supplies validated DNS or omit with documented system-default behavior; private DNS/DoH/DoT may bypass app-level assumptions; no DNS policy v1 | Partial (both lack user-facing DNS policy) | Yes — `Builder.addDnsServer` and upstream profile only in own VPN; cannot touch third-party DNS | None beyond VPN consent for own TUN | Cannot control third-party VPN DNS; cannot guarantee unencrypted DNS visibility; no hostname rules, no DNS blocklists. |
| IPv4 | Full support for IPv4 rules/routes/probes; single unicast hosts; validation as documented | Full observation/display and diagnostics; same IP normalizer; IP rules single IPv4 only; LocalFlow VPN IPv4 tunnel default + `/32` exclusions | Yes | Yes — `LinkProperties`/`Network.bindSocket`/`Builder` APIs | None | No subnet/CIDR/range rules in v1; still no port-scoped routing. |
| IPv6 | Not supported for rules/routes/diagnostics; app firewall rules not restricted by AF and project claims IPv4+IPv6 TCP/UDP scope | Observe/display IPv6 addresses/routes/DNS; no IPv6 IP rules/diagnostics v1. LocalFlow VPN: tunnel IPv6 only if upstream supports; otherwise block IPv6 for tunneled apps (do not `allowFamily(AF_INET6)` fall-through); disallowed/non-allowed apps use normal IPv6 | Partial (observation only) | Yes — TUN IPv6 requires upstream address/route support and policy; no Windows analogue | None beyond VPN consent | Do not leak IPv6 outside LocalFlow tunnel for tunneled apps. Full IPv6 VPN support is unresolved/product decision; no IPv6 rules. |
| TCP diagnostics | Real `tcp4` connect source-bound to physical IPv4, optional unbound control on permission/source-bind fail; port optional | Real `tcp4` connect on a socket bound via `Network.bindSocket` to selected non-VPN network, or unbound system default; capture local address; unbound control only on bind/permission failure; IP:port destination; 2 s timeout | Yes (different path proof) | Yes — `Network.bindSocket` sockets; no `GetBestRoute2`/WFP attribution; target network explicit | `INTERNET`, `ACCESS_NETWORK_STATE`; future LNP nearby permission for LAN when enforced | Tests LocalFlow's socket only; cannot prove another app's path or rule enforcement; unbound control may use VPN, so interpret carefully; future LNP may gate LAN tests. |
| UDP handling | Routed like any IP traffic; app block rules interface/program-based; no UDP probe; product claim TCP/UDP scope | Routed through LocalFlow tunnel/excluded routes by upstream engine; optional secondary UDP datagram send test (“send accepted, delivery not proven”); no UDP control/policy | Partial (no dedicated enforcement concept; diagnostics weaker) | Yes — optional `DatagramSocket` send observation; no connection/delivery proof | `INTERNET` | UDP send success never proves reachability; don't use for status success. DNS/QUIC not special-cased. |
| ICMP echo & gateway control probe | `IcmpCreateFile`/`IcmpSendEcho2Ex` source-bound; general failure treated as local-filter evidence; gateway control ping | **Not available** to ordinary apps; no equivalent public ICMP helper; `InetAddress.isReachable` not used as authoritative; gateway control unavailable | No | N/A — would need VPN/NATIVE/priv access or a remote echo service (not a gateway probe) | Raw ICMP/root not allowed; avoid workaround | UI shows “Not available on Android; configure TCP test port.” Do not infer ICMP failure = host down. |
| Background monitoring & automatic recovery | `NotifyIpInterfaceChange`/`NotifyRouteChange2` + 500 ms debounce + fallback poll; auto-repairs owned routes while running; filters re-verified every 2 min | Engine event callbacks while process alive + in-process fallback; WorkManager periodic best-effort snapshots in Monitor Mode; VPN FGS keeps service alive and upstream auto-reconnect while active; system always-on optional later | Partial | Yes — `ConnectivityManager` callbacks + WorkManager; no route repair in Monitor Mode; VPN reconnect is upstream/interface rebuild only | WorkManager/background restrictions; VPN FGS type/permission; notification permission | Real-time background checks don't run when process dead unless VPN FGS active or user grants/OS allows; 15 min WorkManager is inexact and Doze-limited. No Windows-style “reapply routes” in Monitor. |
| Start with OS / always-on / tray | HKCU Run with `--minimized`; UAC prompt at sign-in; tray hide/quit; no service | No general “start at boot” Monitor Mode; always-on VPN optional via system Settings (user-controlled, own service), foreground notification with Disconnect; no tray | Partial (always-on only in VPN Mode and user-configured) | Yes — system Always-on VPN + FGS notification; app cannot enable always-on/self-start a monitor FGS at boot | System VPN settings; FGS; no boot permission for MVP | Cannot auto-elevate at boot or silently run continuously in Monitor Mode. If LocalFlow VPN Mode not shipped, no background always-on capability; do not add a fake switch. |
| Notifications | In-app toast on failure count increase; no Windows OS toast | Snackbar for actions/errors; runtime-permission notification for background failure alerts (new failure since last notified snapshot) when enabled; ongoing VPN FGS notification | Yes (improved) | Yes — NotificationManager channels, POST_NOTIFICATIONS, WorkManager alerts | Notification runtime permission API 33+ | User can deny notifications; in-app banners remain. Alerts are best-effort in Monitor background; not real-time guarantees. |
| Config export/import | JSON bundle (`app`, `version`, `exportedAt`, `config`, `rules`, `appRules`); atomic local files; direct file save for export | JSON bundle through Android Storage Access Framework (`CreateDocument`/`OpenDocument`); local DataStore + Room atomic/transactional; validation/sanitization; confirm replace; import summary counts | Yes conceptually | Yes — SAF + Room/DataStore + Android settings fields; codec ignores unknown Windows-only settings safely | None beyond user-chosen SAF URI | Android bundles add Android-specific fields; Windows-only settings (`startWithWindows`, tray, etc.) ignored rather than faked. Upstream secrets never exported. |
| Logging & activity | Rotating 2 MiB file + 1 backup; 300-entry memory ring; 150 activity entries; UI last 120 logs/9 activity | Local rotating log file + memory ring + Activity feed; log level setting; export via SAF; optional bounded diagnostics history; no secrets/payloads | Yes | Yes — Android logging/file APIs; foreground/background-aware | Storage none; notification permission for alerts | Logs can contain IPs/interfaces/packages; review before sharing. No log upload/analytics. |
| Windows firewall ActiveStore enforcement/cleanup | Hidden PowerShell NetSecurity rules in own group; removed on graceful quit; CLI preserves filters; fails closed if profile disabled/error | **Not applicable** — no firewall integration; app policy = VPN allowed/disallowed list only | No | Not needed; do not implement firewall/iptables equivalents | Root/privileged/Device Owner would be required for per-app firewall, out of scope | Android ordinary apps cannot firewall another app. Never ship shell/iptables/root workarounds. |
| LocalSend/multicast/service discovery | Not implemented; `/32` routes don't fix multicast/broadcast; no claim | Not implemented; Android discovery/multicast behavior is separate and LocalFlow VPN may interfere or not; no claim | No (not in Windows either) | N/A | N/A | Explicitly out of scope for Android v1. |
| In-app messaging, branding, policy labels | Dashboard/IP Rules/App Selection/VPN Detection/Network Adapters/Diagnostics/Settings with LocalFlow palette, cards, badges, status tokens | Same brand system, palette, logo, terminology, statuses, top-level names; Android-native navigation/touch; `Enforcement Mode` replaces `Routing Privilege`; `Network` hub on compact; no fake Windows controls | Yes | Yes — Compose/M3 implementation, layout adaptation, platform-specific copy | None | Keep status honesty; Android-specific details must explain differences rather than hiding empty features. |

### 4.2 Third-party VPN control: explicit capability boundary

| Action on a third-party active VPN | Can ordinary LocalFlow do it on Android? | Notes / allowed alternative |
|---|---|---|
| Detect that a VPN transport is active | Yes (best-effort) | Track VPN-transport network callbacks + default-network `TRANSPORT_VPN` fallback; validate per-app exclusion visibility. |
| Learn provider/product name, owning package, VPN profile/server | **No** | Public APIs don't expose it to ordinary apps; `getOwnerUid` is restricted to own networks. |
| Read its configured routes, split-tunnel/allowed-app list, DNS policy, kill-switch/lockdown state | **No** (public link properties of an observed VPN network may show some addresses/DNS/routes, but there is no guarantee or owner config view; always-on/lockdown flags are own-service-only) | Never infer or claim kill-switch state; for own VPN only, `isAlwaysOn()`/`isLockdownEnabled()`. |
| Add routes / `/32` host exclusions to its interface | **No** | Only the VPN app itself controls its `Builder`; LocalFlow cannot inject into a third-party VPN. |
| Force another app to bypass that VPN or use Wi-Fi | **No** | Only that VPN's own disallowed/per-app split-tunnel setting can do this; LocalFlow can only explain/diagnose reachability on underlying networks with its own sockets. |
| Run LocalFlow's `VpnService` alongside it | **No** | One VPN connection per user/profile; establishing LocalFlow's TUN deactivates the existing interface; user consent/replacement required. |
| Stop or replace the third-party VPN | Only by user action through system VPN UI/consent | LocalFlow calls `VpnService.prepare()`; the system shows the consent/replacement dialog. LocalFlow never silently revokes or fights `onRevoke`. |
| Use root/privileged tools to inject routes or change UID policy | **Out of scope / prohibited** | No root, no `su`/`iptables`/`ndc`, no hidden APIs, no system signature. Even rooted hacks would be fragile, anti-user, and unsuitable for a Play product. |
| Enterprise Device Owner/managed VPN | Separate product/enterprise scope; not an ordinary-app feature | A Device Owner could configure managed VPN/always-on policies, but LocalFlow as installed by a normal user cannot assume Device Owner. Do not design personal-app features around it. |

This boundary is a **product requirement**, not merely a technical note. Every relevant screen and help text must reflect it. In particular, do not label Monitor Mode diagnostics as a “bypass,” do not show `CONNECTIVITY_VERIFIED`/`ROUTE_APPLIED` for an IP rule while a third-party VPN is active and LocalFlow is not the VPN, and do not imply LocalFlow VPN Mode works *with* a third-party VPN.

### 4.3 Per-application policy semantics across implementations

| Stored policy / UI label | Windows LocalFlow | Android Monitor Mode | Android LocalFlow VPN — `ALL_EXCEPT_WI_FI_ONLY` (recommended) | Android LocalFlow VPN — `ONLY_THROUGH_VPN` (optional) |
|---|---|---|---|---|
| `THROUGH_VPN` — `THROUGH VPN` | Exact `.exe` blocked on non-VPN interfaces; follows VPN default when active; fail-closed when VPN inactive; `BLOCKED` if VPN active not default | Saved; `CONFIGURED`; no enforcement | Tunneled by LocalFlow (all apps except disallowed); `ROUTE_APPLIED` when service/upstream active; `BLOCKED` if upstream down while service active | Only enabled installed THROUGH_VPN apps go in allowed list; `ROUTE_APPLIED`; if zero allowed packages, VPN does not establish; fail-open if service stopped |
| `WI-FI_ONLY` — `WI-FI ONLY (BYPASS VPN)` | Exact `.exe` blocked on VPN interfaces; genuine bypass under full-tunnel VPN **unsupported** → `BLOCKED_OR_FAILED`; `ROUTE_APPLIED` only when VPN active but not default; `CONFIGURED` when no VPN interface needs filtering | Saved; `CONFIGURED`; no enforcement | **Genuinely bypasses LocalFlow VPN**: package in disallowed list (with own package); Android routes it over underlying network; `ROUTE_APPLIED` while active, unless system lockdown on → `BLOCKED_OR_FAILED` | Bypasses LocalFlow VPN simply by not being in allowed list (`CONFIGURED`); same real-world effect relative to LocalFlow VPN |
| `DEFAULT` — `DEFAULT` | No LocalFlow filter; normal Windows/VPN routing; `CONFIGURED` | Saved; `CONFIGURED`; no enforcement | No exception: follows Android default, which is LocalFlow VPN while active → tunneled (`CONFIGURED`; behaves like THROUGH_VPN at data plane) | Not in allowed list → uses underlying network (`CONFIGURED`; behaves like WI-FI_ONLY at data plane) |
| Disabled rule | `DISABLED`; filter removed; follows DEFAULT behavior | `DISABLED`; no effect | `DISABLED`; not added to disallowed list → follows DEFAULT/tunneled unless policy changed | `DISABLED`; not added to allowed list → uses underlying network |
| Missing target | `BLOCKED_OR_FAILED`; executable missing; warning + Approve/Remove | Package missing: `BLOCKED_OR_FAILED` + reinstall/remove warning; no enforcement | Missing package skipped from list; rule `BLOCKED_OR_FAILED`; other apps still enforced; re-establish when package returns | Missing THROUGH_VPN package skipped; if allowed set becomes empty, service cannot establish and reports setup failure |
| Target updated | `CHANGED` warning + Approve; filter still applied at same path until removed | Version/update mismatch warning + Approve current version; policy still config-only | Version/update warning + Approve; package stays in VPN list under same package name (no revoke); plan revision unchanged unless package list changes | Same |
| LocalFlow VPN inactive / no consent / no upstream config | N/A (Windows always admin; VPN state independent) | N/A (no VPN) | Policies saved; `CONFIGURED` not enforced. If third-party VPN active, cannot affect it. | Same |
| System lockdown (own VPN) | N/A (Windows kill switch outside LocalFlow causes BLOCKED evidence) | N/A | Disallowed WI-FI_ONLY apps and excluded routes are blocked from non-VPN traffic; report `BLOCKED_OR_FAILED` for bypass-dependent WI-FI_ONLY; explain lockdown. | Same for allowed apps/THROUGH_VPN; non-allowed apps also may lose non-VPN connectivity per Android lockdown docs; report honestly. |
| Helper processes / other profiles | Different-name helper/services not covered automatically; same-path children covered in principle | Package rule config only | All processes of package normally covered by VPN scope; work-profile copy separate; system packages warning | Same |

This table should be turned into UI help text and tests. Note the deliberate asymmetry: **Android VPN Mode makes genuine `WI-FI ONLY` bypass work** (relative to LocalFlow VPN) because Android has native per-app VPN split tunneling, whereas Windows Firewall could only block. Conversely, **Android cannot reproduce Windows's forced `THROUGH VPN` firewall blocking** of apps outside LocalFlow's VPN or of any app when the VPN is inactive; LocalFlow VPN Mode is a routing scope, not a firewall.

### 4.4 Root, privileged access, special permissions: summary

| Capability | Ordinary Android app (LocalFlow blueprint) | Requires special access / Play approval | Root / privileged system app (out of scope) |
|---|---|---|---|
| Observe networks/VPN transport/LinkProperties | Yes (`ACCESS_NETWORK_STATE`, normal) | — | — |
| TCP diagnostics bound to a selected non-VPN network | Yes (`INTERNET` normal); future local-network protection may require Nearby devices permission | — | — |
| Create LocalFlow VPN / per-app split tunneling / TUN exclusions | Yes with explicit user `VpnService.prepare()` consent and FGS; API 33+ for `excludeRoute` | FGS type/Play declaration; notification permission API 33+ for alerts | Not needed |
| Read/control third-party VPN routing or kill switch | No | No public enterprise exception for ordinary apps | Yes (system/privileged/root, not supported) |
| Read all installed apps | Launcher apps via `<queries>`; full list only with `QUERY_ALL_PACKAGES` | `QUERY_ALL_PACKAGES` Play-restricted declaration | — |
| Per-app firewall/block another app's egress outside LocalFlow VPN | No | Device Owner/system integrations are separate product scope; ordinary app cannot | Yes (iptables/eBPF/UID firewall; prohibited) |
| SSID/BSSID/MAC | No in MVP (avoid location); SSID possible with location/nearby permission/location enabled on many versions | Location/nearby runtime permissions + Play data-safety disclosure | — |
| Continuous Monitor Mode background service | No Windows-style indefinite service; WorkManager periodic is best-effort; FGS limited by type/policy | `specialUse`/dataSync FGS justification; dataSync time-limited 6h/24h | System app/privileged |
| Raw ICMP/gateway control | No | No public normal permission; VPN/privileged path only | Raw socket capability |
| Always-on VPN / lockdown | User configures Android Settings for LocalFlow VPN; app cannot enable it | — | Device Owner can set managed VPN policies (not ordinary app) |

### 4.5 Product terminology and UI copy parity dictionary

| Windows term | Keep on Android? | Android meaning / adjustment |
|---|---|---|
| LocalFlow, “Direct LAN routing”, “VPN-Independent Local Network Manager” | **Yes, exact** | Same taglines where honest; Android onboarding explains platform modes. |
| Dashboard, IP Rules, App Selection, VPN Detection, Network Adapters, Diagnostics, Settings | **Yes, exact screen names** | Compact bottom nav groups Network Adapters + VPN Detection under **Network** tab hub; expanded drawer keeps all seven names. |
| `THROUGH VPN`, `WI-FI ONLY (BYPASS VPN)`, `DEFAULT` | **Yes, exact labels** | Meaning is relative to LocalFlow VPN when active; Monitor Mode shows saved/not enforced; always-visible Android limitation copy. Short badge `WI-FI ONLY (BYPASS)` allowed on narrow cards as Windows does. |
| `BYPASS VPN`, `THROUGH VPN · PLANNED` (IP rule badges) | **Yes, exact** | Android detail explains `excludeRoute`/own-tunnel scope and third-party limitation; `THROUGH_VPN` IP rule still reserved/planned. |
| `DISABLED`, `CONFIGURED`, `ROUTE_APPLIED`, `ROUTE_VERIFIED` (model), `CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `PLANNED` | **Yes, exact tokens and badge colors** | Same status vocabulary/colors; Android only publishes `ROUTE_VERIFIED` if a real verification exists (not in v1); `CONNECTIVITY_VERIFIED` not assigned to rule cards without proof. Details may include `ApplyFailed`, etc., as plain text, not new badge colors. |
| “Elevated Administrator Mode” / “ROUTING PRIVILEGE” stat | **No, not as a fake state** | Replace with **Enforcement Mode** (`Monitor Mode` / `LocalFlow VPN Mode`) and permission/consent status. Explain once in About/Settings that Android has no root/elevation used. |
| “Physical network” | **Yes**, with Android support copy | Underlying non-VPN network (Wi-Fi/cellular/Ethernet/USB); observed via ConnectivityManager, not a Windows NIC table. |
| “VPN connections” | **Yes**, label kept | Value 0 or 1 active VPN network; owner category LocalFlow/unknown third-party. |
| “Active exclusions” | **Yes** | In Monitor Mode shows 0 enforced / N saved (or clearly labeled “Enforced 0 / N targets”); never imply enforcement. |
| “Route ownership”, “Next hop”, “Interface index”, “LUID”, “Metrics” | **Not on Android rule cards as fake values** | Replace with **Network**, **Enforcement**, **Tunnel exclusion** (or “Not controlled”), **Last verified**; show “Not reported/Not controlled” if data absent. Diagnostics technical rows may show interface name/addresses when Android reports them. |
| “Recognized provider signatures”, “VPN client processes” | **Remove from Android VPN Detection** | Replace with “Detection capabilities on Android” (observed vs not available). No fake chips/process rows. |
| “Start with Windows”, “Start minimized to system tray”, “Run monitoring in the background” | **Do not port as fake toggles** | Replace with **Always-on VPN (system Settings)** info/action, **Background fallback check (WorkManager, best effort)**, **Foreground VPN notification**, **Warnings/notifications**. |
| “Export configuration…”, “Import configuration…”, “Open data folder”, “Open log folder” | **Keep export/import labels**; no open-folder on Android | Use Storage Access Framework for export/import/share logs; show app-private storage explanation instead of a folder path that file managers cannot open. |
| Windows toast | Snackbar/banner | Use Material Snackbar for action results/errors, persistent banners/cards for state; no top-overlay Windows toast copy. |
| Provider-specific product names in docs/examples | Not in Android UI | Provider registry remains a Windows implementation detail; Android does not list third-party providers or claim compatibility. |

---

---

## 5. Android architecture and implementation plan

### 5.1 Module dependency rules and package structure

The tree in §1.4 is the proposed repository layout. Enforce these dependency directions so domain/network policy code stays testable and UI code cannot bypass the engine:

```text
                         ┌───────────────────────────────┐
                         │ :app (Application, MainActivity, NavHost, DI) │
                         └───────┬───────────────┬───────┘
                                 │               │
          ┌──────────────────────▼───┐      ┌────▼─────────────────────────┐
          │ :feature:dashboard,      │      │ :core:designsystem           │
          │ :feature:rules,          │      │ (theme + components; pure UI)│
          │ :feature:apps,           │      └──────────────────────────────┘
          │ :feature:network,        │
          │ :feature:diagnostics,    │
          │ :feature:settings        │
          └───────┬──────────────────┘
                  │ (ViewModel -> LocalFlowEngine interface)
          ┌───────▼───────────────────────────────────────────────────────┐
          │ :core:domain (or engine module): LocalFlowEngine, DefaultLocalFlowEngine, │
          │ StatusClassifier, AppPolicyEvaluator, IpRuleEvaluator, use cases, UiMessage │
          └───┬───────────────────┬───────────────────────┬───────────────┘
              │                   │                       │
     ┌────────▼──────┐   ┌────────▼────────────┐  ┌───────▼────────────────┐
     │ :core:data    │   │ :network:android    │  │ :network:vpn           │
     │ Room/DataStore│   │ ConnectivityManager │  │ LocalFlowVpnService,   │
     │ BundleCodec   │   │ callbacks, probes   │  │ VpnController/Runtime, │
     │ repositories  │   │ network models      │  │ Builder factory, tunnel│
     └───────┬───────┘   └────────┬────────────┘  └───────┬────────────────┘
             │                    │                       │
             └────────────────────┴───────────┬───────────┘
                                              ▼
                         :core:model (pure Kotlin): IpRule, AppRule, Policy, Status, VpnInterfacePlan, VpnPolicyCompiler, NetworkObservation, DiagnosticReport ...
                                              │
                         :core:common (pure Kotlin): IpV4 parser, Result/errors, ids, time
```

Rules:

- `:core:model` and `:core:common` have **no Android framework imports** (except test-only). They can be tested on the JVM with `testImplementation` JUnit/kotlinx-coroutines-test. `VpnPolicyCompiler` lives here if it operates on pure `IpPrefixValue`/`Cidr` types; `:network:vpn` maps those to `android.net.IpPrefix` and calls `VpnService.Builder`.
- `:feature:*` modules depend on `:core:designsystem`, `:core:model`, `:core:common`, and on the engine interface (through a `:core:domain` module or exported API from `:core:data`). They do **not** depend directly on `:network:vpn` or `:network:android`; they only inject `LocalFlowEngine`/use-case interfaces. Screens that need a platform-launcher effect (VPN consent, SAF export/import, notification permission) receive an Activity-result event callback/route-level dependency, not a direct service reference.
- `:network:vpn` depends on `:core:model`, `:core:common`, `:core:data` (settings/rules for plan compilation), and `:network:android` (network snapshots/runtime). It exposes `VpnController` + `VpnRuntime` interfaces for `:core:domain`/`:app`. `LocalFlowVpnService` is declared in the `:app` manifest via manifest merging or directly in `:app`; service class can live in `:network:vpn` if manifest merging is configured cleanly. Keep one source of truth for the service class referenced by Hilt.
- `:core:data` exposes repositories as interfaces to `:core:domain`; implementations are bound in Hilt. It may depend on `:core:model`/`:core:common`, not on UI or network platform modules.
- `:network:android` exposes `NetworkDataSource`/`ProbeRunner`/`AppCatalogDataSource`-style interfaces (or `:core:data` does) so engine tests can inject fakes without Robolectric. Platform implementations use `ConnectivityManager`, `PackageManager`, sockets.
- `:core:testing` contains `FakeLocalFlowEngine`, `FakeNetworkDataSource`, `FakeProbeRunner`, `FakeTunnelEngine`, `TestClock`, fixture builders, and `MainDispatcherRule`; it is `testImplementation` only, never packaged in release.
- `:app` is the only module with `AndroidManifest.xml` application components unless a feature contributes manifest entries via standard AGP merging; keep permissions, services, receivers, providers in `:app/src/main/AndroidManifest.xml` for review clarity. Application class `LocalFlowApplication` is `@HiltAndroidApp`. `MainActivity` is the sole launcher. No dynamic feature modules in v1.

Package naming inside modules: `com.localflow.android.<module>.<layer>` where layer is `model`, `domain`, `data`, `ui`, `platform`, `vpn` as applicable. Avoid prefixing every class with `LocalFlow` where context is obvious; use it for public entry points/contracts (`LocalFlowEngine`, `LocalFlowTheme`, `LocalFlowVpnService`, `LocalFlowApp`). Do not abbreviate product terms (`IpRule`, `AppRule` are fine; `Pn` for policy is not).

### 5.2 Kotlin classes and responsibilities

| Module / package | Class / interface (proposed) | Responsibility |
|---|---|---|
| `:app` | `LocalFlowApplication` | `@HiltAndroidApp`; creates notification channels; initializes DI graph; starts nothing intrusive in `onCreate` (callbacks can be initialized lazily/engine-scoped). |
| `:app` | `MainActivity` | Sole launcher; `enableEdgeToEdge`; sets Compose content `LocalFlowTheme { LocalFlowApp() }`; hosts Activity-result launchers used by routes (VPN consent, SAF export/import, notifications) or provides a thin `ActivityResultRegistry` bridge. |
| `:app` | `LocalFlowApp` / `LocalFlowNavHost` | Adaptive scaffold, navigation, top-level destinations, deep links, snackbar host, route wiring to ViewModels; no business logic. |
| `:app/di` | `AppModule`, `NetworkModule`, `VpnModule`, `DatabaseModule`, `DispatcherModule` | Hilt bindings: engine interface → implementation, repositories, dispatchers (`@IoDispatcher`, `@DefaultDispatcher`, `@MainDispatcher` qualifiers), app-scope coroutine scope, `VpnController`/`TunnelEngine` selection; `BuildConfig` feature flags. |
| `:core:model` | `OperatingMode`, `TunnelScope`, `IpPolicy`, `AppPolicy`, `RuleStatus`, `FailureLayer`, `FailureKind` | Serial names and product tokens; enums/sealed interfaces with stable wire values and no Android dependencies. |
| `:core:model` | `IpRule`, `AppRule`, `PackageBaseline`, `Settings` | Immutable persisted domain models; copy/validation helpers; timestamps as `Instant`/epoch in domain and mapped to wire strings. |
| `:core:model` | `NetworkObservation`, `NonVpnNetwork`, `VpnNetworkObservation`, `NetworkIdentity`, `RouteSnapshot`, `VpnObservation`, `VpnOwnerCategory` | Immutable network snapshot from data source; UI-ready labels only where data was actually reported; no `Network` handles inside serializable models (runtime key stored separately in map). |
| `:core:model` | `VpnSessionState`, `UpstreamState`, `VpnRuntimeSnapshot`, `VpnInterfacePlan`, `VpnAppScope`, `VpnPlanRevision` | Own-VPN runtime/plan models shared between service, engine, and UI. |
| `:core:model` | `VpnPolicyCompiler` | Pure compiler: `compile(settings, rules, appRules, installedPackages, ownPackage, apiLevel, upstreamCapabilities) → VpnCompileResult` (plan or structured issues). Computes app scope, exclusions, API capability flags, no-tunneled-apps errors; dedupes/sorts packages; never mixes allowed/disallowed. |
| `:core:model` | `StatusClassifier` / `EngineView`, `RuleView`, `AppRuleView`, `AppSummary`, `IpSummary`, `ActivityItem`, `BannerModel` | Pure-ish (needs clock) evaluation of statuses/details/summary for Monitor/VPN modes; no Android calls; takes `NetworkObservation`, `VpnRuntimeSnapshot`, config, installed-package catalog, latest diagnostic evidence. Mirrors Windows `classifyReport`/`reconcileAppFiltersLocked` honesty, adapted status mapping from §3.12. |
| `:core:model` | `DiagnosticRequest`, `DiagnosticReport`, `ProbeResult`, `FailureDiagnosis` | Serializable diagnostic contracts; `ProbeRunner` interface signature; report fields from §3.12.1. |
| `:core:common` | `IpV4`, `RuleIds`, `LocalFlowError`, `EngineResult`, `TimeFormatter`, `TextSanitizer` | Pure validation/normalization identical to Windows `NormalizeIP` rules; 8-byte random hex IDs; typed errors; user-facing formatting (locale-aware times, monospace helper). |
| `:core:data` | `AppDatabase`, `IpRuleDao`, `AppRuleDao`, `DiagnosticHistoryDao` (optional), entities + mappers | Room schema version 1, migrations, unique indexes (`IpRuleEntity.ip`, `AppRuleEntity.packageName`), Flow queries, transactions. Entities store epoch millis and primitive strings; map to/from domain. |
| `:core:data` | `SettingsRepository` | DataStore wrapper exposing `Flow<Settings>` and suspend `update(transform)`; normalizes values (logLevel whitelist, poll clamp, scope enum valid, meter values 1–3600/0, etc.); schema key names explicit. |
| `:core:data` | `IpRuleRepository`, `AppRuleRepository` | CRUD, duplicate/format validation, baseline approval, package removal handling, sanitize/import bulk replace in transactions, stable ordering; never stores runtime status. |
| `:core:data` | `BundleCodec`, `ConfigTransferManager` | JSON encode/decode of LocalFlow bundle, `ignoreUnknownKeys` on import, strict validation/limits, skip-report for unsupported entries, export to URI via SAF stream (off main), import from URI with size cap and validation before apply. No Android UI types in codec. |
| `:core:data` | `LogRepository`, `ActivityRepository`, `NotificationAlertDecider` (pure) | Rotating file logger + in-memory ring; persisted activity optional; pure logic deciding “new failure since last notified” based on previous counts/status map and `notifyOnFailure`; avoids duplicate alerts across process restarts (last-notified snapshot stored in DataStore). |
| `:network:android` | `AndroidNetworkDataSource` / `NetworkRegistrar` | Owns ConnectivityManager callbacks described in §3.2–3.3; maps to domain snapshots; exposes `StateFlow<NetworkObservation>`; serializes callback events on injected dispatcher; unregisters callbacks in `close` (app-scoped; tests can close). Handles API guards for USB/satellite etc. No UI logic. |
| `:network:android` | `NetworkSnapshotMapper`, `WifiInfoMapper` | Pure-ish mappers from `NetworkCapabilities`/`LinkProperties`/`WifiInfo` to domain models; defensive null/API handling; avoids deprecated APIs. |
| `:network:android` | `AndroidProbeRunner` / `TcpProbe`, `UdpSendProbe`, `SocketExceptionClassifier` | Implements `ProbeRunner`; resolves a live `Network` by runtime key via data source; runs TCP bound/unbound, optional UDP send, timeouts, closes sockets, captures local address; classifies Java exceptions into failure tokens/messages; never uses `InetAddress.isReachable`. |
| `:network:android` | `PackageCatalogDataSource` | PackageManager queries (`<queries>` launcher or QUERY_ALL_PACKAGES strategy), app metadata/baselines, icons on IO, `PackageChangeObserver` (registered receiver for package added/removed/replaced/changed) emitting refresh events; no rule storage. |
| `:network:vpn` | `LocalFlowVpnService` | `@AndroidEntryPoint` service extending `VpnService`; handles intents (`ACTION_CONNECT`, `ACTION_DISCONNECT`, `ACTION_APPLY_POLICY`, `ACTION_RECONNECT`); starts foreground notification; orchestrates compile plan → Builder → `establish()` → `TunnelEngine.connect`; handles `onRevoke`, `onDestroy`, underlying network updates, policy re-establishment, upstream reconnect/backoff, runtime state publishing. |
| `:network:vpn` | `VpnController` | Public control API for engine/UI: `prepareIntent(context)` (calls `VpnService.prepare`), `startConnect(context)`, `disconnect(context)`, `applyPolicy(context)`; builds explicit service intents; checks feature/config preconditions; never starts without consent path. |
| `:network:vpn` | `VpnRuntime` | Process-singleton `StateFlow<VpnRuntimeSnapshot>` holder; service writes, engine/controller/UI read; also holds error/event channel for apply failures. Not persisted; resets when service destroyed. |
| `:network:vpn` | `VpnInterfaceFactory` | Maps pure `VpnInterfacePlan` to `VpnService.Builder` calls, applying API 33 guard for `excludeRoute`, app list branches (assert not both), DNS/MTU/underlying/meter/blocking/session/configure intent; does not call `allowBypass`; returns builder or result. |
| `:network:vpn` | `TunnelEngine`, `TunnelProfile`, `NoTunnelEngine` (feature-off default), `TunnelEngineState` | Abstraction over selected upstream library; `NoTunnelEngine.isConfigured() == false` disables VPN Mode cleanly; production engine selected only after product/security decision. Handles packet flow, `protect`, reconnect, underlying updates. |
| `:network:vpn` | `VpnNotificationFactory` | Notification channel/ID, ongoing notification with Disconnect action, immutable PendingIntents, small icon; no secrets; state-specific text. |
| `:core:domain` | `LocalFlowEngine` (interface), `DefaultLocalFlowEngine` | Application-scoped orchestrator injected into ViewModels and service; owns `StateFlow<EngineView>`, `SharedFlow<UiMessage>`, command mutex; collects network observation, VPN runtime, repositories, package catalog, alert decider; runs reconciliation/status classification; handles commands; mirrors Windows engine responsibilities with Android semantics. |
| `:core:domain` | `ReconcileCoordinator` / `EngineEvent` | Debounced/conflated event intake (network change, VPN runtime change, rule/app/settings changed, package change, manual refresh, periodic in-process tick); serializes reconcile passes; no UI lifecycle dependence. |
| `:core:domain` | `IpRuleUseCases`, `AppPolicyUseCases`, `DiagnosticsUseCase`, `SettingsUseCases`, `VpnSessionUseCase`, `ConfigTransferUseCases` (can be methods on engine if module count stays low) | Testable orchestration for validation → repository → reconcile → UI message; VPN connect orchestrates consent result + service start + runtime; disconnect invokes controller. |
| `:core:designsystem` | `LocalFlowTheme`, `LfPalette`, `LfExtendedColors`, `LfTypography`, `LfShapes`, components from §2.7 | Sole owner of colors/typography/shapes and reusable UI primitives. |
| `:feature:*` | `DashboardRoute`/`Screen`/`ViewModel`/`UiState`, `IpRules…`, `AppSelection…`, `NetworkHub…` (tabs/adapters/VPN), `Diagnostics…`, `Settings…` | Screen state, event handling, stateless-ish UI composables, content descriptions/test tags; no platform calls beyond route-level Activity-result launchers. Keep screen files split into `Route` (stateful), `Screen` (stateless previewable), components, and `ViewModel`/`UiState` mapper. |
| `:core:testing` | Fakes, fixtures, test rules | Fast deterministic tests; fake `TunnelEngine` simulates Connected/Reconnecting/Fail; fake `NetworkDataSource` emits observations; `FakeProbeRunner` returns scripted results. |

### 5.3 Networking service architecture

#### 5.3.1 Monitor Mode data flow

```text
ConnectivityManager (process/app scope)
  ├─ defaultNetworkCallback ───────────────┐
  ├─ Wi-Fi transport callback ─────────────┤
  ├─ Cellular transport callback ──────────┤   onAvailable / onCapabilitiesChanged /
  ├─ Ethernet (and USB API 31+) callback ──┤   onLinkPropertiesChanged / onLost
  └─ VPN transport callback ───────────────┘
                    │ (marshal to engine/default dispatcher)
                    ▼
        AndroidNetworkDataSource ── StateFlow<NetworkObservation>
                    │                         ▲
                    │                         └── runtime Network map (key -> Network handle, not persisted)
                    ▼
   PackageCatalogDataSource ── StateFlow<CatalogSnapshot> ──┐
   SettingsRepository (DataStore) ── Flow<Settings> ─────────┤
   IpRuleRepository / AppRuleRepository (Room) ─ Flow<List> ─┼──▶ DefaultLocalFlowEngine
   VpnRuntime (inactive in Monitor) ─ StateFlow<VpnRuntime> ─┘        │
   ProbeRunner (only from DiagnosticsUseCase/rule Test) ─────┘        │ reconcile + classify
                                                                       ▼
                                              StateFlow<EngineView> ── ViewModels ── Compose
                                                                       │
WorkManager periodic worker ── builds engine snapshot (timeout) ───────┘ (background alerts/updates)
```

In Monitor Mode `VpnRuntime` is inactive; all app/IP statuses are config-only. The engine still reacts to network and config changes to update cards/banners and alert on package review/missing states.

#### 5.3.2 LocalFlow VPN Mode data flow

```text
UI/ViewModel (Settings or Dashboard banner)
  │ connect requested → VpnSessionUseCase (validates preconditions against current EngineView)
  ▼
VpnController.prepareForConnect() [reads engine preconditions: feature enabled, profile configured, scope valid, not already transitioning]
  │ VpnService.prepare(context)  ──▶ [if Intent != null] Activity consent dialog
  │                                            │ RESULT_OK / null already prepared
  │◀───────────────────────────────────────────┘
  ▼
VpnController.startConnect(context) ── intent ACTION_CONNECT ──▶ LocalFlowVpnService.onStartCommand
                                                                      │
                                                              1. startForeground(notification, VPN FGS type)
                                                              2. VpnRuntime.state = Starting/Establishing
                                                              3. load settings/rules/appRules + installed packages + upstream profile
                                                              4. VpnPolicyCompiler.compile(...) → VpnInterfacePlan (or issues)
                                                              5. VpnInterfaceFactory.apply(VpnService.Builder, plan) → establish() → tun fd
                                                              6. TunnelEngine.connect(profile, tun, underlyingNetworks, protect)
                                                              7. VpnRuntime.state = Active(upstream Connected / BlockedNoUpstream)
                                                              8. pump TUN ↔ TunnelEngine (TunnelEngine or service-owned pump)
                                                                      │
ConnectivityManager callbacks ──▶ AndroidNetworkDataSource ──▶ DefaultLocalFlowEngine
        │                                                               │
        └─▶ LocalFlowVpnService/coordinator: setUnderlyingNetworks(current non-VPN networks);
            TunnelEngine.updateUnderlyingNetworks / reconnect; if exclusions/app scope changed:
            compile new plan, establish new interface first, switch data plane, close old; on failure keep old + publish error
                                                                      │
VpnRuntime (StateFlow) ──▶ DefaultLocalFlowEngine.reconcile ──▶ StateFlow<EngineView> ──▶ UI
Notification PendingIntent actions ──▶ ACTION_DISCONNECT / ACTION_RECONNECT on service
System revoke/VPN replacement ──▶ onRevoke() ──▶ close TUN/upstream, stopForeground, stopSelf, runtime Disconnected(reason)
```

Threading/dispatch contract:

- Injected dispatchers: `@IoDispatcher` for sockets, repository IO, PackageManager queries; `@DefaultDispatcher` for pure CPU/status mapping; `@MainDispatcher` only for Compose/Activity-result launching. Engine commands are `suspend` and use `Mutex.withLock` only around short critical sections or serialized on a dedicated single-thread dispatcher; **never hold a mutex while waiting for an Activity consent dialog, network callback, or long socket connect**.
- Network callbacks should not block ConnectivityThread: copy data into immutable values and `trySend` to a channel/flow; engine collects/debounces (`debounce(250–500ms)` or `conflate` plus explicit reconcile) and runs reconciliation.
- `LocalFlowVpnService` has its own `SupervisorJob` scope; long-running upstream/TUN work runs on IO; `onStartCommand` starts foreground immediately, then launches asynchronous establish/connect work and returns (do not block main thread on `TunnelEngine.connect`). `onDestroy`/`onRevoke` cancel scope, close resources, clear runtime.
- Service↔engine interaction is one-directional per concern: service reads current compiled config via repositories/pure compiler; engine reads `VpnRuntime.state` and sends commands through `VpnController` intents. If service needs a fresh plan after config changes, it can observe a `SharedFlow<PolicyChangeSignal>` from engine or simply recompile from repositories when it receives `ACTION_APPLY_POLICY`; avoid cyclic `suspend` calls between engine and service.
- No Android object (`Network`, `NetworkCapabilities`, `Socket`, `ParcelFileDescriptor`, `PackageInfo`, `Icon`) in `EngineView`/domain models; map to domain snapshots/UiModels in data/platform layers. Icons referenced by package name/icon key and loaded by `LfAppIcon` through a cache/repository.

### 5.4 Data models and configuration format

#### 5.4.1 Kotlin model sketch

```kotlin
// :core:model — wire values preserve LocalFlow product terminology.
@Serializable
enum class OperatingMode { @SerialName("MONITOR") MONITOR, @SerialName("LOCALFLOW_VPN") LOCALFLOW_VPN }

@Serializable
enum class TunnelScope {
    @SerialName("ALL_EXCEPT_WI_FI_ONLY") ALL_EXCEPT_WI_FI_ONLY,
    @SerialName("ONLY_THROUGH_VPN") ONLY_THROUGH_VPN,
}

@Serializable
enum class IpPolicy { @SerialName("BYPASS_VPN") BYPASS_VPN, @SerialName("THROUGH_VPN") THROUGH_VPN }

@Serializable
enum class AppPolicy { @SerialName("THROUGH_VPN") THROUGH_VPN, @SerialName("WI-FI_ONLY") WI_FI_ONLY, @SerialName("DEFAULT") DEFAULT }

enum class RuleStatus(val wire: String) {
    DISABLED("DISABLED"), CONFIGURED("CONFIGURED"), ROUTE_APPLIED("ROUTE_APPLIED"),
    ROUTE_VERIFIED("ROUTE_VERIFIED"), CONNECTIVITY_VERIFIED("CONNECTIVITY_VERIFIED"),
    BLOCKED_OR_FAILED("BLOCKED_OR_FAILED"), PLANNED("PLANNED");
    companion object { fun fromWire(value: String): RuleStatus? = entries.firstOrNull { it.wire == value } }
}

enum class FailureLayer(val wire: String) {
    NONE(""), ROUTE("route"), LOCAL_FILTER("local_filter"), LOCALFLOW_TUNNEL("localflow_tunnel"),
    PROBE_BIND("probe_bind"), NETWORK("network"), DESTINATION("destination")
}

@Serializable
data class IpRule(
    val id: String, val name: String, val ip: String, val port: Int? = null,
    val policy: IpPolicy = IpPolicy.BYPASS_VPN, val description: String = "",
    val enabled: Boolean = true,
    val createdAt: String, val updatedAt: String, // ISO-8601 UTC strings on wire/export; Room stores epoch millis
)

@Serializable
data class PackageBaseline(
    val versionCode: Long, val versionName: String? = null,
    val lastUpdateTime: Long? = null, // UTC epoch millis; optional in bundles
)

@Serializable
data class AppRule(
    val id: String, val name: String, val packageName: String,
    val policy: AppPolicy = AppPolicy.DEFAULT, val description: String = "",
    val enabled: Boolean = true, val baseline: PackageBaseline? = null,
    val createdAt: String, val updatedAt: String,
)

@Serializable
data class Settings(
    // Shared semantic settings (mapped to/from Windows bundle keys where reasonable)
    val logLevel: String = "info", val notifyOnFailure: Boolean = true, val autoRecovery: Boolean = true,
    // Android runtime/UI settings
    val foregroundPollSeconds: Int = 30, // clamp 5..3600; in-process fallback only
    val backgroundCheckMinutes: Int = 30, // 0 = off; allowed values 0, 15, 30, 60, 360; WorkManager is best-effort
    val operatingMode: OperatingMode = OperatingMode.MONITOR,
    val tunnelScope: TunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
)

// Wire/export settings object: emits Windows-known keys for cross-tool compatibility plus Android keys.
// Windows' JSON decoder ignores the unknown Android keys; Android import maps Windows keys -> domain Settings.
@Serializable
data class BundleSettingsDto(
    val startWithWindows: Boolean = false, val startMinimized: Boolean = false,
    val monitorInBackground: Boolean = false, // Android has no tray; false means "no Windows-style background tray mode"
    val autoRecovery: Boolean = true, val logLevel: String = "info",
    val pollSeconds: Int = 30, // maps to/from domain Settings.foregroundPollSeconds (in-process fallback)
    val notifyOnFailure: Boolean = true,
    val operatingMode: OperatingMode = OperatingMode.MONITOR,
    val tunnelScope: TunnelScope = TunnelScope.ALL_EXCEPT_WI_FI_ONLY,
    val backgroundCheckMinutes: Int = 30,
) {
    fun toDomain() = Settings(
        logLevel = logLevel, notifyOnFailure = notifyOnFailure, autoRecovery = autoRecovery,
        foregroundPollSeconds = pollSeconds, backgroundCheckMinutes = backgroundCheckMinutes,
        operatingMode = operatingMode, tunnelScope = tunnelScope,
    )
    companion object {
        fun fromDomain(s: Settings) = BundleSettingsDto(
            autoRecovery = s.autoRecovery, logLevel = s.logLevel, pollSeconds = s.foregroundPollSeconds,
            notifyOnFailure = s.notifyOnFailure, operatingMode = s.operatingMode,
            tunnelScope = s.tunnelScope, backgroundCheckMinutes = s.backgroundCheckMinutes,
        )
    }
}

@Serializable
data class BundleDto(
    val app: String = "LocalFlow", val version: Int = 1, val exportedAt: String,
    val config: ConfigDto, val rules: List<IpRule> = emptyList(), val appRules: List<AppRule> = emptyList(),
)
@Serializable data class ConfigDto(val version: Int = 1, val settings: BundleSettingsDto)
```

#### 5.4.2 IDs, validation, and persistence mapping

- `RuleIds.newId()`: 8 random bytes from `SecureRandom` → lowercase hex (16 chars), retry on collision.
- `IpV4.normalize(input)`: mirror Windows `NormalizeIP`: trim; reject empty, `/`/CIDR, parse failure, IPv6, `0.0.0.0`, loopback, multicast, `255.255.255.255`; return canonical `a.b.c.d`. Use an explicit parser/validation (e.g., `InetAddress` only after strict IPv4 literal regex or count/range check; avoid DNS resolution or octal/hex surprises) and test edge cases. `port`: blank/0/absent = null, otherwise 1..65535. `name`: trim, fallback to IP; length limits recommended (e.g., 120 runes) consistent with description ≤500.
- Package name validation: nonempty, ≤255 chars, matches Android package syntax (segments of letters/digits/underscore, dot-separated; at least one dot; no leading digit per segment) and must exist in installed catalog at add time. Package identity is the **exact** `packageName` string as returned by PackageManager (no lowercase normalization); duplicate rules are detected by exact package string, and display lookup uses exact equality.
- Timestamps: Room stores `createdAtEpochMs`/`updatedAtEpochMs`; domain/wire uses ISO-8601 UTC strings (e.g., `2026-12-18T10:00:00Z`) matching Windows formatting; parse/format with a single time utility. On load/import, missing or malformed timestamps are sanitized to the import/load time and counted as repaired in the import summary; valid timestamps are preserved.
- Bundle settings DTO: Windows `config.settings` uses `startWithWindows`, `startMinimized`, `monitorInBackground`, `autoRecovery`, `logLevel`, `pollSeconds`, `notifyOnFailure`. Android persists `Settings` in DataStore and maps it through `BundleSettingsDto` for export/import: the bundle emits those Windows-known keys with safe mapped values plus Android-specific keys (`operatingMode`, `tunnelScope`, `backgroundCheckMinutes`). `foregroundPollSeconds` maps to/from the bundle's `pollSeconds`. Example:

```json
{
  "app": "LocalFlow",
  "version": 1,
  "exportedAt": "2026-12-18T12:00:00Z",
  "config": {
    "version": 1,
    "settings": {
      "startWithWindows": false,
      "startMinimized": false,
      "monitorInBackground": false,
      "autoRecovery": true,
      "logLevel": "info",
      "pollSeconds": 30,
      "notifyOnFailure": true,
      "operatingMode": "MONITOR",
      "tunnelScope": "ALL_EXCEPT_WI_FI_ONLY",
      "backgroundCheckMinutes": 30
    }
  },
  "rules": [
    {
      "id": "6f1c2a9e4b7d4c1e", "name": "MediaServer", "ip": "192.168.0.104", "port": 8096,
      "policy": "BYPASS_VPN", "description": "Living-room media server", "enabled": true,
      "createdAt": "2026-12-18T10:00:00Z", "updatedAt": "2026-12-18T10:00:00Z"
    }
  ],
  "appRules": [
    {
      "id": "3a7f1c92b6e04d58", "name": "Google Chrome", "packageName": "com.android.chrome",
      "policy": "THROUGH_VPN", "description": "Example policy", "enabled": true,
      "baseline": { "versionCode": 123456789, "versionName": "130.0.0.0", "lastUpdateTime": 1797500000000 },
      "createdAt": "2026-12-18T10:10:00Z", "updatedAt": "2026-12-18T10:10:00Z"
    }
  ]
}
```

  `BundleSettingsDto` maps to domain `Settings` via `toDomain()`/`fromDomain()`; on Android import, `pollSeconds` maps to `foregroundPollSeconds` (clamped 5–3600, invalid → 30), `startWithWindows`/`startMinimized`/`monitorInBackground` are ignored because Android has no equivalent claims, and `autoRecovery`/`logLevel`/`notifyOnFailure` are shared. `monitorInBackground=false` in Android export only tells a Windows importer not to assume tray background mode; it is not an Android setting. **App rules are not portable across platforms in schema v1**: Windows `AppRule` requires an executable `path`; Android uses `packageName`; Windows 1.0 import of an Android bundle drops Android app rules as invalid path entries, and Android import of a Windows bundle cannot map `.exe` paths to packages—it should skip them and report `N app policies skipped (platform-specific executable paths are not portable)` while importing settings and IP rules. Do not fabricate fake paths or package names. Consider a future versioned schema with explicit `targetKind` if cross-platform app policy import becomes required; record this in §6.
- Room entities (schema v1, exported schemas for migration tests): `IpRuleEntity` (`id` PK, unique `ip`, `name`, `port`, `policy` string, `description`, `enabled`, `createdAtEpochMs`, `updatedAtEpochMs`), `AppRuleEntity` (`id` PK, unique `packageName`, `name`, `policy`, `description`, `enabled`, `baselineVersionCode`, `baselineVersionName`, `baselineLastUpdateTime`, `createdAtEpochMs`, `updatedAtEpochMs`), optional `DiagnosticHistoryEntity` and `ActivityEntity`. DataStore keys under `localflow_settings`: `operating_mode`, `tunnel_scope`, `foreground_poll_seconds`, `background_check_minutes`, `log_level`, `notify_on_failure`, `auto_recovery`, `last_notified_failure_fingerprint` (internal). Do not prefix with Windows names where semantics differ.
- `state.json`/owned-route records are **not** ported: Android has no imperative route ownership when the plan is recomputed from config and the TUN interface disappears with its fd. Keep `activePlanRevision`/`appliedScope` in runtime only.
- Tunnel profiles/secrets (future): keep out of `Settings`/export; use Room/DataStore for non-secret profile metadata + Android Keystore-backed encrypted storage for keys/passwords; add a redacted export mode (exports no profile secrets) and never log them. Document selected storage library once upstream chosen.

### 5.5 Engine interface and command/event contract

```kotlin
sealed interface EngineResult<out T> {
    data class Success<T>(val value: T) : EngineResult<T>
    data class Failure(val error: LocalFlowError) : EngineResult<Nothing>
}

data class UiMessage(val id: Long, val text: String, val kind: UiMessageKind = UiMessageKind.INFO)

interface LocalFlowEngine {
    val view: StateFlow<EngineView>
    val messages: SharedFlow<UiMessage>

    // observation/lifecycle
    suspend fun start() // idempotent; starts collectors/timers; Application calls once (or first UI/service access)
    suspend fun reconcile(trigger: ReconcileTrigger): EngineResult<Unit>

    // IP rules
    suspend fun addIpRule(draft: IpRuleDraft): EngineResult<IpRule>
    suspend fun updateIpRule(id: String, draft: IpRuleDraft): EngineResult<IpRule>
    suspend fun deleteIpRule(id: String): EngineResult<Unit>
    suspend fun setIpRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit>
    suspend fun testIpRule(id: String): EngineResult<AndroidDiagnosticReport>

    // App Selection
    suspend fun refreshInstalledApps(): EngineResult<CatalogSummary>
    suspend fun addAppRule(packageName: String, displayName: String?, policy: AppPolicy, description: String): EngineResult<AppRule>
    suspend fun updateAppRule(id: String, displayName: String?, policy: AppPolicy, description: String): EngineResult<AppRule>
    suspend fun deleteAppRule(id: String): EngineResult<Unit>
    suspend fun setAppRuleEnabled(id: String, enabled: Boolean): EngineResult<Unit>
    suspend fun approveAppPackage(id: String): EngineResult<AppRule>

    // Diagnostics
    suspend fun diagnose(request: AndroidDiagnosticRequest): EngineResult<AndroidDiagnosticReport>
    // settings/config
    suspend fun updateSettings(transform: (Settings) -> Settings): EngineResult<Settings>
    suspend fun setOperatingMode(mode: OperatingMode): EngineResult<Unit>
    suspend fun setTunnelScope(scope: TunnelScope): EngineResult<Unit>
    suspend fun reapplyAll(): EngineResult<Unit>
    suspend fun exportBundle(uri: Uri): EngineResult<ExportSummary>
    suspend fun importBundle(uri: Uri): EngineResult<ImportSummary>
}
```

- **Start-up:** `LocalFlowApplication.onCreate` creates notification channels and Hilt graph; `LocalFlowEngine.start()` is called once from `LocalFlowApplication` (or lazily with `startOnce`) on an application scope: starts data-source callbacks if not already active, collects repositories/settings/VpnRuntime, performs initial reconcile after first observation or timeout, runs in-process fallback ticker only while the process lives. Engine does not require an Activity to exist; WorkManager worker constructs a lightweight engine instance (or uses a process-wide graph) and calls reconcile/snapshot operations with timeouts.
- **Command semantics:** each mutating method validates → persists → triggers reconcile (or VPN plan apply) → returns typed result; it emits a `UiMessage` only when UI feedback is appropriate, or ViewModel maps command result to Snackbar and clears one-off messages. Unlike Windows, there is no single `opMu` held across diagnostics; use a command `Mutex` for repository mutations/reconcile and run diagnostics outside the mutex (they only read snapshots) so UI stays responsive. Ensure status updates from a diagnostic test merge into the rule view without racing a newer reconcile (e.g., version/generation numbers and re-run reconcile after command; simpler: Test returns report to UI and triggers a targeted reconcile with `lastDiagnosticByRule` cache in engine). Choose a clear strategy and test it.
- **Reconcile triggers:** `STARTUP`, `MANUAL_REFRESH`, `NETWORK_CHANGED`, `VPN_RUNTIME_CHANGED`, `SETTINGS_CHANGED`, `RULE_CHANGED`, `APP_POLICY_CHANGED`, `PACKAGE_CATALOG_CHANGED`, `POLICY_APPLY_FAILED`, `PERIODIC_FOREGROUND`, `PERIODIC_WORKER`, `MANUAL_REAPPLY`, `RESUME`. `ReconcileCoordinator` may coalesce non-manual triggers but manual refresh/reapply must execute after the latest state (no dropped user action): use a channel/actor with priority or a mutex + generation counter. `EngineView.reconcileReason`, `lastReconcile`, `reconcileCount` mirror Windows for UI/tests.
- **One-off messages vs activity:** ViewModel can either collect `engine.messages` globally in `LocalFlowApp` (single SnackbarHost) or each ViewModel maps results; choose one to avoid duplicate Snackbars. Engine Activity records meaningful transitions (“Rule added…”, “LocalFlow VPN connected”, “VPN interface re-established for updated app policies”, “Upstream unavailable — tunneled apps are blocked fail-closed”, “VPN revoked by system/user”) and Dashboard reads it; transient action confirmations may be Snackbar-only. Windows Toast behavior (warning when failure counts rise) maps to Android alert notifications + Snackbar when in foreground.

### 5.6 VPN lifecycle management implementation sketch

#### 5.6.1 Controller and Activity-result integration

```kotlin
class VpnController @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: LocalFlowEngine,
    private val runtime: VpnRuntime,
    private val buildFlags: VpnFeatureFlags,
) {
    suspend fun prepareForConnect(): VpnConnectCommand {
        if (!buildFlags.localFlowVpnAvailable) return VpnConnectCommand.Unavailable("LocalFlow VPN Mode is not available in this build")
        val pre = engine.validateVpnConnectPreconditions() // profile configured, scope compiles, not already active/transitioning
        if (pre is EngineResult.Failure) return VpnConnectCommand.Blocked(pre.error.userMessage)
        val consent: Intent? = VpnService.prepare(context) // always call
        return if (consent == null) startConnect() else VpnConnectCommand.NeedsConsent(consent)
    }
    fun startConnect(): VpnConnectCommand {
        val intent = Intent(context, LocalFlowVpnService::class.java).setAction(LocalFlowVpnService.ACTION_CONNECT)
        ContextCompat.startForegroundService(context, intent)
        return VpnConnectCommand.Started
    }
    fun disconnect() { context.startService(Intent(context, LocalFlowVpnService::class.java).setAction(LocalFlowVpnService.ACTION_DISCONNECT)) }
    fun requestApplyPolicy() { context.startService(Intent(context, LocalFlowVpnService::class.java).setAction(LocalFlowVpnService.ACTION_APPLY_POLICY)) }
    fun requestReconnect() { context.startService(Intent(context, LocalFlowVpnService::class.java).setAction(LocalFlowVpnService.ACTION_RECONNECT)) }
}
// Route layer: StartActivityForResult(consentIntent); on RESULT_OK -> viewModel.onVpnConsentGranted() -> controller.startConnect(); else -> onVpnConsentDenied().
```

If the service is already running, `startService` with `ACTION_APPLY_POLICY` is sufficient; `ContextCompat.startForegroundService` on ACTION_CONNECT is safe because the service calls `startForeground` immediately. Do not send `ACTION_CONNECT` from background/boot/workmanager—user/system always-on only.

#### 5.6.2 Pure policy compiler pseudocode

```kotlin
sealed interface VpnCompileResult {
    data class Ready(val plan: VpnInterfacePlan, val notices: List<VpnIssue> = emptyList()) : VpnCompileResult
    data class Invalid(val issues: List<VpnIssue>) : VpnCompileResult // blocking: no upstream/config, scope has no tunneled apps, etc.
}

fun compile(
    settings: Settings, ipRules: List<IpRule>, appRules: List<AppRule>, installed: Set<String>,
    ownPackage: String, apiLevel: Int, upstream: UpstreamCapabilities,
): VpnCompileResult {
    val issues = mutableListOf<VpnIssue>()
    if (!upstream.configured) issues += VpnIssue.UpstreamNotConfigured
    val enabled = appRules.filter { it.enabled }
    val missing = enabled.filter { it.packageName !in installed }.map { it.id to VpnIssue.PackageMissing(it.packageName) }
    val scope: VpnAppScope = when (settings.tunnelScope) {
        TunnelScope.ALL_EXCEPT_WI_FI_ONLY -> {
            val disallowed = buildSet {
                add(ownPackage)
                enabled.filter { it.policy == AppPolicy.WI_FI_ONLY && it.packageName in installed }.forEach { add(it.packageName) }
            }
            VpnAppScope.Disallowed(disallowed.sorted())
        }
        TunnelScope.ONLY_THROUGH_VPN -> {
            val allowed = enabled.filter { it.policy == AppPolicy.THROUGH_VPN && it.packageName in installed }
                .map { it.packageName }.toSet().sorted()
            if (allowed.isEmpty()) issues += VpnIssue.NoTunneledApps
            VpnAppScope.Allowed(allowed)
        }
    }
    val exclusions = mutableListOf<IpPrefixValue>()
    ipRules.filter { it.enabled && it.policy == IpPolicy.BYPASS_VPN }.forEach { rule ->
        if (apiLevel < 33) { issues += VpnIssue.ExclusionsUnsupportedOnApi(rule.id); return@forEach }
        exclusions += IpPrefixValue.v4Host(rule.ip)
    }
    if (issues.any { it.isBlocking }) return VpnCompileResult.Invalid(issues)
    val plan = VpnInterfacePlan(
        addresses = upstream.tunAddresses, routes = upstream.routes, // includes 0.0.0.0/0 (+ ::/0 only if upstream IPv6)
        excludedRoutes = exclusions.distinct().sorted(),
        dnsServers = upstream.dnsServers, mtu = upstream.mtu,
        appScope = scope, blocking = true, metered = false,
        // configureIntent and non-pure Android PendingIntent/Network handles are attached by VpnInterfaceFactory.
    )
    return VpnCompileResult.Ready(plan, notices = issues.filterNot { it.isBlocking }.distinct())
}
```

In the real code keep `PendingIntent` and Android `Network` handles out of pure models (the factory attaches the configure intent and underlying networks); `upstream.tunAddresses/routes/dnsServers` come from the selected engine/profile and are validated (IPv4 required; IPv6 optional). Non-blocking issues (e.g., unsupported IP exclusions on API <33) must still be returned to the engine so rule statuses/details can say unsupported even if the VPN interface can establish for app policies; blocking issues (no upstream, no tunneled apps in allowlist, no TUN address/route) prevent establishment. `VpnIssue` is reported through `VpnRuntime`/`UiMessage` and reflected in rule details; do not silently ignore.

#### 5.6.3 Service skeleton (order matters)

```kotlin
@AndroidEntryPoint
class LocalFlowVpnService : VpnService() {
    @Inject lateinit var engine: LocalFlowEngine // or repositories + compiler only
    @Inject lateinit var runtime: VpnRuntime
    @Inject lateinit var tunnelEngine: TunnelEngine
    @Inject lateinit var notifications: VpnNotificationFactory
    @Inject lateinit var networkSource: NetworkDataSource
    @Inject @IoDispatcher lateinit var io: CoroutineDispatcher
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tun: ParcelFileDescriptor? = null
    private var sessionJob: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CONNECT -> {
                notifications.startForeground(this, VpnNotificationFactory.State.Connecting) // call startForeground immediately
                serviceScope.launch { startSession() }
            }
            ACTION_DISCONNECT -> serviceScope.launch { endSession(reason = DisconnectReason.USER); stopSelf() }
            ACTION_APPLY_POLICY -> serviceScope.launch { reestablishForPolicyIfNeeded() }
            ACTION_RECONNECT -> serviceScope.launch { tunnelEngine.reconnect() }
            else -> { /* system always-on start: if alwaysOnSupported, start foreground + startSession(systemInitiated=true); else stopSelf() */ }
        }
        return START_NOT_STICKY // manual session; system always-on restarts are handled by system
    }

    private suspend fun startSession() {
        runtime.update { it.starting() }
        val compiled = engine.compileCurrentVpnPlan(apiLevel = Build.VERSION.SDK_INT) // or pure compiler + repos
        if (compiled is VpnCompileResult.Invalid) { failAndStop(compiled.issues); return }
        val plan = compiled.plan
        val newTun = try {
            VpnInterfaceFactory.apply(Builder(), plan, notifications.configureIntent(this), networkSource.currentUnderlyingNetworks()).establish()
        } catch (e: Exception) { failAndStop(e); return }
        if (newTun == null) { failAndStop(VpnError.NotPreparedOrRevoked); return }
        // start upstream before/with switching data plane; only mark Active once connected; while connecting, drop/no-forward
        val result = tunnelEngine.connect(profile = engine.currentTunnelProfile(), tun = newTun, underlying = networkSource.currentUnderlyingNetworks(), protect = { fd -> protect(fd) })
        if (result is TunnelEngineResult.Connected) {
            tun = newTun
            runtime.update { it.active(plan = plan, upstream = UpstreamState.Connected) }
            notifications.update(this, VpnNotificationFactory.State.Connected)
        } else { /* keep TUN in blocked state or close per chosen policy; publish BlockedNoUpstream/error */ }
    }

    private suspend fun reestablishForPolicyIfNeeded() {
        val oldPlan = runtime.snapshot.value.activePlan ?: return
        val compiled = engine.compileCurrentVpnPlan(Build.VERSION.SDK_INT)
        if (compiled !is VpnCompileResult.Ready || compiled.plan.appScope == oldPlan.appScope && compiled.plan.excludedRoutes == oldPlan.excludedRoutes) return
        // Build new interface first; system deactivates old when new succeeds; if establish fails, old remains untouched.
        // Coordinate TUN fd/data-plane handover with TunnelEngine library; if it cannot hand over, document/reconnect deliberately.
    }

    override fun onRevoke() {
        serviceScope.launch {
            runtime.update { it.disconnected(DisconnectReason.REVOKED) }
            endSessionResources() // close tun, tunnelEngine.disconnect(), cancel reconnect jobs; do not re-establish
            stopForeground(STOP_FOREGROUND_REMOVE); stopSelf()
        }
    }
    override fun onDestroy() { endSessionResources(); serviceScope.cancel(); super.onDestroy() }
    // endSessionResources must be idempotent; close fd/upstream in finally; never call establish from onRevoke.
}
```

This sketch is intentionally structural, not copy-paste production code: adapt `TunnelEngine` to the selected library, ensure `startSession` cancels any previous job, serialize connect/disconnect/policy commands on a service `Mutex`/actor, protect all upstream sockets, and handle race conditions between user Disconnect, queued ACTION_CONNECT, and `onRevoke`. When `TunnelEngine.connect` succeeds, any earlier interface is already deactivated; close/drain the old fd properly. If connection fails after a new interface was established, close the new fd so the system restores the previous state; don't leave a half-dead TUN marked active.

#### 5.6.4 Lifecycle edge cases checklist

- Connect tapped twice → second tap disabled in UI and service transition guard; no duplicate TUN/upstream.
- Consent canceled / second VPN prepared in between → re-run `prepare` each connect; `establish()` null → stop, no crash.
- Policy edit during transition → engine records latest desired config; after transition stabilizes, service compares plan revision and re-establishes if needed; no lost updates.
- Upstream reconnect backoff runs only while service is active and `autoRecovery` true; cancel on Disconnect/onRevoke/onDestroy; reset on success; do not spin when no network (wait for network callback/backoff cap).
- `onRevoke` concurrent with `ACTION_DISCONNECT` → idempotent close; runtime ends Disconnected with the first/most relevant reason; no residual foreground notification.
- App process killed while TUN active → system closes fd and removes VPN; runtime resets on restart; UI derives not active from system; Activity log may record recovery on next start (“Previous LocalFlow VPN session ended when the app process stopped”). Do not persist `connected=true`.
- Package removed for the only WI-FI_ONLY app while active → recompile/disallowed list without it (app follows DEFAULT/tunneled); update view. Package removed for a THROUGH_VPN app in allowlist → remove from allowed list; if empty, fail/stop setup with clear status.
- Foreground service start from background → only ACTION_CONNECT from a visible user flow or system always-on start; if Android throws a start restriction exception, surface it rather than silently looping.

---

### 5.7 Application discovery and selection implementation

#### 5.7.1 Catalog pipeline

1. `PackageCatalogDataSource.refresh()` runs on `Dispatchers.IO`. It builds a launcher `Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)`, queries activities with `PackageManager.queryIntentActivities` using `ResolveInfoFlags.of(MATCH_ALL.toLong())` on API 33+ and the int-flag overload below 33, and dedupes by `activityInfo.packageName` (keep the first/default launcher entry per package, preferring the one with `CATEGORY_LAUNCHER`).
2. For each package, collect: `packageName`, display `label` (`ResolveInfo.loadLabel(pm)` or `ApplicationInfo.loadLabel`), `versionName`, `longVersionCode` (API 28+), `lastUpdateTime`, `isSystemApp` (`ApplicationInfo.FLAG_SYSTEM` or `FLAG_UPDATED_SYSTEM_APP`), and icon key. Exclude LocalFlow's own package from addable results. Load icons lazily through `LfAppIcon`/`AppIconRepository` on IO with an in-memory + bounded disk LRU (store drawable bitmap/PNG in `cacheDir`, keyed by package + versionCode/lastUpdateTime; clear stale entries when package replaced/uninstalled). Avoid loading all icons at once in a blocking loop; Paging/Compose Lazy list requests icons as rows become visible.
3. If `QUERY_ALL_PACKAGES` strategy is chosen instead of launcher query (only with Play approval/enterprise build), use `getInstalledApplications`/`getInstalledPackages` with `ApplicationInfoFlags.of(0)` (API 33+) and include non-launchable apps; mark system apps and exclude own package. Keep a `visibilityMode` field in `CatalogSnapshot` so UI/tests/support know which catalog semantics are active.
4. Sort alphabetically by `label.lowercase(Locale.ROOT)` then package. Build `Map<String, InstalledPackageInfo>` for policy compilation/status views. Keep a snapshot generation/sequence number so a slow scan cannot overwrite a newer result.
5. Lookup by exact package for managed rules. Managed rule packages not in the visible catalog are marked `MISSING`/uninstalled (with a caveat if package visibility was reduced rather than actual uninstallation—if the app was previously visible and now absent, call it missing; if using launcher-only catalog, a non-launchable package added via another build won't appear, so avoid cross-build rule confusion or migrate by clearing unsupported rules with warning). For packages in rules but absent, `PackageManager.getPackageInfo(packageName, 0)` may still find them if visible; try it before declaring missing (API 33+ flags overload). If it throws `NameNotFoundException`, mark missing.
6. Register a context receiver for package changes (`ACTION_PACKAGE_ADDED`, `ACTION_PACKAGE_REMOVED`, `ACTION_PACKAGE_REPLACED`, `ACTION_PACKAGE_CHANGED`, data scheme `package`) using the current AndroidX receiver-export flag appropriate for protected system broadcasts; verify delivery on API 29–36. Debounce ~500 ms, refresh catalog, and publish `CatalogSnapshot`. On `REPLACED`/`CHANGED` for a managed package, status mapping detects baseline mismatch and shows Approve. Do not use the package-change receiver to run probes or start VPN sessions directly; it only triggers catalog refresh/reconcile.
7. Refresh triggers: app start, App Selection entered/first observed, manual **Refresh installed**, package-change receiver, after add/edit/remove/approve, WorkManager worker if desired, process resume. Avoid rescanning on every network callback.

Illustrative query:

```kotlin
fun queryLauncherApps(pm: PackageManager): List<AppCatalogEntry> {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val activities = if (Build.VERSION.SDK_INT >= 33) {
        pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_ALL.toLong()))
    } else {
        @Suppress("DEPRECATION")
        val legacy = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        legacy
    }
    return activities.asSequence()
        .mapNotNull { ri -> ri.activityInfo?.applicationInfo?.let { ai -> ri to ai } }
        .distinctBy { (_, ai) -> ai.packageName }
        .map { (ri, ai) ->
            val pkgInfo = pm.getPackageInfo(ai.packageName, 0) // illustrative; use API-33 flag overload in production
            val label = ri.loadLabel(pm).toString().ifBlank { ai.loadLabel(pm).toString() }
            AppCatalogEntry(
                packageName = ai.packageName,
                label = label,
                versionName = pkgInfo.versionName.orEmpty(),
                versionCode = PackageInfoCompat.getLongVersionCode(pkgInfo),
                lastUpdateTime = pkgInfo.lastUpdateTime,
                isSystem = (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0,
            )
        }.toList()
}
```

(Production code should fetch `PackageInfo` once per package, use API-33 flag overloads to avoid deprecation warnings, compute label fallbacks cleanly, and keep all PackageManager calls on IO.)

#### 5.7.2 App rule operations and baseline lifecycle

| Operation | Engine flow | Runtime effect in LocalFlow VPN Mode |
|---|---|---|
| `refreshInstalledApps()` | Refresh catalog, update installed map in engine state, reconcile statuses/baselines (no config mutation). | If enabled packages changed and active service plan is stale (e.g., managed package reinstalled after missing, or package vanished), service recompiles/re-establishes. |
| `addAppRule(packageName, displayName, policy, description)` | Validate package is in installed catalog (or `getPackageInfo` visible), not own package, not already managed, policy valid, limits; read `PackageInfo` baseline; insert Room entity/domain; record activity; reconcile; return AppRule. | If service active and compiled app scope changes, re-establish interface with new plan; update statuses after active plan revision. |
| `updateAppRule(id, displayName, policy, description)` | Rule exists; validate; update editable fields only; keep package, enabled, baseline, createdAt; updatedAt now; reconcile. | If policy moved app into/out of list for current scope, recompile/re-establish. If scope allowlist and removing last allowed package makes set empty → service cannot establish; surface blocking issue/stop as designed. |
| `setAppRuleEnabled(id, enabled)` | Toggle flag; reconcile. | Enabled/disabled adds/removes package from scope list as described; re-establish if list changes. |
| `deleteAppRule(id)` | Delete rule; reconcile. | Package leaves scope list → if disallowed scope and was WI-FI_ONLY, it now follows DEFAULT/tunnel; if allowlist and was THROUGH_VPN, it now bypasses; re-establish. |
| `approveAppPackage(id)` | Rule exists; attempt fresh `PackageInfo` for package; if missing, return failure; update baseline version/update time in entity; reconcile; return. | No scope change → no TUN rebuild required; warning clears (`NeedsReview` updates). |
| `handlePackageChanged(packageName)` | Refresh that package metadata; update derived installed map; baseline fields in rules are NOT auto-updated (so mismatch remains visible); reconcile. | If managed package newly installed/missing state changed, scope may change → recompile/re-establish. |

Baseline comparison logic (`inspectAppBaseline` pure): missing package → `MISSING` (not available); no baseline recorded (`baseline == null`) → `CHANGED`/“No approved baseline recorded — review and approve current version” (available if installed); baseline versionCode absent or differs from installed → `CHANGED` with old/new versionName/versionCode and last update times; baseline `lastUpdateTime` recorded and differs from installed (even same version code, e.g., reinstall/update with same version) → `CHANGED`; otherwise `OK`. On first add, record all available baseline fields from installed `PackageInfo` (versionCode, versionName, lastUpdateTime). If future signing digest baseline is added, compare carefully and explain Play App Signing key rotation; not required for v1. Missing package rules remain in Room and are included in compile validation (`PackageMissing`) until user removes/disables/reinstalls. Do not silently delete user rules when an app disappears.

#### 5.7.3 App picker UX implementation notes

- Add flow opens from installed row **Add** or a top-level **Add policy** action (optional). The picker lists installed apps (policies not yet managed), with search field and segmented filter chips **All** / **User apps** / **System apps** (system hidden under “Show system apps” toggle by default). If `QUERY_ALL_PACKAGES` is not used, show the caption “Only apps with a launcher entry are listed; Android package visibility limits LocalFlow's catalog.” There is no manual package-name entry in v1. Any future “Enter package name” advanced action must validate via `getPackageInfo` and honor package visibility; it is not part of this blueprint.
- Selecting a row expands/reveals the policy editor in the same sheet/route: app header, policy radio list, display name (prefilled label), description, live `LfRoutePreview` explaining effective mode behavior using `VpnPolicyCompiler`-consistent wording (Monitor vs LocalFlow VPN, default scope, selected policy, active third-party VPN warning, missing upstream warning, API/unsupported warnings). Save disabled only while saving; validation errors inline.
- Installed row badges: `MANAGED · <POLICY>` (primary/primaryContainer) or `MANAGED · DISABLED` (muted/gray); no RUNNING badge. If optional future Usage Access feature adds “recently used,” label it as such, not running.
- Icon loading errors fall back to `LfAppIcon` monogram using the first letter of display label on primaryContainer; never leave a broken image or blank box.
- Accessibility: each installed row has combined semantics “<label>, <package>, version <versionName>, <managed state>” and trailing button “Add policy for <label>”; app icons decorative. Search field content description and clear action labelled.

### 5.8 Testing strategy

#### 5.8.1 Test layers and tooling

| Layer | Scope | Tools | When |
|---|---|---|---|
| Pure JVM unit tests | `IpV4` parity table, ID generation, `VpnPolicyCompiler` (scopes, disabled/missing, zero allowed, API 32/33, own package, exclusions), status classifiers (full truth tables across modes/conditions), baseline comparison, settings normalization, bundle codec (round-trip, unknown keys, limits, Windows-bundle import mapping/skip summary), alert decider, failure classifier pure parts, time formatting | JUnit, kotlinx-coroutines-test, Turbine, `FakeClock`, assertion library of choice | Every PR; fast (< seconds), no Android. |
| Data/Robolectric tests | Room in-memory DAO CRUD/unique indexes/migrations/sanitize import rollback; DataStore repository; WorkManager test driver; `PackageManager`/`ConnectivityManager` shadow smoke tests; notification channel/immutability checks; ViewModel state mapping with fakes | Robolectric, AndroidX Test Core, WorkManager `WorkManagerTestInitHelper`, in-memory Room | Every PR or CI stage. |
| Compose UI tests (instrumented or Robolectric-backed) | Dashboard states (Monitor/third-party VPN/LocalFlow VPN banners, failure cards), IP Rules add/edit validation/preview/status badges, App Selection picker/policy editor/baseline warning/Approve, VPN Detection unimplemented-provider card, Diagnostics result cards/failure layers, Settings permission/mode/scope confirmations, adaptive compact/expanded navigation, Snackbars, accessibility semantics/content descriptions, screenshot tests for theme tokens | `createAndroidComposeRule`, Compose UI Test, semantics tree, optional Roborazzi/Paparazzi; run at fontScale 1.0 and 2.0, narrow/expanded widths | CI per PR/nightly; screenshot baseline updates reviewed. |
| Instrumented device/emulator integration | Real `ConnectivityManager` callbacks, network binding/probe behavior, VPN consent and `LocalFlowVpnService` lifecycle, FGS notification, `establish()`/TUN, app scope enforcement/exclusion, onRevoke, package add/remove broadcasts, export/import via SAF intents, process death, multi-window/foldable | AndroidX Test (`ActivityScenario`, `ServiceScenario`, UiAutomator), adb orchestration, debug test apps | Nightly emulator matrix + pre-release physical devices. |
| Security/compatibility audit | Exported components, permission usage, no root/shell/hidden APIs/native libs misalignment, no secrets in logs/DB/export, backup rules, PendingIntent flags, 16 KB alignment, Play policy/FGS declaration, Local Network Protection, Android 16 edge/predictive/adaptive | APK Analyzer, `apkanalyzer`/`aapt2 dump`, `adb shell dumpsys package`, Play pre-launch report, manual checklist | Each release candidate. |
| Performance/battery | Cold start/Compose recomposition sanity, diagnostics latency (socket timeouts bounded), in-process poll/wake impact, VPN throughput/battery (upstream-dependent), WorkManager run duration, no main-thread network/DB (`StrictMode` in debug) | Macrobenchmark (optional), Perfetto/battery historian, StrictMode | Before beta/release; after VPN/policy changes. |

#### 5.8.2 Must-have test cases (derived from Windows behavior and Android limits)

1. **IP validation parity:** mirror Windows `NormalizeIP` on modern Go: accept canonical dotted-decimal IPv4 and trim outer whitespace; reject empty, CIDR, IPv6, `0.0.0.0`, loopback, multicast, `255.255.255.255`, invalid octets/extra parts, and leading-zero/ambiguous numeric forms (`192.168.001.1`; modern Go `net.ParseIP` rejects leading zeros). Build the table from Windows `TestNormalizeIP` concepts: empty, spaces, `192.168.0.104`, `192.168.0.0/24`, IPv6, `0.0.0.0`, `127.0.0.1`, `224.0.0.1`, `255.255.255.255`, invalid octets/extra parts, `192.168.0.255` (accepted as an ordinary unicast-looking IPv4, as Windows does; only `255.255.255.255` is rejected as broadcast). Duplicate IP rejection; update preserves ID/createdAt; port 0/empty vs 1–65535; form validation messages; name fallback IP.
2. **Policy compiler truth table:** Monitor not compiled; disallowed scope includes own package + enabled installed WI-FI_ONLY only, deduped/sorted, never allowed; allowlist scope includes enabled installed THROUGH_VPN only, excludes disabled/missing, returns `NoTunneledApps` when empty (unless intended), never mixes calls; missing package issue; API 32 exclusions unsupported issue (non-blocking/blocking as defined) vs API 33 included; `THROUGH_VPN` IP rules never exclusions; duplicate rules impossible but compiler still distincts; zero WI-FI_ONLY still has disallowed list with own package.
3. **Status classifier truth table:** each IP rule state (disabled, THROUGH_VPN planned, Monitor enabled, LocalFlow inactive, active API<33, lockdown, active exclusion applied, re-establish fail, upstream down) and app rule state (disabled, Monitor enabled, inactive, disallowed THROUGH/DEFAULT/WI-FI_ONLY with upstream connected/down, allowlist THROUGH/WI-FI_ONLY/DEFAULT, zero allowed, missing package, policy pending/failed, lockdown) → exact status token/detail/banner/summary counters. Explicit assertions: Monitor never returns `ROUTE_APPLIED`/`CONNECTIVITY_VERIFIED` for rules; third-party VPN active never escalates LocalFlow IP rule status; missing package not `ROUTE_APPLIED`; pending policy never claims new status.
4. **Diagnostics:** fake `ProbeRunner` returns success → TCP success path, local address shown, outcome; `SocketTimeoutException`/ConnectException refused/unreachable/permission/bind errors classified correctly; unbound control runs only on NetworkBound permission/bind failure, not timeout/refused; unbound control success with bound failure yields honest mixed result (selected network failed, system default worked), not “LocalFlow binding bug” or `CONNECTIVITY_VERIFIED`; no port → no TCP test, no `CONNECTIVITY_VERIFIED`; UDP send accepted → secondary observation only; ICMP rows always unavailable; invalid/lost selected network → early error; socket always closed on success/exception/cancel; whole diagnostic respects timeout. Use fake `ProbeRunner` for engine/VM tests, Robolectric/real sockets for low-level classifier where possible.
5. **VPN lifecycle with fake `TunnelEngine`/fake service runtime:** consent null vs needs dialog vs RESULT_CANCELED; start only after consent; foreground start invoked before establish; `establish()` null → stop/reset; connect success → Active; upstream failure → BlockedNoUpstream and tunneled traffic not forwarded/dropped policy asserted; reconnect backoff reset on success, canceled on disconnect/revoke, not running when autoRecovery false; onRevoke closes resources/does not reconnect; disconnect idempotent; duplicate connect ignored; policy change while connected uses new-before-old and keeps old on failure; package change recompiles; process-death recovery doesn't show connected. Many service internals can be tested by extracting a `VpnSessionCoordinator` pure-ish state machine with fake tun/controller/engine interfaces, plus real service instrumentation for actual Android interactions.
6. **Persistence/import/export:** bundle round trip; unknown Windows settings ignored/mapped; Android-specific settings exported alongside shared key defaults; Windows bundle with `path`-based appRules imports rules/settings and reports skipped app policies; Android bundle appRules not silently converted to fake paths; malformed JSON/oversize counts/unsupported future version rejected with no change; duplicate/invalid IPs sanitized with counts; Settings import rollback/atomic behavior; secrets never in export/logs tests; SAF URI IO error preserves existing config.
7. **Notifications/background:** alert policy is explicit and tested: notify when a failure fingerprint is new (a rule/package enters `BLOCKED_OR_FAILED`, or an already-failed target's failure detail/reason changes) and not on unchanged failures or initial engine load; once a target recovers or is removed, a later new failure notifies again. Persist the last-notified fingerprint in DataStore to dedupe across process restarts. `POST_NOTIFICATIONS` denied → no crash/no OS notification, in-app state still updates; WorkManager worker respects no-network/empty data, returns success/retry correctly, does not run probes for all rules by default; monitor mode never starts VPN FGS/service.
8. **UI/accessibility:** every icon-only button has contentDescription; TalkBack semantics for stat cards/badges/status and radio/switch states; contrast/accessible touch target tests; navigation compact/expanded test tags and back behavior; Snackbar announced; forms preserve drafts on rotation; long package/interface/IP strings and fontScale 200% don't clip critical controls.

#### 5.8.3 Real-device/emulator VPN verification harness

Because LocalFlow VPN Mode depends on platform/system behavior that fakes cannot prove, build a **debug-only** test harness before shipping it:

- **Upstream test server/echo mode:** for instrumentation, a debug tunnel backend (not shipped in release; never a substitute for the real production upstream) can connect to a local test server/echo service so tests control Connected/NoUpstream/Reconnect states. Alternatively, use the chosen real upstream against a test gateway if available. The harness must never be reachable via release feature flags or exported components.
- **Companion test app(s):** a debug/test-only APK with a known package can be selected as THROUGH_VPN or WI-FI_ONLY. It initiates TCP/UDP connections to a local test endpoint on the host/LAN and reports results/logs. Separate test packages for allowed/disallowed scenarios ensure package-scope compilation is validated from another app's traffic, not just LocalFlow's own excluded socket.
- **Routing proof:** while LocalFlow VPN is active with a test upstream that counts/forwards packets, assert: (a) THROUGH_VPN/DEFAULT test app traffic traverses the tunnel (server sees it / TUN counters increase); (b) WI-FI_ONLY test app traffic does **not** traverse the tunnel and reaches a LAN test endpoint directly; (c) IP-rule excluded `/32` traffic from a tunneled app does not enter TUN and reaches the LAN endpoint on API 33+ if the `excludeRoute` spike succeeds; (d) upstream-down state produces no direct leak from tunneled test app (connection fails/times out, no underlying SYN to test lane); (e) system lockdown on/off behavior and warnings; (f) policy change re-establishes and test app behavior flips; (g) uninstall/reinstall/update of test app and baseline warning; (h) onRevoke when user selects another test VPN, no auto-reconnect; (i) 16 KB page-size and FGS type acceptance. Document actual measured results in the release notes; if a scenario fails, disable the corresponding claim/feature rather than weakening honesty.
- **VPN consent automation:** on dedicated test devices/emulators only, `adb shell appops set <applicationId> ACTIVATE_VPN allow` can pre-grant the VPN consent app-op for automated tests; production code must still always call `prepare()` and handle consent UI. Never ship test automation that assumes the app-op is granted. For manual QA, exercise the real system consent dialog including cancel and replace-another-VPN flows.
- **Network matrix:** Wi-Fi only, cellular only, both active with Wi-Fi default/cellular default, local-only Wi-Fi without internet, no network/airplane, captive portal (no validation), third-party VPN active (test VPN app/real VPN app with per-app exclusion), LocalFlow VPN active, system lockdown on/off, always-on, Wi-Fi↔cellular handover, device sleep/Doze, app process kill/restart, work profile if supported, split-screen/foldable/desktop windowing, Android 10/13/14/15/16 (at least API 29, 33, 35, 36), and OEMs: Pixel plus at least one OEM with aggressive battery management (e.g., Samsung/Xiaomi/OnePlus as available). Track results per build.
- **Privacy/security tests:** inspect `adb shell dumpsys package <app>` for exported components/permissions; use `apkanalyzer manifest print`; scan logs/DB/export files for known secret sentinel values (none allowed); confirm PendingIntents are immutable; confirm no `su`, `Runtime.exec`, `ProcessBuilder`, `iptables`, hidden API reflection in production source; run Play pre-launch report; verify backup exclusion.

### 5.9 Implementation phases and exit gates

| Phase | Duration guide | Work | Deliverables | Exit gate (do not start next phase until met) |
|---|---|---|---|---|
| **0. Discovery, package/product decisions & platform spikes** | 1–2 weeks | Answer or explicitly defer §6 questions; confirm package name/Play distribution/minSdk/feature flags; create Gradle skeleton + CI; spike A: `VpnService.prepare` + `establish` + minimal test TUN with foreground service types `systemExempted`/`specialUse` on API 34–36; spike B: VPN-transport/default callbacks when app is excluded from a VPN; spike C: `excludeRoute` semantics on API 33+ with a debug sink VPN; spike D: choose upstream tunnel candidate (or decide Monitor-only). | ADRs (package/SDK, tunnel decision, FGS type, VPN detection design), spike reports with measured API/OEM results, skeleton builds. | Product explicitly chooses Monitor-only vs LocalFlow VPN path; if VPN path, an upstream candidate/security plan exists; FGS type works on target API 36; `excludeRoute` behavior documented (supported or not claimed). |
| **1. Foundation: design system, navigation shell, persistence, config transfer** | 2–3 weeks | Implement `:core:designsystem` tokens/components from §2; adaptive scaffold/nav; Room/DataStore/repositories; pure models/validation/compiler skeleton; bundle codec with import/export; logging/activity; theme golden screenshots; unit/Robolectric tests. | App shell with all routes + placeholder-but-honest empty states (no fake data), export/import working on sample rules, screenshot baselines. | Design tokens match source hex/typography hierarchy; compact/expanded nav + Android 16 insets/back work; Room/DataStore/bundle tests pass; no window/action claims without backend; accessibility smoke checks pass. |
| **2. Monitor Mode networking, Dashboard, Network screens, VPN Detection** | 2–3 weeks | `AndroidNetworkDataSource` callbacks + mapping; VPN observation/correlation; `EngineView`/StatusClassifier Monitor mapping; Dashboard, Network Adapters, VPN Detection screens; Settings basic mode/permissions; WorkManager skeleton; fake data source tests + emulator/device tests. | Working Monitor Mode: live networks, VPN detection (own/third-party), permissions, adaptive UI, notifications permission flow. | On devices: Wi-Fi/cellular/VPN handover updates UI without leaks/crashes; third-party VPN recognized only at transport level and no provider/owner claims; no VPN service started in Monitor Mode; network binding never on main thread; UI tests/contrast/TalkBack smoke pass. |
| **3. Diagnostics, IP Rules watch targets, App catalog/policies (config-only), Monitor Mode beta** | 3–4 weeks | `AndroidProbeRunner` + classifier + Diagnostics UI/history; IP Rules CRUD/validation/preview/Test; PackageManager catalog/icons/package-change receiver; App Selection CRUD/baseline warnings/Approve; Settings expansion; notifications/WorkManager workers; export/import via SAF; tests. | Feature-complete **Monitor Mode** beta: all 7 screens functional and honest; IP rules/app policies stored as watch/preferences; no enforcement claims. | All 7 screens use real data; add/edit/delete/validation/duplicate tests pass; diagnostics never claims ICMP or other apps' paths; bundle round-trip + Windows-origin import skip summary tested; app catalog visibility limitation documented in UI; WorkManager/notifications tested with permission grant/deny; no root/shell/hidden APIs; accessibility + adaptive + 16 KB checks pass; internal beta on ≥2 devices. |
| **4. Product decision gate: LocalFlow VPN Mode** | 1 week (parallel with 2–3 if desired) | Review upstream engine choice/license/security/Play policy, scope semantics, expected UX (Monitor-only vs VPN), fail-closed copy, always-on support, IPv6/DNS decisions. | Go/no-go ADR; if no-go, polish Monitor Mode release roadmap and stop VPN phases. | Explicit signed-off product/engineering decision. Default if unanswered: ship Monitor Mode only; LocalFlow VPN Mode remains unavailable (do not build a drop-only TUN). |
| **5. LocalFlow VPN lab: upstream + VpnService + lifecycle** | 3–6 weeks (depends on upstream) | Integrate real upstream `TunnelEngine` with `protect()`/underlying networks; `LocalFlowVpnService` foreground/consent/start/stop/onRevoke; TUN plan (IPv4 first), no-upstream fail-closed packet policy; runtime StateFlow; debug test harness/companion app; service/lifecycle tests. Feature remains behind debug flag. | Debug-only VPN session that connects to a real encrypted upstream, establishes TUN, disconnects/revokes cleanly, shows FGS notification, no release exposure. | Real upstream carries traffic through TUN for a test app; upstream loss does not leak tunneled test traffic; process kill/onRevoke/disconnect all clean; FGS type/notification/permission verified API 34–36 + OEM; no drop-only TUN path reachable in production; security review of upstream config/secrets/no logging. |
| **6. Policy compiler + per-app routing + Settings controls** | 2–4 weeks | Compile app scope (recommended `ALL_EXCEPT_WI_FI_ONLY`; allowlist optional); policy revisions/re-establishment; package broadcasts; App Selection/VPN Detection/Dashboard VPN-mode statuses; Settings mode/scope/connect/VPN settings actions; always-on/lockdown warnings; tests + harness proof. | LocalFlow VPN Mode functional for app policies: WI-FI_ONLY bypasses relative to LocalFlow VPN, THROUGH/DEFAULT tunnel, policy edits re-establish safely, statuses honest. | Harness proves disallowed app directly reaches underlying endpoint (not tunnel), tunneled apps use tunnel, upstream-down blocks tunneled apps (no leak), policy edit/rebuild failure keeps old policy honest, lockdown on → WI-FI_ONLY blocked status/copy, package add/remove/update handled; FGS/Play declarations prepared; zero claims about third-party VPN control. |
| **7. IP exclusions in LocalFlow VPN (API 33+), IPv6/DNS policy** | 2–3 weeks | Integrate `excludeRoute` plan/re-establishment only if Phase 0/6 proof passes; unsupported API 29–32 statuses; upstream IPv6 support or fail-closed IPv6; DNS configuration/tests; lockdown behavior; harness proof for excluded `/32` from tunneled test app. | Honest IP rule enforcement inside own VPN where proven; otherwise keep IP rules watch-only and document/remove unsupported claims. | Routing proof for excluded `/32` (tunneled app bypasses TUN and reaches LAN) verified on target devices/API levels; no leak when upstream down; API <33 clearly unsupported; IPv6 either fully tunneled or blocked fail-closed with UI copy; DNS behavior tested (no unexpected leak/breakage documented); if any proof fails, disable claim/feature rather than ship uncertainty. |
| **8. Hardening, release, post-launch** | 2–4 weeks | Always-on decision/handling (metadata true only if supported), Play FGS/VPN/data-safety declarations, privacy policy, localization/string freeze, performance/battery, 16 KB/Android 16 edge cases, LNP readiness, security audit, staged rollout, docs/support matrix. | Release build(s), Play/sideload artifacts, verified support matrix, user-facing limitation/help copy, monitoring plan. | Full test matrix signed off (API 29/33/35/36 + OEMs + network modes), security checklist clean, Play pre-launch report, no high-severity bugs, release describes whether LocalFlow VPN Mode is included, all limitations match actual behavior. |

Phases 2–3 can overlap partially, but do not expose screens with fake data before their backend phase. Phase 5–7 remain blocked by Phase 4 go decision. Keep a `BuildConfig`/product flavor feature flag for LocalFlow VPN Mode so a Monitor-only build genuinely cannot start a VPN service, even if service classes exist for lab builds.

---

### 5.10 Practical implementation examples

#### 5.10.1 Application-scoped network callbacks

```kotlin
class NetworkCallbackManager @Inject constructor(
    @ApplicationContext context: Context,
    @IoDispatcher private val io: CoroutineDispatcher,
) {
    private val cm = context.getSystemService(ConnectivityManager::class.java)
    private var started = false

    fun start(onEvent: (NetworkCallbackEvent) -> Unit) {
        if (started) return
        started = true
        // Marshal all callback payloads off ConnectivityThread; never block callbacks with DB/network IO.
        fun emit(event: NetworkCallbackEvent) = onEvent(event)

        cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = emit(NetworkCallbackEvent.DefaultAvailable(network))
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = emit(NetworkCallbackEvent.DefaultCapabilities(network, caps))
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = emit(NetworkCallbackEvent.DefaultLinkProperties(network, lp))
            override fun onLost(network: Network) = emit(NetworkCallbackEvent.DefaultLost(network))
        })

        fun registerTransport(transport: Int) {
            val request = NetworkRequest.Builder().addTransportType(transport).build()
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = emit(NetworkCallbackEvent.TransportAvailable(network, transport))
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = emit(NetworkCallbackEvent.TransportCapabilities(network, transport, caps))
                override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = emit(NetworkCallbackEvent.TransportLinkProperties(network, transport, lp))
                override fun onLost(network: Network) = emit(NetworkCallbackEvent.TransportLost(network, transport))
            })
        }
        registerTransport(NetworkCapabilities.TRANSPORT_WIFI)
        registerTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
        registerTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (Build.VERSION.SDK_INT >= 31) registerTransport(NetworkCapabilities.TRANSPORT_USB)

        // Removes the default "NOT_VPN" requirement so callbacks also report VPN networks.
        // The data source classifies events by capabilities.hasTransport(TRANSPORT_VPN); validate per-app exclusion visibility.
        val vpnCapableRequest = NetworkRequest.Builder().removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
        cm.registerNetworkCallback(vpnCapableRequest, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = emit(NetworkCallbackEvent.AnyNetworkAvailable(network))
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = emit(NetworkCallbackEvent.AnyNetworkCapabilities(network, caps))
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = emit(NetworkCallbackEvent.AnyNetworkLinkProperties(network, lp))
            override fun onLost(network: Network) = emit(NetworkCallbackEvent.AnyNetworkLost(network))
        })
    }
}
```

The callback manager only normalizes event payloads; `AndroidNetworkDataSource` owns the `Network` runtime map, snapshots, and mapping. If the "any network" request and transport callbacks produce duplicate events for the same network, `onAvailable` must be idempotent by `Network` identity; capability/link updates merge by whichever event is newest (include a monotonic local sequence in internal state). Verify callback request semantics on API 29–36; if `removeCapability(NOT_VPN)` yields unexpected duplicates/noise, keep it (needed for VPN visibility) and filter carefully rather than adding broad unspecified requests. Keep callback count small and fixed; do not register new callbacks per screen or per test.

#### 5.10.2 Bound TCP probe

```kotlin
class AndroidTcpProbe @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
    private val classifier: SocketFailureClassifier,
    private val clock: MonotonicClock,
) {
    suspend fun probe(network: Network?, dest: InetAddress, port: Int, timeoutMs: Int): TcpProbeResult = withContext(io) {
        // Caller guarantees dest is a literal IPv4 Inet4Address and port in 1..65535.
        val socket = Socket()
        val start = clock.elapsedMs()
        var phase = Phase.BIND
        try {
            if (network != null) {
                network.bindSocket(socket) // alias java.net.Network as needed to avoid import clash with android.net.Network
            }
            phase = Phase.CONNECT
            socket.soTimeout = timeoutMs
            socket.connect(InetSocketAddress(dest, port), timeoutMs)
            TcpProbeResult.Success(
                durationMs = clock.elapsedMs() - start,
                localAddress = socket.localSocketAddress?.toString().orEmpty(),
            )
        } catch (e: Exception) {
            // Catch Exception, not only IOException: bindSocket can throw SecurityException/IllegalArgumentException.
            TcpProbeResult.Failure(
                durationMs = clock.elapsedMs() - start,
                error = classifier.classify(e, phase = phase, boundToNetwork = network != null),
                rawDetail = "${e.javaClass.simpleName}: ${e.message.orEmpty()}",
            )
        } finally {
            runCatching { socket.close() }
        }
    }
    private enum class Phase { BIND, CONNECT }
}
```

Notes: use a literal `Inet4Address` created from the four validated octets (`InetAddress.getByAddress(byteArrayOf(...))`), never `InetAddress.getByName(hostname)` for target resolution; set both connect timeout and `soTimeout`; capture local address only after success (or from `socket.localSocketAddress` after bind if useful for bind diagnostics); do not reuse sockets; cancellation should close the socket (wrap blocking call in `runInterruptible` or close via `invokeOnCancellation`/structured cleanup; a 2 s timeout bounds the coroutine). The unbound control uses the same function with `network = null`.

#### 5.10.3 Adaptive navigation shell

```kotlin
@Composable
fun LocalFlowApp(navController: NavHostController = rememberNavController()) {
    LocalFlowTheme {
        val windowSizeClass = currentWindowAdaptiveInfo().windowSizeClass
        val width = windowSizeClass.windowWidthSizeClass
        val snackbarHostState = remember { SnackbarHostState() }
        when (width) {
            WindowWidthSizeClass.COMPACT -> Scaffold(
                containerColor = LfPalette.bg,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                bottomBar = { LfCompactBottomBar(navController) }, // Dashboard, IP Rules, App Selection, Network, Diagnostics
            ) { padding -> LocalFlowNavHost(navController, Modifier.padding(padding), snackbarHostState, SettingsAccess.TopBarGear) }
            WindowWidthSizeClass.MEDIUM -> Row(Modifier.fillMaxSize().background(LfPalette.bg)) {
                LfNavigationRail(navController) // five items + Settings bottom item
                Scaffold(containerColor = LfPalette.bg, snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                    LocalFlowNavHost(navController, Modifier.padding(padding), snackbarHostState, SettingsAccess.TopBarGear)
                }
            }
            else -> Row(Modifier.fillMaxSize().background(LfPalette.bg)) {
                LfExpandedDrawer(navController) // all 7 destinations: Dashboard, IP Rules, App Selection, Network Adapters, VPN Detection, Diagnostics, Settings
                Scaffold(containerColor = LfPalette.bg, snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
                    LocalFlowNavHost(navController, Modifier.padding(padding), snackbarHostState, SettingsAccess.ExpandedDrawer)
                }
            }
        }
    }
}
```

This is illustrative; use the current Material 3 adaptive/window APIs for `currentWindowAdaptiveInfo()`/`WindowWidthSizeClass` and ensure `Scaffold`/top bars consume system-bar insets (avoid double-padding). Bottom navigation content descriptions and selected semantics are configured in `LfCompactBottomBar`; the Network hub route owns its own `PrimaryTabRow` so compact back-stack returns to the last selected tab. Navigation routes are type-safe objects; all seven destination names remain string resources matching Windows terminology.

### 5.11 Risks and mitigations

| Risk | Impact | Mitigation / decision |
|---|---|---|
| Product/marketing expects Android to bypass a third-party VPN like Windows | User trust loss, misleading claims, refunds/reviews | Put the third-party limitation in onboarding, Dashboard banner, IP Rules/VPN Detection/App Selection copy and About; ship Monitor Mode honestly; never call diagnostics “bypass.” Phase 0/4 explicitly resolve positioning. |
| No suitable upstream tunnel engine chosen / VPN Mode scope creep | Schedule/security risk; drop-only TUN temptation | Phase 4 go/no-go gate; ship Monitor-only 1.0 if no upstream decision; do not implement a fake VPN. If chosen, threat model, license review, 16 KB check, crypto from maintained library only. |
| `excludeRoute` semantics or lockdown differ from expectations | False `ROUTE_APPLIED` claims or broken LAN access | Phase 0/7 harness proof; feature-gate API 33+, disable IP-exclusion enforcement claims if unverified; surface lockdown as `BLOCKED_OR_FAILED`; fall back to watch-only. |
| VPN-transport callbacks not visible when LocalFlow is excluded from a VPN / OEM differences | Miss third-party VPN detection | Two-signal detection (VPN-capable request + default transport fallback) + own runtime; spike on API 29–36/OEMs; UI wording “Not detected/Transport not observed” rather than absolute “No VPN installed.” |
| FGS type/permission rejected or Play review delays | VPN Mode cannot ship/launch reliably | Prototype `systemExempted` vs `specialUse` early; handle start exceptions; Play Console FGS declaration; if unavailable, Monitor Mode unaffected. |
| Process death/OEM battery killers | Lost monitoring/alerts/upstream session | Accept and design for it: no persisted connected state, WorkManager periodic checks, foreground VPN service for active tunnel, battery-settings guidance, recovery on next user/system start; don't promise always-on without system always-on support. |
| TUN/policy re-establishment races or failed establish | Brief outages or stale policy claims | Single serialized service command loop; compile new plan before touching service; establish new interface before closing old; if establish fails keep old and report; UI disables duplicate connects; test concurrent events. |
| Upstream-down packet leak | Security failure of LocalFlow VPN Mode | Fail-closed drop/no-forward in TUN path; harness proof with tunneled test app; if upstream engine cannot guarantee no fallback/leak, do not ship VPN Mode with it. |
| IPv6/DNS leaks or breakage | Tunneled apps reach internet/LAN outside VPN or lose connectivity | Explicit IPv4-first fail-closed IPv6 (no `allowFamily(AF_INET6)` unless tunnel supports IPv6), upstream DNS config/tests, document private DNS/DoH; harness with IPv6-capable networks. |
| Package visibility limits or Play rejects `QUERY_ALL_PACKAGES` | Missing apps in App Selection | Launcher `<queries>` default; optional `QUERY_ALL_PACKAGES` only if approved; honest list caption; no manual path hacks. |
| Monitor Mode feels empty/“does nothing” | Low engagement | Make mode meaning obvious; emphasize diagnostics + underlying network tests + watch lists; surface VPN-client split-tunneling guidance; keep Add IP/App policies useful as planned config. |
| UI drifts from Windows brand | Product identity split | Shared tokens from §2, reuse screenshots/golden tests, same labels/status badges, review against Windows reference assets; no Material dynamic color, no off-brand gradients. |
| Local Network Protection enforcement changes LAN diagnostics | Future diagnostics failures | Track Android docs; add Nearby devices rationale/permission flow when required; test compat flag; never assume LAN sockets remain unrestricted. |
| Over-permissioning/privacy concerns | Play review/user trust | Minimal permission set; no location/telephony/Battery exemption; no SSID/MAC; redact logs/exports; disable backup or exclude sensitive data. |
| Scope creep from “Windows parity” into firewall/root/enterprise features | Security risk, schedule risk | This blueprint's non-goals are firm: no root/shell/hidden APIs, no per-app firewall outside own VPN, no third-party VPN control, no Device Owner features, no LocalSend discovery. Revisit only via explicit new product decision. |

### 5.12 Definition of done and handover checklist for a coding agent

**Before writing code**

- [ ] Read this whole guide and the Windows backend reference (`BACKEND_AND_NETWORKING.md`) for product vocabulary/status honesty.
- [ ] Get explicit answers (or recorded “default used” decisions) for §6 unresolved questions, especially upstream VPN choice, distribution/package, minSdk, tunnel scope, and whether LocalFlow VPN Mode ships in the target release.
- [ ] Confirm package/application ID, app name, versionName/versionCode, signing/CI, and brand asset ownership (logo/icon) with product; do not reuse Windows Segoe/Consolas font files.
- [ ] Create ADRs for: SDK/minSdk, Monitor-only vs VPN path, FGS type, network observation design, storage/bundle schema, and test harness.

**Engineering completion criteria**

- [ ] Gradle project builds debug/release with Kotlin/Java 17, `compileSdk/targetSdk 36`, R8 rules, 16 KB compatibility check (if native libs added), and no unresolved lint errors for API guards.
- [ ] Design system implements exact palette/tokens, LocalFlow logo/adaptive icon, shared typography hierarchy, reusable components, and all seven screens in compact/medium/expanded layouts with edge-to-edge/insets/predictive back.
- [ ] All visible product terms/status badges/policy labels match §4.5; no Windows-only fake controls (tray, Start with Windows, Elevated mode, provider signatures, fake running counts, fake interface metrics) appear on Android.
- [ ] Monitor Mode is fully functional without any `VpnService` start: network observation, VPN detection with limitations, adapters, Dashboard, IP Rules watch statuses, App Selection config statuses/catalog/baselines, Diagnostics bound TCP, Settings, logs, export/import, WorkManager notifications.
- [ ] Every screen has loading/empty/error/offline/third-party-VPN/LocalFlow-VPN state handling and honest details; no success token without the evidence defined in §3.12; no blocking network/DB on main thread.
- [ ] Persistence: Room/DataStore schema exported, migrations tested, bundle codec handles round-trip/unknown fields/limits/Windows-origin import/skip summary, no secrets/runtime status stored or exported; backup/privacy rules set.
- [ ] Tests: pure unit truth tables (IP validation, compiler, status classifier, diagnostics classifier, bundle/settings, alert decider), Room/DataStore/Robolectric, Compose semantics/screenshots/adaptive/accessibility/font scale, device matrix; all critical paths covered; CI runs required suites.
- [ ] If LocalFlow VPN Mode ships: real encrypted upstream integrated and reviewed; FGS/consent/notification/onRevoke/process-death/policy-rebuild/upstream-down fail-closed behavior verified on API 29–36 and OEMs; harness proof for THROUGH_VPN/DEFAULT tunnel, WI-FI_ONLY bypass, IP-rule exclusion (if claimed), lockdown behavior, no leaks; IPv6/DNS decisions implemented and documented; always-on metadata reflects actual support.
- [ ] Security audit: no root/shell/hidden APIs in production, minimal permissions, PendingIntents immutable, components exported only as required/protected, no secrets/payloads in logs/history/export, dependency/upstream licenses and CVEs reviewed, Play FGS/VPN/data-safety declarations ready if Play-distributed.
- [ ] Release/readme/support docs updated with actual behavior, limitations, supported Android versions/OEM notes, and whether VPN Mode is included; final build tested from a clean machine via CI.

**Explicit non-goals / do-not-ship list**

- Do not claim Android bypasses an active third-party VPN or can change its routing/app list/kill switch.
- Do not ship a VPN Mode TUN without a real upstream (no drop-only/plaintext “VPN”).
- Do not call `allowBypass()` or mix `addAllowedApplication`/`addDisallowedApplication`; do not exclude only own app accidentally in allowlist mode (own app must not be in allowed list).
- Do not use root, `su`, `iptables`/`ndc`, shell commands, hidden/non-SDK APIs, accessibility abuse, or device-owner/enterprise features in the ordinary app.
- Do not probe ICMP via `InetAddress.isReachable` and present it as authoritative; do not turn UDP send success into reachability success.
- Do not show Windows provider-signature/process lists, fabricate running counts, adapter indices, next hops, or `CONNECTIVITY_VERIFIED`/`ROUTE_APPLIED` statuses without the actual Android evidence.
- Do not persist runtime VPN status/route state as truth; do not enable always-on/lockdown programmatically; do not request location/telephony/battery exemptions for MVP.
- Do not bundle Windows proprietary fonts or copy marketing assets without ownership confirmation; use the generated/brand vector mark and licensed/open fonts approved by product.

---

## 6. Unresolved technical questions and product decisions

The following are **not decided by this blueprint** and must be answered explicitly before the relevant phase. For each, a default is suggested only to allow work to proceed without inventing a hidden product decision. If the team does not answer a question, use the default and record it in an ADR.

| # | Unresolved question | Why it matters | What this blueprint fixes vs leaves open | Suggested default if unanswered | Decide by |
|---|---|---|---|---|---|
| Q1 | **Will LocalFlow Android include its own upstream VPN tunnel?** If yes, which protocol/library/gateway (e.g., a maintained userspace WireGuard implementation, another vetted VPN protocol, or no VPN at all)? Who operates/provisions the endpoint, and what is the account/key model? | It determines whether LocalFlow VPN Mode exists at all, the app's security obligations, Play/VPN positioning, code/licensing, native 16 KB constraints, battery, and much of the roadmap. Windows LocalFlow is not a VPN; adding one is major scope. | Fixed: no drop-only TUN, no hand-rolled crypto, Monitor Mode is default/first release, upstream abstraction and policy compiler. Open: protocol, library, endpoint, auth/provisioning, key storage, business model. | Ship Monitor Mode only; keep LocalFlow VPN Mode disabled behind a false feature flag until a real upstream is selected/approved. | Phase 0 / Phase 4 go-no-go |
| Q2 | **Distribution and identity:** Google Play, enterprise/MDM, or sideload only? Final application ID/domain (is `com.localflow.android` owned/available?), signing/Play App Signing, privacy policy URL, support contact, app title (“LocalFlow” vs “LocalFlow VPN”?) | Play restrictions affect `QUERY_ALL_PACKAGES`, FGS declaration (`systemExempted`/`specialUse`), VPN app policy, data-safety form, pre-launch reports, and package visibility; sideload can simplify some visibility choices but not core platform limits. | Fixed: product name/identity, package placeholder, privacy-by-design no accounts/analytics, launcher `<queries>` default. Open: distribution, final ID, legal/store assets, support contacts. | Sideload/internal first, then Play with launcher `<queries>`; verify final package/domain before writing signing config or Play assets. | Phase 0 |
| Q3 | **Minimum SDK:** keep `minSdk 29` (Android 10) with API-33-gated IP-exclusion enforcement, or raise to `minSdk 33` (Android 13) to simplify/ensure `excludeRoute` everywhere? | `excludeRoute`/`addRoute(IpPrefix)` exist only on API 33+; older devices force unsupported branches and UI warnings. API 29 gives broader reach and modern callback APIs. | Fixed: target/compile 36; minSdk 29 recommended; API guards mandatory. Open: final minSdk, especially if LocalFlow VPN Mode is a launch headline. | `minSdk 29`, gate IP exclusions in VPN Mode to API 33+, show explicit unsupported statuses on 29–32; revisit if VPN Mode with IP exclusions is the primary release feature. | Phase 0 |
| Q4 | **Tunnel scope semantics/default:** should LocalFlow VPN use `ALL_EXCEPT_WI_FI_ONLY` (disallowed list; DEFAULT+THROUGH tunnel, WI-FI_ONLY bypasses), `ONLY_THROUGH_VPN` (allowlist; only THROUGH apps tunnel, DEFAULT behaves like WI-FI_ONLY), or both? | Allowed and disallowed lists cannot be mixed; this choice determines what DEFAULT means, whether THROUGH VPN apps uniquely tunnel, whether zero allowed apps is possible, and complexity of UI/copy. It is central to product identity. | Fixed: compiler supports the chosen scope as a single enum, never mixes; recommended default is disallowed; allowlist design documented if product wants it. Open: which scopes ship, default. | Ship **only** `ALL_EXCEPT_WI_FI_ONLY` in first VPN release; keep enum/compiler ready for allowlist but hide the setting until product explicitly requests it. | Phase 4 / before Phase 6 |
| Q5 | **Always-on VPN, lockdown, and fail-closed expectations:** should LocalFlow VPN support Android always-on VPN (`SUPPORTS_ALWAYS_ON=true`, handling system starts, disconnect UI behavior, persistent profile)? How should UX explain that stopping VPN restores app networking (not per-app fail-closed)? Should `autoRecovery` keep the service/TUN alive in blocked state when upstream is down, or stop the VPN? | Always-on changes service lifecycle, notification, UI, boot behavior, and testing. Lockdown blocks disallowed/excluded traffic; the product must explain it rather than fight it. Keeping a blocked TUN alive may confuse users but prevents fail-open traffic; stopping the service restores normal networking for tunneled apps (fail-open after the VPN is gone). | Fixed: always-on optional metadata starts `false`; lockdown reported/warned; fail-closed only while service active; no auto-enable of always-on/lockdown. Open: support always-on, blocked-state persistence policy, user-facing disconnect behavior. | Do **not** advertise always-on in first VPN release (`SUPPORTS_ALWAYS_ON=false`); when upstream is lost while user-connected, stay in `BLOCKED_NO_UPSTREAM` with retry per `autoRecovery` and a prominent notification/action to disconnect; document that stopping VPN restores networking. | Phase 4/5, revisit Phase 8 |
| Q6 | **`excludeRoute` behavior and proof of IP exclusion:** on real API 33+ devices, does `addRoute(0.0.0.0/0)` + `excludeRoute(dest/32)` make traffic from a tunneled app leave via the underlying network, including Wi-Fi/cellular handover, disallowed apps present, and system lockdown off? How can LocalFlow prove another app's path for `CONNECTIVITY_VERIFIED`/true `ROUTE_VERIFIED` (test harness, TUN observation, packet counters, none)? | Without proof, LocalFlow must not claim IP rules are enforced or verified; `excludeRoute` is the only public per-destination mechanism, and lockdown may defeat it. | Fixed: API 33+ intended mechanism; harness proof plan; statuses capped at `ROUTE_APPLIED` without proof; API<33 unsupported. Open: measured result, proof mechanism, whether to expose IP-rule enforcement in VPN Mode at all. | Ship IP rules in VPN Mode as `ROUTE_APPLIED` only after harness proof; otherwise keep IP rules watch-only even in VPN Mode and explain that LocalFlow VPN currently enforces app scope only. Never assign `CONNECTIVITY_VERIFIED` to rules without a verified per-app path proof. | Phase 0 spike / Phase 7 |
| Q7 | **VPN observation under per-app exclusion:** do VPN-transport callbacks / default-network capabilities reliably reveal a third-party VPN when LocalFlow's UID is disallowed from that VPN or under lockdown on API 29–36 and OEMs? Does `removeCapability(NOT_VPN)` callback produce stable, non-duplicative events? | It affects third-party VPN detection accuracy, Dashboard status, diagnostics warnings, and whether `vpnActive` is known while LocalFlow is excluded. | Fixed: three-signal detector design, fallback copy, no provider/owner guessing, validation spike. Open: exact callback set/API quirks and fallback UI wording after measurements. | Implement three-signal detector; if VPN callbacks are unreliable for excluded UIDs, rely on default transport + own runtime and state “Third-party VPN may be active; Android did not report it to LocalFlow for this app” when diagnostics see contradictory evidence. Never overclaim. | Phase 0/2 |
| Q8 | **IPv6 in LocalFlow VPN:** will the upstream carry IPv6? Should IPv4-only builds block IPv6 for tunneled apps (fail-closed) or allow it to fall through (leak risk)? Are IPv6 IP rules/exclusions in scope? | Android's `allowFamily`/unconfigured-family behavior can create leaks or break apps; Windows LocalFlow is IPv4-only for routing. Supporting IPv6 adds TUN/routes/DNS/upstream/testing scope. | Fixed: IPv6 observation in UI; IP rules/diagnostics IPv4-only v1; fail-closed default for tunneled apps when upstream lacks IPv6 (no `allowFamily(AF_INET6)`). Open: upstream IPv6 support, any IPv6 rules, product copy. | IPv4-only tunnel; do not add IPv6 TUN config or `allowFamily(AF_INET6)` for tunneled apps; label VPN Mode IPv4-only; revisit after core VPN stability. | Phase 4/7 |
| Q9 | **DNS behavior in LocalFlow VPN Mode:** which DNS servers does the upstream push? If none are added, does DNS use underlying/default resolvers in a way that leaks or breaks? How do Private DNS (DoT strict/opportunistic), DoH in apps, captive portals, and split-DNS/corporate domains behave? Is DNS-related UI/diagnostics needed beyond showing current resolver state? | Incorrect DNS handling can leak queries, break internet resolution for tunneled apps, or make LAN names fail. Android Private DNS/DoH bypasses naive DNS assumptions. | Fixed: no DNS policy/blocklists v1; Monitor shows `LinkProperties` DNS/private DNS state; diagnostics never resolve hostnames; VPN Mode uses validated upstream DNS if profile provides it; behavior otherwise must be tested/documented. Open: upstream DNS config, what UI copy if no DNS servers, whether to expose DNS diagnostics. | Require upstream profile to supply validated DNS servers for full tunnel; if none, document system default behavior and test before enabling; keep all VPN Mode UI copy stating IP rules do not control DNS names. No DoH interception. | Phase 5/7 |
| Q10 | **Foreground service type:** `systemExempted` (official VPN category, permission `FOREGROUND_SERVICE_SYSTEM_EXEMPTED`) vs `specialUse` with subtype `vpn` (`FOREGROUND_SERVICE_SPECIAL_USE`, Play review)? Does `startForeground` with the chosen type/permission succeed for a freshly consented `VpnService` on Android 14–16 and OEMs, including system always-on start? | A rejected FGS type crashes or prevents VPN startup; the wrong choice can delay Play approval or violate policy. | Fixed: VPN FGS only for active LocalFlow VPN service; `startForeground` immediate; exception handling; prototype plan. Open: final type/permission, Play declaration wording, OEM exceptions. | Prototype both in Phase 0; prefer `systemExempted` if accepted with `VpnService.prepare` consent on target devices, otherwise use `specialUse` with Play-approved subtype and clear VPN justification. Do not ship VPN Mode until one is verified and declared. | Phase 0 / Phase 5 |
| Q11 | **Android 16 Local Network Protection adoption:** what exact permission/runtime flow and enforcement timeline will apply to LAN diagnostics and any local sockets on the target release/Play track? | Future enforcement could block outgoing TCP/UDP to private/link-local LAN addresses without Nearby devices permission; diagnostics and user expectations would change. | Fixed: no location/Wi-Fi permissions for MVP; track official docs, test compat flag when available, add rationale/permission flow as required. Open: timing, permission name/flow for target devices, UX disclosure. | Implement Monitor Mode without extra LAN permission now; before Play rollout, re-check current LNP enforcement guidance and add the documented Nearby devices permission + rationale if LAN diagnostics are gated, keeping internet probes independent. | Phase 0 monitor + Phase 8 release re-check |
| Q12 | **Background cadence, notification dedupe, and activity/history persistence:** default `backgroundCheckMinutes` (off vs 15/30/60/360), what constitutes a backend “failure” worth notifying in Monitor Mode (missing package/baseline warnings vs probe failures if background probes are opt-in), how to dedupe across process restarts, whether Activity/Diagnostics history persist in Room or stay in memory? | WorkManager is inexact; too-frequent checks drain battery; noisy notifications hurt trust; persistence affects privacy/DB schema and tests. | Fixed: WorkManager best-effort, foreground poll separate, alert decider pure with DataStore fingerprint, history optional/bounded/excluded from export, logs local. Open: defaults, exact notify rules, whether background target probes are offered at all. | Default `backgroundCheckMinutes=30` (user can turn off). The background worker performs a lightweight snapshot without making enforcement claims and alerts only on configured package/policy state changes (e.g., a managed package becomes missing or needs review), not on network reachability probes in v1. Persist Activity in memory only; optional diagnostics history ≤50 reports, off by default. | Phase 2/3 |
| Q13 | **Package baseline strength:** is `(versionCode, lastUpdateTime, versionName)` enough, or should a signing certificate digest be recorded? If digest is added, how to handle Play App Signing key rotation/reinstall/enterprise variants and avoid false alarms? | Current baseline is a review flag, not attestation; app updates naturally change it. Digest adds security signal but complicates key rotation/package source changes. | Fixed: v1 baseline versionCode/versionName/lastUpdateTime + CHANGED warning + explicit Approve; missing package blocks; no automatic baseline update. Open: signing digest inclusion/semantics and whether changed packages should be temporarily removed from VPN scope. | v1: no signing digest; keep version/update baseline + review/Approve; package remains in VPN scope under same package name while warning; revisit digest only with a clear key-rotation design. | Phase 3 |
| Q14 | **Cross-platform bundle schema:** keep `version: 1` with platform-specific `appRules` shapes (`path` vs `packageName`) and shared settings keys as described, or introduce a new versioned schema with explicit target kinds? Should Android export include Windows-compatible settings keys, and should import of Windows appRules with `.exe` paths be skipped with a summary (not mapped)? | Determines export/import compatibility promises, Windows backward compatibility, fixtures, and user expectations when moving configs between Windows and Android. | Fixed proposal: Android emits shared settings keys + Android-specific keys (Windows ignores unknowns), imports settings/IP rules, explicitly skips Windows appRules (no `.exe`→package mapping), never fabricates paths; Android bundle imported into Windows drops Android appRules. Open: whether product wants a formal schema v2 / shared library for cross-platform app policies. | Use the documented `version:1` flexible bundle with clear export/import summary and release notes; do not claim app policies transfer between platforms; plan schema v2 only if cross-platform policy transfer becomes a real requirement. | Phase 1/3 |
| Q15 | **Brand assets, fonts, localization, and final naming:** confirm ownership/license of Windows logo/icon (generated assets look original), whether any custom licensed font will replace system sans, which locales to ship, and whether “LocalFlow VPN” branding is needed if VPN Mode ships. | Segoe UI/Consolas cannot be bundled; brand/legal review protects identity; localization affects strings/plurals/accessibility; VPN naming affects positioning/Play. | Fixed: vector recreation of the generated gradient/logo mark and exact palette/terminology; system sans + monospace; English strings in resources; no third-party font binaries. Open: legal sign-off, optional licensed font, locale roadmap, VPN sub-brand. | Use generated/brand vector assets and system sans/monospace; English only for 1.0; keep product name “LocalFlow” with Mode labels rather than a separate VPN brand. | Phase 0/1 |
| Q16 | **Upstream credential storage and provisioning (only if VPN Mode ships):** manual key/config import, QR code, account login, MDM-managed config? Which Android Keystore-backed storage/library, biometric/backup policy, key rotation, multi-profile behavior? | Credentials are high-risk secrets; wrong storage (plain Room/logs/export/backup) is a security defect. Scope depends heavily on upstream choice/business model. | Fixed: no upstream secrets in exported bundle/logs/history/plaintext Room; key material in Android Keystore-backed secure storage; no accounts hard-coded; docs redacted. Open: onboarding/provisioning UX, secure storage implementation/library, multi-profile support. | Manual import of a profile file/config with keys stored only in Keystore-backed encrypted storage and excluded from backup/export; no account backend until product defines one; security review before release. | Phase 4/5 before VPN beta |
| Q17 | **Optional Android-only enhancements not in v1:** Wi-Fi SSID/name via permission, per-app “recently used” via Usage Access, background reachability probes, homescreen widget/Quick Settings tile for VPN toggle, Android TV/desktop layouts, Wear OS | Each adds permission/privacy/UI/Play scope and maintenance; none is required for feature parity blueprint. | Fixed: omitted from v1 scope; no location/Usage Access/telephony permissions; no Quick Settings tile required. Open: backlog candidates only. | Defer all; revisit with user research after Monitor Mode release. A Quick Settings tile for connecting LocalFlow VPN can be evaluated later only if VPN Mode ships and must still trigger the system consent flow when needed. | Post-1.0 backlog |

---

## Appendix A. Android platform references used

- VpnService API reference — https://developer.android.com/reference/android/net/VpnService
- VpnService.Builder API reference — https://developer.android.com/reference/android/net/VpnService.Builder
- Android VPN developer guide (service lifecycle, per-app VPN, allowBypass, always-on) — https://developer.android.com/develop/connectivity/vpn
- NetworkCapabilities API reference — https://developer.android.com/reference/android/net/NetworkCapabilities
- LinkProperties API reference — https://developer.android.com/reference/android/net/LinkProperties
- ConnectivityManager API reference — https://developer.android.com/reference/android/net/ConnectivityManager
- WifiInfo API reference — https://developer.android.com/reference/android/net/wifi/WifiInfo
- Android 16 behavior changes (targeting API 36) — https://developer.android.com/about/versions/16/behavior-changes-16
- Android 15 behavior changes (edge-to-edge, FGS timeouts, etc.) — https://developer.android.com/about/versions/15/behavior-changes-15
- Foreground service types — https://developer.android.com/develop/background-work/services/fgs/service-types
- Foreground service timeouts — https://developer.android.com/develop/background-work/services/fgs/timeout
- 16 KB page-size support — https://developer.android.com/guide/practices/page-sizes
- Package visibility / `<queries>` — https://developer.android.com/guide/topics/manifest/queries-element and https://developer.android.com/training/package-visibility/use-cases
- Android 16 Local Network Protection section in behavior-changes-16 (opt-in/future enforcement; verify current status in official docs before release)

## Appendix B. Shared product constants quick reference

- **Policies:** IP `BYPASS_VPN` (“BYPASS VPN”), IP `THROUGH_VPN` (“THROUGH VPN · PLANNED”), App `THROUGH_VPN` (“THROUGH VPN”), App `WI-FI_ONLY` (“WI-FI ONLY (BYPASS VPN)”, short badge “WI-FI ONLY (BYPASS)”), App `DEFAULT` (“DEFAULT”).
- **Statuses:** `DISABLED`, `CONFIGURED`, `ROUTE_APPLIED`, `ROUTE_VERIFIED` (model/reserved), `CONNECTIVITY_VERIFIED`, `BLOCKED_OR_FAILED`, `PLANNED`.
- **Source-aligned core colors:** bg `#0B0E14`, sidebar `#0D1119`, surface `#111722`, surfaceAlt `#171F2E`, hover `#1D2739`, border `#222D40`, borderSoft `#1A2333`, input `#0E131D`, text `#E8ECF4`, muted `#8B96A9`, faint `#647085`, primary `#5B8DEF`, primaryDeep `#3B6FE0`, cyan `#22D3EE`, purple `#A78BFA`, success `#34D399`, warning `#FBBF24`, danger `#F87171`, success tint `#102A22`, cyan tint `#0F262D`, warning tint `#2B2211`, primary tint `#15223A`, danger tint `#2D181A`, purple tint `#221C38`, gray tint `#1A202C`; app icon gradient `#4F8CFF` → `#22D3EE` with dark glyph.
- **Navigation names:** Dashboard, IP Rules, App Selection, Network Adapters, VPN Detection, Diagnostics, Settings. Compact Android navigation groups Network Adapters + VPN Detection under a **Network** tab hub and exposes Settings via top-bar gear; expanded uses all seven names.

## Appendix C. Brief requirement → document map

| Brief requirement | Where covered |
|---|---|
| Windows architecture/backend, VPN detection, Wi-Fi/physical adapters, bypass/direct LAN, IP exclusions/routing, per-app routing, APIs/permissions/dependencies, DNS/IPv4/IPv6/TCP/UDP, monitoring/recovery, persistence, errors/diagnostics/limitations/security, source map | `BACKEND_AND_NETWORKING.md` §§1–17 (all sections) |
| A. Android technology stack (Kotlin, Java interop, Android Studio/SDK, MVVM, libraries/APIs/dependencies/project structure, modern devices incl. Android 16) | `ANDROID_DEVELOPMENT_GUIDE.md` §1.1–1.6, §5.1–5.3, §3.9–3.10 |
| B. Android frontend/UI identity, design tokens/components/navigation, seven screens, frontend/backend communication | §2.1–2.9 (screens §2.6.1–2.6.7) |
| C. Android networking backend: VPN detection, Wi-Fi/mobile interfaces, VpnService, VPN bypass/per-app routing, app selection, DNS/IPv4/IPv6/TCP/UDP, permissions/FGS/battery, Android 16, lifecycle/network monitoring, persistence, error/diagnostics | §3.1–3.12 |
| D. Windows-to-Android feature mapping with reproducibility, different implementation, root/privileged/special permissions, restrictions (esp. third-party VPN control) | §4.1–4.5, especially §4.2 and §4.3 |
| E. Android architecture/implementation plan: modules, Kotlin classes, networking service architecture, data models/config format, frontend/backend comms, VPN lifecycle, app discovery/selection, testing, phases, diagrams/examples | §5.1–5.12, §2.9, §1.4, §5.10 |
| Documentation requirements: actual Windows implementation, status labels, accurate Android differences, source paths/functions, independent usefulness, implementation detail, unresolved questions, product identity | Windows reference throughout with status vocabulary/source map/verification gaps; this guide status callouts/source alignment, §6 unresolved questions, §4.5 terminology dictionary, §5.12 handover checklist |
| Product identity requirement (branding, feature names, philosophy, palette, dashboard/status language, native tech/interface, no forced Windows architecture) | §2.1–2.9, §4.5, §0.1; Windows `internal/ui/theme.go`, `widgets.go`, `icons.go`, `app.go`, `tools/genicon/main.go` |
| Execution restrictions (no Windows source/config changes, no Android implementation started, exactly two Markdown files in `Windows Documentation`) | Operationally respected by this handover: only docs are added; Android work begins only when a separate coding agent starts Phases 0+ using this guide. |

## Appendix D. Handover summary for the next coding agent

You are building a **new** Kotlin Android app in a new repository/project; do not modify the Windows Go project. Start with Phase 0 spikes and answer the §6 questions (especially Q1 upstream VPN, Q2 distribution/package, Q3 minSdk, Q4 scope, Q10 FGS type, Q14 bundle schema, Q16 credentials if VPN). Implement the design system and **Monitor Mode** first: `ConnectivityManager`-based network/VPN observation, seven branded screens, IP Rules watch targets, App Selection policy preferences, real bound-socket TCP diagnostics, local persistence, and honest limitation copy. Do not build a `VpnService` until a real encrypted upstream tunnel is approved and a spike proves the platform behaviors (consent, FGS type, per-app scope, fail-closed no-leak behavior, `excludeRoute` if IP-rule enforcement is claimed). Preserve LocalFlow's exact product vocabulary/statuses/colors and its core promise: **never claim enforcement, routing, provider identity, or verification that the platform and real probes did not actually provide.**







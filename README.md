# LocalFlow Android

**LocalFlow — VPN-Independent Local Network Manager**  
Native Android implementation of the LocalFlow product (`com.localflow.android`, version `1.0.0`, versionCode `1`).

LocalFlow on Android starts with **Monitor Mode** as the safe default: it observes real Android networks and VPN
transports through `ConnectivityManager`, stores IP-rule watch targets and per-application policy preferences, discovers
installed applications through `PackageManager`, and runs real bound-socket TCP diagnostics. Monitor Mode never installs
routes, never changes another application's traffic, and never starts a `VpnService`.

**LocalFlow VPN Mode** is an opt-in mode backed by the official Apache-2.0 WireGuard Android tunnel library
(`com.wireguard.android:tunnel:1.0.20260102`, `GoBackend`). After the user imports and validates a standard WireGuard
profile and explicitly confirms **Connect LocalFlow VPN**, Android's `VpnService.prepare()` consent dialog is shown and
the library establishes a real `wireguard-go` tunnel using its own `GoBackend$VpnService`. Android systems enforces the
interface's single allowed-application **or** disallowed-application list, which LocalFlow compiles from the saved app
policies and tunnel scope. No placeholder, drop-only TUN, root, shell, or hidden API is used. Android permits only one
active VPN per user/profile, so connecting LocalFlow VPN replaces an existing VPN after the system consent dialog;
LocalFlow never silently stops another VPN.

## Documentation

The authoritative specifications live in the repository root and must be read completely before changes:

- [`AGENTS.md`](./AGENTS.md) — project rules and mandatory workflow
- [`ANDROID_DEVELOPMENT_GUIDE.md`](./ANDROID_DEVELOPMENT_GUIDE.md) — Android blueprint and product contract
- [`BACKEND_AND_NETWORKING.md`](./BACKEND_AND_NETWORKING.md) — Windows LocalFlow 1.0.0 implementation reference
- [`docs/REQUIREMENTS_CHECKLIST.md`](./docs/REQUIREMENTS_CHECKLIST.md) — requirement status matrix
- [`docs/adr/`](./docs/adr/) — Architecture Decision Records

`README.md` was not present in the initial repository checkout; this file was added during Phase 0.

## Toolchain

| Item | Value |
|---|---|
| Language | Kotlin `1.9.22` (Java 17 toolchain) |
| UI | Jetpack Compose + Material 3, dark LocalFlow theme, single Activity |
| Build | Gradle Kotlin DSL, version catalog, Gradle wrapper 8.14.3, AGP `8.11.0` |
| SDK | `compileSdk 36`, `targetSdk 36`, `minSdk 29` (Android 10) |
| DI | Hilt |
| Persistence | Room (IP rules, app rules, diagnostic history) + DataStore Preferences (settings) |
| Background | WorkManager periodic best-effort snapshots (no LocalFlow foreground service; the WireGuard library's `VpnService` runs the tunnel without a foreground notification) |
| VPN engine | `com.wireguard.android:tunnel:1.0.20260102` (Apache-2.0), `GoBackend$VpnService`, native `wireguard-go` for arm64-v8a/armeabi-v7a/x86/x86_64 |
| Serialization | Kotlinx Serialization JSON configuration bundle |

Build from the repository root:

```bash
./gradlew test
./gradlew lint
./gradlew assembleDebug
./gradlew assembleRelease
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`  
Release APK (unsigned): `app/build/outputs/apk/release/app-release-unsigned.apk`

### Testing notes

- `./gradlew test` runs the JVM unit tests. `core:data`'s `RepositoryTest` uses Robolectric with
  Room's native SQLite runtime, so on Linux ARM64 (`aarch64`) it requires Robolectric `4.18.1` or
  newer; earlier Robolectric native runtimes ship only Linux x86_64, macOS, and Windows binaries.
- Gradle daemon memory comes from `org.gradle.jvmargs`. Gradle gives
  `$GRADLE_USER_HOME/gradle.properties` (`~/.gradle/gradle.properties`) precedence over this
  project's `gradle.properties`, so a user-level value silently wins. The Kotlin/Compose/KSP
  build needs real metaspace; a 256 MiB limit fails with `OutOfMemoryError: Metaspace`. A safe
  command-line override without editing user config is
  `./gradlew -Dorg.gradle.jvmargs="-Xmx2g -XX:MaxMetaspaceSize=1g -Dfile.encoding=UTF-8" <task>`.

## Module layout

```text
app/                 Application, MainActivity, adaptive LocalFlow shell, Hilt wiring, resources
core/model           Pure Kotlin product models, status classifier, diagnostics evaluator, VpnPolicyCompiler, runtime models
core/common          Pure Kotlin IPv4 validator, IDs, error/result types, time formatting
core/designsystem    LocalFlow palette, typography, shapes, reusable Compose components, logo/icons
core/data            Room database, DataStore settings, repositories, rotating logs, bundle codec
core/domain          LocalFlowEngine contract + default implementation, reconciliation coordinator
network/android      ConnectivityManager data source, PackageManager catalog, bound TCP probe runner
network/vpn          WireGuard engine controller, encrypted profile store, profile validation/config compiler
feature/dashboard    Dashboard screen + ViewModel
feature/rules        IP Rules screen, editor, rule cards
feature/apps         App Selection screen, policy editor, installed-app picker
feature/network      Network hub (Network Adapters + VPN Detection)
feature/diagnostics  Diagnostics form, verdict/report cards, history
feature/settings     Settings, import/export launchers, about
docs/                Requirements checklist and ADRs
```

## Android platform limitations (honest scope)

- An ordinary Android app cannot override a third-party VPN, read its provider/owner, routes, split-tunnel app list, or
  kill-switch state, or force another app outside it. When a VPN transport is observed and LocalFlow does not own it,
  LocalFlow shows **“VPN detected — provider unknown.”** and never guesses a provider.
- LocalFlow VPN Mode is available only after a valid WireGuard profile is saved and explicit user confirmation plus
  Android's `VpnService.prepare()` consent succeed. It adds **no new manifest permission** (the WireGuard library service
  is declared with `BIND_VPN_SERVICE`, `exported=false`); the consent dialog is the system VPN grant. Connecting replaces
  any active VPN, and the library's `VpnService` is not a foreground service, so Android/OEM background limits can stop
  the tunnel process; LocalFlow reports unexpected disconnects rather than claiming the tunnel is up. Android's
  always-on/lockdown flags are read from LocalFlow's own running VPN service (`isAlwaysOn()`/`isLockdownEnabled()`) and
  shown as unobservable when disconnected.
- Per-app VPN inclusion/exclusion (**`THROUGH_VPN` / `BYPASS_VPN`**) is genuinely compiled into one Android interface list
  and enforced by Android for LocalFlow's own tunnel in LocalFlow VPN Mode. In disallowed-list scope LocalFlow adds
  itself plus installed enabled `BYPASS_VPN` apps to the disallowed list (`DEFAULT` and `THROUGH_VPN` are tunneled); in
  allowed-list scope only installed enabled `THROUGH_VPN` apps are allowed and an empty list is fatal (tunnel not
  established). `ENFORCED` in the UI means **membership in the established interface plan**, not packet-capture proof for
  another app, and it is never shown in Monitor Mode, while disconnected, or for a stale plan.
- **Per-app Wi-Fi/cellular transport pinning is NOT supported**: Android has no public API to pin another app to a
  transport, and the WireGuard engine does not expose its tunnel socket/underlying-network selection. `WIFI_ONLY` and
  `MOBILE_DATA_ONLY` remain saved preferences reported as `UNSUPPORTED` (or `BLOCKED` when the requested transport is
  observed unavailable); combined with an enforced VPN policy they report `PARTIALLY_SUPPORTED`.
- Monitor Mode IP rules are stored as watch targets (`CONFIGURED`); they never become `ROUTE_APPLIED` or
  `CONNECTIVITY_VERIFIED`. `THROUGH_VPN` IP rules are reserved and shown as `PLANNED`. Even in LocalFlow VPN Mode the
  selected WireGuard engine has no `excludeRoute()` hook, so IP-rule destination exclusions are **not enforced** by
  LocalFlow VPN and are labeled as configuration-only.
- App policies store two independent preferences per application: network selection (`SYSTEM_DEFAULT`, `WIFI_ONLY`,
  `MOBILE_DATA_ONLY`) and VPN routing (`DEFAULT`, `THROUGH_VPN`, `BYPASS_VPN`). LocalFlow never changes another VPN's
  split tunneling, routes, or kill switch. The evaluator reports `ENFORCED`, `PARTIALLY_SUPPORTED`, `UNSUPPORTED`,
  `BLOCKED`, `CONFIGURED_ONLY`, or `VERIFICATION_REQUIRED` with a reason.
- ICMP echo and gateway control probes are not available to ordinary Android apps; `InetAddress.isReachable()` is not
  used. Diagnostics use real TCP connects on bound sockets. UDP send success never proves delivery. LocalFlow's own
  bound-socket test proves only LocalFlow's socket, never another app's route.
- Package visibility uses a launcher `<queries>` declaration; `QUERY_ALL_PACKAGES` is not requested. Wi-Fi SSID/BSSID/MAC
  and location permissions are not requested.

## Data and privacy

Everything is stored locally in the app's private storage. No accounts, ads, analytics, cloud services, secrets, or
credentials. A saved WireGuard profile (including its private key) is stored encrypted with Android Keystore
AES-256-GCM, is never displayed in plaintext after saving, is never logged or included in diagnostics, and is excluded
from export bundles. Export bundles contain settings, IP rules, and Android app policies only — never runtime status,
logs, diagnostic history, or the tunnel profile. `android:allowBackup="false"`.

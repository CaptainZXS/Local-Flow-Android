# LocalFlow Android

**LocalFlow — VPN-Independent Local Network Manager**  
Native Android implementation of the LocalFlow product (`com.localflow.android`, version `1.0.0`, versionCode `1`).

LocalFlow on Android starts with **Monitor Mode**: it observes real Android networks and VPN transports through
`ConnectivityManager`, stores IP-rule watch targets and per-application policy preferences, discovers installed
applications through `PackageManager`, and runs real bound-socket TCP diagnostics. Monitor Mode never installs routes,
never changes another application's traffic, and never starts a `VpnService`.

LocalFlow VPN Mode is **not available in this build**. Android allows only one active VPN connection per user/profile, and
a real LocalFlow VPN requires a vetted encrypted upstream tunnel that has not been selected or security-reviewed. No
placeholder or drop-only TUN is shipped.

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
| Background | WorkManager periodic best-effort snapshots (no foreground service in Monitor Mode) |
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
  build needs real metaspace; a 256 MiB limit fails with `OutOfMemoryError: Metaspace`.

## Module layout

```text
app/                 Application, MainActivity, adaptive LocalFlow shell, Hilt wiring, resources
core/model           Pure Kotlin product models, wire values, status classifier, diagnostics evaluator
core/common          Pure Kotlin IPv4 validator, IDs, error/result types, time formatting
core/designsystem    LocalFlow palette, typography, shapes, reusable Compose components, logo/icons
core/data            Room database, DataStore settings, repositories, rotating logs, bundle codec
core/domain          LocalFlowEngine contract + default implementation, reconciliation coordinator
network/android      ConnectivityManager data source, PackageManager catalog, bound TCP probe runner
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
  kill-switch state, or force another app outside it. LocalFlow detects VPN transport only.
- Connecting LocalFlow's own `VpnService` would deactivate an existing VPN and requires its own encrypted upstream.
  LocalFlow VPN Mode is therefore marked **UNAVAILABLE IN THIS BUILD** and no VPN consent is requested.
- Monitor Mode IP rules are stored as watch targets (`CONFIGURED`); they never become `ROUTE_APPLIED` or
  `CONNECTIVITY_VERIFIED`. `THROUGH_VPN` IP rules are reserved and shown as `PLANNED`.
- App policies are saved preferences (`CONFIGURED`) and are not enforced in Monitor Mode.
- ICMP echo and gateway control probes are not available to ordinary Android apps; `InetAddress.isReachable()` is not
  used. Diagnostics use real TCP connects on bound sockets. UDP send success never proves delivery.
- Package visibility uses a launcher `<queries>` declaration; `QUERY_ALL_PACKAGES` is not requested. Wi-Fi SSID/BSSID/MAC
  and location permissions are not requested.

## Data and privacy

Everything is stored locally in the app's private storage. No accounts, ads, analytics, cloud services, secrets, or
credentials. Export bundles contain settings, IP rules, and Android app policies only — never runtime status, logs, or
secrets. `android:allowBackup="false"`.

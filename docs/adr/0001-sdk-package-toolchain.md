# ADR 0001 — Package, SDK baseline, and toolchain

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** workspace toolchain constraints, Android 16 behavior changes, guide §1.1/§6 Q2/Q3

## Decision

- Application ID / package: `com.localflow.android`
- Product version: `1.0.0`, versionCode `1`
- `compileSdk = 36`, `targetSdk = 36`, `minSdk = 29`
- Java 17 toolchain, Kotlin `1.9.22`, Gradle `8.14.3`, AGP `8.11.0`
- Jetpack Compose with compiler extension `1.5.10` (required for Kotlin 1.9.22)
- Gradle Kotlin DSL + version catalog (`gradle/libs.versions.toml`) + wrapper
- Distribution is not yet fixed; sideload/internal first. No signing credentials are committed.

## Consequences

- API 29 keeps modern `ConnectivityManager`, `VpnService`, notification channel, and `WifiInfo` transport APIs.
- Features newer than API 29 are guarded (`TRANSPORT_USB` API 31+, `LinkProperties.getDhcpServerAddress` API 30+,
  `VpnService.Builder.excludeRoute` API 33+ if VPN Mode is ever approved).
- Android 16 enforces edge-to-edge, predictive back, and ignores orientation restrictions on large screens; the app uses
  Compose insets, Navigation Compose back handling, and window-width responsive layouts without orientation locks.
- Exact package ownership/Play uniqueness is still a product/legal check before publishing.

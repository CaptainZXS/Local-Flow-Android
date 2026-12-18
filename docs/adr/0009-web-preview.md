# ADR 0009 — Browser web preview is a separate demo companion

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** AGENTS §8, task §11

## Decision

- `web-preview/` contains a dependency-free HTML/CSS/JS single-page visual preview of all seven LocalFlow areas.
- It mirrors the native palette, typography, cards, badges, navigation, and screen hierarchy, with **demonstration
  data** explicitly labelled as such.
- It never performs networking, never calls Android APIs, and never claims routing or enforcement.
- It is served by `start-preview.sh` via Python's standard HTTP server bound to `0.0.0.0` on port `4173`
  (`PREVIEW_PORT` overrides). It is not part of the Android APK.
- The native Kotlin application remains the source of truth; the preview is updated when native screens change.

## Consequences

- The developer can inspect screens/navigation in a mobile or desktop browser without a device.
- No web framework, build step, or dependency is added to the Android build.

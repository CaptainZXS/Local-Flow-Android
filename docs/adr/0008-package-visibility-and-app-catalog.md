# ADR 0008 — Package visibility and app catalog

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §3.6.1, §5.7, Q13 default

## Decision

1. Manifest declares a launcher `<queries>` intent (`ACTION_MAIN` + `CATEGORY_LAUNCHER`). `QUERY_ALL_PACKAGES` is not
   requested in this release; the Play-restricted permission is avoided intentionally.
2. Catalog discovery queries launcher activities with `MATCH_ALL` (API 33+ `ResolveInfoFlags`, legacy overload below),
   dedupes by package name, and records label, package, versionName, longVersionCode (`PackageInfoCompat`),
   lastUpdateTime, and system-app flag. Icons load lazily on IO with an in-memory LRU cache and monogram fallback.
3. LocalFlow's own package is excluded from the addable catalog. System apps are hidden by default behind a
   "Show system apps" toggle with a warning caption. There is no manual package/executable path entry.
4. Managed packages absent from the launcher catalog are checked with `PackageManager.getPackageInfo`; if that throws
   `NameNotFoundException`, the rule is marked `MISSING` (`BLOCKED_OR_FAILED` when enabled) in every mode and is never
   auto-deleted. A package visibility reduction can therefore appear as missing; the UI caption explains the visibility
   limit.
5. Baseline review uses `versionCode`, `versionName`, and `lastUpdateTime` (no signing digest in v1). Changed baseline
   shows a warning with **Approve current version**; missing package is blocked. Approval updates the baseline only.
6. A package-change receiver (`ACTION_PACKAGE_ADDED/REMOVED/REPLACED/CHANGED`, scheme `package`, not exported) triggers a
   debounced catalog refresh and reconcile.
7. Running-process counts are never fabricated; the UI omits them.

## Consequences

- Non-launchable apps cannot be discovered unless they were previously managed and remain visible; this limitation is
  stated in the App Selection UI and README.
- No location, usage-access, or broad package permissions are requested.

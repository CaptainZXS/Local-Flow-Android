# ADR 0003 — Dependency injection with Hilt

- **Status:** Accepted
- **Date:** 2026-12-18
- **Decision drivers:** guide §1.3/§5.2 default recommendation; testable engine and ViewModels

## Decision

- Use **Hilt** (`hilt-android`, `hilt-compiler` via KSP 1.9.22-1.0.17, `hilt-navigation-compose`) for dependency
  injection in `:app`, `:core:data`, `:core:domain`, `:network:android`, and feature modules that host
  `@HiltViewModel` ViewModels.
- Bind the `LocalFlowEngine` interface to `DefaultLocalFlowEngine`; bind `NetworkObservationSource`, `AppCatalog`,
  `ProbeRunner`, and `ConfigBundleStore` interfaces to their Android implementations in Hilt modules.
- Provide `@IoDispatcher`, `@DefaultDispatcher`, and an application-scoped coroutine scope via a Hilt module.
- The WorkManager worker does not use `HiltWorkerFactory`; it obtains the application graph from
  `LocalFlowApplication` and delegates to an injected `BackgroundCheckRunner` so a single graph owns all runtime state.

## Consequences

- One application graph owns the single engine, data source registrations, repositories, and log facility.
- JVM unit tests instantiate engines/classifiers directly with fakes; they do not require Hilt or Android.

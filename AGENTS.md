# AGENTS.md — LocalFlow Android

## 1. PROJECT IDENTITY

**Project:** LocalFlow Android  
**Application:** LocalFlow  
**Description:** VPN-Independent Local Network Manager  
**Package:** `com.localflow.android`

LocalFlow is an Android companion to the existing Windows LocalFlow application.

Its purpose is to observe network connectivity, identify VPN and physical network states, manage IP and application policy configurations, and provide network diagnostics.

The Android application must be developed as a genuine native Android application using Kotlin and Jetpack Compose.

The Windows application is a separate project. Never modify, replace, or interfere with the Windows application while working on this repository.

---

# 2. MANDATORY DOCUMENTATION RULES

These rules are mandatory for every agent, every task, every new session, and every significant implementation.

Before doing anything, inspect the repository and read these files completely:

1. `README.md`
2. `ANDROID_DEVELOPMENT_GUIDE.md`
3. `BACKEND_AND_NETWORKING.md`
4. This `AGENTS.md`

**Never skip these documents. Never assume you remember their contents from a previous session.**

### Documentation-first procedure

At the beginning of every task:

1. Locate all four files.
2. Read their complete contents.
3. Understand the architecture, backend, networking requirements, platform limitations, and development conventions.
4. Compare the requested task against the documentation.
5. Identify any conflicts, missing requirements, or outdated instructions.
6. Inspect the existing source code before deciding what to change.

If the documentation and existing implementation disagree:

- Do not silently assume either one is correct.
- Investigate the relevant source code and platform behavior.
- Determine whether the implementation is incorrect, the documentation is outdated, or the behavior is intentionally different.
- Record the finding and explain the discrepancy.
- Update documentation when a verified architectural or behavioral change makes it necessary.

If documentation is missing, stop and report the missing file. Do not invent its contents.

### Documentation is the source of truth

Do not replace documented requirements with assumptions.

Do not introduce a different architecture, networking method, dependency, or product behavior without checking whether it conflicts with the existing documentation.

Before implementing a feature, verify that the feature is consistent with:

- `README.md`
- `ANDROID_DEVELOPMENT_GUIDE.md`
- `BACKEND_AND_NETWORKING.md`
- Existing architecture and implementation.

---

# 3. CORE EXECUTION PRIORITIES

The primary responsibilities of every coding agent are:

1. Investigate before implementing.
2. Understand the existing application and its architecture.
3. Implement correct backend and networking logic.
4. Test the actual implementation repeatedly.
5. Verify that the UI accurately represents backend state.
6. Build a working Debug APK.
7. Maintain an accessible localhost UI preview throughout development.

**A visually attractive interface with fake backend functionality is not an acceptable implementation.**

Backend correctness is more important than superficial UI completion.

Never report a feature as complete just because its screen or button exists.

---

# 4. INVESTIGATION BEFORE IMPLEMENTATION

Before modifying code:

- Inspect the project structure.
- Identify the application entry point.
- Identify all Gradle modules.
- Inspect dependencies and version catalogs.
- Understand navigation and application state management.
- Inspect repositories, data sources, use cases, and ViewModels.
- Inspect Room entities, DAOs, database migrations, and DataStore.
- Inspect Android networking integrations.
- Identify existing tests.
- Identify incomplete implementations and TODOs.
- Check for duplicated or obsolete code.
- Inspect the current Git status.

For existing features, trace the complete execution path:

`UI → ViewModel → Use Case → Repository → Data Source → Android API`

Then trace the results back:

`Android API → Data Source → Repository → ViewModel → UI`

Verify that each layer communicates correctly.

Do not introduce unnecessary architectural complexity. Extend existing patterns when they are appropriate.

Never rewrite an entire module just to implement a small feature.

---

# 5. BACKEND AND NETWORKING REQUIREMENTS

Networking is one of the most important parts of LocalFlow.

Do not treat backend functionality as secondary to UI development.

Every networking feature must be based on real Android APIs and verified behavior.

### Android networking investigation

Use the documented architecture and appropriate Android APIs, including:

- `ConnectivityManager`
- `NetworkCapabilities`
- `LinkProperties`
- `NetworkCallback`
- `Network`
- Android socket APIs
- `PackageManager`
- Kotlin Coroutines and Flow

Investigate lifecycle behavior, permissions, API-level differences, network changes, and error conditions.

### Network observation

Verify that the application correctly observes:

- Wi-Fi connectivity.
- Cellular connectivity.
- Ethernet connectivity when available.
- VPN transport.
- Internet capability.
- Validated connectivity.
- Metered status.
- Available IP addresses.
- DNS servers.
- Available routes.
- MTU when exposed by Android.
- Network transitions and disconnections.

Never display fabricated network information.

Never assume that a VPN application's installation means a VPN connection is active.

### VPN detection

Use actual Android network capabilities.

Verify VPN detection when:

- A VPN connects.
- A VPN disconnects.
- The active network changes.
- Wi-Fi switches to cellular.
- Cellular switches to Wi-Fi.
- The application returns from the background.

Do not claim to identify a VPN provider unless that information is genuinely available and verified.

### IP rules

Implement actual persistent CRUD functionality:

- Add rules.
- Edit rules.
- Delete rules.
- Enable and disable rules.
- Search and filter rules.
- Validate addresses.
- Prevent duplicate entries where appropriate.
- Display accurate rule status.

Do not claim that saving an IP rule changes Android's routing table or bypasses a third-party VPN.

### Application policies

Use Android's `PackageManager` to discover available applications within Android package-visibility restrictions.

Support:

- Application discovery.
- Application name and icon.
- Package name.
- Saved policy.
- Enable and disable.
- Policy editing.
- Search and filtering.
- Persistent storage.

Saved policies in Monitor Mode are configuration preferences. They are not actual per-application VPN enforcement.

### Network diagnostics

Implement real TCP connectivity tests.

Where appropriate, bind sockets to the selected Android `Network` before connecting.

Verify:

- Destination validation.
- Port validation.
- Connection timeout.
- Successful connections.
- Connection refused.
- Unreachable destinations.
- DNS failures where DNS resolution is part of the test.
- Network changes during testing.
- Correct duration measurements.
- Cancellation and lifecycle handling.

Run networking operations off the main thread.

Do not use `InetAddress.isReachable()` as proof of reliable ICMP connectivity.

A successful TCP connection does not prove that every protocol or application can communicate.

### Critical Android platform limitations

An ordinary Android application cannot simply:

- Override another VPN application's routing policy.
- Modify a third-party VPN's routing table.
- Force selected applications outside an existing VPN.
- Change another VPN application's split-tunneling configuration.
- Disable another VPN's kill switch.
- Install Windows-style `/32` bypass routes into another VPN.
- Inspect another VPN application's internal configuration.

Android generally permits only one active VPN service per user/profile.

Starting LocalFlow's own `VpnService` would conflict with an already active VPN.

Therefore:

- Initial development must use Monitor Mode.
- Do not start a VPN service in Monitor Mode.
- Do not request VPN permission unnecessarily.
- Do not implement fake VPN functionality.
- Do not create a drop-only TUN interface and call it a working VPN.
- Do not use root, `su`, hidden APIs, `iptables`, shell routing manipulation, accessibility abuse, or privileged permission workarounds.

A future VPN Mode requires a properly selected, reviewed, and tested upstream tunnel engine.

If a feature cannot be implemented using ordinary Android APIs, explain the limitation honestly and document it.

---

# 6. IMPLEMENTATION AND CODE QUALITY

Follow the project's documented technology stack.

Expected technologies include:

- Kotlin.
- Jetpack Compose.
- Material 3.
- MVVM.
- Coroutines.
- Flow and StateFlow.
- Navigation Compose.
- Room.
- DataStore.
- Hilt or the project's established dependency injection approach.
- Kotlin Serialization.
- Android ConnectivityManager APIs.
- WorkManager where appropriate.

Use the existing project's actual versions and conventions rather than blindly upgrading dependencies.

### Code requirements

- Use clear, maintainable Kotlin.
- Separate UI from business logic.
- Keep Android platform operations out of composables.
- Avoid blocking the main thread.
- Handle exceptions and cancellation.
- Avoid memory leaks and lifecycle mistakes.
- Validate user input.
- Handle empty, loading, success, and error states.
- Use appropriate logging.
- Avoid duplicated business logic.
- Keep persistence and runtime network state separate.
- Add database migrations whenever schema changes require them.
- Do not store passwords, secrets, or sensitive network information in logs.

Do not leave placeholder functions, fake repositories, hardcoded production data, or nonfunctional buttons.

If a feature is intentionally not implemented, label it clearly as planned or unavailable.

---

# 7. UI AND USER EXPERIENCE

The application must look and behave like a polished networking utility.

Do not produce a generic Android demo application.

Maintain the established LocalFlow design language:

- Background: `#0B0E14`
- Sidebar: `#0D1119`
- Surface: `#111722`
- Surface Alt: `#171F2E`
- Border: `#222D40`
- Main Text: `#E8ECF4`
- Muted Text: `#8B96A9`
- Primary Blue: `#5B8DEF`
- Cyan: `#22D3EE`
- Purple: `#A78BFA`
- Success: `#34D399`
- Warning: `#FBBF24`
- Danger: `#F87171`

Maintain consistent spacing, typography, icons, cards, borders, status indicators, dialogs, and navigation.

### Main application areas

The application should provide the documented seven areas:

1. Dashboard
2. IP Rules
3. App Selection
4. Network Adapters
5. VPN Detection
6. Diagnostics
7. Settings

Adapt navigation to screen size.

Test phone portrait, landscape, tablets, foldables, split-screen, and larger font settings where possible.

### UI and backend consistency

Every displayed status must represent actual application state.

Examples:

- Do not display Connected when no network is connected.
- Do not display VPN Active based only on an installed VPN application.
- Do not display Route Applied when a route was only saved as a configuration.
- Do not display successful diagnostics before a real test completes.
- Do not show fake statistics or fabricated network information.

Every button must perform its advertised action.

Every form must validate and persist its data correctly.

Every list must display actual repository data.

---

# 8. MANDATORY LOCALHOST UI PREVIEW

**Always maintain a working browser-based localhost preview so the developer can inspect the application's UI during development.**

This is a mandatory part of the development workflow, not an optional final step.

### Native application versus browser preview

The real application is a native Kotlin and Jetpack Compose Android application.

The browser preview is a separate visual companion used to inspect the interface during development.

Do not pretend that a web preview is the actual Android application.

Do not replace native Android implementation with a web application.

### Preview requirements

Create or maintain a separate directory, preferably:

`web-preview/`

The preview should:

- Match the native LocalFlow interface.
- Include all seven main application areas.
- Support working navigation.
- Include representative dialogs, forms, cards, lists, and status indicators.
- Be responsive to phone and desktop browser sizes.
- Use clearly labelled demo data.
- Provide useful sample interactions.
- Avoid claiming that demo data represents real Android networking.
- Be updated whenever major native screens or UI components change.

Use a lightweight web technology stack. Avoid unnecessary dependencies.

### Development server

1. Inspect the available development environment.
2. Check how the development harness exposes localhost.
3. Choose an available port.
4. Bind the server to `0.0.0.0` when required for harness access.
5. Create a convenient launcher script.
6. Start the preview server.
7. Verify that the page loads successfully.
8. Verify that navigation and interactions work.
9. Keep the server running throughout development whenever the environment permits.

Report the actual preview URL and port.

Never invent a localhost URL or claim the preview works without testing it.

If the server stops, restart it.

If a preview issue occurs, fix it rather than ignoring it.

**After completing each major UI phase, update the preview so the developer can see the latest interface.**

---

# 9. REPEATED TESTING — MANDATORY

Testing is one of the highest-priority responsibilities.

Do not wait until the end of development to test the application.

Test continuously after every meaningful implementation change.

### Backend testing

Write and execute tests for:

- Business logic.
- Input validation.
- IP address validation.
- Policy conversion.
- Rule creation and editing.
- Rule deletion.
- Rule enable/disable.
- Application policy persistence.
- Repository operations.
- Room database operations.
- Database migrations.
- DataStore preferences.
- Serialization.
- Import/export.
- Network state mapping.
- VPN detection.
- Diagnostic result classification.
- Timeout handling.
- Error handling.
- Network transitions.
- Cancellation and lifecycle behavior.

### Android integration testing

Where possible, verify:

- Network callback registration and removal.
- Correct application lifecycle handling.
- Wi-Fi connectivity changes.
- Cellular connectivity changes.
- VPN connection and disconnection.
- Permission denial.
- No available network.
- DNS failures.
- TCP connection success.
- TCP connection failure.
- Network changes during diagnostics.
- Database persistence after application restart.

Do not rely exclusively on mocks. Use emulator or physical-device tests for behavior that depends on Android.

### UI testing

Verify:

- Every screen opens.
- Navigation works.
- Buttons work.
- Forms validate.
- Dialogs open and close.
- Lists update.
- Data persists.
- Empty states appear correctly.
- Error states are understandable.
- Loading states work.
- No screen crashes.
- No major layout overflow occurs.
- Back navigation works.

### Repeated testing procedure

For each feature:

1. Investigate its existing implementation.
2. Implement the feature.
3. Run the relevant unit tests.
4. Run integration tests where applicable.
5. Fix failures.
6. Run the tests again.
7. Test related features for regressions.
8. Build the Android application.
9. Inspect the UI preview.
10. Record the actual test results.

Do not proceed to another major phase while important failures remain unresolved.

Never claim tests passed if they were not executed.

Distinguish between:

- PASSED
- FAILED
- BLOCKED
- NOT RUN

Report the actual reason when a test cannot be executed.

---

# 10. BUILD DEBUG APK REGULARLY

Building the Debug APK is mandatory.

Do not wait until the project is finished.

After each major implementation phase, execute the appropriate Gradle build.

At minimum, verify:

```bash
./gradlew test
./gradlew lint
./gradlew assembleDebug
```

Use the Windows equivalent `gradlew.bat` when developing on Windows.

Fix compilation errors, test failures, and relevant lint issues before proceeding.

### Debug APK requirements

- Build an actual installable Debug APK.
- Verify that the APK exists.
- Report its exact output path.
- Install it using ADB when available.
- Launch the application.
- Inspect Logcat for startup crashes.
- Test actual navigation and core functionality.
- Rebuild after fixing any problems.

Typical APK output:

`app/build/outputs/apk/debug/app-debug.apk`

Do not claim the APK is functional merely because Gradle produced a file.

If no Android device or emulator is available, report that installation and runtime verification were blocked.

---

# 11. FREQUENT DEVELOPMENT CHECKPOINTS

Work in small, verifiable phases.

### Phase A — Discovery

- Read all mandatory documentation.
- Inspect repository structure.
- Inspect architecture.
- Inspect dependencies.
- Identify existing features and unfinished work.
- Identify technical risks.
- Produce a concise implementation plan.

### Phase B — Foundation

- Verify Gradle configuration.
- Verify application startup.
- Establish or verify architecture.
- Establish design system.
- Establish navigation.
- Establish persistence.
- Build the initial Debug APK.
- Start and verify localhost preview.

### Phase C — Networking Backend

- Implement network observation.
- Implement network callbacks.
- Implement VPN detection.
- Implement network information mapping.
- Test backend logic repeatedly.
- Verify behavior using Android APIs.
- Update Dashboard and Network screens.
- Update localhost preview.
- Build Debug APK.

### Phase D — Application Features

- Implement IP Rules.
- Implement App Selection.
- Implement Diagnostics.
- Implement Settings.
- Implement persistence and history.
- Implement import/export.
- Add appropriate tests.
- Verify actual behavior.
- Update localhost preview.
- Build Debug APK.

### Phase E — Stabilization

- Run the complete test suite.
- Run lint.
- Fix crashes and regressions.
- Verify database persistence.
- Test lifecycle behavior.
- Test permissions.
- Test responsive UI.
- Build Debug and Release APKs.
- Install and launch the Debug APK if possible.
- Inspect Logcat.
- Verify the localhost preview remains available.

Do not mark a phase complete until its meaningful tests have passed or any blockers are explicitly documented.

---

# 12. ERROR INVESTIGATION POLICY

When something fails:

1. Capture the actual error.
2. Identify the failing component.
3. Trace the execution path.
4. Determine the root cause.
5. Fix the underlying issue.
6. Add a regression test when appropriate.
7. Run the failed test again.
8. Run related tests.
9. Rebuild the application.

Do not hide exceptions with empty catch blocks.

Do not suppress errors just to make a screen appear functional.

Do not randomly change dependencies, Gradle configuration, permissions, or network architecture to make an error disappear.

Do not repeatedly retry an operation without understanding why it failed.

---

# 13. GIT SAFETY

Before modifying files:

- Inspect `git status`.
- Identify existing uncommitted changes.
- Preserve the developer's work.
- Never discard unrelated modifications.
- Never run destructive Git commands without explicit authorization.

Keep changes limited to the Android repository.

Do not modify the Windows LocalFlow repository.

Do not commit secrets, local configuration, build caches, or generated files unnecessarily.

Only commit and push when requested or when the current task explicitly authorizes it.

---

# 14. DOCUMENTATION MAINTENANCE

Keep documentation aligned with the real implementation.

When making significant changes:

- Update `README.md` if project setup or usage changes.
- Update `ANDROID_DEVELOPMENT_GUIDE.md` if development architecture or conventions change.
- Update `BACKEND_AND_NETWORKING.md` if networking behavior, APIs, or limitations change.
- Update architecture or testing documentation where appropriate.

Never document an intended feature as implemented before it is verified.

Clearly distinguish:

- IMPLEMENTED
- PARTIALLY IMPLEMENTED
- PLANNED
- NOT SUPPORTED
- BLOCKED

Document important Android limitations and testing results.

---

# 15. FINAL REPORT REQUIREMENTS

At the end of each significant task, provide a concise but informative report.

Include:

### Documentation
- Confirm that all mandatory documentation was read.
- Report any inconsistencies discovered.
- Report any documentation changes.

### Investigation
- Files and components inspected.
- Root causes discovered.
- Architecture or backend findings.

### Implementation
- Features implemented.
- Files changed.
- Backend logic changed.
- UI changes.
- Known limitations.

### Testing
- Tests actually executed.
- Tests passed.
- Tests failed.
- Tests blocked or not run.
- Regression testing performed.

### Build
- Debug APK build status.
- Exact APK path.
- Installation and launch verification status.

### Preview
- Actual localhost URL.
- Port.
- Whether the server is still running.
- Which screens are available.
- Whether interactions were tested.

### Remaining work
- Outstanding bugs.
- Incomplete functionality.
- Platform limitations.
- Recommended next task.

Never exaggerate completion.

---

# 16. NON-NEGOTIABLE RULES

1. Always read `README.md`.
2. Always read `ANDROID_DEVELOPMENT_GUIDE.md`.
3. Always read `BACKEND_AND_NETWORKING.md`.
4. Always read this `AGENTS.md`.
5. Investigate before changing code.
6. Prioritize real backend and networking correctness.
7. Test repeatedly, not just once.
8. Test backend logic independently from UI.
9. Test integration with Android APIs where possible.
10. Build a Debug APK after every major phase.
11. Verify the APK rather than trusting the build alone.
12. Always maintain the localhost UI preview.
13. Update the preview whenever the native UI changes significantly.
14. Never fabricate network information or test results.
15. Never claim unsupported VPN routing functionality.
16. Never replace native Android functionality with a web mockup.
17. Never modify the separate Windows LocalFlow project.
18. Never silently ignore documentation conflicts.
19. Never leave known critical failures unresolved while claiming completion.
20. Always report what was actually implemented, tested, built, and verified.

**The ultimate objective is a real, stable, well-tested native Android application with correct backend behavior, an installable Debug APK, and a continuously accessible UI preview.**
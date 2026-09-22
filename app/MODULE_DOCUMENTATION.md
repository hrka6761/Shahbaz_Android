# Application module

Read [AI agent guidance](../AI_AGENT_GUIDANCE.md) first. This document describes stable ownership; [module workflow](AI_Workflow.md) records current work. Project context is in [PROJECT_DOCUMENTATION.md](../PROJECT_DOCUMENTATION.md).

## Module Overview

`:app` is the deployable Android application and top-level composition/navigation root. It starts diagnostics, requests location permission, hosts mission setup and the dashboard, and opens Settings, Reports, and Report Details. It adapts feature contracts without implementing USB transport, autonomous mission policy, sensor estimation, or motor control.

The configured application ID and namespace are `ir.hrka.shahbaz`; version is `0.1.0` / code `1`, minimum API 31, target API 36, compile API 37, Java compatibility 17. These are build configuration values, not release certification. The intended mission is vertical takeoff to the requested height, travel to the destination, then descent and landing; the currently integrated system is not qualified for flight.

## Module Structure

- `src/main/kotlin/ir/hrka/shahbaz/`: application startup, launcher, navigation lifecycle, and phone-state adapters.
- `src/main/AndroidManifest.xml`: application and exported launcher declarations.
- `src/main/res/`: launcher icons, application label, launch theme, and backup/data-extraction policies.
- `src/test/kotlin/ir/hrka/shahbaz/`: JVM mapping and lifecycle tests.
- `src/androidTest/kotlin/ir/hrka/shahbaz/`: installed-package smoke test.
- `build.gradle.kts`, `proguard-rules.pro`: packaging configuration; release minification is currently disabled.

## Files and Classes

| File / declaration | Responsibility |
| --- | --- |
| `ShahbazApplication.kt` / `ShahbazApplication` | Initializes `FlightBlackBox` from persisted configuration before feature work. Records process foreground/background and Activity lifecycle events through registered callbacks. |
| `MainActivity.kt` / `MainActivity` | Creates feature view models, collects state, wraps screens in `ShahbazTheme`, coordinates location permission/settings launchers, and manages app routes and Back behavior. |
| `MainActivity.kt` / private `AppRoute` | `FLIGHT`, `SETTINGS`, `REPORTS`, `REPORT_DETAILS`; the flight route switches between map setup and a confirmed-plan dashboard. Report navigation carries a session ID, not a file path. |
| `MainActivity.kt` / `toDashboardPhoneSensors()` | Preserves typed inactive, missing, invalid, stale, and failed phone readings when adapting map state for dashboard presentation. |
| `MainActivity.kt` / `toAutopilotNavigationFix()` | Requires a ready, matching coordinate with known accuracy; preserves acquisition time and provider timestamp uncertainty. Does not renew freshness at callback time or treat ellipsoidal phone altitude as mean-sea-level altitude. |
| `MainActivity.kt` / `requiresAwakeFlightScreen()` | Keeps the screen awake only while arming, takeoff, cruise, landing, return, or disarming requires it; standby and terminal phases release the flag. |
| `NavigationLifecycleOwner.kt` | Mirrors the host lifecycle, then sends a complete, idempotent teardown before a map-bearing destination leaves composition. This releases the native MapLibre renderer before another map is created. |
| `DashboardPhoneMappingTest.kt` | Phone state/provenance, navigation metadata, and active-phase screen-awake decisions. |
| `NavigationLifecycleOwnerTest.kt` | Lifecycle catch-up, teardown order, detachment, and legal destruction from each lifecycle state. |
| `AppModuleSmokeTest.kt`, `AppPackageInstrumentedTest.kt` | Minimal arithmetic JVM smoke test and connected package-name smoke test, respectively; neither is end-to-end mission coverage. |

Kotlin filenames above are relative to the main or test package directory. Location/compass collection is tied to the visible flight route. Dashboard host lifecycle is forwarded separately, including transient USB permission UI. Active mission navigation is subject to dashboard shutdown policy rather than simply discarding its plan.

## Public API

`ShahbazApplication` and `MainActivity` are Android entry points declared in the manifest, not library APIs. The module produces APKs. No core or feature module should depend on `:app`.

The canonical host integrations are `MapScreen` plus `MapViewModel`, and `DashboardScreen` plus `DashboardViewModel`. User actions are forwarded through their callback/method contracts. Settings and report screens report navigation through callbacks; the app owns the route graph. Start/Abort/E-STOP callbacks do not bypass autopilot, controller, or hardware gates.

## Dependencies

All project dependencies use `implementation`: `:core:black_box`, `:core:designsystem`, and the five `:feature:*:impl` modules (`map`, `dashboard`, `settings`, `reports`, `report_details`). Map/dashboard expose selected model and sensor contracts transitively through their own `api` dependencies.

External implementation dependencies are AndroidX Core, lifecycle runtime Compose, Activity Compose, the Compose BOM, Material 3, and extended icons. Tests use JUnit, AndroidX JUnit/Espresso, and Compose UI test infrastructure; tooling and the Compose test manifest are debug-only. Exact versions remain in the root version catalog.

Feature manifests contribute location/network permissions, optional GPS/phone sensors/USB host capabilities, and the report-sharing provider. This app owns launcher and backup metadata, not USB discovery or device permission.

## Usage Guide

Run the `app` configuration in Android Studio or use the root Gradle wrapper:

```powershell
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :app:installDebug
```

Use an API 31+ device; installation requires an available device/emulator. Mission setup takes a live origin, destination, and positive altitude above takeoff. It does not request destination-ground elevation: terminal landing evidence belongs to the downward rangefinder path.

For validation, run `:app:testDebugUnitTest`, `:app:lintDebug`, and `:app:connectedDebugAndroidTest` as appropriate. Physical-device checks must include permission denial/retry, GPS disabled, map navigation/recreation, USB permission return, background transitions, and report navigation. See [testing](../TEST_DOCUMENTATION.md) and [release procedures](../RELEASE_DOCUMENTATION.md).

## Development Rules

Keep app-wide Android wiring here and feature behavior in its owner. Preserve map lifecycle teardown and original sensor timestamps/uncertainty. Do not open USB devices here, duplicate controller/autopilot behavior, turn map input directly into actuator commands, or invent safety approval. Changing a feature public contract requires checking the adapters and their tests together.

Update this document for stable entry-point/dependency changes and [AI_Workflow.md](AI_Workflow.md) for dated evidence and remaining work. Source inspection or APK compilation is not proof of device operation or flight readiness.

# Mission setup map

Read [AI agent guidance](../../../AI_AGENT_GUIDANCE.md) first; see [project documentation](../../../PROJECT_DOCUMENTATION.md) and [module workflow](AI_Workflow.md).

## Module Overview

`:feature:map:impl` owns mission setup: obtain a precise live origin, choose a destination, enter positive cruise altitude above takeoff, and confirm an immutable `FlightPlan`. It also displays connectivity, phone orientation/speed, route distance, and location/map failures. The host requests Android permissions and opens system settings through callbacks.

This feature does not arm the aircraft or validate an obstacle-free corridor. User-specified height is an input to the intended mission, not evidence that urban flight is safe. Landing ground distance is a sensor input, not a required operator-entered destination elevation.

## Module Structure

- `src/main/kotlin/ir/hrka/shahbaz/feature/map/`: screen, state, and Android-backed view model.
- `src/main/res/values/strings.xml`: map, location, compass, validation, and accessibility copy.
- `src/main/AndroidManifest.xml`: internet/network-state/coarse/fine location permissions and optional GPS hardware declaration.
- `src/test/kotlin/ir/hrka/shahbaz/feature/map/`: setup-state and location-observation timing tests.
- `build.gradle.kts`: Compose Android library; namespace `ir.hrka.shahbaz.feature.map.impl`, compile API 37, minimum API 31, Java 17.

## Files and Classes

| File / declarations | Responsibility |
| --- | --- |
| `MapScreen.kt` / `MapScreen` | MapLibre setup map, origin/destination markers and route, loading/error gates, permission/settings actions, manual coordinate input, long-press selection, altitude step, recenter controls, and compass UI. |
| `MapViewModel.kt` / `MapViewModel` | Owns fused location updates, connectivity callbacks, reverse geocoding, compass lifecycle, timeout/staleness checks, setup events, and `StateFlow<MapUiState>`. Releases Android services on background/clear. |
| `MapUiState.kt` / `MapUiState`, `PlacePoint`, `FlightSetupStep`, `FlightPlanConfirmationBlocker` | Immutable live state, destination/altitude workflow, confirmation gating, and fixed-plan snapshot. Route/altitude changes invalidate confirmation without mutating an accepted snapshot. |
| `MapUiState.kt` / `PhoneLocationFix` | Coordinate, optional horizontal accuracy, original monotonic acquisition nanoseconds, and timestamp uncertainty. Deliberately excludes Android ellipsoidal altitude from the flight input. |
| `MapUiState.kt` / `LocationStatus`, `PhoneSpeedReading`, `PhoneSpeedStatus`, `PhoneSpeedUnavailableReason`, `CompassSensorStatus` | Typed availability, sensor provenance, and failure states; missing speed is not a zero-speed observation. |
| `MapUiState.kt` / internal reducers and timing helpers | Positive decimal altitude parsing, draft retention/reset, confirmation, and rejection of old/duplicate/regressing/future location observations. |
| `MapUiStateTest.kt` | Confirmation prerequisites, draft editing, live-origin versus fixed-plan separation, missing/invalid inputs, orientation freshness, and reading invariants. |
| `LocationObservationTimingTest.kt` | A callback cannot renew cached observations or accept duplicate/regressing/future acquisition timestamps. |

Main/test filenames are relative to the package directories above. Consumer Kotlin package is `ir.hrka.shahbaz.feature.map`, distinct from the resource namespace ending in `.impl`.

The location request uses a 200 ms interval, 100 ms minimum, and no batching; requested cadence is not guaranteed. One-shot cached fixes must be at most 1 second old. Accepted observations must be positive, no more than 1.5 seconds old, not future-dated, and strictly newer than the prior observation. Horizontal accuracy remains unknown when absent. Provider-reported timestamp uncertainty is rounded upward; invalid reported uncertainty fails conservatively. Display retention is not a substitute for downstream flight freshness checks.

## Public API

- `MapScreen(state, onDestinationSelected, onClearDestination, onAdvanceToCruiseAltitude, onReturnToDestinationSelection, onCruiseAltitudeChanged, onConfirmCruiseAltitude, onRequestPermission, onOpenAppSettings, onOpenLocationSettings, onRetryLocation)` is the host-facing Compose entry point.
- `MapViewModel(application).uiState` exposes observable immutable state. Lifecycle/recovery methods are `onForeground()`, `onBackground()`, `onPermissionResult()`, and `retryLocation()`.
- Destination/setup methods are `setDestination()`, `clearDestination()`, `advanceToCruiseAltitude()`, `returnToDestinationSelection()`, `updateCruiseAltitude()`, `confirmCruiseAltitude()`, and `clearConfirmedFlightPlan()`.
- State models listed above, `GeoCoordinate`/`FlightPlan` from `:core:model`, and orientation types from `:core:compass` cross the host boundary.

Previous navigation retains the altitude draft; replacing a destination also retains it; clearing the destination resets it. Confirmation requires the altitude step, a ready live origin, a destination, and a finite positive decimal altitude. The parser accepts period/comma decimal separators, caps input at 16 characters, and does not implement aircraft/legal maximum-altitude policy.

## Dependencies

`api`: `:core:model`, `:core:compass` because their types appear in public state/callbacks. `implementation`: `:core:domain` for geodesy/coordinate helpers, `:core:designsystem` for reusable instruments/theme, and `:core:black_box` for diagnostics.

External implementation dependencies: AndroidX Core/lifecycle/Fragment, Compose foundation/UI/graphics/Material 3/icons with BOM, MapLibre Compose with the default Android SDK excluded in favor of `maplibre.android.opengl`, and Google Play services Location. Tests use JUnit. The configured public map service supplies map style/tiles; these are not bundled. The map uses compatibility `TextureView` rendering. Exact dependency versions are in the root catalog.

This feature does not depend on `:app`, dashboard, or the currently unconsumed reusable `:core:map` component. Optional compass/accelerometer manifest declarations come transitively from `:core:compass`.

## Usage Guide

Consumers declare `implementation(projects.feature.map.impl)`, create the Application-aware view model, collect its state, and wire the screen callbacks to matching methods. Forward visible flight-route lifecycle events; provide permission and settings launchers plus a Material 3 theme. Follow [the app integration](../../../app/MODULE_DOCUMENTATION.md) for navigation-scoped map lifecycle teardown.

Run `:feature:map:impl:testDebugUnitTest`, `:feature:map:impl:lintDebug`, and `:feature:map:impl:assembleDebug` through the root wrapper. Compass changes also require its tests. Device verification must cover permission denial/approximate-only grants, location disabled, stale fixes, network loss, geocoding, display rotation, map reload/navigation, and setup draft behavior; see [testing](../../../TEST_DOCUMENTATION.md).

## Development Rules

Keep setup state/presentation and Android source lifecycle here. Do not implement USB, motor commands, controller estimation, or obstacle-avoidance policy here. Preserve original timestamps/uncertainty and distinguish live origin from confirmed origin. Never turn absent readings into zero-valued valid data or use phone ellipsoidal altitude as mean-sea-level altitude. Add state/timing regressions when changing reducers or observation acceptance. Update stable contracts here and dated work in the module workflow.

# `:feature:map:impl`

The complete mission-setup feature. It owns the Shahbaz journey from acquiring an origin through
selecting a destination, entering cruise altitude, and presenting map, distance, connectivity, and
compass state. Read the [project overview](../../../README.md) for the subsequent dashboard,
autopilot, controller, and interface-board flow.

## Responsibilities

- Acquire precise foreground location with Google Play services and report permission, disabled-provider, timeout, and unavailable states.
- Monitor validated connectivity and reverse-geocode origin and destination names when online.
- Coordinate the standalone `:core:compass` lifecycle and publish complete orientation readings in feature state.
- Publish typed compass lifecycle/failure state, including first-sample no-response and stale-stream
  detection, plus typed provider-supplied GPS speed availability.
- Supply accepted location fixes to `:core:compass` for true-north correction, falling back to magnetic north when no valid position is available.
- Hold immutable map UI state in `MapViewModel` and expose it as `StateFlow`.
- Render OpenFreeMap/OpenStreetMap content with MapLibre Compose using Android's compatibility
  `TextureView` renderer so returning from another map-bearing destination creates a valid surface.
- Accept a destination by map long-press or manual decimal-degree input.
- Guide the user from destination review to a positive cruise altitude above takeoff. Destination
  ground distance is obtained from the downward rangefinder during landing and is not user input.
- Preserve the altitude draft across Previous navigation. Replacing a destination retains that
  reusable draft; clearing the destination clears it.
- Snapshot the live origin, destination, and valid cruise altitude into an immutable `FlightPlan`
  with the second Next action. Invalidate that plan when its route or altitude changes while
  allowing live origin updates to continue independently from the fixed confirmed origin.
- Draw origin and destination markers, route geometry, WGS-84 distance, recenter controls,
  loading/error gates, and the shared magnetic compass UI, while tracing map composition, style
  attachment, completion, failure, and timeout events in the flight black box.
- Keep feature strings and accessibility descriptions with the feature.

Location requests use a 200 ms interval, a 100 ms minimum and no batching. One-shot cached fixes
must be at most 1 s old; the acceptance policy also rejects observations older than 1.5 s,
duplicates, regressing timestamps and future observations. Requested cadence is not guaranteed.
`PhoneLocationFix` preserves horizontal accuracy and optional provider timestamp uncertainty.
The UI's longer retention window does not certify flight freshness: preflight/control independently
check the original observation and its uncertainty. See the
[sensor stability design](../../../docs/SENSOR_ESTIMATION_AND_STABILITY.md).

The host app remains responsible for requesting Android permission and opening system settings in response to callbacks.

## Directory and package structure

| Path | Ownership |
| --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/feature/map/MapScreen.kt` | Public Compose screen and private map/overlay components. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/map/MapUiState.kt` | Immutable point, location, speed/compass status, flight-plan confirmation, altitude-validation, and `MapUiState` contract. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/map/MapViewModel.kt` | Location, compass, connectivity, geocoding, state reduction, and lifecycle coordination. |
| `src/test/kotlin/ir/hrka/shahbaz/feature/map/MapUiStateTest.kt` | Pure JVM coverage for state invariants, setup transitions, plan snapshots, and draft/reset behavior. |
| `src/main/AndroidManifest.xml` | Internet/network/location permissions and the optional GPS declaration merged into the app. |
| `src/main/res/values/strings.xml` | Map and compass labels, actions, validation, loading, permission, offline, and accessibility copy. |

Consumer-facing Kotlin declarations use package `ir.hrka.shahbaz.feature.map`. The Android namespace is `ir.hrka.shahbaz.feature.map.impl`, so this module's generated resource class is `ir.hrka.shahbaz.feature.map.impl.R`.

## Public entry points

- `MapScreen(state, ...)` renders the feature and reports user/system actions through callbacks.
- `MapViewModel(application)` owns the feature state and Android-backed services.
- `MapViewModel.uiState` is the observable `StateFlow<MapUiState>`.
- `MapViewModel.onForeground()`, `onBackground()`, `onPermissionResult()`, `retryLocation()`, `setDestination()`, and `clearDestination()` handle lifecycle, recovery, and route events.
- `MapViewModel.advanceToCruiseAltitude()`, `returnToDestinationSelection()`,
  `updateCruiseAltitude()`, `confirmCruiseAltitude()`, and `clearConfirmedFlightPlan()` handle
  setup confirmation and dashboard return.
- `MapUiState`, `PlacePoint`, `PhoneLocationFix`, `LocationStatus`, `PhoneSpeedStatus`,
  `CompassSensorStatus`, and `FlightSetupStep` form the screen state contract. `MapUiState.origin`
  remains the live phone position; `PhoneLocationFix` retains the accepted sample's monotonic
  acquisition time and accuracy for flight consumers; `confirmedFlightPlan` contains the fixed
  accepted setup snapshot.
- `GeoCoordinate` and `FlightPlan` come from the transitively exposed `:core:model` API.
- `CompassReading` and its supporting orientation models come from the transitively exposed `:core:compass` API.

## Dependency direction

```mermaid
graph LR
  map[":feature:map:impl"]
  compass[":core:compass"]
  designsystem[":core:designsystem"]
  blackbox[":core:flight_black_box"]
  model[":core:model"]
  domain[":core:domain"]
  app[":app"]

  app -.->|implementation| map
  map -->|api| compass
  map -->|api| model
  map -.->|implementation| designsystem
  map -.->|implementation| domain
  map -.->|implementation| blackbox
  domain -->|api| model
```

`GeoCoordinate` and `FlightPlan` are exposed because they appear in screen callbacks or state.
Compass readings, sources, and typed failures are exposed through `MapUiState`, so the standalone
compass library is also an `api` dependency. Geodesy, coordinate formatting, diagnostics, and the
design system remain implementation details. This feature renders its own interactive setup map;
it does not use the currently unconsumed `:core:map` route component and does not depend on `:app`.

## Using this module

```kotlin
dependencies {
    implementation(projects.feature.map.impl)
}
```

The Android host must:

- Merge this module's manifest so its internet, network-state, coarse-location, fine-location, and optional GPS declarations are included in the application. Gradle also merges the transitive `:core:compass` manifest, which owns optional compass and accelerometer declarations and adds no runtime permission.
- Create `MapViewModel` with an `Application`-aware ViewModel factory, collect `uiState`, and render `MapScreen`.
- Connect destination and altitude workflow callbacks from `MapScreen` to their matching `MapViewModel` event methods.
- Implement callbacks that request location permission and open app or device location settings.
- Forward visible/invisible lifecycle transitions through `onForeground()` and `onBackground()`.
- Provide a Material 3 theme above `MapScreen`.

The operator is not asked for absolute launch altitude, QNH, motion-profile speeds, accelerations,
controller gains, or wind thresholds. The origin binds to the accepted live position; aircraft
policy owns those other values. After confirmation, the dashboard's Start action submits the
immutable plan to autopilot preflight. It does not convert map input directly into an arm or motor
command.

See `:app`'s `MainActivity` for the canonical integration.

## Resource ownership

This module owns its internet, network-state, and location permissions; its optional GPS declaration;
and map/compass accessibility copy in `src/main/res/values/strings.xml`. The transitive
`:core:compass` library owns optional sensor declarations and orientation logic, while
`:core:designsystem` owns the reusable Canvas dial. This feature does not own launcher assets,
application metadata, backup rules, or the platform theme. Map tiles and style data are loaded from
the configured public map service rather than bundled as resources.

## Test and build

```powershell
.\gradlew.bat :feature:map:impl:testDebugUnitTest :feature:map:impl:lintDebug :feature:map:impl:assembleDebug
```

When changing the compass integration or public reading models, verify the standalone library too:

```powershell
.\gradlew.bat :core:compass:testDebugUnitTest :core:compass:lintDebug `
  :feature:map:impl:testDebugUnitTest
```

Feature-local JVM tests cover positive cruise-altitude parsing, guarded step transitions, draft
retention/reset rules, fixed flight-plan snapshots, live-origin independence, confirmation
invalidation, speed-value invariants, and input-length limits. Pure coordinate, flight-plan, and
geodesy rules remain covered in `:core:model` and `:core:domain`; orientation math and compass
models are covered in `:core:compass`. Permission, GPS-off, speed availability, stale location,
connectivity, map loading, navigation, geocoding, and sensor/display-rotation flows should also be
verified through `:app`, preferably on a physical device.

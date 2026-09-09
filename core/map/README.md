# `:core:map`

Reusable MapLibre Compose presentation for Shahbaz flight routes. The module is an Android UI
library, not a feature: it has no ViewModel, navigation, location provider, network monitor, USB
transport, or dashboard dependency.

This module is currently **not consumed** by the application graph. The setup feature owns a richer
interactive MapLibre map, while the dashboard currently embeds a separate fixed-endpoint map.
Keeping this module included preserves a candidate reusable boundary, but changes here will not
alter either current screen until a consumer explicitly adds the dependency. See the
[project overview](../../README.md).

## Responsibilities

- Draw a fixed blue origin and red destination joined by a direct two-point route.
- Draw an optional teal current-position marker and rotate its heading glyph when a finite heading
  is available.
- Frame the fixed route and any tracked coordinate available during initial map load.
- Leave later camera movement under user control instead of following every telemetry update.
- Keep MapLibre logo and attribution enabled.
- Present contained loading, offline, timeout, and map-style error states.
- Report the same state to the host through a callback while leaving connectivity ownership to the
  consuming feature.

## Public API

`FlightRouteMapState` contains fixed origin/destination coordinates and an optional current tracked
position/heading. `FlightRouteMap` renders that state and accepts host connectivity plus load-state
and retry callbacks. `FlightMapLoadState` is `LOADING`, `READY`, `OFFLINE`, or `ERROR`.

```kotlin
FlightRouteMap(
    state = FlightRouteMapState(
        origin = plan.origin,
        destination = plan.destination,
        currentPosition = dashboardState.currentPosition,
        currentPositionHeadingDegrees = dashboardState.currentHeadingDegrees,
    ),
    isOnline = dashboardState.isOnline,
    modifier = Modifier.fillMaxSize(),
)
```

The default style is OpenFreeMap Liberty and can be replaced through `styleUri`. The module manifest
owns the `INTERNET` permission required to load a remote style; the host must still determine
whether the active network is validated and supply `isOnline`.

## Source structure

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/core/map/FlightRouteMap.kt` | `FlightRouteMap`, `FlightRouteMapState`, `FlightMapLoadState` | Public Compose renderer, route/marker layers, camera initialization, ornaments, and contained load/error UI. |
| `src/main/kotlin/ir/hrka/shahbaz/core/map/FlightMapGeometry.kt` | `FlightMapBounds` and geometry helpers | Internal route bounds, degenerate-route framing, marker selection, and heading normalization. |
| `src/main/res/values/strings.xml` | Map status and accessibility copy | Resources owned by this reusable presentation. |
| `src/main/AndroidManifest.xml` | Internet permission | Manifest contribution required for remote style/tile loading. |
| `src/test/kotlin/ir/hrka/shahbaz/core/map/FlightMapGeometryTest.kt` | Geometry tests | Local JVM coverage of bounds, marker rules, and headings. |

## Dependency direction

```text
:core:map --api--> :core:model

Current consumers: none
```

The core map module must never depend on a feature or on `:app`. Public route coordinates use
`GeoCoordinate`, so `:core:model` is an API dependency. MapLibre, Compose, and Material 3 remain
implementation dependencies. Do not claim that tests or changes in this module verify the maps
currently rendered by the setup or dashboard features.

## Tests

Pure JVM tests cover route/position bounds, degenerate point framing, marker selection, heading
normalization, and public heading invariants:

```powershell
.\gradlew.bat :core:map:testDebugUnitTest
```

MapLibre style loading, ornament visibility, camera animation, glyph availability, and gestures
still require an Android device or emulator. Compose UI tests should additionally verify the
loading/offline/error surfaces when this module is integrated into the application graph.

# `:core:model`

Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md) first. See the [project architecture](../../PROJECT_DOCUMENTATION.md), [project workflow](../../AI_Workflow.md), [module workflow](AI_Workflow.md), and [testing policy](../../TEST_DOCUMENTATION.md).

## Module Overview

This Kotlin/JVM module owns the smallest shared, Android-free geographic and mission value objects. It validates construction rather than permitting invalid coordinates or cruise heights to propagate into setup, monitoring, and autonomous policy. It does not plan routes, read sensors, or command flight.

## Module Structure

- [build.gradle.kts](build.gradle.kts): Kotlin/JVM plugin, Java 17 toolchain, and JUnit test dependency.
- [src/main/kotlin/ir/hrka/shahbaz/core/model](src/main/kotlin/ir/hrka/shahbaz/core/model): the two production models in package `ir.hrka.shahbaz.core.model`.
- [src/test/kotlin/ir/hrka/shahbaz/core/model](src/test/kotlin/ir/hrka/shahbaz/core/model): construction and boundary tests. There are no Android resources or manifest.

## Files and Classes

| File/class | Responsibility |
| --- | --- |
| [GeoCoordinate.kt](src/main/kotlin/ir/hrka/shahbaz/core/model/GeoCoordinate.kt) / `GeoCoordinate` | Immutable WGS-84 latitude and longitude in decimal degrees. Both must be finite; latitude is within inclusive `-90..90`, longitude within inclusive `-180..180`. |
| [FlightPlan.kt](src/main/kotlin/ir/hrka/shahbaz/core/model/FlightPlan.kt) / `FlightPlan` | Immutable confirmed origin, destination, and finite positive `targetAltitudeAboveOriginMeters`. Origin is a fixed setup snapshot, not the moving live position. |
| [GeoCoordinateTest.kt](src/test/kotlin/ir/hrka/shahbaz/core/model/GeoCoordinateTest.kt) | Geographic boundaries and non-finite/out-of-range rejection. |
| [FlightPlanTest.kt](src/test/kotlin/ir/hrka/shahbaz/core/model/FlightPlanTest.kt) | Fixed-coordinate contract and positive finite cruise height. |

## Public API

`GeoCoordinate(latitude: Double, longitude: Double)` and `FlightPlan(origin: GeoCoordinate, destination: GeoCoordinate, targetAltitudeAboveOriginMeters: Double)` are public data classes. Invalid construction, including invalid `copy` values, throws `IllegalArgumentException`.

Cruise height is meters above the takeoff surface, not altitude above sea level. Destination-ground elevation is deliberately not a user-entered field: descent uses live downward ranging in the flight stack. A valid `FlightPlan` does not certify that its height clears obstacles or that the vehicle is ready to fly.

## Dependencies

No internal module or production external-library dependencies are declared. Kotlin/JVM provides the runtime; tests use JUnit. `:core:domain`, `:core:map`, `:core:autopilot`, `:feature:map:impl`, and `:feature:dashboard:impl` expose this module with `api` because these types occur in their contracts.

## Usage Guide

Add `implementation(projects.core.model)` when using the types internally, or deliberately use `api` when exposing them in a library's public signatures.

```kotlin
val plan = FlightPlan(
    origin = GeoCoordinate(35.6892, 51.3890),
    destination = GeoCoordinate(35.7000, 51.4100),
    targetAltitudeAboveOriginMeters = 50.0,
)
```

The example is a data-construction example, not an approved flight route. Validate user text in the feature/domain boundary before construction. Preserve the confirmed origin when later position fixes arrive.

Run from the root: `./gradlew.bat :core:model:test :core:model:build`. These are suggested verification commands, not tests rerun during the documentation migration.

## Development Rules

- Keep shared immutable data and constructor invariants here; keep formulas in `:core:domain` and flight policies in their flight modules.
- Do not add Android, Compose, storage, network, UI formatting, feature, or application dependencies.
- Document units, geographic references, optionality, and invalid-input behavior for every new field.
- Add focused JVM tests for all valid boundaries and rejected non-finite values. Changing mission fields requires reviewing setup, dashboard, and autopilot consumers together.

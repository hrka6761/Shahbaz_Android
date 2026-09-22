# `:core:domain`

Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md) first. See [project architecture](../../PROJECT_DOCUMENTATION.md), [project workflow](../../AI_Workflow.md), [module workflow](AI_Workflow.md), and [testing policy](../../TEST_DOCUMENTATION.md).

## Module Overview

This Android-free Kotlin/JVM library owns deterministic geographic calculations and coordinate/distance text conversion. Mission setup, dashboard presentation, and autonomous route policy use it without coupling these rules to UI, sensors, lifecycle, or storage.

## Module Structure

- [build.gradle.kts](build.gradle.kts): Kotlin/JVM, Java 17 toolchain, exported model dependency, and JUnit.
- [src/main/kotlin/ir/hrka/shahbaz/core/domain](src/main/kotlin/ir/hrka/shahbaz/core/domain): package `ir.hrka.shahbaz.core.domain`, containing two top-level-function files.
- [src/test/kotlin/ir/hrka/shahbaz/core/domain](src/test/kotlin/ir/hrka/shahbaz/core/domain): local JVM tests. No Android resources or manifest are owned here.

## Files and Classes

| File | Responsibility |
| --- | --- |
| [GeoMath.kt](src/main/kotlin/ir/hrka/shahbaz/core/domain/GeoMath.kt) | WGS-84 inverse distance, Haversine fallback/distance, spherical midpoint, and stable distance formatting. Supporting vectors/constants are private. |
| [GeoCoordinateFormatter.kt](src/main/kotlin/ir/hrka/shahbaz/core/domain/GeoCoordinateFormatter.kt) | Strict coordinate-pair parsing and six-decimal coordinate formatting. |
| [GeoMathTest.kt](src/test/kotlin/ir/hrka/shahbaz/core/domain/GeoMathTest.kt) | Known distances, symmetry, coincident/antipodal points, antimeridian midpoint, invalid input, and formatting boundaries/locales. |
| [GeoCoordinateFormatterTest.kt](src/test/kotlin/ir/hrka/shahbaz/core/domain/GeoCoordinateFormatterTest.kt) | Separators, signs, scientific notation, malformed/non-finite/out-of-range inputs, and locale-stable formatting. |

## Public API

| Function | Contract |
| --- | --- |
| `wgs84GeodesicDistanceMeters(start, end)` | WGS-84 ellipsoidal distance using Vincenty's inverse iteration, bounded to 200 iterations. Falls back to finite Haversine distance for non-convergence/non-finite results near antipodes; do not describe that fallback as an exact ellipsoidal result. |
| `haversineDistanceMeters(start, end)` | Shortest spherical surface distance in meters, using mean Earth radius `6,371,008.8 m`. |
| `sphericalMidpoint(first, second)` | Midpoint of the shorter great-circle arc with antimeridian normalization. Throws `IllegalArgumentException` for antipodal coordinates, whose midpoint is undefined. |
| `parseCoordinatePair(input)` | Latitude first, longitude second; accepts comma, semicolon, or whitespace separators, decimal signs, and scientific notation. Returns `null` for malformed or invalid coordinates. |
| `formatCoordinate(coordinate)` | Six decimal places, `Locale.US`, with rounded negative zero normalized. |
| `formatDistance(distanceMeters)` | Rounded integer meters below 1,000 m, two-decimal kilometers otherwise. Requires a finite nonnegative input and uses `Locale.US`. |

## Dependencies

Internal: `api(projects.core.model)` exports `GeoCoordinate`, used in public signatures. No other production library dependency is declared. Tests use JUnit.

Consumers currently include `:feature:map:impl`, `:feature:dashboard:impl`, and `:core:autopilot` through `implementation`. Compass directions and heading deviations belong to `:core:compass`, not this module.

## Usage Guide

```kotlin
// build.gradle.kts: implementation(projects.core.domain)
val destination = parseCoordinatePair("35.6892, 51.3890")
val distanceMeters = destination?.let { wgs84GeodesicDistanceMeters(origin, it) }
```

Callers own permission handling, text-entry error presentation, localized labels, and whether a calculation is valid for a mission. The helpers do not evaluate terrain, buildings, collision clearance, or airspace constraints.

Root verification command: `./gradlew.bat :core:domain:test :core:domain:build`. It was not run as part of the documentation migration.

## Development Rules

- Keep functions deterministic and independent of Android, UI resources, sensors, feature modules, and application state.
- Preserve explicit units and finite/invalid-input behavior. Do not silently replace documented failure or fallback semantics.
- Test boundary conditions, poles/antimeridian/antipodes, symmetry, locale changes, and non-finite input when modifying formulas or syntax.
- Add navigation policies to their owner modules; this module supplies geographic primitives, not obstacle-avoidance or flight-control decisions.

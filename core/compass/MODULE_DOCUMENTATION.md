# Compass and Display Orientation

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:compass` is a reusable UI-free Android sensor library in `ir.hrka.compass`. It discovers sensors, remaps orientation for the associated display, computes magnetic/optional true heading, smooths circular angles, throttles delivery and reports accuracy/failures. It supplies dashboard/map presentation, not the controller's separately mounted body-frame sensor source.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures Android API 21+, Java 17 and Maven publication `ir.hrka:compass:0.1.0`. [Production sources](src/main/kotlin/ir/hrka/compass) separate public models from internal Android/math code. The [manifest](src/main/AndroidManifest.xml) declares optional sensor features, not permissions. [Tests](src/test/kotlin/ir/hrka/compass) cover models and pure math.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `Compass.kt` | Factory, lifecycle, listener/events, start results and failure types. |
| `CompassConfig.kt` | Update-rate and circular-smoothing policy. |
| `CompassReading.kt` | Immutable azimuth, pitch/roll, source, timing and north-reference/direction helpers. |
| `CompassAccuracy.kt` | Typed accuracy, estimated heading error and calibration guidance. |
| `CompassAvailability.kt` | Available source versus explicit unavailability. |
| `GeomagneticPosition.kt` | Caller-provided position used for magnetic declination. |
| `internal/AndroidCompass.kt` | Sensor selection/registration, display-axis remap, generation-scoped callbacks and lifecycle cleanup. |
| `internal/CompassMath.kt` | Pure angle normalization, direction and deviation calculations. |
| `CompassModelsTest.kt`, `CompassReadingTest.kt`, `internal/CompassMathTest.kt` | Constructor, heading/reference and wraparound regressions. |

## Public API

`Compass.create(context, config)` exposes `availability`, `isRunning`, `start(listener)`, `stop()` and `setGeomagneticPosition(position)`. Handle Started, AlreadyRunning and Failed start outcomes, plus Reading/Failure listener events. Events are serialized on the main thread; the host owns when observation runs.

Selection preference is rotation vector, geomagnetic rotation vector, then accelerometer plus magnetometer. Game rotation vector is not used as an absolute north reference. Magnetic azimuth is normalized to [0, 360); true azimuth is optional and needs host-supplied geomagnetic position. Pitch/roll are display-corrected degrees, not flight-body attitude.

`azimuth(northReference)`, `nearestDirection` and `deviationFrom` support readable navigation presentation. Signed shortest deviation lies in [-180, 180). Treat missing true north or unreliable accuracy explicitly, not as zero heading.

## Dependencies

No production library or Shahbaz project dependency. Android platform sensors/geomagnetic APIs only; JUnit for tests. Map/dashboard expose compass types through their own public state. The map feature owns acquisition; the design system owns drawing.

## Usage Guide

Depend on `projects.core.compass`, create with the appropriate display context, register one listener while the host is active and stop on lifecycle exit. Supply already authorized location only when true north is needed; the library neither requests location permission nor starts GPS.

Validate with `./gradlew.bat :core:compass:testDebugUnitTest --no-daemon`. Optional local publication: `./gradlew.bat :core:compass:publishReleasePublicationToMavenLocal`; external release hosting/approval is **To be defined**.

## Development Rules

No Compose, navigation, location provider, USB, controller or host lifecycle policy belongs here. Preserve session-generation isolation, finite inputs, display rotation and circular smoothing across north. Test actual devices for sensor availability, calibration, rotation and orientation direction; unit math does not certify magnetic accuracy.

# Reusable Flight Route Map

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:map`, package `ir.hrka.shahbaz.core.map`, is reusable MapLibre Compose presentation for a fixed two-point route and optional current-position marker. It is included but currently has no application consumer: setup and dashboard own separate map implementations. Editing this module alone will not change those screens.

## Module Structure

[build.gradle.kts](build.gradle.kts): Android Compose library. [Production package](src/main/kotlin/ir/hrka/shahbaz/core/map): renderer and geometry. [strings.xml](src/main/res/values/strings.xml): status/accessibility copy. [Manifest](src/main/AndroidManifest.xml): INTERNET permission. [Test package](src/test/kotlin/ir/hrka/shahbaz/core/map): pure geometry checks.

## Files and Classes

| File / declarations | Responsibility |
| --- | --- |
| `FlightRouteMap.kt`: `FlightRouteMap`, `FlightRouteMapState`, `FlightMapLoadState` | Public renderer/state, route and marker layers, initial framing, attribution/logo and contained loading/offline/error UI. |
| `FlightMapGeometry.kt`: `FlightMapBounds`, helpers | Route/position bounds, degenerate-point framing, marker selection and heading normalization. |
| `FlightMapGeometryTest.kt` | Bounds, single-point framing, markers and public heading invariants. |

## Public API

`FlightRouteMapState` holds origin/destination and optional current position/heading. `FlightRouteMap` takes state, host `isOnline`, modifier, optional style URI and load/retry callbacks. `FlightMapLoadState` is LOADING, READY, OFFLINE or ERROR.

Default style: OpenFreeMap Liberty. It draws blue origin, red destination and direct route; an optional teal current marker has a finite-heading glyph. Initial camera bounds include the tracked coordinate when available; subsequent telemetry does not continually take over the user's camera.

## Dependencies

API: `:core:model`. Implementation: Compose/Material 3, MapLibre Compose and the explicitly selected MapLibre OpenGL SDK (the transitive default SDK is excluded). Tests: JUnit. No feature/app, location-provider, USB or lifecycle-owner dependency.

## Usage Guide

A future consumer must explicitly add `projects.core.map`, pass validated geographic state and own connectivity/retry behavior. Do not request location permissions here. Map load errors must remain contained rather than obscure unrelated instruments.

Run `./gradlew.bat :core:map:testDebugUnitTest --no-daemon`; device checks are needed for styles, glyphs, attribution, camera and gestures. This test target does not verify the map implementations currently visible in app.

## Development Rules

Keep reusable route rendering independent from setup selection and dashboard mission state. Retain attribution/logo. Reusing this module in an existing feature would be a separate implementation/architecture task, not part of documentation migration. Offline tile packaging and provider availability guarantees are **To be defined**.

# Shared Design System

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:designsystem`, package `ir.hrka.shahbaz.core.designsystem`, owns reusable Compose theme/tokens and Canvas compass/attitude visuals. It renders values supplied by features; it does not acquire sensors or decide whether flight is safe.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures an Android Compose library. [Production Kotlin](src/main/kotlin/ir/hrka/shahbaz/core/designsystem) contains theme files and `compass/` and `attitude/` components; [tests](src/test/kotlin/ir/hrka/shahbaz/core/designsystem) exercise pure animation-angle rules. Current tokens are Kotlin declarations; there are no module-owned XML resources.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `Color.kt` | Forest, Sky and Amber light/dark color tokens. |
| `Type.kt` | Shared Material typography. |
| `Theme.kt` | `ShahbazTheme`, light/dark schemes and optional Android dynamic colors. |
| `compass/CompassView.kt` | Scalable animated dial/needle, accessibility, heading normalization and shortest-path interpolation. |
| `attitude/AttitudeIndicatorView.kt` | Clipped sky/ground/horizon, pitch ladder, fixed roll scale/aircraft symbol and attitude interpolation. |
| `compass/CompassViewTest.kt`, `attitude/AttitudeIndicatorViewTest.kt` | Normalization and wraparound regressions; not rendered-device tests. |

## Public API

`ShahbazTheme(darkTheme, dynamicColor, content)` supplies MaterialTheme. Dynamic color defaults to false. `CompassView(heading, modifier, contentDescription)` and `AttitudeIndicatorView(pitchDegrees, rollDegrees, modifier, contentDescription)` accept feature-owned presentation values. `Typography` and color tokens are public; prefer MaterialTheme access for ordinary consumers.

## Dependencies

No project dependencies. Compose BOM, Material 3 and UI graphics are exposed through API dependencies; Compose UI/foundation/animation are implementation details. Tests use JUnit. Current project consumers are app, map feature and dashboard.

## Usage Guide

Use `implementation(projects.core.designsystem)`, wrap the app hierarchy in ShahbazTheme and pass already interpreted values/status descriptions to instruments. Feature-specific labels, borders, card sizes and screen layout remain with features; launch theme/assets remain with app.

Validate with `./gradlew.bat :core:designsystem:testDebugUnitTest :core:designsystem:lintDebug --no-daemon`, then inspect actual Canvas behavior at supported sizes, font scales, dark/light themes and orientation transitions.

## Development Rules

Only reusable product visuals/tokens belong here. No sensor listeners, mission policy, navigation, transport, storage or feature dependencies. Keep normalization finite and shortest-path animations stable across angle boundaries. Do not interpret a smoothly animated display as current/accurate flight evidence.

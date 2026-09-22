# Flight Dashboard and Runtime Composition

Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [project documentation](../../../PROJECT_DOCUMENTATION.md), [API contracts](../../../API_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:feature:dashboard:impl` owns the post-setup cockpit, board lifecycle and the application's explicit flight-composition boundary. It may see independent autopilot, controller and hardware types together; none of those core implementations may depend on this feature or each other.

Public Kotlin package: `ir.hrka.shahbaz.feature.dashboard`; Android namespace: `ir.hrka.shahbaz.feature.dashboard.impl`. The current stack is non-flight-qualified and fails closed when production safety evidence is unavailable.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures Compose and the default-off experimental actuator build flag. [Production package](src/main/kotlin/ir/hrka/shahbaz/feature/dashboard) contains models, screen, view model and runtime. [strings.xml](src/main/res/values/strings.xml) owns instrument, error, status and accessibility text. The manifest is empty; USB-host capability comes from hardware connection, and current app INTERNET permission comes from the map feature.

[Unit tests](src/test/kotlin/ir/hrka/shahbaz/feature/dashboard) cover pure presentation/runtime behavior; [instrumentation tests](src/androidTest/kotlin/ir/hrka/shahbaz/feature/dashboard) contain card-sizing checks.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `DashboardModels.kt` | `DashboardUiState`, `DashboardPhoneSensors`, `PhoneReading`, pressure-altitude/baseline decisions and typed presentation helpers. |
| `DashboardViewModel.kt` | Owns one HardwareConnection, input/state collection, plan and runtime lifecycle, intent callbacks, permission/retry and QNH. |
| `DashboardScreen.kt` | Strict Ready gate, cockpit, fixed-endpoint map, instruments, Start/Abort/E-STOP and pure callbacks. Internal instrument composables are available to module sizing tests. |
| `FlightMissionRuntime.kt` | `FlightMissionRuntime`, `FlightMissionInputs`, serialized loop, exhaustive adapters, action sink, request priority, shutdown and failure containment. |
| `DashboardModelsTest.kt`, `DashboardPresentationDecisionsTest.kt` | Altitude, sources, cardinal/readout/layout and connection decisions. |
| `AutopilotControlsPresentationTest.kt`, `MissionShutdownPolicyTest.kt` | Button states, background/back/permission containment. |
| `FlightMissionRuntimeTest.kt` | Serialization, request precedence, adapter units/quality/time, actuator errors, terminal targets and cleanup. |
| `InstrumentCardSizingTest.kt` | Equal-card geometry across changing values, narrow/wider widths, font scales and RTL; compiled earlier but not yet run on a device. |

## Public API

`DashboardScreen(state, callbacks...)` only renders state/emits intent. `DashboardViewModel.uiState` plus plan, phone/navigation, safety/landing, mission, host-lifecycle and board methods are the host contract. No Compose callback directly writes PWM or grants arming authority.

`FlightMissionRuntime.prepare()` starts acquisition/control-loop preparation without starting a mission. Start/abort/emergency methods enqueue intent with emergency precedence. The runtime exposes mission state and owns its phone source; it borrows but never closes the view model's board connection.

Connection and display semantics:

- Instruments are shown only after strict Ready (session synchronization, identity/capability validation, heartbeat recovery and StartTelemetry acknowledgment).
- Layout is an exact 70% instrument / 30% route split, side-by-side in landscape and stacked in portrait. Map errors remain inside the map pane.
- Temperature, humidity, pressure, MSL altitude, takeoff-relative altitude and target altitude use equal-width three-column rows. Four range roles use equal-width two-column rows. Shared two-line title/value slots keep card height stable as text changes.
- Ground, Up, Front-left and Front-right remain separate cards. Absent/disabled, initializing, LIVE, degraded, stale, invalid and no-response evidence is not collapsed across roles or displayed as fake zero distance.
- Compass and attitude cards are shared design-system visuals fed from the retained phone orientation sample, with explicit quality/accessibility state.
- A new post-Ready validated MS5611 sample establishes one pressure baseline per confirmed plan. Telemetry already present at Ready is not accepted as that baseline. Ordinary USB reconnect preserves it; a changed plan clears it.
- Display altitude is a pressure conversion, not controller state or touchdown evidence. The dashboard map currently draws fixed endpoints, not live vehicle position.

Runtime cycle: capture coherent inputs → autopilot consumes previous controller snapshot → map contracts → controller step → adapt returned actions. The default requested loop period is 10 ms, not a measured real-time guarantee. Preserve acquisition timestamps, clock uncertainty, GPS accuracy and all translational estimate standard deviations.

Only Ground ranging feeds landing/control, with lifecycle and binary eligibility preserved independently. The other roles remain display telemetry, not avoidance inputs. Preserve ground-relative targets as their distinct type through the adapter; terminal range loss cannot silently restore pressure descent.

Actuator rejection/transport exceptions or loop failures trigger explicit containment and latch failure. Runtime close is idempotent, releases owned resources in finally and does not claim a failed USB write physically stopped a board. Plan replacement/background shutdown must retain their guarded lifecycle behavior.

## Dependencies

API: autopilot, model, compass and hardware_connection. Implementation: designsystem, domain, flight_contracts, flight_controller and black_box, plus Compose/Material 3, AndroidX lifecycle/core, coroutines and MapLibre/OpenGL. There is no dependency on `:core:map`.

## Usage Guide

App supplies the confirmed plan and lifecycle-scoped phone/location state. Missing production safety and independent landing providers remain explicitly unavailable. Start means policy intent, not permission to fly.

`EXPERIMENTAL_PHYSICAL_ACTUATORS` defaults false. The Gradle property `shahbaz.experimentalPhysicalActuators` accepts only exact true/false. Enabling it opens only an Android gate; it does not enable firmware channels, supply missing safety evidence or authorize flight.

Run `./gradlew.bat :feature:dashboard:impl:testDebugUnitTest :feature:dashboard:impl:lintDebug :feature:dashboard:impl:assembleDebug :feature:dashboard:impl:compileDebugAndroidTestKotlin --no-daemon`. Connected card-sizing tests and native-USB phone display validation are outstanding; see [root workflow](../../../AI_Workflow.md).

## Development Rules

Keep UI intent-only and engine conversions explicit/exhaustive. Do not normalize missing quality into readiness, infer ground contact from pressure or make arrival/disarm decisions in Compose. Keep card geometry independent of contents. Runtime-specific failure text is not yet separately surfaced in DashboardUiState; preserve diagnostics and treat that as an open presentation gap, not a completed fix.

# Flight Contracts

Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md) first. See the [project architecture](../../PROJECT_DOCUMENTATION.md), [project workflow](../../AI_Workflow.md), [testing guide](../../TEST_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:flight_contracts` is an Android-free Kotlin/JVM boundary for immutable pilot intent and controller feedback. Package: `ir.hrka.shahbaz.flightcontracts`. It defines what the autonomous policy needs to know without importing a controller, transport, UI, or actuator implementation.

The dashboard composition layer converts between these contracts and the independent controller's own models. Similar type names in the two packages are intentional; the controller does not depend on this module. This is an internal Shahbaz contract, not PX4/MAVLink API compatibility.

## Module Structure

- [build.gradle.kts](build.gradle.kts): Kotlin/JVM, Java toolchain 17, JUnit test dependency; no Android plugin or production dependency.
- [src/main/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContracts.kt](src/main/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContracts.kt): complete production contract surface.
- [src/test/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContractsTest.kt](src/test/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContractsTest.kt): geometry, time, uncertainty, target, and feedback invariants.

## Files and Classes

All production declarations live in `FlightContracts.kt`:

| Declaration | Responsibility |
|---|---|
| `Vector3d`, `Quaterniond`, `GeoPoint` | Finite geometry and WGS-84 coordinate values. Local axes are north/east/down (NED); quaternion rotates body to NED. Magnitude/normalization handling avoids intermediate overflow for large finite inputs. |
| `FlightControlSetpoint`, `PositionControlTarget` | Ordinary local-NED position, velocity feed-forward, and optional heading intent. |
| `GroundRelativePositionControlTarget` | Horizontal NED hold plus an independent range-derived terminal height; horizontal `z` must be zero. No barometric/local altitude field. |
| `FlightControlCommand` | Nonnegative sequence and monotonic issue/expiry times; `validFor` checks duration overflow. |
| `FlightControllerLifecycleRequest`, `FlightControllerArmingState` | Neutral lifecycle intent and observed controller state. |
| `LocalNavigationReference`, `VehicleStateEstimate` | Controller-owned origin, independently timed estimates, and nullable one-sigma uncertainty. |
| Health, tracking, output and snapshot models | Immutable policy-visible controller feedback, including accepted command and target completion. |

## Public API

All contract values are directly usable by consumers. There is no runtime service to start or close.

Units and invariants:

- Position/height in metres, speed in metres/second, angles in radians; local `z` is positive downward.
- `heightAboveGroundMeters` measures downward sensor-to-surface clearance; range-derived vertical velocity in the estimate is positive away from the surface. Target descent feed-forward is positive downward. Preserve this distinction.
- All `...Nanos` times use the same host monotonic clock, never UTC. `...ObservedAtNanos` identifies accepted source evidence, not prediction or publication time.
- Null standard deviation means unknown uncertainty, not exact measurement. Zero is suitable for exact simulated fixtures, not missing sensor quality.
- Non-finite values, inconsistent reference/timestamp pairs, invalid geographic bounds, negative sequence/time, and inverted command deadlines are rejected by constructors.
- A ground-relative target must remain its distinct type across adapters. Converting it into an ordinary position target would reintroduce pressure altitude into terminal landing.

## Dependencies

Production: none. Tests: JUnit. `:core:autopilot` exposes this module to consumers; the dashboard composition owner depends on both contract and controller APIs. The project task `verifyFlightModuleIndependence` guards direct dependencies between sibling flight implementations.

## Usage Guide

1. Build a command with an explicitly bounded validity window and increasing sequence.
2. Let the composition layer map every setpoint/lifecycle case into the controller's corresponding type.
3. Map the previous controller snapshot back into these immutable feedback values for the next autopilot step.
4. Preserve frame direction, units, timestamps, uncertainty, health semantics, and reference origin. Use exhaustive conversions and adapter tests; never silently drop an enum case.

Suggested validation from the repository root:

```powershell
.\gradlew.bat :core:flight_contracts:test verifyFlightModuleIndependence --no-daemon
```

## Development Rules

Keep this module limited to neutral, immutable, validated data needed at the pilot/controller boundary. Do not add Android lifecycle types, USB schemas, actuator actions, estimator gains, mission state machines, UI resources, PX4 topics, or implementation dependencies. Add constructor/boundary tests when extending the contract and update both composition directions. Contract tests establish invariants, not hardware or flight readiness.

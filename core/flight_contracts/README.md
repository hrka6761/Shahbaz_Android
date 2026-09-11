# Flight contracts

`:core:flight_contracts` is the Android-free boundary between high-level pilot policy and a flight
controller implementation. It contains immutable intent and feedback values only. Autopilot,
flight-controller, remote-pilot, and hardware implementations must not depend directly on one
another; an app or feature composition layer that can see both sides owns conversion and wiring.

See the [project overview](../../README.md) for the concrete dashboard adapter and end-to-end
ownership model.

```text
:core:autopilot ---> :core:flight_contracts <--- composition adapter ---> :core:flight_controller
                                                                  |
                                                                  v
                                                   :core:hardware_connection
```

The arrow into hardware represents composition-layer adaptation of neutral controller actuator
actions. `:core:flight_contracts` itself has no hardware API and no dependency on any module shown.

## Source structure and dependencies

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContracts.kt` | `Vector3d`, `Quaterniond`, `GeoPoint` | Finite geometry and geographic contract values. |
| same file | `PositionControlTarget`, `GroundRelativePositionControlTarget`, `FlightControlCommand` | Explicit setpoint kinds and sequenced/deadline-bounded pilot commands. |
| same file | lifecycle/arming enums, `LocalNavigationReference`, `VehicleStateEstimate`, health/tracking/output/snapshot values | Minimal controller feedback visible to a high-level pilot. |
| `src/test/kotlin/ir/hrka/shahbaz/flightcontracts/FlightContractsTest.kt` | Contract invariant tests | Non-finite/range/timestamp/deadline rejection and target-specific invariants. |

This is a pure Kotlin/JVM module with package `ir.hrka.shahbaz.flightcontracts`, Java toolchain 17,
and no production dependency. It deliberately duplicates a small neutral view of controller types;
the dashboard adapter converts explicitly rather than leaking a controller implementation into
autopilot.

## Public surface

The contract deliberately exposes only what the current point-to-point policy needs:

- finite `Vector3d`, `Quaterniond`, and `GeoPoint` value objects;
- a controller-owned `LocalNavigationReference` and `VehicleStateEstimate` view;
- nullable one-sigma uncertainty for horizontal position/velocity, pressure-relative altitude and
  vertical velocity, and ground-relative height/vertical velocity;
- arming/lifecycle state, health issues, and target-tracking feedback;
- `PositionControlTarget` for ordinary local-NED flight;
- `GroundRelativePositionControlTarget` for horizontal local-NED hold plus range-only terminal
  vertical control; and
- sequenced, time-bounded `FlightControlCommand` values.

Constructors reject non-finite coordinates, invalid geographic bounds, negative timestamps and
sequences, inconsistent navigation-reference timestamps, and invalid command deadlines. A command
created with `FlightControlCommand.validFor` also rejects duration overflow.
Vector/quaternion norms use scale-safe magnitude calculations; quaternion normalization scales
finite components before division, preserving valid rotations even when their unnormalized
magnitude exceeds the representable range. The geometry boundary tests cover these cases.

The six estimate standard-deviation fields accept finite non-negative values. A null field means
the uncertainty is unknown, not zero; adapters must not manufacture perfect accuracy for a missing
quality field. Zero is useful for exact deterministic fixtures. Confidence-qualified flight
decisions must fit uncertainty inside a fixed operational tolerance, rather than widen a target's
tolerance as its measurements become less reliable.

Every `...ObservedAtNanos` in the estimate identifies accepted source evidence in the host monotonic
clock domain. Predicting or republishing a state does not update its observation timestamps.
Rejected outliers, duplicate frames, and transport reception time cannot rejuvenate stale evidence.
The mission uses these fields to require sustained distinct observations before phase changes and
touchdown. Pressure altitude and the independent range-derived height/rate retain separate source
timestamps and uncertainty so a landing cannot silently substitute one for the other.

`GroundRelativePositionControlTarget` deliberately carries no local-NED or barometric altitude. Its
horizontal vector must have `z == 0`, while `heightAboveGroundMeters` is the desired physical
distance between the downward sensor and observed landing surface. The composition adapter must
preserve this target as its distinct type; converting it to `PositionControlTarget` would silently
reintroduce pressure altitude into the last two metres of landing.

The module intentionally contains no USB or wire schema, Android lifecycle type, actuator action,
controller gain, estimator implementation, mission state machine, UI resource, PX4/MAVLink type,
or uORB topic. It is an internal Shahbaz interoperability boundary, not a claim of PX4 API
compatibility.

## Use

The autopilot accepts the preceding immutable controller view and returns the next command and
lifecycle request. The composition owner explicitly converts both directions:

```kotlin
val decision = autopilot.step(
    input = autopilotInput.copy(
        flightController = adaptControllerSnapshot(controller.snapshot.value),
    ),
    request = operatorRequest,
)

controller.step(
    input = controllerInput,
    command = decision.flightControlCommand?.let(::adaptControllerCommand),
    lifecycleRequest = adaptLifecycleRequest(decision.lifecycleRequest),
)
```

Adapters must preserve sequences, deadlines, monotonic acquisition timestamps, local NED axes,
quaternion direction, health meaning, and every enum case. They should be exhaustive `when`
expressions with focused tests. Do not add a dependency from autopilot to the controller merely to
avoid writing an adapter.

## Verification

```powershell
.\gradlew.bat :core:flight_contracts:test verifyFlightModuleIndependence --no-daemon
```

These tests establish DTO invariants and source-graph rules only. Controller behavior,
composition-adapter mappings, hardware transport, HIL, and flight behavior require their own test
levels. See the [PX4 compatibility and flight-readiness matrix](../../docs/PX4_COMPATIBILITY_MATRIX.md).

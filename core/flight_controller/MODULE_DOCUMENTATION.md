# Flight Controller

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:flight_controller`, package `ir.hrka.shahbaz.flightcontroller`, converts externally selected targets plus timestamped sensor/board observations into state estimates, health/tracking feedback and neutral actuator actions. It owns estimation, safety gates, cascaded feedback control and Quad-X allocation, not mission selection or USB transmission.

The implementation is PX4-inspired, not a PX4 port, EKF2 equivalent or certified real-time flight controller.

## Module Structure

[build.gradle.kts](build.gradle.kts): Android library with coroutines and Black Box integration. [Production package](src/main/kotlin/ir/hrka/shahbaz/flightcontroller) contains the engine, models, estimator, tracker and Android sensor adapter. [Test package](src/test/kotlin/ir/hrka/shahbaz/flightcontroller) contains numerical, estimator and controller regression suites.

## Files and Classes

| File / declarations | Responsibility |
| --- | --- |
| `FlightController.kt`: `FlightController`, private `DefaultFlightController` | Factory, serialized step/reset, command admission, arming/disarming, health checks and output assembly. |
| `FlightControllerModels.kt` | Finite geometry, frames, timed inputs, setpoint variants, command validity, gains/configuration, estimates, health/tracking snapshots and actuator actions. |
| `FlightControlInternals.kt`: `StateEstimator`, `PositionController`, `AttitudeController`, `RateController`, `QuadXControlAllocator` | Estimation orchestration and position → attitude → rate → motor allocation cascade. |
| `SensorEstimation.kt`: `StateEstimationConfig`, `KinematicAxisFilter`, `AxisEstimate`, `SampleDerivative` | Measurement-time filtering, uncertainty propagation, innovation checks and derivative handling. |
| `ControlTargetTracker.kt` | Confidence-aware target acquisition/release, evidence dwell and hysteresis. |
| `AndroidPhoneSensorSource.kt` | Android SensorManager lifecycle and explicit phone-to-body mounting transformation; exposes timed phone observations. |
| `FlightControllerTest.kt`, `SensorStabilityTest.kt`, `FlightNumericalBoundaryTest.kt` | Admission/safety/lifecycle, stability/timing/uncertainty and finite numerical-boundary checks. |

## Public API

`FlightController.create(config)` returns a controller with `snapshot: StateFlow<FlightControllerSnapshot>`, `step(input, command, lifecycleRequest)` and `reset()`. Supply all three step arguments explicitly; the lifecycle parameter has no default.

Important public model families in `FlightControllerModels.kt`:

| Types | Consumer role |
| --- | --- |
| `Vector3d`, `Quaterniond`, `EulerAngles`, `GeoPoint` | Validated spatial/attitude/geographic values. |
| `TimedSensorValue`, `PhoneSensorSnapshot`, `ExternalSensorSnapshot`, `FlightControllerBoardState`, `FlightControllerInput` | Independently timed phone, board and current-loop observations. |
| `RateControlTarget`, `AttitudeControlTarget`, `AltitudeControlTarget`, `PositionControlTarget`, `VelocityControlTarget`, `GroundRelativePositionControlTarget` | Explicit control primitives. Current autonomous policy uses position and ground-relative variants; the larger controller surface does not imply implemented remote piloting. |
| `CollectiveThrust`, `AxisGains`, `RatePidGains`, `VelocityPidGains`, `QuadMotorGeometry`, `QuadXMotorLayout`, `FlightControllerConfig` | Validated control tuning, thrust and motor geometry, not measured airframe calibration. |
| `LocalNavigationReference`, `VehicleStateEstimate`, `FlightControllerHealth`, `ControlTracking`, `ControllerSetpoints` | Reference/estimate, issue/readiness, target convergence and intermediate control diagnostics. |
| `NormalizedMotorOutput`, `MotorPwmActuatorOutput`, `FlightControllerActuatorAction`, `FlightControllerOutput`, `FlightControllerSnapshot` | Requested outputs/actions and feedback snapshots for the composition owner. |

`AndroidPhoneSensorSource` exposes `AndroidPhoneSensorFrame` using an explicit `AndroidPhoneSensorMounting`; its lifecycle is separate from the pure controller step.

Commands carry monotonic issue/expiry times and increasing sequence numbers. Equal sequence is only reusable with identical content. Older/conflicting, future, missing or expired commands block arming and make an armed controller fail safe. Neutral DISARM and EMERGENCY_STOP requests remain effective without a valid command.

Returned actions are requests for the composition layer, not proof that hardware acted. Fresh board state must confirm arming/disarming. Disarm suppresses motor output immediately but is not complete until a newer board observation confirms it. Reset is rejected while ARMING, ARMED or awaiting disarm confirmation.

Key estimator contracts:

- Local position is north/east/down; body frame is forward/right/down. Preserve mounting, quaternion direction and radians/metres conventions.
- References and chosen altitude source remain fixed within a controller session; reset/reference changes are not an in-flight recovery shortcut.
- State prediction time differs from accepted measurement time. Repeated or regressing source samples cannot improve freshness or target dwell.
- Uncertainty is nullable; missing accuracy is not zero. Filters apply covariance floors, Joseph-form correction and innovation checks; this is not a bias-estimating inertial EKF.
- Downward ground range and its derived vertical motion are independent from pressure/local altitude. Ground-relative targets must not be flattened into ordinary NED position targets.
- Tracking reports settling/confidence to policy; fresh independent safety/land evidence remains a separate requirement.

The controller has its own model types. [Flight contracts](../flight_contracts/MODULE_DOCUMENTATION.md) are converted by the dashboard; they are not a controller dependency.

## Dependencies

Project implementation dependency: `:core:black_box`. Public external dependency: coroutines. Android APIs serve the phone sensor source. Tests use JUnit. No autopilot, flight-contracts, hardware-connection, remote-pilot or UI dependency.

## Usage Guide

A composition owner creates one controller and serializes a dedicated loop. Provide observations with their original timestamps/quality, pass one current command and lifecycle request, publish feedback and dispatch actions through a separately owned transport. Preserve the coherent four-channel motor frame and its timestamp. Close only sensor sources owned by that runtime.

Run `./gradlew.bat :core:flight_controller:testDebugUnitTest verifyFlightModuleIndependence --no-daemon` after changes. Use synthetic clocks and independent sensor cadence; include command loss, board loss, stale uncertainty, reset while armed and disarm acknowledgment.

## Development Rules

No route selection, mission UI, USB driver or internal autonomous scheduling belongs here. Avoid blocking work on the control path and measure actual latency; strict diagnostic persistence can still affect timing. Do not describe nominal loop period as a real-time guarantee. Aircraft gains, motor mapping, mounting, watchdogs, estimator accuracy and disturbance rejection require separately authorized simulation and physical validation.

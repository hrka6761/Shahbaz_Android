# Autonomous Mission Policy

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:autopilot` implements deterministic point-to-point mission policy in package `ir.hrka.shahbaz.autopilot`. It selects controller targets and lifecycle requests; it does not estimate aircraft state, write motor pulses, access USB, or schedule its own loop. The dashboard runtime composes it with the independent controller.

The intended mission is vertical takeoff to the user's takeoff-relative cruise height, direct travel to the fixed destination, range-assisted descent, verified touchdown and disarm. This is implemented policy, not evidence of a flight-qualified aircraft or obstacle avoidance.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures an Android library. Production Kotlin is in [src/main/kotlin/ir/hrka/shahbaz/autopilot](src/main/kotlin/ir/hrka/shahbaz/autopilot); matching unit tests are in [src/test/kotlin/ir/hrka/shahbaz/autopilot](src/test/kotlin/ir/hrka/shahbaz/autopilot). The manifest adds no UI or service.

## Files and Classes

| File / main declarations | Responsibility |
| --- | --- |
| `AutopilotModels.kt`: `Autopilot`, `AutopilotModule`, input/output, request, phase, issue and configuration types | Public boundary; timestamped navigation, safety, landing and ground-range observations; validated policy limits. |
| `PointToPointAutopilot.kt`: `PointToPointAutopilot` | Mission state transitions, preflight, local reference validation, target generation, return-to-origin and completion. |
| `MotionProfile.kt`: `SymmetricMotionProfile`, `LandingApproachDescentProfile` | Acceleration-bounded motion targets and feed-forward with bounded lead. |
| `GroundRangeLandingAid.kt`: `GroundRangeLandingAid`, decision types | Range freshness/quality/tilt/continuity, terminal handover, independent vertical speed and range-loss hold. |
| `SourceEvidenceDwell.kt`: `SourceEvidenceDwell` | Accumulates settling time only from advancing accepted evidence; repeated observations cannot manufacture dwell. |
| Four corresponding `*Test.kt` files | Mission transitions, profile geometry, landing handover/loss and evidence timing regression tests. |

## Public API

Create with `Autopilot.create(flightPlan, config)` or the compatibility entry point `AutopilotModule.create`. Read `snapshot: StateFlow<AutopilotSnapshot>`; call `step(input, request)` synchronously. The default request is `NONE`. Output contains the updated snapshot, nullable `FlightControlCommand` and `FlightControllerLifecycleRequest`. There is no public reset API: a new mission policy instance is a composition-layer lifecycle decision.

Normal phases: STANDBY → PREFLIGHT → ARMING → TAKEOFF → CRUISE → LANDING → DISARMING → COMPLETED. Abort-return uses RETURN_CLIMB and RETURNING before origin landing and ABORTED; failures and emergency stop have separate handling. Requests must not bypass board-confirmed arming/disarming or current safety evidence.

Policy details important to adapters:

- Default configured envelope is 2 km and 5–120 m cruise height; model/UI positive-height validation is not preflight approval. Static plan checks are cached, while live eligibility is checked on subsequent steps.
- NED coordinates and the controller-owned local reference must agree. An independently changing GPS origin cannot replace the mission origin mid-flight.
- Preflight requires fresh navigation, controller readiness, landing observations and external safety evidence. Unknown uncertainty or unavailable evidence is not success.
- Near the surface, a distinct ground-relative target replaces pressure/local-altitude vertical control. The first valid handover arrests approach descent; consecutive independent samples establish range descent. The handover is latched; range loss holds, not pressure-based descent.
- The default 2 m engage range and 0.15 m touchdown target need physical mounting/airframe validation. They do not infer destination elevation or prove clearance.
- Touchdown needs prior airborne evidence, fresh independent ON_GROUND evidence, proximity, horizontal settling, usable vertical motion/confidence and evidence dwell, then newer board disarm confirmation.
- Completion cannot be inferred from repeated loop iterations, a range value alone, or an old controller snapshot.

See [ADR-002](../../ARCHITECTURE_DECISIONS/ADR-002-range-only-terminal-landing.md) and [API units/timing](../../API_DOCUMENTATION.md).

## Dependencies

API: `:core:flight_contracts`, `:core:model`, coroutines. Implementation: `:core:domain`. Tests: JUnit. No dependency on controller, hardware-connection, remote-pilot or feature implementations. The root independence task checks these boundaries.

## Usage Guide

The caller serializes one cycle: capture current observations → map the previous controller snapshot into contracts → run autopilot → convert its command/lifecycle exhaustively → run controller → dispatch returned hardware actions. Dashboard owns this adapter and scheduling. Explicitly supply unavailable observations when a production provider is missing; do not synthesize readiness.

Run `./gradlew.bat :core:autopilot:testDebugUnitTest verifyFlightModuleIndependence --no-daemon` from the root after policy changes. Exercise invalid inputs, stale/duplicate evidence, abort, range loss, dwell, timeout and disarm paths, not just a successful mission.

## Development Rules

Keep policy deterministic and externally clocked. Do not add transport, rendering, physical actuator writes or an internal scheduler. Preserve terminal range-only semantics and independent land detection. Defaults must fail closed. Changes to thresholds require reproducible tests and physical validation plans; no host test establishes aircraft stability.

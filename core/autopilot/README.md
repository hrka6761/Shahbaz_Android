# Shahbaz Autopilot

`:core:autopilot` is a synchronous, UI-free policy engine for Shahbaz's point-to-point mission:

1. bind the confirmed plan to the live aircraft and controller reference;
2. complete fail-closed preflight checks;
3. arm and climb vertically above the takeoff point;
4. fly the direct local-NED route at the configured cruise altitude;
5. make a bounded pressure/local-altitude approach at the destination, then hand terminal vertical
   control to the downward rangefinder at or below 2 m;
6. require sustained, independent touchdown evidence; and
7. disarm and report completion.

The module decides **what target comes next**. It consumes and emits immutable
`:core:flight_contracts` values and never imports `:core:flight_controller`, USB, PX4/MAVLink, PWM,
Android UI, or motor implementations. `:core:flight_controller` remains responsible for
estimation, feedback control, arming health, motor allocation, and low-level failsafe behavior. A
composition layer that depends on both modules owns the explicit contract conversions.

This is not flight-qualified software. The dashboard can now dispatch mission intent and present
autopilot state, but Start only requests preflight: static policy may keep the plan in `STANDBY`,
and the button never arms motors directly. Physical board actuators remain disabled by default,
the four-rangefinder profile remains disabled until its XSHUT wiring evidence is supplied, and
no production landing detector or safety-status providers are integrated. Those missing
prerequisites keep arming blocked. Do not bypass them to make a physical aircraft fly.

Read the [project overview](../../README.md) for the full Android-to-board data flow and the
[flight-readiness matrix](../../docs/PX4_COMPATIBILITY_MATRIX.md) for evidence still required.

## Source structure and dependency boundary

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/autopilot/AutopilotModels.kt` | `Autopilot`, `AutopilotModule`, requests/phases, inputs, observations, safety status, config, issues, snapshots, and output | Public synchronous policy contract and validated configuration. |
| `PointToPointAutopilot.kt` | `PointToPointAutopilot` and route helpers | Deterministic mission state machine, preflight/in-flight containment, command sequencing, local-NED route conversion, touchdown, and phase transitions. |
| `MotionProfile.kt` | `SymmetricMotionProfile`, `LandingApproachDescentProfile` | Acceleration/speed-bounded takeoff, cruise, return, and approach trajectories. |
| `GroundRangeLandingAid.kt` | `GroundRangeLandingAid`, `GroundRangeLandingDecision` | Freshness/quality/tilt/continuity/rate validation, terminal handover, range-loss hold, and range-only descent target progression. |
| `SourceEvidenceDwell.kt` | `SourceEvidenceDwell` | Confirmation windows measured from advancing accepted sensor evidence; repeated snapshots, regressions, and unobserved gaps cannot provide elapsed settling time. |
| `src/test/.../PointToPointAutopilotTest.kt` | Mission-policy tests | Static/live preflight, phases, targets, settling, timeout, abort/return, touchdown, failsafe, and emergency cases. |
| `src/test/.../MotionProfileTest.kt` | Profile tests | Triangular/trapezoidal and landing-approach boundary behavior. |
| `src/test/.../GroundRangeLandingAidTest.kt` | Landing-aid tests | Acquisition, consecutive samples, handover, rejection, loss, and recovery behavior. |

All public Kotlin declarations use package `ir.hrka.shahbaz.autopilot`. The module exposes
`:core:flight_contracts`, `:core:model`, and coroutines with `api`; it uses `:core:domain` only as an
implementation detail for geodesy. It must not depend on `:core:flight_controller`,
`:core:hardware_connection`, a feature, or `:app`. The root `verifyFlightModuleIndependence` task
guards the sibling flight-implementation edges.
The immutable plan/configuration's static validation result is computed once per autopilot
instance and reused in standby/start checks; live preflight and in-flight evidence are still
evaluated on each update.

## Mission information

The guided setup records:

- a precise live takeoff origin (captured automatically, not typed by the user);
- the destination coordinate;
- cruise altitude above the takeoff surface.

The user does **not** enter the height difference between the origin and destination. A person
cannot reliably infer it from a 2D map, and pressure altitude does not reliably describe the last
two metres above an unknown landing surface. The downward rangefinder supplies that live
ground-relative measurement during landing. The configured cruise altitude remains height above
the takeoff surface, not MSL altitude or a claimed terrain-clearance guarantee.

Speed limits, climb/descent rates, target tolerances, command lifetime, timeouts, route corridor,
and return policy are aircraft policy in `AutopilotConfig`, not routine user questions. The caller
must additionally provide fresh `AutopilotSafetyStatus` from route/airspace, landing-zone, battery,
geofence, and wind-envelope owners plus an independent `AutopilotLandingObservation`.

## State machine

```text
STANDBY -> PREFLIGHT -> ARMING -> TAKEOFF -> CRUISE -> LANDING
                                                        |
                                                        v
                                  COMPLETED <- DISARMING

active phase -- abort/policy loss/timeout --> RETURN_CLIMB -> RETURNING -> LANDING(origin)
controller failsafe -----------------------> FAILED
emergency request -------------------------> EMERGENCY_STOPPED
```

Target completion must remain `REACHED` for `targetSettleMillis` of advancing accepted position and
velocity evidence. Repeating the same estimate on a faster control loop does not advance this
clock. Missing/stale evidence, source-time regression, a source gap above the navigation freshness
budget, or a control-loop gap above the command lifetime restarts confirmation. Horizontal evidence
uses the GNSS freshness budget; vertical evidence has the separate
`maximumAltitudeEstimateAgeMillis` budget. The controller owns confidence-qualified target
entry/exit hysteresis and low-speed settling; the mission additionally requires the final profiled
command to be acknowledged for the current phase. Once takeoff becomes cruise, small altitude
fluctuations cannot change the phase back to takeoff.

Takeoff, cruise, return-climb, and return legs use rest-to-rest triangular or
trapezoidal profiles with configured acceleration and speed limits, velocity feed-forward, and
smooth acceleration/deceleration. A trajectory setpoint may lead the measured aircraft by no more
than `maximumTrajectoryLeadMeters`; if feedback shows the aircraft falling behind, feed-forward is
suppressed until it catches up. Landing begins with a similarly lead-limited,
acceleration-bounded approach descent, using local/pressure altitude only while the downward sensor
has not yet established the terminal zone. Once range handover occurs, a separate ground-relative
target is reduced no faster than `finalDescentRateMetersPerSecond` toward the calibrated landed
sensor clearance.

The return leg captures one bearing when return begins. GPS jitter near the origin therefore
cannot continuously rotate the requested heading. Corridor supervision includes the configured
confidence multiplier times horizontal position standard deviation inside the fixed corridor;
unknown uncertainty or stale position cannot certify that the aircraft is inside it. Preflight
origin checking includes the navigation accuracy radius, and timestamp uncertainty consumes the
navigation freshness budget. Board ground-range clock uncertainty similarly consumes the range
freshness budget in preflight and terminal acquisition, matching the controller's interpretation;
a nominally recent timestamp with an excessive mapping error is not fresh flight evidence.

These targets are followed by the flight controller's closed position, velocity, attitude, and
rate loops, so bounded wind disturbance is corrected from measured state instead of by open-loop
motor commands. That is not protection from arbitrary wind: fresh external policy must keep
`windWithinLimits` true. Wind outside the configured aircraft envelope blocks preflight or commits
an airborne mission to a controlled landing at its current horizontal position; it never commands
a climb while already landing. Controller failure remains a terminal failure.

Disarming requires a fresh `ON_GROUND` observation that occurred after an observed airborne state,
accepted downward-range proximity, bounded horizontal position/speed, a range-derived safe
vertical speed, and sustained confirmation time. The horizontal position/speed and ground
height/speed confidence bounds must all fit inside their configured touchdown limits; uncertainty
never increases a permissible landing radius or speed. Ground height and vertical speed come from
the shared controller estimate, not a second finite difference of raw optical readings. Accepted
source timestamps must remain fresh and advance across the confirmation window. Mission completion
then waits for a newer, fresh
board status confirming `actuatorArmed=false`; emitting a host-side Disarm action is not
completion. Pressure altitude is deliberately not touchdown evidence.

### Downward-range landing aid

Only the VL53L0X channel explicitly identified as `GROUND` is eligible for landing control. The
2 m value is a switching ceiling, not a promise that this optical sensor will acquire every surface
at exactly 2.000 m. The policy switches on the first qualifying fresh reading whose vertically
projected distance is `<= 2 m`; it never waits for floating-point equality. Acquisition arrests the
descent target at the first observed clearance and keeps that target fixed during acquisition,
rather than moving it with each noisy optical reading. Three distinct, advancing, closely spaced accepted
samples are then required before final descent starts. Validation covers sample age, the board's
binary control-eligibility indication, vehicle tilt, timestamp order, continuity/jumps, and
physically plausible range changes. Its raw finite-difference velocity remains diagnostic only;
touchdown uses the controller's estimated range velocity and uncertainty. It deliberately does not compare range with the
barometric estimate.

The handover is latched through touchdown. `GroundRelativePositionControlTarget` keeps horizontal
control in the local NED frame but expresses vertical target and feedback as height above the
landing surface. Its vertical feedback and vertical-speed estimate come from the downward sensor,
not pressure altitude. If the sensor becomes non-operational or an observation is missing, stale,
out of order, implausible, or otherwise rejected, the landing state reports
`HOLDING_FOR_VALID_RANGE` and stops advancing the descent; it does not continue a blind barometric
landing. A long source timestamp gap also freezes/rebases the descent schedule even if the caller
never supplied an explicit missing frame during the outage. Recovered and trajectory-lead-limited
samples suppress downward feed-forward; duplicate copies of the same sample preserve that decision.
A recovered sample also clears diagnostic vertical velocity until another continuous observation
arrives. Replaying an accepted acquisition with a smaller timestamp uncertainty cannot make it
fresh again: validation retains at least its originally accepted clock bound.

`VehicleStateEstimate` uncertainty is nullable for source compatibility, but null means unknown.
The production mission cannot certify a corridor or touchdown from unknown uncertainty. Unit-test
fixtures explicitly use zero standard deviation only where they represent exact simulated truth.
The default numerical budgets are configurable aircraft-policy assumptions that need measured
sensor noise, update-rate, mounting, and flight-dynamics validation; filtering does not improve the
absolute accuracy of consumer GNSS or remove barometric drift. A precision requirement the sensors
cannot substantiate must remain unmet.

The default target floor is `touchdownGroundRangeMeters = 0.15 m`. This is not universal and must
be calibrated to the physical distance from the sensor face to the landing surface when the landing
gear is carrying the aircraft; commanding zero would be geometrically wrong and may be outside the
sensor's valid range. Range at or below the separate default 0.5 m proximity limit is still only
one touchdown condition: sustained fresh `ON_GROUND` evidence, low horizontal and range-derived
vertical speed, bounded horizontal position, and prior airborne observation remain necessary
before disarm. The up, front-left, and front-right channels are dashboard telemetry only and
currently provide no obstacle-avoidance behavior.

ST describes VL53L0X as ranging **up to** 2 m under favorable conditions, not as a guaranteed 2 m
landing detector. The datasheet's representative minimum/typical ranges vary substantially with
target reflectance and ambient light, including much shorter outdoor ranges. Field of view,
sunlight, dark or angled surfaces, cover windows, dust, rotor vibration, and mounting geometry all
require physical validation. See the [VL53L0X datasheet][st-datasheet], [API manual][st-api],
[multi-device application note][st-an4846], and [cover-window guidance][st-cover-window]. If the
required landing surface cannot be acquired with enough stopping margin, the aircraft must hold or
abort under a reviewed policy; software must not manufacture a pressure-based terminal height.

An ordinary airborne abort returns to the known origin: climb in place to cruise altitude, fly home,
land, then disarm. A preflight abort cancels immediately, while an unarmed arming abort performs the
confirmed disarm path. Energy exhaustion, excessive wind, or loss of the aggregate safety feed
selects land-in-place instead of a return climb. Airborne mission/phase timeouts are one-shot
containment events: outbound phases return and return phases commit to land in place. A landing
timeout cannot bypass the ground-range gate or independently confirmed touchdown.
`EMERGENCY_STOP` is a separate explicit, latched path. Low-level controller failsafe is never
disguised as a successful abort.

## Use

```kotlin
val autopilot = Autopilot.create(confirmedFlightPlan)

// Run on the same serialized, monotonic control loop as the flight controller.
val decision = autopilot.step(
    input = AutopilotInput(
        timestampNanos = nowNanos,
        flightController = adaptControllerSnapshot(controller.snapshot.value),
        navigationFix = navigationFix,
        landingObservation = landingDetectorObservation,
        groundRange = downwardRangeObservation,
        groundRangeSensorOperational = downwardRangeLifecycle == RangefinderLifecycle.LIVE,
        safetyStatus = safetyStatus,
    ),
    request = if (startPressed) AutopilotRequest.START else AutopilotRequest.NONE,
)

val controllerOutput = controller.step(
    input = controllerInput,
    command = decision.flightControlCommand?.let(::adaptControllerCommand),
    lifecycleRequest = adaptLifecycleRequest(decision.lifecycleRequest),
)
```

The `adapt...` functions belong to the composition layer; they are intentionally not part of the
autopilot module. Shahbaz's dashboard implementation provides one concrete set in
`FlightMissionRuntime`.

Call order is intentional: the autopilot consumes the preceding controller snapshot and issues the
next bounded command. The controller then evaluates current sensor input and that decision. Execute
the controller's neutral actuator actions outside both calculations.

The app's runtime adapter owns this serialization and turns UI intent into one-shot
`AutopilotRequest` values. It also translates controller actions at the hardware boundary and
publishes `AutopilotSnapshot` for the dashboard. A consumer can use the same small API without the
dashboard: create one `Autopilot`, call `step` with fresh typed observations and the prior
controller snapshot, then pass its command and lifecycle request to one controller step.

Create/reset the flight controller for the mission before preflight and feed the same accepted
absolute location stream to the controller and autopilot. The controller now publishes its exact
captured `LocalNavigationReference`; destination NED conversion uses that reference, while
preflight rejects a reference that does not match the saved origin.

## Preflight and containment

After static mission policy accepts Start, the mission remains in `PREFLIGHT` until all of these are
current and valid:

- the plan passes distance and cruise-altitude policy;
- a fresh accurate navigation fix is near the saved takeoff origin;
- the controller's immutable local reference is available and agrees with that origin;
- the independent landing detector says the aircraft is on the ground;
- the downward rangefinder lifecycle is operational and its current ground reading is fresh and
  control-eligible;
- route/airspace, destination landing zone, energy reserve, and geofence checks pass;
- measured or forecast wind remains inside the configured flight envelope; and
- the flight controller reports the current position target can arm.

Every live gate is checked again while arming, including on the exact input that carries the
board-confirmed `ARMED` state. If any provider regresses in that interval, the mission transitions
to failure and requests disarm instead of entering takeoff.

During flight the module refreshes every command with a strictly increasing sequence and bounded
deadline, supervises the direct-route corridor and safety status, enforces phase/mission timeouts,
and contains policy failures without requesting airborne disarm. Route/LZ/geofence failures select
return-to-origin when viable; inadequate energy, excessive wind, stale/unavailable aggregate safety,
or a fault during return selects land-in-place. Neither an ordinary destination landing nor
land-in-place infers the landing surface from endpoint pressure altitude: final vertical control
still requires accepted downward range. Controller failsafe, unexpected in-flight disarm, or
timestamp regression remains an explicit terminal failure.

## Runtime boundary and remaining blockers

The Android integration provides the Start/Abort/E-STOP intent path, serialized mission/controller
execution boundary, and dashboard snapshot presentation. A production aircraft integration must
still provide all of the following before preflight can advance to arming:

- an onboard PX4/MAVLink flight path, or another reviewed single actuator authority;
- HIL validation of the implemented atomic multi-motor transport/application frame, including
  ACK/NACK, backpressure, channel-update skew, and all-or-safe failure behavior;
- reviewed, timestamp-preserving navigation and inertial sensor adapters on the serialized loop;
- battery, geofence, wind, route/airspace, and landing-zone readiness sources;
- physically verified downward ranging plus an independent/contact-based land detector;
- obstacle/terrain clearance for the full route, not only its endpoints;
- tested abort/link-loss behavior and hardware-in-the-loop/flight validation.

The Shahbaz interface-board firmware implements environmental telemetry and four typed
VL53L0X streams. Rangefinder enablement is safely off until the exact four XSHUT routes are reviewed
and recorded, and physical actuators remain off by default. Pressure may assist monitoring, but it
is not by itself a terrain or landing sensor. Until actuator authority, real downward ranging, and
the independent providers above exist and are validated, the runtime reports blockers and no
physical mission can start. The project-wide comparison and acceptance gates are recorded in
[`docs/PX4_COMPATIBILITY_MATRIX.md`](../../docs/PX4_COMPATIBILITY_MATRIX.md).

## Verification

```powershell
.\gradlew.bat :core:autopilot:testDebugUnitTest :core:autopilot:lintDebug `
  :core:autopilot:assembleRelease --no-daemon
```

Tests cover mission validation, preflight interlocks, phase settling, sequencing, touchdown,
abort/return, failsafe/emergency behavior, timestamp rejection, route geometry, and antimeridian
conversion. `GroundRangeLandingAidTest` additionally covers acquisition, handover, loss handling,
and rejection boundaries. Physical integration still requires HIL and flight testing.

[st-datasheet]: https://www.st.com/resource/en/datasheet/vl53l0x.pdf
[st-api]: https://www.st.com/resource/en/user_manual/um2039-world-smallest-timeofflight-ranging-and-gesture-detection-sensor-application-programming-interface-stmicroelectronics.pdf
[st-an4846]: https://www.st.com/resource/en/application_note/dm00280486-using-multiple-vl53l0x-in-a-single-design-stmicroelectronics.pdf
[st-cover-window]: https://www.st.com/resource/en/application_note/dm00326504-vl53l0x-ranging-module-cover-window-guidelines-stmicroelectronics.pdf

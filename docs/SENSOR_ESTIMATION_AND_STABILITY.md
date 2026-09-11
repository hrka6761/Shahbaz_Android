# Sensor estimation, uncertainty, and flight stability

This document maps the sensor path in both Shahbaz projects and explains the stability changes.
Read it with the controller, autopilot, hardware-connection, and dashboard module READMEs.
The implemented estimator is a small linear kinematic filter plus an attitude observer. It is
not PX4's aircraft EKF, and software tests do not establish flight accuracy or stability margins.

## Problem and ownership

A change in a measurement is evidence of possible motion, not proof of motion. Differencing two
noisy GPS or pressure readings can create large false velocities. Differentiating a sample held
for 200 ms using a 10 ms loop interval amplifies the problem further. A smooth display, a fresh
USB packet, or repeatedly executing the control loop does not supply new physical evidence.

Android owns state estimation, control, and mission decisions. The ESP32-S3 board owns acquisition,
sensor validity, source timestamps, transport, and actuator supervision. Keep these responsibilities
separate: do not add an undocumented board filter that changes the observation delay, and do not
convert a missing observation into a zero, a predicted measurement, or a new acquisition timestamp.

```mermaid
flowchart LR
  phone[Phone sensors / location] --> meta[Values + source time + uncertainty]
  board[Board sensor state machines] --> wire[Raw validated telemetry + device time]
  wire --> clock[Session clock mapping / ordering / age]
  clock --> meta
  meta --> estimate[State + velocity + uncertainty + accepted evidence time]
  estimate --> control[Noise-aware feedback / sample-time derivatives]
  estimate --> mission[Fresh evidence / settling / landing]
  control --> tracking[Confidence-qualified target status]
  tracking --> mission
```

## Source and consumer inventory

Paths below are relative to the Android root unless prefixed `Shahbaz_Interface_Board/`.

| Location | What it reads, changes, or decides |
| --- | --- |
| `feature/map/impl/.../MapViewModel.kt` | Requests fused high-accuracy phone location, receives callbacks and one-shot fixes, captures coordinates, provider horizontal accuracy, monotonic source time and optional timestamp uncertainty. Also sends location to compass geomagnetic correction. |
| `feature/map/impl/.../MapUiState.kt` | `PhoneLocationFix` carries acquisition metadata; `isUsableLocationObservation` rejects old, duplicate, regressing and future fixes. Map setup freezes a `FlightPlan`; it is not a position controller. |
| `app/.../MainActivity.kt` | `toAutopilotNavigationFix` preserves the provider metadata and refuses incomplete or mismatched location state. UI emissions cannot renew source time. |
| `core/compass/.../internal/AndroidCompass.kt`, `CompassMath.kt` | Read rotation-vector or accelerometer/magnetometer fallback, perform display-axis correction, circular heading smoothing and optional true-north correction. This is the cockpit/map display path; its smoothed azimuth does not feed the flight controller. |
| `core/flight_controller/.../AndroidPhoneSensorSource.kt` | Separate aircraft-frame adapter for phone acceleration, gyroscope, magnetic field, rotation vector and optional phone pressure. Preserves Android sensor timestamps, handles reported accuracy and requests unbatched callbacks on a dedicated thread. |
| `core/hardware_connection/.../internal/usb/AndroidUsbCdcTransport.kt` | Receives bytes. Receipt time is transport evidence, not measurement time. |
| `core/hardware_connection/.../internal/protocol/WireProtocol.kt` | COBS, CRC-32C, fixed v2 units, sensor fields/flags and frame decoding. CRC verifies transmission integrity; it does not establish measurement accuracy. |
| `core/hardware_connection/.../internal/protocol/BoardProtocolSession.kt` | Session tokens, sequences, acquisition-to-host clock mapping, age/future checks and synchronization error bounds. |
| `core/hardware_connection/.../internal/TelemetryStore.kt` | Validates per-sensor schema, units, physical ranges, validity/health/sequence and advancing device time; retains acquisition age and timing uncertainty. Rejected replay cannot refresh last-good data. |
| `core/hardware_connection/.../HardwareConnection.kt`, `BoardModels.kt` | Publishes typed SHT30, MS5611 and four VL53L0X observations/status. QNH-derived MSL altitude is a presentation/conversion value. |
| `feature/dashboard/impl/.../DashboardModels.kt`, `DashboardViewModel.kt` | Dashboard instruments, board lifecycle, and display-only pressure baseline. A retained/stale instrument value is not valid control input. The display pressure baseline is not a filtered state or landing detector. |
| `feature/dashboard/impl/.../FlightMissionRuntime.kt` | Samples phone/board state once per serialized iteration; explicitly maps available measurements, accuracy, timing uncertainty and controller estimate-quality fields across independent modules. |
| `core/flight_controller/.../SensorEstimation.kt` | Configurable sensor/process models, scalar position/velocity covariance filters, innovation rejection, sample-time derivative filter and continuous noise-band error shaping. |
| `core/flight_controller/.../FlightControlInternals.kt` | `StateEstimator` selects altitude source, estimates local position/velocity and independent ground range/rate, corrects attitude and filters gyro. Position and rate loops consume estimates, not raw finite differences. |
| `core/flight_controller/.../FlightController.kt` | Freshness/arming/health checks and target tracking; target completion requires sufficient confidence and sustained evidence. |
| `core/flight_controller/.../ControlTargetTracker.kt` | Confidence-qualified target entry, wider release tolerances, distinct-observation count and dwell; completion belongs to a target value, not periodically refreshed command IDs. |
| `core/flight_contracts/.../FlightContracts.kt` | Immutable estimates with units, source times and nullable standard deviations. Unknown uncertainty stays unknown across adapters. |
| `core/autopilot/.../PointToPointAutopilot.kt` | Preflight navigation quality/origin checks, trajectory lead, target settling, route confidence envelope, return heading, touchdown and disarm evidence. |
| `core/autopilot/.../GroundRangeLandingAid.kt` | Range plausibility, acquisition, terminal handover and descent schedule. Missing/late range freezes descent; repeated calls for one sample remain idempotent. |
| `core/autopilot/.../SourceEvidenceDwell.kt` | Confirmation over advancing source evidence with bounded observation/evaluation gaps. Loop time alone cannot complete a dwell. |
| `Shahbaz_Interface_Board/main/app_main.cpp` | Runs communications, sensor scheduling and independent safety supervision; scheduler work must remain bounded so sensing cannot starve the watchdog. |
| `Shahbaz_Interface_Board/components/sensor_scheduler/src/sensor_scheduler.cpp` | Shared I2C SHT3x/MS5611 state machines and scheduler; conversion timing, compensation, validity and recovery. Algorithms live in `sensor_sht30/src/sht3x_domain.cpp` and `sensor_ms5611/src/ms5611_domain.cpp`. |
| `Shahbaz_Interface_Board/components/sensor_vl53l0x/src/vl53l0x_array.cpp` | Four-role single-shot ranging, XSHUT/address initialization, status and acquisition-window handling. |
| Board `components/domain/include/shahbaz/domain/measurement.hpp`, `components/device_link/src/sensor_telemetry_publisher.cpp`, `device_frame_sender.cpp`, USB transport | Preserve observation sequence and acquisition-window midpoint through serialization, queueing and publication. Later publication cannot make an observation newer. |

SHT30 temperature/humidity and the Up/Front rangefinders are telemetry today. The board does not
contain the phone's IMU, does not run a navigation estimator, and cannot stabilize the aircraft
independently after Android/USB loss. Raw accelerometer/magnetometer data are acquired, but their
uncalibrated attitude fallback is disabled by default: manoeuvre acceleration is not gravity.
Explicit calibrated/test opt-in is available. The linear navigation filter does not claim
strapdown acceleration or bias fusion.

## Measurement and estimate contracts

`TimedSensorValue.standardDeviation` is an optional scalar one-standard-deviation measurement
error in the field's units. For a geographic point it represents horizontal metres. Android's
reported accuracy is a 68% horizontal radius; using that radius as each axis's sigma is a
conservative interpretation. Zero/absent accuracy never means perfect sensing: the configured
model is used when a usable positive sigma is unavailable.

`timestampUncertaintyNanos` describes acquisition-time uncertainty. Android location provides a
68% uncertainty when available. Board observations add two bounds: the actual acquisition-window
half-width in generic v2 field 8 (unsigned microseconds), and the clock-mapping bound (full round
trip minus board processing, assumed relative clock drift, and millisecond quantization).
These are different provenance/interpretations; using a bound as sigma in the
estimator is conservative rather than a claim of measured Gaussian clock noise. The protocol's
conservative host mapping is retained, and session changes clear the mapping and sample history.

The six common estimate-quality fields cover altitude, vertical velocity, horizontal position,
horizontal velocity, ground range, and ground-relative vertical velocity. A null field means that
quality is not established. Prediction moves the state to the current control epoch while keeping
internal accepted source timestamps unchanged. Repeating a value or rejecting an innovation cannot
refresh evidence. Published evidence times become null when age plus accepted timing uncertainty
exceeds that channel's budget. Long gaps invalidate velocity continuity.

Pressure is Pa on the wire; phone pressure is hPa; geographic coordinates are WGS-84 degrees.
Local position is NED metres and body vectors are FRD. User height is above the takeoff origin.
Android's ordinary GPS altitude is ellipsoidal and is deliberately excluded by the production map
adapter. Do not fuse it as MSL. A source is selected for altitude and retained until estimator reset,
so a temporary barometer outage cannot silently switch to a different vertical datum.

## Estimation and feedback

Each translational axis models position and velocity with a constant-velocity transition.
Continuous white acceleration defines process covariance using the actual interval between
accepted observations. Measurement variance comes from provider accuracy or explicit configured
sensor assumptions. Timing uncertainty contributes variance according to estimated motion.
The innovation is tested against its predicted variance before correction; a rejected spike cannot
renew accepted freshness. A numerically stable Joseph covariance update preserves covariance.

Systematic uncertainty floors prevent repeated correlated samples from implying unlimited
precision. The initial origin's uncertainty must also remain represented. Defaults are assumptions
for testing and calibration, not measured specifications for the assembled aircraft.

Proportional feedback uses a continuous uncertainty-based noise band. This limits reactions to
small deviations without a discontinuous motor-command step. Velocity/rate derivatives advance on
source timestamps and have a time-based low-pass cutoff. Reusing a slow sensor sample in the faster
control loop cannot multiply its derivative by the loop/sensor frequency ratio. Attitude correction
and gyro filtering use elapsed sample time; ongoing gyro data cannot indefinitely certify an old
absolute attitude observation. Range projection requires a sufficiently aligned attitude sample.

The noise band is not the target-completion tolerance. A mission cannot declare success merely by
expanding its tolerance to cover a large uncertainty. Small configured arrival tolerances can remain
unachievable with ordinary phone GPS; that is an honest outcome, not a reason to erase covariance.

## Flight-phase and landing decisions

The existing phase machine is already latched: TAKEOFF advances to CRUISE and does not return to
TAKEOFF on a small altitude decrease. The changes strengthen the evidence that allows advancement.
Target tracking qualifies position/velocity confidence and settling, and the mission additionally
requires sustained, advancing accepted observations. A duplicate snapshot or an unobserved loop
outage cannot complete the settle period.

At a requested 100 m height, the estimate may settle despite raw readings such as 99.8, 100.1 and
100.2 m. Completion still depends on the configured position, velocity, uncertainty and time
criteria. After transition, the cruise controller continues vertical feedback around the requested
height; phase latching does not disable altitude control.

The return-to-origin bearing is captured once for the return leg. Recomputing `atan2` from a
noisy position close to the origin could otherwise reverse the commanded heading while stationary.
Route monitoring checks the position confidence envelope, and cannot affirm corridor containment
when current position quality is unknown.

Ground range remains a separate vertical reference through terminal landing. Acquisition keeps a
fixed hold target instead of chasing every new range. A source gap freezes/rebases the descent
schedule, including a gap not observed by intermediate loop calls. Touchdown requires independent
landed evidence, fresh horizontal position/speed, and filtered ground range/rate with confidence
margins. A single small distance or barometric reading cannot authorize disarm.

## Rates, delays, and limits

The Android loop requests a 10 ms period; it is not a real-time scheduling guarantee. Fused location
now requests 200 ms updates, a 100 ms minimum interval and no batching, with a 1 s cached-fix limit.
The adapter rejects observations older than 1.5 s, matching the flight navigation age policy.
Android and the receiver may deliver fewer updates than requested; source-age checks remain active.
Higher requested frequency does not create independent GPS evidence or improve its physical accuracy.

Board conversion intervals, shared-bus occupancy, USB delay, phone scheduling and sensor filtering
all contribute latency. The board timestamps the midpoint between conversion-command start and
successful result-read completion, retaining it across later publication. This represents an
acquisition interval, not an exact instantaneous physical sample. The v2 payload does not carry
sensor covariance, but now carries the acquisition half-width in unsigned field 8, including
actual scheduler/bus delay. Android validates and adds this to the clock bound with saturating
arithmetic; unsigned `0xFFFFFFFF` means unbounded timing and maps to `Long.MAX_VALUE`.
Legacy telemetry without field 8 remains displayable with unknown timing
(`Long.MAX_VALUE`), which blocks flight use. Old Android builds reject the extended sensor field
sets, so update the application and firmware together. Frame header, CRC, session and actuator
formats remain Protocol v2. Calibrate sensor-noise assumptions against the selected hardware.
For MS5611, the timestamp/window belongs to pressure conversion; compensation uses a temperature
conversion cached under its own age limit. The temperature field is not evidence of a simultaneous
temperature acquisition. VL53L0X quality 100/0 is binary validated status, not measured optical
signal strength or a range-error standard deviation.

The current solution does not include a delayed-state aircraft EKF, inertial bias estimation,
magnetic-interference compensation, aerodynamic pressure compensation, terrain following, obstacle
avoidance, or a production land detector. It cannot remove persistent GNSS multipath, an incorrect
mount transform, or pressure datum drift simply by filtering harder. Physical actuator gates and
missing-provider preflight gates remain in force.

## Validation and calibration

Regression tests cover noisy stationary inputs, known motion, outliers, timestamp replay and
regression, long source gaps, stale evidence, confidence requirements and phase/landing behavior.
Board host tests exercise acquisition timestamps, scheduler progress and existing wire validation.

The completed verification run for this change passed:

- Android: 287 affected unit tests, with no failures, errors or skipped tests
  (contracts 6, autopilot 61, controller 56, hardware connection 95, map 15, dashboard 41, app 13).
  `verifyFlightModuleIndependence`, `lintDebug` and `assembleDebug` also passed.
- Board: all 17 CTest executables, the standalone Kotlin v2 protocol self-test, Python protocol,
  boot-transcript, firmware-contract, structural-safety and production-verifier self-tests passed.
  Bilingual documentation checks covered 82 files / 41 pairs. Graphics validation passed with four
  existing missing-photo warnings.
- Firmware: ESP-IDF 5.4.4 compiled and linked the ESP32-S3 image successfully; production artifact
  verification passed for the 290,336-byte image with the null actuator profile.

The combined Android command, run from the Android repository root, was:

```powershell
.\gradlew.bat :core:flight_contracts:test :core:autopilot:testDebugUnitTest :core:flight_controller:testDebugUnitTest :core:hardware_connection:testDebugUnitTest :feature:map:impl:testDebugUnitTest :feature:dashboard:impl:testDebugUnitTest :app:testDebugUnitTest verifyFlightModuleIndependence lintDebug assembleDebug --offline --max-workers=2 --no-daemon --console=plain -g .gradle-user-home
```

These are host/build results, not flight evidence. No firmware was flashed and no physical HIL or
flight tests were performed. The null actuator build does not demonstrate motor operation.

Before physical acceptance, measure the installed sensor noise and bias, actual rates, timestamp
offset/drift, range integration latency, IMU/mount axes and vibration. Tune process noise against
known motion and evaluate normalized innovations and errors on separate recorded trajectories.
Check false rejection, lag, covariance consistency, actuator saturation, and disturbance recovery
in simulation/HIL. Do not lower uncertainty floors merely to make a mission finish.

Reference semantics: [Android Location accuracy and monotonic time](https://developer.android.com/reference/android/location/Location).
For comparison, [PX4's EKF documentation](https://docs.px4.io/v1.15/en/advanced_config/tuning_the_ecl_ekf)
describes an aircraft estimator with delayed sensor fusion, sensor noise models and innovation
checks; Shahbaz's smaller filter must not be represented as that implementation.

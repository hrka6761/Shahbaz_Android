# Shahbaz

Shahbaz is an experimental Android-centered flight-planning, monitoring, and control stack for a
Quad-X aircraft. Its intended mission is simple: capture the takeoff coordinate, accept a
destination and a cruise height above the takeoff surface, climb vertically, fly a direct route,
descend at the destination, confirm touchdown, disarm, and finish the mission.

The Android application is paired with the sibling `Shahbaz_Interface_Board` firmware. Android
owns mission planning, the autonomous state machine, the prototype estimator/controller, user
interaction, and diagnostics. The ESP32-S3 interface board owns drone-side sensor acquisition,
the native USB link, protocol/session enforcement, and an optional fail-safe PWM boundary. The
board does **not** navigate or choose flight targets.

> **Safety and readiness:** the repository contains a software-tested mission policy and custom
> feedback-control prototype, not a flight-qualified aircraft. The default board firmware exposes
> no active actuators, the Android actuator path is compiled closed, the four-rangefinder hardware
> profile is disabled pending wiring evidence, and production landing/safety providers are absent.
> A valid Start request can enter preflight but cannot reach physical arming in the current product
> composition. Do not bypass these gates or interpret an APK, unit-test pass, or USB demonstration
> as authorization to fly.

## Project goal versus current capability

The target experience and the code that models it are real, but several physical-aircraft
dependencies are deliberately incomplete. This distinction is central to understanding Shahbaz.

| Area | Current state |
| --- | --- |
| Origin, destination, and cruise-height setup | Implemented in the map feature. A confirmed immutable `FlightPlan` contains fixed origin/destination coordinates and a positive height above takeoff. |
| Autonomous mission sequencing | Implemented and unit tested: preflight, arm, vertical takeoff, direct cruise, landing, confirmed disarm, abort-to-origin, containment, and emergency states. |
| Feedback controller | Implemented as a custom Android/Kotlin prototype with local-NED estimation, cascaded position/velocity/attitude/rate control, Quad-X allocation, and guarded actuator actions. It is not PX4 or an EKF and is not real-time qualified. |
| Board telemetry | Protocol v2 and typed SHT30/MS5611 telemetry are implemented. Four VL53L0X roles are implemented in firmware and Android but disabled in the default board profile until the physical XSHUT wiring is reviewed. |
| Physical motor output | Coherent four-motor protocol/PWM paths exist behind multiple gates. Both firmware and Android disable them by default, and real ESC/motor behavior is not accepted by software tests. |
| Landing | Policy implements a barometric/local-altitude approach and range-only terminal descent, but the physical downward sensor and an independent production land detector are not integrated in the default system. |
| Route safety and obstacle avoidance | Not implemented. The route is a straight endpoint-to-endpoint line; there is no terrain/building model, airspace service, collision planner, or automatic use of the Up/Front rangefinders. |
| Battery, geofence, wind, route/airspace, and landing-zone providers | Contract gates exist; production data sources do not. Their unavailable defaults correctly block arming. |
| Physical flight readiness | Not achieved. See the [PX4 compatibility and flight-readiness matrix](docs/PX4_COMPATIBILITY_MATRIX.md) for the detailed evidence gaps and acceptance gates. |

Selecting a high cruise altitude is therefore operator intent only. It does not prove clearance
over buildings, terrain, wires, legal airspace, or changing obstacles along an urban route.

## Intended mission and implemented state machine

```mermaid
flowchart LR
  plan[Capture origin<br/>Choose destination<br/>Choose height above takeoff]
  preflight[Fail-closed<br/>preflight]
  arm[Board-confirmed<br/>arming]
  takeoff[Vertical<br/>takeoff]
  cruise[Direct local-NED<br/>cruise]
  approach[Bounded altitude<br/>approach]
  range[Ground-range-only<br/>terminal descent]
  touchdown[Sustained independent<br/>touchdown evidence]
  done[Confirmed disarm<br/>Completed]

  plan --> preflight --> arm --> takeoff --> cruise --> approach --> range --> touchdown --> done
```

The observable autonomous phases are:

```text
STANDBY -> PREFLIGHT -> ARMING -> TAKEOFF -> CRUISE -> LANDING -> DISARMING -> COMPLETED
                           active abort -> RETURN_CLIMB -> RETURNING -> LANDING(origin) -> ABORTED
                    controller failure -> FAILED
                    emergency request  -> EMERGENCY_STOPPED
```

The default static policy accepts missions no longer than 2,000 m and cruise heights from 5 m
through 120 m above takeoff. The setup UI validates only that the height is finite and greater than
zero; the stricter aircraft policy is evaluated when Start is requested and is reported as a
preflight blocker instead of silently changing the plan.

Before arming, the policy also requires fresh and accurate navigation near the captured origin, a
matching controller navigation reference, an independent `ON_GROUND` observation, a fresh usable
Ground rangefinder, affirmative route/airspace/landing-zone/energy/geofence/wind status, a healthy
controller, and an actuator-capable Ready board. These are live gates and are checked again while
arming.

Takeoff and cruise use acceleration-bounded triangular or trapezoidal motion profiles, target
settling, velocity feed-forward, and a bounded trajectory lead. The cruise segment is a direct line
in the controller's local North-East-Down frame. It is not waypoint routing around obstacles.

Sensor stability and its full source/consumer inventory are documented in
[Sensor estimation, uncertainty, and flight stability](docs/SENSOR_ESTIMATION_AND_STABILITY.md).
The controller uses configurable covariance filters for position, altitude and ground range,
measurement-time derivatives, and uncertainty-qualified target tracking. Mission settling requires
advancing accepted observations; repeated snapshots and observation gaps do not prove settling.
Uncertainty can prevent arrival confirmation when requested precision exceeds sensor capability.

The follow-up [engineering review and regression coverage](docs/PROJECT_REVIEW.md) records
numerical, lifecycle, USB, logging and report-viewer corrections and the full verification scope.

During landing, pressure/local altitude guides only the approach above the terminal sensor zone.
The first sustained set of fresh, valid downward VL53L0X observations at or below the configured
2 m ceiling transfers vertical control to a distinct ground-relative target. From that handover
through touchdown, vertical target, height feedback, and vertical-speed feedback come only from
the downward range sensor. Lost or implausible range holds descent; pressure cannot silently resume
terminal landing. The default 0.15 m final target is the calibrated sensor-face-to-surface distance
with the landing gear loaded, not a universal zero-height assumption.

Disarm requires more than a short range. The policy needs prior airborne evidence, sustained fresh
independent `ON_GROUND`, bounded horizontal error and speed, safe range-derived vertical speed,
range proximity, and then a newer board status confirming the actuators are disarmed.

## Using the Android application

1. Run Shahbaz on an API 31+ Android device and grant **Precise** foreground location access.
2. Wait for a fresh origin marker from the phone's location provider.
3. Long-press the map, or use manual decimal-degree entry, to choose a destination.
4. Review the WGS-84 surface distance and select **Next**.
5. Enter a positive **cruise altitude above takeoff**. This is neither MSL altitude nor guaranteed
   obstacle clearance.
6. Use **Previous** to adjust the destination without losing the height draft, or select the second
   **Next** to freeze the current origin, destination, and height into a `FlightPlan`.
7. Connect the interface board through the ESP32-S3 native USB connector, approve Android's device
   permission prompt, and wait for the strict Ready handshake.
8. Select **Start** to submit autonomous intent. Start never writes PWM directly; policy and
   controller gates decide whether the state machine may progress.

The dashboard provides **Abort** during active phases and a separate, latched **E-STOP** action.
Ordinary abort returns toward the known origin when the policy still considers that safe; some
energy, wind, or aggregate-safety failures instead select controlled land-in-place. Emergency stop
is a distinct hazardous containment action, not a normal landing command.

The Settings button opens the diagnostics summary. From there users can list Flight Black Box
reports, inspect metadata, read/search reports in chunks, copy text, share through a scoped
`FileProvider`, export to a chosen document, and delete non-active reports.

### Maps, location, and phone sensors

- Setup uses Google Play services location, Android `Geocoder`, and a validated-network monitor.
- MapLibre renders OpenStreetMap data with the public OpenFreeMap Liberty style. No map API key is
  required, but remote styles/tiles need internet access and provider attribution stays visible.
- GPS can still provide coordinates while map content is offline; map and connectivity failures
  have explicit UI states.
- `:core:compass` selects the best available Android orientation source, corrects for display
  rotation, and reports magnetic heading, optional true-north heading, pitch, roll, accuracy, and
  calibration state. A valid location supplies geomagnetic correction.
- Location, map, and compass work are scoped to the visible flight route and stop when the app or
  route goes to the background.
- During active arming/flight/landing phases the app keeps the display awake. Backgrounding an
  active mission requests emergency containment and prevents a silent runtime restart.

## End-to-end system boundary

```mermaid
flowchart TB
  operator[Operator]
  setup[Map setup<br/>FlightPlan]
  dashboard[DashboardViewModel<br/>FlightMissionRuntime]
  autopilot[Autopilot<br/>next target / lifecycle intent]
  controller[FlightController<br/>estimate / feedback / Quad-X allocation]
  hw[HardwareConnection<br/>USB host + Protocol v2]
  board[ESP32-S3 interface board<br/>sensors + protocol + safety supervisor]
  sensors[SHT30 / MS5611<br/>optional 4 x VL53L0X]
  outputs[Optional ESC/servo PWM<br/>disabled by default]

  operator --> setup --> dashboard
  dashboard --> autopilot
  autopilot -->|neutral contracts| controller
  controller -->|neutral actuator actions| dashboard
  dashboard --> hw
  hw <-->|native USB CDC| board
  sensors --> board
  board --> outputs
  hw -->|typed telemetry/status| dashboard
```

One serialized `FlightMissionRuntime` iteration deliberately runs in this order:

1. Snapshot the latest phone sensors, GPS/safety inputs, board state, and telemetry.
2. Let the autopilot consume the **previous** controller snapshot and at most one prioritized
   operator request (`EMERGENCY_STOP > ABORT > START`).
3. Convert the neutral contract target/lifecycle request explicitly and run one controller step on
   current inputs.
4. Convert emitted Arm, Disarm, EmergencyStop, or coherent four-motor actions at the hardware
   boundary.
5. Publish the resulting mission/controller snapshots to the dashboard.

The loop is serialized with `Dispatchers.Default.limitedParallelism(1)` and defaults to a 10 ms
period. This deterministic call order is useful for tests, but an Android coroutine dispatcher is
not a hard-real-time flight runtime. Location now requests 200 ms updates (100 ms minimum) without
batching, within the default 1.5 s navigation/controller freshness window. This is a request, not
a measured or guaranteed receiver rate; late, repeated, regressing and future fixes are rejected.

## Android and interface-board protocol

`:core:hardware_connection` accepts only the native-board USB identity `VID 0x303A / PID 0x4001`.
It owns discovery, permission receivers, CDC endpoint/control-line setup, framing, session state,
heartbeats, telemetry, actuator acknowledgements, and cleanup. Neither `:app` nor a feature writes
raw USB bytes.

Protocol v2 is a `0x00`-delimited COBS stream with a fixed 22-byte little-endian header, payloads up
to 512 bytes, and CRC-32C. Every logical CDC open creates a fresh non-zero 64-bit session token.
TimeSync maps Android monotonic time to board time; session-bound commands carry the token and are
rejected when stale, future-dated, replayed, malformed, or out of sequence. Detach or DTR close/open
flushes transport queues, parser state, telemetry, sequences, token, and clock mapping.

Android publishes `BoardConnectionState.Ready` only after this sequence succeeds:

```text
exact USB device -> Android permission -> CDC open -> TimeSync/token -> DeviceInfo validation
                 -> current HeartbeatAck -> DeviceStatus -> exact StartTelemetry ACK -> Ready
```

Sensor observations preserve both USB receipt time and the board timestamp mapped into Android's
monotonic clock. Freshness uses observation time, not receipt time, so delayed data cannot be made
new merely by arriving late. Samples also preserve a clock-uncertainty bound derived from TimeSync
round trip, assumed clock drift and timestamp quantization. Per-sensor device time must advance
even when packet sequences advance; uncertainty is propagated through the flight adapters.
The updated firmware also reports each acquisition-window half-width in generic sensor field 8.
Android adds it to clock uncertainty; older telemetry without it remains visible but cannot supply
flight timing evidence. Update the Android app and board firmware together for this extension.

The board's safe default profile uses an ESP32-S3 N16R8, SHT30 at `0x44`, MS5611 at `0x77`, shared
I2C on GPIO8/GPIO9 at 400 kHz, and native USB on GPIO19/GPIO20. Four VL53L0X sensors are optional:
Ground, Up, Front-left, and Front-right. Because all power up at `0x29`, they require four verified
XSHUT lines (the current proposal is GPIO12..15) or a separately designed multiplexer before they
can be released and reassigned to `0x30..0x33`. Only Ground enters landing control; the other three
are display telemetry today.

Physical actuators are excluded from the default firmware graph. The optional profile proposes
four motors on GPIO4..7 and two servos on GPIO10/11, but requires reviewed evidence, valid unique
pins, an explicit physical backend, Kconfig enablement, and runtime board/memory validation. A
motor update uses one fixed Protocol v2 `MotorFrameCommand` containing canonical channels `0..3`;
both ends validate the complete generation and one ACK/NACK. This prevents independently delivered
partial motor frames but does not prove simultaneous peripheral-register latching or real ESC
behavior.

The board has independent heartbeat/control-command timeouts and fail-safe output handling, but it
cannot continue Android-side estimation or stabilization after phone/process/USB loss. The exact
board revision, wiring, power path, USB VBUS isolation/backfeed behavior, sensor orientation, and
actuator mapping require physical evidence. See the sibling
[interface-board English README](../Shahbaz_Interface_Board/README.en.md) and
[software architecture](../Shahbaz_Interface_Board/doc/English/11_SOFTWARE_ARCHITECTURE.en.md).

## Android module architecture

The build contains 17 modules: one deployable app, eleven core libraries, and five feature
implementations. Reusable logic points inward; `:app` owns composition and navigation.

```mermaid
graph TD
  app[":app"]
  fmap[":feature:map:impl"]
  dash[":feature:dashboard:impl"]
  settings[":feature:settings:impl"]
  reports[":feature:reports:impl"]
  details[":feature:report_details:impl"]
  autopilot[":core:autopilot"]
  controller[":core:flight_controller"]
  contracts[":core:flight_contracts"]
  hardware[":core:hardware_connection"]
  blackbox[":core:flight_black_box"]
  compass[":core:compass"]
  model[":core:model"]
  domain[":core:domain"]
  design[":core:designsystem"]
  coremap[":core:map (currently unconsumed)"]
  remote[":core:remote_pilot (placeholder)"]

  app -.-> fmap
  app -.-> dash
  app -.-> settings
  app -.-> reports
  app -.-> details
  app -.-> design
  app -.-> blackbox
  fmap --> compass
  fmap --> model
  fmap -.-> domain
  fmap -.-> design
  fmap -.-> blackbox
  dash --> autopilot
  dash --> hardware
  dash --> compass
  dash --> model
  dash -.-> controller
  dash -.-> contracts
  dash -.-> domain
  dash -.-> design
  dash -.-> blackbox
  settings -.-> blackbox
  reports -.-> blackbox
  details -.-> blackbox
  autopilot --> contracts
  autopilot --> model
  autopilot -.-> domain
  controller -.-> blackbox
  hardware -.-> blackbox
  domain --> model
  coremap --> model
```

Solid arrows represent Gradle `api` project dependencies; dashed arrows represent
`implementation`. The app's arrows are all implementation dependencies. Nodes without an incoming
runtime edge are still included Gradle modules: `:core:map` is a reusable route-map library that is
currently not consumed, and `:core:remote_pilot` is an intentionally empty future boundary.

### Module catalog

| Module | Responsibility |
| --- | --- |
| [`:app`](app/README.md) | APK, `Application`, launcher activity, manual top-level routes, permission/settings launchers, lifecycle bridging, screen-awake policy, and final dependency composition. |
| [`:feature:map:impl`](feature/map/impl/README.md) | Origin acquisition, destination selection, cruise-height setup, MapLibre UI, geocoding/connectivity, compass integration, and immutable plan confirmation. |
| [`:feature:dashboard:impl`](feature/dashboard/impl/README.md) | Board connection gate, cockpit UI, mission intent/status, embedded fixed route map, takeoff-pressure baseline, and the runtime adapter joining autopilot/controller/hardware. |
| [`:feature:settings:impl`](feature/settings/impl/README.md) | Current diagnostics summary: Flight Black Box counts, bytes, warnings/errors, refresh, and Reports entry point. |
| [`:feature:reports:impl`](feature/reports/impl/README.md) | Report list, status presentation, selection, and protected batch deletion. |
| [`:feature:report_details:impl`](feature/report_details/impl/README.md) | One report's metadata, chunked viewer/search, copy/share/export, and protected deletion. |
| [`:core:model`](core/model/README.md) | Pure-JVM `GeoCoordinate` and immutable `FlightPlan` value objects. |
| [`:core:domain`](core/domain/README.md) | Pure-JVM WGS-84/Haversine geodesy, midpoint, coordinate parsing, and deterministic formatting. |
| [`:core:compass`](core/compass/README.md) | Reusable API-21+ Android orientation/compass library with source fallback, display correction, true north, accuracy, and calibration state. |
| [`:core:designsystem`](core/designsystem/README.md) | Shahbaz Material 3 theme/tokens plus reusable Canvas compass and attitude instruments. |
| [`:core:map`](core/map/README.md) | Reusable fixed-route MapLibre component with an optional tracked-position marker; currently unconsumed by the app graph. |
| [`:core:flight_contracts`](core/flight_contracts/README.md) | Pure-Kotlin immutable DTO boundary between high-level pilot policy and controller implementations. |
| [`:core:autopilot`](core/autopilot/README.md) | Deterministic point-to-point policy, motion profiles, range handover, touchdown rules, abort/containment, and structured issue reporting. |
| [`:core:flight_controller`](core/flight_controller/README.md) | Prototype estimator, arming/health gates, cascaded feedback loops, Quad-X allocator, and neutral actuator actions. |
| [`:core:hardware_connection`](core/hardware_connection/README.md) | Standalone USB-host/Protocol v2 client, typed telemetry/status, guarded coherent motor-frame API, and board lifecycle. |
| [`:core:flight_black_box`](core/flight_black_box/README.md) | App-private durable execution reports, crash recovery, redaction, health, and report-management API. |
| [`:core:remote_pilot`](core/remote_pilot/README.md) | Empty marker reserved for a future manual/remote pilot; no control or project dependency exists yet. |

Each feature is an implementation-only module because `:app` owns the current navigation contract.
The four flight implementation modules (`autopilot`, `flight_controller`, `hardware_connection`,
and `remote_pilot`) may not acquire direct dependencies on one another; the root
`verifyFlightModuleIndependence` task enforces that rule. Neutral values and an explicit dashboard
adapter keep policy, feedback control, and USB mechanics separate.

## Source and class map

This index is the shortest path from a behavior to its implementation. Module READMEs contain the
complete public surface, invariants, usage, and focused tests.

| Area | Key files and declarations |
| --- | --- |
| App composition | `app/.../ShahbazApplication.kt` initializes Flight Black Box and activity lifecycle recording. `MainActivity.kt` owns FLIGHT/SETTINGS/REPORTS/REPORT_DETAILS routes, plan handoff, permissions/settings launchers, active-flight back behavior, and phone-to-dashboard adapters. `NavigationLifecycleOwner.kt` guarantees native map teardown. |
| Mission setup | `feature/map/impl/.../MapUiState.kt` defines typed location/speed/compass/setup state and pure reducers. `MapViewModel.kt` owns GPS, connectivity, geocoding, compass, freshness, and plan confirmation. `MapScreen.kt` renders the two-step setup and interactive map. |
| Dashboard | `DashboardModels.kt` defines phone readings, instrument data, pressure baseline, and `DashboardUiState`. `DashboardViewModel.kt` owns one `HardwareConnection` and runtime lifecycle. `DashboardScreen.kt` renders connection gates, cockpit, controls, and its fixed endpoint map. `FlightMissionRuntime.kt` is the only autopilot/controller/hardware composition adapter. |
| Shared mission values | `core/model/.../GeoCoordinate.kt` validates WGS-84 bounds. `FlightPlan.kt` validates fixed endpoints and positive cruise height. `core/domain/.../GeoMath.kt` and `GeoCoordinateFormatter.kt` own calculations and text conversion. |
| Autonomous policy | `core/autopilot/.../AutopilotModels.kt` is the public requests/config/input/output/snapshot API. `PointToPointAutopilot.kt` is the state machine. `MotionProfile.kt` generates bounded profiles. `GroundRangeLandingAid.kt` validates and latches terminal range control. |
| Neutral contracts | `core/flight_contracts/.../FlightContracts.kt` defines finite vectors/quaternions, local reference/state feedback, position and ground-relative targets, bounded commands, lifecycle, health, and tracking values. |
| Feedback control | `core/flight_controller/.../FlightControllerModels.kt` is the public model/config/action surface. `FlightController.kt` exposes synchronous stepping. `FlightControlInternals.kt` contains estimation, control cascades, PID/anti-windup, and Quad-X allocation. `SensorEstimation.kt` owns noise models, covariance filters and sample-time derivatives; `ControlTargetTracker.kt` owns confidence, dwell and hysteresis. `AndroidPhoneSensorSource.kt` adapts Android sensors. |
| Board link | `core/hardware_connection/.../HardwareConnection.kt` is the public facade; `BoardModels.kt` is its typed public contract. `internal/protocol/WireProtocol.kt` and `BoardProtocolSession.kt` own codecs/session/dispatch. `internal/usb/AndroidUsbCdcTransport.kt` owns Android USB. The remaining internal policies validate permission, receivers, handshake, maintenance, device identity, actuator commands, motor frames, and telemetry. |
| Diagnostics | `core/flight_black_box/.../FlightBlackBox.kt`, `FlightBlackBoxModels.kt`, and `FlightBlackBoxConfiguration.kt` form the public API. `internal/FbbEngine.kt`, `FbbStorage.kt`, `FbbFormatter.kt`, `FbbRedactor.kt`, and `FbbReportFileWriter.kt` implement recording, recovery, formatting, privacy, and durability. |
| Diagnostics UI | `SettingsScreen/ViewModel`, `ReportsScreen/ViewModel`, and `ReportDetailsScreen/ViewModel` are thin lifecycle/Compose layers over `FlightBlackBoxReports`; report details also owns the scoped `FileProvider` manifest and XML path. |
| Reusable UI/sensors | `core/compass` owns the `Compass` API and Android sensor implementation. `core/designsystem` owns `ShahbazTheme`, `CompassView`, and `AttitudeIndicatorView`. `core/map` owns `FlightRouteMap` but is not currently wired into either feature. |

### Data, frames, units, and ownership

- Geographic coordinates are WGS-84 decimal degrees. The confirmed origin is a fixed snapshot;
  later GPS updates are live observations and do not mutate the plan.
- User altitude is metres above the takeoff surface. It is not destination terrain elevation, MSL
  altitude, or an urban-clearance guarantee. Destination-ground height is not operator input.
- Controller position uses local NED metres: X north, Y east, Z down. Body axes are Front-Right-Down,
  and attitude quaternions map body FRD into local NED.
- Android/controller time is monotonic nanoseconds. Board sensor time is monotonic microseconds and
  is mapped through TimeSync. Wall-clock time is for report presentation, never control freshness.
- Board pressure is pascals; QNH is hectopascals. QNH-derived MSL and takeoff-relative altitude are
  Android calculations. Pressure is not touchdown evidence.
- Ground range is metres from the downward sensor face to the observed surface, projected onto the
  local vertical for control. Its derived vertical speed uses distinct range samples only.
- Motor commands are conventional PWM microseconds for exactly four configured Quad-X channels.
  UI, autopilot, and controller never write a raw USB frame.

## Navigation, lifecycle, and diagnostics

`MainActivity` uses a small explicit route enum instead of Android Navigation. The FLIGHT route
shows setup until a plan exists and the dashboard afterward. Settings -> Reports -> Report Details
is a separate diagnostics branch. Before moving between map-bearing screens the app destroys a
navigation-scoped lifecycle so MapLibre releases its native `TextureView` renderer.

The dashboard owns the board connection. `FlightMissionRuntime` borrows it and closes only its own
phone sensor source, controller loop, and mission state. Replacing an active plan is rejected;
leaving an active flight first requests controlled abort, while app backgrounding requests
emergency containment. USB permission return, detach/re-enumeration, foreground refresh, and close
are handled as explicit states rather than assumed lifecycle timing.

`ShahbazApplication` initializes a strict, deep Flight Black Box session under
`files/flight_black_box`. Producers record lifecycle, user, state, decision, navigation, USB,
warning, error, exception, crash, and recovery events through a bounded ordered writer. Reports are
append-only UTF-8 text with stable event IDs and causal fields so people and diagnostic agents can
reconstruct a session. Sensitive-key redaction and binary hashing reduce accidental disclosure,
but callers must still avoid recording private free text.

One known presentation gap remains: runtime actuator/control-loop failure is converted into
emergency mission state, but the dashboard does not yet expose the runtime-specific failure text.
Use the Flight Black Box when diagnosing that path.

## Build, run, and verify

### Toolchain

- JDK 17 and the checked-in Gradle wrapper.
- Android Gradle Plugin 9.3.1 and Kotlin 2.4.10.
- Compile SDK 37; app target SDK 36; app minimum SDK 31.
- `:core:compass` alone supports API 21+; pure model/domain/contracts modules are Kotlin/JVM.
- An API 31+ device/emulator with Google Play services for the complete setup flow.
- Internet for OpenFreeMap tiles, precise foreground location, and an OTG-capable phone plus the
  native board USB connector for physical integration.

Build the debug APK:

```powershell
.\gradlew.bat :app:assembleDebug --no-daemon
```

Run all current local unit-test families, lint, module-independence verification, and debug builds:

```powershell
.\gradlew.bat :core:model:test :core:domain:test :core:flight_contracts:test `
  :core:compass:testDebugUnitTest :core:designsystem:testDebugUnitTest `
  :core:map:testDebugUnitTest :core:flight_black_box:testDebugUnitTest `
  :core:hardware_connection:testDebugUnitTest :core:flight_controller:testDebugUnitTest `
  :core:autopilot:testDebugUnitTest :feature:map:impl:testDebugUnitTest `
  :feature:dashboard:impl:testDebugUnitTest :app:testDebugUnitTest `
  verifyFlightModuleIndependence lintDebug assembleDebug --no-daemon
```

Settings, Reports, Report Details, and Remote Pilot currently have no module-local test sources;
lint/assembly still compile their production variants. Add focused tests with any behavioral
change rather than treating an empty test task as coverage.

Install on a connected device and run the current instrumentation smoke test:

```powershell
.\gradlew.bat :app:installDebug
.\gradlew.bat :app:connectedDebugAndroidTest
```

The Android physical-actuator gate is deliberately false by default. An explicitly experimental
developer build can set `-Pshahbaz.experimentalPhysicalActuators=true`, but this opens only one
Android-side gate; it does not enable firmware PWM, create missing safety providers, validate
wiring, or make propeller operation safe.

USB attach/detach and permission denial, native endpoint compatibility, real sensor rates and
faults, display rotation, GPS loss/staleness, background containment, motor-frame ACK/NACK and
watchdog behavior, electrical/power integrity, and all flight dynamics require progressively
stronger device, bench, HIL, simulation, and controlled flight evidence. The detailed matrix in
`docs/PX4_COMPATIBILITY_MATRIX.md` is the readiness authority.

## Maintainer and AI reading guide

Read this file first, then the README of the module that owns the behavior. When changing the
system, preserve these non-negotiable boundaries:

- Separate **intended behavior**, **implemented software behavior**, and **physically validated
  capability**. Never turn a goal into a capability claim.
- `FlightPlan` contains origin, destination, and cruise height only. Do not reintroduce manually
  guessed destination-ground elevation as touchdown evidence.
- After terminal range handover, do not translate ground-relative vertical control back into
  pressure/local altitude. Missing range must hold or invoke reviewed containment.
- Keep autopilot, controller, hardware connection, and future remote pilot independent. Cross the
  boundary with neutral immutable contracts and explicit, exhaustively tested adapters.
- Keep exactly one actuator authority. UI and policy emit intent/targets; the controller emits
  neutral actions; only the hardware adapter can submit guarded board commands.
- Preserve source observation timestamps, coordinate frames, units, command sequence/deadline,
  and complete enum cases across every adapter.
- Treat Up/Front range data as telemetry until a separately specified and tested collision policy
  consumes it. A fixed height is not obstacle avoidance.
- Keep unsafe or missing evidence fail-closed. Do not replace an unavailable provider with a
  synthetic `true`, a fresh timestamp, barometric ground contact, or a relaxed actuator flag.
- Keep protocol session reset, token, freshness, ACK/NACK, coherent-motor-frame, and safe-close
  behavior inside `:core:hardware_connection` and the interface-board firmware.
- Update the root/module READMEs and focused tests whenever a public type, module edge, frame/unit,
  mission phase, safety gate, or ownership boundary changes.

For comparison with a conventional production architecture, Shahbaz's current custom loop should
not be described as PX4-compatible. A supported alternative is Android for planning/monitoring via
MAVLink/MAVSDK with a reviewed PX4 release on dedicated flight-controller hardware. The current
PX4 checkout is reference material, not a build or runtime dependency of this Android project.

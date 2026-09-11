# `:feature:dashboard:impl`

This Android library owns the post-setup flight dashboard UI and its lifecycle-aware state holder.
It consumes the independent `:core:autopilot` and `:core:hardware_connection` contracts; USB
enumeration, permission handling, Protocol v2 framing, session protection, and telemetry transport
remain wholly independent inside `:core:hardware_connection`.

It is also the application composition boundary that is allowed to see autopilot, controller, and
hardware types together. Read the [project overview](../../../README.md) for the complete mission
and current non-flight-ready status.

## Responsibilities

`FlightMissionRuntime` preserves GPS horizontal accuracy and acquisition-time uncertainty, board
clock uncertainty for each sensor, and all six translational estimate standard deviations across
the independent controller/policy contracts. Ground-range timing uncertainty also reaches the
autopilot, so it cannot accept evidence the controller considers too old. Unknown quality remains
unknown. Dashboard pressure altitude is a display conversion, not the controller estimate or
touchdown evidence. See the [sensor stability design](../../../docs/SENSOR_ESTIMATION_AND_STABILITY.md).

- Own one `HardwareConnection` and expose its strict Ready gate, typed telemetry, status, and
  recovery actions through immutable dashboard state.
- Render the adaptive instrument cockpit, fixed endpoint route, phone orientation, external sensor
  values, connection blockers, and mission intent/status controls.
- Establish one takeoff-pressure baseline per confirmed plan from a new post-Ready MS5611 sample.
- Convert app-owned phone/GPS state into controller/autopilot inputs without changing acquisition
  timestamps.
- Serialize one autopilot and one flight controller, convert neutral contracts in both directions,
  and adapt the controller's neutral actions to the borrowed board connection.
- Apply foreground/background, plan-replacement, shutdown, USB-permission, and reconnect policy.
- Keep UI callbacks intent-only: Compose never arms an actuator or writes PWM.

## Source and test structure

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/feature/dashboard/DashboardModels.kt` | `DashboardUiState`, `DashboardPhoneSensors`, `PhoneReading`, presentation helpers | Immutable screen state, pressure-altitude/baseline decisions, instrument readouts, and cardinal/orientation presentation. |
| `DashboardViewModel.kt` | `DashboardViewModel` | Sole board lifecycle owner; plan/phone/safety inputs, runtime lifecycle, mission requests, USB permission/retry, QNH, background containment, and state collection. |
| `DashboardScreen.kt` | `DashboardScreen` and private `DashboardRouteMap`/instrument/control composables | Ready gate, 70/30 responsive cockpit, embedded MapLibre map, sensor cards, and Start/Abort/E-STOP presentation. |
| `FlightMissionRuntime.kt` | `FlightMissionRuntime`, `FlightMissionInputs`, board/controller adapters | Single serialized policy/controller loop, request priority, timestamp-preserving conversions, actuator sink, shutdown, and failure escalation. |
| `src/main/res/values/strings.xml` | Dashboard strings | Connection, telemetry, controls, status, error, and accessibility copy. |
| `src/main/AndroidManifest.xml` | Empty feature manifest | It contributes no declaration. The USB-host capability comes from `:core:hardware_connection`; in the current app, `:feature:map:impl` contributes internet permission used by both maps. |
| `src/test/.../DashboardModelsTest.kt` / `DashboardPresentationDecisionsTest.kt` | Model/UI-decision tests | Altitude/cardinal/readout/layout/connection behavior. |
| `src/test/.../AutopilotControlsPresentationTest.kt` / `MissionShutdownPolicyTest.kt` | Control and lifecycle tests | Mission button states plus back/background/permission shutdown decisions. |
| `src/test/.../FlightMissionRuntimeTest.kt` | Runtime integration tests | Request precedence, adapter mappings, serialized steps, actuator rejection, timestamp preservation, range handover, and failure containment. |

Consumer-facing declarations use package `ir.hrka.shahbaz.feature.dashboard`; the Android namespace
is `ir.hrka.shahbaz.feature.dashboard.impl`.

## Public surface and dependencies

`DashboardScreen(state, onRequestUsbPermission, onRetryBoardConnection, onStartFlight,
onAbortFlight, onEmergencyStop, ...)` renders state and emits intent callbacks. `DashboardViewModel`
exposes `uiState` plus plan, phone/navigation, safety/landing, mission, host-lifecycle, board, and QNH
methods. `DashboardUiState`, `DashboardPhoneSensors`, and `PhoneReading` form the primary host
contract.

The module exposes `:core:autopilot`, `:core:model`, `:core:compass`, and
`:core:hardware_connection` with `api` because their types cross its public surface. It consumes
`:core:designsystem`, `:core:domain`, `:core:flight_contracts`, `:core:flight_controller`, and
`:core:flight_black_box` through `implementation`. It does not depend on `:core:map`: the current
screen contains its own fixed-origin/destination MapLibre renderer and does not show live vehicle
position. No core module may depend on this feature.

## Connection and presentation

`DashboardScreen` is fail-closed: instruments are not shown until `BoardConnectionState.Ready`,
which means TimeSync, DeviceInfo validation, heartbeat recovery, and the StartTelemetry
acknowledgement have all succeeded. The screen then uses
an adaptive, exact 70% instruments / 30% route-map split. Landscape uses side-by-side panes and
portrait uses stacked panes. Map load/offline errors stay inside the map pane and do not hide
working instruments.

Takeoff-relative altitude is anchored only by a new validated MS5611 sample received after the
current USB session reaches `Ready`; telemetry already present at the Ready transition is rejected
as a baseline. Once established, that baseline remains fixed for the flight plan across an ordinary
USB reconnect. Selecting a different flight plan clears and re-arms it.

Every value exposes its source and a distinct live, loading, stale, no-response, unavailable,
invalid, or error status. SHT30 temperature/humidity and MS5611 pressure/altitudes are explicitly
labelled external USB-board data. Internal phone orientation is presented as equal compass and
attitude-indicator cards. Their status-colored borders and accessibility descriptions distinguish
live, degraded, stale, and unavailable readings. A compact row beneath the cards reports compass
heading, pitch, roll, and yaw from the same retained orientation sample. The compass card uses the
reusable Canvas presentation from `:core:designsystem`.
The matching attitude card uses the shared aircraft-style Canvas indicator: its fixed roll scale and
aircraft symbol sit above a clipped sky, ground, horizon, and pitch ladder animated from the same
display-corrected phone orientation reading.

Instrument cards are rendered from stable keyed `InstrumentReadout` entries so later readings can
be added without restructuring the cockpit. Four separate cards expose the ground, up, front-left,
and front-right rangefinder roles. Board-reported disabled/absent, initializing, live, and degraded
lifecycle states are never collapsed across roles: they render as not present, loading, the current
sample state, and degraded respectively. Automatic obstacle avoidance remains outside this UI
module.

The mission-control area is a pure intent/status surface over `AutopilotSnapshot`. In `STANDBY` it
offers **Start**; active phases offer **Abort** and a distinct **E-STOP**; terminal phases are
read-only. It also presents the first fail-closed issue and the count of remaining issues. These
callbacks submit requests to the runtime integration and never arm, disarm, or write motor values
from Compose. Start enters autopilot `PREFLIGHT` only after static mission policy passes; otherwise
the mission remains in `STANDBY` with its blocker. The core policy and flight controller retain
authority over every arming gate.

## Runtime composition and landing

`FlightMissionRuntime` is the dashboard-owned composition layer. It borrows the one
`HardwareConnection` whose lifecycle remains owned by `DashboardViewModel`, owns its phone-sensor
source, and runs the autopilot and flight controller on one limited-parallelism dispatcher with a
monotonic clock. Each iteration samples one coherent input frame, lets the autopilot consume the
previous controller snapshot, runs one controller step, and only then adapts neutral actuator
actions at the hardware boundary. Synchronous actuator rejection latches a runtime failure and
requests emergency stop; an asynchronous board NACK, missing ACK, or acknowledgement backlog fails
the board link, which the next controller iteration treats as unsafe. Closing the runtime applies a
disarm or emergency action appropriate to controller state, but never closes the borrowed board
connection.

Transport exceptions are converted into explicit actuator failures, including exceptions raised
while attempting emergency containment. Runtime close releases its owned phone sources and scope
in a `finally` block even if transport fails; it remains idempotent. These paths have dedicated
regressions in `FlightMissionRuntimeTest` and do not imply that a failed USB link delivered a stop.

The same boundary adapts only the board's Ground-role rangefinder into terminal landing input. It
passes the independently mapped observation timestamp and distance to both engines, and passes the
Ground lifecycle as a separate operational flag; Up, Front-left, and Front-right remain display
telemetry. Above the terminal zone, autopilot may issue a local/pressure-altitude approach target.
After the first sustained fresh accepted Ground observation at or below 2 m, the adapter preserves
the distinct `GroundRelativePositionControlTarget`, so the flight controller's vertical height and
vertical-speed feedback come from range rather than pressure. Missing or rejected terminal range
holds descent and remains visible as a mission issue.

A control-loop exception is terminal for that runtime instance: it clears the running/prepared
state, immediately requests the hardware emergency-stop path, latches the failure, and cannot be
silently restarted. The current view model reflects the resulting emergency mission phase but does
not yet copy the runtime-specific failure text into `DashboardUiState`; diagnose that detail from
the Flight Black Box until the presentation contract is extended.

`FlightMissionRuntime.prepare()` starts acquisition and the serialized control loop without
starting a mission. `startMission()`, `abortMission()`, and `emergencyStop()` enqueue operator
intent with emergency precedence, while its `StateFlow` feeds the resulting mission snapshot back
into `DashboardUiState`. This preserves the autopilot's reusable, UI-free API and keeps both core
engines independent of Compose and Protocol v2.

## Current blockers and experimental actuator gate

The present interface-board firmware is sensor-only and advertises no usable motor channels.
Production landing detection plus route/airspace, landing-zone, energy, geofence, and wind-safety
providers are also absent. `FlightMissionInputs` defaults to explicitly unavailable observations;
it never invents safety approval or infers ground contact from pressure. Those facts are exposed as
preflight blockers, so the current dashboard cannot advance to physical arming even though its
Start intent is wired. No physical-flight claim is made.

The production/default build also passes `allowActuatorCommands=false` to the hardware connection.
Developers can compile an explicitly experimental artifact with
`-Pshahbaz.experimentalPhysicalActuators=true`, but that switch only opens the Android-side command
gate. It does not enable firmware PWM, satisfy board evidence gates, supply missing safety/landing
providers, validate wiring, or authorize propellers/flight. The property accepts only the exact
strings `true` and `false` so misspellings fail the build instead of weakening the default.

## Verification

Focused JVM tests cover adaptive layout, connection gating/recovery decisions, mission-control
presentation and shutdown policy, runtime request precedence, actuator adaptation/escalation,
timestamp-preserving sensor conversion, every external and phone presentation state,
cardinal-angle calculations, and pressure-altitude boundaries.

```powershell
.\gradlew.bat :feature:dashboard:impl:testDebugUnitTest `
  :feature:dashboard:impl:lintDebug :feature:dashboard:impl:assembleDebug --no-daemon
```

These tests use fake inputs and do not establish Android scheduling, USB, MapLibre, phone mounting,
real sensor timing, actuator, or flight behavior. Exercise lifecycle, connection/permission,
rotation, map, instrument accessibility, background containment, and board faults on an API 31+
device; continue with board HIL and the project flight-readiness gates before physical output.

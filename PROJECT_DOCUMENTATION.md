# Shahbaz project documentation

Stable system guide, reviewed 2026-09-22 against the existing checkout. Agents start with
[AI_AGENT_GUIDANCE.md](AI_AGENT_GUIDANCE.md); current evidence and unfinished work belong in
[AI_Workflow.md](AI_Workflow.md), not in capability claims here.

## Project Overview

Shahbaz is an experimental Android-centered planning, telemetry and control application for a
Quad-X aircraft. The intended mission captures a takeoff coordinate, accepts a destination and
cruise height above takeoff, climbs vertically, travels directly toward the destination, descends,
confirms touchdown, disarms and finishes. Destination-ground elevation is not a user input.

Android owns mission policy, prototype estimation/control, user interaction and diagnostics.
The separate `Shahbaz_Interface_Board` ESP32-S3 firmware owns sensor acquisition, native USB
Protocol v2 and an optional independently supervised actuator boundary. The board does not navigate
or continue Android's stabilization after phone/process/USB loss.

The application provides two-step map setup, a sensor/mission dashboard, Abort/E-STOP intent and
Flight Black Box report browsing/search/share/export. Target production users, approved operating
envelope and distribution audience are **To be defined**. Current work is engineering/bench work.

Implemented policy is not physical flight readiness: production route/airspace, landing-zone,
energy, geofence, wind and independent land-detection providers are absent. Defaults block arming;
physical actuator paths remain off. Choosing cruise height does not establish urban obstacle
clearance. There is no collision planner, terrain model or automatic avoidance from Up/front range.

## Technology Stack

These are checked-in versions, not recommendations or claims about latest releases.

| Area | Configuration/source |
| --- | --- |
| Language/runtime | Kotlin 2.4.10; JVM/Java target 17 |
| Build | Gradle wrapper 9.5.0; Android Gradle Plugin 9.3.1 |
| Android | compile SDK 37; app target SDK 36; app/library minimum 31 except compass minimum 21; model/domain/contracts are JVM modules |
| UI/state | Jetpack Compose BOM 2026.08.00, Material 3, Activity Compose 1.13.0, Lifecycle 2.11.0, coroutines 1.11.0, StateFlow/ViewModel |
| Maps/location | MapLibre Compose 0.14.0, Android OpenGL SDK 13.5.0, Google Play services location 21.4.0, Android Geocoder; OpenFreeMap/OSM map content |
| Tests | JUnit 4.13.2, AndroidX JUnit 1.3.0, Espresso 3.7.0, Compose UI tests; module-local coroutine test dependency where declared |
| Board boundary | Android USB host API, native CDC, custom COBS/CRC-32C Protocol v2; no REST server or MAVLink integration |
| Diagnostics | In-repository `core:black_box`; private UTF-8 reports and scoped FileProvider sharing |

Authorities: [version catalog](gradle/libs.versions.toml), [wrapper](gradle/wrapper/gradle-wrapper.properties),
[app build](app/build.gradle.kts), [settings](settings.gradle.kts) and each module build file.
No dependency-injection framework or Android Navigation component is used by the current app shell.

## Architecture Overview

The structure separates reusable libraries from feature implementations and app composition.
Flight implementations are independent, not separate processes. Synchronous immutable snapshots
and explicit adapters cross boundaries; [ADR-001](ARCHITECTURE_DECISIONS/ADR-001-flight-module-boundaries.md)
records the implemented choice.

```text
app: process initialization + route/lifecycle/plan handoff
  map feature -> immutable FlightPlan
  dashboard -> snapshot inputs -> autopilot(previous controller feedback)
            -> controller(current inputs + mapped target)
            -> hardware adapter -> native USB -> interface board
            -> published UI snapshots + black-box events
  settings -> reports -> report details -> black-box public storage API
```

One dashboard `FlightMissionRuntime` iteration prioritizes EMERGENCY_STOP over ABORT over START,
steps autopilot using the previous controller snapshot, maps targets, steps the controller and
dispatches its actions. The requested 10 ms coroutine period is not hard-real-time scheduling.
No feature writes USB bytes directly. The Gradle `verifyFlightModuleIndependence` task rejects
edges among autopilot, controller, hardware connection and remote pilot.

The app explicitly switches FLIGHT/SETTINGS/REPORTS/REPORT_DETAILS routes. Navigation-scoped
lifecycle destruction releases native MapLibre renderers. Foreground/route scope owns location,
compass and board work. Backgrounding an active mission requests containment; active mission
replacement/restart is not silently allowed. Dashboard owns its connection; runtime borrows it.

### Mission, estimation and landing

The phase model includes STANDBY, PREFLIGHT, ARMING, TAKEOFF, CRUISE, LANDING, DISARMING and
COMPLETED; abort may return via RETURN_CLIMB/RETURNING to ABORTED, with FAILED and
EMERGENCY_STOPPED terminal paths. Default policy limits include 2,000 m route length and 5–120 m
cruise height; UI positivity checks alone do not satisfy preflight. Fresh navigation near origin,
matching controller reference, independent ground state, usable Ground range, affirmative mission
safety and actuator-capable board state are separate gates.

Control is a custom local-NED estimator, cascaded feedback controller and Quad-X allocator, not
PX4/EKF2. Position/velocity covariance filtering retains source time and uncertainty; rejected or
repeated observations cannot renew evidence or complete settling. Altitude source stays locked
until reset to avoid switching vertical datums during outages. See
[ADR-003](ARCHITECTURE_DECISIONS/ADR-003-observation-time-and-uncertainty.md).

Landing uses pressure/local altitude only for approach. Fresh, valid projected downward range
at/below the configured 2 m ceiling arrests approach; distinct accepted evidence establishes
range-relative descent. Once handed over, pressure must not resume terminal vertical control.
Range loss holds descent. The default 0.15 m landed sensor clearance needs physical calibration;
touchdown also requires prior airborne evidence, sustained independent ON_GROUND, bounded
horizontal error/speed, safe range-derived vertical speed and newer board-confirmed disarm.
See [ADR-002](ARCHITECTURE_DECISIONS/ADR-002-range-only-terminal-landing.md).

### Data conventions and diagnostics

| Quantity | Contract |
| --- | --- |
| Coordinates | WGS-84 decimal degrees; immutable plan origin/destination |
| User altitude | Metres above takeoff surface, not MSL or destination elevation |
| Control frames | Local NED metres; body FRD; body-to-NED attitude quaternion |
| Time | Android/control monotonic ns; board monotonic us mapped per session; wall time for report presentation only |
| Pressure | Board Pa; phone/QNH hPa; display altitude is derived, not land detection |
| Range | Wire mm; control metres projected vertically; only Ground is used for landing |
| Motor generation | Exactly four canonical channels 0..3, PWM microseconds, one coherent acknowledged frame |

Black Box owns bounded ordered recording, strict durability, redaction, crash capture and recovery
under app-private `files/black_box`. App initializes it; features/controllers/USB produce events;
report features use its public repository API. `@FbbTrace` is a marker, not automatic compiler
instrumentation. See [ADR-005](ARCHITECTURE_DECISIONS/ADR-005-black-box-module-and-api-compatibility.md).

## Project Structure

```text
Shahbaz/
  AI_AGENT_GUIDANCE.md           contributor entry point
  PROJECT_DOCUMENTATION.md      stable architecture/module index
  AI_Workflow.md                current state, blockers and next actions
  API_DOCUMENTATION.md          Kotlin/USB boundary contracts
  TEST_DOCUMENTATION.md         strategy, commands and dated evidence
  RELEASE_DOCUMENTATION.md      reproducible build/release boundaries
  CHANGELOG.md                  unreleased changes and verified Git milestones
  ARCHITECTURE_DECISIONS/       retrospective records of implemented decisions
  app/                         deployable Android module
  core/<module>/               11 libraries
  feature/<feature>/impl/      5 feature modules
  gradle/                      wrapper + dependency catalog
  settings.gradle.kts          authoritative 17-module membership
  build.gradle.kts             plugins + flight independence check
```

Each included module has `MODULE_DOCUMENTATION.md`, `AI_Workflow.md`, `build.gradle.kts` and
its applicable `src/main`, `src/test` and `src/androidTest` trees. `core/`, `feature/` and feature
parent folders are groups, not additional modules. There is no `build-logic` included build.
`build/`, `.gradle*`, `.kotlin`, `.android-user-home`, local SDK settings and IDE directories are
generated/local infrastructure, not documentation or source-of-truth specifications.

## Module Responsibilities

The dependency column lists project edges only: `api` exposes a dependency to consumers;
`implementation` keeps it behind the module. External dependencies and exact file/API maps are
in each linked document. All 17 included modules are retained.

| Module and detailed guide | Purpose / ownership | Internal dependencies |
| --- | --- | --- |
| [app](app/MODULE_DOCUMENTATION.md) | Process setup, route/lifecycle ownership, permissions and plan handoff | implementation: designsystem, black_box, all five features |
| [core:model](core/model/MODULE_DOCUMENTATION.md) | Immutable validated coordinates and flight plans | none |
| [core:domain](core/domain/MODULE_DOCUMENTATION.md) | Geographic math and coordinate formatting | api: model |
| [core:flight_contracts](core/flight_contracts/MODULE_DOCUMENTATION.md) | Neutral immutable mission/controller boundary values | none |
| [core:autopilot](core/autopilot/MODULE_DOCUMENTATION.md) | Mission phases, bounded profiles, safety policy and range landing | api: flight_contracts, model; implementation: domain |
| [core:flight_controller](core/flight_controller/MODULE_DOCUMENTATION.md) | Phone sensing, estimation, feedback, target tracking and allocation | implementation: black_box |
| [core:hardware_connection](core/hardware_connection/MODULE_DOCUMENTATION.md) | USB discovery/permission/session, telemetry and guarded actions | implementation: black_box |
| [core:remote_pilot](core/remote_pilot/MODULE_DOCUMENTATION.md) | Reserved marker only; no manual-control implementation | none |
| [core:compass](core/compass/MODULE_DOCUMENTATION.md) | Standalone orientation/heading display API | none |
| [core:designsystem](core/designsystem/MODULE_DOCUMENTATION.md) | Shared Compose theme, compass and attitude views | none |
| [core:map](core/map/MODULE_DOCUMENTATION.md) | Reusable route-map geometry/rendering, currently unconsumed | api: model |
| [core:black_box](core/black_box/MODULE_DOCUMENTATION.md) | Recorder, private storage, recovery and report management | none |
| [feature:map:impl](feature/map/impl/MODULE_DOCUMENTATION.md) | Location/map, destination and cruise-height setup | api: compass, model; implementation: domain, designsystem, black_box |
| [feature:dashboard:impl](feature/dashboard/impl/MODULE_DOCUMENTATION.md) | Instruments and sole flight implementation adapter/runtime | api: autopilot, model, compass, hardware_connection; implementation: domain, flight_contracts, flight_controller, designsystem, black_box |
| [feature:settings:impl](feature/settings/impl/MODULE_DOCUMENTATION.md) | Diagnostics summary and reports entry | implementation: black_box |
| [feature:reports:impl](feature/reports/impl/MODULE_DOCUMENTATION.md) | Report listing, selection and protected deletion | implementation: black_box |
| [feature:report_details:impl](feature/report_details/impl/MODULE_DOCUMENTATION.md) | Chunked reading/search, share/export and single-report deletion | implementation: black_box |

Controller and hardware retain their own public models; dashboard explicitly converts them to
neutral policy contracts. Do not assume that every flight implementation directly imports
`flight_contracts` merely because the overall design uses neutral contracts.

## Development Standards

- Kotlin official style (`gradle.properties`); PascalCase declarations/files and lowerCamelCase
  functions/properties, consistent with the owning module. Avoid unrelated renames.
- Most packages use `ir.hrka.shahbaz...`; compass uses `ir.hrka.compass`; the intentionally
  unchanged recorder API uses `com.shahbaz.flightblackbox`. Namespace, directory and public
  package are related but not interchangeable.
- Shared model/domain/contracts remain Android-free JVM code. Keep algorithms/policies testable
  apart from Android transport and UI. A `ViewModel` manages lifecycle/state, not wire codecs.
- Match Gradle `api` versus `implementation` to actual exposed types. Dependency versions live
  in the catalog. Do not add cycles, duplicate hardware owners or implicit service locators.
- Preserve acquisition metadata, uncertainty, units and complete enum mapping across adapters.
  Noisy or unavailable sensing must not become affirmative safety evidence.
- No local secrets or full private flash/report dumps in commits. Follow Black Box redaction and
  scoped report access; source/test presence does not prove device behavior.
- Use [testing](TEST_DOCUMENTATION.md), [release](RELEASE_DOCUMENTATION.md) and
  [agent guidance](AI_AGENT_GUIDANCE.md) for change-specific workflow. Current hardware evidence,
  open accuracy issues and the latest verified image belong in [AI_Workflow.md](AI_Workflow.md).

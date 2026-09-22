# Testing documentation

Read [guidance](AI_AGENT_GUIDANCE.md) and the affected module documents before running tests.
Test commands below describe the existing project; the 2026-09-22 documentation migration itself
does not execute software builds, hardware operations or flight tests.

## Testing Strategy

Separate deterministic JVM logic, Android instrumentation, integration and physical evidence.
Use regression tests at the owner of a behavior, then widen validation for cross-module contracts.
Follow units, source timestamps, safety state and failure recovery through each adapter.

| Layer | Existing scope / required evidence |
| --- | --- |
| JVM model/domain/contracts | Finite geometry, geographic bounds, time/deadline overflow, immutable plans, pure math |
| Android local unit tests | Controller numeric/estimation boundaries; mission/landing/dwell; USB codec/session/policies; logging/storage; map/dashboard and diagnostics presenters |
| Instrumentation | App package smoke; dashboard equal-card sizing at constrained widths, RTL and font scales; real lifecycle/permissions need device evidence |
| Integration/bench | Android-to-board handshake, sequence/CRC/time mapping, device lifecycles, sensor validity and non-actuating cleanup |
| Aircraft validation | Electrical, calibrated sensing, propulsion, independent safety providers, timing, simulation/fault HIL and qualified flight program; not achieved |

## Unit Testing Rules

Test success, rejected input and state transitions: NaN/infinity/overflow, geographic and range
boundaries, stale/future/repeated samples, unknown uncertainty, confirmation gaps, cancellation,
backpressure, IO failure and late results. Repeated loop execution must not create physical
observation evidence. Use controllable clocks and coroutine scheduling; do not sleep for correctness.

Add a focused regression with a behavioral fix. Keep features outside USB codecs and storage
internals; use public boundaries or existing test seams. Empty test tasks do not establish coverage.
`core:remote_pilot` currently has no behavior/test suite; diagnostics presenters do have tests.

Run the complete existing local debug gate from the Android root:

```powershell
.\gradlew.bat testDebugUnitTest :core:model:test :core:domain:test :core:flight_contracts:test verifyFlightModuleIndependence lintDebug assembleDebug --max-workers=2 --no-daemon --console=plain --continue
```

For the already provisioned local cache, optionally add `--offline -g .gradle-user-home`.
Offline is not a bootstrap procedure. Focused example:

```powershell
.\gradlew.bat :core:hardware_connection:testDebugUnitTest :feature:dashboard:impl:testDebugUnitTest verifyFlightModuleIndependence --no-daemon
```

## UI Testing Rules

Instrumentation compilation and device execution are separate gates. With an authorized API 31+
device/emulator selected, run:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest :feature:dashboard:impl:connectedDebugAndroidTest --no-daemon
```

Record API/OEM/orientation/font scale/locale/build, and distinguish unavailable hardware from an
app error. Cover equal-size environmental and distance cards despite long labels/changing values,
readable semantics, narrow widths, RTL, permissions, location disabled/lost/stale, route changes,
native-map teardown, back/background containment and USB permission/reconnect.

Settings/reports/details have presenter unit tests but no dedicated Compose test source currently.
Test real document-provider export, FileProvider sharing, process restart and constrained storage
on devices; host temporary-file tests do not establish OEM filesystem behavior.

## Integration Testing Rules

The board repository owns its CTest, Python HIL and ESP-IDF tools. Do not run a flash/actuator
command from historical prose without current authorization, identity, backup and config review.
Programming COM9 UART and native COM12 USB are last-observed roles, not fixed universal port names.
Use one powered USB cable; never combine unreviewed power paths.

For an authorized repeat of the existing three-role bench test, re-enumerate native USB and use
the board's recorded command from its artifact handoff:

```powershell
python -B artifacts/range_bringup_20260922_1910/capture_bench_channels.py --port COM12 --seconds 20 --expected-board-issues 0x12ff0
```

Run that only from the board checkout against the identified mask7 image; replace the port with
its current assignment. The runner bans actuation, checks framing/CRC, sequences, timestamps,
three expected roles plus environmental sensors, absent Front-right, disabled actuators and
DISARMED cleanup. It changes no rates and stops telemetry. Four-role `--require-rangefinders`
is not a valid three-role acceptance criterion. A generic environmental HIL pass is not range proof.

Android Ready requires exact identity, permission/open, TimeSync/token, DeviceInfo validation,
fresh heartbeat, DeviceStatus and matching StartTelemetry ACK. Test resets/detach and stale-session
rejection, late/corrupt/reordered frames, role lifecycle transitions, source-age retention, saturation,
recovery and clear user retry states. Physical actuators require a separate reviewed test plan.

## Coverage Expectations

No reviewed line/branch percentage or mutation threshold is established: **To be defined**.
Coverage/mutation/fuzz reports are pending, not implied by test count. Maintain traceable requirements
and boundary/fault cases for parser, commands, estimator, mission transitions, touchdown, state
ownership and storage. Finite host tests cannot certify all aircraft environments.

Physical acceptance additionally needs measured wiring/supply/backfeed, mounted sensor noise/bias/
axes/latency, optical surfaces/light/tilt/crosstalk, actual Ground and auxiliary cadence, calibrated
pressure, independent land/safety providers, exact actuator ordering/watchdog/brownout response,
simulation with delays/drop/bias/freeze injection, process/USB failure HIL and qualified controlled
flight testing. Do not erase uncertainty floors or loosen freshness merely to make a test finish.

## Recorded Evidence — Not Rerun by This Migration

| Date | Observed scope | Limits |
| --- | --- | --- |
| 2026-09-11 review record | 406 Android tests; independence, lint, debug assembly; 675 tasks | Debug software gate, not device/flight certification |
| 2026-09-21 full Android gate | 408 tests across 43 XML suites, zero failures/errors/skips; 675 tasks; 4m51s; lint and debug APK | Local `build/android-final-gate-20260921.log` still contains BUILD SUCCESSFUL; preserve source/date association |
| 2026-09-22 dashboard gate | 45 unit tests, lint/debug assembly and two sizing-test compilation | Connected sizing tests not executed |
| 2026-09-22 board suite | 18 CTest executables, firmware contract, 29 production verifier fixtures, ESP-IDF 5.4.4 null-backend build/flash | Source/image hashes in artifact handoff; not actuator proof |
| 2026-09-22 19:29–19:30 UART | 40 s; three LIVE roles, valid raw11/eligible100; zero reported I2C failures; environmental sensors online | Sampled UART observer, not exhaustive optical accuracy or USB delivery |
| 2026-09-22 19:32 native USB | 712 samples: Ground126/Up22/Front-left23/SHT30 40/MS5611 501; no packet/sequence/timestamp/quality errors; Front-right absent | PC protocol reception only; phone rendering, pressure accuracy, fourth role and fault-HIL still open |

The full historical 408 total comprises app13, autopilot63, compass30, designsystem5, black_box13,
controller63, hardware98, core:map5, model5, domain18, contracts7, dashboard45, map-feature15,
report-details12, reports11 and settings5. Treat this as a dated result, not a permanent suite size.
Unit XML/output reports and build artifacts are generated and may expire; run relevant gates
again for changed code. Latest board artifacts and image identity are indexed in
[AI_Workflow.md](AI_Workflow.md).

## Documentation Validation

For documentation-only work, check all 17 module pairs, required headings, real local links,
obsolete-document references, explicit unknowns and current/historical evidence separation.
Compare source/build/configuration hashes and Git index with the captured starting state; do not
run Gradle or touch hardware just to validate Markdown. Record the completed check in the workflow.

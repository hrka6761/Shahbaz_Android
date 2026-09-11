# Engineering review and regression coverage

This review covers first-party code in the Shahbaz Android application and the sibling
`Shahbaz_Interface_Board` firmware. Existing sensor-stability work was preserved and independently
checked; see [sensor estimation and timing](SENSOR_ESTIMATION_AND_STABILITY.md). Vendored SDKs,
generated build files, and the reference PX4 repository were not modified.

## Scope and corrections

| Area | Review outcome |
| --- | --- |
| `core/flight_controller`, `core/flight_contracts` | Reject non-finite controller limits and non-representable variance models; normalize large finite geometry without overflowing intermediate squares; preserve first-observation timing uncertainty in the filter and fixed origin; reject invalid predictions atomically; evaluate only the locked altitude source. |
| `core/autopilot` | Retain acquisition-time uncertainty when range snapshots repeat, invalidate range-derived speed across source gaps, and cache immutable mission validation. Existing arming, phase, corridor and touchdown gates remain in place. |
| `core/hardware_connection` | Bind queued actuator/safety commands to the originating USB attachment, recheck readiness and output bounds/age at dispatch, and snapshot mutable servo batches. |
| `core/flight_black_box` | Stop event admission before terminal footers, serialize metadata updates, make close idempotent, preserve UTF-8 at report chunk boundaries, and stream recovery over committed event headers. |
| `feature/dashboard/impl` | Convert actuator transport exceptions into explicit failures; containment must not throw recursively, and close must release owned sensors even when transport fails. |
| `feature/report_details/impl` | Reserve pages before asynchronous reads; cancel obsolete metadata/text/search work; ignore late results and late IO failures; report recoverable errors; debounce search; move export file/provider IO off the UI thread. |
| `feature/reports/impl`, `feature/settings/impl` | Handle storage failures without crashing or leaving busy state set; ignore obsolete refresh results/errors; serialize list reads with deletion; reload after partial deletion failures; reconcile active-report selection. Deletion auditing remains coupled to the storage action. |
| `feature/map/impl` | Keep per-fix telemetry but log the READY state transition only when the state actually changes. Existing permission, original-timestamp and stale-fix gates remain intact. |
| App composition, shared model/domain, compass and design system | Reviewed lifecycle wiring, public input validation, geometry, source selection and presentation boundaries. Existing focused tests are part of the complete Android verification command below; no broad refactor or dependency upgrade was needed. |
| `core/remote_pilot` | Reserved marker module with no runtime behavior; no artificial tests or implementation were added. |
| Board USB, main loop, safety supervisor and actuator backends | Recover COBS framing after a partly sent frame expires; reclaim expired queued telemetry; bound receive work so safety service can progress; enforce the control watchdog before accepting late commands; validate pulse duration against PWM period and avoid integer overflow in duty calculation. |
| Board sensors, protocol reference, diagnostics and production configuration | Retain paired acquisition-timing semantics and existing fail-closed hardware gates; include sensor/protocol/diagnostic tests and a null-actuator firmware build in verification. |

## Performance changes with identifiable work removed

- Black-box metadata no longer writes and forces the same active pointer twice per update.
- Recovery no longer reads the entire report into one string or treats event IDs mentioned in
  arbitrary report content as committed records.
- A locked altitude source avoids building a source map and converting unused measurements on
  each control iteration. Immutable mission validation is not recomputed each step.
- Repeated report pagination taps share one in-flight page; a 200 ms search debounce avoids
  full-report scans for intermediate keystrokes. Export does not perform bulk IO on the UI thread.
- The firmware services a bounded amount of incoming USB data per callback/main-loop slice.
  Expired telemetry cannot consume all transmit slots while newer data waits for service.

These are algorithmic/work-count and scheduling improvements, not measured claims about phone
battery life, real-time deadlines, motor response, or flight precision.

## Verification commands

Run the complete Android debug unit-test/build checks from the Android repository root:

```powershell
.\gradlew.bat testDebugUnitTest :core:model:test :core:domain:test :core:flight_contracts:test verifyFlightModuleIndependence lintDebug assembleDebug --offline --max-workers=2 --no-daemon --console=plain --continue -g .gradle-user-home
```

The offline command uses the already provisioned local SDK, JDK and dependency cache. It is not a
fresh-machine bootstrap command. Android JVM tests cover pure policies and controlled coroutine
scheduling; they do not exercise Android USB devices, sensor drivers or document providers.

Board host verification includes the production USB transport compiled against small test fakes,
in addition to sensor, actuator, scheduler, protocol and safety-supervisor executables. Follow the
sibling board README for CTest, standalone Kotlin protocol tests, Python validation and the
ESP-IDF firmware build/production-artifact check.

## Verification snapshot

The review added 47 Android regression tests. The combined verification run passed all **406
unit tests** with zero failures, errors or skipped tests, plus `verifyFlightModuleIndependence`.
The full command completed successfully on 2026-09-11: `lintDebug` and `assembleDebug` passed
across all Android modules (675 actionable tasks: 634 executed, 41 up-to-date). The generated
`app/build/outputs/apk/debug/app-debug.apk` is 110,820,459 bytes. This is a debug build, not a
signed production release or evidence of physical flight readiness.

| Module | Passing tests |
| --- | ---: |
| `app` | 13 |
| `core/autopilot` | 63 |
| `core/compass` | 30 |
| `core/designsystem` | 5 |
| `core/flight_black_box` | 13 |
| `core/flight_controller` | 63 |
| `core/hardware_connection` | 96 |
| `core/map` | 5 |
| `core/model` | 5 |
| `core/domain` | 18 |
| `core/flight_contracts` | 7 |
| `feature/dashboard/impl` | 45 |
| `feature/map/impl` | 15 |
| `feature/report_details/impl` | 12 |
| `feature/reports/impl` | 11 |
| `feature/settings/impl` | 5 |

Board verification passed all **18 CTest executables**, standalone Kotlin compilation with
warnings treated as errors and its protocol self-test, Python protocol/boot/contract/safety/verifier
checks, and bilingual documentation validation (82 files / 41 pairs). The ESP-IDF 5.4.4 ESP32-S3
null-profile image built and passed production-artifact verification at **290,544 bytes**. Graphics
validation passed with four existing missing physical-photo warnings. The sibling board's
`TEST_RESULTS.en.md` and `TEST_RESULTS.fa.md` record the board commands and limits.

Relative Markdown links in all 23 first-party Android documentation files and both repositories'
Git whitespace checks also passed.

## Readiness boundary

No physical arming gate was relaxed, no firmware was flashed, and no HIL or flight test is implied
by these changes. The default null-actuator image and Android build remain non-flying software
configurations. Sensor calibration, mounted-aircraft validation, disturbance testing and physical
landing/safety-provider integration remain necessary; automated tests cannot certify an aircraft.

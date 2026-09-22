# Project workflow and handoff

Reviewed: 2026-09-22 (Asia/Tehran). Read [agent guidance](AI_AGENT_GUIDANCE.md) first and
[stable documentation](PROJECT_DOCUMENTATION.md) for architecture. This replaces the old
temporary flight-stack checklist and scattered development-state notes.

## Current Phase

Experimental implementation plus non-actuating sensor/USB integration. Software mission/control
paths exist; aircraft readiness is not achieved. The latest task is **documentation-only
standardization in the Android Shahbaz repository**. No source, Gradle graph, firmware or hardware
operation is part of that migration.

Working checkout: `D:\Projects\Personal\Shahbaz`, `master`, baseline
`0532adb049dbe3f6507092ba092344128dc2fa9e` plus intentional staged/unstaged changes.
The independent board checkout is `D:\Projects\Personal\Shahbaz_Interface_Board`, last recorded
baseline `d772d52cebdcc09e667f596055b4e9bbaa44de98` plus its own changes. Recheck before use.

## Completed Tasks

- Existing 17-module source/build structure analyzed; stable/module documents, workflow records,
  testing/API/release guides and retrospective ADRs established. Legacy documentation was
  replaced without changing architecture. All migration acceptance checks passed below.
- Previously implemented fixed-origin mission setup, point-to-point phases, neutral flight
  boundaries, range-only terminal landing, observation-time/uncertainty propagation and
  fail-closed preflight/actuator gates. These are not new features of the documentation migration.
- Previous review hardened numeric boundaries, actuator admission, report cancellation/deletion,
  black-box durability/recovery, USB timing and lifecycle containment.
- `Flight_black_box` Gradle module rename to `core:black_box` is committed; public
  `com.shahbaz.flightblackbox` remains intentional.
- Dashboard environmental/altitude cards have equal allocation and fixed two-line title/value
  slots; range cards share size in a 2x2 layout, not four columns. Two Compose size regressions
  were compiled, not executed on a device.
- At 2026-09-22 19:29–19:32, the board's explicit three-role sensor-only image passed actual
  UART acquisition and native USB delivery. Ground/Up/Front-left work; Front-right remains absent.

## Current Task

Documentation migration is complete. All module pairs/root guides exist, retrospective ADRs record
implemented choices, old first-party documents were backed up and removed, and structural/link/
preservation checks passed. No software build or hardware test was rerun for these prose changes.

The next product task, not performed by this documentation request, is **phone dashboard verification** using
the already tested sensor-only board image. A PC receiving Protocol v2 samples does not prove
that the installed phone APK renders them.

## Next Tasks

| Priority / owner | Work | Acceptance evidence |
| --- | --- | --- |
| 1 — operator + dashboard/hardware modules | Remove PC cable, attach phone to native USB, grant USB permission, inspect all four cards | Fresh phone log/screenshot and exact APK identity; three live readings, Front-right absent; no source timestamp or permission errors |
| 2 — device testing | Execute app smoke and dashboard sizing instrumentation | API/device/build identity, results for narrow widths, large font, RTL, changing values; compilation alone does not close this |
| 3 — board hardware owner | Repair/retest Front-right/GPIO15 branch | Isolated identity and optical tests, then explicitly include mask bit 8 in a reviewed rebuilt image; distinguish sensor from harness fault |
| 4 — sensor hardware owner | Resolve approximately 444.5 hPa pressure | Actual chip/model, saved PROM/D1/D2, trusted local absolute-pressure reference; no speculative factor-of-two correction |
| 5 — integration | USB permission denial, detach/re-enumeration, reset and old-session rejection | Recorded device scenarios; the successful cable move is not full reconnect fault-HIL |
| 6 — verification | Requirements traceability, measured coverage/mutation analysis, sustained fuzzing/sanitizers | Reproducible reports and reviewed gaps; no numeric coverage target is currently approved |
| 7 — architecture/safety owner | Decide production custom-stack scope versus dedicated flight-controller integration; supply safety/land providers | Explicit authority/design, independent evidence and scenario tests before any actuation |

Further prerequisites: real bus voltage/pull-ups/power/backfeed evidence; sensor mounting, optical
surfaces/light/tilt/crosstalk and four-role timing; simulation and fault injection; propulsion
bench/actuator watchdog tests under separate authority; only then a reviewed controlled flight
program. Coverage tooling, supported sanitizer setup and a cross-process SITL adapter remain
**To be defined**. A board I2C recovery early-return may leave SDA driven low; this is an open
review item, not an established explanation of the removed branch's fault.

## Important Decisions

- Keep mission, controller, USB and future manual-pilot implementations independent; dashboard is
  the explicit adapter ([ADR-001](ARCHITECTURE_DECISIONS/ADR-001-flight-module-boundaries.md)).
- Do not ask for destination-ground elevation; retain range-only terminal descent and independent
  touchdown evidence ([ADR-002](ARCHITECTURE_DECISIONS/ADR-002-range-only-terminal-landing.md)).
- Preserve acquisition time, unknown uncertainty and source freshness
  ([ADR-003](ARCHITECTURE_DECISIONS/ADR-003-observation-time-and-uncertainty.md)).
- Keep strict native USB/session ownership and non-actuating defaults
  ([ADR-004](ARCHITECTURE_DECISIONS/ADR-004-native-usb-and-actuator-authority.md)).
- Keep the renamed Black Box module's public API package compatible
  ([ADR-005](ARCHITECTURE_DECISIONS/ADR-005-black-box-module-and-api-compatibility.md)).

These are records of existing implementation, not new architecture changes. Approval of a
production aircraft architecture or adoption of PX4/MAVLink remains **To be defined**.

## Known Issues

- Default Android/board configurations cannot arm a physical aircraft. Missing safety providers
  and independent land detection are deliberate blockers, not values to replace with `true`.
- Phone display, permission/reconnect lifecycle, hardware accuracy and flight dynamics remain
  unverified beyond the narrow recorded bench results.
- Front-right is absent in compiled bench mask `7`; reconnecting it alone will not enable it.
- Pressure around 44,450 Pa passes transport/schema checks but requires physical/model validation;
  pressure-derived MSL/relative altitude is not established as accurate.
- Auxiliary ranging was roughly 1.2 Hz versus requested 500 ms cadence; UART sample age reached
  1.19 s. Ground was about 6.3 Hz. Do not silently relax Android freshness or claim deterministic
  control timing from this small test.
- Runtime-specific actuator/control-loop failure text is not separately presented in the dashboard;
  inspect mission state and Black Box diagnostics. Remote pilot remains a placeholder; `core:map`
  is implemented but unconsumed.
- Logging is explicit; annotation-only automatic instrumentation is not implemented. Coverage,
  mutation, long-running fuzzing and aircraft acceptance are not established by host test counts.

## Recent Changes

| Date / evidence level | Change or result |
| --- | --- |
| 2026-09-11 recorded review | 406 Android unit tests plus lint/build/module independence; source changes later committed on 09-12 |
| 2026-09-21 recorded Android gate | 408 tests, 43 suites, zero failures/errors/skips; lint, debug assembly and independence passed; log `build/android-final-gate-20260921.log` |
| 2026-09-22 earlier dashboard gate | 45 dashboard unit tests, lint, assembly and instrumentation compilation passed; connected sizing tests not run |
| 2026-09-22 board bring-up | 18 CTest executables, contract checks, 29 verifier fixtures, fresh ESP-IDF build/flash, 40-second UART and 20-second native USB passed |
| 2026-09-22 documentation task | Replace old document system; preserve all existing non-documentation changes and staged state; no new software/hardware pass claimed |

Detailed strategy/evidence limitations are in [TEST_DOCUMENTATION.md](TEST_DOCUMENTATION.md).

## Current Architecture Status

There are 17 included Gradle modules; no module was added or removed by documentation work.
Three are Android-free JVM modules; remaining libraries/app follow their existing Android
configuration. Only dashboard composes the flight implementations. The board is a separate
sensor/optional-actuator peripheral, not a standalone flight controller. There is no production
obstacle avoidance, wind/route provider, manual takeover, redundant aircraft estimator or
independent stabilization after phone loss. Host algorithms are not PX4 equivalence evidence.

## Hardware Handoff — Last Recorded, Not a Live Port Check

At 2026-09-22 19:32 the sensor-only image remained installed and COM12 was closed after telemetry
was stopped; board DISARMED, armed=false, all actuator fields zero. No motors were operated.

| Item | Recorded identity/configuration |
| --- | --- |
| Programming UART | COM9, CH343 `1A86:55D3`, serial `5C37190911` |
| Android protocol endpoint | Native USB COM12, `303A:4001`, serial `SHAHBAZ-S3-N16R8` |
| ESP32 | S3 revision 0.2, MAC `e8:3d:c1:f1:9f:b4`, 16 MiB flash / 8 MiB PSRAM |
| Sensor wiring | SDA8/SCL9; XSHUT Ground12 / Up13 / Front-left14 / Front-right15 |
| Installed bench profile | Explicit `VL53L0X_SENSOR_ONLY_BENCH=y`, `VL53L0X_ENABLE=y`, mask `7`; null actuators; open-drain XSHUT; warnings retained `0x12ff0` |
| Image | 294,880 bytes; SHA-256 `af6f78eadef519f22dde9bd275c32c18ed16c4e543c80a3906549a2712894e63` |
| ELF identity | `884f7daea07f6c8d33040d24a7f4b946fce48c2b843fea650f804c9e28551974`; boot prefix `884f7daea` |

Normal firmware source defaults still disable ranging. Do not overwrite the working bench image
using an old disabled-range build merely to repeat completed work. Firmware changes require the
separate board task, current source/config verification and current device identity.

The 20-second native capture received 126 Ground (59–98 mm), 22 Up (52–64 mm), 23 Front-left
(71–88 mm), zero Front-right, 40 SHT30 and 501 MS5611 samples. All range raw status values were
11 with binary eligibility 100. All 712 sensor samples and framing/sequence/timestamp checks
passed. This proves narrow sensor/PC transport behavior, not calibrated dimensions or phone UI.

Evidence: sibling
[`artifacts/range_bringup_20260922_1910/HANDOFF.md`](../Shahbaz_Interface_Board/artifacts/range_bringup_20260922_1910/HANDOFF.md),
`bench_boot.log`, `bench_uart_summary.json`, `bench_channels_20260922_193207.log`, effective
`bench_sdkconfig` and image/map/ELF hashes. USB transcript SHA-256:
`e917b93d3eb23525e210065d8ccad0a29c55d19a28e5ede9e36a5f8423b0749c`.

Full flash was backed up before app-only writes; bootloader/partitions/NVS were preserved.
Backup SHA-256 `163280b21e998aedb20bf80062c15d7f009421aeadee66e5278fa62df628a07a`;
archived rollback app SHA-256 `c1ee24bc58dc41df79e7074e950a0e89fd612cd959cce23066cc2d3963e29856`.
Full flash can contain private NVS data: keep it local, not indiscriminately committed/uploaded.
Earlier bare-board, removed-branch, disabled-range and pressure observations remain in the board's
dated artifact handoffs, not as competing current instructions here.

## Documentation Migration and Recovery

The old system comprised root `README.md`, 17 module `README.md` files, four `docs/*.md` files and
`TEMPORARY_FLIGHT_STACK_CHECKLIST.md` (23 files). They are documentation only; their useful design,
API, testing, integration and outstanding-task content moved into this system. Generated caches,
vendored assets, source comments, build/IDE configuration and project metadata are not cleanup targets.

A byte-for-byte verified ZIP of all 23 original working-tree documents, including uncommitted
content, was created before removal:
`C:\Users\HAMIDREZA\.codex\backups\Shahbaz-documentation-20260922-1952.zip`.
SHA-256: `27c02ffc1bed9a7476b905476dcc9bfbc1a961d09423dfb8e64dcd2729f855e4`.
Committed originals also remain in Git. The ZIP is local recovery material, not a required checkout
dependency. Restore selected documents only after comparing current work; do not blanket overwrite.

| Old responsibility | New authoritative home |
| --- | --- |
| Root README architecture/user guide | Project/API/release documentation and root workflow |
| Module README | Same module's MODULE_DOCUMENTATION.md + AI_Workflow.md |
| Temporary flight-stack checklist | This workflow, testing guide and sibling artifact handoffs |
| Project engineering review | Testing evidence, changelog and affected module guides |
| PX4 compatibility/readiness matrix | Explicit architecture limits here/project guide and physical acceptance gates in test guide |
| Sensor estimation/stability notes | Controller/autopilot/hardware guides, API contract and ADR-003 |
| Black-box integration map | Black Box/app/report module guides and ADR-005 |

Migration acceptance: **complete, 2026-09-22**.

- Created 46 Markdown documents: seven root guides, five retrospective ADRs and 17 module pairs.
- Verified all required root/module/ADR sections, balanced code fences, valid UTF-8 and all 284 local links; no broken targets.
- Removed exactly the 23 verified legacy documents after checking every original against the ZIP; uncommitted documentation is recoverable there.
- Confirmed all 189 inventoried non-documentation files are byte-for-byte unchanged; no source/configuration/build files were added or removed. Existing staged/unstaged work remains intact.
- Confirmed Git index and HEAD match the pre-migration baseline. No commit or push was requested or performed.
- Checked whitespace and obsolete local links; no production source/configuration reference to a removed document was found.
- No Gradle, connected Android, serial-port, firmware or flight validation was executed by this documentation task. Historical results above retain their original scope.

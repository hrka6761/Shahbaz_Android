# Board Hardware Connection

Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [project documentation](../../PROJECT_DOCUMENTATION.md), [wire/API reference](../../API_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:hardware_connection` is a UI-free Android USB host library in `ir.hrka.shahbaz.hardwareconnection`. It discovers the ESP32-S3 native CDC endpoint, requests permission, establishes a Protocol v2 session, maps board observations to host time and exposes typed telemetry and guarded actuator commands.

The programming UART/COM bridge is not the Android protocol endpoint. Connection Ready establishes session/transport readiness, not sensor accuracy or permission to fly.

## Module Structure

[build.gradle.kts](build.gradle.kts) and the [manifest](src/main/AndroidManifest.xml) configure the library. [Production package](src/main/kotlin/ir/hrka/shahbaz/hardwareconnection) exposes two public files and internal protocol/USB/policy helpers. [Tests](src/test/kotlin/ir/hrka/shahbaz/hardwareconnection) cover typed models and pure protocol/policy logic; real Android USB ownership needs device tests.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `HardwareConnection.kt` | Public lifecycle/facade, observable state, serialized session ownership, transport orchestration and command results. |
| `BoardModels.kt` | Configuration, connection states, board identity/capabilities, sensor values, ranging status/lifecycle and actuator requests/results. |
| `internal/protocol/WireProtocol.kt` | Wire IDs, COBS framing, CRC, bounded accumulation, safe encoding and strict decoding. |
| `internal/protocol/BoardProtocolSession.kt` | Attachment-scoped sequence/session tokens, replay checks, clock mapping and prioritized traffic. |
| `internal/usb/AndroidUsbCdcTransport.kt` | UsbManager device/interface/endpoint selection, control transfers, reader and bulk writes. |
| `internal/usb/CdcSessionPolicy.kt` | CDC line coding and DTR session policy. |
| `internal/UsbPermissionPolicy.kt` | Reconciles permission against actual attachment; stale broadcasts do not authorize a different device. |
| `internal/ReceiverRegistration.kt` | Registration and rollback on partial failure. |
| `internal/HandshakePolicy.kt`, `DeviceInfoValidator.kt` | Retry/Ready progression and board memory/identity/fatal-versus-advisory checks. |
| `internal/MaintenancePolicy.kt` | Heartbeat/status/time-sync scheduling, grace periods and deadlines. |
| `internal/TelemetryStore.kt` | Schema/flag validation, per-source sequence/acquisition-time acceptance, QNH, age/uncertainty and range authority. |
| `internal/ActuatorCommandGuard.kt`, `QuadXMotorFrameValidator.kt` | Explicit authority, command freshness, pulse bounds and complete canonical motor channels 0–3. |
| Corresponding policy/protocol/model `*Test.kt` files | Deterministic framing, validation, ordering, timing, USB policy and actuator gate regressions. |

## Public API

`HardwareConnection` exposes connection and telemetry StateFlows. Its operations include `start`, `refresh`, `stop`, `retry`, `requestPermission`, `setQnh`, `armActuators`, `sendMotorPulses`, `sendServoPulses`, `disarmActuators`, `emergencyStopActuators` and `close`. Use typed results and state transitions; a successful queue operation is not a physical measurement or board confirmation.

Public models in `BoardModels.kt` are grouped by boundary:

- `ShahbazBoardUsbIdentity`, `HardwareConnectionConfig`, `BoardUsbDevice`, `BoardDeviceInfo`: discovery/configuration and validated identity.
- `BoardConnectionState`, `BoardDisconnectReason`, `BoardLinkError`, `BoardLinkErrorCode`: lifecycle and recoverable/fatal connection reporting.
- `SensorState`, `SensorSample`, `SensorSampleQuality`, `SensorError`: current validity, retained observation and quality/provenance.
- `Sht30Telemetry`, `Ms5611Telemetry`, `Vl53l0xTelemetry`, `RangefinderRole`, `RangefinderLifecycle`, `RangefinderLifecycleStatus`, `ShahbazControlEligibility`: typed per-role/environmental observations.
- `RawSensorSample`, `SensorKey`, `RawSensorField`, `RawSensorFieldType`: validated raw sensor schema; not permission for feature-owned wire parsing.
- `BoardDeviceStatus`, `BoardLinkDiagnostics`, `BoardTelemetrySnapshot`: aggregate status/diagnostics and latest per-source views.
- `BoardPulseBounds`, `BoardMotorPulse`, `BoardServoPulse`, `BoardActuatorCommandResult`, `BoardActuatorRejection`: guarded actuator values and explicit admission outcomes.

Defaults select native USB VID/PID `303A:4001` and disable physical actuation. Session token, attachment generation, handshake validation and time synchronization prevent stale data/commands from a prior attachment from acquiring authority. Close/stop must preserve the disarm/cleanup policy.

Telemetry rules:

- Use [API_DOCUMENTATION.md](../../API_DOCUMENTATION.md) for exact frame IDs, fields and units; this module is the Android parser of a shared board contract.
- Sensor field 8 carries the acquisition-window half-width in microseconds (`0xFFFFFFFF` means unbounded); the sample timestamp is the window midpoint, not publication/USB receipt time. Missing/unbounded timing maps to unknown uncertainty (`Long.MAX_VALUE`), not fabricated precision.
- Clock mapping includes uncertainty and a 100 ppm drift assumption. That assumption is not oscillator calibration.
- Per-sensor sequence and device acquisition time must advance. A host millisecond tie can be accepted when device acquisition time genuinely advances; a new sequence alone cannot legitimize the same old measurement.
- Legacy readings may be displayed without becoming control-eligible. Lifecycle/status, freshness, timing and range quality remain separate.
- Ground, Up, Front-left and Front-right are stable roles, including when one is absent. Accepted range statuses are explicitly interpreted (raw 0/11 eligible, eligibility 100); 30–2000 mm is the current bounded range contract. Eligibility is not a statistical confidence interval.
- Online is not the same as LIVE, and LIVE is not obstacle avoidance or calibrated range accuracy.
- Pressure is in Pa and QNH must be consistent; an implausible pressure must not be fixed by hiding a transport-valid sample or guessing the sensor model.

## Dependencies

Only project implementation dependency: `:core:black_box`. Public external dependency: coroutines. Android USB/platform APIs are used directly; no AndroidX, Compose, autopilot or controller dependency.

## Usage Guide

Own one connection at a clear lifecycle boundary; collect flows with the UI lifecycle, expose permission/retry/connection errors and close the owner once. Map telemetry to controller observations only in the dashboard adapter, retaining acquisition time, uncertainty, role and validity. Do not share a serial endpoint concurrently with a PC probe.

Run `./gradlew.bat :core:hardware_connection:testDebugUnitTest verifyFlightModuleIndependence --no-daemon`. Host tests do not exercise Android permission prompts, OEM USB detach, power delivery or a physical board. For the last board image and sensor-only test, use the [root handoff](../../AI_Workflow.md); do not flash firmware as a documentation check.

## Development Rules

Keep framing and model validation bounded and fail-closed. Sensor warnings do not automatically invalidate transport, but cannot be suppressed to authorize actuation. Maintain explicit actuator enablement and a complete four-motor frame. Do not add screen strings, flight policy, controller gains or hidden motor writes. Any wire change requires matching board/Android contract fixtures and documentation.

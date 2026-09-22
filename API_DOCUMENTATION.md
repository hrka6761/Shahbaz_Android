# API and integration contracts

Shahbaz exposes in-process Kotlin APIs and a custom USB device protocol, not HTTP/REST endpoints.
Read [project architecture](PROJECT_DOCUMENTATION.md) and each owning module's public API section.
This guide records existing contracts; it does not add a server or change wire formats.

## API Structure

| Boundary | Entry points and ownership |
| --- | --- |
| Mission values | `GeoCoordinate`, `FlightPlan` in [model](core/model/MODULE_DOCUMENTATION.md) |
| Neutral policy/control | Immutable targets, feedback, lifecycle and bounded commands in [flight_contracts](core/flight_contracts/MODULE_DOCUMENTATION.md) |
| Mission decisions | `Autopilot` / `PointToPointAutopilot`, synchronous step plus snapshot in [autopilot](core/autopilot/MODULE_DOCUMENTATION.md) |
| Feedback control | `FlightController` and controller-owned inputs/actions/snapshots in [controller](core/flight_controller/MODULE_DOCUMENTATION.md) |
| USB/telemetry | `HardwareConnection`, `BoardConnectionState`, `BoardTelemetrySnapshot` in [hardware_connection](core/hardware_connection/MODULE_DOCUMENTATION.md) |
| Compass | `Compass.create`, `start/stop`, readings/availability and geomagnetic input in [compass](core/compass/MODULE_DOCUMENTATION.md) |
| Diagnostics | `FlightBlackBox`, `FlightBlackBoxReports`, configuration and immutable report/event types in [black_box](core/black_box/MODULE_DOCUMENTATION.md) |
| UI composition | Feature screen/ViewModel callbacks; [dashboard runtime](feature/dashboard/impl/MODULE_DOCUMENTATION.md) owns cross-flight-type conversion |

Call the owning public interface; `internal` USB codecs, estimator algorithms and storage engines
are not cross-module APIs. Autopilot does not import the controller. Both sides' equivalent-looking
types must be adapted explicitly, preserving all units, timestamps, uncertainty, enums and actions.

## USB Endpoint and Handshake

The Android transport accepts native device VID `0x303A`, PID `0x4001`. Programming UART is not
this endpoint. Native CDC interfaces/endpoints and control lines are resolved by
`AndroidUsbCdcTransport`; feature code does not select endpoints or send bytes.

```text
device -> permission -> CDC open -> TimeSync/session -> validated DeviceInfo
       -> current HeartbeatAck -> DeviceStatus -> matching StartTelemetry ACK -> Ready
```

The fresh nonzero 64-bit session token and monotonic clock mapping bind commands to the attachment.
Detach or logical close/open clears parser/queues, telemetry, sequences and clock/session state.
Queued actuator work is bound to its originating attachment and revalidated at dispatch.

`HardwareConnection` exposes `connectionState` and `telemetry` StateFlows; lifecycle methods
`start`, `refresh`, `stop`, `retry`, `requestPermission`, `close`; `setQnh`; and gated actuator
methods `armActuators`, `sendMotorPulses`, `sendServoPulses`, `disarmActuators`,
`emergencyStopActuators`. Stop/close retains safe-disarm behavior. Presence of these methods is
not authorization to call them during sensor-only work.

## Protocol Message Surface

Source authority:
[WireProtocol.kt](core/hardware_connection/src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/protocol/WireProtocol.kt),
[BoardProtocolSession.kt](core/hardware_connection/src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/protocol/BoardProtocolSession.kt)
and the sibling board's protocol implementation. Protocol v2 is zero-delimited COBS with a 22-byte
little-endian header, up to 512 payload bytes and four-byte CRC-32C. Internal enum availability
does not mean every message is exposed through the public Android facade.

| Messages | Wire IDs | Purpose |
| --- | --- | --- |
| DeviceInfo request/response | `0001/0002` | Validate board identity, memory, warnings and capabilities |
| Start/Stop telemetry; SetSensorRate | `0010/0011/0012` | Streaming/session and addressed sensor-rate control |
| SensorSample | `0020` | Typed sensor instance, sequence, source timestamp, validity, quality, health and fields |
| DeviceStatus request/response | `0030/0031` | Safety/link/armed/sensor state; extended range lifecycle |
| Heartbeat/ACK; Ping/Pong | `0040/0041; 0042/0043` | Liveness and diagnostic exchange |
| TimeSync request/response | `0050/0051` | Session establishment and monotonic clock mapping |
| CommandACK/NACK; ProtocolError; SafetyState | `0060/0061/0062/0063` | Acknowledgement, rejection and status signaling |
| EmergencyStop; Disarm | `0070/0071` | Tokenless safety override semantics, never ordinary flight targets |
| ArmRequest/ArmConfirm | `8000/8001` | Gated lifecycle transaction |
| Actuator/Motor/Servo/ControlMode/MotorFrame | `8010..8014` | Declared actuator family; coherent four-motor frame is `8014` |

See source for exact payload offsets, priorities and allowed session stages; do not independently
reimplement framing from a prose table. The coherent motor generation has canonical channels 0..3,
one sequence/deadline and one ACK/NACK. It does not prove physical simultaneous PWM latching.

## Data Models and Units

| Sensor/field | Wire contract | Android interpretation |
| --- | --- | --- |
| SHT30 sensor 1 instance 0 | field1 signed milli-C; field2 unsigned milli-percent | Temperature C, relative humidity percent |
| MS5611 sensor 2 instance 0 | field3 signed Pa; field4 signed milli-C | Pressure/temperature; QNH-derived MSL altitude |
| VL53L0X sensor 3 instance 0..3 | field5 unsigned mm | Ground, Up, Front-left, Front-right respectively |
| Range field6 | unsigned raw `RESULT_RANGE_STATUS[6:3]`, 0..15 | Raw device diagnostic, not normalized ST API RangeStatus |
| Range field7 | unsigned 0 or 100 | Binary Shahbaz control eligibility, not signal strength/confidence percentage |
| Generic field8 | unsigned acquisition-window half-width, us | Adds timing uncertainty; `0xFFFFFFFF` means unbounded |

Current range policy accepts raw codes 0/11 and 30–2000 mm for eligibility; these are implemented
limits, not guaranteed optical range. Schema-valid optical failures remain sensor state rather
than poisoning the USB session. Extended role lifecycle is authoritative: disabled/absent,
initializing, live or degraded. A late sample cannot make a non-live role live.

Android validates schema/types, finite/range constraints, flags, health, role, advancing sequence
and source time. It preserves last-good values separately from current failure/stale state.
Field8 is removed as generic metadata before sensor-specific fields are validated. Legacy packets
without timing width can display with unknown uncertainty but cannot provide flight timing evidence;
older app decoders can reject extended field sets. Pair compatible app and board versions.

### Observation versus receipt

Board timestamps represent an acquisition window midpoint, not USB publication. MS5611 pressure
uses cached temperature under a separate age bound; its temperature field is not a simultaneous
conversion guarantee. Host mapping adds round-trip/drift/quantization uncertainty. Android location
and IMU keep original monotonic source times. Unknown covariance/accuracy is not zero uncertainty.
Prediction and display refresh cannot renew accepted physical evidence.

GPS geographic altitude is not substituted for barometric MSL by the production map adapter.
Controller altitude reference is locked until reset; Ground height/range-derived rate stay separate.
`GroundRelativePositionControlTarget` must not be converted to an ordinary pressure/local-Z target.

## Error Handling

- Connection states expose stop/discovery/permission/open/validation/Ready/failure instead of
  assuming USB availability. Retry belongs to the connection owner, not parallel feature clients.
- Framing/header/CRC, unexpected priority/stage, unknown message, stale/future/replayed timestamps,
  wrong session, schema or mismatched ACK are validated independently. Treat NACK reason text as
  a diagnostic, not automatic proof of a motor action.
- Sensor failures retain explicit cause and last-good observation; an absent role is not a zero
  distance. Display availability does not establish eligibility for landing/control.
- Actuator submission rechecks config, board capability, Ready state, attachment generation,
  bounds and timing. Runtime transport failures produce containment state; do not bypass them.
- Model constructors reject invalid programming inputs; report presenters expose recoverable IO
  errors, clear pending state and ignore obsolete completions. Preserve cancellation semantics.

## Usage Rules

App forwards intent to the dashboard. Dashboard owns one connection and runtime, observes flows,
adapts snapshots and sends only controller-authorized actions. Report features use
`FlightBlackBox.reports(context)` for metadata, chunks, search and protected deletion, not paths
constructed from user input. Details owns scoped file sharing/export; active reports cannot be
deleted. Logging hooks return causal references; do not log tokens, raw packet bytes or private
free text. For exact method contracts and examples, use the linked module documents.

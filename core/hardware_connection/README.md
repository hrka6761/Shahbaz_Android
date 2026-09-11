# `:core:hardware_connection`

Sensor timing is part of the public contract: `SensorSample.timestampUncertaintyNanos` retains a
nonnegative combined timing bound in addition to acquisition and receipt times. TimeSync accounts
for unknown transport asymmetry using the full round trip minus board processing, adds a configured
`HardwareConnectionConfig.relativeClockDriftPartsPerMillion` (default 100 ppm), and includes
millisecond quantization. These are
model assumptions requiring hardware validation, not sensor covariance received over v2.
Generic sensor field 8 is unsigned acquisition half-window microseconds. `TelemetryStore` validates
its uniqueness/type and adds it to clock uncertainty with overflow saturation. Unsigned
`0xFFFFFFFF` denotes an unbounded interval and maps to `Long.MAX_VALUE`. Legacy samples
without field 8 retain display values but have `Long.MAX_VALUE` timing uncertainty and cannot enter
flight estimation. Deploy the updated app and firmware together; older clients reject extended
field sets. The v2 framing and command formats are unchanged.
`TelemetryStore` rejects non-advancing per-sensor device time and regressing mapped host time even
with a newer packet sequence. The last good sample retains its original age; mapping ties within
one host millisecond are allowed when device microseconds advance, but controller deduplication
conservatively treats equal mapped timestamps as one observation. Session reset clears this history.
The library validates raw observations; filtering belongs to the flight controller. See the
[sensor stability design](../../docs/SENSOR_ESTIMATION_AND_STABILITY.md).

A standalone, UI-free Android USB-host library for the companion
`shahbaz_interface_board`. It discovers only the board's native TinyUSB CDC identity
(`VID 0x303A`, `PID 0x4001`), owns USB permission and attach/detach handling, performs Shahbaz
Protocol v2 setup, and publishes typed link and sensor state. It has no dependency on the Shahbaz
app, feature modules, AndroidX, Compose, activity, fragment, or view API. It depends on
`:core:flight_black_box` for audit events and exposes Kotlin coroutines `StateFlow` in its public
contract.

The library remains telemetry-only by default. Actuator commands are available only when
`HardwareConnectionConfig.allowActuatorCommands=true`, the Protocol v2 session is Ready, and the
board reports an actuator-capable runtime profile.

## Place in the complete Shahbaz system

This module is the only Android boundary to the companion interface-board firmware. It sits below
the dashboard/runtime composition and above Android's USB APIs:

```text
DashboardViewModel / FlightMissionRuntime
        | typed connection state, telemetry, and guarded actuator requests
        v
:core:hardware_connection                         (this module)
        | Android USB Host + Shahbaz Protocol v2 over native CDC-ACM
        v
Shahbaz_Interface_Board / ESP32-S3 firmware       (companion repository)
        | I2C sensor acquisition and optional fail-safe PWM
        v
SHT30, MS5611, optional 4 x VL53L0X, optional ESCs/servos
```

The Android app and feature modules never own a `UsbManager`, endpoint, raw frame, session token,
or wire sequence. Conversely, this library does not know about coordinates, `FlightPlan`, mission
phases, route geometry, autopilot policy, stabilization, or Compose. The dashboard-owned
composition adapter translates typed board observations into flight-controller/autopilot inputs
and translates neutral controller actions into the guarded methods exposed here.

In the companion board's safe default profile, native USB plus SHT30 temperature/humidity and
MS5611 pressure/temperature acquisition are the active product path. Firmware support for four
VL53L0X roles is implemented but disabled by default until the sensor wiring and independent XSHUT
routes have reviewed evidence. Firmware PWM support for four motors and two servos is also
implemented but compiled out of the default `null`-actuator profile. Consequently, a normal board
reports zero active actuator channels, while Android still models optional rangefinder lifecycle
and actuator capability so an explicitly validated future profile can be represented without a raw
protocol escape hatch.

Neither the board firmware nor this transport library navigates the aircraft, consumes origin or
destination coordinates, sequences the mission, or detects buildings. The Up, Front-left, and
Front-right rangefinders are currently telemetry only; they do not provide obstacle avoidance. The
Ground role is the sole range input adapted by the dashboard runtime for terminal landing. A chosen
cruise height is therefore not proof of urban obstacle or terrain clearance.

For a sibling checkout, the firmware overview is available in the
[Shahbaz Interface Board English README](../../../Shahbaz_Interface_Board/README.en.md), with the
exact protocol contract in
[`doc/English/12_USB_PROTOCOL.en.md`](../../../Shahbaz_Interface_Board/doc/English/12_USB_PROTOCOL.en.md).

## Source and test structure

All supported consumer declarations are in `ir.hrka.shahbaz.hardwareconnection`. Everything under
`internal` is an implementation detail and may change without preserving source compatibility.

| Path | Main classes/functions and responsibility |
| --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/HardwareConnection.kt` | `HardwareConnection`, the public facade and lifecycle owner. It discovers the exact board, coordinates permission/open/handshake/maintenance, publishes `StateFlow` state, serializes guarded commands, tracks ACKs, and closes the link safely. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/BoardModels.kt` | Public contract: `HardwareConnectionConfig`, `BoardConnectionState`, `BoardTelemetrySnapshot`, typed SHT30/MS5611/VL53L0X values, rangefinder roles/lifecycles, device/status/diagnostic models, and guarded actuator request/result types. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/protocol/WireProtocol.kt` | Protocol v2 constants and message vocabulary, COBS, CRC-32C, bounded frame accumulator, frame codec, safe request builders, and strict response/payload decoders. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/protocol/BoardProtocolSession.kt` | One attachment's parser, outbound/inbound modulo-`u32` sequences, session token, time mappings, priority-aware replay window, and command encoding. Detach resets all session state. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/usb/AndroidUsbCdcTransport.kt` | Direct `UsbManager` adapter: exact VID/PID discovery, CDC interface/endpoint selection, control transfers, generation-scoped reader, bulk I/O, and DTR/RTS handling. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/usb/CdcSessionPolicy.kt` | Pure policy for CDC line coding and logical DTR session transitions. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/UsbPermissionPolicy.kt` | Reconciles permission broadcasts with authoritative attachment and `UsbManager.hasPermission` state. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/ReceiverRegistration.kt` | Transactional registration/rollback for permission and USB lifecycle receivers. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/HandshakePolicy.kt` | Pure decisions for retrying/expiring TimeSync and advancing the staged Ready handshake. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/DeviceInfoValidator.kt` | Validates Protocol v2, ESP32-S3 identity, memory/capability facts, and known fatal/advisory board issue bits. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/MaintenancePolicy.kt` | Periodic heartbeat/status/time-sync decisions, heartbeat expiry, sensor deadlines, and detach/re-enumeration grace policy. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/TelemetryStore.kt` | Per-sensor validation and state, mapped observation timestamps, staleness/no-response recovery, QNH-derived altitude, rangefinder lifecycle, and bounded unknown-sensor retention. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/ActuatorCommandGuard.kt` | Global opt-in, Ready-state, runtime-capability, queue, freshness, and pulse-bound checks for actuator requests. |
| `src/main/kotlin/ir/hrka/shahbaz/hardwareconnection/internal/QuadXMotorFrameValidator.kt` | Requires exactly one copy of channels `0..3`, an active four-channel board, and valid PWM values before a coherent motor frame can be queued. |
| `src/main/AndroidManifest.xml` | Declares USB Host as optional, keeping installation possible on unsupported devices so the API can report a typed failure. |
| `src/test/kotlin/.../internal/protocol/WireProtocolTest.kt` | Golden frame, codec, parser, session, freshness, replay/reordering, payload, and ACK/NACK contract tests shared conceptually with firmware. |
| `src/test/kotlin/.../internal/TelemetryStoreTest.kt` | Typed sensor parsing, timing, lifecycle, timeout/recovery, QNH, range, and unknown-sensor retention tests. |
| `src/test/kotlin/.../internal/usb/CdcSessionPolicyTest.kt` | Logical CDC session and control-line policy tests. |
| `src/test/kotlin/.../internal/UsbPermissionPolicyTest.kt`, `HandshakePolicyTest.kt`, `MaintenancePolicyTest.kt`, `ReceiverRegistrationTest.kt`, `DeviceInfoValidatorTest.kt`, `ActuatorCommandGuardTest.kt`, and `QuadXMotorFrameValidatorTest.kt` | Focused permission, handshake, maintenance, registration, device-validation, actuator-gating, and complete motor-frame tests. |
| `src/test/kotlin/.../BoardModelsTest.kt` | Public configuration, value-object, and boundary invariant tests. |

The module depends only on `:core:flight_black_box` internally and exposes Kotlin coroutines because
`StateFlow` is part of the public API. It has no dependency on `:core:autopilot`,
`:core:flight_controller`, a feature, or `:app`; that separation prevents transport code from
silently acquiring mission authority.

## Public contract

```kotlin
import ir.hrka.shahbaz.hardwareconnection.HardwareConnection

val board = HardwareConnection(applicationContext)

val connection: StateFlow<BoardConnectionState> = board.connectionState
val telemetry: StateFlow<BoardTelemetrySnapshot> = board.telemetry

board.start()
board.requestPermission() // module owns the Android permission request and result receiver
board.refresh() // idempotently reconcile attachment/permission after host resume
board.retry()
board.setQnh(1013.25)
board.stop()
board.close()
```

Bench/HIL builds that intentionally need PWM output can opt in:

```kotlin
val board = HardwareConnection(
    applicationContext,
    HardwareConnectionConfig(
        allowActuatorCommands = true,
        motorPulseBounds = BoardPulseBounds(900, 2100),
    ),
)

board.armActuators()
board.sendMotorPulses(
    listOf(
        BoardMotorPulse(channel = 0, pulseMicros = 1500),
        BoardMotorPulse(channel = 1, pulseMicros = 1500),
        BoardMotorPulse(channel = 2, pulseMicros = 1500),
        BoardMotorPulse(channel = 3, pulseMicros = 1500),
    ),
    generatedAtElapsedRealtimeNanos = controllerOutput.generatedAtNanos,
)
board.disarmActuators()
board.emergencyStopActuators()
```

Every actuator method returns `BoardActuatorCommandResult.Queued` or
`BoardActuatorCommandResult.Rejected`. Rejections cover closed links, disabled actuator mode,
non-Ready sessions, unavailable board actuators, invalid channels, empty/oversized batches, and
out-of-range pulse widths. `Queued` means admitted to a bounded dispatcher queue, not applied by the
board. `sendMotorPulses` returns `Queued(commandCount = 1)` because all four PWM values form one
Protocol v2 command and require one matching ACK. A motor submission must contain exactly Quad-X
channels `0..3` once each, and the Ready board must report exactly four active motor channels. Its
monotonic source timestamp is preserved on the wire, and future or over-age output is rejected
instead of being made to look fresh after queue delay. Ordinary queued submissions and pending ACKs
have hard bounds; Disarm and EmergencyStop have independent reserved/coalesced slots. Every sent
actuator command must receive its exact ACK. A NACK, ACK timeout, or pending-window saturation fails
and safety-closes the link, making the loss visible through `BoardConnectionState.Failed`.

Motor and servo batches are snapshotted before asynchronous dispatch. Queued requests retain their
original USB attachment generation; stop, close, or reconnect revokes them before encoding. The
dispatcher rechecks readiness, channel bounds, and motor-generation age so queue delay cannot grant
old output a new session token or bypass a changed board capability.

The coherent motor-generation request is `MotorFrameCommand` (`0x8014`, critical priority). After
the eight-byte session token, its fixed application payload is:

| Offset | Encoding | Meaning |
|---:|---|---|
| 8 | `u8` | Entry count; must be `4` |
| 9, 12, 15, 18 | `u8` | Canonical channel IDs `0`, `1`, `2`, `3` |
| 10, 13, 16, 19 | `u16` little-endian | PWM pulse width in microseconds |

The four entries are validated as a whole before asynchronous submission, copied away from a
possibly mutable caller list, encoded in canonical channel order, assigned one sequence number,
and tracked against one exact `MOTOR_FRAME_COMMAND` application ACK (`18`). Legacy single-motor
`MotorCommand` and generic `ActuatorCommand` requests are not permitted by the Android guarded
encoder, preventing either route from bypassing the coherent-frame API.

`BoardConnectionState.Ready` is deliberately strict. It is emitted only after all of the following:

1. exact native-USB discovery and Android permission;
2. CDC bulk IN/OUT open;
3. Protocol v2 TimeSync with a non-zero, echoed session token (using bounded initial retries);
4. DeviceInfo validation for Protocol v2, ESP32-S3, accepted advisory evidence, and no fatal or
   unknown validation bits;
5. a current HeartbeatAck; and
6. StartTelemetry acknowledgement.

Physical detach clears the parser, token, command sequences, telemetry, and raw sensor state. A
reconnect always starts with a new TimeSync. CRC/COBS/length errors are bounded and observable in
`BoardLinkDiagnostics`; CRC-valid frames with malformed payloads are rejected per-frame and cannot
cancel the connection scope. Replay tracking mirrors the firmware's 12-entry USB priority queue:
it accepts a late modulo-u32 frame only inside that bounded window and only when a validated,
higher-priority frame could have overtaken it. Duplicate, too-old, and same-priority reordered
frames cannot refresh health or become telemetry. Heartbeat, handshake, USB, session, permission,
and device-validation failures are typed in `BoardLinkErrorCode`.

SHT30 and MS5611 each have an independent `SensorState`: awaiting, available, stale, failed, or
unavailable. If either sensor produces no first sample within
`HardwareConnectionConfig.firstSensorSampleTimeoutMillis`, only that sensor becomes
`Failed(NO_RESPONSE)`; the other remains usable, and any later valid sample recovers the failed
sensor. A reading is exposed only when firmware validity, freshness, health, field type, and
physical-range checks pass. Pressure remains raw Pa; altitude is recalculated on Android from the
app-owned QNH. A sensor sample is accepted only after the current attachment reaches `Ready`, and
its device timestamp must map into the configured freshness/future-skew window established by the
current TimeSync. The first TimeSync device receive time remains an immutable attachment floor;
periodic mappings support bounded backward conversion when HIGH traffic legitimately overtakes
earlier NORMAL telemetry. `SensorSample` keeps both the actual USB receipt time and that mapped
measurement time; controller/autopilot freshness and store staleness use the measurement time, so
transport or scheduler delay cannot make an old observation look new. Unknown sensor IDs and
additional instances are retained as `RawSensorSample`
keyed by `SensorKey`, allowing new board sensors without changing the USB layer; retention is
strictly capped by `HardwareConnectionConfig.maximumUnknownSensors`.

Each DeviceStatus response is decoded as either the exact six-byte legacy payload or the exact
ten-byte extended payload; every other length, unknown safety/communication code, non-Boolean flag,
or unknown lifecycle byte is rejected. The four appended bytes map in fixed order to ground, up,
front-left, and front-right. Their public `RangefinderLifecycleStatus` reports
`DISABLED_OR_ABSENT`, `INITIALIZING`, `LIVE`, or `DEGRADED` independently. Legacy status leaves
existing range states untouched. Extended status marks disabled/initializing roles explicitly,
retains the last valid sample when a role degrades, and requires a subsequent valid sample before
that role becomes live again. A disabled, initializing, or sample-less degraded role receives its
own fresh first-sample deadline when it transitions to `LIVE`; repeated status reports cannot keep
extending that deadline. Delayed samples cannot override an explicit non-`LIVE` lifecycle, and a
malformed or replayed sample cannot satisfy or cancel the first-sample deadline.

### VL53L0X wire semantics and limits

`Vl53l0xTelemetry.rawRangeStatus` is the unmodified value extracted by firmware from
`RESULT_RANGE_STATUS` bits 6:3. It is **not** ST's normalized API `RangeStatus`. The board currently
accepts raw codes `0` and `11`, matching the pinned PX4 register-level driver, whereas UM2039's
statement that `RangeStatus == 0` means valid applies only after ST's API has translated internal
device status. These two number spaces must not be mixed or given the same enum labels. The
transport keeps the field explicitly named `rawRangeStatus` for that reason.

The current `signalQualityPercent` is also not a measured optical confidence percentage. Firmware
publishes `100` for a control-eligible raw-status/distance pair and rejects other readings, so the
field is a binary eligibility indicator until real signal-rate/quality evidence is implemented.
Consumers must not infer that `100` guarantees a reflective, unobstructed, safe landing surface.

ST specifies ranging **up to** 2 m under favorable conditions. The official datasheet shows that
representative guaranteed/typical range becomes much shorter outdoors and on lower-reflectance
targets. Therefore Android treats 2 m as the maximum accepted switching boundary, not guaranteed
acquisition range: it consumes the first fresh valid reading `<= 2 m` and never waits for exactly
2,000 mm. Sunlight, target reflectance and angle, field of view, cover windows, dust, vibration,
mounting, and cross-talk require physical testing. See the
[VL53L0X datasheet](https://www.st.com/resource/en/datasheet/vl53l0x.pdf),
[API manual](https://www.st.com/resource/en/user_manual/um2039-world-smallest-timeofflight-ranging-and-gesture-detection-sensor-application-programming-interface-stmicroelectronics.pdf),
[multi-device application note](https://www.st.com/resource/en/application_note/dm00280486-using-multiple-vl53l0x-in-a-single-design-stmicroelectronics.pdf), and
[cover-window guidance](https://www.st.com/resource/en/application_note/dm00326504-vl53l0x-ranging-module-cover-window-guidelines-stmicroelectronics.pdf).

All four devices power up at the same 7-bit address `0x29`. Sharing only SDA GPIO8 and SCL GPIO9
cannot identify four sensors. The current board design requires four independently controlled
active-low XSHUT lines, releasing and readdressing the sensors one at a time to `0x30..0x33`, or a
separately designed I2C multiplexer. The proposed GPIO12..15 XSHUT assignment is still physical
evidence to verify, not a fact established by Android tests.

Android preserves the range timestamp supplied by the board and uses it for freshness. In the
current firmware that timestamp is taken around publication rather than at exact optical
acquisition, so acquisition-to-publication latency and worst-case ground-channel cadence remain
explicit board/HIL gaps. Likewise, Android requires both `LIVE` lifecycle and a fresh accepted
ground sample because the current board lifecycle can become live before its first valid reading.

## Safety boundary

Arming and motor/servo PWM commands are deliberately opt-in and protocol-specific. The facade does
not expose raw byte writes. It validates configuration, current connection state, runtime board
actuator availability, complete motor frames, active channel counts, duplicate channels, batch
sizes, source freshness, and PWM ranges before queueing commands on the serial USB dispatcher. Safe
shutdown may send `StopTelemetry` followed by the tokenless `Disarm` safety override before closing
USB.

Protocol v2 now carries a Quad-X generation in one request rather than four independently
deliverable channel requests. Firmware must validate the complete payload before changing any
output and either apply all four accepted values or force all outputs safe. A single USB frame does
not by itself prove simultaneous PWM-register latching or flightworthiness; board HIL must still
verify malformed-frame rejection, exact ACK/NACK identity, dropped/corrupted-frame behavior,
watchdog/disarm interaction, update skew, and all-or-safe hardware behavior before flight.

If actuator commands are not enabled in `HardwareConnectionConfig`, the library treats a board
reporting `actuatorArmed=true` as a critical protocol violation and closes the link. When actuator
commands are enabled, armed status is accepted as part of the explicit control session and remains
observable through `BoardTelemetrySnapshot.deviceStatus`.

The library dynamically registers scoped receivers for permission and USB attach/detach while
started, scans for a board that was connected before the app or dashboard, and can idempotently
reconcile current attachment and authoritative `UsbManager.hasPermission` state after host resume.
A confirmed detach first enters a bounded two-second searching grace so a reset/re-enumerated board
can replace its old Android attachment without flashing a false terminal-disconnect dialog.
A consumer never creates a `PendingIntent`, receiver, `UsbManager`, device connection, or CDC
endpoint. Each open drives CDC DTR to `0`, requires the exact seven-byte line-coding transfer, then
drives DTR to `1` while leaving RTS deasserted. Close drives DTR back to `0`,
so firmware observes a fresh logical session even without a physical unplug. Its manifest declares
USB host as optional so unsupported phones remain installable and report `USB_HOST_UNAVAILABLE`
rather than disappearing from device compatibility.
Receiver registration is transactional and reports `RECEIVER_REGISTRATION_FAILED` after rolling
back a partial registration. Each client instance uses an unpredictable permission action. Calling
`close()` on Android's main thread queues the complete `StopTelemetry`/`Disarm`/USB cleanup on the
module's serial I/O dispatcher so UI teardown is not blocked.
Heartbeat recovery begins after DeviceInfo validation. The initial DeviceStatus request and
StartTelemetry are sent only after the first valid HeartbeatAck, and `Ready` is published only
after the exact StartTelemetry acknowledgement.

The outbound API is intentionally protocol-specific rather than a raw-byte escape hatch. This
keeps TimeSync/session, CRC, freshness, heartbeat, and fail-closed actuator rules inside the module.

## Verification

```powershell
.\gradlew.bat :core:hardware_connection:testDebugUnitTest :core:hardware_connection:lintDebug :core:hardware_connection:assembleRelease --no-daemon
```

Unit tests cover CRC-32C, COBS, the shared golden frame, bounded resynchronization, session reset,
TimeSync rejection and bounded retry, advisory/fatal/unknown DeviceInfo masks,
guarded coherent-frame encoding, all Quad-X permutations, incomplete/duplicate/out-of-range motor
frames, PWM boundaries, legacy motor-path rejection, single sequence/ACK identity, public
pulse-bound models, typed sensor validation, sequence regression,
inbound priority/replay/reorder/wrap behavior, strict heartbeat/command acknowledgements, strict
legacy/extended DeviceStatus lifecycle decoding, independent
first-sample timeout and recovery, staleness/offline behavior, QNH recalculation, atomic receiver
rollback, mutable permission-result policy, staged handshake decisions, CDC logical-session
control-line policy, and bounded unknown-sensor extensibility. Android USB permission, physical
detach/reconnect, endpoint compatibility, and live telemetry still require an OTG-capable physical
phone and the native USB connector.

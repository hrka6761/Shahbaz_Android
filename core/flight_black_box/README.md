# Shahbaz Flight Black Box

`:core:flight_black_box` is an independent diagnostics module. Shahbaz modules may depend on it, but it
does not depend on app, feature, USB, navigation, Settings, or business-logic modules.

Read the [project overview](../../README.md) for its process-wide role and the Settings -> Reports
-> Report Details user flow.

## Source structure

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/com/shahbaz/flightblackbox/FlightBlackBox.kt` | `FlightBlackBox`, `FlightBlackBoxReports` | Process facade for initialization/recording/health and the guarded report query, read, search, cleanup, and deletion API. |
| `FlightBlackBoxModels.kt` | `FbbConfig`, `FbbEvent`, `FbbHealth`, report descriptors/details/chunks/matches and enums | Immutable public configuration, event, health, and report models with invariants. |
| `FlightBlackBoxConfiguration.kt` | `FlightBlackBoxConfiguration` | Reads, saves, updates, and resets persistent recorder configuration while enforcing required diagnostics mode. |
| `internal/FbbEngine.kt` | `FbbEngine` | Session lifecycle, event sequencing, bounded queue, writer thread, flush acknowledgements, crash handler, and health counters. |
| `internal/FbbStorage.kt` | `FbbStorage` | App-private paths, metadata sidecars, active-session inspection, recovery, and safe report-file resolution. |
| `internal/FbbFormatter.kt` | `FbbFormatter` | Stable UTF-8 header, timeline, detail-block, metadata, and footer formatting. |
| `internal/FbbRedactor.kt` / `Hashing.kt` | `FbbRedactor` and hashing helpers | Sensitive-key redaction, truncation, and binary summaries/digests. |
| `internal/FbbReportFileWriter.kt` / `FbbClock.kt` | File writer and clock abstractions | Append/flush/force mechanics and monotonic/wall-clock separation. |
| `src/test/kotlin/com/shahbaz/flightblackbox/FbbEngineTest.kt` | End-to-end module tests | Session, ordering, durability, recovery, redaction, report operations, and failure-boundary coverage. |

The public package is `com.shahbaz.flightblackbox`; `internal` declarations are not consumer API.
The library has no Shahbaz project dependency. App and feature modules consume it through
`implementation`, so its types should not accidentally become their public navigation contracts.

## Architecture

The process initializes `FlightBlackBox` with an app-private `filesDir`. Initialization immediately
creates:

- `files/flight_black_box/reports/FBB_<date>_<time>_<short-session-id>.txt`
- `files/flight_black_box/metadata/<session-id>.properties`
- `files/flight_black_box/metadata/active_session.properties`

The report header is flushed and forced before initialization returns. Normal app startup can then
emit events without waiting for report creation.

Event producers call the generic `FlightBlackBox.record(...)` or `traceCall(...)` APIs. Each event
gets a gap-free session sequence (`E000001`, `E000002`, ...), a readable category, and optional
causal fields (`cause`, `parent`, `trace`, `span`, `parentSpan`). Records are formatted as
streaming plain text lines ending in `#END`, with large stack traces or payloads moved into detail
sections.

## Writer And Durability

Events flow through a bounded `LinkedBlockingQueue` to one dedicated writer thread named
`ShahbazFlightBlackBoxWriter`. The queue never silently drops events. If the queue is full, the
producer deliberately slows down while the writer drains earlier events, preserving sequence order.

Persistence classes:

- `NORMAL`: queued and appended continuously.
- `IMPORTANT`: appended with a prompt flush.
- `CRITICAL`: synchronously acknowledged after flush and `FileChannel.force(true)`.

Durability modes:

- `STANDARD`: continuous append with periodic force.
- `RELIABLE`: important events flush and critical events force immediately.
- `STRICT`: default and required; every event waits for durable persistence.

Trace level is fixed to `DEEP` for Shahbaz builds so generated reports carry the richest available
diagnostic timeline.

The recorder tracks latest produced, written, and durably persisted sequence numbers in health
counters and sidecar metadata.

Producer admission and terminal footer writes are serialized: completed or crashed sessions reject
later events, and closing an engine twice is harmless. Metadata snapshots update atomically across
producer and writer threads. Each metadata update writes the active-session sidecar once, preserving
strict durability without a duplicate disk force.

## Crash And Recovery

The module installs a global uncaught-exception handler, preserves the previous handler, writes the
crash synchronously, forces it to storage, marks the session `CRASHED`, and delegates to the previous
handler.

On the next process start, a previous `ACTIVE` metadata file is inspected. If the report ends with an
incomplete line, the incomplete tail is truncated. The previous report then receives a `RECOVERY`
event, a `REPORT END` footer, and metadata marked `ABNORMAL_TERMINATION`.
Recovery scans complete event headers line by line; identifiers embedded in descriptions or details
do not advance the recovered sequence, and report size does not require an equally large heap buffer.
The previous crash handler still runs if persisting crash diagnostics fails.

Report byte pagination finishes its final UTF-8 character, extending the requested window by at most
three bytes. Consumers must use the returned byte offset; Persian text and emoji remain intact when
joining successive chunks.

## Redaction

Metadata values are redacted by sensitive key fragments such as `password`, `token`,
`authorization`, `secret`, `api_key`, and `credential`. Binary payloads are summarized by size and a
short SHA-256 digest. Feature code should still avoid putting private user text into descriptions.

## Reading Reports With AI

Flight Black Box reports are UTF-8, append-only plain text files intended to be readable by both
people and diagnostic agents. An AI should read a report as a structured execution timeline, not as
free prose.

Parsing rules:

- Read the header first. Lines before `TIMELINE` are session facts such as format version, session
  id, start wall-clock time, app/device info, trace level, durability mode, queue capacity, storage
  path, and current report status.
- Treat each line ending with `#END` as a complete persisted record. If the active report ends with
  a partial line that has no `#END`, ignore that tail; recovery will truncate it on the next startup.
- Timeline events have the shape
  `[+HH:MM:SS.mmm] E000001 TYPE | description | key=value | key=value #END`.
- Closed or recovered reports end with `REPORT END | status=... | ended=... | latestEvent=... #END`.
  Prefer this tail status over the header's initial `Status: ACTIVE` line when both are present.
- Use the relative timestamp to understand order and timing within the session. Use the `E000001`
  event id as the stable anchor for references.
- Interpret `TYPE` as the event category. Important categories include `TRIGGER`, `CALL`, `RETURN`,
  `STATE`, `DECISION`, `USER`, `UI`, `NAV`, `USB_TX`, `USB_RX`, `WARNING`, `ERROR`, `EXCEPTION`,
  `CRASH`, and `RECOVERY`.
- Split metadata on ` | ` after the description. Metadata keys are sorted when written. Causal
  fields are especially important: `cause=E000123` points to the event that directly triggered the
  current event, `parent=E000123` identifies a broader owner event, and `trace`, `span`, and
  `parentSpan` link async work.
- If a timeline event contains `detail=D...`, find the matching detail block below it:
  `[DETAIL D...] ... [/DETAIL D...]`. Detail blocks usually contain stack traces or long payloads.
  Attach the block to the referencing event instead of treating it as a separate timeline action.
- Values may be redacted or truncated. `<REDACTED>` means the value was intentionally hidden; binary
  payload summaries and hashes prove size/identity without exposing raw bytes. Do not infer hidden
  secrets from surrounding context.
- Session status matters. `ACTIVE` can still be growing, `COMPLETED` ended cleanly, `CRASHED`
  contains a synchronous crash record, and `ABNORMAL_TERMINATION` means the previous process stopped
  without writing a clean completion or crash marker.

Recommended AI reading workflow:

1. Summarize the header: session id, status, app/build, device, start time, trace level, and
   durability mode.
2. Build a chronological event table from timeline records: event id, relative time, type,
   description, metadata, and attached detail id/text.
3. Follow `cause`, `parent`, `trace`, and `span` links to group related work such as one user action,
   one navigation flow, one USB exchange, or one async operation.
4. Prioritize `CRASH`, `EXCEPTION`, `ERROR`, `WARNING`, and `RECOVERY` events, then walk backward
   through their causal links to find the first suspicious decision, state change, timeout, or
   transport event.
5. Report findings with event ids and timestamps, and distinguish observed facts from hypotheses.
   Example: "Observed: `E000042 ERROR` followed `E000039 USB_RX`. Hypothesis: frame decoding failed
   after the USB response."

## Public API

Recorder entry points are:

```kotlin
FlightBlackBox.initialize(context)
FlightBlackBox.record(FbbEventType.USER, "MainScreen.ConnectButton clicked")
FlightBlackBox.recordThrowable(description = "decodeDeviceInfo failed", error = error)
FlightBlackBox.flush()
val health = FlightBlackBox.health()
```

`processStartEvent()` supplies a causal anchor for startup events, and `traceCall(...)` surrounds a
synchronous operation with CALL/RETURN or EXCEPTION records. `record(...)` returns a nullable
`FbbEventRef` because calls before initialization remain safe rather than creating a second implicit
engine.

Configuration is explicit and persistent:

```kotlin
val configuration = FlightBlackBox.configuration(context)
val current = configuration.read()
configuration.save(current.copy(/* supported policy change */))
configuration.update { copy(/* supported policy change */) }
configuration.reset()
```

Shahbaz forces the required deep/strict diagnostics policy even when stored configuration is read.
Callers must not use configuration as a way to weaken safety-relevant recording guarantees.

`FlightBlackBox.reports(context)` returns `FlightBlackBoxReports`, whose operations include:

- `getReportDescriptors()`, `getAllReportDetails()`, and `getReportDetails(sessionId)`;
- `storageStats()` and safe `getReportFile(sessionId)` resolution;
- bounded `readReportChunk(sessionId, offsetBytes, maxBytes)`;
- bounded `searchReport(sessionId, query, maxMatches)`;
- `deleteReport`, `deleteReports`, and `deleteAllReports`;
- age-based `deleteReportsOlderThan`; and
- size-policy `cleanupToMaxStorageBytes`.

Deletion and cleanup never remove the active report. Report-management UI remains outside this
module, and file sharing is scoped by `:feature:report_details:impl` rather than exposed here.

## Instrumentation

The current integration uses explicit hooks at lifecycle, UI action, state transition, USB, and
error boundaries. `@FbbTrace` and `@FbbRedact` define the stable annotation contract for a future
compiler or bytecode instrumentation pass. No AGP bytecode transformer is installed yet because the
existing project has no build-logic module and a safe transformer should be introduced as its own
reviewed build-system change.

## Example

```text
SHAHBAZ FLIGHT BLACK BOX
Format: SEN/1
Session ID: 5c76273e-3042-47c1-a530-a7f3c92150ba
Started: 2026-08-25 11:21:34.381 +03:30
Status: ACTIVE
Trace Level: DEEP
Durability Mode: STRICT
--------------------------------------------------
TIMELINE
[+00:00.000] E000001 TRIGGER | Shahbaz process started | thread=main #END
[+00:00.041] E000002 CALL | ShahbazApplication.onCreate() | cause=E000001 | thread=main #END
[+00:00.126] E000003 DECISION | locationEnabled=false -> SHOW_ENABLE_LOCATION_DIALOG | cause=E000002 | thread=main #END
```

## Verification

```powershell
.\gradlew.bat :core:flight_black_box:testDebugUnitTest `
  :core:flight_black_box:lintDebug :core:flight_black_box:assembleDebug --no-daemon
```

Local tests validate storage/format/recovery/ordering/privacy contracts with temporary files. They
cannot prove persistence across a real Android process kill, device power loss, exhausted storage,
or OEM filesystem behavior; exercise those cases on target devices and inspect the recovered
report through the diagnostics features.

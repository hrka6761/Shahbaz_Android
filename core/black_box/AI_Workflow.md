# Black Box workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Recorder/report API implemented; field durability/latency qualification incomplete. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Strict/deep persistence, bounded queue, crash/recovery, UTF-8 pagination, redaction and active-report protection were analyzed. Public package remains compatible after the existing black_box Gradle rename.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Exercise real process termination, storage exhaustion, large reports and device timing before claiming production durability. Measure strict logging latency on flight-sensitive paths. Extend explicit traces only within future requested scope.

Focused command: `./gradlew.bat :core:black_box:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Maintain com.shahbaz.flightblackbox public package, DEEP/STRICT enforcement and storage-owned authorization. See ADR-005.

## Known Issues

Annotations are markers, not automatic instrumentation. Blocking persistence/back-pressure can affect loop timing. OEM/provider/crash/storage behavior is not established by JVM tests.

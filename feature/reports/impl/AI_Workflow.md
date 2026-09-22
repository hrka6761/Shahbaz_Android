# Reports workflow

Updated: 2026-09-22. Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [root workflow](../../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Report listing/selection/batch deletion implemented with protected active sessions. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Screen/view model/presenter and eleven presenter tests were analyzed; serialized reads/mutations, partial failure, stale work suppression and audited deletion are documented.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

When changing report management, rerun concurrency/selection tests and verify gestures, reload errors, details navigation and back behavior on a device.

Focused command: `./gradlew.bat :feature:reports:impl:testDebugUnitTest --no-daemon`. See [testing documentation](../../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Storage owns file safety and active-report authorization; UI mirrors those protections. App owns navigation, and report deletion remains explicit user intent.

## Known Issues

Device Compose interaction and large-storage performance are not established by presenter tests. No new implementation defect was established in this documentation pass.

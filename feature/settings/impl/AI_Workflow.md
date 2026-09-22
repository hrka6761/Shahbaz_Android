# Settings workflow

Updated: 2026-09-22. Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [root workflow](../../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Read-only diagnostics summary implemented; not a flight-settings editor. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Existing presenter/view model/screen and five presenter tests were analyzed, including canceled refreshes, visible errors and last-good summary preservation.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

When changing this feature, rerun presenter tests and inspect summary refresh/error/retry and Manage Reports/back navigation on a device.

Focused command: `./gradlew.bat :feature:settings:impl:testDebugUnitTest --no-daemon`. See [testing documentation](../../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Read data through the Black Box API on IO; app owns routes. Actual flight-settings requirements are To be defined.

## Known Issues

Presenter tests do not exercise Compose rendering. No new defect was established by the documentation review; dedicated UI acceptance remains unrecorded.

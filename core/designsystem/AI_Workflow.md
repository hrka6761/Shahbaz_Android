# Design system workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Reusable theme/instruments implemented; rendering validation remains device-dependent. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Theme/tokens and compass/attitude Canvas implementations and their angle-math tests were analyzed. Dynamic colors remain opt-in.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Inspect device rendering, accessibility, theme contrast, angle wrapping and unusual display sizes when modifying visual components. Dashboard card-sizing validation belongs to its feature tests.

Focused command: `./gradlew.bat :core:designsystem:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Keep visual rendering independent from sensor acquisition, mission validity and feature navigation.

## Known Issues

Local tests cover numerical helpers, not pixels or physical sensor direction. No new defect established in this documentation pass.

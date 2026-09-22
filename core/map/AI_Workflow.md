# Reusable route map workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented and included in Gradle, but unconsumed by the current application graph. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Renderer, load-state contract, host connectivity ownership and geometry tests were analyzed; the difference from feature-owned maps is documented.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

No integration change is approved by the documentation request. If reuse is later requested, plan an explicit consumer migration and test actual map loading, camera and gestures.

Focused command: `./gradlew.bat :core:map:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Keep reusable rendering separate from setup and flight composition; attribution/logo and contained errors remain visible.

## Known Issues

Changes/tests here do not validate maps currently shown by app. Offline tile packaging, provider availability and an approved adoption plan are To be defined.

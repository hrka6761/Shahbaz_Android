# Dashboard workflow

Updated: 2026-09-22. Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [root workflow](../../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

UI/runtime integration implemented; phone range display and connected sizing checks remain outstanding. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Existing equal-card geometry and sizing-test source were analyzed. Earlier 45 unit tests, lint, assembly and instrumentation compilation passed; this documentation task did not rerun them. Runtime mapping preserves range lifecycle, acquisition time and uncertainty.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Run connected InstrumentCardSizingTest on an Android target. With sensor-only native USB, check Ready, Ground/Up/Front-left values, Front-right absence and permission/detach/reconnect behavior. Preserve exact events/screenshots and freshness evidence.

Focused command: `./gradlew.bat :feature:dashboard:impl:testDebugUnitTest --no-daemon`. See [testing documentation](../../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

UI emits intent; runtime serializes policy/controller/actions and owns only its phone source. Physical actuator build flag remains false by default. Terminal ground-relative targets remain distinct.

## Known Issues

No connected sizing or current phone-stream pass is recorded. Runtime-specific failure text is not separately surfaced in uiState. Production safety/land inputs are unavailable, and pressure-derived altitude is unvalidated.

# `:core:model` workflow

Updated: 2026-09-22. Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md), [project workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented pure Kotlin/JVM shared-model foundation. The broader project is in non-flight-qualified integration and bench validation; model validity alone is not flight readiness.

## Completed Work

- Existing project analyzed against the build script, production models, and test sources.
- Documentation system created on 2026-09-22 without changing source, configuration, or module boundaries.
- Existing models enforce coordinate bounds and positive finite takeoff-relative cruise height; test sources cover these invariants.

## Current Task

Documentation migration and handoff are complete. No model implementation change was part of this task. Tests were not rerun for this documentation-only work; see [testing documentation](../../TEST_DOCUMENTATION.md) for recorded evidence and rerun commands.

## Next Steps

No module-specific implementation task is approved. Follow the [project's next tasks](../../AI_Workflow.md); rerun `:core:model:test` whenever constructor contracts change.

## Decisions

Keep geographic models Android-free. The confirmed origin remains fixed; cruise altitude is relative to takeoff. Destination landing-surface distance comes from live ranging, not an additional setup field.

## Known Issues

No defect was established by this documentation review. Operational height limits, obstacle clearance, sensor accuracy, and mission eligibility are outside this module. Any proposed additional model requirements are **To be defined** before implementation.

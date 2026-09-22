# Flight Contracts Workflow

Updated: 2026-09-22. Start with [root agent guidance](../../AI_AGENT_GUIDANCE.md), [project workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented neutral Kotlin/JVM contract boundary. Source/build/test inventory analyzed and documentation standardized on 2026-09-22. This documentation pass changed no runtime behavior.

## Completed Work

- Immutable commands, ordinary and range-relative targets, controller feedback, navigation reference, and per-source timing/uncertainty models are implemented.
- Source tests cover geometry scaling, unknown uncertainty, geographic/time/deadline validation, range-only target invariants, and coherent feedback.
- Created the stable module document and this separate continuation record.

## Current Task

Documentation reorganization is complete for this module. No implementation task is active here. Tests were inspected, not rerun during this documentation-only work; see [test evidence](../../TEST_DOCUMENTATION.md) for historical verification.

## Next Steps

- When a new pilot/controller capability is required, first define the smallest neutral contract and its invariants.
- Update and test both dashboard adapter directions before relying on a new field or enum.
- Preserve the distinct range-only terminal target and unknown-uncertainty semantics.

## Decisions

- No Android or production dependency.
- Independent flight implementations communicate through composition-owned conversion, not sibling imports.
- Accepted measurement times are preserved; republishing cannot renew evidence.

## Known Issues

No separate contract implementation defect was established in this documentation pass. Contract correctness does not close project-level sensor accuracy, flight qualification, hardware timing, or missing safety-provider work; those remain in the [project workflow](../../AI_Workflow.md).

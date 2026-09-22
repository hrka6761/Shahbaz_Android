# Autonomous mission policy workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented policy; aircraft validation is incomplete. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Point-to-point phases, acceleration-bounded targets, return-to-origin, evidence dwell and range-only terminal landing are implemented. Existing test sources cover mission/profile/range/dwell behavior.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Validate realistic independent sensor cadences, range handover/loss, touchdown and abort in simulation before any physical-control work. Production route/airspace, energy, geofence, wind and independent land providers remain outstanding.

Focused command: `./gradlew.bat :core:autopilot:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Keep mission policy separate from estimation/transport; preserve distinct ground-relative targets and unknown evidence. See ADR-001, ADR-002 and ADR-003 in the root architecture records.

## Known Issues

Default production evidence is unavailable, so preflight must block. The 0.15 m touchdown target, optical mounting and full landing dynamics are not physically validated. Host test success is not safe-flight evidence.

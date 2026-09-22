# Flight controller workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Controller/estimator and sensor adapter implemented; not flight-qualified. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Command admission, board-confirmed lifecycle, cascaded control, uncertainty-aware estimation and confidence/evidence tracking have regression sources. Existing numerical/command-loss/disarm tests are retained.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Measure phone mounting, sensor accuracy, scheduling/strict-logging jitter and real fault response. Establish simulation and actuator/watchdog validation under separate authority; do not tune against unvalidated pressure.

Focused command: `./gradlew.bat :core:flight_controller:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Controller owns its model API, local reference, estimator and control allocation; dashboard maps neutral pilot contracts. Range vertical feedback remains independent from pressure altitude.

## Known Issues

No complete inertial bias estimator, redundant stabilization or aircraft dynamics qualification is established. Reset cannot substitute for acknowledged disarm. Independent safety/land providers are not supplied by this engine.

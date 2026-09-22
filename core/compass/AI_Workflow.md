# Compass workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Reusable Android library implemented; project remains in integration/bench validation. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Source selection, display-axis correction, true-north input, circular smoothing and typed availability/failure APIs were analyzed. Existing model/reading/math tests are retained.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

When changing sensor behavior, validate rotation, fallback sensors, magnetic interference, callback lifetime and true-north inputs on actual devices.

Focused command: `./gradlew.bat :core:compass:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Remain UI/location-provider independent. Host owns lifecycle and already-authorized position; display orientation must not be substituted for body-mounted controller attitude.

## Known Issues

No new defect established by this documentation pass. Magnetic accuracy/calibration and OEM sensor coverage are not certified. External publishing/release ownership is To be defined.

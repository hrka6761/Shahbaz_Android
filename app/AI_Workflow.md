# Application workflow

Last documentation review: 2026-09-22. Start with [root agent guidance](../AI_AGENT_GUIDANCE.md), [project workflow](../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented application shell with mission-setup/dashboard navigation, diagnostics startup, phone-state adapters, and Settings/report routes. The complete aircraft remains non-flight-qualified. Documentation was standardized by inspecting the current source, Gradle configuration, resources, and tests; no application build or device test was run for this documentation-only task.

## Completed Work

- Application and Activity lifecycle recording, feature navigation, location permission/settings handling, and active-phase screen-awake policy exist.
- Navigation-scoped map teardown and acquisition-timestamp/accuracy-preserving phone adapters have JVM regressions.
- `MODULE_DOCUMENTATION.md` and this workflow replace the old module documentation structure on 2026-09-22.

## Current Task

Documentation migration is complete for this module. The ongoing project objective is to verify sensor telemetry through the actual phone dashboard while retaining non-actuating bench restrictions; see the root workflow for the latest board evidence and handoff.

## Next Steps

- Verify the installed phone build and native USB permission flow, then confirm each available range role on the dashboard. PC USB transmission is not an app-device test.
- Run navigation/lifecycle checks on a physical API 31+ device, especially repeated transitions between the two map-bearing destinations and report screens.
- Keep future integration changes synchronized with feature public contracts and app mapping/lifecycle tests.

## Decisions

The app is a terminal dependency consumer. USB belongs to `:core:hardware_connection`; runtime composition belongs to dashboard; mission policy/controller logic remains in core. Phone observation timestamps must not be recreated by UI emissions. These are observed implementation boundaries, not newly introduced architecture.

## Known Issues

Phone dashboard display of the newly enabled board range stream is not yet verified. Production safety/landing providers and usable motor channels are missing; a valid plan and working USB link do not permit flight. Broader connected UI and Android lifecycle coverage is still required. Release acceptance owner/date: To be defined.

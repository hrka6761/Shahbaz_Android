# Remote Pilot Workflow

Updated: 2026-09-22. Read [root guidance](../../AI_AGENT_GUIDANCE.md), [project workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Intentional placeholder. Existing source and build configuration analyzed; documentation standardized on 2026-09-22. No remote-pilot implementation or tests exist.

## Completed Work

- Existing Gradle module, Android namespace, library manifest, and empty `RemotePilotModule` marker are documented.
- Created stable module documentation and this workflow without changing architecture or code.

## Current Task

Documentation migration complete for this module. No implementation is in progress. No build or tests were rerun in this documentation-only pass.

## Next Steps

**To be defined** when the user requests remote control: input sources, trust/authentication, command deadlines, arbitration with autonomous flight, operator-loss policy, public contracts, adapter tests, and integration evidence.

## Decisions

The placeholder intentionally has no production/project dependencies. Future operator intent must remain separate from controller stabilization and USB actuator transmission.

## Known Issues

Remote piloting is absent by design, not a verified capability. Placeholder assembly must not be presented as manual-flight or safety coverage.

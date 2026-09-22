# Mission setup workflow

Last documentation review: 2026-09-22. Read [root agent guidance](../../../AI_AGENT_GUIDANCE.md), [project workflow](../../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented foreground map/setup feature with typed location/compass state and immutable plan confirmation. Source, manifest, dependencies, and test definitions were inspected for documentation standardization; no build or device test ran for this documentation task.

## Completed Work

- Destination selection, cruise-altitude draft retention, fail-closed confirmation, and independent live/fixed origins exist.
- Location observations preserve acquisition time, accuracy, and uncertainty; JVM tests cover state rules and cached/duplicate/regressing/future timestamp rejection.
- Module documentation and AI workflow were standardized on 2026-09-22.

## Current Task

No module source change is in progress under this documentation-only request. Support the project handoff by preserving the setup-to-dashboard input contract; broader live sensor verification is tracked at root.

## Next Steps

- Exercise permissions, GPS off/on, stale samples, map loading/navigation, connectivity, geocoding, and phone orientation on a physical device when device testing resumes.
- For any setup changes, run both module JVM tests and relevant model/domain/compass tests, then verify app adapters.
- Product decisions about additional setup options are To be defined; do not invent operator requirements.

## Decisions

Only origin, destination, and positive above-takeoff altitude form the operator route input. Destination-ground height comes from landing sensors rather than another form field. Timestamp/accuracy quality travels to flight consumers unchanged. Reusable core contracts are exposed with `api`; Android/service orchestration remains internal to the feature.

## Known Issues

Requested location cadence is not a scheduling guarantee. Display-ready state does not establish flight-quality freshness or route safety. The altitude parser has no aircraft/legal maximum; policy belongs outside this feature. Runtime permission, map renderer, provider, and sensor behavior are not established by JVM tests. No module-local connected UI test suite is present.

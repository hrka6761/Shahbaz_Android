# `:core:domain` workflow

Updated: 2026-09-22. Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md), [project workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Implemented deterministic JVM geographic library used by setup, monitoring, and autopilot. Project phase remains integration/bench validation, not qualified autonomous flight.

## Completed Work

- Existing project analyzed using the build script, geographic implementations, and JVM test sources.
- Documentation system created on 2026-09-22; no code or dependency change was made.
- Existing tests cover known distances, antipodal fallback, antimeridian behavior, parser rejection, and locale-stable formatting.

## Current Task

Documentation migration and handoff are complete; implementation is unchanged. Test source review is not a fresh test execution; see [testing documentation](../../TEST_DOCUMENTATION.md).

## Next Steps

No specific formula change is authorized. Rerun `:core:domain:test` for relevant future changes and review the [root workflow](../../AI_Workflow.md) before taking on broader flight work.

## Decisions

Keep `GeoCoordinate` exported from `:core:model`; keep this module Android-free. Bounded Vincenty non-convergence uses Haversine fallback, while undefined antipodal midpoints are rejected. Numeric formatting is intentionally locale-stable.

## Known Issues

The antipodal distance fallback is spherical rather than exact WGS-84 ellipsoidal distance. No new defect was established in this documentation review. Required mission-level accuracy tolerances beyond existing tests are **To be defined**; these calculations do not validate obstacle clearance.

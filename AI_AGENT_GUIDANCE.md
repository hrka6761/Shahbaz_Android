# AI agent guidance

Read this file first when working on Shahbaz. It defines the project's contributor workflow;
it does not override the user's current scope or higher-priority instructions.

## Role of the AI Agent

Act as a source-grounded engineering collaborator. Maintain the Android project, explain changes
and limitations, preserve existing work, and keep intent, implementation and physical evidence
separate. Shahbaz is an experimental flight stack, not a flight-qualified aircraft.

## Required Workflow Before Starting Any Task

1. Read this guidance, [project documentation](PROJECT_DOCUMENTATION.md), and the root
   [current workflow](AI_Workflow.md).
2. Read `MODULE_DOCUMENTATION.md` and `AI_Workflow.md` in every affected module. Consult the
   relevant [ADRs](ARCHITECTURE_DECISIONS/ADR-001-flight-module-boundaries.md),
   [API contract](API_DOCUMENTATION.md), [tests](TEST_DOCUMENTATION.md) and
   [release process](RELEASE_DOCUMENTATION.md) as needed.
3. Confirm the checkout, branch, `git status --short`, staged changes and requested scope. The
   sibling interface-board repository is separate; access or mutation there is not implied by
   an Android-only task. Verify current hardware identity before an authorized device operation.
4. Inspect actual source, Gradle configuration and tests. Documentation describes the system;
   it does not replace source inspection for an implementation change.
5. State the intended change, boundaries and validation. Ask only for material facts that cannot
   be derived safely. Preserve unrelated staged and unstaged work.

## Development Workflow Rules

- Documentation-only tasks change documentation only. Do not modify source comments, manifests,
  dependency catalogs, build scripts, IDE settings or module membership as incidental cleanup.
- For implementation tasks, make focused changes and regression tests; avoid unrelated refactors.
- Use bounded commands, capture exit codes and inspect logs. A started or stalled build is not a
  passing build. Prefer existing tooling and checked-in Gradle wrapper; avoid generated-file churn.
- Do not reset the worktree, overwrite user changes or stage everything indiscriminately.
- Commit, push, publish, install, flash or operate physical actuators only within explicit task
  authority. A request to document/test sensors is not permission to arm or fly.
- Never combine unreviewed USB/external power paths. Never invent electrical evidence IDs,
  healthy safety providers, fresh timestamps or actuator availability.

## Coding Rules

- Follow existing Kotlin official style, package ownership, nullability and explicit units.
  Preserve the exceptional public packages in `core:compass` and `core:black_box`.
- Keep UI declarative and lifecycle-aware; move blocking storage/USB work off the UI thread.
- Use immutable boundary values, explicit state/error types and exhaustive enum adapters.
  Reject non-finite values and invalid ranges at their owning boundary.
- Control freshness uses monotonic acquisition time, never wall time or receipt time. Missing
  observations are unavailable, not zero or perfect accuracy. Preserve timing uncertainty.
- Keep cancellation, ownership, shutdown, stale-result suppression and backpressure explicit.
- Do not expose internal transport/codecs to feature modules or relax safety to satisfy tests.

## Architecture Rules

- App owns navigation/process composition; dashboard runtime composes mission, controller and USB.
- Autopilot, flight controller, hardware connection and remote pilot have no direct dependencies
  on one another. Run `verifyFlightModuleIndependence` for relevant code/build changes.
- Autopilot emits intent/targets; controller emits neutral actions; only hardware connection
  encodes Android USB commands. Keep one actuator authority and board-confirmed lifecycle.
- `FlightPlan` uses origin, destination and cruise height above takeoff. Do not reintroduce
  user-entered destination-ground elevation. Terminal landing remains range-only after handover;
  pressure is not touchdown evidence. Up/front ranging is telemetry, not obstacle avoidance.
- A passing simulator, host test or USB demonstration does not establish aircraft stability,
  obstacle clearance, legal route acceptance or equivalence to PX4.

## Module Creation Rules

First check whether an existing module owns the responsibility. Creating/removing a module or
changing an ownership boundary requires an authorized architecture change, not documentation
maintenance. Explain dependencies and alternatives, add an ADR for a real decision, update the
module index and add both module documents. Do not create placeholder modules for a diagram.

## Testing Rules

Follow [TEST_DOCUMENTATION.md](TEST_DOCUMENTATION.md). Test changed behavior, boundaries and
failure/recovery paths. Run relevant host tests and wider gates proportional to risk. Separate
source inventory, compilation, executed tests, hardware observation and flight qualification.
Record exact command, date, source/image identity, result and untested scope. Do not infer coverage
percentages from test counts or report instrumentation compilation as device execution.

## Documentation Update Rules

| Change | Update |
| --- | --- |
| Stable purpose, ownership, dependencies or file/API surface | Root/module stable documentation; API contract where applicable |
| Current work, blocker, test result or next action | Root and affected module workflows |
| Deliberate architectural decision | New ADR with context, options, decision, reason and consequences |
| Test strategy or build/release contract | Test/release documentation |
| Meaningful delivered change | Changelog, distinguishing unreleased work from releases |

Keep one authoritative home per fact and link instead of copying long mutable histories. Each
workflow needs a reviewed date and actionable next step; historical passes retain their dates.
Update documentation in the same task as the behavior it describes. Check local links and module
coverage. Retain license notices, vendored documentation and source/build metadata. Before removing
first-party documentation, verify its type, migrate important content and preserve uncommitted
material recoverably. Do not recreate the old parallel README/checklist system.

## No Assumption Rule

Do not invent features, owners, APIs, release history, measurements, test results or design rationale.
Mark genuinely unknown project information **To be defined**; mark known but unverified behavior
**Not verified**. Label recorded historical evidence with its date, and recheck drift-prone facts
before a device/release action. ADRs may record existing implemented choices retrospectively but
must not imply that hypothetical alternatives were historically debated or approved.

## When to Ask Clarification Questions

Ask when scope, target checkout, required compatibility, destructive targets, hardware setup or
an architectural tradeoff cannot be resolved from evidence. Ask before expanding documentation
work into source/board changes or before a materially different external action. Do not repeatedly
ask for known wiring or derive destination-ground height from operator guesses.

## How to Report Completed Work

Lead with the result. Identify changed documents/behavior, checks actually performed, relevant
historical evidence, unresolved risks and the next concrete action. State what was not tested.
For removals, identify what was replaced and how it can be recovered. Never claim completion of
hardware/phone verification that still requires the user or equipment.

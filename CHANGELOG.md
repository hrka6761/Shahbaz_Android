# Changelog

This is a verified change/milestone history, not an invented published-release history.
Current configured app version is 0.1.0 (code 1); publication status is **To be defined**.

## Unreleased

### 2026-09-22 — Documentation system

- Replaced the legacy root/module README, checklist and standalone-note system with root guidance,
  stable documentation, workflow, API/testing/release guides, module documentation/workflow pairs
  and retrospective architecture records.
- Migrated test evidence, three-role board handoff, safety limits and unresolved tasks; corrected
  stale claims about missing diagnostics tests and disabled-only range results.
- Preserved source, build files, architecture/module membership and existing staged work. Original
  working-tree documentation is recoverable from the ZIP recorded in [AI_Workflow.md](AI_Workflow.md).

### Existing uncommitted integration work, recorded 2026-09-18–22

- Explicit VL53 raw-status/binary-eligibility terminology and acquisition-time/lifecycle handling
  across affected Android adapters and tests; firmware counterpart is in the separate board repo.
- Equal-size dashboard cards and compiled Compose sizing regressions; device execution pending.
- Recorded board sensor-only mask7 bring-up and native USB delivery for three VL53 roles, SHT30
  and MS5611. Not an Android rendering pass or flight qualification.

## Verified Git Milestones

Dates below are from the local Git author-date history, distinct from earlier test execution dates.

| Date | Commit | Recorded change |
| --- | --- | --- |
| 2026-09-12 | `0532adb` | Rename Android black box Gradle module; retain public package |
| 2026-09-12 | `03657ad` | Document Android flight-stack review |
| 2026-09-12 | `126fb27` | Harden mission reports and black-box behavior |
| 2026-09-12 | `34f2d62` | Harden flight timing and actuator admission |
| 2026-09-10 | `ef1776b` | Document and harden autonomous flight stack |
| 2026-09-03 | `ce69356` | Implement point-to-point flight stack |

These entries do not establish released APKs or remote synchronization. See Git for full history
and [TEST_DOCUMENTATION.md](TEST_DOCUMENTATION.md) for what was actually validated.

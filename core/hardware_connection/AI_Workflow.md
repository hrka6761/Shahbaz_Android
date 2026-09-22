# Board connection workflow

Updated: 2026-09-22. Read [agent guidance](../../AI_AGENT_GUIDANCE.md), [root workflow](../../AI_Workflow.md), and [module documentation](MODULE_DOCUMENTATION.md).

## Module Status

Protocol and parser implemented; narrow PC native-USB validation recorded, Android end-to-end validation pending. Project phase: non-flight-qualified integration and sensor-only bench validation.

## Completed Work

- Existing project/module analyzed against production sources, build configuration and available tests.
- Documentation system created on 2026-09-22; this migration changes no source, build configuration or module boundary.
- Existing sequence/acquisition-time, quality, clock-bound, permission, handshake and actuator guard logic was analyzed. The earlier 2026-09-22 sensor-only bench stream carried Ground/Up/Front-left plus environmental telemetry; root workflow preserves exact evidence.

## Current Task

Documentation migration and handoff are complete; no implementation change was part of this task. Root workflow records final migration checks. Tests were not rerun for documentation-only work.

## Next Steps

Verify phone Ready, three live range cards and the fourth absent card using the installed bench image; capture Black Box events for permission/reconnect/stale states. Investigate pressure separately and restore the fourth role only after board-side verification.

Focused command: `./gradlew.bat :core:hardware_connection:testDebugUnitTest --no-daemon`. See [testing documentation](../../TEST_DOCUMENTATION.md) for broader gates and the distinction between historical and fresh evidence.

## Decisions

Native USB is distinct from programming UART. Preserve session generation/token and timing uncertainty. Unknown timing may be displayed but cannot gain control authority. Physical commands remain default-off.

## Known Issues

Front-right is excluded by bench mask 7. Roughly 44,450 Pa is transport-valid but not physically validated; auxiliary range cadence was slower than nominal. PC success does not establish Android USB or sensor accuracy.

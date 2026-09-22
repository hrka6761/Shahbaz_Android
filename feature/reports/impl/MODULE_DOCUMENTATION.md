# Report List and Batch Management

Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [project documentation](../../../PROJECT_DOCUMENTATION.md), [Black Box guide](../../../core/black_box/MODULE_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:feature:reports:impl` lists app-private diagnostic sessions and manages eligible completed reports. It does not record sensor telemetry or parse USB frames. Public package: `ir.hrka.shahbaz.feature.reports`; namespace adds `.impl`. App owns routes to Settings and Report Details.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures Compose. [Production package](src/main/kotlin/ir/hrka/shahbaz/feature/reports) contains screen/view model/presenter; [tests](src/test/kotlin/ir/hrka/shahbaz/feature/reports) cover request/selection/mutation policy. The module owns no manifest, XML resources or runtime permissions; UI copy is Kotlin.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `ReportsScreen.kt` | Status cards, empty/loading states, long-press selection, batch controls, refresh, messages and back handling. |
| `ReportsViewModel.kt`: `ReportsViewModel`, `ReportsUiState`, `isActiveReport` | IO/lifecycle adapter, immutable state and deletion audit. |
| `ReportsPresenter.kt`: `ReportsPresenter`, `ReportsDataSource` | Internal testable refresh cancellation, selection, serialized mutation/reload and failures. |
| `ReportsPresenterTest.kt` | Eleven tests covering stale work, selection, repeated taps, partial batch failure and reload cleanup. |

## Public API

`ReportsScreen(onBack, onOpenReportDetails, ...)` returns a stable session ID through the details callback, never a file path. The view model exposes uiState plus refresh, selection/toggle/select-all/clear, delete-selected and message-clear operations.

Reports show ACTIVE, COMPLETED, CRASHED, ABNORMAL_TERMINATION or incomplete state. Active sessions cannot be selected/deleted. Refresh reconciles selection against current storage. Delete cancels stale reads, serializes with storage reads and reloads even after partial failure; repeated taps do not duplicate a pending mutation. A failed post-delete reload clears potentially deleted entries rather than display them as authoritative.

## Dependencies

Only project implementation dependency: `:core:black_box`. External: AndroidX lifecycle, coroutines, Compose/Material 3; JUnit/coroutine tooling for tests. No sibling-feature dependency.

## Usage Guide

Obtain details via the public Black Box reports API on IO. App navigates with session IDs. The adapter records an IMPORTANT deletion audit before cancellable result delivery; errors release busy state and become user-visible messages.

Validate with `./gradlew.bat :feature:reports:impl:testDebugUnitTest :feature:reports:impl:lintDebug --no-daemon`; manually verify selection gestures, errors, detail navigation and back behavior on a device.

## Development Rules

Retain active-session protection in both UI and core storage, cancellation safety and durable mutation auditing. Do not implement parsing, naming, recovery, redaction or file sharing here. Report Details owns sharing/export; app owns navigation. Never treat an empty/error response as permission to delete an unknown session.

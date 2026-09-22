# Single Report Details and Viewer

Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [project documentation](../../../PROJECT_DOCUMENTATION.md), [Black Box guide](../../../core/black_box/MODULE_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:feature:report_details:impl` presents one session's metadata, paged text and search, with copy/share/export and guarded deletion. Public package: `ir.hrka.shahbaz.feature.reportdetails`; namespace adds `.impl`. The underscore in the Gradle path does not appear in the Kotlin package.

## Module Structure

[build.gradle.kts](build.gradle.kts): Compose Android library. [Production package](src/main/kotlin/ir/hrka/shahbaz/feature/reportdetails): screen/view model/presenter. [Manifest](src/main/AndroidManifest.xml) and [black_box_file_paths.xml](src/main/res/xml/black_box_file_paths.xml) configure scoped FileProvider sharing. [Tests](src/test/kotlin/ir/hrka/shahbaz/feature/reportdetails) exercise request coordination, not Android providers.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `ReportDetailsScreen.kt` | Internal DETAILS/VIEWER routes, metadata, text/search, load-more, clipboard/share/export/delete and system back behavior. |
| `ReportDetailsViewModel.kt`: `ReportDetailsViewModel`, `ReportDetailsUiState`, `isActiveReport` | IO/lifecycle adapter for report details, chunks, search, file resolution, deletion and document export. |
| `ReportDetailsPresenter.kt`: `ReportDetailsPresenter`, `ReportDetailsDataSource` | Internal session-scoped cancellation, one-page reservation, search debounce and recoverable failure handling. |
| `AndroidManifest.xml`, `black_box_file_paths.xml` | Provider authority and allowed app-private reports path only. |
| `ReportDetailsPresenterTest.kt` | Twelve tests for concurrent paging, session changes, stale results/errors, debounce, missing files and retry. |

## Public API

`ReportDetailsScreen(sessionId, onBack, ...)` is the entry point. View model operations cover load/open, load more, search, delete, safe file lookup, export and messages. Public uiState reports metadata, loaded text, search matches and busy/error state.

Changing session ID clears old text/search; reloading the same ID preserves them. Chunks resume from `nextReportOffsetBytes`; null means end-of-file. Use the core-returned byte offset to preserve UTF-8. Only explicitly requested pages append. Search is debounced 200 ms, capped at 50 matches, canceled when superseded and separate from the loaded-text window.

## Dependencies

Only project implementation dependency: `:core:black_box`. External: AndroidX lifecycle/activity-result/core FileProvider support, coroutines, Compose/Material 3. Tests use JUnit/coroutine tooling. No Reports/app dependency.

## Usage Guide

App supplies a session ID, not arbitrary file paths. Copy uses currently loaded text. Share uses authority `${applicationId}.flightblackbox.fileprovider`, temporary read grants and only `files/black_box/reports/`. Export opens a user-selected Storage Access Framework destination; file lookup/provider copying runs on IO.

Missing/concurrently removed files are explicit UI states. Delete is disabled for active reports and independently denied by core storage; successful mutation is audited. Cancellation must not allow a previous report's page, error or search to update the current session.

Run `./gradlew.bat :feature:report_details:impl:testDebugUnitTest :feature:report_details:impl:lintDebug --no-daemon`. Clipboard, chooser, scoped URI grants, SAF provider failures and navigation require device checks.

## Development Rules

Keep loading/search bounded; do not read entire reports for ordinary viewing. Do not broaden FileProvider paths, expose private metadata, use unvalidated session IDs as paths or bypass active-report deletion checks. Reports can contain sensitive diagnostics; export/share must remain user-directed. Provider/OEM acceptance coverage is **To be defined**.

# Diagnostics Settings

Read [agent guidance](../../../AI_AGENT_GUIDANCE.md), [project documentation](../../../PROJECT_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:feature:settings:impl` is the diagnostics summary and entry point to report management. Despite its name, it does not edit controller gains, mission limits, QNH, firmware or persistent user preferences. Public package: `ir.hrka.shahbaz.feature.settings`; namespace adds `.impl`.

## Module Structure

[build.gradle.kts](build.gradle.kts) configures a Compose Android library. [Production package](src/main/kotlin/ir/hrka/shahbaz/feature/settings) contains screen/view model/presenter. The manifest adds no components or permissions; current UI copy is Kotlin, with no XML resources. [Tests](src/test/kotlin/ir/hrka/shahbaz/feature/settings) exercise the presenter.

## Files and Classes

| File | Responsibility |
| --- | --- |
| `SettingsScreen.kt` | Summary cards, progress/error/retry, refresh, back and Manage Reports action. |
| `SettingsViewModel.kt`: `SettingsViewModel`, `SettingsUiState` | Android lifecycle adapter, IO reads of storage statistics/all report details, immutable StateFlow. |
| `SettingsPresenter.kt`: `SettingsPresenter`, `SettingsSnapshot` | Testable latest-refresh-wins cancellation, aggregation and busy/error/last-good-data handling. |
| `SettingsPresenterTest.kt` | Five tests for complete publication, failure/retry and canceled/stale success/error/queued work. |

## Public API

`SettingsScreen(onBack, onOpenReports, ...)` is the entry point, using the current ViewModelStoreOwner by default. `SettingsViewModel.uiState` exposes report/active counts, total bytes and summed warnings/errors; `refresh()` reloads. Navigation is callbacks to app, not sibling imports.

## Dependencies

Project: implementation of `:core:black_box`. External implementation: AndroidX lifecycle, coroutines and Compose/Material 3. JUnit/coroutine test tooling validates request coordination. No dependency on Reports, dashboard or app.

## Usage Guide

App enters this screen from its navigator. The view model reads `FlightBlackBox.reports(context).storageStats()` and `getAllReportDetails()` off the main thread. Refresh cancels its predecessor and suppresses late results/exceptions; failure retains the last good summary, releases busy state and allows retry.

Run `./gradlew.bat :feature:settings:impl:testDebugUnitTest :feature:settings:impl:lintDebug --no-daemon`. Device checks cover visible errors/progress and back/report navigation.

## Development Rules

Keep this feature read-only. Storage mutation/authorization belongs in the report API and report-management features. Do not duplicate file parsing, add direct report directory access or infer a settings editor from the module name. Any actual flight settings workflow is **To be defined**.

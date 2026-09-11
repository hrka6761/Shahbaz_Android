# `:feature:settings:impl`

The Settings feature is currently the entry point for Shahbaz diagnostics and Flight Black Box
report management. Despite the module name, it does not yet edit flight-controller gains, mission
limits, QNH, board firmware settings, or persistent user preferences.

Start with the [project overview](../../../README.md) for the end-to-end aircraft architecture.

## Responsibilities

- Show aggregate Flight Black Box storage information: report count, active-report count, and total
  bytes.
- Sum warning and error counts across all report details.
- Refresh the summary without blocking the main thread.
- Navigate to `:feature:reports:impl` through a callback owned by `:app`.
- Keep report storage and parsing inside `:core:flight_black_box`.

## Files and types

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/feature/settings/SettingsScreen.kt` | `SettingsScreen` | Material 3 screen, refresh action, back handling, summary card, and Manage Reports action. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/settings/SettingsViewModel.kt` | `SettingsViewModel`, `SettingsUiState` | Loads report details and storage statistics on `Dispatchers.IO`, then exposes immutable screen state through `StateFlow`. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/settings/SettingsPresenter.kt` | `SettingsPresenter`, `SettingsSnapshot` | Testable latest-refresh-wins cancellation and error/busy handling while preserving the last successful summary. |
| `src/main/AndroidManifest.xml` | Empty feature manifest | Contributes no permission, component, or hardware requirement. |
| `build.gradle.kts` | Android-library configuration | Enables Compose and depends on `:core:flight_black_box`. |

The Android namespace is `ir.hrka.shahbaz.feature.settings.impl`; consumer-facing Kotlin types use
package `ir.hrka.shahbaz.feature.settings`.

## Public surface and data flow

`SettingsScreen(onBack, onOpenReports, ...)` is the UI entry point. By default it obtains a
`SettingsViewModel` from the current Compose `ViewModelStoreOwner`. The view model calls
`FlightBlackBox.reports(context)`, reads `storageStats()` and `getAllReportDetails()` on the IO
dispatcher, and publishes `SettingsUiState`.

Starting a refresh cancels its predecessor. Cancelled storage calls cannot publish late results or
errors over a newer request, even if the underlying blocking IO completes later. A progress bar
shows pending work; a visible failure message preserves the last successful totals and clears on
retry.

```text
:app navigation
    -> SettingsScreen
    -> SettingsViewModel.refresh()
    -> FlightBlackBoxReports
    -> SettingsUiState
    -> summary card / Manage Reports callback
```

The feature is read-only. Report deletion belongs to `:feature:reports:impl` and
`:feature:report_details:impl`; recorder configuration and storage rules belong to
`:core:flight_black_box`.

## Dependencies and ownership

The only project dependency is `implementation(projects.core.flightBlackBox)`. The feature also
uses AndroidX lifecycle, coroutines, and Compose/Material 3. No core module or sibling feature may
depend on this implementation module. `:app` owns navigation to and from it.

All current UI copy is declared in Kotlin. This module owns no XML resources and requests no
runtime permissions.

## Verification

```powershell
.\gradlew.bat :feature:settings:impl:testDebugUnitTest `
  :feature:settings:impl:lintDebug :feature:settings:impl:assembleDebug --no-daemon
```

`SettingsPresenterTest` covers complete summary publication, failure/retry, stale success and
exception suppression, and cancellation of redundant queued scans using controlled coroutine
scheduling. Manually verify progress/error rendering, back navigation, and the Manage Reports
route. Storage semantics are tested in `:core:flight_black_box`.

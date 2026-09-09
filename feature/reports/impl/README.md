# `:feature:reports:impl`

The Reports feature lists the app-private Flight Black Box sessions and allows users to inspect or
delete completed reports. It is presentation and orchestration code over
`:core:flight_black_box`; it neither records flight events nor parses the wire protocol.

Start with the [project overview](../../../README.md) and the
[Flight Black Box guide](../../../core/flight_black_box/README.md).

## Responsibilities

- Load `FbbReportDetails` for every stored report on `Dispatchers.IO`.
- Render loading, empty, active, completed, crashed, abnormal, and incomplete report states.
- Open one report by passing its session ID back to the app-owned navigator.
- Support long-press selection, select-all, clear-selection, and batch deletion.
- Prevent active reports from being selected or deleted.
- Record report-deletion actions in the active Flight Black Box session.

## Files and types

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/feature/reports/ReportsScreen.kt` | `ReportsScreen` | Material 3 list, status cards, selection mode, deletion controls, messages, refresh, and back handling. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/reports/ReportsViewModel.kt` | `ReportsViewModel`, `ReportsUiState`, `FbbReportDetails.isActiveReport` | Loads reports, owns selection state, rejects active-session deletion, invokes storage deletion, and exposes `StateFlow`. |
| `build.gradle.kts` | Android-library configuration | Enables Compose and depends on `:core:flight_black_box`. |

The Android namespace is `ir.hrka.shahbaz.feature.reports.impl`; consumer-facing Kotlin types use
package `ir.hrka.shahbaz.feature.reports`. The module has no manifest because it contributes no
Android component, permission, or hardware requirement.

## Public surface and state flow

`ReportsScreen(onBack, onOpenReportDetails, ...)` is the feature entry point. The details callback
receives the stable Flight Black Box session ID, not a file path. `ReportsViewModel.uiState`
contains the loaded reports, selected IDs, selection-mode flag, busy state, and one-shot message.

```text
FlightBlackBoxReports.getAllReportDetails()
    -> ReportsViewModel
    -> ReportsUiState
    -> ReportsScreen
       +-> onOpenReportDetails(sessionId) -> :app
       +-> deleteReports(selectedSessionIds)
```

Selection is reconciled after every refresh so IDs for reports that disappeared are removed.
`deleteSelectedReports()` performs storage work on the IO dispatcher, writes an IMPORTANT audit
event, clears selection, refreshes the list, and exposes a snackbar message.

## Dependencies and boundaries

The only project dependency is `implementation(projects.core.flightBlackBox)`. AndroidX lifecycle,
coroutines, and Compose/Material 3 are implementation details. `:app` owns the Settings -> Reports
-> Report Details route; this module does not depend on either sibling feature.

Report creation, recovery, redaction, durability, file naming, and deletion authorization remain
inside `:core:flight_black_box`. Sharing/exporting one report belongs to
`:feature:report_details:impl`.

All current UI copy is declared in Kotlin, and the module owns no XML resources or permissions.

## Verification

```powershell
.\gradlew.bat :feature:reports:impl:testDebugUnitTest `
  :feature:reports:impl:lintDebug :feature:reports:impl:assembleDebug --no-daemon
```

There are currently no feature-local test sources. Manually verify empty/loading states, refresh,
opening details, selection/back behavior, batch deletion, and the rule that the active report can
never be selected. Core report-storage behavior is covered by `:core:flight_black_box` tests.

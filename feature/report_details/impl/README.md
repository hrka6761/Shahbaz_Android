# `:feature:report_details:impl`

The Report Details feature presents metadata for one Flight Black Box session and provides a
bounded text viewer, search, copy, share, export, and deletion actions. It receives a session ID
from `:app` and accesses files only through the public `:core:flight_black_box` report API.

Start with the [project overview](../../../README.md) and the
[Flight Black Box guide](../../../core/flight_black_box/README.md).

## Responsibilities

- Load one `FbbReportDetails` by session ID on `Dispatchers.IO`.
- Display status, file name, start/end time, duration, event/warning/error counts, and file size.
- Read report text in bounded chunks and append only when the user requests Load More.
- Search the report through the core report API, capped at 50 matches per query.
- Copy the currently loaded text, share the private report through a scoped `FileProvider` URI, or
  export it through Android's Storage Access Framework.
- Delete only a non-active report and audit the action in the current session.
- Treat a missing or concurrently removed report as an explicit user-visible state.

## Files and types

| Path | Main declarations | Role |
| --- | --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/feature/reportdetails/ReportDetailsScreen.kt` | `ReportDetailsScreen` | Details/viewer routes, Material 3 UI, copy/share/export/delete actions, and system back behavior. |
| `src/main/kotlin/ir/hrka/shahbaz/feature/reportdetails/ReportDetailsViewModel.kt` | `ReportDetailsViewModel`, `ReportDetailsUiState`, `FbbReportDetails.isActiveReport` | Loads metadata/chunks/search matches, resolves report files, deletes eligible reports, and exposes `StateFlow`. |
| `src/main/AndroidManifest.xml` | `FileProvider` declaration | Exposes only approved report files as temporary read-only content URIs. |
| `src/main/res/xml/flight_black_box_file_paths.xml` | Provider path policy | Limits sharing to `files/flight_black_box/reports/`. |
| `build.gradle.kts` | Android-library configuration | Enables Compose and depends on `:core:flight_black_box`. |

The Gradle path contains an underscore, `:feature:report_details:impl`; the Android namespace is
`ir.hrka.shahbaz.feature.reportdetails.impl`, and consumer-facing Kotlin types use package
`ir.hrka.shahbaz.feature.reportdetails`.

## Public surface and data flow

`ReportDetailsScreen(sessionId, onBack, ...)` is the feature entry point. Its internal DETAILS and
VIEWER routes do not escape the module. A new session ID resets previously loaded text and search
state; reloading the same session preserves them.

```text
:app passes sessionId
    -> ReportDetailsViewModel.loadReportDetails()
    -> FlightBlackBoxReports
       +-> metadata
       +-> readReportChunk(offset)
       +-> searchReport(query, maxMatches = 50)
       +-> getReportFile() / deleteReport()
    -> ReportDetailsUiState -> ReportDetailsScreen
```

The viewer does not assume the entire report fits in memory. `nextReportOffsetBytes == null` means
there is no further chunk. Search is performed by the core API and displayed separately from the
loaded-text window.

## Sharing and deletion safety

Sharing uses `${applicationId}.flightblackbox.fileprovider`, grants temporary read access, and
never exposes the whole app-private files directory. Export copies to a user-selected
`content://` destination. Active reports disable the Delete button, and the core storage layer
enforces the same rule independently.

## Dependencies and ownership

The only project dependency is `implementation(projects.core.flightBlackBox)`. AndroidX lifecycle,
activity-result APIs, coroutines, Compose/Material 3, and `FileProvider` support are implementation
details. Navigation to the reports list remains in `:app`; this feature has no dependency on
`:feature:reports:impl`.

## Verification

```powershell
.\gradlew.bat :feature:report_details:impl:testDebugUnitTest `
  :feature:report_details:impl:lintDebug :feature:report_details:impl:assembleDebug --no-daemon
```

There are currently no feature-local test sources. Manually verify missing/active/completed report
states, chunk pagination, searching, clipboard copy, chooser sharing, document export, deletion,
and back behavior from both the viewer and details page. Core storage and parser semantics are
covered by `:core:flight_black_box` tests.

# `:app`

The deployable Android application and composition root for Shahbaz. It switches from flight setup
to the dashboard after a validated `FlightPlan` is confirmed, hosts Settings and Flight Black Box
report navigation, connects Activity lifecycle to the visible feature, applies the shared design
system, and owns application-level resources. See the [project overview](../README.md) for the
complete mission flow, module graph, and current flight-readiness limitations.

## Responsibilities

The location-to-mission adapter preserves both provider accuracy and timestamp uncertainty in
addition to the original monotonic acquisition time. It does not filter position or manufacture
new sensor evidence; estimation belongs to the controller. See the
[sensor stability design](../docs/SENSOR_ESTIMATION_AND_STABILITY.md) for all sensor consumers.

- Declare the application ID, launcher activity, and application-level metadata.
- Initialize the process-wide `FlightBlackBox` before Activity or feature work starts, and record
  process foreground/background plus Activity lifecycle transitions.
- Request coarse and fine location permission and open app or device location settings when requested by the feature UI.
- Create `MapViewModel`, collect its `StateFlow`, and pass destination, cruise-altitude, and system
  event callbacks to `MapScreen`. Destination-ground height is deliberately not operator input.
- Create `DashboardViewModel`, which owns the dashboard runtime composition, bridge explicitly
  typed phone position/orientation state plus the GPS fix's original monotonic timestamp and
  accuracy, and render `DashboardScreen` after setup confirmation.
- Route dashboard Start/Abort/E-STOP callbacks to `DashboardViewModel`; the view model submits them
  to its runtime, and no UI callback arms motors directly.
- Own the small app route graph (`FLIGHT`, `SETTINGS`, `REPORTS`, and `REPORT_DETAILS`) and its
  Back behavior, including the selected report session and the dashboard-to-setup transition.
- Keep the screen awake only while a mission is in an active flight phase; clear the window flag
  in standby and terminal phases.
- Give each map-bearing destination its own lifecycle and destroy the outgoing lifecycle before
  navigation so MapLibre releases its native renderer before the next map is created.
- Scope location and compass lifecycle work to the visible flight route so it stops in Settings, Reports, and whenever the app is not visible.
- Apply `ShahbazTheme` around the app content.
- Package the final APK. USB discovery, USB-device permission, Protocol v2, and board telemetry are
  owned entirely by `:core:hardware_connection`; `:app` never opens a USB device directly.

## Directory and package structure

| Path | Ownership |
| --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/ShahbazApplication.kt` | Process entry point; initializes Flight Black Box diagnostics and records application/activity lifecycle. |
| `src/main/kotlin/ir/hrka/shahbaz/MainActivity.kt` | Launcher activity, app-route state, feature composition, permission/settings contracts, phone-to-flight adapters, wake-lock policy, and top-level Back handling. |
| `src/main/kotlin/ir/hrka/shahbaz/NavigationLifecycleOwner.kt` | Navigation-scoped lifecycle teardown for native map views. |
| `src/main/AndroidManifest.xml` | Declares `ShahbazApplication`, the exported launcher Activity, and application metadata. Feature permissions/providers merge in from their owning modules. |
| `src/main/res/mipmap-*` and `drawable/` | Launcher icon assets. |
| `src/main/res/values/` | Application name and platform launch theme. |
| `src/main/res/xml/` | Backup and data-extraction policy. |
| `src/test/` | JVM tests for the app smoke contract, phone-state mapping, active-phase wake-lock decision, and navigation lifecycle teardown. |
| `src/androidTest/` | Connected package/instrumentation smoke test. |

The Gradle namespace and application ID are both `ir.hrka.shahbaz`.

## Public entry points

- `ShahbazApplication` is Android's process entry point and must remain the manifest application class
  so diagnostics are ready before `MainActivity`.
- `MainActivity` is the exported Android launcher entry point. It is started by Android rather than called as a library API.
- The generated debug APK is the module's distributable output.

## Dependency direction

```mermaid
graph LR
  app[":app"]
  blackbox[":core:flight_black_box"]
  designsystem[":core:designsystem"]
  map[":feature:map:impl"]
  dashboard[":feature:dashboard:impl"]
  settings[":feature:settings:impl"]
  reports[":feature:reports:impl"]
  details[":feature:report_details:impl"]

  app -.->|implementation| blackbox
  app -.->|implementation| designsystem
  app -.->|implementation| map
  app -.->|implementation| dashboard
  app -.->|implementation| settings
  app -.->|implementation| reports
  app -.->|implementation| details
```

`:app` is a terminal consumer. No core or feature module may depend on it.

## Using this module

Developers run this module to exercise the complete product. New app-wide Android integration
belongs here; feature behavior should remain in its owning feature module. `MainActivity` may adapt
types and coordinate lifecycles, but it must not reimplement map, dashboard, USB, autopilot,
flight-controller, or report-storage behavior. Selecting
Start is forwarded to the dashboard-owned serialized mission runtime. A statically valid plan then
enters preflight; an invalid plan remains in Standby with its policy blocker. Neither path bypasses
the autopilot or flight-controller arming gates.

```powershell
.\gradlew.bat :app:installDebug
```

Android Studio should use the `app` run configuration and an API 31+ device or emulator.

## Resource ownership

This module owns launcher icons, the application label, application/activity manifest declarations,
backup rules, and the platform XML theme used while the activity starts. Map permissions, the
optional GPS declaration, copy, and map UI resources live in `:feature:map:impl`; optional compass
and accelerometer declarations live in `:core:compass`; the optional USB-host declaration lives in
`:core:hardware_connection`; and the report-details feature contributes the scoped `FileProvider`
used to share Flight Black Box reports. Compose colors, typography, and reusable instruments live
in `:core:designsystem`.

## Test and build

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

Run connected tests with a device or emulator:

```powershell
.\gradlew.bat :app:connectedDebugAndroidTest
```

Permission, settings, activity lifecycle, GPS, network, destination-to-cruise-altitude navigation,
mission-intent dispatch, and sensor flows should also be exercised on a physical device. The
present sensor-only interface-board firmware and unavailable production landing/safety providers
intentionally keep autonomous arming blocked; an installed APK is not a physical-flight-ready
system.

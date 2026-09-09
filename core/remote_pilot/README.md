# `:core:remote_pilot`

Reserved core module for the future Shahbaz remote-pilot layer.

See the [project overview](../../README.md) for the implemented autonomous path and the rule that
all pilot implementations must remain separate from hardware transport.

Implementation is intentionally postponed. This module currently contains only a package marker so
the project has a stable Gradle module and namespace for future manual-pilot input handling,
joystick/stick normalization, pilot intent validation, arming intent, and conversion of operator
commands into `:core:flight_controller` targets.

The current module has **no production or project dependency**. `build.gradle.kts` configures an
Android library and only a JUnit test dependency; `RemotePilotModule.kt` contains the empty
`RemotePilotModule` marker object. This is intentional: the future contract and adapter must be
designed rather than pre-coupling the placeholder to `:core:flight_controller` or
`:core:hardware_connection`.

Expected future boundary:

- Own pilot input interpretation: what target the operator is requesting now.
- Apply operator input dead zones, shaping, rate limits, and command validation.
- Emit explicit flight-controller setpoints and lifecycle requests.
- Avoid owning USB, motor PWM transmission, low-level stabilization, or autonomous missions.

Proposed code must communicate through neutral immutable contracts and an app/feature composition
adapter, following the same independence rule as autopilot and flight controller. The root
`verifyFlightModuleIndependence` task rejects a direct project dependency among these flight
implementation modules.

## Current structure

| Path | Role |
| --- | --- |
| `src/main/kotlin/ir/hrka/shahbaz/remotepilot/RemotePilotModule.kt` | Empty stable package/module marker. |
| `src/main/AndroidManifest.xml` | Empty library manifest. |
| `build.gradle.kts` | API 31 Android-library configuration with no production dependency. |

There are no commands, state models, input adapters, resources, or tests yet.

Verification placeholder:

```powershell
.\gradlew.bat :core:remote_pilot:assembleDebug --no-daemon
```

Assembly proves only that the placeholder module builds; it is not remote-pilot behavior coverage.

# Remote Pilot

Read [AI agent guidance](../../AI_AGENT_GUIDANCE.md) first. See [project architecture](../../PROJECT_DOCUMENTATION.md), [project workflow](../../AI_Workflow.md), [testing guide](../../TEST_DOCUMENTATION.md), and [module workflow](AI_Workflow.md).

## Module Overview

`:core:remote_pilot` is a reserved Android library, not an implemented manual-control system. Its stable namespace is `ir.hrka.shahbaz.remotepilot`. The intended responsibility is future operator-input interpretation into neutral pilot intent; input transport, arbitration, public models, and implementation schedule are **To be defined**.

No joystick support, remote-control networking, stick normalization, arming workflow, or remote-pilot UI currently exists in this module.

## Module Structure

- [build.gradle.kts](build.gradle.kts): Android library, compile SDK 37, minimum SDK 31, Java 17; only JUnit is declared as a test dependency.
- [src/main/AndroidManifest.xml](src/main/AndroidManifest.xml): library manifest.
- [src/main/kotlin/ir/hrka/shahbaz/remotepilot/RemotePilotModule.kt](src/main/kotlin/ir/hrka/shahbaz/remotepilot/RemotePilotModule.kt): sole production Kotlin file.

There are no test sources, resources, commands, state models, or input adapters.

## Files and Classes

`RemotePilotModule.kt` declares only `object RemotePilotModule`, an empty package/module marker. It has no methods, state, or control authority. Build and manifest files establish the existing module without promising functionality.

## Public API

Only the marker object is exposed. A usable remote-pilot API is **To be defined**; consumers must not treat the marker as an input service.

## Dependencies

No production or project dependencies. JUnit is configured for future tests. The root `verifyFlightModuleIndependence` task protects the same independent-implementation rule used by autopilot, controller, and hardware connection.

## Usage Guide

Do not route flight commands through this placeholder. Existing autonomous intent is implemented by `:core:autopilot` and wired by the dashboard composition layer. If remote-pilot work is requested, agree on input trust, loss/timeout behavior, pilot-source arbitration, and neutral contracts before implementation.

```powershell
.\gradlew.bat :core:remote_pilot:assembleDebug verifyFlightModuleIndependence --no-daemon
```

Assembly would verify the placeholder builds; it would not verify remote-pilot behavior.

## Development Rules

Future input shaping, dead zones, rate limits, validation, and pilot intent may belong here once designed. USB, PWM transmission, stabilization, and autonomous mission sequencing do not. Use neutral immutable contracts and a composition-owned adapter; do not add direct controller/hardware/autopilot dependencies to bypass that boundary. Do not describe proposed features as implemented.

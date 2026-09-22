# Build and release documentation

This documents the existing build, not an approved aircraft deployment procedure.
Read [guidance](AI_AGENT_GUIDANCE.md), [tests](TEST_DOCUMENTATION.md) and
[current status](AI_Workflow.md). Documentation migration does not publish or sign a release.

## Build Process

Use JDK 17, the checked-in Gradle 9.5.0 wrapper and an Android SDK installation with platform 37.
Project versions are pinned in [the catalog](gradle/libs.versions.toml); app minSdk31/targetSdk36,
compileSdk37 and Java17 come from [app/build.gradle.kts](app/build.gradle.kts). Supply local SDK
configuration through the developer environment; do not commit `local.properties` or credentials.
Provision the configured repositories/dependencies before using offline mode.

```powershell
.\gradlew.bat :app:assembleDebug --max-workers=2 --no-daemon --console=plain
```

Output: `app/build/outputs/apk/debug/app-debug.apk`. Run the test gate before distributing a changed
build. On an authorized selected device, `:app:installDebug` installs it; installation is not a
readiness test. Complete location setup needs precise foreground location and Google Play services;
map styles/tiles need network. USB integration needs an OTG-capable phone and the native board port.

For a release-variant compile check:

```powershell
.\gradlew.bat :app:assembleRelease --no-daemon
```

The checked-in release configuration has minification disabled and no release signingConfig.
Compiling this variant does not establish a signed distributable or store-ready release.

## Release Process

Production signing/key custody, CI pipeline, release owner, supported-device matrix, distribution
channel, approval process and rollback policy are **To be defined**. No such process is invented
by these documents. Before any release is authorized:

1. Identify the commit plus intentional changes and matched board protocol/image.
2. Execute relevant local/instrumented/integration tests and publish dated limitations.
3. Review permissions, manifest/provider exposure, private report data and signing configuration.
4. Set approved version metadata, update [CHANGELOG.md](CHANGELOG.md), and preserve artifact hashes.
5. Distribute only through the selected approved channel and record exact APK identity.

Flight operation has additional engineering/electrical/legal/site review outside APK delivery.
The build has not been qualified for physical aircraft control.

## Versioning

Current checked-in app metadata is `versionName = "0.1.0"`, `versionCode = 1`. This does not prove
a published 0.1.0 release. Version increment rules and semantic-version compatibility policy are
**To be defined**. Git milestone dates and unreleased work are kept separate from releases.

The public Black Box package remains `com.shahbaz.flightblackbox` although its Gradle module is
`core:black_box`. Do not treat directory/module renaming as permission to break consumer APIs.
Protocol v2 field 8 extends timing evidence while retaining protocol version/header/CRC; older
Android decoders can reject expanded field sets. Match app and board revisions intentionally.

## Deployment Notes

- Default Android physical-actuator opt-in is false. The existing experimental property
  `shahbaz.experimentalPhysicalActuators` is not a release recipe or permission to arm; it opens
  only one gate, and board configuration/evidence/safety-provider gates remain independent.
- Normal board source disables ranging until authorized; the last installed image is a distinct
  explicit sensor-only mask7 configuration. Preserve its artifact identity in the root workflow.
  No firmware command belongs to routine Android documentation maintenance.
- Phone uses native USB `303A:4001`, not the programming UART. Grant Android USB permission.
  Disconnect PC power before moving the same connection to the phone; do not bridge two hosts.
- Never reset the dirty worktree to make a build appear reproducible. Report actual commit,
  configuration, local changes and untested scopes. Do not commit full flash/NVS backups or
  personal diagnostic reports as ordinary release assets.

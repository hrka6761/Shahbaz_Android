# ADR-005 — Independent Black Box module, compatible public package

Status: retrospective implemented rename/ownership; recorded 2026-09-22. Rename evidence:
Git commit `0532adb` (author date 2026-09-12). Broader original design approval date: **To be defined**.

## Context

The app, flight/USB components and report features share diagnostics. The Gradle module was renamed
from `Flight_black_box` to `core:black_box` without renaming its public Kotlin API package.

## Problem

A path cleanup need not break imports; coupling recorder/storage to UI would also blur lifecycle
and report-data ownership.

## Available Options

Rename both module and public API, rename only Gradle/path identity, or retain the old identity.
These alternatives explain the implemented outcome rather than reconstructing undocumented debate.

## Decision

Record `core:black_box` / `projects.core.blackBox` with public `com.shahbaz.flightblackbox`
unchanged. The module owns recorder/configuration/storage/recovery/report APIs and has no Shahbaz
project dependencies. App initializes; report features present/manage through public APIs.

## Reason

The checked-in rename and existing imports demonstrate intentional API compatibility. Public
facade/internal-storage separation keeps shared diagnostics independent from navigation and USB.

## Consequences

Keep DEEP/STRICT recording, explicit hooks, causal IDs and active-report deletion protection.
`@FbbTrace` does not imply automatic instrumentation. Features own FileProvider/export UI and
must not construct unsafe report paths. See [Black Box](../core/black_box/MODULE_DOCUMENTATION.md).

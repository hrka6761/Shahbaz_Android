# ADR-003 — Preserve source evidence time and uncertainty

Status: retrospective implemented measurement contract; recorded 2026-09-22. Original approval
date: **To be defined**. No estimator or protocol change is made by this record.

## Context

Location, phone IMU, board pressure and range update at different rates and cross asynchronous
transport/scheduling boundaries. The control loop often reuses a previous observation.

## Problem

Receipt/loop timestamps can make delayed or repeated data appear new. Differencing noisy samples
at loop rate can create false velocity, and averaging cannot establish arbitrarily precise truth.

## Available Options

Use receipt time, smooth display values without provenance, or retain acquisition time plus
uncertainty through transport/estimation/mission decisions. These are conceptual alternatives.

## Decision

Record the existing source-time contract: original monotonic observations, session clock mapping,
generic acquisition-width field8, nullable/unknown quality, covariance filtering and sample-time
derivatives. Rejected/repeated data cannot refresh evidence; phase dwell needs distinct observations.

## Reason

`TelemetryStore`, `SensorEstimation`, `ControlTargetTracker` and `SourceEvidenceDwell` explicitly
enforce acquisition-based freshness/quality. Their tests cover repeat, gap and numeric boundaries.

## Consequences

Unknown timing can remain displayable but block flight use. Physical noise/bias and timing require
calibration, and confidence can prevent settling at unrealistic tolerances. Preserve separate
pressure and Ground references. Old app/firmware combinations require compatibility checks for
field8. See [API](../API_DOCUMENTATION.md) and [tests](../TEST_DOCUMENTATION.md).

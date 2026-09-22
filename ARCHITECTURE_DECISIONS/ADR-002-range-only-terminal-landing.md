# ADR-002 — Ground-relative terminal landing without destination elevation input

Status: retrospective implemented policy; recorded 2026-09-22. Original approval date:
**To be defined**. This migration does not authorize flight.

## Context

`FlightPlan` holds fixed origin/destination and cruise height above takeoff. Destination terrain
is not known from that input. The autopilot and controller support a distinct ground-relative target.

## Problem

Assuming equal terrain elevations, asking the operator to guess touchdown elevation or treating
pressure altitude as ground contact can produce a wrong landing reference.

## Available Options

Conceptually: guessed/user-entered terrain, barometric-only descent, a separate terrain service,
or a bounded altitude approach followed by actual downward range and independent land detection.
No claim is made that all options were historically evaluated.

## Decision

Record the existing last option: a qualifying fresh projected Ground observation at/below the
2 m ceiling arrests approach; distinct accepted evidence establishes range-only descent.
Handover stays latched, unusable range holds descent and pressure cannot silently substitute.
Touchdown/disarm additionally require sustained independent evidence and board confirmation.

## Reason

The implemented separate target type, `GroundRangeLandingAid` and regression tests enforce a
physical surface reference without introducing destination-ground altitude into `FlightPlan`.

## Consequences

Default 0.15 m sensor-to-surface target requires mounted-aircraft calibration. Missing range or
land detector blocks completion. A configured 2 m limit is not guaranteed optical detection.
Up/front sensors remain telemetry only. See [autopilot](../core/autopilot/MODULE_DOCUMENTATION.md)
and [controller](../core/flight_controller/MODULE_DOCUMENTATION.md).

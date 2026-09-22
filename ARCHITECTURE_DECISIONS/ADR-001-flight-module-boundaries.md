# ADR-001 — Independent flight implementations and explicit composition

Status: retrospective record of implemented structure; recorded 2026-09-22.
Original decision date/approval discussion: **To be defined**. No architecture change is made here.

## Context

Mission policy, feedback control and Android USB have different ownership and testing needs.
`settings.gradle.kts` includes separate autopilot, controller, hardware and remote-pilot modules.

## Problem

Direct implementation dependencies would couple replacement/testing and allow policy or UI to
take over transport/control responsibilities.

## Available Options

Conceptual options are a single combined flight module, direct implementation-to-implementation
dependencies, or separate implementations with neutral boundary types and explicit adapters.
This list is explanatory, not evidence of a historical design meeting.

## Decision

Record the existing third structure: autopilot consumes `flight_contracts`; controller/hardware
keep their own models; `FlightMissionRuntime` in dashboard explicitly converts them and serializes
steps. Remote pilot remains a marker. `verifyFlightModuleIndependence` rejects sibling flight edges.

## Reason

The enforced Gradle boundary and source comments explicitly place conversion/composition outside
the implementations. The separation makes ownership and adapter invariants testable.

## Consequences

Adapters must cover every enum, unit, deadline, timestamp and uncertainty field. Some neutral
types intentionally duplicate implementation views. Independence is not process isolation or
hard-real-time scheduling. See [project guide](../PROJECT_DOCUMENTATION.md) and
[dashboard module](../feature/dashboard/impl/MODULE_DOCUMENTATION.md).

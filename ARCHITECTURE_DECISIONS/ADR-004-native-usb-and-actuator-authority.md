# ADR-004 — One native USB owner with guarded actuator authority

Status: retrospective implemented boundary; recorded 2026-09-22. Original approval date:
**To be defined**. Sensor bench results do not authorize actuator testing.

## Context

The Android application talks to a separate ESP32-S3 peripheral through custom Protocol v2.
Phone lifecycle, permission, link resets and queued work can outlive a particular attachment.

## Problem

Multiple raw USB clients, unbound queued commands and independently delivered motor values could
conflict with current safety/session state.

## Available Options

Feature-owned raw USB, a single validated facade, or a different external flight-controller
protocol/architecture. These are conceptual options; adoption of an alternative is not approved here.

## Decision

Record `HardwareConnection` as Android's single facade, with exact native VID/PID, staged Ready
handshake, session/time/sequence checks, attachment-bound command admission and coherent four-motor
frames. Dashboard adapts controller actions. Actuation defaults off; stop/close retains safety handling.

## Reason

Transport/session classes, actuator guards and the runtime enforce these ownership/freshness rules;
module tests exercise replay, admission and frame invariants.

## Consequences

Protocol reception is not optical accuracy or phone rendering. Board watchdog behavior cannot
replace Android stabilization after link loss. Coherent messages do not prove simultaneous physical
PWM latching. Separate evidence/authority is required for real outputs and flight. See
[hardware module](../core/hardware_connection/MODULE_DOCUMENTATION.md) and [API](../API_DOCUMENTATION.md).

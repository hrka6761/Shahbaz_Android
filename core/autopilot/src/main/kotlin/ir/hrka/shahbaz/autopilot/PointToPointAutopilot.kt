package ir.hrka.shahbaz.autopilot

import ir.hrka.shahbaz.core.domain.wgs84GeodesicDistanceMeters
import ir.hrka.shahbaz.core.model.FlightPlan
import ir.hrka.shahbaz.core.model.GeoCoordinate
import ir.hrka.shahbaz.flightcontracts.ControlTargetStatus
import ir.hrka.shahbaz.flightcontracts.FlightControlCommand
import ir.hrka.shahbaz.flightcontracts.FlightControlSetpoint
import ir.hrka.shahbaz.flightcontracts.FlightControllerArmingState
import ir.hrka.shahbaz.flightcontracts.FlightControllerLifecycleRequest
import ir.hrka.shahbaz.flightcontracts.FlightControllerSnapshot
import ir.hrka.shahbaz.flightcontracts.GeoPoint
import ir.hrka.shahbaz.flightcontracts.GroundRelativePositionControlTarget
import ir.hrka.shahbaz.flightcontracts.PositionControlTarget
import ir.hrka.shahbaz.flightcontracts.Vector3d
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Deterministic point-to-point mission sequencer. It performs no I/O and owns no actuator API. */
internal class PointToPointAutopilot(
    private val flightPlan: FlightPlan,
    private val config: AutopilotConfig,
) : Autopilot {
    private var phase = AutopilotPhase.STANDBY
    private var phaseStartedAtNanos: Long? = null
    private var missionStartedAtNanos: Long? = null
    private var lastStepAtNanos: Long? = null
    private var nextCommandSequence = 0L
    private var lastIssuedCommandSequence: Long? = null
    private var lastIssuedCommandPhase: AutopilotPhase? = null
    private val targetDwell = SourceEvidenceDwell()
    private val touchdownDwell = SourceEvidenceDwell()
    private var everArmed = false
    private var airborneObserved = false
    private var abortingToOrigin = false
    private var missionOutcomeAborted = false
    private var landingCommittedToTouchdown = false
    private var missionTimeoutHandled = false
    private var phaseTimeoutHandledForStartNanos: Long? = null
    private var returnClimbHorizontal = Vector3d.ZERO
    private var returnYawRadians: Double? = null
    private var landingHorizontal = Vector3d.ZERO
    private var landingInitialAltitudeMeters = 0.0
    private var phaseMotion: PhaseMotion? = null
    private var landingProfile: LandingApproachDescentProfile? = null
    private val groundRangeLandingAid = GroundRangeLandingAid(config)
    private var groundRangeDecision = GroundRangeLandingDecision(
        LandingRangeAidState.INACTIVE,
    )
    private var lastIssuedTargetFinal = false
    private var latchedIssues: List<AutopilotIssue> = emptyList()
    private var activeTarget: Vector3d? = null
    // Both inputs are immutable; avoid repeated geodesic work on every standby loop iteration.
    private val missionValidationIssues = validateMission()

    private val mutableSnapshot = MutableStateFlow(
        AutopilotSnapshot(
            phase = phase,
            flightPlan = flightPlan,
            issues = missionValidationIssues,
        ),
    )
    override val snapshot: StateFlow<AutopilotSnapshot> = mutableSnapshot.asStateFlow()

    override fun step(input: AutopilotInput, request: AutopilotRequest): AutopilotOutput {
        val now = input.timestampNanos
        // Emergency stop must win even when the caller's clock or ordinary control state is bad.
        if (
            request == AutopilotRequest.EMERGENCY_STOP ||
            input.flightController.armingState == FlightControllerArmingState.EMERGENCY_STOPPED
        ) {
            emergencyStop(now)
            return output(input)
        }
        val priorTimestamp = lastStepAtNanos
        if (priorTimestamp != null && now <= priorTimestamp) {
            fail(
                now,
                issue(
                    AutopilotIssueCode.TIMESTAMP_NOT_MONOTONIC,
                    "Autopilot timestamps must advance strictly monotonically",
                ),
            )
            return output(input)
        }
        lastStepAtNanos = now

        observeLandingDetector(input)
        if (handleControllerTerminalState(input)) return output(input)
        if (phase == AutopilotPhase.LANDING) updateGroundRangeDecision(input)

        // Once independent evidence confirms touchdown, removing thrust takes precedence over
        // route, wind, energy, and timeout contingencies that would otherwise command a go-around.
        // Explicit emergency stop and controller terminal states intentionally remain above it.
        if (phase == AutopilotPhase.LANDING && touchdownConfirmed(input)) {
            if (request == AutopilotRequest.ABORT) missionOutcomeAborted = true
            latchIssues(inFlightSafetyIssues(input))
            transition(AutopilotPhase.DISARMING, now)
            return output(input)
        }

        if (request == AutopilotRequest.ABORT) {
            handleAbortRequest(input)
        }

        if (isAirborneMissionPhase()) {
            val safetyIssues = inFlightSafetyIssues(input)
            if (safetyIssues.isNotEmpty()) {
                containInFlightSafetyLoss(input, safetyIssues)
            }
        }

        if (phase == AutopilotPhase.CRUISE || phase == AutopilotPhase.LANDING) {
            routeCorridorIssue(input)?.let { corridorIssue ->
                containInFlightSafetyLoss(input, listOf(corridorIssue))
            }
        }

        enforceTimeouts(input)
        advanceState(input, request)
        return output(input)
    }

    private fun advanceState(input: AutopilotInput, request: AutopilotRequest) {
        val now = input.timestampNanos
        when (phase) {
            AutopilotPhase.STANDBY -> if (request == AutopilotRequest.START) {
                val missionIssues = missionValidationIssues
                if (missionIssues.isEmpty()) {
                    missionStartedAtNanos = now
                    abortingToOrigin = false
                    missionOutcomeAborted = false
                    landingCommittedToTouchdown = false
                    missionTimeoutHandled = false
                    latchedIssues = emptyList()
                    transition(AutopilotPhase.PREFLIGHT, now)
                } else {
                    latchedIssues = missionIssues
                }
            }

            AutopilotPhase.PREFLIGHT -> {
                val blockers = preflightIssues(input)
                if (blockers.isEmpty()) {
                    latchedIssues = emptyList()
                    transition(AutopilotPhase.ARMING, now)
                }
            }

            AutopilotPhase.ARMING -> when (input.flightController.armingState) {
                FlightControllerArmingState.DISARMED,
                FlightControllerArmingState.ARMING,
                FlightControllerArmingState.ARMED,
                -> {
                    // START authorizes arming only while every live preflight gate remains valid.
                    // A provider can disappear after PREFLIGHT emitted ARM but before the board's
                    // positive arming acknowledgement reaches the controller. Revalidate the
                    // acknowledgement-bearing input itself before allowing takeoff.
                    val blockers = preflightIssues(input, allowArmingInProgress = true)
                    if (blockers.isNotEmpty()) {
                        latchedIssues = blockers
                        transition(AutopilotPhase.FAILED, now)
                    } else if (
                        input.flightController.armingState == FlightControllerArmingState.ARMED
                    ) {
                        everArmed = true
                        transition(AutopilotPhase.TAKEOFF, now)
                    }
                }
                FlightControllerArmingState.DISARMING -> fail(
                    now,
                    issue(
                        AutopilotIssueCode.FLIGHT_CONTROLLER_NOT_READY,
                        "The flight controller began disarming while autonomous arming was pending",
                    ),
                )
                FlightControllerArmingState.FAILSAFE,
                FlightControllerArmingState.EMERGENCY_STOPPED,
                -> Unit // handled before this state dispatch
            }

            AutopilotPhase.TAKEOFF -> if (targetReachedAndSettled(input)) {
                transition(AutopilotPhase.CRUISE, now)
            }

            AutopilotPhase.CRUISE -> if (targetReachedAndSettled(input)) {
                val destination = destinationHorizontal(input.flightController) ?: run {
                    fail(
                        now,
                        issue(
                            AutopilotIssueCode.CONTROLLER_REFERENCE_UNAVAILABLE,
                            "The controller local reference disappeared before landing",
                        ),
                    )
                    return
                }
                beginLanding(
                    input = input,
                    horizontal = destination,
                )
            }

            AutopilotPhase.RETURN_CLIMB -> if (targetReachedAndSettled(input)) {
                transition(AutopilotPhase.RETURNING, now)
            }

            AutopilotPhase.RETURNING -> if (targetReachedAndSettled(input)) {
                beginLanding(input, Vector3d.ZERO)
            }

            // Touchdown is evaluated before in-flight containment and timeout handling in [step].
            AutopilotPhase.LANDING -> Unit

            AutopilotPhase.DISARMING -> if (
                input.flightController.armingState == FlightControllerArmingState.DISARMED
            ) {
                transition(
                    if (missionOutcomeAborted) AutopilotPhase.ABORTED else AutopilotPhase.COMPLETED,
                    now,
                )
            }

            AutopilotPhase.COMPLETED,
            AutopilotPhase.ABORTED,
            AutopilotPhase.FAILED,
            AutopilotPhase.EMERGENCY_STOPPED,
            -> Unit
        }
    }

    private fun output(input: AutopilotInput): AutopilotOutput {
        val now = input.timestampNanos
        val setpoint = setpoint(input)
        val dynamicIssues = when (phase) {
            AutopilotPhase.STANDBY -> missionValidationIssues
            AutopilotPhase.PREFLIGHT -> preflightIssues(input)
            AutopilotPhase.LANDING -> landingRangeIssue(input)?.let(::listOf).orEmpty()
            else -> emptyList()
        }
        val command = if (setpoint != null) newCommand(now, setpoint) else null
        val lifecycle = when (phase) {
            AutopilotPhase.STANDBY,
            AutopilotPhase.PREFLIGHT,
            -> FlightControllerLifecycleRequest.HOLD_DISARMED
            AutopilotPhase.ARMING -> FlightControllerLifecycleRequest.ARM
            AutopilotPhase.TAKEOFF,
            AutopilotPhase.CRUISE,
            AutopilotPhase.LANDING,
            AutopilotPhase.RETURN_CLIMB,
            AutopilotPhase.RETURNING,
            -> FlightControllerLifecycleRequest.RUN
            AutopilotPhase.DISARMING,
            AutopilotPhase.FAILED,
            -> FlightControllerLifecycleRequest.DISARM
            AutopilotPhase.COMPLETED,
            AutopilotPhase.ABORTED,
            -> if (input.flightController.armingState == FlightControllerArmingState.DISARMED) {
                FlightControllerLifecycleRequest.HOLD_DISARMED
            } else {
                FlightControllerLifecycleRequest.DISARM
            }
            AutopilotPhase.EMERGENCY_STOPPED -> FlightControllerLifecycleRequest.EMERGENCY_STOP
        }
        val currentSnapshot = AutopilotSnapshot(
            phase = phase,
            flightPlan = flightPlan,
            abortingToOrigin = abortingToOrigin,
            activeTargetLocalNedMeters = activeTarget,
            landingRangeAidState = groundRangeDecision.state,
            issues = (latchedIssues + dynamicIssues).distinctBy { it.code },
        )
        mutableSnapshot.value = currentSnapshot
        return AutopilotOutput(now, currentSnapshot, command, lifecycle)
    }

    private fun setpoint(input: AutopilotInput): FlightControlSetpoint? {
        val cruiseAltitude = flightPlan.targetAltitudeAboveOriginMeters
        val routeYaw = routeYawRadians(input.flightController)
        val yaw = when (phase) {
            AutopilotPhase.RETURN_CLIMB,
            AutopilotPhase.RETURNING,
            -> returnYawRadians
            else -> routeYaw
        }
        val target = when (phase) {
            AutopilotPhase.PREFLIGHT,
            AutopilotPhase.ARMING,
            -> PositionControlTarget(
                localPositionNedMeters = Vector3d.ZERO,
                yawNedRadians = routeYaw,
            )
            AutopilotPhase.TAKEOFF -> profiledPositionTarget(
                input = input,
                destination = Vector3d(0.0, 0.0, -cruiseAltitude),
                maximumSpeedMetersPerSecond = config.takeoffMaximumSpeedMetersPerSecond,
                maximumAccelerationMetersPerSecondSquared =
                    config.takeoffMaximumAccelerationMetersPerSecondSquared,
                yawNedRadians = yaw,
            )
            AutopilotPhase.CRUISE -> destinationHorizontal(input.flightController)?.copy(
                z = -cruiseAltitude,
            )?.let { destination ->
                profiledPositionTarget(
                    input = input,
                    destination = destination,
                    maximumSpeedMetersPerSecond = config.cruiseMaximumSpeedMetersPerSecond,
                    maximumAccelerationMetersPerSecondSquared =
                        config.cruiseMaximumAccelerationMetersPerSecondSquared,
                    yawNedRadians = yaw,
                )
            }
            AutopilotPhase.RETURN_CLIMB -> profiledPositionTarget(
                input = input,
                destination = returnClimbHorizontal.copy(z = -cruiseAltitude),
                maximumSpeedMetersPerSecond = config.takeoffMaximumSpeedMetersPerSecond,
                maximumAccelerationMetersPerSecondSquared =
                    config.takeoffMaximumAccelerationMetersPerSecondSquared,
                yawNedRadians = yaw,
            )
            AutopilotPhase.RETURNING -> profiledPositionTarget(
                input = input,
                destination = Vector3d(0.0, 0.0, -cruiseAltitude),
                maximumSpeedMetersPerSecond = config.cruiseMaximumSpeedMetersPerSecond,
                maximumAccelerationMetersPerSecondSquared =
                    config.cruiseMaximumAccelerationMetersPerSecondSquared,
                yawNedRadians = yaw,
            )
            AutopilotPhase.LANDING -> landingPositionTarget(input, yaw)
            AutopilotPhase.STANDBY,
            AutopilotPhase.DISARMING,
            AutopilotPhase.COMPLETED,
            AutopilotPhase.ABORTED,
            AutopilotPhase.FAILED,
            AutopilotPhase.EMERGENCY_STOPPED,
            -> null
        }
        if (target == null) {
            activeTarget = null
            lastIssuedTargetFinal = false
        } else if (phase == AutopilotPhase.PREFLIGHT || phase == AutopilotPhase.ARMING) {
            activeTarget = (target as PositionControlTarget).localPositionNedMeters
            lastIssuedTargetFinal = true
        }
        return target
    }

    /** Generates a rest-to-rest target while limiting how far it may lead actual position. */
    private fun profiledPositionTarget(
        input: AutopilotInput,
        destination: Vector3d,
        maximumSpeedMetersPerSecond: Double,
        maximumAccelerationMetersPerSecondSquared: Double,
        yawNedRadians: Double?,
    ): PositionControlTarget? {
        val actual = input.flightController.estimate.localPositionNedMeters ?: return null
        val existing = phaseMotion
        val motion = if (existing == null || existing.phase != phase || existing.destination != destination) {
            val displacement = destination - actual
            val distance = displacement.norm()
            PhaseMotion(
                phase = phase,
                origin = actual,
                destination = destination,
                direction = if (distance > MOTION_EPSILON_METERS) {
                    displacement / distance
                } else {
                    Vector3d.ZERO
                },
                profile = SymmetricMotionProfile(
                    distanceMeters = distance,
                    maximumSpeedMetersPerSecond = maximumSpeedMetersPerSecond,
                    maximumAccelerationMetersPerSecondSquared =
                        maximumAccelerationMetersPerSecondSquared,
                ),
            ).also { phaseMotion = it }
        } else {
            existing
        }
        val elapsedSeconds = elapsedNanos(
            input.timestampNanos,
            requireNotNull(phaseStartedAtNanos),
        ) / NANOS_PER_SECOND
        val scheduled = motion.profile.sample(elapsedSeconds)
        val actualProgress = (actual - motion.origin)
            .dot(motion.direction)
            .coerceIn(0.0, motion.profile.distanceMeters)
        val maximumCommandedProgress = (actualProgress + config.maximumTrajectoryLeadMeters)
            .coerceAtMost(motion.profile.distanceMeters)
        val commandedProgress = minOf(scheduled.positionMeters, maximumCommandedProgress)
        val leadLimited = commandedProgress + MOTION_EPSILON_METERS < scheduled.positionMeters
        val commandedPosition = if (
            motion.profile.distanceMeters <= MOTION_EPSILON_METERS ||
            commandedProgress >= motion.profile.distanceMeters - MOTION_EPSILON_METERS
        ) {
            motion.destination
        } else {
            motion.origin + motion.direction * commandedProgress
        }
        val feedForward = if (leadLimited || scheduled.complete) {
            Vector3d.ZERO
        } else {
            motion.direction * scheduled.velocityMetersPerSecond
        }
        activeTarget = commandedPosition
        lastIssuedTargetFinal = scheduled.complete && commandedPosition == motion.destination
        return PositionControlTarget(
            localPositionNedMeters = commandedPosition,
            localVelocityFeedForwardNedMetersPerSecond = feedForward,
            yawNedRadians = yawNedRadians,
        )
    }

    /** Descends conservatively until a valid <=2 m range hands vertical control to the sensor. */
    private fun landingPositionTarget(
        input: AutopilotInput,
        yawNedRadians: Double?,
    ): FlightControlSetpoint {
        val profile = requireNotNull(landingProfile)
        val elapsedSeconds = elapsedNanos(
            input.timestampNanos,
            requireNotNull(phaseStartedAtNanos),
        ) / NANOS_PER_SECOND
        val scheduled = profile.sample(elapsedSeconds)
        val actualAltitude = input.flightController.estimate.altitudeAboveOriginMeters
        updateGroundRangeDecision(input)
        if (groundRangeDecision.controlsGroundRelativeHeight) {
            activeTarget = null
            lastIssuedTargetFinal =
                groundRangeDecision.controlsFinalDescent &&
                groundRangeDecision.targetVerticalDistanceMeters ==
                config.touchdownGroundRangeMeters
            return GroundRelativePositionControlTarget(
                horizontalPositionNedMeters = landingHorizontal,
                heightAboveGroundMeters = requireNotNull(
                    groundRangeDecision.targetVerticalDistanceMeters,
                ),
                descentRateFeedForwardMetersPerSecond =
                    groundRangeDecision.descentFeedForwardMetersPerSecond,
                yawNedRadians = yawNedRadians,
            )
        }
        if (
            !input.groundRangeSensorOperational ||
            groundRangeDecision.state == LandingRangeAidState.HOLDING_FOR_VALID_RANGE
        ) {
            // This is a fault-containment hover, not a continuation of landing. No pressure-based
            // target is ever allowed to descend once ground proximity has been observed.
            val holdAltitude = actualAltitude ?: scheduled.altitudeAboveOriginMeters
            val target = landingHorizontal.copy(z = -holdAltitude)
            activeTarget = target
            lastIssuedTargetFinal = false
            return PositionControlTarget(
                localPositionNedMeters = target,
                localVelocityFeedForwardNedMetersPerSecond = Vector3d.ZERO,
                yawNedRadians = yawNedRadians,
            )
        }
        val minimumCommandedAltitude = actualAltitude
            ?.minus(config.maximumTrajectoryLeadMeters)
            ?: scheduled.altitudeAboveOriginMeters
        val maximumCommandedAltitude = actualAltitude
            ?.coerceAtMost(landingInitialAltitudeMeters)
            ?: landingInitialAltitudeMeters
        val commandedAltitude = max(scheduled.altitudeAboveOriginMeters, minimumCommandedAltitude)
            .coerceAtMost(maximumCommandedAltitude)
        val trajectoryLimited = abs(
            commandedAltitude - scheduled.altitudeAboveOriginMeters,
        ) > MOTION_EPSILON_METERS
        val target = landingHorizontal.copy(z = -commandedAltitude)
        activeTarget = target
        // The pressure-referenced approach is deliberately open-ended. Only the latched
        // ground-relative target can ever be final for a landing.
        lastIssuedTargetFinal = false
        return PositionControlTarget(
            localPositionNedMeters = target,
            localVelocityFeedForwardNedMetersPerSecond = Vector3d(
                0.0,
                0.0,
                if (trajectoryLimited) 0.0 else scheduled.descentRateMetersPerSecond,
            ),
            yawNedRadians = yawNedRadians,
        )
    }

    private fun updateGroundRangeDecision(input: AutopilotInput) {
        groundRangeDecision = groundRangeLandingAid.update(
            nowNanos = input.timestampNanos,
            observation = input.groundRange,
            attitudeBodyToNed = input.flightController.estimate.attitudeBodyToNed,
            maximumTrajectoryLeadMeters = config.maximumTrajectoryLeadMeters,
        )
    }

    private fun landingRangeIssue(input: AutopilotInput): AutopilotIssue? {
        if (!input.groundRangeSensorOperational) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "Landing descent is holding because the downward rangefinder is not operational",
            )
        }
        if (
            groundRangeDecision.state != LandingRangeAidState.HOLDING_FOR_VALID_RANGE
        ) return null
        val reason = groundRangeDecision.rejection?.name ?: "UNAVAILABLE"
        return issue(
            AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
            "Final descent is holding for a valid downward range observation ($reason)",
        )
    }

    private fun newCommand(now: Long, setpoint: FlightControlSetpoint): FlightControlCommand? {
        if (nextCommandSequence == Long.MAX_VALUE) {
            fail(
                now,
                issue(
                    AutopilotIssueCode.COMMAND_SEQUENCE_EXHAUSTED,
                    "The flight-controller command sequence was exhausted",
                ),
            )
            activeTarget = null
            return null
        }
        val validityNanos = millisToNanos(config.commandValidityMillis)
        if (now > Long.MAX_VALUE - validityNanos) {
            fail(
                now,
                issue(
                    AutopilotIssueCode.COMMAND_SEQUENCE_EXHAUSTED,
                    "The command validity deadline would overflow monotonic time",
                ),
            )
            activeTarget = null
            return null
        }
        val sequence = nextCommandSequence++
        lastIssuedCommandSequence = sequence
        lastIssuedCommandPhase = phase
        return FlightControlCommand.validFor(sequence, now, validityNanos, setpoint)
    }

    private fun preflightIssues(
        input: AutopilotInput,
        allowArmingInProgress: Boolean = false,
    ): List<AutopilotIssue> {
        val now = input.timestampNanos
        val issues = mutableListOf<AutopilotIssue>()
        val fix = input.navigationFix
        when {
            fix == null -> issues += issue(
                AutopilotIssueCode.NAVIGATION_FIX_MISSING,
                "A live absolute navigation fix is required",
            )
            !isFresh(
                fix.observedAtNanos,
                now,
                config.maximumNavigationAgeMillis,
                fix.timestampUncertaintyNanos,
            ) -> issues += issue(
                AutopilotIssueCode.NAVIGATION_FIX_STALE,
                "The absolute navigation fix is stale, from the future, or has excessive timing uncertainty",
            )
            fix.horizontalAccuracyMeters > config.maximumNavigationAccuracyMeters -> issues += issue(
                AutopilotIssueCode.NAVIGATION_FIX_INACCURATE,
                "Navigation accuracy is ${fix.horizontalAccuracyMeters}m",
            )
            wgs84GeodesicDistanceMeters(fix.coordinate, flightPlan.origin) +
                fix.horizontalAccuracyMeters >
                config.maximumOriginErrorMeters -> issues += issue(
                AutopilotIssueCode.AIRCRAFT_TOO_FAR_FROM_ORIGIN,
                "The aircraft is not within ${config.maximumOriginErrorMeters}m of the saved origin",
            )
        }

        val reference = input.flightController.estimate.localReference.horizontalOrigin
        when {
            reference == null -> issues += issue(
                AutopilotIssueCode.CONTROLLER_REFERENCE_UNAVAILABLE,
                "The flight controller has not captured its local position reference",
            )
            wgs84GeodesicDistanceMeters(reference.toCoordinate(), flightPlan.origin) >
                config.maximumOriginErrorMeters -> issues += issue(
                AutopilotIssueCode.CONTROLLER_REFERENCE_MISMATCH,
                "The controller local reference does not match the saved takeoff origin",
            )
        }

        val landing = input.landingObservation
        when {
            landing.state == LandedState.UNAVAILABLE -> issues += issue(
                AutopilotIssueCode.LANDING_DETECTOR_UNAVAILABLE,
                "An independent landing detector is required before autonomous arming",
            )
            !isFresh(
                requireNotNull(landing.observedAtNanos),
                now,
                config.maximumLandingObservationAgeMillis,
            ) -> issues += issue(
                AutopilotIssueCode.LANDING_OBSERVATION_STALE,
                "The landing-detector observation is stale or from the future",
            )
            landing.state != LandedState.ON_GROUND -> issues += issue(
                AutopilotIssueCode.AIRCRAFT_NOT_ON_GROUND,
                "The aircraft must be confirmed on the ground before arming",
            )
        }
        preflightGroundRangeIssue(input)?.let(issues::add)
        issues += safetyIssues(input, includeDestination = true)

        val controllerArmingStateAccepted =
            input.flightController.armingState == FlightControllerArmingState.DISARMED ||
                allowArmingInProgress &&
                (
                    input.flightController.armingState == FlightControllerArmingState.ARMING ||
                        input.flightController.armingState == FlightControllerArmingState.ARMED
                )
        if (!controllerArmingStateAccepted) {
            issues += issue(
                AutopilotIssueCode.FLIGHT_CONTROLLER_NOT_DISARMED,
                "The flight controller must be disarmed during preflight",
            )
        }
        val output = input.flightController.lastOutput
        if (
            !input.flightController.health.canArm ||
            output == null ||
            output.tracking.commandSequence != lastIssuedCommandSequence
        ) {
            val reasons = input.flightController.health.issues.joinToString { it.code }
            issues += issue(
                AutopilotIssueCode.FLIGHT_CONTROLLER_NOT_READY,
                if (reasons.isBlank()) {
                    "The flight controller has not evaluated the current autopilot target"
                } else {
                    "The flight controller is not ready: $reasons"
                },
            )
        }
        return issues.distinctBy { it.code }
    }

    /** Ensures a required landing aid is physically plausible before committing to takeoff. */
    private fun preflightGroundRangeIssue(input: AutopilotInput): AutopilotIssue? {
        if (!config.requireGroundRangeForTouchdown) return null
        if (!input.groundRangeSensorOperational) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "The board does not report the downward rangefinder operational",
            )
        }
        val observation = input.groundRange ?: return issue(
            AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
            "A live downward rangefinder sample is required before autonomous arming",
        )
        val now = input.timestampNanos
        if (!isFresh(
                observation.observedAtNanos,
                now,
                config.maximumGroundRangeAgeMillis,
                observation.timestampUncertaintyNanos,
            )
        ) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "The downward rangefinder sample is stale, from the future, or has excessive timing uncertainty",
            )
        }
        if (observation.signalQualityPercent < config.groundRangeMinimumQualityPercent) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "The downward rangefinder signal quality is below the configured minimum",
            )
        }
        val bodyDownInNed = input.flightController.estimate.attitudeBodyToNed
            .normalized()
            .rotate(Vector3d(0.0, 0.0, 1.0))
        if (bodyDownInNed.z < cos(config.groundRangeMaximumTiltRadians)) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "The aircraft attitude does not provide a trustworthy downward range",
            )
        }
        val verticalDistance = observation.distanceMeters * bodyDownInNed.z
        if (
            !verticalDistance.isFinite() || verticalDistance <= 0.0 ||
            observation.distanceMeters > config.groundRangeEngageHeightMeters
        ) {
            return issue(
                AutopilotIssueCode.GROUND_RANGE_UNUSABLE,
                "The preflight ground range is outside the configured landing-aid envelope",
            )
        }
        return null
    }

    private fun safetyIssues(
        input: AutopilotInput,
        includeDestination: Boolean,
    ): List<AutopilotIssue> {
        val safety = input.safetyStatus
        val now = input.timestampNanos
        if (!safety.isAvailable) {
            return listOf(issue(AutopilotIssueCode.SAFETY_STATUS_UNAVAILABLE, "Safety status is unavailable"))
        }
        if (!isFresh(requireNotNull(safety.observedAtNanos), now, config.maximumSafetyStatusAgeMillis)) {
            return listOf(
                issue(
                    AutopilotIssueCode.SAFETY_STATUS_STALE,
                    "Safety status is stale or from the future",
                ),
            )
        }
        return buildList {
            if (!safety.routeAndAirspaceClear) add(
                issue(
                    AutopilotIssueCode.ROUTE_OR_AIRSPACE_UNSAFE,
                    "The route and airspace have not been cleared",
                ),
            )
            if (includeDestination && !safety.destinationLandingZoneClear) add(
                issue(
                    AutopilotIssueCode.DESTINATION_LANDING_ZONE_UNSAFE,
                    "The destination landing zone has not been cleared",
                ),
            )
            if (!safety.energyReserveSufficient) add(
                issue(
                    AutopilotIssueCode.ENERGY_RESERVE_INSUFFICIENT,
                    "Energy reserve is insufficient for the mission and contingency",
                ),
            )
            if (!safety.geofenceHealthy) add(
                issue(AutopilotIssueCode.GEOFENCE_UNHEALTHY, "The geofence is unavailable or violated"),
            )
            if (!safety.windWithinLimits) add(
                issue(
                    AutopilotIssueCode.WIND_LIMIT_EXCEEDED,
                    "Measured or forecast wind exceeds the configured flight envelope",
                ),
            )
        }
    }

    private fun inFlightSafetyIssues(input: AutopilotInput): List<AutopilotIssue> =
        safetyIssues(input, includeDestination = !abortingToOrigin)

    private fun validateMission(): List<AutopilotIssue> = buildList {
        val distance = wgs84GeodesicDistanceMeters(flightPlan.origin, flightPlan.destination)
        if (distance > config.maximumMissionDistanceMeters) add(
            issue(
                AutopilotIssueCode.MISSION_DISTANCE_EXCEEDED,
                "Mission distance ${"%.1f".format(distance)}m exceeds ${config.maximumMissionDistanceMeters}m",
            ),
        )
        if (
            flightPlan.targetAltitudeAboveOriginMeters >
            config.maximumCruiseAltitudeAboveOriginMeters
        ) add(
            issue(
                AutopilotIssueCode.CRUISE_ALTITUDE_EXCEEDED,
                "Cruise altitude exceeds the configured ${config.maximumCruiseAltitudeAboveOriginMeters}m limit",
            ),
        )
        if (
            flightPlan.targetAltitudeAboveOriginMeters < config.minimumCruiseClearanceMeters
        ) add(
            issue(
                AutopilotIssueCode.INSUFFICIENT_CRUISE_CLEARANCE,
                "Cruise altitude must be at least ${config.minimumCruiseClearanceMeters}m " +
                    "above the takeoff surface; route clearance remains a safety-provider gate",
            ),
        )
    }

    private fun handleAbortRequest(input: AutopilotInput) {
        when (phase) {
            AutopilotPhase.STANDBY,
            AutopilotPhase.PREFLIGHT,
            -> {
                abortingToOrigin = true
                missionOutcomeAborted = true
                latchedIssues = emptyList()
                transition(AutopilotPhase.ABORTED, input.timestampNanos)
            }
            AutopilotPhase.ARMING -> {
                abortingToOrigin = true
                missionOutcomeAborted = true
                latchedIssues = emptyList()
                if (input.flightController.armingState == FlightControllerArmingState.ARMED) {
                    everArmed = true
                    beginReturnToOrigin(input, emptyList())
                } else {
                    transition(AutopilotPhase.DISARMING, input.timestampNanos)
                }
            }
            AutopilotPhase.TAKEOFF,
            AutopilotPhase.CRUISE,
            -> if (!abortingToOrigin) beginReturnToOrigin(input, emptyList())
            AutopilotPhase.LANDING -> if (landingCommittedToTouchdown) {
                missionOutcomeAborted = true
            } else if (!abortingToOrigin) {
                beginReturnToOrigin(input, emptyList())
            }
            AutopilotPhase.RETURN_CLIMB,
            AutopilotPhase.RETURNING,
            AutopilotPhase.DISARMING,
            AutopilotPhase.COMPLETED,
            AutopilotPhase.ABORTED,
            AutopilotPhase.FAILED,
            AutopilotPhase.EMERGENCY_STOPPED,
            -> Unit
        }
    }

    private fun beginReturnToOrigin(input: AutopilotInput, causes: List<AutopilotIssue>) {
        val position = input.flightController.estimate.localPositionNedMeters
        if (position == null) {
            missionOutcomeAborted = true
            latchIssues(
                causes + issue(
                    AutopilotIssueCode.LOCAL_POSITION_UNAVAILABLE,
                    "A controlled return cannot begin without local position",
                ),
            )
            return
        }
        abortingToOrigin = true
        missionOutcomeAborted = true
        landingCommittedToTouchdown = false
        latchIssues(causes)
        returnClimbHorizontal = Vector3d(position.x, position.y, 0.0)
        // A return bearing belongs to the leg, not each noisy coordinate near its endpoint.
        returnYawRadians = yawTowardOrigin(input.flightController)
        transition(AutopilotPhase.RETURN_CLIMB, input.timestampNanos)
    }

    private fun beginLanding(
        input: AutopilotInput,
        horizontal: Vector3d,
    ) {
        val initialAltitude = input.flightController.estimate.altitudeAboveOriginMeters
            ?: flightPlan.targetAltitudeAboveOriginMeters
        transition(AutopilotPhase.LANDING, input.timestampNanos)
        landingCommittedToTouchdown = false
        landingHorizontal = Vector3d(horizontal.x, horizontal.y, 0.0)
        landingInitialAltitudeMeters = initialAltitude
        landingProfile = LandingApproachDescentProfile(
            initialAltitudeAboveOriginMeters = initialAltitude,
            maximumDescentRateMetersPerSecond = config.landingDescentRateMetersPerSecond,
            maximumAccelerationMetersPerSecondSquared =
                config.landingMaximumAccelerationMetersPerSecondSquared,
        )
    }

    /** Commits to a controlled descent at the current horizontal position without commanding climb. */
    private fun beginLandingAtCurrentPosition(
        input: AutopilotInput,
        causes: List<AutopilotIssue>,
    ) {
        val position = input.flightController.estimate.localPositionNedMeters
        if (position == null) {
            missionOutcomeAborted = true
            landingCommittedToTouchdown = true
            latchIssues(
                causes + issue(
                    AutopilotIssueCode.LOCAL_POSITION_UNAVAILABLE,
                    "A controlled local landing cannot begin without local position",
                ),
            )
            return
        }
        missionOutcomeAborted = true
        latchIssues(causes)
        beginLanding(
            input = input,
            horizontal = position,
        )
        landingCommittedToTouchdown = true
    }

    /** Selects return or land-in-place containment without ever disarming an airborne vehicle. */
    private fun containInFlightSafetyLoss(
        input: AutopilotInput,
        problems: List<AutopilotIssue>,
    ) {
        if (problems.isEmpty() || !isAirborneMissionPhase()) return
        missionOutcomeAborted = true
        latchIssues(problems)
        val requiresLandingNow = problems.any { it.code in LAND_NOW_ISSUE_CODES }
        if (phase == AutopilotPhase.LANDING && (landingCommittedToTouchdown || requiresLandingNow)) {
            landingCommittedToTouchdown = true
            return
        }
        if (
            requiresLandingNow ||
            abortingToOrigin ||
            phase == AutopilotPhase.RETURN_CLIMB ||
            phase == AutopilotPhase.RETURNING
        ) {
            beginLandingAtCurrentPosition(input, problems)
        } else {
            beginReturnToOrigin(input, problems)
        }
    }

    private fun latchIssues(problems: List<AutopilotIssue>) {
        latchedIssues = (latchedIssues + problems).distinctBy { it.code }
    }

    private fun touchdownConfirmed(input: AutopilotInput): Boolean {
        val now = input.timestampNanos
        val landing = input.landingObservation
        val estimate = input.flightController.estimate
        // Touchdown uses only horizontal GNSS state plus range-derived vertical motion. Full local
        // NED vectors deliberately remain unused because their z components depend on pressure.
        val position = estimate.horizontalPositionNedMeters
        val velocity = estimate.horizontalVelocityNedMetersPerSecond
        val confidence = config.estimateConfidenceMultiplier
        val horizontalPositionMargin = estimate.horizontalPositionStandardDeviationMeters
            ?.times(confidence) ?: Double.POSITIVE_INFINITY
        val horizontalVelocityMargin = estimate.horizontalVelocityStandardDeviationMetersPerSecond
            ?.times(confidence) ?: Double.POSITIVE_INFINITY
        val rangeMargin = estimate.groundRangeStandardDeviationMeters
            ?.times(confidence) ?: Double.POSITIVE_INFINITY
        val rangeVelocityMargin = estimate.groundRelativeVerticalVelocityStandardDeviationMetersPerSecond
            ?.times(confidence) ?: Double.POSITIVE_INFINITY
        val groundRangeConfirmsProximity = !config.requireGroundRangeForTouchdown ||
            groundRangeDecision.state == LandingRangeAidState.ACTIVE &&
            (estimate.heightAboveGroundMeters ?: Double.POSITIVE_INFINITY) + rangeMargin <=
            config.maximumTouchdownGroundRangeMeters
        val rangeVerticalSpeedSafe = !config.requireGroundRangeForTouchdown ||
            abs(
                estimate.groundRelativeVerticalVelocityMetersPerSecond
                    ?: Double.POSITIVE_INFINITY,
            ) + rangeVelocityMargin <= config.maximumTouchdownVerticalSpeedMetersPerSecond
        val evidenceTimes = listOf(
            landing.observedAtNanos,
            estimate.horizontalPositionObservedAtNanos,
            estimate.horizontalVelocityObservedAtNanos,
        ) + if (config.requireGroundRangeForTouchdown) {
            listOf(
                estimate.groundRangeObservedAtNanos,
                estimate.groundRelativeVerticalVelocityObservedAtNanos,
            )
        } else {
            emptyList()
        }
        val horizontalFresh = listOf(
            estimate.horizontalPositionObservedAtNanos,
            estimate.horizontalVelocityObservedAtNanos,
        ).all { it != null && isFresh(it, now, config.maximumNavigationAgeMillis) }
        val rangeFresh = !config.requireGroundRangeForTouchdown || listOf(
            estimate.groundRangeObservedAtNanos,
            estimate.groundRelativeVerticalVelocityObservedAtNanos,
        ).all { it != null && isFresh(it, now, config.maximumGroundRangeAgeMillis) }
        val valid = airborneObserved &&
            landing.state == LandedState.ON_GROUND &&
            isFresh(
                requireNotNull(landing.observedAtNanos),
                now,
                config.maximumLandingObservationAgeMillis,
            ) &&
            groundRangeConfirmsProximity &&
            horizontalFresh && rangeFresh &&
            position != null &&
            velocity != null &&
            hypot(position.x - landingHorizontal.x, position.y - landingHorizontal.y) +
            horizontalPositionMargin <=
            config.touchdownHorizontalToleranceMeters &&
            hypot(velocity.x, velocity.y) + horizontalVelocityMargin <=
            config.maximumTouchdownHorizontalSpeedMetersPerSecond &&
            rangeVerticalSpeedSafe
        return touchdownDwell.update(
            nowNanos = now,
            evidenceAtNanos = if (evidenceTimes.all { it != null }) {
                evidenceTimes.filterNotNull().minOrNull()
            } else {
                null
            },
            eligible = valid,
            durationNanos = millisToNanos(config.touchdownConfirmationMillis),
            maximumEvidenceGapNanos = millisToNanos(config.maximumNavigationAgeMillis),
            maximumEvaluationGapNanos = millisToNanos(config.commandValidityMillis),
        )
    }

    private fun targetReachedAndSettled(input: AutopilotInput): Boolean {
        val tracking = input.flightController.lastOutput?.tracking
        val reached = lastIssuedCommandPhase == phase &&
            lastIssuedTargetFinal &&
            tracking?.commandSequence == lastIssuedCommandSequence &&
            tracking?.targetStatus == ControlTargetStatus.REACHED
        val estimate = input.flightController.estimate
        val horizontalTimes = listOf(
            estimate.horizontalPositionObservedAtNanos,
            estimate.horizontalVelocityObservedAtNanos,
        )
        val verticalTimes = listOf(
            estimate.altitudeObservedAtNanos,
            estimate.verticalVelocityObservedAtNanos,
        )
        val fresh = horizontalTimes.all {
            it != null && isFresh(it, input.timestampNanos, config.maximumNavigationAgeMillis)
        } && verticalTimes.all {
            it != null && isFresh(it, input.timestampNanos, config.maximumAltitudeEstimateAgeMillis)
        }
        return targetDwell.update(
            nowNanos = input.timestampNanos,
            evidenceAtNanos = if (fresh) (horizontalTimes + verticalTimes).filterNotNull().minOrNull() else null,
            eligible = reached && fresh,
            durationNanos = millisToNanos(config.targetSettleMillis),
            maximumEvidenceGapNanos = millisToNanos(config.maximumNavigationAgeMillis),
            maximumEvaluationGapNanos = millisToNanos(config.commandValidityMillis),
        )
    }

    private fun observeLandingDetector(input: AutopilotInput) {
        val observation = input.landingObservation
        if (
            (everArmed || input.flightController.armingState == FlightControllerArmingState.ARMED) &&
            observation.state == LandedState.AIRBORNE &&
            isFresh(
                requireNotNull(observation.observedAtNanos),
                input.timestampNanos,
                config.maximumLandingObservationAgeMillis,
            )
        ) {
            airborneObserved = true
        }
    }

    private fun handleControllerTerminalState(input: AutopilotInput): Boolean {
        val controllerState = input.flightController.armingState
        if (controllerState == FlightControllerArmingState.EMERGENCY_STOPPED) {
            emergencyStop(input.timestampNanos)
            return true
        }
        if (controllerState == FlightControllerArmingState.FAILSAFE) {
            fail(
                input.timestampNanos,
                issue(
                    AutopilotIssueCode.FLIGHT_CONTROLLER_FAILSAFE,
                    "The flight controller entered its latched failsafe",
                ),
            )
            return true
        }
        if (
            everArmed &&
            controllerState == FlightControllerArmingState.DISARMED &&
            isAirborneMissionPhase()
        ) {
            fail(
                input.timestampNanos,
                issue(
                    AutopilotIssueCode.FLIGHT_CONTROLLER_DISARMED_IN_FLIGHT,
                    "The flight controller became disarmed during an active mission",
                ),
            )
            return true
        }
        return false
    }

    private fun enforceTimeouts(input: AutopilotInput) {
        if (phase in TERMINAL_PHASES || phase == AutopilotPhase.STANDBY) return
        val now = input.timestampNanos
        val missionStart = missionStartedAtNanos
        if (
            !missionTimeoutHandled &&
            missionStart != null &&
            elapsedNanos(now, missionStart) > millisToNanos(config.maximumMissionDurationMillis)
        ) {
            missionTimeoutHandled = true
            val timeout = issue(AutopilotIssueCode.MISSION_TIMEOUT, "Maximum mission duration elapsed")
            when {
                isAirborneMissionPhase() -> containTimeout(input, timeout)
                phase == AutopilotPhase.DISARMING -> {
                    missionOutcomeAborted = true
                    latchIssues(listOf(timeout))
                }
                else -> fail(now, timeout)
            }
            return
        }
        val allowedMillis = when (phase) {
            AutopilotPhase.PREFLIGHT -> config.preflightTimeoutMillis
            AutopilotPhase.ARMING -> config.armingTimeoutMillis
            AutopilotPhase.TAKEOFF -> config.takeoffTimeoutMillis
            AutopilotPhase.CRUISE -> config.cruiseTimeoutMillis
            AutopilotPhase.LANDING -> config.landingTimeoutMillis
            AutopilotPhase.RETURN_CLIMB,
            AutopilotPhase.RETURNING,
            -> config.returnTimeoutMillis
            else -> return
        }
        if (elapsedNanos(now, requireNotNull(phaseStartedAtNanos)) <= millisToNanos(allowedMillis)) return
        if (phaseTimeoutHandledForStartNanos == phaseStartedAtNanos) return
        phaseTimeoutHandledForStartNanos = phaseStartedAtNanos
        val timeout = issue(AutopilotIssueCode.PHASE_TIMEOUT, "$phase exceeded its timeout")
        if (isAirborneMissionPhase()) {
            containTimeout(input, timeout)
        } else {
            fail(now, timeout)
        }
    }

    /** One-shot timeout containment; no airborne timeout is allowed to request DISARM. */
    private fun containTimeout(input: AutopilotInput, timeout: AutopilotIssue) {
        missionOutcomeAborted = true
        latchIssues(listOf(timeout))
        when (phase) {
            AutopilotPhase.TAKEOFF,
            AutopilotPhase.CRUISE,
            -> beginReturnToOrigin(input, listOf(timeout))
            AutopilotPhase.RETURN_CLIMB,
            AutopilotPhase.RETURNING,
            -> beginLandingAtCurrentPosition(input, listOf(timeout))
            AutopilotPhase.LANDING -> landingCommittedToTouchdown = true
            else -> Unit
        }
    }

    private fun routeCorridorIssue(input: AutopilotInput): AutopilotIssue? {
        val controller = input.flightController
        val estimate = controller.estimate
        val current = estimate.horizontalPositionNedMeters
        val deviation = estimate.horizontalPositionStandardDeviationMeters
        val observedAt = estimate.horizontalPositionObservedAtNanos
        if (
            current == null || deviation == null || observedAt == null ||
            !isFresh(observedAt, input.timestampNanos, config.maximumNavigationAgeMillis)
        ) return issue(
            AutopilotIssueCode.STATE_ESTIMATE_UNRELIABLE,
            "The route corridor cannot be verified without fresh position and known uncertainty",
        )
        val destination = destinationHorizontal(controller) ?: return null
        val distance = distanceToSegmentMeters(current, Vector3d.ZERO, destination)
        val boundedDistance = distance + config.estimateConfidenceMultiplier * deviation
        return if (boundedDistance > config.routeCorridorRadiusMeters) {
            issue(
                AutopilotIssueCode.ROUTE_CORRIDOR_EXCEEDED,
                "Position confidence envelope extends ${"%.1f".format(boundedDistance)}m " +
                    "from the direct route and exceeds the configured corridor",
            )
        } else {
            null
        }
    }

    private fun destinationHorizontal(controller: FlightControllerSnapshot): Vector3d? =
        controller.estimate.localReference.horizontalOrigin?.let { origin ->
            localHorizontalNedMeters(origin, flightPlan.destination)
        }

    private fun routeYawRadians(controller: FlightControllerSnapshot): Double? =
        destinationHorizontal(controller)?.let { target ->
            if (hypot(target.x, target.y) < 1e-6) null else atan2(target.y, target.x)
        }

    private fun yawTowardOrigin(controller: FlightControllerSnapshot): Double? {
        val current = controller.estimate.localPositionNedMeters ?: return null
        return if (hypot(current.x, current.y) < 1e-6) null else atan2(-current.y, -current.x)
    }

    private fun isAirborneMissionPhase(): Boolean = when (phase) {
        AutopilotPhase.TAKEOFF, AutopilotPhase.CRUISE, AutopilotPhase.LANDING,
        AutopilotPhase.RETURN_CLIMB, AutopilotPhase.RETURNING -> true
        else -> false
    }

    private fun fail(now: Long, problem: AutopilotIssue) {
        if (phase == AutopilotPhase.EMERGENCY_STOPPED) return
        latchedIssues = (latchedIssues + problem).distinctBy { it.code }
        transition(AutopilotPhase.FAILED, now)
    }

    private fun emergencyStop(now: Long) {
        latchedIssues = emptyList()
        transition(AutopilotPhase.EMERGENCY_STOPPED, now)
    }

    private fun transition(next: AutopilotPhase, now: Long) {
        phase = next
        phaseStartedAtNanos = now
        targetDwell.reset()
        touchdownDwell.reset()
        activeTarget = null
        phaseMotion = null
        landingProfile = null
        groundRangeLandingAid.reset()
        groundRangeDecision = GroundRangeLandingDecision(LandingRangeAidState.INACTIVE)
        lastIssuedTargetFinal = false
        phaseTimeoutHandledForStartNanos = null
    }

    companion object {
        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private const val MOTION_EPSILON_METERS = 1e-6
        private val TERMINAL_PHASES = setOf(
            AutopilotPhase.COMPLETED,
            AutopilotPhase.ABORTED,
            AutopilotPhase.FAILED,
            AutopilotPhase.EMERGENCY_STOPPED,
        )
        private val LAND_NOW_ISSUE_CODES = setOf(
            AutopilotIssueCode.ENERGY_RESERVE_INSUFFICIENT,
            AutopilotIssueCode.WIND_LIMIT_EXCEEDED,
            AutopilotIssueCode.SAFETY_STATUS_UNAVAILABLE,
            AutopilotIssueCode.SAFETY_STATUS_STALE,
        )
    }
}

/** Motion state retained for one mission phase so every loop samples the same trajectory. */
private data class PhaseMotion(
    val phase: AutopilotPhase,
    val origin: Vector3d,
    val destination: Vector3d,
    val direction: Vector3d,
    val profile: SymmetricMotionProfile,
)

/** Converts a geographic point into the controller's short-distance local NED horizontal frame. */
internal fun localHorizontalNedMeters(origin: GeoPoint, target: GeoCoordinate): Vector3d {
    val earthRadiusMeters = 6_378_137.0
    val latitudeDelta = (target.latitude - origin.latitudeDegrees) * PI / 180.0
    val longitudeDeltaDegrees = normalizeLongitudeDeltaDegrees(target.longitude - origin.longitudeDegrees)
    val longitudeDelta = longitudeDeltaDegrees * PI / 180.0
    val meanLatitude = (target.latitude + origin.latitudeDegrees) * 0.5 * PI / 180.0
    return Vector3d(
        x = latitudeDelta * earthRadiusMeters,
        y = longitudeDelta * earthRadiusMeters * cos(meanLatitude),
        z = 0.0,
    )
}

/** Horizontal distance from [point] to the finite segment [start]..[end]. */
internal fun distanceToSegmentMeters(point: Vector3d, start: Vector3d, end: Vector3d): Double {
    val segmentX = end.x - start.x
    val segmentY = end.y - start.y
    val lengthSquared = segmentX * segmentX + segmentY * segmentY
    if (lengthSquared <= 1e-12) return hypot(point.x - start.x, point.y - start.y)
    val projection = (
        (point.x - start.x) * segmentX + (point.y - start.y) * segmentY
        ) / lengthSquared
    val bounded = projection.coerceIn(0.0, 1.0)
    return hypot(
        point.x - (start.x + bounded * segmentX),
        point.y - (start.y + bounded * segmentY),
    )
}

private fun GeoPoint.toCoordinate(): GeoCoordinate = GeoCoordinate(latitudeDegrees, longitudeDegrees)

private fun normalizeLongitudeDeltaDegrees(deltaDegrees: Double): Double =
    ((deltaDegrees + 180.0) % 360.0 + 360.0) % 360.0 - 180.0

private fun issue(code: AutopilotIssueCode, message: String) = AutopilotIssue(code, message)

private fun isFresh(
    observedAtNanos: Long,
    nowNanos: Long,
    maximumAgeMillis: Long,
    timestampUncertaintyNanos: Long = 0L,
): Boolean {
    if (nowNanos < observedAtNanos) return false
    val age = nowNanos - observedAtNanos
    val maximumAge = millisToNanos(maximumAgeMillis)
    return age <= maximumAge && timestampUncertaintyNanos <= maximumAge - age
}

private fun elapsedNanos(now: Long, earlier: Long): Long = if (now >= earlier) now - earlier else Long.MAX_VALUE

private fun millisToNanos(milliseconds: Long): Long =
    if (milliseconds > Long.MAX_VALUE / 1_000_000L) Long.MAX_VALUE else milliseconds * 1_000_000L

package ir.hrka.shahbaz.flightcontroller

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Documents the FlightControllerTest type and the role it plays in this module.
 */
class FlightControllerTest {
    /**
     * Runs the disarmedControllerProducesOnlyDiagnosticStoppedValues operation.
     */
    @Test
    fun disarmedControllerProducesOnlyDiagnosticStoppedValues() {
        val now = 1_000_000_000L
        val output = FlightController.create().step(
            input = healthyInput(now),
            command = command(1, now, levelAttitudeTarget()),
            lifecycleRequest = FlightControllerLifecycleRequest.HOLD_DISARMED,
        )

        assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
        assertTrue(output.actuatorActions.isEmpty())
        assertEquals(listOf(1_000, 1_000, 1_000, 1_000), output.motors.map { it.pulseMicros })
        assertEquals(ControlTargetStatus.INACTIVE, output.tracking.targetStatus)
    }

    /**
     * Runs the runNeverArmsWithoutExplicitArmRequest operation.
     */
    @Test
    fun runNeverArmsWithoutExplicitArmRequest() {
        val now = 1_000_000_000L
        val output = FlightController.create().step(
            input = healthyInput(now),
            command = command(1, now, levelAttitudeTarget()),
            lifecycleRequest = FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
        assertTrue(output.actuatorActions.isEmpty())
    }

    /**
     * Runs the armWaitsForFreshBoardConfirmationBeforeMotorOutput operation.
     */
    @Test
    fun armWaitsForFreshBoardConfirmationBeforeMotorOutput() {
        val controller = FlightController.create()
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())

        val request = controller.step(
            input = healthyInput(now, boardArmed = false),
            command = command,
            lifecycleRequest = FlightControllerLifecycleRequest.ARM,
        )
        assertEquals(FlightControllerArmingState.ARMING, request.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Arm), request.actuatorActions)
        assertFalse(request.actuatorActions.any { it is FlightControllerActuatorAction.ApplyMotorPwm })

        val confirmed = controller.step(
            input = healthyInput(now + 10.ms, boardArmed = true),
            command = command,
            lifecycleRequest = FlightControllerLifecycleRequest.RUN,
        )
        assertEquals(FlightControllerArmingState.ARMED, confirmed.armingState)
        assertTrue(confirmed.actuatorActions.single() is FlightControllerActuatorAction.ApplyMotorPwm)
        assertEquals(listOf(1_500, 1_500, 1_500, 1_500), confirmed.motors.map { it.pulseMicros })
    }

    /**
     * Runs the unsafeArmIsRejectedWithStructuredIssue operation.
     */
    @Test
    fun unsafeArmIsRejectedWithStructuredIssue() {
        val now = 1_000_000_000L
        val output = FlightController.create().step(
            input = healthyInput(now).copy(
                board = FlightControllerBoardState(
                    ready = true,
                    actuatorAvailable = false,
                    activeMotorChannels = 4,
                    observedAtNanos = now,
                    actuatorStateObservedAtNanos = now,
                ),
            ),
            command = command(1, now, levelAttitudeTarget()),
            lifecycleRequest = FlightControllerLifecycleRequest.ARM,
        )

        assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.ACTUATOR_UNAVAILABLE))
    }

    /**
     * Runs the unexpectedActuatorCountRejectsArming operation.
     */
    @Test
    fun unexpectedActuatorCountRejectsArming() {
        listOf(3, 5).forEachIndexed { index, channelCount ->
            val now = 1_000_000_000L + index * 10.ms
            val input = healthyInput(now).copy(
                board = healthyInput(now).board.copy(activeMotorChannels = channelCount),
            )

            val output = FlightController.create().step(
                input = input,
                command = command(1, now, levelAttitudeTarget()),
                lifecycleRequest = FlightControllerLifecycleRequest.ARM,
            )

            assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
            assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
            assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.MOTOR_CHANNELS_UNAVAILABLE))
        }
    }

    /**
     * Runs the armingConfirmationTimeoutFailsClosed operation.
     */
    @Test
    fun armingConfirmationTimeoutFailsClosed() {
        val controller = FlightController.create(
            FlightControllerConfig(armingConfirmationTimeoutMillis = 20),
        )
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        controller.step(healthyInput(now), command, FlightControllerLifecycleRequest.ARM)

        val output = controller.step(
            healthyInput(now + 30.ms, boardArmed = false),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.ARMING_CONFIRMATION_TIMEOUT))
    }

    /**
     * Runs the unexpectedBoardDisarmForcesFailsafe operation.
     */
    @Test
    fun unexpectedBoardDisarmForcesFailsafe() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = false),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.ACTUATOR_DISARMED_UNEXPECTEDLY))
    }

    @Test
    fun boardLinkFailureWhileArmedForcesImmediateFailsafeDisarm() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)
        val failedBoardInput = healthyInput(now + 20.ms, boardArmed = true).let { healthy ->
            healthy.copy(board = healthy.board.copy(ready = false))
        }

        val output = controller.step(
            failedBoardInput,
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.BOARD_NOT_READY))
        assertFalse(output.actuatorActions.any { it is FlightControllerActuatorAction.ApplyMotorPwm })
    }

    /** Disarm suppresses PWM immediately but remains pending until newer board telemetry agrees. */
    @Test
    fun disarmRetriesWithoutPwmUntilNewBoardConfirmation() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)

        val requested = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.DISARM,
        )
        assertEquals(FlightControllerArmingState.DISARMING, requested.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), requested.actuatorActions)
        assertEquals(listOf(1_000, 1_000, 1_000, 1_000), requested.motors.map { it.pulseMicros })

        val unchangedObservation = controller.step(
            healthyInput(now + 30.ms, boardArmed = false).copy(
                board = healthyInput(now + 30.ms, boardArmed = false).board.copy(
                    actuatorStateObservedAtNanos = now + 20.ms,
                ),
            ),
            command,
            FlightControllerLifecycleRequest.RUN,
        )
        assertEquals(FlightControllerArmingState.DISARMING, unchangedObservation.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), unchangedObservation.actuatorActions)

        val confirmed = controller.step(
            healthyInput(now + 40.ms, boardArmed = false),
            command,
            FlightControllerLifecycleRequest.RUN,
        )
        assertEquals(FlightControllerArmingState.DISARMED, confirmed.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), confirmed.actuatorActions)
    }

    /** A board that stays armed beyond the confirmation deadline receives emergency stop. */
    @Test
    fun disarmingConfirmationTimeoutEscalatesToEmergencyStop() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(
            now = now,
            command = command,
            config = FlightControllerConfig(disarmingConfirmationTimeoutMillis = 20),
        )
        controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.DISARM,
        )

        val output = controller.step(
            healthyInput(now + 50.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.EMERGENCY_STOPPED, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.EmergencyStop), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.DISARMING_CONFIRMATION_TIMEOUT))
        assertEquals(listOf(1_000, 1_000, 1_000, 1_000), output.motors.map { it.pulseMicros })
    }

    /** Confirmation cannot remain pending when the monotonic time basis becomes invalid. */
    @Test
    fun nonMonotonicInputWhileDisarmingEscalatesToEmergencyStop() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)
        controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.DISARM,
        )

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = false),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.EMERGENCY_STOPPED, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.EmergencyStop), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.INPUT_TIMESTAMP_NOT_MONOTONIC))
    }

    /**
     * Runs the positiveRollAttitudeErrorUsesConfiguredQuadXSigns operation.
     */
    @Test
    fun positiveRollAttitudeErrorUsesConfiguredQuadXSigns() {
        val now = 1_000_000_000L
        val initial = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, initial)
        val target = AttitudeControlTarget.fromEuler(
            rollRadians = 0.10,
            pitchRadians = 0.0,
            yawRadians = 0.0,
            thrust = CollectiveThrust(0.5),
        )

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            command(2, now + 20.ms, target),
            FlightControllerLifecycleRequest.RUN,
        )

        val pulse = output.motors.associate { it.channel to it.pulseMicros }
        assertTrue(output.controllerSetpoints.torqueNormalized.x > 0.0)
        assertTrue(requireNotNull(pulse[1]) > requireNotNull(pulse[0]))
        assertTrue(requireNotNull(pulse[2]) > requireNotNull(pulse[3]))
    }

    /**
     * Runs the measuredPositiveRollRateProducesOpposingTorque operation.
     */
    @Test
    fun measuredPositiveRollRateProducesOpposingTorque() {
        val now = 1_000_000_000L
        val target = RateControlTarget(Vector3d.ZERO, CollectiveThrust(0.5))
        val initial = command(1, now, target)
        val controller = armedController(now, initial)

        val output = controller.step(
            healthyInput(
                now + 20.ms,
                boardArmed = true,
                angularVelocity = Vector3d(0.5, 0.0, 0.0),
            ),
            command(2, now + 20.ms, target),
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(output.controllerSetpoints.torqueNormalized.x < 0.0)
        assertTrue(output.tracking.rateErrorRadPerSecond.x < 0.0)
    }

    /**
     * Runs the altitudeAboveCurrentCommandsMoreThanHoverThrottle operation.
     */
    @Test
    fun altitudeAboveCurrentCommandsMoreThanHoverThrottle() {
        val now = 1_000_000_000L
        val initial = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, initial)
        val climb = command(
            2,
            now + 20.ms,
            AltitudeControlTarget(altitudeAboveOriginMeters = 1.0),
        )

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = true, altitudeMslMeters = 100.0),
            climb,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.ARMED, output.armingState)
        assertTrue(output.controllerSetpoints.throttle > 0.5)
        assertTrue(requireNotNull(output.tracking.altitudeErrorMeters) > 0.0)
    }

    /**
     * Runs the altitudeErrorShrinksAsMeasurementApproachesTarget operation.
     */
    @Test
    fun altitudeErrorShrinksAsMeasurementApproachesTarget() {
        val now = 1_000_000_000L
        val initial = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, initial)
        val climb = command(
            2,
            now + 20.ms,
            AltitudeControlTarget(altitudeAboveOriginMeters = 1.0),
            validForMillis = 500,
        )
        val first = controller.step(
            healthyInput(now + 20.ms, boardArmed = true, altitudeMslMeters = 100.0),
            climb,
            FlightControllerLifecycleRequest.RUN,
        )
        val second = controller.step(
            healthyInput(now + 120.ms, boardArmed = true, altitudeMslMeters = 100.07),
            climb,
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(abs(requireNotNull(second.tracking.altitudeErrorMeters)) < abs(requireNotNull(first.tracking.altitudeErrorMeters)))
    }

    /** Terminal landing can become fully operational without any usable pressure altitude. */
    @Test
    fun groundRelativeTargetArmsAndRunsWithFirstFreshRangeAndStalePressure() {
        val config = FlightControllerConfig(groundRangeSensorMaxAgeMillis = 50)
        val controller = FlightController.create(config)
        val now = 1_000_000_000L
        val origin = GeoPoint(35.0, 51.0)
        val warmup = command(1, now, levelAttitudeTarget(), validForMillis = 500)
        val stalePressure = TimedSensorValue(80_000, 0L)

        controller.step(
            input = healthyInput(
                timestampNanos = now,
                altitudeMslMeters = null,
                pressurePascal = null,
                location = origin,
            ).let { input ->
                input.copy(external = input.external.copy(pressurePascal = stalePressure))
            },
            command = warmup,
            lifecycleRequest = FlightControllerLifecycleRequest.HOLD_DISARMED,
        )

        val target = GroundRelativePositionControlTarget(
            horizontalPositionNedMeters = Vector3d.ZERO,
            heightAboveGroundMeters = 1.0,
        )
        val landingCommand = command(2, now + 20.ms, target, validForMillis = 500)
        val armRequested = controller.step(
            input = healthyInput(
                timestampNanos = now + 20.ms,
                altitudeMslMeters = null,
                pressurePascal = null,
                downwardRangeMeters = 1.0,
                location = origin,
            ).let { input ->
                input.copy(external = input.external.copy(pressurePascal = stalePressure))
            },
            command = landingCommand,
            lifecycleRequest = FlightControllerLifecycleRequest.ARM,
        )

        assertEquals(FlightControllerArmingState.ARMING, armRequested.armingState)
        assertTrue(armRequested.health.canArm)
        assertFalse(armRequested.health.hasIssue(FlightControllerHealthIssueCode.ALTITUDE_UNAVAILABLE))
        assertFalse(
            armRequested.health.hasIssue(
                FlightControllerHealthIssueCode.VERTICAL_VELOCITY_UNAVAILABLE,
            ),
        )
        assertFalse(
            armRequested.health.hasIssue(FlightControllerHealthIssueCode.GROUND_RANGE_UNAVAILABLE),
        )
        assertEquals(null, armRequested.estimate.altitudeAboveOriginMeters)
        assertEquals(1.0, armRequested.estimate.heightAboveGroundMeters!!, 0.0)
        assertEquals(null, armRequested.estimate.groundRelativeVerticalVelocityMetersPerSecond)

        val running = controller.step(
            input = healthyInput(
                timestampNanos = now + 30.ms,
                altitudeMslMeters = null,
                pressurePascal = null,
                downwardRangeMeters = 1.0,
                location = origin,
                boardArmed = true,
            ).let { input ->
                input.copy(external = input.external.copy(pressurePascal = stalePressure))
            },
            command = landingCommand,
            lifecycleRequest = FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.ARMED, running.armingState)
        // Two observations enable control, but cannot yet prove settled arrival.
        assertEquals(ControlTargetStatus.TRACKING, running.tracking.targetStatus)
        assertVectorEquals(Vector3d.ZERO, requireNotNull(running.tracking.positionErrorNedMeters))
        assertVectorEquals(
            Vector3d.ZERO,
            requireNotNull(running.tracking.velocityErrorNedMetersPerSecond),
        )
        assertEquals(0.0, running.tracking.altitudeErrorMeters!!, 0.0)
        assertTrue(running.actuatorActions.single() is FlightControllerActuatorAction.ApplyMotorPwm)
    }

    /** A stale range cannot arm terminal landing even when all unrelated inputs remain healthy. */
    @Test
    fun staleDownwardRangeProducesSpecificUnavailableHealthAndNoMotorMotion() {
        val config = FlightControllerConfig(groundRangeSensorMaxAgeMillis = 50)
        val controller = FlightController.create(config)
        val now = 1_000_000_000L
        val origin = GeoPoint(35.0, 51.0)
        controller.step(
            healthyInput(now, location = origin),
            command(1, now, levelAttitudeTarget(), validForMillis = 500),
            FlightControllerLifecycleRequest.HOLD_DISARMED,
        )
        val stepTime = now + 100.ms
        val target = GroundRelativePositionControlTarget(Vector3d.ZERO, 1.0)

        val output = controller.step(
            input = healthyInput(
                timestampNanos = stepTime,
                downwardRangeMeters = 1.0,
                downwardRangeTimestampNanos = stepTime - 50.ms - 1L,
                location = origin,
            ),
            command = command(2, stepTime, target),
            lifecycleRequest = FlightControllerLifecycleRequest.ARM,
        )

        assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
        assertEquals(ControlTargetStatus.UNAVAILABLE, output.tracking.targetStatus)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.GROUND_RANGE_UNAVAILABLE))
        assertFalse(output.health.hasIssue(FlightControllerHealthIssueCode.ALTITUDE_UNAVAILABLE))
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertEquals(listOf(1_000, 1_000, 1_000, 1_000), output.motors.map { it.pulseMicros })
    }

    /** Range freshness is inclusive at the configured limit and rejects older/future samples. */
    @Test
    fun estimatorAppliesExactDownwardRangeFreshnessBoundaries() {
        val config = FlightControllerConfig(groundRangeSensorMaxAgeMillis = 50)
        val now = 1_000_000_000L

        val boundary = StateEstimator(config).update(
            healthyInput(
                timestampNanos = now,
                downwardRangeMeters = 2.0,
                downwardRangeTimestampNanos = now - 50.ms,
            ),
        )
        val tooOld = StateEstimator(config).update(
            healthyInput(
                timestampNanos = now,
                downwardRangeMeters = 2.0,
                downwardRangeTimestampNanos = now - 50.ms - 1L,
            ),
        )
        val future = StateEstimator(config).update(
            healthyInput(
                timestampNanos = now,
                downwardRangeMeters = 2.0,
                downwardRangeTimestampNanos = now + 1L,
            ),
        )

        assertEquals(2.0, boundary.heightAboveGroundMeters!!, 0.0)
        assertEquals(now - 50.ms, boundary.groundRangeObservedAtNanos)
        assertEquals(null, tooOld.heightAboveGroundMeters)
        assertEquals(null, future.heightAboveGroundMeters)
    }

    /** Only distinct, contiguous range acquisitions determine terminal vertical velocity. */
    @Test
    fun estimatorDerivesGroundVelocityFromRangeTimestampsAndResetsAfterGap() {
        val config = FlightControllerConfig(groundRangeSensorMaxAgeMillis = 250)
        val estimator = StateEstimator(config)
        val now = 1_000_000_000L
        estimator.update(
            healthyInput(
                timestampNanos = now,
                altitudeMslMeters = 100.0,
                downwardRangeMeters = 2.0,
            ),
        )
        val descending = estimator.update(
            healthyInput(
                timestampNanos = now + 100.ms,
                altitudeMslMeters = 500.0,
                downwardRangeMeters = 1.9,
            ),
        )

        assertEquals(null, descending.verticalVelocityMetersPerSecond)
        assertEquals(now, descending.altitudeObservedAtNanos)
        assertEquals(-1.0, descending.groundRelativeVerticalVelocityMetersPerSecond!!, 0.02)
        assertEquals(now + 100.ms, descending.groundRelativeVerticalVelocityObservedAtNanos)

        val duplicate = estimator.update(
            healthyInput(
                timestampNanos = now + 110.ms,
                altitudeMslMeters = 500.0,
                downwardRangeMeters = 0.5,
                downwardRangeTimestampNanos = now + 100.ms,
            ),
        )
        assertEquals(descending.heightAboveGroundMeters!! +
            descending.groundRelativeVerticalVelocityMetersPerSecond!! * 0.01,
            duplicate.heightAboveGroundMeters!!, 1e-9)
        assertEquals(descending.groundRangeObservedAtNanos, duplicate.groundRangeObservedAtNanos)
        assertEquals(descending.groundRelativeVerticalVelocityMetersPerSecond!!,
            duplicate.groundRelativeVerticalVelocityMetersPerSecond!!, 1e-9)

        // Phone attitude continues arriving while the independent range sensor misses samples.
        estimator.update(healthyInput(now + 200.ms))
        estimator.update(healthyInput(now + 300.ms))
        val afterGap = estimator.update(
            healthyInput(
                timestampNanos = now + 400.ms,
                altitudeMslMeters = 100.0,
                downwardRangeMeters = 1.8,
            ),
        )
        assertEquals(1.8, afterGap.heightAboveGroundMeters!!, 0.02)
        assertEquals(null, afterGap.groundRelativeVerticalVelocityMetersPerSecond)
        assertEquals(null, afterGap.groundRelativeVerticalVelocityObservedAtNanos)
    }

    /** Slant range is projected vertically and rejected when attitude exceeds the safe cone. */
    @Test
    fun estimatorTiltCorrectsDownwardRangeAndRejectsExcessiveTilt() {
        val config = FlightControllerConfig(groundRangeMaximumTiltRadians = 30.0 * PI / 180.0)
        val now = 1_000_000_000L
        val acceptedTilt = 20.0 * PI / 180.0
        val accepted = StateEstimator(config).update(
            healthyInput(
                timestampNanos = now,
                attitude = Quaterniond.fromEuler(acceptedTilt, 0.0, 0.0),
                downwardRangeMeters = 2.0,
            ),
        )
        val rejected = StateEstimator(config).update(
            healthyInput(
                timestampNanos = now,
                attitude = Quaterniond.fromEuler(31.0 * PI / 180.0, 0.0, 0.0),
                downwardRangeMeters = 2.0,
            ),
        )

        assertEquals(2.0 * cos(acceptedTilt), accepted.heightAboveGroundMeters!!, 1e-9)
        assertEquals(null, rejected.heightAboveGroundMeters)
        assertEquals(null, rejected.groundRangeObservedAtNanos)
    }

    /** Changing or removing pressure-state fields cannot alter range-relative control output. */
    @Test
    fun groundRelativeControllerIsIndependentFromPressureAltitudeAndClimbRate() {
        val config = FlightControllerConfig()
        val target = GroundRelativePositionControlTarget(
            horizontalPositionNedMeters = Vector3d(3.0, -2.0, 0.0),
            heightAboveGroundMeters = 0.4,
            descentRateFeedForwardMetersPerSecond = 0.2,
            yawNedRadians = 0.3,
        )
        val rangeState = VehicleStateEstimate(
            attitudeBodyToNed = Quaterniond.IDENTITY,
            horizontalPositionNedMeters = Vector3d(2.0, -1.0, 0.0),
            horizontalVelocityNedMetersPerSecond = Vector3d(0.1, -0.2, 0.0),
            heightAboveGroundMeters = 1.0,
            groundRelativeVerticalVelocityMetersPerSecond = -0.25,
        )
        val highPressureAltitudeState = rangeState.copy(
            localPositionNedMeters = Vector3d(2.0, -1.0, -500.0),
            localVelocityNedMetersPerSecond = Vector3d(0.1, -0.2, -80.0),
            altitudeAboveOriginMeters = 500.0,
            verticalVelocityMetersPerSecond = 80.0,
        )
        val lowPressureAltitudeState = rangeState.copy(
            localPositionNedMeters = Vector3d(2.0, -1.0, 200.0),
            localVelocityNedMetersPerSecond = Vector3d(0.1, -0.2, 60.0),
            altitudeAboveOriginMeters = -200.0,
            verticalVelocityMetersPerSecond = -60.0,
        )

        val highResult = PositionController(config).updateGroundRelative(
            target,
            highPressureAltitudeState,
            dtSeconds = 0.01,
        )
        val lowResult = PositionController(config).updateGroundRelative(
            target,
            lowPressureAltitudeState,
            dtSeconds = 0.01,
        )
        val absentResult = PositionController(config).updateGroundRelative(
            target,
            rangeState,
            dtSeconds = 0.01,
        )

        assertEquals(highResult, lowResult)
        assertEquals(highResult, absentResult)
        assertVectorEquals(
            Vector3d(1.0, -1.0, 0.6),
            requireNotNull(highResult.tracking.positionErrorNedMeters),
        )
        assertEquals(-0.6, highResult.tracking.altitudeErrorMeters!!, 1e-12)
    }

    /**
     * Runs the headingWraparoundUsesShortestRotationAcrossPi operation.
     */
    @Test
    fun headingWraparoundUsesShortestRotationAcrossPi() {
        val now = 1_000_000_000L
        val current = Quaterniond.fromEuler(0.0, 0.0, 179.0 * PI / 180.0)
        val initialTarget = AttitudeControlTarget(current, CollectiveThrust(0.5))
        val controller = armedController(
            now,
            command(1, now, initialTarget),
            attitude = current,
        )
        val desired = AttitudeControlTarget.fromEuler(
            rollRadians = 0.0,
            pitchRadians = 0.0,
            yawRadians = -179.0 * PI / 180.0,
            thrust = CollectiveThrust(0.5),
        )

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = true, attitude = current),
            command(2, now + 20.ms, desired),
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(abs(output.controllerSetpoints.bodyRatesRadPerSecond.z) < 0.2)
        assertTrue(abs(output.controllerSetpoints.bodyRatesRadPerSecond.z) > 0.01)
    }

    /**
     * Runs the eastPositionErrorCommandsWestRollWithoutMissionSequencing operation.
     */
    @Test
    fun eastPositionErrorCommandsWestRollWithoutMissionSequencing() {
        val now = 1_000_000_000L
        val origin = GeoPoint(35.0, 51.0, 100.0)
        val initial = command(1, now, levelAttitudeTarget(), validForMillis = 800)
        val controller = armedController(now, initial, location = origin)
        val output = controller.step(
            healthyInput(now + 100.ms, boardArmed = true, location = origin),
            command(
                2,
                now + 100.ms,
                PositionControlTarget(localPositionNedMeters = Vector3d(0.0, -5.0, 0.0)),
            ),
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(requireNotNull(output.tracking.positionErrorNedMeters).y < 0.0)
        assertTrue(output.controllerSetpoints.attitude.toEuler().rollRadians < 0.0)
    }

    /**
     * Runs the northVelocityTargetCommandsNoseDownPitch operation.
     */
    @Test
    fun northVelocityTargetCommandsNoseDownPitch() {
        val now = 1_000_000_000L
        val origin = GeoPoint(35.0, 51.0, 100.0)
        val initial = command(1, now, levelAttitudeTarget(), validForMillis = 800)
        val controller = armedController(now, initial, location = origin)

        val output = controller.step(
            healthyInput(now + 100.ms, boardArmed = true, location = origin),
            command(
                2,
                now + 100.ms,
                VelocityControlTarget(Vector3d(1.0, 0.0, 0.0)),
            ),
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(requireNotNull(output.tracking.velocityErrorNedMetersPerSecond).x > 0.0)
        assertTrue(output.controllerSetpoints.attitude.toEuler().pitchRadians < 0.0)
    }

    /**
     * Runs the reachedPrimitiveIsReportedWithoutGeneratingAnotherCommand operation.
     */
    @Test
    fun reachedPrimitiveIsReportedWithoutGeneratingAnotherCommand() {
        val now = 1_000_000_000L
        val initial = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, initial, config = FlightControllerConfig(
            estimation = StateEstimationConfig(altitudeAccelerationSpectralDensity = 0.01)))
        val hold = command(
            2,
            now + 20.ms,
            AltitudeControlTarget(altitudeAboveOriginMeters = 0.0),
            validForMillis = 1_000,
        )

        val first = controller.step(
            healthyInput(now + 20.ms, boardArmed = true, altitudeMslMeters = 100.0),
            hold,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(ControlTargetStatus.TRACKING, first.tracking.targetStatus)
        var output = first
        for (index in 2..50) {
            output = controller.step(healthyInput(now + (index * 20L).ms, boardArmed = true),
                hold, FlightControllerLifecycleRequest.RUN)
        }
        assertEquals(ControlTargetStatus.REACHED, output.tracking.targetStatus)
        assertEquals(2L, output.tracking.commandSequence)
        assertTrue(output.actuatorActions.single() is FlightControllerActuatorAction.ApplyMotorPwm)
    }

    /**
     * Runs the newerCommandReplacesTargetAndOlderCommandIsRejected operation.
     */
    @Test
    fun newerCommandReplacesTargetAndOlderCommandIsRejected() {
        val now = 1_000_000_000L
        val level = command(1, now, levelAttitudeTarget(), validForMillis = 500)
        val controller = armedController(now, level)
        val roll = command(
            2,
            now + 20.ms,
            AttitudeControlTarget.fromEuler(0.1, 0.0, 0.0, CollectiveThrust(0.5)),
        )
        val replacement = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            roll,
            FlightControllerLifecycleRequest.RUN,
        )
        assertTrue(replacement.controllerSetpoints.bodyRatesRadPerSecond.x > 0.0)

        val rejected = controller.step(
            healthyInput(now + 30.ms, boardArmed = true),
            level,
            FlightControllerLifecycleRequest.RUN,
        )
        assertEquals(FlightControllerArmingState.FAILSAFE, rejected.armingState)
        assertEquals(ControlTargetStatus.REJECTED, rejected.tracking.targetStatus)
        assertTrue(rejected.health.hasIssue(FlightControllerHealthIssueCode.COMMAND_OUT_OF_ORDER))
    }

    /**
     * Runs the expiredPilotCommandForcesArmedControllerToFailsafe operation.
     */
    @Test
    fun expiredPilotCommandForcesArmedControllerToFailsafe() {
        val now = 1_000_000_000L
        val shortCommand = command(1, now, levelAttitudeTarget(), validForMillis = 40)
        val controller = armedController(now, shortCommand, confirmationOffsetMillis = 10)

        val output = controller.step(
            healthyInput(now + 50.ms, boardArmed = true),
            shortCommand,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.Disarm), output.actuatorActions)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.COMMAND_EXPIRED))
    }

    /**
     * Runs the staleIndividualGyroscopeFailsEvenWhenInputFrameTimeIsFresh operation.
     */
    @Test
    fun staleIndividualGyroscopeFailsEvenWhenInputFrameTimeIsFresh() {
        val config = FlightControllerConfig(criticalSensorMaxAgeMillis = 5)
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command, config = config, confirmationOffsetMillis = 1)

        val output = controller.step(
            healthyInput(
                now + 20.ms,
                sensorTimestampNanos = now + 10.ms,
                boardArmed = true,
            ),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.ANGULAR_RATE_UNAVAILABLE))
    }

    /**
     * Runs the duplicateInputTimestampIsRejected operation.
     */
    @Test
    fun duplicateInputTimestampIsRejected() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)

        val output = controller.step(
            healthyInput(now + 10.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertEquals(FlightControllerArmingState.FAILSAFE, output.armingState)
        assertTrue(output.health.hasIssue(FlightControllerHealthIssueCode.INPUT_TIMESTAMP_NOT_MONOTONIC))
    }

    /**
     * Runs the aggressiveRateTargetSaturatesButOutputsRemainFiniteAndBounded operation.
     */
    @Test
    fun aggressiveRateTargetSaturatesButOutputsRemainFiniteAndBounded() {
        val now = 1_000_000_000L
        val target = RateControlTarget(
            bodyRatesRadPerSecond = Vector3d(20.0, 20.0, 20.0),
            thrust = CollectiveThrust(0.5),
        )
        val command = command(1, now, target)
        val controller = armedController(now, command)

        val output = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            command,
            FlightControllerLifecycleRequest.RUN,
        )

        assertTrue(output.tracking.motorOutputSaturated)
        assertTrue(output.motors.all { it.normalized.isFinite() && it.normalized in 0.0..1.0 })
        assertTrue(output.motors.all { it.pulseMicros in 1_000..2_000 })
    }

    /**
     * Runs the rateIntegralDoesNotWindUpWhileAllocationIsSaturated operation.
     */
    @Test
    fun rateIntegralDoesNotWindUpWhileAllocationIsSaturated() {
        val controller = RateController(FlightControllerConfig())
        repeat(500) {
            controller.update(
                rateSetpoint = Vector3d(3.0, 0.0, 0.0),
                measuredRates = Vector3d.ZERO,
                dtSeconds = 0.01,
                allowIntegral = false,
            )
        }

        val recovered = controller.update(
            rateSetpoint = Vector3d.ZERO,
            measuredRates = Vector3d.ZERO,
            dtSeconds = 0.01,
            allowIntegral = true,
        )
        assertEquals(0.0, recovered.x, 1e-12)
    }

    /**
     * Runs the quadXMixerUsesDocumentedRollPitchAndYawSigns operation.
     */
    @Test
    fun quadXMixerUsesDocumentedRollPitchAndYawSigns() {
        val allocator = QuadXControlAllocator(FlightControllerConfig())

        val roll = allocator.allocate(0.5, Vector3d(0.1, 0.0, 0.0)).motors
            .associate { it.channel to it.normalized }
        assertTrue(requireNotNull(roll[1]) > requireNotNull(roll[0]))
        assertTrue(requireNotNull(roll[2]) > requireNotNull(roll[3]))

        val pitch = allocator.allocate(0.5, Vector3d(0.0, 0.1, 0.0)).motors
            .associate { it.channel to it.normalized }
        assertTrue(requireNotNull(pitch[0]) > requireNotNull(pitch[1]))
        assertTrue(requireNotNull(pitch[2]) > requireNotNull(pitch[3]))

        val yaw = allocator.allocate(0.5, Vector3d(0.0, 0.0, 0.1)).motors
            .associate { it.channel to it.normalized }
        assertTrue(requireNotNull(yaw[0]) > requireNotNull(yaw[2]))
        assertTrue(requireNotNull(yaw[1]) > requireNotNull(yaw[3]))
    }

    /**
     * Runs the invalidNumericalModelsAreRejectedBeforeControlMath operation.
     */
    @Test
    fun invalidNumericalModelsAreRejectedBeforeControlMath() {
        assertThrows(IllegalArgumentException::class.java) { Vector3d(Double.NaN, 0.0, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { CollectiveThrust(Double.POSITIVE_INFINITY) }
        assertThrows(IllegalArgumentException::class.java) {
            AttitudeControlTarget(Quaterniond(0.0, 0.0, 0.0, 0.0), CollectiveThrust(0.5))
        }
        assertThrows(IllegalArgumentException::class.java) { GeoPoint(91.0, 0.0) }
        assertThrows(IllegalArgumentException::class.java) {
            ExternalSensorSnapshot(
                relativeHumidityPercent = TimedSensorValue(101.0, 0L),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExternalSensorSnapshot(downwardRangeMeters = TimedSensorValue(0.0, 0L))
        }
        assertThrows(IllegalArgumentException::class.java) {
            ExternalSensorSnapshot(
                downwardRangeMeters = TimedSensorValue(Double.NaN, 0L),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(Vector3d(0.0, 0.0, 0.1), 1.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(Vector3d.ZERO, -0.1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(
                Vector3d.ZERO,
                1.0,
                descentRateFeedForwardMetersPerSecond = -0.1,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            FlightControllerConfig(groundRangeSensorMaxAgeMillis = 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FlightControllerConfig(
                groundRangeMaximumTiltRadians = 36.0 * PI / 180.0,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(heightAboveGroundMeters = 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(
                horizontalPositionNedMeters = Vector3d(0.0, 0.0, 0.1),
            )
        }
    }

    /**
     * Runs the emergencyStopOverridesCommandAndRemainsLatchedUntilReset operation.
     */
    @Test
    fun emergencyStopOverridesCommandAndRemainsLatchedUntilReset() {
        val now = 1_000_000_000L
        val command = command(1, now, levelAttitudeTarget())
        val controller = armedController(now, command)

        val stopped = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            null,
            FlightControllerLifecycleRequest.EMERGENCY_STOP,
        )
        assertEquals(FlightControllerArmingState.EMERGENCY_STOPPED, stopped.armingState)
        assertEquals(listOf(FlightControllerActuatorAction.EmergencyStop), stopped.actuatorActions)

        val stillStopped = controller.step(
            healthyInput(now + 30.ms, boardArmed = false),
            command,
            FlightControllerLifecycleRequest.DISARM,
        )
        assertEquals(FlightControllerArmingState.EMERGENCY_STOPPED, stillStopped.armingState)
        assertTrue(stillStopped.actuatorActions.isEmpty())
    }

    /**
     * Runs the resetIsRejectedUntilBoardConfirmedDisarmAndThenClearsCommandSequence operation.
     */
    @Test
    fun resetIsRejectedUntilBoardConfirmedDisarmAndThenClearsCommandSequence() {
        val now = 1_000_000_000L
        val original = command(10, now, levelAttitudeTarget())
        val controller = armedController(now, original)
        assertThrows(IllegalStateException::class.java) { controller.reset() }

        val disarming = controller.step(
            healthyInput(now + 20.ms, boardArmed = true),
            original,
            FlightControllerLifecycleRequest.DISARM,
        )
        assertEquals(FlightControllerArmingState.DISARMING, disarming.armingState)
        assertThrows(IllegalStateException::class.java) { controller.reset() }
        val disarmed = controller.step(
            healthyInput(now + 30.ms, boardArmed = false),
            original,
            FlightControllerLifecycleRequest.DISARM,
        )
        assertEquals(FlightControllerArmingState.DISARMED, disarmed.armingState)
        controller.reset()
        val reusedSequence = command(
            1,
            now + 40.ms,
            AttitudeControlTarget.fromEuler(0.1, 0.0, 0.0, CollectiveThrust(0.5)),
        )
        val output = controller.step(
            healthyInput(now + 40.ms),
            reusedSequence,
            FlightControllerLifecycleRequest.ARM,
        )
        assertEquals(FlightControllerArmingState.ARMING, output.armingState)
        assertFalse(output.health.hasIssue(FlightControllerHealthIssueCode.COMMAND_OUT_OF_ORDER))
    }

    /**
     * Runs the estimatorDifferentiatesLocationUsingSampleTimeNotLoopTime operation.
     */
    @Test
    fun estimatorDifferentiatesLocationUsingSampleTimeNotLoopTime() {
        val estimator = StateEstimator(FlightControllerConfig())
        val now = 1_000_000_000L
        val origin = GeoPoint(35.0, 51.0, 100.0)
        estimator.update(healthyInput(now, location = origin))
        val east = GeoPoint(
            35.0,
            51.0 + eastOffsetLongitudeDegrees(35.0, 1.0),
            100.0,
        )
        val estimate = estimator.update(
            healthyInput(now + 1_000.ms, location = east),
        )

        assertEquals(1.0, requireNotNull(estimate.horizontalVelocityNedMetersPerSecond).y, 0.2)
        val repeated = estimator.update(
            healthyInput(
                timestampNanos = now + 1_010.ms,
                sensorTimestampNanos = now + 1_000.ms,
                location = east,
            ),
        )
        assertEquals(
            requireNotNull(estimate.horizontalVelocityNedMetersPerSecond).y,
            requireNotNull(repeated.horizontalVelocityNedMetersPerSecond).y,
            1e-12,
        )
    }

    /** The estimator publishes the exact immutable frame autonomous targets must use. */
    @Test
    fun estimatorPublishesAndResetsItsCapturedLocalReference() {
        val estimator = StateEstimator(FlightControllerConfig())
        val now = 1_000_000_000L
        val first = GeoPoint(35.0, 51.0, 1_200.0)

        val initial = estimator.update(
            healthyInput(now, altitudeMslMeters = 1_200.0, location = first),
        )
        val moved = estimator.update(
            healthyInput(
                now + 100.ms,
                altitudeMslMeters = 1_205.0,
                location = GeoPoint(35.001, 51.001, 1_205.0),
            ),
        )

        assertEquals(first, initial.localReference.horizontalOrigin)
        assertEquals(now, initial.localReference.horizontalOriginObservedAtNanos)
        assertEquals(1_200.0, initial.localReference.altitudeOriginAboveMeanSeaLevelMeters!!, 0.0)
        assertEquals(now, initial.localReference.altitudeOriginObservedAtNanos)
        assertEquals(initial.localReference, moved.localReference)

        estimator.reset()
        val replacement = GeoPoint(36.0, 52.0, 900.0)
        val reset = estimator.update(
            healthyInput(now + 200.ms, altitudeMslMeters = 900.0, location = replacement),
        )
        assertEquals(replacement, reset.localReference.horizontalOrigin)
        assertEquals(now + 200.ms, reset.localReference.horizontalOriginObservedAtNanos)
    }

    /** Longitude wrapping keeps nearby fixes local when a route crosses the antimeridian. */
    @Test
    fun estimatorNormalizesAntimeridianLongitudeDelta() {
        val estimator = StateEstimator(FlightControllerConfig())
        val now = 1_000_000_000L
        estimator.update(
            healthyInput(now, location = GeoPoint(0.0, 179.999999, 100.0)),
        )

        val estimate = estimator.update(
            healthyInput(
                now + 1_000.ms,
                location = GeoPoint(0.0, -179.999999, 100.0),
            ),
        )

        val position = requireNotNull(estimate.localPositionNedMeters)
        assertEquals(0.0, position.x, 0.01)
        assertEquals(0.22264, position.y, 0.005)
    }

    /**
     * Runs the phoneMountPresetMapsScreenUpTopForwardToBodyFrd operation.
     */
    @Test
    fun phoneMountPresetMapsScreenUpTopForwardToBodyFrd() {
        val transform = AndroidPhoneSensorMounting.SCREEN_UP_TOP_FORWARD.bodyFromDeviceRotation

        val deviceTop = transform.rotate(Vector3d(0.0, 1.0, 0.0))
        val deviceRight = transform.rotate(Vector3d(1.0, 0.0, 0.0))
        val deviceOutOfScreen = transform.rotate(Vector3d(0.0, 0.0, 1.0))

        assertVectorEquals(Vector3d(1.0, 0.0, 0.0), deviceTop)
        assertVectorEquals(Vector3d(0.0, 1.0, 0.0), deviceRight)
        assertVectorEquals(Vector3d(0.0, 0.0, -1.0), deviceOutOfScreen)
    }

    /**
     * Runs the armedController operation.
     */
    private fun armedController(
        now: Long,
        command: FlightControlCommand,
        attitude: Quaterniond = Quaterniond.IDENTITY,
        location: GeoPoint? = null,
        confirmationOffsetMillis: Long = 10,
        config: FlightControllerConfig = FlightControllerConfig(),
    ): FlightController {
        val controller = FlightController.create(config)
        val requested = controller.step(
            healthyInput(now, boardArmed = false, attitude = attitude, location = location),
            command,
            FlightControllerLifecycleRequest.ARM,
        )
        assertEquals(FlightControllerArmingState.ARMING, requested.armingState)
        val confirmationTime = now + confirmationOffsetMillis.ms
        val confirmed = controller.step(
            healthyInput(
                confirmationTime,
                boardArmed = true,
                attitude = attitude,
                location = location,
            ),
            command,
            FlightControllerLifecycleRequest.RUN,
        )
        assertEquals(FlightControllerArmingState.ARMED, confirmed.armingState)
        return controller
    }

    /**
     * Runs the command operation.
     */
    private fun command(
        sequence: Long,
        now: Long,
        target: FlightControlSetpoint,
        validForMillis: Long = 250,
    ): FlightControlCommand = FlightControlCommand.validFor(
        sequence = sequence,
        issuedAtNanos = now,
        validForNanos = validForMillis.ms,
        setpoint = target,
    )

    /**
     * Runs the levelAttitudeTarget operation.
     */
    private fun levelAttitudeTarget(): AttitudeControlTarget =
        AttitudeControlTarget.fromEuler(
            rollRadians = 0.0,
            pitchRadians = 0.0,
            yawRadians = 0.0,
            thrust = CollectiveThrust(0.5),
        )

    /**
     * Runs the healthyInput operation.
     */
    private fun healthyInput(
        timestampNanos: Long,
        sensorTimestampNanos: Long = timestampNanos,
        boardArmed: Boolean = false,
        attitude: Quaterniond = Quaterniond.IDENTITY,
        angularVelocity: Vector3d = Vector3d.ZERO,
        altitudeMslMeters: Double? = 100.0,
        pressurePascal: Int? = null,
        downwardRangeMeters: Double? = null,
        downwardRangeTimestampNanos: Long = sensorTimestampNanos,
        location: GeoPoint? = null,
    ): FlightControllerInput = FlightControllerInput(
        timestampNanos = timestampNanos,
        phone = PhoneSensorSnapshot(
            accelerationBodyMps2 = TimedSensorValue(
                Vector3d(0.0, 0.0, -9.80665),
                sensorTimestampNanos,
            ),
            angularVelocityBodyRadPerSecond = TimedSensorValue(
                angularVelocity,
                sensorTimestampNanos,
            ),
            magneticFieldBodyMicroTesla = TimedSensorValue(
                Vector3d(25.0, 0.0, 40.0),
                sensorTimestampNanos,
            ),
            attitudeBodyToNed = TimedSensorValue(attitude, sensorTimestampNanos),
            // Deterministic control-direction fixtures use precise simulated measurements.
            location = location?.let { TimedSensorValue(it, sensorTimestampNanos, standardDeviation = 0.005) },
        ),
        external = ExternalSensorSnapshot(
            temperatureCelsius = TimedSensorValue(25.0, sensorTimestampNanos),
            relativeHumidityPercent = TimedSensorValue(40.0, sensorTimestampNanos),
            pressurePascal = pressurePascal?.let { TimedSensorValue(it, sensorTimestampNanos) },
            altitudeAboveMeanSeaLevelMeters = altitudeMslMeters?.let {
                TimedSensorValue(it, sensorTimestampNanos, standardDeviation = 0.005)
            },
            downwardRangeMeters = downwardRangeMeters?.let {
                TimedSensorValue(it, downwardRangeTimestampNanos, standardDeviation = 0.005)
            },
        ),
        board = FlightControllerBoardState(
            ready = true,
            actuatorAvailable = true,
            activeMotorChannels = 4,
            actuatorArmed = boardArmed,
            observedAtNanos = timestampNanos,
            actuatorStateObservedAtNanos = timestampNanos,
        ),
    )

    /**
     * Runs the FlightControllerHealth operation.
     */
    private fun FlightControllerHealth.hasIssue(code: FlightControllerHealthIssueCode): Boolean =
        issues.any { it.code == code }

    /**
     * Runs the eastOffsetLongitudeDegrees operation.
     */
    private fun eastOffsetLongitudeDegrees(latitudeDegrees: Double, metersEast: Double): Double {
        val latitudeRadians = latitudeDegrees * PI / 180.0
        return metersEast / (6_378_137.0 * cos(latitudeRadians)) * 180.0 / PI
    }

    /**
     * Runs the assertVectorEquals operation.
     */
    private fun assertVectorEquals(expected: Vector3d, actual: Vector3d) {
        assertEquals(expected.x, actual.x, 1e-9)
        assertEquals(expected.y, actual.y, 1e-9)
        assertEquals(expected.z, actual.z, 1e-9)
    }

    /**
     * Exposes the Long value.
     */
    private val Long.ms: Long
        get() = this * 1_000_000L

    /**
     * Exposes the Int value.
     */
    private val Int.ms: Long
        get() = toLong() * 1_000_000L
}

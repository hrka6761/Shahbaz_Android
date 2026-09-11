package ir.hrka.shahbaz.flightcontroller

import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Deterministic disturbances and timing faults exercise the estimation/control boundary. */
class SensorStabilityTest {
    private val start = 1_000_000_000L

    @Test
    fun stationaryNoiseDoesNotBecomeAlternatingVelocityAndConfidenceKeepsItsFloor() {
        val filter = filter(floor = 0.05)
        var positionSquared = 0.0
        var velocitySquared = 0.0
        for (index in 0..200) {
            val stamp = start + index * 100_000_000L
            assertTrue(filter.update(if (index % 2 == 0) 0.2 else -0.2, stamp, 0.2))
            val state = requireNotNull(filter.estimate(stamp))
            if (index > 50) {
                positionSquared += state.position * state.position
                velocitySquared += requireNotNull(state.velocity).let { it * it }
                assertTrue(state.positionStandardDeviation >= 0.05)
            }
        }
        assertTrue(sqrt(positionSquared / 150.0) < 0.12)
        assertTrue(sqrt(velocitySquared / 150.0) < 0.5) // Raw difference is +/-4 m/s.
    }

    @Test
    fun rejectedOutlierReplayAndReorderingDoNotRenewEvidenceOrCollapseCovariance() {
        val filter = filter()
        filter.update(0.0, start, 0.1)
        filter.update(0.0, start + 100_000_000L, 0.1)
        val prior = requireNotNull(filter.estimate(start + 100_000_000L))
        assertFalse(filter.update(500.0, start + 200_000_000L, 0.1))
        assertFalse(filter.update(0.0, start + 200_000_000L, 0.1))
        assertFalse(filter.update(0.0, start + 50_000_000L, 0.1))
        val held = requireNotNull(filter.estimate(start + 200_000_000L))
        assertEquals(prior.observedAtNanos, held.observedAtNanos)
        assertEquals(0.0, held.position, 1e-12)
        assertTrue(held.positionStandardDeviation > prior.positionStandardDeviation)
    }

    @Test
    fun realMotionConvergesAtDifferentSamplingRatesAndPredictsWithoutFresheningEvidence() {
        fun run(period: Long): Pair<KinematicAxisFilter, AxisEstimate> {
            val filter = filter()
            var time = 0L
            while (time <= 5_000_000_000L) {
                assertTrue(filter.update(time / 1e9, start + time, 0.1))
                time += period
            }
            return filter to requireNotNull(filter.estimate(start + 5_000_000_000L))
        }
        val (fastFilter, fast) = run(20_000_000L)
        val (_, slow) = run(100_000_000L)
        assertEquals(1.0, requireNotNull(fast.velocity), 0.05)
        assertEquals(fast.position, slow.position, 0.1)
        val delayed = requireNotNull(fastFilter.estimate(start + 5_200_000_000L))
        assertEquals(fast.observedAtNanos, delayed.observedAtNanos)
        assertEquals(fast.position + requireNotNull(fast.velocity) * 0.2, delayed.position, 1e-12)
        assertTrue(delayed.positionStandardDeviation > fast.positionStandardDeviation)
    }

    @Test
    fun timestampUncertaintyReducesMeasurementInfluence() {
        val preciseClock = filter()
        val uncertainClock = filter()
        listOf(preciseClock, uncertainClock).forEach { it.update(0.0, start, 0.1) }
        preciseClock.update(0.1, start + 100_000_000L, 0.1)
        uncertainClock.update(0.1, start + 100_000_000L, 0.1, 200_000_000L)
        val precise = requireNotNull(preciseClock.estimate(start + 100_000_000L))
        val uncertain = requireNotNull(uncertainClock.estimate(start + 100_000_000L))
        assertTrue(uncertain.position < precise.position)
        assertTrue(uncertain.positionStandardDeviation > precise.positionStandardDeviation)
    }

    @Test
    fun sampleDerivativeUsesSensorTimeHoldsBetweenSamplesAndResetsAfterGap() {
        val derivative = SampleDerivative(5.0)
        assertEquals(0.0, derivative.update(0.0, start, 250_000_000L), 0.0)
        val measured = derivative.update(1.0, start + 100_000_000L, 250_000_000L)
        assertTrue(measured in 9.0..10.0)
        assertEquals(measured, derivative.update(99.0, start + 100_000_000L, 250_000_000L), 0.0)
        assertEquals(measured, derivative.update(99.0, start + 50_000_000L, 250_000_000L), 0.0)
        assertEquals(0.0, derivative.update(5.0, start + 500_000_000L, 250_000_000L), 0.0)
    }

    @Test
    fun rateDerivativeDoesNotDependOnFasterControllerLoopPeriod() {
        val config = FlightControllerConfig(rateGains = RatePidGains(
            proportional = Vector3d.ZERO, integral = Vector3d.ZERO,
            derivative = Vector3d(0.01, 0.01, 0.01), feedForward = Vector3d.ZERO,
        ))
        fun torque(dt: Double): Double {
            val controller = RateController(config)
            controller.update(Vector3d.ZERO, Vector3d.ZERO, dt, false, start)
            controller.update(Vector3d.ZERO, Vector3d.ZERO, dt, false, start)
            return controller.update(Vector3d.ZERO, Vector3d(1.0, 0.0, 0.0), dt, false,
                start + 100_000_000L).x
        }
        assertEquals(torque(0.01), torque(0.005), 1e-12)
        assertTrue(abs(torque(0.01)) < 0.11)
    }

    @Test
    fun hundredMetreTargetNeedsDistinctSettledEvidenceAndHasReleaseHysteresis() {
        val tracker = ControlTargetTracker(FlightControllerConfig())
        val target = AltitudeControlTarget(100.0)
        for (index in 0..7) {
            assertEquals(ControlTargetStatus.TRACKING, tracker.update(target,
                altitudeTracking(if (index % 2 == 0) 0.1 else -0.1), altitudeState(start + index * 100_000_000L)))
        }
        assertEquals(ControlTargetStatus.REACHED, tracker.update(target, altitudeTracking(0.1),
            altitudeState(start + 800_000_000L)))
        // 0.28 + 2*0.02 lies outside the 0.25 entry boundary but inside 0.375 release.
        assertEquals(ControlTargetStatus.REACHED, tracker.update(target, altitudeTracking(0.28),
            altitudeState(start + 900_000_000L)))
        assertEquals(ControlTargetStatus.TRACKING, tracker.update(target, altitudeTracking(0.4),
            altitudeState(start + 1_000_000_000L)))
    }

    @Test
    fun duplicateOrUncertainStateCannotProveCompletionAndNewTargetResetsEvidence() {
        val tracker = ControlTargetTracker(FlightControllerConfig(targetSettlingTimeMillis = 100))
        val target = AltitudeControlTarget(100.0)
        repeat(100) {
            assertEquals(ControlTargetStatus.TRACKING, tracker.update(target, altitudeTracking(0.0), altitudeState(start)))
        }
        for (index in 1..3) tracker.update(target, altitudeTracking(0.0), altitudeState(start + index * 100_000_000L))
        assertEquals(ControlTargetStatus.TRACKING, tracker.update(AltitudeControlTarget(101.0),
            altitudeTracking(0.0), altitudeState(start + 400_000_000L)))
        for (index in 5..20) {
            assertEquals(ControlTargetStatus.TRACKING, tracker.update(target, altitudeTracking(0.0),
                altitudeState(start + index * 100_000_000L).copy(altitudeStandardDeviationMeters = 2.0)))
        }
        assertEquals(ControlTargetStatus.TRACKING, tracker.update(target, altitudeTracking(0.0),
            altitudeState(start + 3_000_000_000L).copy(altitudeStandardDeviationMeters = null)))
    }

    @Test
    fun altitudeSourceCannotSilentlyChangeDatumAndOriginUncertaintyRemains() {
        val estimator = StateEstimator(FlightControllerConfig())
        estimator.update(input(start, 100.0))
        val stable = estimator.update(input(start + 100_000_000L, 100.0))
        val sourceLoss = estimator.update(input(start + 200_000_000L, null).copy(
            phone = PhoneSensorSnapshot(pressureHectopascal = TimedSensorValue(950.0, start + 200_000_000L)),
        ))
        assertEquals(stable.altitudeObservedAtNanos, sourceLoss.altitudeObservedAtNanos)
        assertEquals(0.0, requireNotNull(sourceLoss.altitudeAboveOriginMeters), 1e-12)
        assertTrue(requireNotNull(sourceLoss.altitudeStandardDeviationMeters) >= 0.5)
    }

    @Test
    fun staleAbsoluteAttitudeCannotBeKeptHealthyByGyroscopeForever() {
        val estimator = StateEstimator(FlightControllerConfig())
        estimator.update(input(start, 100.0))
        var state = VehicleStateEstimate()
        for (index in 1..60) {
            val stamp = start + index * 10_000_000L
            state = estimator.update(input(stamp, 100.0).copy(phone = PhoneSensorSnapshot(
                angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d.ZERO, stamp),
            )))
        }
        assertNotNull(state.angularVelocityObservedAtNanos)
        assertNull(state.attitudeObservedAtNanos)
    }

    @Test
    fun grossAttitudeJumpIsRejectedAndUncertainTimestampsCannotAppearFresh() {
        val estimator = StateEstimator(FlightControllerConfig())
        estimator.update(input(start, 100.0))
        val jump = estimator.update(input(start + 10_000_000L, 100.0).copy(phone = PhoneSensorSnapshot(
            attitudeBodyToNed = TimedSensorValue(Quaterniond.fromEuler(0.0, 0.0, 2.0), start + 10_000_000L),
            angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d.ZERO, start + 10_000_000L),
        )))
        assertEquals(0.0, jump.attitudeBodyToNed.toEuler().yawRadians, 1e-12)
        val uncertain = StateEstimator(FlightControllerConfig()).update(input(start, null).copy(
            external = ExternalSensorSnapshot(altitudeAboveMeanSeaLevelMeters =
                TimedSensorValue(100.0, start, timestampUncertaintyNanos = Long.MAX_VALUE)),
        ))
        assertNull(uncertain.altitudeObservedAtNanos)
    }

    @Test
    fun acquisitionUncertaintyExpiresAcceptedRangeBeforeItsCentralTimestampBudget() {
        val estimator = StateEstimator(FlightControllerConfig())
        val range = TimedSensorValue(1.0, start, standardDeviation = 0.03,
            timestampUncertaintyNanos = 100_000_000L)
        estimator.update(input(start, null).copy(external = ExternalSensorSnapshot(downwardRangeMeters = range)))
        val boundary = estimator.update(input(start + 150_000_000L, null).copy(
            external = ExternalSensorSnapshot(downwardRangeMeters = range)))
        assertEquals(start, boundary.groundRangeObservedAtNanos)
        val expired = estimator.update(input(start + 150_000_001L, null).copy(
            external = ExternalSensorSnapshot(downwardRangeMeters = range)))
        assertNull(expired.groundRangeObservedAtNanos)
    }

    @Test
    fun expiredBarometerCannotBorrowTheLongerGpsFreshnessBudget() {
        val estimator = StateEstimator(FlightControllerConfig())
        val pressureAltitude = TimedSensorValue(100.0, start)
        fun observation(stamp: Long) = input(stamp, null).let {
            it.copy(phone = it.phone.copy(location = TimedSensorValue(GeoPoint(35.0, 51.0), stamp)),
                external = ExternalSensorSnapshot(altitudeAboveMeanSeaLevelMeters = pressureAltitude))
        }
        estimator.update(observation(start))
        val fresh = estimator.update(observation(start + 100_000_000L))
        assertNotNull(fresh.positionObservedAtNanos)
        val expired = estimator.update(observation(start + 500_000_001L))
        assertNotNull(expired.horizontalPositionObservedAtNanos)
        assertNull(expired.altitudeObservedAtNanos)
        assertNull(expired.positionObservedAtNanos)
    }

    @Test
    fun displayQnhAltitudeChangesCannotMoveTheRawPressureDatum() {
        val estimator = StateEstimator(FlightControllerConfig())
        estimator.update(input(start, 100.0).copy(external = ExternalSensorSnapshot(
            pressurePascal = TimedSensorValue(101_325, start),
            altitudeAboveMeanSeaLevelMeters = TimedSensorValue(100.0, start))))
        val changedDisplay = estimator.update(input(start + 100_000_000L, 300.0).copy(external = ExternalSensorSnapshot(
            pressurePascal = TimedSensorValue(101_325, start + 100_000_000L),
            altitudeAboveMeanSeaLevelMeters = TimedSensorValue(300.0, start + 100_000_000L))))
        assertEquals(0.0, requireNotNull(changedDisplay.altitudeAboveOriginMeters), 1e-12)
        assertEquals(0.0, requireNotNull(changedDisplay.verticalVelocityMetersPerSecond), 1e-12)
    }

    @Test
    fun laggingGyroDoesNotRegressAbsoluteAttitudeEpochOrDoubleCountRotation() {
        val estimator = StateEstimator(FlightControllerConfig())
        fun frame(now: Long, gyroStamp: Long, absoluteStamp: Long? = null, yaw: Double = 0.0) =
            input(now, null).copy(phone = PhoneSensorSnapshot(
                attitudeBodyToNed = absoluteStamp?.let { TimedSensorValue(Quaterniond.fromEuler(0.0, 0.0, yaw), it) },
                angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d(0.0, 0.0, 1.0), gyroStamp)))
        estimator.update(frame(start + 100_000_000L, start + 90_000_000L, start + 100_000_000L))
        val lagging = estimator.update(frame(start + 105_000_000L, start + 95_000_000L))
        assertEquals(start + 100_000_000L, lagging.attitudeObservedAtNanos)
        val uncovered = estimator.update(frame(start + 110_000_000L, start + 105_000_000L))
        assertEquals(0.005, uncovered.attitudeBodyToNed.toEuler().yawRadians, 1e-9)

        val ahead = StateEstimator(FlightControllerConfig())
        ahead.update(frame(start + 100_000_000L, start + 100_000_000L, start + 100_000_000L))
        val aligned = ahead.update(frame(start + 120_000_000L, start + 110_000_000L,
            start + 120_000_000L, 0.02))
        assertEquals(0.02, aligned.attitudeBodyToNed.toEuler().yawRadians, 1e-9)
    }

    @Test
    fun gyroGapCannotRenewAttitudeWithoutAValidAbsoluteAnchor() {
        val estimator = StateEstimator(FlightControllerConfig())
        estimator.update(input(start, null))
        for (offset in listOf(200_000_000L, 210_000_000L)) {
            val stamp = start + offset
            val gap = estimator.update(input(stamp, null).copy(phone = PhoneSensorSnapshot(
                angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d(0.0, 0.0, 1.0), stamp))))
            assertNull(gap.attitudeObservedAtNanos)
        }
    }

    @Test
    fun rawGravityAndMagneticVectorsCannotArmWithoutExplicitFallbackOptIn() {
        val raw = input(start, null).copy(phone = PhoneSensorSnapshot(
            accelerationBodyMps2 = TimedSensorValue(Vector3d(0.0, 0.0, -9.80665), start),
            magneticFieldBodyMicroTesla = TimedSensorValue(Vector3d(25.0, 0.0, 40.0), start),
            angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d.ZERO, start)),
            board = FlightControllerBoardState(ready = true, actuatorAvailable = true,
                activeMotorChannels = 4, observedAtNanos = start, actuatorStateObservedAtNanos = start))
        val output = FlightController.create().step(raw,
            FlightControlCommand.validFor(1, start, 250_000_000L,
                AttitudeControlTarget(Quaterniond.IDENTITY, CollectiveThrust(0.5))),
            FlightControllerLifecycleRequest.ARM)
        assertEquals(FlightControllerArmingState.DISARMED, output.armingState)
        assertTrue(output.health.issues.any { it.code == FlightControllerHealthIssueCode.ATTITUDE_UNAVAILABLE })
        assertFalse(output.actuatorActions.any { it is FlightControllerActuatorAction.Arm })

        val calibratedFallback = StateEstimator(FlightControllerConfig(estimation =
            StateEstimationConfig(allowAccelerationMagneticFallback = true))).update(raw)
        assertNotNull(calibratedFallback.attitudeObservedAtNanos)
        assertEquals(0.0, calibratedFallback.attitudeBodyToNed.toEuler().rollRadians, 1e-9)
    }

    private fun filter(floor: Double = 0.01) = KinematicAxisFilter(0.5, 1.0, floor, 5.0, 250_000_000L)

    private fun altitudeTracking(error: Double) = ControlTracking(altitudeErrorMeters = error,
        velocityErrorNedMetersPerSecond = Vector3d.ZERO)

    private fun altitudeState(stamp: Long) = VehicleStateEstimate(altitudeAboveOriginMeters = 100.0,
        verticalVelocityMetersPerSecond = 0.0, altitudeObservedAtNanos = stamp,
        verticalVelocityObservedAtNanos = stamp, altitudeStandardDeviationMeters = 0.02,
        verticalVelocityStandardDeviationMetersPerSecond = 0.02)

    private fun input(stamp: Long, altitude: Double?) = FlightControllerInput(stamp,
        phone = PhoneSensorSnapshot(attitudeBodyToNed = TimedSensorValue(Quaterniond.IDENTITY, stamp),
            angularVelocityBodyRadPerSecond = TimedSensorValue(Vector3d.ZERO, stamp)),
        external = ExternalSensorSnapshot(altitudeAboveMeanSeaLevelMeters = altitude?.let { TimedSensorValue(it, stamp) }))
}

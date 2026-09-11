package ir.hrka.shahbaz.flightcontroller

import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Boundary regressions for external values that are finite but unsafe in derived arithmetic. */
class FlightNumericalBoundaryTest {
    private val start = 1_000_000_000L

    @Test
    fun infiniteControlLimitsCannotDisableCompletionOrTimingBounds() {
        val factories: List<(Double) -> FlightControllerConfig> = listOf(
            { FlightControllerConfig(minimumDtSeconds = it, maximumDtSeconds = it) },
            { FlightControllerConfig(maximumDtSeconds = it) },
            { FlightControllerConfig(maximumHorizontalVelocityMetersPerSecond = it) },
            { FlightControllerConfig(maximumClimbRateMetersPerSecond = it) },
            { FlightControllerConfig(maximumDescentRateMetersPerSecond = it) },
            { FlightControllerConfig(attitudeTargetToleranceRadians = it) },
            { FlightControllerConfig(rateTargetToleranceRadPerSecond = it) },
            { FlightControllerConfig(altitudeTargetToleranceMeters = it) },
            { FlightControllerConfig(positionTargetToleranceMeters = it) },
            { FlightControllerConfig(velocityTargetToleranceMetersPerSecond = it) },
        )
        factories.forEach { factory ->
            listOf(Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NaN).forEach {
                assertThrows(IllegalArgumentException::class.java) { factory(it) }
            }
        }
    }

    @Test
    fun largeFiniteGeometryPreservesItsDirectionWhenNormalized() {
        val attitude = Quaterniond(Double.MAX_VALUE, Double.MAX_VALUE, 0.0, 0.0).normalized()
        assertEquals(1.0, attitude.norm(), 1e-12)
        val rotated = attitude.rotate(Vector3d(0.0, 1.0, 0.0))
        assertEquals(0.0, rotated.y, 1e-12)
        assertEquals(1.0, rotated.z, 1e-12)
        val direction = Vector3d(Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE).normalized()
        assertEquals(1.0, direction.norm(), 1e-12)
        assertEquals(1.0 / sqrt(3.0), direction.x, 1e-12)
        assertEquals(sqrt(2.0), Vector3d(1e300, 1e300, 0.0).norm() / 1e300, 1e-12)
        assertEquals(1e-200, Vector3d(1e-200, 0.0, 0.0).norm(), 0.0)
    }

    @Test
    fun impossibleVarianceModelsAndUnderflowingMeasurementsFailClosed() {
        listOf(1e-200, Double.MAX_VALUE).forEach { sigma ->
            assertThrows(IllegalArgumentException::class.java) {
                StateEstimationConfig(initialVelocityStandardDeviationMetersPerSecond = sigma)
            }
            assertThrows(IllegalArgumentException::class.java) {
                StateEstimationConfig(barometerStandardDeviationMeters = sigma)
            }
        }
        val filter = KinematicAxisFilter(0.5, 1.0, 0.01, 5.0, 250_000_000L)
        assertFalse(filter.update(1.0, start, 1e-200))
        assertNull(filter.estimate(start))
        assertTrue(filter.update(1.0, start + 1L, 0.1))
        assertEquals(1.0, requireNotNull(filter.estimate(start + 1L)).position, 0.0)
    }

    @Test
    fun firstObservationRetainsClockUncertaintyBeforeAnyVelocityHasBeenMeasured() {
        val nominal = KinematicAxisFilter(0.5, 1.0, 0.01, 5.0, 250_000_000L)
        val delayed = KinematicAxisFilter(0.5, 1.0, 0.01, 5.0, 250_000_000L)
        nominal.update(0.0, start, 0.1)
        delayed.update(0.0, start, 0.1, 200_000_000L)
        val nominalSigma = requireNotNull(nominal.estimate(start)).positionStandardDeviation
        val delayedSigma = requireNotNull(delayed.estimate(start)).positionStandardDeviation
        assertEquals(0.04, delayedSigma * delayedSigma - nominalSigma * nominalSigma, 1e-12)
        assertNull(requireNotNull(delayed.estimate(start)).velocity)
    }

    @Test
    fun originClockUncertaintyCannotDisappearAfterManyPreciseAltitudeSamples() {
        val estimator = StateEstimator(FlightControllerConfig())
        fun input(stamp: Long, uncertainty: Long) = FlightControllerInput(stamp,
            external = ExternalSensorSnapshot(altitudeAboveMeanSeaLevelMeters =
                TimedSensorValue(100.0, stamp, standardDeviation = 0.01,
                    timestampUncertaintyNanos = uncertainty)))
        estimator.update(input(start, 200_000_000L))
        var estimate = VehicleStateEstimate()
        for (index in 1..100) estimate = estimator.update(input(start + index * 10_000_000L, 0L))
        assertTrue(requireNotNull(estimate.altitudeStandardDeviationMeters) >= 0.2)
        assertEquals(start, estimate.localReference.altitudeOriginObservedAtNanos)
    }

    @Test
    fun unrepresentablePredictionIsUnavailableAndDoesNotPoisonTheFilter() {
        val filter = KinematicAxisFilter(1e308, 1.0, 0.1, 5.0, Long.MAX_VALUE)
        assertTrue(filter.update(0.0, start, 0.1))
        assertFalse(filter.update(0.0, start + 100_000_000_000L, 0.1))
        assertNull(filter.estimate(start + 100_000_000_000L))
        // The rejected correction did not write NaN/Infinity into the accepted state.
        assertEquals(start, requireNotNull(filter.estimate(start)).observedAtNanos)
        filter.reset()
        assertTrue(filter.update(1.0, start + 200_000_000_000L, 0.1))
        assertNotNull(filter.estimate(start + 200_000_000_000L))
    }

    @Test
    fun malformedUnusedPressureCannotInterruptTheLockedBoardSource() {
        val estimator = StateEstimator(FlightControllerConfig())
        fun input(stamp: Long) = FlightControllerInput(stamp,
            phone = PhoneSensorSnapshot(pressureHectopascal = TimedSensorValue(
                Double.MAX_VALUE, stamp, standardDeviation = 1.0)),
            external = ExternalSensorSnapshot(pressurePascal = TimedSensorValue(101_325, stamp)))
        estimator.update(input(start))
        val continued = estimator.update(input(start + 10_000_000L))
        assertEquals(0.0, requireNotNull(continued.altitudeAboveOriginMeters), 0.0)
        assertEquals(start + 10_000_000L, continued.altitudeObservedAtNanos)

        val unusablePhoneOnly = StateEstimator(FlightControllerConfig()).update(input(start).copy(
            external = ExternalSensorSnapshot()))
        assertNull(unusablePhoneOnly.altitudeObservedAtNanos)
    }
}

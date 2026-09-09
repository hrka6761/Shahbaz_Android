package ir.hrka.shahbaz.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionProfileTest {
    @Test
    fun `long movement uses symmetric trapezoidal profile`() {
        val profile = SymmetricMotionProfile(
            distanceMeters = 10.0,
            maximumSpeedMetersPerSecond = 2.0,
            maximumAccelerationMetersPerSecondSquared = 1.0,
        )

        assertEquals(2.0, profile.accelerationDurationSeconds, TOLERANCE)
        assertEquals(3.0, profile.cruiseDurationSeconds, TOLERANCE)
        assertEquals(7.0, profile.durationSeconds, TOLERANCE)
        assertEquals(2.0, profile.peakSpeedMetersPerSecond, TOLERANCE)
        assertSample(profile.sample(0.0), position = 0.0, velocity = 0.0)
        assertSample(profile.sample(1.0), position = 0.5, velocity = 1.0)
        assertSample(profile.sample(2.0), position = 2.0, velocity = 2.0)
        assertSample(profile.sample(3.5), position = 5.0, velocity = 2.0)
        assertSample(profile.sample(5.0), position = 8.0, velocity = 2.0)
        assertSample(profile.sample(6.0), position = 9.5, velocity = 1.0)

        assertComplete(profile.sample(7.0), expectedPosition = 10.0)
        assertComplete(profile.sample(70.0), expectedPosition = 10.0)
    }

    @Test
    fun `short movement uses triangular profile below maximum speed`() {
        val profile = SymmetricMotionProfile(
            distanceMeters = 4.0,
            maximumSpeedMetersPerSecond = 10.0,
            maximumAccelerationMetersPerSecondSquared = 1.0,
        )

        assertEquals(2.0, profile.accelerationDurationSeconds, TOLERANCE)
        assertEquals(0.0, profile.cruiseDurationSeconds, TOLERANCE)
        assertEquals(4.0, profile.durationSeconds, TOLERANCE)
        assertEquals(2.0, profile.peakSpeedMetersPerSecond, TOLERANCE)
        assertSample(profile.sample(1.0), position = 0.5, velocity = 1.0)
        assertSample(profile.sample(2.0), position = 2.0, velocity = 2.0)
        assertSample(profile.sample(3.0), position = 3.5, velocity = 1.0)
        assertComplete(profile.sample(4.0), expectedPosition = 4.0)
    }

    @Test
    fun `profile is continuous at segment boundaries`() {
        val profile = SymmetricMotionProfile(
            distanceMeters = 10.0,
            maximumSpeedMetersPerSecond = 2.0,
            maximumAccelerationMetersPerSecondSquared = 1.0,
        )
        val epsilon = 1e-7

        val beforeCruise = profile.sample(profile.accelerationDurationSeconds - epsilon)
        val atCruise = profile.sample(profile.accelerationDurationSeconds)
        val afterCruise = profile.sample(profile.accelerationDurationSeconds + epsilon)
        assertEquals(atCruise.positionMeters, beforeCruise.positionMeters, 1e-6)
        assertEquals(atCruise.positionMeters, afterCruise.positionMeters, 1e-6)
        assertEquals(atCruise.velocityMetersPerSecond, beforeCruise.velocityMetersPerSecond, 1e-6)
        assertEquals(atCruise.velocityMetersPerSecond, afterCruise.velocityMetersPerSecond, 1e-6)

        val decelerationStart =
            profile.accelerationDurationSeconds + profile.cruiseDurationSeconds
        val beforeDeceleration = profile.sample(decelerationStart - epsilon)
        val atDeceleration = profile.sample(decelerationStart)
        val afterDeceleration = profile.sample(decelerationStart + epsilon)
        assertEquals(atDeceleration.positionMeters, beforeDeceleration.positionMeters, 1e-6)
        assertEquals(atDeceleration.positionMeters, afterDeceleration.positionMeters, 1e-6)
        assertEquals(
            atDeceleration.velocityMetersPerSecond,
            beforeDeceleration.velocityMetersPerSecond,
            1e-6,
        )
        assertEquals(
            atDeceleration.velocityMetersPerSecond,
            afterDeceleration.velocityMetersPerSecond,
            1e-6,
        )
    }

    @Test
    fun `zero distance is complete at every valid sample time`() {
        val profile = SymmetricMotionProfile(
            distanceMeters = 0.0,
            maximumSpeedMetersPerSecond = 3.0,
            maximumAccelerationMetersPerSecondSquared = 2.0,
        )

        assertEquals(0.0, profile.durationSeconds, 0.0)
        assertEquals(0.0, profile.peakSpeedMetersPerSecond, 0.0)
        assertComplete(profile.sample(0.0), expectedPosition = 0.0)
        assertComplete(profile.sample(1_000_000.0), expectedPosition = 0.0)
    }

    @Test
    fun `motion profile rejects invalid construction and sample values`() {
        listOf(-1.0, Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).forEach {
            invalidDistance ->
            assertThrows(IllegalArgumentException::class.java) {
                SymmetricMotionProfile(invalidDistance, 1.0, 1.0)
            }
        }
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalidSpeed ->
            assertThrows(IllegalArgumentException::class.java) {
                SymmetricMotionProfile(1.0, invalidSpeed, 1.0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                SymmetricMotionProfile(1.0, 1.0, invalidSpeed)
            }
        }

        val profile = SymmetricMotionProfile(1.0, 1.0, 1.0)
        listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalidElapsed ->
            assertThrows(IllegalArgumentException::class.java) {
                profile.sample(invalidElapsed)
            }
        }
    }

    @Test
    fun `landing approach smoothly accelerates then continues at configured rate`() {
        val profile = LandingApproachDescentProfile(
            initialAltitudeAboveOriginMeters = 10.0,
            maximumDescentRateMetersPerSecond = 2.0,
            maximumAccelerationMetersPerSecondSquared = 1.0,
        )

        assertLandingSample(profile.sample(0.0), altitude = 10.0, descentRate = 0.0)
        assertLandingSample(profile.sample(1.0), altitude = 9.5, descentRate = 1.0)
        assertLandingSample(profile.sample(2.0), altitude = 8.0, descentRate = 2.0)
        assertLandingSample(profile.sample(3.0), altitude = 6.0, descentRate = 2.0)
        assertLandingSample(profile.sample(5.0), altitude = 2.0, descentRate = 2.0)
        // This approach deliberately has no invented destination-ground endpoint.
        assertLandingSample(profile.sample(6.0), altitude = 0.0, descentRate = 2.0)
        assertLandingSample(profile.sample(7.0), altitude = -2.0, descentRate = 2.0)
    }

    @Test
    fun `landing approach is continuous where acceleration reaches maximum rate`() {
        val profile = LandingApproachDescentProfile(
            initialAltitudeAboveOriginMeters = -5.0,
            maximumDescentRateMetersPerSecond = 0.8,
            maximumAccelerationMetersPerSecondSquared = 0.5,
        )
        val transitionSeconds = 1.6
        val epsilon = 1e-7
        val before = profile.sample(transitionSeconds - epsilon)
        val at = profile.sample(transitionSeconds)
        val after = profile.sample(transitionSeconds + epsilon)

        assertEquals(at.altitudeAboveOriginMeters, before.altitudeAboveOriginMeters, 1e-6)
        assertEquals(at.altitudeAboveOriginMeters, after.altitudeAboveOriginMeters, 1e-6)
        assertEquals(at.descentRateMetersPerSecond, before.descentRateMetersPerSecond, 1e-6)
        assertEquals(at.descentRateMetersPerSecond, after.descentRateMetersPerSecond, 1e-6)
    }

    @Test
    fun `landing approach validates construction and sample values`() {
        listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY).forEach {
            invalidAltitude ->
            assertThrows(IllegalArgumentException::class.java) {
                LandingApproachDescentProfile(invalidAltitude, 1.0, 1.0)
            }
        }
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalidRate ->
            assertThrows(IllegalArgumentException::class.java) {
                LandingApproachDescentProfile(2.0, invalidRate, 1.0)
            }
            assertThrows(IllegalArgumentException::class.java) {
                LandingApproachDescentProfile(2.0, 1.0, invalidRate)
            }
        }

        val profile = LandingApproachDescentProfile(2.0, 1.0, 1.0)
        listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalidElapsed ->
            assertThrows(IllegalArgumentException::class.java) {
                profile.sample(invalidElapsed)
            }
        }
    }

    private fun assertSample(
        sample: MotionProfileSample,
        position: Double,
        velocity: Double,
    ) {
        assertEquals(position, sample.positionMeters, TOLERANCE)
        assertEquals(velocity, sample.velocityMetersPerSecond, TOLERANCE)
        assertFalse(sample.complete)
    }

    private fun assertComplete(sample: MotionProfileSample, expectedPosition: Double) {
        assertEquals(expectedPosition, sample.positionMeters, TOLERANCE)
        assertEquals(0.0, sample.velocityMetersPerSecond, 0.0)
        assertTrue(sample.complete)
    }

    private fun assertLandingSample(
        sample: LandingApproachSample,
        altitude: Double,
        descentRate: Double,
    ) {
        assertEquals(altitude, sample.altitudeAboveOriginMeters, TOLERANCE)
        assertEquals(descentRate, sample.descentRateMetersPerSecond, TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 1e-9
    }
}

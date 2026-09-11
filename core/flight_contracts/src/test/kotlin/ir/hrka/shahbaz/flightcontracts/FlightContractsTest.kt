package ir.hrka.shahbaz.flightcontracts

import kotlin.math.PI
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

/** Boundary and invariant tests for every public neutral contract family. */
class FlightContractsTest {
    @Test
    fun `large finite quaternion retains its rotation instead of normalizing to zero`() {
        val q = Quaterniond(Double.MAX_VALUE, Double.MAX_VALUE, 0.0, 0.0).normalized()
        assertEquals(1.0, q.norm(), 1e-12)
        val rotated = q.rotate(Vector3d(0.0, 1.0, 0.0))
        assertEquals(0.0, rotated.y, 1e-12)
        assertEquals(1.0, rotated.z, 1e-12)
        assertEquals(kotlin.math.sqrt(2.0), Vector3d(1e300, 1e300, 0.0).norm() / 1e300, 1e-12)
        assertEquals(1e-200, Vector3d(1e-200, 0.0, 0.0).norm(), 0.0)
    }

    @Test
    fun `unknown estimator uncertainty is distinct from exact fixture truth`() {
        assertEquals(null, VehicleStateEstimate().horizontalPositionStandardDeviationMeters)
        val constructors: List<(Double) -> VehicleStateEstimate> = listOf(
            { VehicleStateEstimate(altitudeStandardDeviationMeters = it) },
            { VehicleStateEstimate(verticalVelocityStandardDeviationMetersPerSecond = it) },
            { VehicleStateEstimate(horizontalPositionStandardDeviationMeters = it) },
            { VehicleStateEstimate(horizontalVelocityStandardDeviationMetersPerSecond = it) },
            { VehicleStateEstimate(groundRangeStandardDeviationMeters = it) },
            { VehicleStateEstimate(groundRelativeVerticalVelocityStandardDeviationMetersPerSecond = it) },
        )
        constructors.forEach { construct ->
            construct(0.0)
            construct(0.1)
            listOf(-0.1, Double.NaN, Double.POSITIVE_INFINITY).forEach { invalid ->
                assertThrows(IllegalArgumentException::class.java) { construct(invalid) }
            }
        }
    }

    @Test
    fun `vector arithmetic and quaternion rotation preserve finite geometry`() {
        val vector = Vector3d(1.0, 2.0, 3.0)
        assertEquals(Vector3d(2.0, 4.0, 6.0), vector * 2.0)
        assertEquals(Vector3d.ZERO, vector - vector)
        assertEquals(14.0, vector.dot(vector), 0.0)
        val rolledDown = Quaterniond.fromEuler(PI / 2.0, 0.0, 0.0)
            .rotate(Vector3d(0.0, 0.0, 1.0))
        assertEquals(-1.0, rolledDown.y, 1e-9)
        assertEquals(0.0, rolledDown.z, 1e-9)

        assertThrows(IllegalArgumentException::class.java) { Vector3d(Double.NaN, 0.0, 0.0) }
        assertThrows(IllegalArgumentException::class.java) {
            Quaterniond(Double.POSITIVE_INFINITY, 0.0, 0.0, 0.0)
        }
    }

    @Test
    fun `geographic and reference boundaries are fail closed`() {
        GeoPoint(-90.0, -180.0)
        GeoPoint(90.0, 180.0)
        assertThrows(IllegalArgumentException::class.java) { GeoPoint(90.0001, 0.0) }
        assertThrows(IllegalArgumentException::class.java) { GeoPoint(0.0, 180.0001) }
        assertThrows(IllegalArgumentException::class.java) {
            LocalNavigationReference(GeoPoint(0.0, 0.0), null)
        }
        assertThrows(IllegalArgumentException::class.java) {
            LocalNavigationReference(null, 1L)
        }
    }

    @Test
    fun `commands validate identity time and target values including overflow`() {
        val target = PositionControlTarget(Vector3d.ZERO)
        val command = FlightControlCommand.validFor(0L, 10L, 5L, target)
        assertEquals(5L, command.validityDurationNanos)
        assertThrows(IllegalArgumentException::class.java) {
            FlightControlCommand(-1L, 0L, 0L, target)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FlightControlCommand(0L, 2L, 1L, target)
        }
        assertThrows(IllegalArgumentException::class.java) {
            FlightControlCommand.validFor(0L, Long.MAX_VALUE, 1L, target)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PositionControlTarget(Vector3d.ZERO, yawNedRadians = Double.NaN)
        }
    }

    @Test
    fun `ground relative target contains no local altitude and validates every boundary`() {
        val target = GroundRelativePositionControlTarget(
            horizontalPositionNedMeters = Vector3d(12.0, -4.0, 0.0),
            heightAboveGroundMeters = 0.15,
            descentRateFeedForwardMetersPerSecond = 0.25,
            yawNedRadians = PI,
            yawRateFeedForwardRadPerSecond = -0.1,
        )

        assertEquals(Vector3d(12.0, -4.0, 0.0), target.horizontalPositionNedMeters)
        assertEquals(0.15, target.heightAboveGroundMeters, 0.0)
        assertEquals(0.25, target.descentRateFeedForwardMetersPerSecond, 0.0)
        GroundRelativePositionControlTarget(Vector3d.ZERO, heightAboveGroundMeters = 0.0)

        listOf(-0.01, Double.NaN, Double.POSITIVE_INFINITY).forEach { height ->
            assertThrows(IllegalArgumentException::class.java) {
                GroundRelativePositionControlTarget(Vector3d.ZERO, height)
            }
        }
        listOf(-0.01, Double.NaN, Double.POSITIVE_INFINITY).forEach { descentRate ->
            assertThrows(IllegalArgumentException::class.java) {
                GroundRelativePositionControlTarget(
                    horizontalPositionNedMeters = Vector3d.ZERO,
                    heightAboveGroundMeters = 0.5,
                    descentRateFeedForwardMetersPerSecond = descentRate,
                )
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(Vector3d(0.0, 0.0, 0.01), 0.5)
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(
                Vector3d.ZERO,
                0.5,
                yawNedRadians = Double.NaN,
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            GroundRelativePositionControlTarget(
                Vector3d.ZERO,
                0.5,
                yawRateFeedForwardRadPerSecond = Double.NEGATIVE_INFINITY,
            )
        }
    }

    @Test
    fun `feedback health estimate and tracking reject incoherent values`() {
        assertFalse(FlightControllerHealth().canArm)
        assertTrue(FlightControllerHealth(issues = emptyList()).canArm)
        assertThrows(IllegalArgumentException::class.java) {
            FlightControllerHealthIssue("", "message")
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(attitudeBodyToNed = Quaterniond(0.0, 0.0, 0.0, 0.0))
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(altitudeObservedAtNanos = -1L)
        }
        val groundRelative = VehicleStateEstimate(
            horizontalPositionNedMeters = Vector3d(1.0, 2.0, 0.0),
            horizontalVelocityNedMetersPerSecond = Vector3d(0.1, -0.2, 0.0),
            heightAboveGroundMeters = 0.15,
            groundRelativeVerticalVelocityMetersPerSecond = -0.05,
            horizontalPositionObservedAtNanos = 1L,
            horizontalVelocityObservedAtNanos = 2L,
            groundRangeObservedAtNanos = 3L,
            groundRelativeVerticalVelocityObservedAtNanos = 4L,
        )
        assertEquals(0.15, groundRelative.heightAboveGroundMeters!!, 0.0)
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(
                horizontalPositionNedMeters = Vector3d(0.0, 0.0, 0.01),
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(
                horizontalVelocityNedMetersPerSecond = Vector3d(0.0, 0.0, -0.01),
            )
        }
        listOf(0.0, -0.01, Double.NaN, Double.POSITIVE_INFINITY).forEach { height ->
            assertThrows(IllegalArgumentException::class.java) {
                VehicleStateEstimate(heightAboveGroundMeters = height)
            }
        }
        assertThrows(IllegalArgumentException::class.java) {
            VehicleStateEstimate(
                groundRelativeVerticalVelocityMetersPerSecond = Double.NaN,
            )
        }
        listOf<() -> Unit>(
            { VehicleStateEstimate(horizontalPositionObservedAtNanos = -1L) },
            { VehicleStateEstimate(horizontalVelocityObservedAtNanos = -1L) },
            { VehicleStateEstimate(groundRangeObservedAtNanos = -1L) },
            { VehicleStateEstimate(groundRelativeVerticalVelocityObservedAtNanos = -1L) },
        ).forEach { construct ->
            assertThrows(IllegalArgumentException::class.java) { construct() }
        }
        assertThrows(IllegalArgumentException::class.java) { ControlTracking(commandSequence = -1L) }
    }
}

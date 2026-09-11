package ir.hrka.shahbaz.flightcontracts

import kotlin.math.cos
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** Finite three-axis value. Local navigation uses north/east/down coordinates. */
data class Vector3d(val x: Double, val y: Double, val z: Double) {
    init {
        require(x.isFinite() && y.isFinite() && z.isFinite())
    }

    operator fun plus(other: Vector3d) = Vector3d(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vector3d) = Vector3d(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Double) = Vector3d(x * scale, y * scale, z * scale)
    operator fun div(scale: Double) = Vector3d(x / scale, y / scale, z / scale)
    fun dot(other: Vector3d): Double = x * other.x + y * other.y + z * other.z
    fun norm(): Double = hypot(hypot(x, y), z)

    companion object {
        val ZERO = Vector3d(0.0, 0.0, 0.0)
    }
}

/** Finite body-to-NED attitude quaternion used only by policy-side geometric checks. */
data class Quaterniond(val w: Double, val x: Double, val y: Double, val z: Double) {
    init {
        require(w.isFinite() && x.isFinite() && y.isFinite() && z.isFinite())
    }

    operator fun times(other: Quaterniond) = Quaterniond(
        w = w * other.w - x * other.x - y * other.y - z * other.z,
        x = w * other.x + x * other.w + y * other.z - z * other.y,
        y = w * other.y - x * other.z + y * other.w + z * other.x,
        z = w * other.z + x * other.y - y * other.x + z * other.w,
    )

    fun norm(): Double = hypot(hypot(w, x), hypot(y, z))
    fun normalized(): Quaterniond {
        if (norm() <= 1e-9) return IDENTITY
        val scale = maxOf(abs(w), abs(x), abs(y), abs(z))
        val sw = w / scale
        val sx = x / scale
        val sy = y / scale
        val sz = z / scale
        val magnitude = sqrt(sw * sw + sx * sx + sy * sy + sz * sz)
        return Quaterniond(sw / magnitude, sx / magnitude, sy / magnitude, sz / magnitude)
    }
    fun conjugate() = Quaterniond(w, -x, -y, -z)
    fun rotate(vector: Vector3d): Vector3d {
        val q = normalized()
        val result = q * Quaterniond(0.0, vector.x, vector.y, vector.z) * q.conjugate()
        return Vector3d(result.x, result.y, result.z)
    }

    companion object {
        val IDENTITY = Quaterniond(1.0, 0.0, 0.0, 0.0)

        fun fromEuler(rollRadians: Double, pitchRadians: Double, yawRadians: Double): Quaterniond {
            require(rollRadians.isFinite() && pitchRadians.isFinite() && yawRadians.isFinite())
            val cr = cos(rollRadians / 2.0)
            val sr = sin(rollRadians / 2.0)
            val cp = cos(pitchRadians / 2.0)
            val sp = sin(pitchRadians / 2.0)
            val cy = cos(yawRadians / 2.0)
            val sy = sin(yawRadians / 2.0)
            return Quaterniond(
                w = cr * cp * cy + sr * sp * sy,
                x = sr * cp * cy - cr * sp * sy,
                y = cr * sp * cy + sr * cp * sy,
                z = cr * cp * sy - sr * sp * cy,
            ).normalized()
        }
    }
}

/** WGS-84 point used only as a controller feedback reference. */
data class GeoPoint(val latitudeDegrees: Double, val longitudeDegrees: Double) {
    init {
        require(latitudeDegrees.isFinite() && latitudeDegrees in -90.0..90.0)
        require(longitudeDegrees.isFinite() && longitudeDegrees in -180.0..180.0)
    }
}

enum class FlightControllerArmingState {
    DISARMED,
    ARMING,
    ARMED,
    DISARMING,
    FAILSAFE,
    EMERGENCY_STOPPED,
}

enum class FlightControllerLifecycleRequest {
    HOLD_DISARMED,
    ARM,
    RUN,
    DISARM,
    EMERGENCY_STOP,
}

sealed interface FlightControlSetpoint

data class PositionControlTarget(
    val localPositionNedMeters: Vector3d,
    val localVelocityFeedForwardNedMetersPerSecond: Vector3d = Vector3d.ZERO,
    val yawNedRadians: Double? = null,
    val yawRateFeedForwardRadPerSecond: Double = 0.0,
) : FlightControlSetpoint {
    init {
        require(yawNedRadians == null || yawNedRadians.isFinite())
        require(yawRateFeedForwardRadPerSecond.isFinite())
    }
}

/**
 * Holds horizontal local position while controlling vertical height from a downward rangefinder.
 *
 * Unlike [PositionControlTarget], this target deliberately has no local-NED altitude. The flight
 * controller must close its vertical position and velocity loops from fresh ground-relative range
 * observations, so barometric altitude cannot silently become the terminal-landing height source.
 */
data class GroundRelativePositionControlTarget(
    /** Horizontal local-NED target. The z component is required to be zero and is ignored. */
    val horizontalPositionNedMeters: Vector3d,
    /** Desired vertical distance between the downward sensor and the observed surface. */
    val heightAboveGroundMeters: Double,
    /** Positive downward feed-forward speed. */
    val descentRateFeedForwardMetersPerSecond: Double = 0.0,
    val yawNedRadians: Double? = null,
    val yawRateFeedForwardRadPerSecond: Double = 0.0,
) : FlightControlSetpoint {
    init {
        require(horizontalPositionNedMeters.z == 0.0)
        require(heightAboveGroundMeters.isFinite() && heightAboveGroundMeters >= 0.0)
        require(
            descentRateFeedForwardMetersPerSecond.isFinite() &&
                descentRateFeedForwardMetersPerSecond >= 0.0,
        )
        require(yawNedRadians == null || yawNedRadians.isFinite())
        require(yawRateFeedForwardRadPerSecond.isFinite())
    }
}

data class FlightControlCommand(
    val sequence: Long,
    val issuedAtNanos: Long,
    val validUntilNanos: Long,
    val setpoint: FlightControlSetpoint,
) {
    init {
        require(sequence >= 0L)
        require(issuedAtNanos >= 0L)
        require(validUntilNanos >= issuedAtNanos)
    }

    val validityDurationNanos: Long
        get() = validUntilNanos - issuedAtNanos

    companion object {
        fun validFor(
            sequence: Long,
            issuedAtNanos: Long,
            validForNanos: Long,
            setpoint: FlightControlSetpoint,
        ): FlightControlCommand {
            require(validForNanos >= 0L)
            require(issuedAtNanos <= Long.MAX_VALUE - validForNanos)
            return FlightControlCommand(
                sequence,
                issuedAtNanos,
                issuedAtNanos + validForNanos,
                setpoint,
            )
        }
    }
}

data class LocalNavigationReference(
    val horizontalOrigin: GeoPoint? = null,
    val horizontalOriginObservedAtNanos: Long? = null,
) {
    init {
        require(horizontalOriginObservedAtNanos == null || horizontalOriginObservedAtNanos >= 0L)
        require((horizontalOrigin == null) == (horizontalOriginObservedAtNanos == null))
    }
}

data class VehicleStateEstimate(
    val localReference: LocalNavigationReference = LocalNavigationReference(),
    val attitudeBodyToNed: Quaterniond = Quaterniond.IDENTITY,
    val angularVelocityBodyRadPerSecond: Vector3d? = null,
    val localPositionNedMeters: Vector3d? = null,
    val localVelocityNedMetersPerSecond: Vector3d? = null,
    /** Horizontal local position with z fixed to zero; it does not require pressure altitude. */
    val horizontalPositionNedMeters: Vector3d? = null,
    /** Horizontal local velocity with z fixed to zero; it does not require pressure altitude. */
    val horizontalVelocityNedMetersPerSecond: Vector3d? = null,
    val altitudeAboveOriginMeters: Double? = null,
    val verticalVelocityMetersPerSecond: Double? = null,
    /** Tilt-corrected downward-range height, independent of pressure altitude. */
    val heightAboveGroundMeters: Double? = null,
    /** Range-derived height rate; positive means moving away from the surface. */
    val groundRelativeVerticalVelocityMetersPerSecond: Double? = null,
    val attitudeObservedAtNanos: Long? = null,
    val angularVelocityObservedAtNanos: Long? = null,
    val altitudeObservedAtNanos: Long? = null,
    val verticalVelocityObservedAtNanos: Long? = null,
    val positionObservedAtNanos: Long? = null,
    val velocityObservedAtNanos: Long? = null,
    val horizontalPositionObservedAtNanos: Long? = null,
    val horizontalVelocityObservedAtNanos: Long? = null,
    val groundRangeObservedAtNanos: Long? = null,
    val groundRelativeVerticalVelocityObservedAtNanos: Long? = null,
    /** One-sigma estimated uncertainty; null means unknown, never perfect accuracy. */
    val altitudeStandardDeviationMeters: Double? = null,
    val verticalVelocityStandardDeviationMetersPerSecond: Double? = null,
    val horizontalPositionStandardDeviationMeters: Double? = null,
    val horizontalVelocityStandardDeviationMetersPerSecond: Double? = null,
    val groundRangeStandardDeviationMeters: Double? = null,
    val groundRelativeVerticalVelocityStandardDeviationMetersPerSecond: Double? = null,
) {
    init {
        require(attitudeBodyToNed.norm() > 1e-9)
        require(altitudeAboveOriginMeters == null || altitudeAboveOriginMeters.isFinite())
        require(verticalVelocityMetersPerSecond == null || verticalVelocityMetersPerSecond.isFinite())
        require(horizontalPositionNedMeters == null || horizontalPositionNedMeters.z == 0.0)
        require(
            horizontalVelocityNedMetersPerSecond == null ||
                horizontalVelocityNedMetersPerSecond.z == 0.0,
        )
        require(
            heightAboveGroundMeters == null ||
                heightAboveGroundMeters.isFinite() && heightAboveGroundMeters > 0.0,
        )
        require(
            groundRelativeVerticalVelocityMetersPerSecond == null ||
                groundRelativeVerticalVelocityMetersPerSecond.isFinite(),
        )
        require(
            listOfNotNull(
                altitudeStandardDeviationMeters,
                verticalVelocityStandardDeviationMetersPerSecond,
                horizontalPositionStandardDeviationMeters,
                horizontalVelocityStandardDeviationMetersPerSecond,
                groundRangeStandardDeviationMeters,
                groundRelativeVerticalVelocityStandardDeviationMetersPerSecond,
            ).all { it.isFinite() && it >= 0.0 },
        )
        require(
            listOfNotNull(
                attitudeObservedAtNanos,
                angularVelocityObservedAtNanos,
                altitudeObservedAtNanos,
                verticalVelocityObservedAtNanos,
                positionObservedAtNanos,
                velocityObservedAtNanos,
                horizontalPositionObservedAtNanos,
                horizontalVelocityObservedAtNanos,
                groundRangeObservedAtNanos,
                groundRelativeVerticalVelocityObservedAtNanos,
            ).all { it >= 0L },
        )
    }
}

data class FlightControllerHealthIssue(val code: String, val message: String) {
    init {
        require(code.isNotBlank())
        require(message.isNotBlank())
    }
}

data class FlightControllerHealth(
    val inputFresh: Boolean = false,
    val attitudeAvailable: Boolean = false,
    val angularRateAvailable: Boolean = false,
    val boardReady: Boolean = false,
    val actuatorAvailable: Boolean = false,
    val motorChannelsReady: Boolean = false,
    val commandAccepted: Boolean = false,
    val issues: List<FlightControllerHealthIssue> = listOf(
        FlightControllerHealthIssue("NO_INPUT", "No input has been processed"),
    ),
) {
    val canArm: Boolean
        get() = issues.isEmpty()
}

enum class ControlTargetStatus {
    INACTIVE,
    TRACKING,
    REACHED,
    UNAVAILABLE,
    REJECTED,
}

data class ControlTracking(
    val commandSequence: Long? = null,
    val targetStatus: ControlTargetStatus = ControlTargetStatus.INACTIVE,
) {
    init {
        require(commandSequence == null || commandSequence >= 0L)
    }
}

data class FlightControllerOutput(val tracking: ControlTracking = ControlTracking())

data class FlightControllerSnapshot(
    val armingState: FlightControllerArmingState = FlightControllerArmingState.DISARMED,
    val estimate: VehicleStateEstimate = VehicleStateEstimate(),
    val health: FlightControllerHealth = FlightControllerHealth(),
    val lastOutput: FlightControllerOutput? = null,
)
